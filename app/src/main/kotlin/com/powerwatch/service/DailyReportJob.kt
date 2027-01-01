package com.powerwatch.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.powerwatch.PowerWatchApp
import com.powerwatch.data.DailyReport
import com.powerwatch.data.MeterUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit

object ReportSender {
    /** Builds and emails the report. Throws if it could not be sent. */
    suspend fun send(app: PowerWatchApp) {
        val to = app.settings.alertEmail.value
        check(to.isNotBlank()) { "No email address set" }
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val reports = app.repo.allDevices().map { d ->
            DailyReport.build(
                d, app.repo.metersOnce(d), app.repo.meterUsageOnce(d, now), app.repo.daysOnce(d.id, MeterUsage.BEGINNING, today.toString()), today,
                d.lastCounterTs?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) },
            )
        }
        check(reports.isNotEmpty()) { "No devices added" }
        withContext(Dispatchers.IO) { Mailer.send(to, DailyReport.subject(reports, today), DailyReport.text(reports, today), DailyReport.html(reports, today)) }
    }
}

/** Fires at the chosen time, even with the phone idle, hands over to [ReportWorker] and sets the next day's alarm. */
class ReportAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val request = OneTimeWorkRequestBuilder<ReportWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("daily-report", ExistingWorkPolicy.REPLACE, request)
        schedule(context)
    }

    companion object {
        fun schedule(context: Context) {
            val app = context.applicationContext as PowerWatchApp
            val alarms = app.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(app, 3, Intent(app, ReportAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (!app.settings.reportEnabled.value) { alarms.cancel(pending); return }
            val at = nextRun(app.settings.reportMinute.value, LocalDateTime.now())
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pending)
        }

        fun nextRun(minuteOfDay: Int, now: LocalDateTime): LocalDateTime {
            val today = now.toLocalDate().atTime(minuteOfDay / 60, minuteOfDay % 60)
            return if (today > now) today else today.plusDays(1)
        }
    }
}

class ReportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PowerWatchApp
        if (!app.settings.reportEnabled.value || app.settings.alertEmail.value.isBlank()) return Result.success()
        return try {
            ReportSender.send(app)
            Log.i(TAG, "Daily report sent")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Daily report failed", e)
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    private companion object {
        const val TAG = "ReportWorker"
        const val MAX_RETRIES = 5
    }
}
