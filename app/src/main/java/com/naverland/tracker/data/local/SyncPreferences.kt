package com.naverland.tracker.data.local

import android.content.Context
import android.content.SharedPreferences
import com.naverland.tracker.util.AlertSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SyncSettingsState(
    val autoSyncEnabled: Boolean = true,
    val syncHour: Int = 9,
    val syncMinute: Int = 0,
    val wifiOnly: Boolean = false,
    val notifyOnSyncComplete: Boolean = true,
    val lastScheduledNextRunMillis: Long = 0L
)

class SyncPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("naver_land_sync_prefs", Context.MODE_PRIVATE)

    private val _settingsFlow = MutableStateFlow(readState())
    val settingsFlow: StateFlow<SyncSettingsState> = _settingsFlow.asStateFlow()

    private fun readState(): SyncSettingsState {
        return SyncSettingsState(
            autoSyncEnabled = prefs.getBoolean(KEY_AUTO_SYNC_ENABLED, true),
            syncHour = prefs.getInt(KEY_SYNC_HOUR, 9),
            syncMinute = prefs.getInt(KEY_SYNC_MINUTE, 0),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false),
            notifyOnSyncComplete = prefs.getBoolean(KEY_NOTIFY_COMPLETE, true),
            lastScheduledNextRunMillis = prefs.getLong(KEY_NEXT_RUN_MILLIS, 0L)
        )
    }

    fun updateAutoSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SYNC_ENABLED, enabled).apply()
        _settingsFlow.value = readState()
    }

    fun updateSyncTime(hour: Int, minute: Int) {
        prefs.edit()
            .putInt(KEY_SYNC_HOUR, hour.coerceIn(0, 23))
            .putInt(KEY_SYNC_MINUTE, minute.coerceIn(0, 59))
            .apply()
        _settingsFlow.value = readState()
    }

    fun updateWifiOnly(wifiOnly: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
        _settingsFlow.value = readState()
    }

    fun updateNotifyOnComplete(notify: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_COMPLETE, notify).apply()
        _settingsFlow.value = readState()
    }

    // --- 변동 알림 조건 ---
    private val _alertSettingsFlow = MutableStateFlow(readAlertSettings())
    val alertSettingsFlow: StateFlow<AlertSettings> = _alertSettingsFlow.asStateFlow()

    private fun readAlertSettings(): AlertSettings {
        return AlertSettings(
            notifyNewListing = prefs.getBoolean(KEY_ALERT_NEW, true),
            notifyPriceDown = prefs.getBoolean(KEY_ALERT_PRICE_DOWN, true),
            notifyRemoved = prefs.getBoolean(KEY_ALERT_REMOVED, false),
            tradeTypes = prefs.getStringSet(KEY_ALERT_TRADE_TYPES, emptySet())?.toSet() ?: emptySet(),
            maxDealPriceManwon = prefs.getLong(KEY_ALERT_MAX_DEAL_PRICE, 0L)
        )
    }

    fun updateAlertSettings(settings: AlertSettings) {
        prefs.edit()
            .putBoolean(KEY_ALERT_NEW, settings.notifyNewListing)
            .putBoolean(KEY_ALERT_PRICE_DOWN, settings.notifyPriceDown)
            .putBoolean(KEY_ALERT_REMOVED, settings.notifyRemoved)
            .putStringSet(KEY_ALERT_TRADE_TYPES, settings.tradeTypes)
            .putLong(KEY_ALERT_MAX_DEAL_PRICE, settings.maxDealPriceManwon.coerceAtLeast(0L))
            .apply()
        _alertSettingsFlow.value = readAlertSettings()
    }

    fun updateNextRunMillis(nextRunMillis: Long) {
        prefs.edit().putLong(KEY_NEXT_RUN_MILLIS, nextRunMillis).apply()
        _settingsFlow.value = readState()
    }

    var cachedBearerToken: String
        get() = prefs.getString(KEY_BEARER_TOKEN, "") ?: ""
        set(value) = prefs.edit()
            .putString(KEY_BEARER_TOKEN, value)
            .putLong(KEY_BEARER_TOKEN_AT, System.currentTimeMillis())
            .apply()

    /** 현재 토큰을 발급받은 시각. 토큰이 없으면 0. */
    val bearerTokenObtainedAt: Long
        get() = if (cachedBearerToken.isBlank()) 0L else prefs.getLong(KEY_BEARER_TOKEN_AT, 0L)

    var cachedCookieHeader: String
        get() = prefs.getString(KEY_COOKIE_HEADER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_COOKIE_HEADER, value).apply()

    /** 최초 실행 시 예시 단지를 한 번 등록했는지 (또는 사용자가 이미 다른 단지를 등록했는지) */
    var isDefaultComplexHandled: Boolean
        get() = prefs.getBoolean(KEY_DEFAULT_COMPLEX_HANDLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DEFAULT_COMPLEX_HANDLED, value).apply()

    /** 전체 단지 동기화가 마지막으로 모두 성공한 시각. 같은 시각의 중복 자동 실행을 건너뛰는 데 사용 */
    var lastFullSyncSucceededAt: Long
        get() = prefs.getLong(KEY_LAST_FULL_SYNC_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_FULL_SYNC_AT, value).apply()

    companion object {
        private const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
        private const val KEY_SYNC_HOUR = "sync_hour"
        private const val KEY_SYNC_MINUTE = "sync_minute"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_NOTIFY_COMPLETE = "notify_complete"
        private const val KEY_NEXT_RUN_MILLIS = "next_run_millis"
        private const val KEY_ALERT_NEW = "alert_new_listing"
        private const val KEY_ALERT_PRICE_DOWN = "alert_price_down"
        private const val KEY_ALERT_REMOVED = "alert_removed"
        private const val KEY_ALERT_TRADE_TYPES = "alert_trade_types"
        private const val KEY_ALERT_MAX_DEAL_PRICE = "alert_max_deal_price_manwon"
        private const val KEY_BEARER_TOKEN = "cached_bearer_token"
        private const val KEY_BEARER_TOKEN_AT = "cached_bearer_token_at"
        private const val KEY_COOKIE_HEADER = "cached_cookie_header"
        private const val KEY_DEFAULT_COMPLEX_HANDLED = "default_complex_handled_v2"
        private const val KEY_LAST_FULL_SYNC_AT = "last_full_sync_succeeded_at"
    }
}
