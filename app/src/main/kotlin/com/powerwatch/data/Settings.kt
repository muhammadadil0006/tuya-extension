package com.powerwatch.data

import android.content.Context
import com.powerwatch.BuildConfig
import com.powerwatch.tuya.PowerSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User preferences. The poller switch survives reboots; the notification's Pause button flips it. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _pollerEnabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val pollerEnabled: StateFlow<Boolean> = _pollerEnabled.asStateFlow()

    private val _intervalSec = MutableStateFlow(prefs.getInt(KEY_INTERVAL, DEFAULT_INTERVAL_SEC))
    val intervalSec: StateFlow<Int> = _intervalSec.asStateFlow()

    private val _alerts = MutableStateFlow(prefs.getBoolean(KEY_ALERTS, true))
    /** Pop a notification when a device goes offline/online or its breaker is switched. */
    val alertsEnabled: StateFlow<Boolean> = _alerts.asStateFlow()

    private val _sleepScreenOff = MutableStateFlow(prefs.getBoolean(KEY_SLEEP, false))
    /** Pause polling while the screen is off. Off by default: it also pauses offline alerts. */
    val sleepWhenScreenOff: StateFlow<Boolean> = _sleepScreenOff.asStateFlow()

    private val _voice = MutableStateFlow(prefs.getBoolean(KEY_VOICE, false))
    /** Speak aloud when the breaker is switched on/off. */
    val voiceEnabled: StateFlow<Boolean> = _voice.asStateFlow()
    private val _voiceOffline = MutableStateFlow(prefs.getBoolean(KEY_VOICE_OFFLINE, true))
    /** Also speak when the breaker stops answering, which is how most power cuts show up. */
    val voiceOffline: StateFlow<Boolean> = _voiceOffline.asStateFlow()
    fun setVoiceOffline(on: Boolean) { prefs.edit().putBoolean(KEY_VOICE_OFFLINE, on).apply(); _voiceOffline.value = on }
    private val _voiceRepeats = MutableStateFlow(prefs.getInt(KEY_VOICE_REPEATS, DEFAULT_VOICE_REPEATS))
    /** How many times the announcement is spoken. */
    val voiceRepeats: StateFlow<Int> = _voiceRepeats.asStateFlow()
    private val _voiceGapSec = MutableStateFlow(prefs.getInt(KEY_VOICE_GAP, DEFAULT_VOICE_GAP_SEC))
    /** Pause between repeats, in seconds. */
    val voiceGapSec: StateFlow<Int> = _voiceGapSec.asStateFlow()
    fun setVoiceRepeats(n: Int) { val v = n.coerceIn(1, 10); prefs.edit().putInt(KEY_VOICE_REPEATS, v).apply(); _voiceRepeats.value = v }
    fun setVoiceGapSec(n: Int) { val v = n.coerceIn(1, 60); prefs.edit().putInt(KEY_VOICE_GAP, v).apply(); _voiceGapSec.value = v }

    private val _alertEmail = MutableStateFlow(prefs.getString(KEY_ALERT_EMAIL, null) ?: BuildConfig.ALERT_EMAIL_TO.ifBlank { BuildConfig.SMTP_USER })
    /** Where unit alarms are emailed; blank switches email off. */
    val alertEmail: StateFlow<String> = _alertEmail.asStateFlow()
    fun setAlertEmail(to: String) { val v = to.trim(); prefs.edit().putString(KEY_ALERT_EMAIL, v).apply(); _alertEmail.value = v }

    private val _report = MutableStateFlow(prefs.getBoolean(KEY_REPORT, false))
    /** Email a usage report every day at [reportMinute]. */
    val reportEnabled: StateFlow<Boolean> = _report.asStateFlow()
    private val _reportMinute = MutableStateFlow(prefs.getInt(KEY_REPORT_MINUTE, DEFAULT_REPORT_MINUTE))
    /** Time of the daily report, in minutes after midnight. */
    val reportMinute: StateFlow<Int> = _reportMinute.asStateFlow()
    fun setReportEnabled(on: Boolean) { prefs.edit().putBoolean(KEY_REPORT, on).apply(); _report.value = on }
    fun setReportMinute(m: Int) { val v = m.coerceIn(0, 1439); prefs.edit().putInt(KEY_REPORT_MINUTE, v).apply(); _reportMinute.value = v }

    fun setVoiceEnabled(on: Boolean) { prefs.edit().putBoolean(KEY_VOICE, on).apply(); _voice.value = on }

    fun setAlertsEnabled(on: Boolean) { prefs.edit().putBoolean(KEY_ALERTS, on).apply(); _alerts.value = on }
    fun setSleepWhenScreenOff(on: Boolean) { prefs.edit().putBoolean(KEY_SLEEP, on).apply(); _sleepScreenOff.value = on }

    fun setPollerEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _pollerEnabled.value = on
    }

    fun setIntervalSec(sec: Int) {
        val v = sec.coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC)
        prefs.edit().putInt(KEY_INTERVAL, v).apply()
        _intervalSec.value = v
    }

    companion object {
        const val DEFAULT_INTERVAL_SEC = 30
        const val DEFAULT_VOICE_REPEATS = 3
        const val DEFAULT_VOICE_GAP_SEC = 3
        const val MIN_INTERVAL_SEC = 10
        const val MAX_INTERVAL_SEC = 300
        private const val KEY_ENABLED = "poller_enabled"
        private const val KEY_INTERVAL = "interval_sec"
        private const val KEY_ALERTS = "alerts_enabled"
        private const val KEY_VOICE_REPEATS = "voice_repeats"
        private const val KEY_VOICE_GAP = "voice_gap_sec"
        private const val KEY_VOICE = "voice_enabled"
        private const val KEY_VOICE_OFFLINE = "voice_offline"
        private const val KEY_ALERT_EMAIL = "alert_email"
        const val DEFAULT_REPORT_MINUTE = 21 * 60
        private const val KEY_REPORT = "report_enabled"
        private const val KEY_REPORT_MINUTE = "report_minute"
        private const val KEY_SLEEP = "sleep_screen_off"
    }
}

/** Latest poll outcome per device, shared between the service and the UI (same process). */
data class DeviceLive(
    val sample: PowerSample? = null,
    val lastOkTs: Long? = null,
    val error: String? = null,
    /** Last raw data points – lets the UI show unmapped DPs so a profile can be fixed. */
    val raw: Map<String, Any?> = emptyMap(),
)

object LiveState {
    private val _state = MutableStateFlow<Map<String, DeviceLive>>(emptyMap())
    val state: StateFlow<Map<String, DeviceLive>> = _state.asStateFlow()

    fun ok(id: String, sample: PowerSample, ts: Long, raw: Map<String, Any?> = emptyMap()) {
        _state.value = _state.value + (id to DeviceLive(sample, ts, null, raw))
    }

    fun failed(id: String, message: String) {
        val prev = _state.value[id]
        _state.value = _state.value + (id to (prev ?: DeviceLive()).copy(error = message))
    }

    fun clear(id: String) { _state.value = _state.value - id }
    fun clearAll() { _state.value = emptyMap() }
}
