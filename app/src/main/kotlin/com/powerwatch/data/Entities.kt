package com.powerwatch.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val ip: String,
    /** Tuya local key (16 chars). Stored in the app's private storage only. */
    val localKey: String,
    val version: String,
    val profileJson: String,
    val enabled: Boolean = true,
    /** Last cumulative kWh counter we saw, used to compute usage deltas across polls. */
    val lastCounterKwh: Double? = null,
    /** Last reverse (exported) energy counter in kWh. */
    val lastReverseKwh: Double? = null,
    /** When [lastCounterKwh] was read; lets a gap in monitoring be spread over the hours it covered. */
    val lastCounterTs: Long? = null,
    val createdAt: Long,
    /** How many electricity meters the user switches between; 0 until they set it. */
    val meterCount: Int = 0,
)

/** Optional details of one electricity meter. Thresholds are in units (kWh); null switches one off. */
@Entity(tableName = "meters", primaryKeys = ["deviceId", "meterNo"])
data class MeterEntity(
    val deviceId: String,
    val meterNo: Int,
    /** Reference number printed on the electricity bill. */
    val referenceId: String? = null,
    val softUnits: Int? = DEFAULT_SOFT,
    val alarmUnits: Int? = DEFAULT_ALARM,
    val limitUnits: Int? = DEFAULT_LIMIT,
    /** Day of the month (1-31) this meter is switched on. */
    val onDay: Int? = null,
    /** Day of the month it is switched off. */
    val offDay: Int? = null,
    /** Times of day it is switched on and off, in minutes after midnight. */
    val onMinute: Int = 0,
    val offMinute: Int = 0,
    /** Day of the month the biller reads it. A new bill cycle starts on that day. */
    val readDay: Int? = null,
    /** Date (yyyy-MM-dd) of the reading at which [readingUnits] was noted. */
    val readingDay: String? = null,
    /** Number the meter showed at that reading. */
    val readingUnits: Double? = null,
    /** Highest [UnitLevel] already announced for the current cycle, so each alert fires once. */
    val alertedLevel: Int = UnitLevel.NONE,
    /** Highest [UnitLevel] already emailed; lags [alertedLevel] until the mail goes through. */
    val emailedLevel: Int = UnitLevel.NONE,
) {
    /** Day of the month a new cycle starts: the reading, or else the day the meter is switched on. */
    val cycleDay: Int? get() = readDay ?: onDay
    val hasSwitchDays: Boolean get() = onDay != null && offDay != null

    companion object {
        const val DEFAULT_SOFT = 150
        const val DEFAULT_ALARM = 180
        const val DEFAULT_LIMIT = 200
    }
}

/** How far a meter's usage has got, in rising order of urgency. */
object UnitLevel {
    const val NONE = 0
    const val SOFT = 1
    const val ALARM = 2
    const val LIMIT = 3
}

/** Raw sample, kept for [Retention.RAW_MS]. Feeds the 1-hour graph. */
@Entity(tableName = "readings", indices = [Index("deviceId", "ts")])
data class ReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val ts: Long,
    val powerW: Double,
    val currentA: Double?,
    val voltageV: Double?,
    val energyKwh: Double?,
)

/** One-minute aggregate, kept for [Retention.MINUTE_MS]. */
@Entity(tableName = "minutes", primaryKeys = ["deviceId", "minuteTs"])
data class MinuteEntity(
    val deviceId: String,
    val minuteTs: Long,
    val sumPowerW: Double,
    val maxPowerW: Double,
    val samples: Int,
) {
    val avgPowerW: Double get() = if (samples == 0) 0.0 else sumPowerW / samples
}

/** Energy used per local calendar day (yyyy-MM-dd). Kept forever; month totals are sums of these. */
@Entity(tableName = "daily", primaryKeys = ["deviceId", "day"])
data class DailyEntity(
    val deviceId: String,
    val day: String,
    val kwh: Double,
    val peakW: Double,
    val reverseKwh: Double = 0.0,
    /** One of [Source]: live reading, cloud backfill, or estimated by spreading a gap. */
    val source: Int = Source.LIVE,
)

/** Energy per local clock hour. Kept forever; drives the 24 h graph and the high-usage summary. */
@Entity(tableName = "hourly", primaryKeys = ["deviceId", "hourTs"])
data class HourlyEntity(
    val deviceId: String,
    /** Epoch millis of the start of the local hour. */
    val hourTs: Long,
    val kwh: Double,
    val reverseKwh: Double = 0.0,
    val sumPowerW: Double = 0.0,
    val maxPowerW: Double = 0.0,
    val samples: Int = 0,
    val source: Int = Source.LIVE,
) {
    val avgPowerW: Double get() = if (samples == 0) kwh * 1000.0 else sumPowerW / samples
}

object Source {
    const val LIVE = 0
    const val CLOUD = 1
    const val ESTIMATED = 2
}

/** A connection or breaker-switch change, shown in the notifications list. */
@Entity(tableName = "events", indices = [Index("ts"), Index("deviceId", "ts")])
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val deviceName: String,
    val ts: Long,
    /** One of [EventType]. */
    val type: String,
    val detail: String? = null,
)

object EventType {
    const val OFFLINE = "OFFLINE"
    const val ONLINE = "ONLINE"
    const val SWITCH_OFF = "SWITCH_OFF"
    const val SWITCH_ON = "SWITCH_ON"
    const val UNITS_SOFT = "UNITS_SOFT"
    const val UNITS_ALARM = "UNITS_ALARM"
    const val UNITS_LIMIT = "UNITS_LIMIT"
    val CONNECTION = listOf(OFFLINE, ONLINE)
    val SWITCH = listOf(SWITCH_OFF, SWITCH_ON)
}

data class MonthTotal(val month: String, val kwh: Double, val peakW: Double)

object Retention {
    const val RAW_MS = 2 * 60 * 60 * 1000L
    const val MINUTE_MS = 30L * 24 * 60 * 60 * 1000L
    const val EVENT_MS = 180L * 24 * 60 * 60 * 1000L
}
