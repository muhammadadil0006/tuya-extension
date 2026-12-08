package com.powerwatch.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.powerwatch.PowerWatchApp
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.ConnectionTracker
import com.powerwatch.data.EventText
import com.powerwatch.data.EventType
import com.powerwatch.data.LiveState
import com.powerwatch.data.SwitchTracker
import java.text.DateFormat
import java.util.Date
import com.powerwatch.tuya.DpDecoder
import com.powerwatch.tuya.DpProfile
import com.powerwatch.tuya.TuyaDiscovery
import com.powerwatch.tuya.TuyaEndpoint
import com.powerwatch.tuya.TuyaSession
import com.powerwatch.tuya.TuyaProtocolException
import com.powerwatch.tuya.TuyaVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Foreground service that polls every enabled device each N seconds, stores the readings and keeps
 * the live-power notification up to date. Starting it turns the poller "on"; the notification's
 * Pause button (or [stop]) turns it "off" and the choice survives reboots.
 */
class PollerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private lateinit var notifier: Notifier
    private var voice: VoiceAnnouncer? = null

    private val failures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val lastDiscovery = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var lastPrune = 0L
    private val connection = java.util.concurrent.ConcurrentHashMap<String, ConnectionTracker>()

    @Volatile private var screenOn = true
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action != Intent.ACTION_SCREEN_OFF
        }
    }

    /** A new Wi-Fi network means the meter may have a new address: allow an immediate re-scan. */
    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) { lastDiscovery.clear() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifier = Notifier(this)
        screenOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).registerDefaultNetworkCallback(netCallback) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as PowerWatchApp
        if (intent?.action == ACTION_STOP) {
            app.settings.setPollerEnabled(false)
            loop?.cancel()
            LiveState.clearAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        app.settings.setPollerEnabled(true)
        val first = notifier.build(NotificationContent("PowerWatch", "Starting…"))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifier.ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifier.ID, first)
        }
        if (loop?.isActive != true) loop = scope.launch { runLoop(app) }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(netCallback) }
        voice?.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runLoop(app: PowerWatchApp) {
        val repo = app.repo
        val jobs = HashMap<String, Pair<DeviceEntity, Job>>()
        try {
            while (scope.isActive) {
                if (app.settings.sleepWhenScreenOff.value && !screenOn) {
                    // Screen is off and the user asked us to rest: drop connections, keep the service alive.
                    if (jobs.isNotEmpty()) {
                        jobs.values.forEach { it.second.cancel() }
                        jobs.clear()
                        connection.clear()
                        failures.clear()
                        notifier.update(NotificationContent("PowerWatch", "Sleeping while the screen is off"))
                    }
                    delay(1_000)
                    continue
                }
                val devices = repo.allDevices().filter { it.enabled }
                val ids = devices.map { it.id }.toSet()
                for ((id, entry) in jobs.toMap()) {
                    val current = devices.firstOrNull { it.id == id }
                    if (current == null || !sameConnection(current, entry.first)) {
                        entry.second.cancel()
                        jobs.remove(id)
                        if (current == null) { failures.remove(id); connection.remove(id); LiveState.clear(id) }
                    }
                }
                for (d in devices) {
                    if (jobs[d.id]?.second?.isActive != true) {
                        jobs[d.id] = d to scope.launch { runDevice(app, d) }
                    }
                }
                publish(app, devices.filter { it.id in ids })
                val now = System.currentTimeMillis()
                if (now - lastPrune > 3_600_000L) { repo.prune(); lastPrune = now }
                delay(5_000)
            }
        } finally {
            jobs.values.forEach { it.second.cancel() }
        }
    }

    private fun sameConnection(a: DeviceEntity, b: DeviceEntity) =
        a.ip == b.ip && a.localKey == b.localKey && a.version == b.version && a.profileJson == b.profileJson

    /** Keeps one device connected for as long as it is enabled; reconnects with back-off on failure. */
    private suspend fun runDevice(app: PowerWatchApp, device: DeviceEntity) {
        val tracker = connection.getOrPut(device.id) {
            val last = app.repo.lastEventType(device.id, EventType.CONNECTION)
            ConnectionTracker(
                online = when (last) { EventType.OFFLINE -> false; EventType.ONLINE -> true; else -> null },
                startedAt = System.currentTimeMillis(),
            )
        }
        val switch = SwitchTracker(
            when (app.repo.lastEventType(device.id, EventType.SWITCH)) { EventType.SWITCH_OFF -> false; EventType.SWITCH_ON -> true; else -> null }
        )
        while (currentCoroutineContext().isActive) {
            try {
                val ep = TuyaEndpoint(device.id, device.ip, device.localKey, TuyaVersion.parse(device.version))
                kotlinx.coroutines.runInterruptible(Dispatchers.IO) { TuyaSession.open(ep) }.use { session ->
                    failures.remove(device.id)
                    handleConnection(app, device, tracker.onSuccess(System.currentTimeMillis()), tracker)
                    listen(app, device, session, tracker, switch)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val n = (failures[device.id] ?: 0) + 1
                failures[device.id] = n
                LiveState.failed(device.id, describe(e))
                handleConnection(app, device, tracker.onFailure(System.currentTimeMillis()), tracker)
                if (e is IOException && n >= 2) rediscover(app, device)
                val backoffSec = minOf(10L shl (n - 1).coerceAtMost(5), 120L)
                delay(backoffSec * 1000L)
            }
        }
    }

    /** Reads pushes from an open session, records a sample every polling interval, sends heartbeats. */
    private suspend fun listen(
        app: PowerWatchApp, device: DeviceEntity, session: TuyaSession,
        tracker: ConnectionTracker, switch: SwitchTracker,
    ) {
        val repo = app.repo
        val profile = DpProfile.fromJson(device.profileJson)
        var lastRecord = 0L
        var lastBeat = System.currentTimeMillis()
        var dirty = true
        while (currentCoroutineContext().isActive) {
            val changed = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { session.poll(2_000) }
            val now = System.currentTimeMillis()
            if (changed) dirty = true
            if (now - session.lastRxMs < 20_000L) handleConnection(app, device, tracker.onSuccess(now), tracker)
            if (now - session.lastRxMs > 45_000L) throw IOException("Connection lost (no data from device)")
            if (now - lastBeat > 8_000L) {
                kotlinx.coroutines.runInterruptible(Dispatchers.IO) { session.heartbeat() }
                lastBeat = now
            }
            if (dirty) {
                val sample = DpDecoder.decode(session.dps, profile)
                switch.update(sample.switchOn)?.let { on ->
                    raiseEvent(app, device, if (on) EventType.SWITCH_ON else EventType.SWITCH_OFF, null, now)
                }
                if (sample.powerW != null || sample.energyKwh != null) {
                    LiveState.ok(device.id, sample, now, LinkedHashMap(session.dps))
                    if (now - lastRecord >= app.settings.intervalSec.value * 1000L - 500L) {
                        repo.record(repo.allDevices().firstOrNull { it.id == device.id } ?: device, sample, now)
                        lastRecord = now
                        dirty = false
                    }
                } else {
                    dirty = false
                }
            }
        }
    }

    private suspend fun handleConnection(app: PowerWatchApp, device: DeviceEntity, change: ConnectionTracker.Change?, tracker: ConnectionTracker) {
        when (change) {
            ConnectionTracker.Change.WENT_OFFLINE ->
                raiseEvent(app, device, EventType.OFFLINE, "No response since ${clock(tracker.lastSeen)}", tracker.lastSeen)
            ConnectionTracker.Change.CAME_ONLINE ->
                raiseEvent(app, device, EventType.ONLINE, null, System.currentTimeMillis())
            null -> Unit
        }
    }

    /** Writes the event to the list and, if alerts are on, shows a heads-up notification. */
    private suspend fun raiseEvent(app: PowerWatchApp, device: DeviceEntity, type: String, detail: String?, ts: Long) {
        val fresh = app.repo.allDevices().firstOrNull { it.id == device.id } ?: device
        app.repo.addEvent(fresh, type, detail, ts)
        if (app.settings.voiceEnabled.value && (type == EventType.SWITCH_OFF || type == EventType.SWITCH_ON)) {
            val v = voice ?: VoiceAnnouncer(this, { app.settings.voiceRepeats.value }, { app.settings.voiceGapSec.value }).also { voice = it }
            v.announce(type)
        }
        if (app.settings.alertsEnabled.value) {
            notifier.alert(device.id, EventText.alertTitle(fresh.name, type), detail ?: EventText.title(type) + " at " + clock(System.currentTimeMillis()))
        }
    }

    private fun clock(ts: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ts))

    /** The router may have handed the device a new IP: listen for its UDP announcement and update. */
    private suspend fun rediscover(app: PowerWatchApp, device: DeviceEntity) {
        val now = System.currentTimeMillis()
        if (now - (lastDiscovery[device.id] ?: 0L) < 5 * 60_000L) return
        lastDiscovery[device.id] = now
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("powerwatch-discovery")?.apply { setReferenceCounted(false); acquire() }
        try {
            val newIp = TuyaDiscovery.discover(5000).firstOrNull { it.deviceId == device.id }?.ip
                ?: com.powerwatch.tuya.SubnetScanner.findDevice(applicationContext, device.id, device.localKey, runCatching { com.powerwatch.tuya.TuyaVersion.parse(device.version) }.getOrDefault(com.powerwatch.tuya.TuyaVersion.V35))
                ?: return
            if (newIp != device.ip) {
                app.repo.setIp(device.id, newIp)
            }
        } finally {
            lock?.release()
        }
    }

    private suspend fun publish(app: PowerWatchApp, devices: List<DeviceEntity>) {
        val live = LiveState.state.value
        val statuses = devices.map { d ->
            val l = live[d.id]
            DeviceStatus(
                name = d.name,
                powerW = l?.sample?.powerW,
                currentA = l?.sample?.currentA,
                voltageV = l?.sample?.voltageV,
                todayKwh = app.repo.todayKwh(d.id),
                online = (failures[d.id] ?: 0) == 0 && l?.lastOkTs != null,
                lastOkTs = l?.lastOkTs,
            )
        }
        notifier.update(NotificationText.build(statuses))
    }

    private fun describe(e: Exception): String = when (e) {
        is TuyaProtocolException -> e.message ?: "Protocol error"
        is java.net.SocketTimeoutException -> "Device did not answer (timeout)"
        is java.net.ConnectException -> "Cannot connect to device"
        is IOException -> e.message ?: "Network error"
        else -> e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
    }

    companion object {
        const val ACTION_STOP = "com.powerwatch.action.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PollerService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PollerService::class.java).setAction(ACTION_STOP))
        }
    }
}
