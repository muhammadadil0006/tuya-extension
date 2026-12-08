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
        HourlyEntity::class, EventEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun devices(): DeviceDao
    abstract fun readings(): ReadingDao
    abstract fun minutes(): MinuteDao
    abstract fun daily(): DailyDao
    abstract fun hourly(): HourlyDao
    abstract fun events(): EventDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "powerwatch.db")
                .addMigrations(MIGRATION_1_2)
                .build()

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
