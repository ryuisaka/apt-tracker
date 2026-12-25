package com.naverland.tracker.data.remote

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.naverland.tracker.data.local.SyncPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 네이버페이 부동산(fin.land.naver.com/front-api/v1) 세션·요청 브릿지.
 *
 * 2026-12-23 구 PC 서비스(new.land.naver.com) 종료 이후 새 서비스(fin.land.naver.com)의
 * 내부 front-api 는 브라우저 TLS 지문, Akamai 세션 쿠키(NNB/NAC/BUC 등),
 * same-origin 브라우저 헤더(sec-ch-ua, sec-fetch-*)가 맞지 않으면 429(TOO_MANY_REQUESTS)로 거부합니다.
 *
 * 화면에 보이지 않는 Android WebView(실제 Chromium 엔진)에서 `fin.land.naver.com` 페이지를
 * 한 번 워밍한 뒤, 같은 오리진 컨텍스트 안에서 `fetch()` 로 front-api 요청을 수행함으로써
 * 브라우저 TLS·쿠키·헤더를 자연스럽게 유지합니다. 유휴 상태가 일정 시간 이어지면 WebView 를 정리합니다.
 */
class NaverLandSessionBridge(
    private val context: Context,
    private val syncPreferences: SyncPreferences
) {

    data class FetchOutcome(
        val statusCode: Int,
        val body: String,
        val errorMessage: String = ""
    ) {
        val isNetworkError: Boolean get() = statusCode < 0
    }

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionMutex = Mutex()
    private val pendingFetches = ConcurrentHashMap<String, CompletableDeferred<FetchOutcome>>()

    private var webView: WebView? = null
    private var warmedAtMillis: Long = 0L
    private var idleCleanupJob: Job? = null

    /**
     * 기기에 활성 인터넷 연결이 있는지 확인합니다.
     * 진짜 오프라인일 때 불필요한 WebView 재워밍·재시도를 막기 위한 빠른 판별 용도입니다.
     */
    fun hasActiveNetwork(): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    /**
     * `fin.land.naver.com` 오리진 안에서 `fetch()` 로 GET/POST 요청을 수행합니다.
     *
     * @param method `"GET"` 또는 `"POST"`
     * @param pathAndQuery `"/front-api/v1/..."` 형태의 상대 경로 또는 전체 `https://fin.land.naver.com/...` URL
     * @param jsonBody POST 요청 시 JSON 문자열 (GET 은 null)
     * @param forceRewarm true 이면 기존 WebView 세션을 폐기하고 새로 워밍한 뒤 요청
     */
    suspend fun fetchInBrowser(
        method: String,
        pathAndQuery: String,
        jsonBody: String? = null,
        forceRewarm: Boolean = false
    ): FetchOutcome {
        val targetWebView = ensureWarmedWebView(forceRewarm)
            ?: return FetchOutcome(
                statusCode = -1,
                body = "",
                errorMessage = "네이버 부동산 세션 초기화에 실패했습니다"
            )

        val url = if (pathAndQuery.startsWith("http://") || pathAndQuery.startsWith("https://")) {
            pathAndQuery
        } else {
            val normalizedPath = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
            "$FIN_ORIGIN$normalizedPath"
        }

        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<FetchOutcome>()
        pendingFetches[reqId] = deferred

        val js = buildFetchJs(
            requestId = reqId,
            method = method,
            url = url,
            jsonBody = jsonBody
        )

        return try {
            withContext(Dispatchers.Main) {
                val currentUrl = runCatching { targetWebView.url.orEmpty() }.getOrDefault("")
                if (webView !== targetWebView) {
                    deferred.complete(FetchOutcome(-1, "", "세션이 재시작되었습니다"))
                } else if (currentUrl.isNotBlank() && !currentUrl.startsWith(FIN_ORIGIN)) {
                    deferred.complete(FetchOutcome(-1, "", "세션 페이지 이탈"))
                } else {
                    targetWebView.onResume()
                    targetWebView.evaluateJavascript(js, null)
                }
            }
            val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) { deferred.await() }
                ?: FetchOutcome(-1, "", "요청 시간 초과")
            scheduleIdleCleanup()
            result
        } finally {
            pendingFetches.remove(reqId)
        }
    }

    /** 현재 세션이 최근([FRESH_SESSION_WINDOW_MS] 이내)에 워밍되었는지 여부 */
    fun isSessionFresh(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return warmedAtMillis > 0L && (nowMillis - warmedAtMillis) <= FRESH_SESSION_WINDOW_MS
    }

    suspend fun resetSession() {
        sessionMutex.withLock {
            withContext(Dispatchers.Main) {
                destroyWebViewLocked()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWarmedWebView(forceRewarm: Boolean): WebView? {
        return sessionMutex.withLock {
            val now = System.currentTimeMillis()
            val existing = webView
            if (!forceRewarm && existing != null && (now - warmedAtMillis) < SESSION_TTL_MS) {
                scheduleIdleCleanup()
                return@withLock existing
            }

            withContext(Dispatchers.Main) {
                destroyWebViewLocked()
                val created = createAndWarmWebViewOnMain()
                if (created != null) {
                    webView = created
                    warmedAtMillis = System.currentTimeMillis()
                    scheduleIdleCleanup()
                }
                created
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun createAndWarmWebViewOnMain(): WebView? {
        val pageFinished = CompletableDeferred<Unit>()
        val wv = try {
            WebView(context.applicationContext)
        } catch (_: Exception) {
            return null
        }

        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(wv, true)

            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                blockNetworkImage = true
                // Android WebView 식별자("; wv")만 제거해 Chromium 네이티브 TLS·sec-ch-ua 와 일관된 Chrome UA 유지
                val defaultUa = userAgentString.orEmpty()
                if (defaultUa.contains("; wv")) {
                    userAgentString = defaultUa.replace("; wv", "")
                }
            }

            wv.addJavascriptInterface(JsFetchBridge(), JS_BRIDGE_NAME)

            wv.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    // 404 안내 호스트(financial.pstatic.net 등)로 이탈하면 same-origin fetch 가 막히므로 차단
                    if (target.contains("financial.pstatic.net") || target.contains("/404")) {
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    if (shouldBlockDuringWarmup(reqUrl)) {
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!pageFinished.isCompleted) {
                        pageFinished.complete(Unit)
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        if (webView === view) {
                            webView = null
                            warmedAtMillis = 0L
                        }
                        val pendingSnapshot = pendingFetches.entries.toList()
                        pendingSnapshot.forEach { (id, def) ->
                            pendingFetches.remove(id)?.complete(
                                FetchOutcome(-1, "", "렌더러 재시작 필요")
                            )
                        }
                        try {
                            view?.destroy()
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    return false
                }
            }

            wv.loadUrl(WARMUP_URL)
            // 페이지 로드 완료를 기다리되, 지연 리소스가 있더라도 타임아웃 후 쿠키 상태를 확인합니다.
            withTimeoutOrNull(WARMUP_PAGE_TIMEOUT_MS) { pageFinished.await() }

            // 네이버 fin.land 는 페이지 로드 직후 1~2초 사이에 NNB/NAC/BUC 쿠키를 세팅합니다.
            val waitDeadline = System.currentTimeMillis() + COOKIE_WAIT_MAX_MS
            while (System.currentTimeMillis() < waitDeadline) {
                val cookies = cookieManager.getCookie(FIN_ORIGIN).orEmpty()
                if (cookies.contains("NNB=") || cookies.contains("BUC=")) {
                    syncPreferences.cachedCookieHeader = cookies
                    break
                }
                delay(250L)
            }
            val finalCookies = cookieManager.getCookie(FIN_ORIGIN).orEmpty()
            if (finalCookies.isNotBlank()) {
                syncPreferences.cachedCookieHeader = finalCookies
            }
            // 초기 스크립트 텔레메트리가 안정될 수 있도록 짧은 여유 대기
            delay(400L)
            return wv
        } catch (_: Exception) {
            try {
                wv.stopLoading()
                wv.destroy()
            } catch (_: Exception) {
            }
            return null
        }
    }

    private fun shouldBlockDuringWarmup(url: String): Boolean {
        if (url.isBlank()) return false
        val lower = url.lowercase()
        // 실제 API 요청·HTML·JS·쿠키/보안 스크립트는 반드시 통과시킵니다.
        if (lower.contains("/front-api/")) return false
        val pathPart = lower.substringBefore("?")
        if (pathPart.endsWith(".png") ||
            pathPart.endsWith(".jpg") ||
            pathPart.endsWith(".jpeg") ||
            pathPart.endsWith(".webp") ||
            pathPart.endsWith(".gif") ||
            pathPart.endsWith(".ico") ||
            pathPart.endsWith(".woff") ||
            pathPart.endsWith(".woff2") ||
            pathPart.endsWith(".ttf")
        ) {
            return true
        }
        // 지도 타일 및 배너 이미지 차단으로 워밍 시간·트래픽 절감
        if (lower.contains("map.pstatic.net/") || lower.contains("landthumb-phinf.pstatic.net/")) {
            return true
        }
        return false
    }

    private fun scheduleIdleCleanup() {
        idleCleanupJob?.cancel()
        idleCleanupJob = bridgeScope.launch {
            delay(IDLE_CLEANUP_MS)
            sessionMutex.withLock {
                if (pendingFetches.isEmpty()) {
                    destroyWebViewLocked()
                }
            }
        }
    }

    private fun destroyWebViewLocked() {
        idleCleanupJob?.cancel()
        idleCleanupJob = null
        val old = webView
        webView = null
        warmedAtMillis = 0L
        if (old != null) {
            try {
                old.removeJavascriptInterface(JS_BRIDGE_NAME)
                old.stopLoading()
                old.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildFetchJs(
        requestId: String,
        method: String,
        url: String,
        jsonBody: String?
    ): String {
        val quotedId = JSONObject.quote(requestId)
        val quotedMethod = JSONObject.quote(method)
        val quotedUrl = JSONObject.quote(url)
        val quotedBody = if (jsonBody != null) JSONObject.quote(jsonBody) else "null"

        return """
            (function() {
              var reqId = $quotedId;
              var bodyStr = $quotedBody;
              var headers = {
                'accept': 'application/json, text/plain, */*',
                'accept-language': 'ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7'
              };
              var opts = {
                method: $quotedMethod,
                credentials: 'include',
                cache: 'no-store',
                headers: headers
              };
              if (bodyStr !== null) {
                headers['content-type'] = 'application/json';
                opts.body = bodyStr;
              }
              fetch($quotedUrl, opts)
                .then(function(res) {
                  return res.text().then(function(txt) {
                    if (window.$JS_BRIDGE_NAME) {
                      window.$JS_BRIDGE_NAME.onFetchResult(reqId, res.status, txt || '', '');
                    }
                  });
                })
                .catch(function(err) {
                  if (window.$JS_BRIDGE_NAME) {
                    var msg = (err && err.message) ? String(err.message) : String(err);
                    window.$JS_BRIDGE_NAME.onFetchResult(reqId, -1, '', msg);
                  }
                });
            })();
        """.trimIndent()
    }

    private inner class JsFetchBridge {
        @JavascriptInterface
        fun onFetchResult(requestId: String, status: Int, body: String, error: String) {
            pendingFetches.remove(requestId)?.complete(
                FetchOutcome(
                    statusCode = status,
                    body = body,
                    errorMessage = error
                )
            )
        }
    }

    companion object {
        const val FIN_ORIGIN = "https://fin.land.naver.com"
        private const val WARMUP_URL = "$FIN_ORIGIN/map"
        private const val JS_BRIDGE_NAME = "__FinLandBridge"

        private const val WARMUP_PAGE_TIMEOUT_MS = 10_000L
        private const val COOKIE_WAIT_MAX_MS = 3_000L
        private const val FETCH_TIMEOUT_MS = 20_000L
        private const val SESSION_TTL_MS = 15L * 60 * 1000
        private const val FRESH_SESSION_WINDOW_MS = 5L * 60 * 1000
        private const val IDLE_CLEANUP_MS = 45_000L
    }
}
