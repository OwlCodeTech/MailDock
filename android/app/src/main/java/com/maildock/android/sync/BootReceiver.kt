package com.maildock.android.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.maildock.android.core.mailDock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val runtime = context.mailDock
        MailSyncWorker.schedulePeriodic(context)
        if (runtime.preferences.keepAliveForegroundEnabled && !MailSyncForegroundService.start(context)) {
            MailSyncWorker.enqueueOneShot(context, "boot")
        }
        val result = goAsync()
        runtime.scope.launch {
            try {
                withTimeoutOrNull(8_000) { runtime.push.initialize() }
            } finally {
                result.finish()
            }
        }
    }
}
