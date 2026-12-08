package com.powerwatch.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.powerwatch.PowerWatchApp

/** Restarts monitoring after a reboot or app update, but only if the user left the poller switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PowerWatchApp
        if (app.settings.pollerEnabled.value) {
            runCatching { PollerService.start(context) }
        }
    }
}
