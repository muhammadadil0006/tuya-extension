package com.powerwatch.service

import android.util.Log
import com.powerwatch.PowerWatchApp
import com.powerwatch.data.BillUsage
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.EventText
import com.powerwatch.data.EventType
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterUsage
import com.powerwatch.data.UnitLevel
import com.powerwatch.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Warns when the meter in use today reaches its soft alarm, alarm or unit limit. Each level fires
 * once per bill cycle. The level is remembered in the database, so a restart does not repeat it, and a
 * failed email (no internet) is tried again later.
 */
class MeterAlerts(private val app: PowerWatchApp) {
    private val lock = Mutex()
    private val notifier = Notifier(app)
    private var retryEmailAt = 0L

    suspend fun check() = lock.withLock {
        try {
            val today = LocalDate.now()
            app.repo.allDevices().filter { it.meterCount > 0 }.forEach { check(it, today) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Meter check failed", e)
        }
    }

    private suspend fun check(device: DeviceEntity, today: LocalDate) {
        val meters = app.repo.metersOnce(device)
        val periods = MeterUsage.effective(device.meterCount, meters, app.repo.meterPeriodsOnce(device.id))
        val active = periods.firstOrNull { MeterUsage.covers(it, today) } ?: return
        val meter = meters.first { it.meterNo == active.meterNo }
        val usage = MeterUsage.bill(meter, periods, app.repo.daysOnce(device.id, MeterUsage.BEGINNING, today.toString()), today) ?: return
        val level = MeterUsage.level(usage.kwh, meter)
        if (level != meter.alertedLevel) app.repo.setAlerted(device.id, meter.meterNo, level)
        val type = when (level) {
            UnitLevel.SOFT -> EventType.UNITS_SOFT
            UnitLevel.ALARM -> EventType.UNITS_ALARM
            UnitLevel.LIMIT -> EventType.UNITS_LIMIT
            else -> return
        }
        val title = "Meter ${meter.meterNo} · ${EventText.title(type)}"
        if (level > meter.alertedLevel) {
            val text = summary(usage, meter)
            notifier.meterAlert(device.id, meter.meterNo, level, title, text)
            app.repo.addEvent(device, type, "Meter ${meter.meterNo}: $text")
        }
        if (level > meter.emailedLevel) email(device, usage, meter, title, level)
    }

    private suspend fun email(device: DeviceEntity, usage: BillUsage, meter: MeterEntity, title: String, level: Int) {
        val to = app.settings.alertEmail.value
        if (to.isBlank() || !Mailer.configured || System.currentTimeMillis() < retryEmailAt) return
        val body = listOfNotNull(
            summary(usage, meter), "",
            "Device: ${device.name}",
            meter.referenceId?.let { "Reference ID: $it" },
            "Counted since: ${Format.day(usage.from.toString())}",
            usage.nextReading?.let { "Next reading: about ${Format.day(it.toString())}" },
            if (usage.daysRecorded < usage.daysElapsed) "Note: only ${usage.daysRecorded} of ${usage.daysElapsed} days were recorded, so real usage may be higher." else null,
        ).joinToString("\n")
        try {
            withContext(Dispatchers.IO) { Mailer.send(to, "PowerWatch: $title", body) }
            app.repo.setEmailed(device.id, meter.meterNo, level)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Alert email failed, will retry", e)
            retryEmailAt = System.currentTimeMillis() + EMAIL_RETRY_MS
        }
    }

    private fun summary(usage: BillUsage, meter: MeterEntity): String {
        val used = "${Format.units(usage.kwh)} used"
        val limit = meter.limitUnits ?: return used
        return if (usage.kwh >= limit) "$used, over the limit of $limit" else "$used, ${Format.units(limit - usage.kwh)} left of $limit"
    }

    private companion object {
        const val TAG = "MeterAlerts"
        const val EMAIL_RETRY_MS = 10 * 60_000L
    }
}
