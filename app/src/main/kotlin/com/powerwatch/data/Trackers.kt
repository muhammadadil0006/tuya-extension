package com.powerwatch.data

/**
 * Turns a stream of "device answered" / "device did not answer" observations into offline and
 * online transitions. A device only counts as offline after [offlineAfterMs] without a good
 * reading, so a single dropped packet or a quick reconnect never raises an alert.
 */
class ConnectionTracker(
    /** Last known state: true online, false offline, null unknown (first run, no history). */
    var online: Boolean? = null,
    startedAt: Long,
    private val offlineAfterMs: Long = 45_000L,
) {
    enum class Change { WENT_OFFLINE, CAME_ONLINE }

    var lastSeen: Long = startedAt
        private set

    fun onSuccess(now: Long): Change? {
        lastSeen = now
        val was = online
        online = true
        return if (was == false) Change.CAME_ONLINE else null
    }

    fun onFailure(now: Long): Change? {
        if (online == false) return null
        if (now - lastSeen < offlineAfterMs) return null
        online = false
        return Change.WENT_OFFLINE
    }

    /** Forget what we knew (e.g. while the service sleeps) so the gap is not mistaken for an outage. */
    fun reset(now: Long) { lastSeen = now }
}

/** How quickly a silent meter is noticed and retried. */
object LinkTiming {
    /** The meter answers each heartbeat, so a healthy link is never quiet for much longer than this. */
    const val HEARTBEAT_MS = 5_000L
    /** Silence after which the connection is presumed dead and re-opened to check. */
    const val SILENT_MS = 15_000L
    /** A session at least this long was healthy: after it drops, reconnect at once before judging. */
    const val HEALTHY_SESSION_MS = 10_000L

    /** Retry fast until the outage is confirmed, then ease off, but stay quick enough to notice power returning. */
    fun retryDelayMs(failures: Int, offline: Boolean): Long =
        if (!offline) 2_000L else minOf(5_000L * failures.coerceAtLeast(1), 15_000L)
}

/** Reports a breaker switch flip: returns the new state only when it differs from the last known one. */
class SwitchTracker(private var state: Boolean? = null) {
    fun update(now: Boolean?): Boolean? {
        if (now == null) return null
        val was = state
        state = now
        return if (was != null && was != now) now else null
    }
}

/**
 * Decides when to say aloud that the power went or came back. A power cut shows up either as the
 * breaker reporting OFF, or as the breaker going silent, or as both a few seconds apart; each cut is
 * spoken once. Silence only counts while the phone is still on the Wi-Fi where it last reached the breaker
 * and that Wi-Fi is working.
 */
class PowerVoice {
    private enum class Cause { SWITCH, SILENCE }
    private var off: Cause? = null

    /** Returns the [EventType] to speak for a breaker flip. */
    fun onSwitch(on: Boolean): String? {
        if (!on) return if (off == null) { off = Cause.SWITCH; EventType.SWITCH_OFF } else { off = Cause.SWITCH; null }
        off = null
        return EventType.SWITCH_ON
    }

    fun onOffline(homeWifiWorks: Boolean): String? {
        if (!homeWifiWorks || off != null) return null
        off = Cause.SILENCE
        return EventType.SWITCH_OFF
    }

    /** After a reported OFF, being reachable again is not enough: wait for the breaker to report ON. */
    fun onOnline(): String? {
        if (off != Cause.SILENCE) return null
        off = null
        return EventType.SWITCH_ON
    }
}
