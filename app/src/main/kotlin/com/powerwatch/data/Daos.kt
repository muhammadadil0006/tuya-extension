package com.powerwatch.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY createdAt")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices WHERE id = :id")
    fun observe(id: String): Flow<DeviceEntity?>

    @Query("SELECT * FROM devices ORDER BY createdAt")
    suspend fun getAll(): List<DeviceEntity>

    @Query("SELECT * FROM devices WHERE id = :id")
    suspend fun get(id: String): DeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: DeviceEntity)

    @Query("DELETE FROM devices WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE devices SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE devices SET ip = :ip WHERE id = :id")
    suspend fun setIp(id: String, ip: String)

    @Query("UPDATE devices SET lastCounterKwh = :kwh, lastReverseKwh = :rev, lastCounterTs = :ts WHERE id = :id")
    suspend fun setCounters(id: String, kwh: Double?, rev: Double?, ts: Long)

    @Query("UPDATE devices SET meterCount = :count WHERE id = :id")
    suspend fun setMeterCount(id: String, count: Int)
}

@Dao
interface MeterDao {
    @Query("SELECT * FROM meters WHERE deviceId = :id")
    fun observe(id: String): Flow<List<MeterEntity>>

    @Query("SELECT * FROM meters WHERE deviceId = :id AND meterNo = :meterNo")
    suspend fun get(id: String, meterNo: Int): MeterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MeterEntity)

    @Query("DELETE FROM meters WHERE deviceId = :id AND meterNo > :count")
    suspend fun deleteAbove(id: String, count: Int)
}

@Dao
interface MeterPeriodDao {
    @Query("SELECT * FROM meter_periods WHERE deviceId = :id ORDER BY startDay")
    suspend fun getAll(id: String): List<MeterPeriodEntity>

    @Query("SELECT * FROM meter_periods WHERE deviceId = :id ORDER BY startDay")
    fun observe(id: String): Flow<List<MeterPeriodEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(p: MeterPeriodEntity)

    @Query("DELETE FROM meter_periods WHERE id = :periodId")
    suspend fun delete(periodId: Long)

    @Query("DELETE FROM meter_periods WHERE deviceId = :id AND meterNo > :count")
    suspend fun deleteAbove(id: String, count: Int)

    @Query("DELETE FROM meter_periods WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)
}

@Dao
interface ReadingDao {
    @Insert
    suspend fun insert(r: ReadingEntity)

    @Query("SELECT * FROM readings WHERE deviceId = :id AND ts >= :since ORDER BY ts")
    fun observeSince(id: String, since: Long): Flow<List<ReadingEntity>>

    @Query("DELETE FROM readings WHERE ts < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM readings WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)
}

@Dao
interface MinuteDao {
    @Query("SELECT * FROM minutes WHERE deviceId = :id AND minuteTs = :minuteTs")
    suspend fun get(id: String, minuteTs: Long): MinuteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MinuteEntity)

    @Query("SELECT * FROM minutes WHERE deviceId = :id AND minuteTs >= :since ORDER BY minuteTs")
    fun observeSince(id: String, since: Long): Flow<List<MinuteEntity>>

    @Query("DELETE FROM minutes WHERE minuteTs < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM minutes WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)
}

@Dao
interface DailyDao {
    @Query("SELECT * FROM daily WHERE deviceId = :id AND day = :day")
    suspend fun get(id: String, day: String): DailyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(d: DailyEntity)

    @Query("SELECT * FROM daily WHERE deviceId = :id AND day = :day")
    fun observeDay(id: String, day: String): Flow<DailyEntity?>

    @Query(
        "SELECT substr(day, 1, 7) AS month, SUM(kwh) AS kwh, MAX(peakW) AS peakW " +
            "FROM daily WHERE deviceId = :id GROUP BY month ORDER BY month DESC"
    )
    fun observeMonthTotals(id: String): Flow<List<MonthTotal>>

    @Query("SELECT COALESCE(SUM(kwh), 0) FROM daily WHERE deviceId = :id")
    fun observeTrackedTotal(id: String): Flow<Double>

    @Query("SELECT * FROM daily WHERE deviceId = :id AND day LIKE :monthPrefix || '%' ORDER BY day")
    fun observeMonthDays(id: String, monthPrefix: String): Flow<List<DailyEntity>>

    @Query("SELECT * FROM daily WHERE deviceId = :id AND day >= :from AND day <= :to ORDER BY day")
    fun observeRange(id: String, from: String, to: String): Flow<List<DailyEntity>>

    @Query("SELECT * FROM daily WHERE deviceId = :id AND day >= :from AND day <= :to ORDER BY day")
    suspend fun getRange(id: String, from: String, to: String): List<DailyEntity>

    @Query("DELETE FROM daily WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)
}

@Dao
interface HourlyDao {
    @Query("SELECT * FROM hourly WHERE deviceId = :id AND hourTs = :hourTs")
    suspend fun get(id: String, hourTs: Long): HourlyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(h: HourlyEntity)

    @Query("SELECT * FROM hourly WHERE deviceId = :id AND hourTs >= :from AND hourTs < :to ORDER BY hourTs")
    fun observeRange(id: String, from: Long, to: Long): Flow<List<HourlyEntity>>

    @Query("SELECT * FROM hourly WHERE deviceId = :id AND hourTs >= :from AND hourTs < :to ORDER BY hourTs")
    suspend fun getRange(id: String, from: Long, to: Long): List<HourlyEntity>

    @Query("DELETE FROM hourly WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)
}

@Dao
interface EventDao {
    @Insert
    suspend fun insert(e: EventEntity)

    @Query("SELECT * FROM events ORDER BY ts DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<EventEntity>>

    @Query("SELECT * FROM events WHERE deviceId = :id AND type IN (:types) ORDER BY ts DESC, id DESC LIMIT 1")
    suspend fun lastOfTypes(id: String, types: List<String>): EventEntity?

    @Query("DELETE FROM events WHERE ts < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM events WHERE deviceId = :id")
    suspend fun deleteForDevice(id: String)

    @Query("DELETE FROM events")
    suspend fun clear()
}
