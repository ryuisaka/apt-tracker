package com.naverland.tracker.data.remote

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.naverland.tracker.data.local.SyncPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 네이버 부동산(new.land.naver.com)의 내부 API 는 웹 페이지가 발급받은
 * Authorization(Bearer) 헤더와 세션 쿠키를 요구합니다.
 * 화면에 보이지 않는 WebView 로 페이지를 열어, 페이지가 스스로 보내는 API 요청의 헤더와 쿠키를
 * 받아 두었다가 백그라운드 수집에 같은 세션으로 사용합니다.
 */
class NaverLandSessionBridge(
    private val context: Context,
    private val syncPreferences: SyncPreferences
) {

    data class SessionCredentials(
        val bearerToken: String,
        val cookieHeader: String
    )

    /**
     * @param complexNo 수집하려는 단지. 해당 단지 페이지에서 먼저 시도하고,
     *   토큰을 얻지 못하면(존재하지 않는 단지는 404 로 이동됨) 단지 목록 페이지에서 다시 시도합니다.
     * @return 실패 시 null
     */
    suspend fun refreshSessionCredentials(complexNo: String?): SessionCredentials? {
        if (!complexNo.isNullOrBlank()) {
            captureFromPage("$BASE_URL/complexes/$complexNo")?.let { return it }
        }
        return captureFromPage("$BASE_URL/complexes")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun captureFromPage(pageUrl: String): SessionCredentials? {
        return withTimeoutOrNull(PAGE_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                val deferred = CompletableDeferred<SessionCredentials?>()
                val webView = WebView(context.applicationContext)

                try {
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(webView, true)

                    webView.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        userAgentString = DEFAULT_USER_AGENT
                    }

                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val headers = request?.requestHeaders ?: emptyMap()
                            val authHeader = headers["authorization"]
                                ?: headers["Authorization"]
                                ?: ""
                            if (authHeader.startsWith("Bearer ", ignoreCase = true) && !deferred.isCompleted) {
                                val cookieStr = cookieManager.getCookie(BASE_URL) ?: ""
                                syncPreferences.cachedBearerToken = authHeader
                                if (cookieStr.isNotBlank()) {
                                    syncPreferences.cachedCookieHeader = cookieStr
                                }
                                deferred.complete(
                                    SessionCredentials(
                                        bearerToken = authHeader,
                                        cookieHeader = cookieStr
                                    )
                                )
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            val cookieStr = cookieManager.getCookie(BASE_URL) ?: ""
                            if (cookieStr.isNotBlank()) {
                                syncPreferences.cachedCookieHeader = cookieStr
                            }
                        }
                    }

                    webView.loadUrl(pageUrl)
                    deferred.await()
                } catch (e: Exception) {
                    null
                } finally {
                    try {
                        webView.stopLoading()
                        webView.destroy()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    companion object {
        private const val BASE_URL = "https://new.land.naver.com"
        private const val PAGE_TIMEOUT_MS = 12_000L

        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
