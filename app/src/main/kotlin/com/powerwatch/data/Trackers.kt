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

/** Reports a breaker switch flip: returns the new state only when it differs from the last known one. */
class SwitchTracker(private var state: Boolean? = null) {
    fun update(now: Boolean?): Boolean? {
        if (now == null) return null
        val was = state
        state = now
        return if (was != null && was != now) now else null
    }
}
