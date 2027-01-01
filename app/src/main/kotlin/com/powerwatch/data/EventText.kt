package com.powerwatch.data

/** Wording for connection and switch events, shared by the alert notifications and the list screen. */
object EventText {
    fun title(type: String): String = when (type) {
        EventType.OFFLINE -> "Went offline"
        EventType.ONLINE -> "Back online"
        EventType.SWITCH_OFF -> "Breaker switched OFF"
        EventType.SWITCH_ON -> "Breaker switched ON"
        EventType.UNITS_SOFT -> "Units warning"
        EventType.UNITS_ALARM -> "Units alarm"
        EventType.UNITS_LIMIT -> "Units limit reached"
        else -> type
    }

    fun alertTitle(deviceName: String, type: String): String = "$deviceName · ${title(type)}"

    fun isBad(type: String) = type in setOf(
        EventType.OFFLINE, EventType.SWITCH_OFF, EventType.UNITS_SOFT, EventType.UNITS_ALARM, EventType.UNITS_LIMIT,
    )
}
