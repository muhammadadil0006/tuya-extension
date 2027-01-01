package com.powerwatch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import com.powerwatch.MainActivity
import com.powerwatch.R
import com.powerwatch.util.Format
import java.text.DateFormat
import java.util.Date

/** Builds the persistent, silent "live power" notification. */
class Notifier(private val context: Context) {

    fun ensureChannel() {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_live), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.channel_live_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    private fun ensureAlertChannel() {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(ALERT_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.channel_alerts_desc)
                }
            )
        }
    }

    /** Heads-up alert for an offline/online/switch change. One slot per device, so the latest replaces the last. */
    fun alert(deviceId: String, title: String, text: String) {
        ensureAlertChannel()
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ALERT_BASE + (deviceId.hashCode() and 0xFFF), n)
    }

    /** Units alert for one meter: a normal notification for the soft alarm, the phone's alarm sound above it. */
    fun meterAlert(deviceId: String, meterNo: Int, level: Int, title: String, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val loud = level >= com.powerwatch.data.UnitLevel.ALARM
        val channel = if (loud) METER_ALARM_CHANNEL else METER_SOFT_CHANNEL
        if (nm.getNotificationChannel(channel) == null) {
            nm.createNotificationChannel(
                if (loud) NotificationChannel(channel, context.getString(R.string.channel_units_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                    enableVibration(true)
                } else NotificationChannel(channel, context.getString(R.string.channel_units_soft), NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_meter)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(if (loud) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .build()
        nm.notify(METER_BASE + ("$deviceId/$meterNo".hashCode() and 0xFFF), n)
    }

    fun update(content: NotificationContent) {
        context.getSystemService(NotificationManager::class.java).notify(ID, build(content))
    }

    fun build(c: NotificationContent): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pause = PendingIntent.getService(
            context, 1, Intent(context, PollerService::class.java).setAction(PollerService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Pause", pause).build())
            .build()
    }

    companion object {
        const val CHANNEL = "live_power"
        const val ID = 1001
        const val ALERT_CHANNEL = "device_alerts"
        private const val ALERT_BASE = 2000
        private const val METER_SOFT_CHANNEL = "meter_soft"
        private const val METER_ALARM_CHANNEL = "meter_alarm"
        private const val METER_BASE = 10_000
    }
}

data class NotificationContent(val title: String, val text: String)

/** One device's line for the notification. */
data class DeviceStatus(val name: String, val powerW: Double?, val currentA: Double?, val voltageV: Double?,
                        val todayKwh: Double?, val online: Boolean, val lastOkTs: Long?)

object NotificationText {
    fun build(statuses: List<DeviceStatus>, timeFormat: (Long) -> String = ::shortTime): NotificationContent {
        if (statuses.isEmpty()) return NotificationContent("PowerWatch", "No devices added")
        if (statuses.size == 1) return single(statuses[0], timeFormat)
        val online = statuses.filter { it.online && it.powerW != null }
        val total = online.sumOf { it.powerW ?: 0.0 }
        val text = statuses.joinToString(" · ") { "${it.name} ${if (it.online) Format.power(it.powerW) else "offline"}" }
        return NotificationContent("Total ${Format.power(total)} · ${statuses.size} devices", text)
    }

    private fun single(s: DeviceStatus, timeFormat: (Long) -> String): NotificationContent {
        if (!s.online) {
            val last = if (s.powerW != null && s.lastOkTs != null) "Offline · last ${Format.power(s.powerW)} at ${timeFormat(s.lastOkTs)}" else "Offline · waiting for device"
            return NotificationContent(s.name, last)
        }
        val parts = listOf(Format.power(s.powerW), Format.amps(s.currentA), Format.volts(s.voltageV)).joinToString(" · ")
        val today = s.todayKwh?.let { "  |  Today ${Format.kwh(it)}" } ?: ""
        return NotificationContent(s.name, parts + today)
    }

    private fun shortTime(ts: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ts))
}
