package com.powerwatch.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DeviceEntity::class, ReadingEntity::class, MinuteEntity::class, DailyEntity::class,
        HourlyEntity::class, EventEntity::class, MeterEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun devices(): DeviceDao
    abstract fun readings(): ReadingDao
    abstract fun minutes(): MinuteDao
    abstract fun daily(): DailyDao
    abstract fun hourly(): HourlyDao
    abstract fun events(): EventDao
    abstract fun meters(): MeterDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "powerwatch.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()

        /**
         * Replaces typed-in date ranges with days of the month that repeat. Each meter takes its days
         * from its latest finished range of up to a month; the day after the last one is the off day.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("onDay", "offDay", "readDay").forEach { db.execSQL("ALTER TABLE meters ADD COLUMN $it INTEGER") }
                listOf("onMinute", "offMinute").forEach { db.execSQL("ALTER TABLE meters ADD COLUMN $it INTEGER NOT NULL DEFAULT 0") }
                db.execSQL(
                    "INSERT OR IGNORE INTO meters (deviceId, meterNo, softUnits, alarmUnits, limitUnits) " +
                        "SELECT DISTINCT deviceId, meterNo, 150, 180, 200 FROM meter_periods"
                )
                val latest = "FROM meter_periods p WHERE p.deviceId = meters.deviceId AND p.meterNo = meters.meterNo AND p.endDay IS NOT NULL " +
                    "AND julianday(p.endDay) - julianday(p.startDay) < 30 ORDER BY p.startDay DESC LIMIT 1"
                db.execSQL(
                    "UPDATE meters SET readDay = CAST(substr(readingDay, 9, 2) AS INTEGER), " +
                        "onDay = (SELECT CAST(substr(p.startDay, 9, 2) AS INTEGER) $latest), " +
                        "offDay = (SELECT CAST(strftime('%d', p.endDay, '+1 day') AS INTEGER) $latest)"
                )
                db.execSQL("DROP TABLE meter_periods")
            }
        }

        /** Adds the number of electricity meters and the dates each was in use. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE devices ADD COLUMN meterCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS meter_periods (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, deviceId TEXT NOT NULL, " +
                        "meterNo INTEGER NOT NULL, startDay TEXT NOT NULL, endDay TEXT)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS meters (deviceId TEXT NOT NULL, meterNo INTEGER NOT NULL, referenceId TEXT, " +
                        "softUnits INTEGER, alarmUnits INTEGER, limitUnits INTEGER, readingDay TEXT, readingUnits REAL, " +
                        "alertedLevel INTEGER NOT NULL DEFAULT 0, emailedLevel INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(deviceId, meterNo))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_meter_periods_deviceId ON meter_periods (deviceId)")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE devices ADD COLUMN lastReverseKwh REAL")
                db.execSQL("ALTER TABLE devices ADD COLUMN lastCounterTs INTEGER")
                db.execSQL("ALTER TABLE daily ADD COLUMN reverseKwh REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE daily ADD COLUMN source INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS hourly (deviceId TEXT NOT NULL, hourTs INTEGER NOT NULL, " +
                        "kwh REAL NOT NULL, reverseKwh REAL NOT NULL, sumPowerW REAL NOT NULL, maxPowerW REAL NOT NULL, " +
                        "samples INTEGER NOT NULL, source INTEGER NOT NULL, PRIMARY KEY(deviceId, hourTs))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, deviceId TEXT NOT NULL, " +
                        "deviceName TEXT NOT NULL, ts INTEGER NOT NULL, type TEXT NOT NULL, detail TEXT)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_events_ts ON events (ts)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_events_deviceId_ts ON events (deviceId, ts)")
            }
        }
    }
}
