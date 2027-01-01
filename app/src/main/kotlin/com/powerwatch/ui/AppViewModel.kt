package com.powerwatch.ui

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.powerwatch.PowerWatchApp
import com.powerwatch.cloud.CloudConfig
import com.powerwatch.cloud.CloudSync
import com.powerwatch.cloud.TuyaCloudClient
import com.powerwatch.cloud.TuyaCloudException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.LiveState
import com.powerwatch.service.PollerService
import com.powerwatch.tuya.DiscoveredDevice
import com.powerwatch.tuya.DpDecoder
import com.powerwatch.tuya.DpProfile
import com.powerwatch.tuya.PowerSample
import com.powerwatch.tuya.TuyaDiscovery
import com.powerwatch.tuya.TuyaEndpoint
import com.powerwatch.tuya.TuyaLocalClient
import com.powerwatch.tuya.TuyaProtocolException
import com.powerwatch.tuya.TuyaVersion
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

data class TestResult(val dps: Map<String, Any?>, val sample: PowerSample, val profile: DpProfile)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PowerWatchApp
    val repo = app.repo
    val settings = app.settings
    val live = LiveState.state

    val devices = repo.devices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<DeviceEntity>())

    val cloud = app.cloud

    private val _sync = MutableStateFlow<String?>(null)
    /** Progress / result message of the last cloud sync, null when idle. */
    val syncMessage: StateFlow<String?> = _sync
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    fun syncCloud(device: DeviceEntity) {
        val cfg = cloud.load()
        if (cfg == null) { _sync.value = "Add your Tuya cloud keys in Settings first."; return }
        if (_syncing.value) return
        _syncing.value = true
        _sync.value = "Syncing…"
        viewModelScope.launch {
            _sync.value = try {
                val r = withContext(Dispatchers.IO) { CloudSync(repo, TuyaCloudClient(cfg.host, cfg.accessId, cfg.accessSecret)).run(device, cloud.syncedThrough(device.id)) }
                cloud.setLastSync(device.id, System.currentTimeMillis())
                app.meterAlerts.check()
                if (r.throughMs > 0) cloud.setSyncedThrough(device.id, r.throughMs)
                if (r.calls == 0) "Already up to date. History is filled through yesterday."
                else if (r.rows == 0) "Cloud returned no history for this device (it may keep logs for 7 days only). ${r.calls} call(s)."
                else "Synced ${r.hours} hours over ${r.days} days from ${r.rows} readings · ${r.calls} cloud call(s)."
            } catch (e: TuyaCloudException) {
                e.message ?: "Cloud error"
            } catch (e: Exception) {
                "Could not reach the cloud: ${e.message ?: e.javaClass.simpleName}"
            }
            _syncing.value = false
        }
    }

    /** Finds the meter on the phone's current Wi-Fi by scanning the subnet; null if not found. */
    suspend fun findMeterIp(deviceId: String, localKey: String, version: TuyaVersion): String? =
        com.powerwatch.tuya.SubnetScanner.findDevice(app, deviceId, localKey, version)

    /** Fetches the device's local key with the saved Tuya cloud keys. */
    suspend fun fetchLocalKey(deviceId: String): Result<com.powerwatch.cloud.CloudDeviceInfo> {
        val cfg = cloud.load() ?: return Result.failure(IllegalStateException("Add your Tuya cloud keys in Settings first."))
        return try {
            Result.success(withContext(Dispatchers.IO) { com.powerwatch.cloud.CloudDevice.fetch(TuyaCloudClient(cfg.host, cfg.accessId, cfg.accessSecret), deviceId.trim()) })
        } catch (e: TuyaCloudException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not reach the cloud: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    /** Saves keys after proving they work by fetching a token. Returns a user-facing message. */
    suspend fun saveCloud(config: CloudConfig): String = try {
        withContext(Dispatchers.IO) { TuyaCloudClient(config.host.trim().removePrefix("https://").trimEnd('/'), config.accessId.trim(), config.accessSecret.trim()).checkCredentials() }
        cloud.save(config)
        "Connected. Keys saved on this phone."
    } catch (e: TuyaCloudException) {
        e.message ?: "Cloud rejected the keys"
    } catch (e: Exception) {
        "Could not reach the cloud: ${e.message ?: e.javaClass.simpleName}"
    }

    fun setReport(enabled: Boolean, minute: Int) {
        settings.setReportEnabled(enabled)
        settings.setReportMinute(minute)
        com.powerwatch.service.ReportAlarm.schedule(app)
    }

    suspend fun sendReportNow(): String = try {
        com.powerwatch.service.ReportSender.send(app)
        "Report sent to ${settings.alertEmail.value}."
    } catch (e: Exception) {
        "Could not send the report: ${e.message ?: e.javaClass.simpleName}"
    }

    fun setPoller(on: Boolean) {
        if (on) PollerService.start(app) else PollerService.stop(app)
    }

    fun setInterval(sec: Int) = settings.setIntervalSec(sec)

    fun setDeviceEnabled(id: String, enabled: Boolean) = viewModelScope.launch { repo.setEnabled(id, enabled) }

    fun setMeterCount(id: String, count: Int) = viewModelScope.launch { repo.setMeterCount(id, count) }
    fun saveMeterPeriod(p: com.powerwatch.data.MeterPeriodEntity) = viewModelScope.launch { repo.saveMeterPeriod(p); app.meterAlerts.check() }
    fun saveMeter(m: com.powerwatch.data.MeterEntity, period: com.powerwatch.data.MeterPeriodEntity?) = viewModelScope.launch {
        repo.saveMeter(m)
        period?.let { repo.saveMeterPeriod(it) }
        app.meterAlerts.check()
    }

    /** Saves the address and proves it works by sending a message. Returns a user-facing result. */
    suspend fun saveAlertEmail(to: String): String {
        settings.setAlertEmail(to)
        if (to.isBlank()) return "Email alerts are off."
        return try {
            withContext(Dispatchers.IO) { com.powerwatch.service.Mailer.send(to.trim(), "PowerWatch test email", "Email alerts are working. You will get a message here when a meter reaches its soft alarm, alarm or unit limit.") }
            "Test email sent to ${to.trim()}."
        } catch (e: Exception) {
            "Saved, but the test email failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    fun deleteMeterPeriod(periodId: Long) = viewModelScope.launch { repo.deleteMeterPeriod(periodId) }

    fun remove(id: String) = viewModelScope.launch {
        repo.removeDevice(id)
        LiveState.clear(id)
    }

    suspend fun discover(): List<DiscoveredDevice> {
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("powerwatch-ui-discovery")?.apply { setReferenceCounted(false); acquire() }
        return try { TuyaDiscovery.discover(7000) } finally { lock?.release() }
    }

    /** Connects once, reads the data points and works out which one carries power. */
    suspend fun test(ip: String, id: String, key: String, version: TuyaVersion): Result<TestResult> = try {
        val dps = TuyaLocalClient.queryDps(TuyaEndpoint(id, ip, key, version), timeoutMs = 8000)
        var profile = DpProfile()
        var sample = DpDecoder.decode(dps, profile)
        if (sample.powerW == null) {
            DpDecoder.guessPhaseDp(dps)?.let { profile = profile.copy(phaseDp = it); sample = DpDecoder.decode(dps, profile) }
        }
        Result.success(TestResult(dps, sample, profile))
    } catch (e: Exception) {
        Result.failure(Exception(explain(e), e))
    }

    fun save(name: String, id: String, ip: String, key: String, version: TuyaVersion, profile: DpProfile, onDone: () -> Unit) {
        viewModelScope.launch {
            repo.addDevice(id, name.ifBlank { "Device" }, ip, key, version, profile)
            onDone()
        }
    }

    private fun explain(e: Exception): String = when (e) {
        is TuyaProtocolException -> e.message ?: "Protocol error"
        is java.net.SocketTimeoutException -> "No answer from the device. Check the IP address and that the phone is on the same Wi-Fi."
        is java.net.ConnectException -> "Could not connect. Check the IP address; the device may be offline."
        is IOException -> e.message ?: "Network error"
        else -> e.message ?: e.javaClass.simpleName
    }
}
