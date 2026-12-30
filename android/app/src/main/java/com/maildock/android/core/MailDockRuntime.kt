package com.maildock.android.core

import android.content.Context
import com.maildock.android.MailDockApplication
import com.maildock.android.notification.MailAlert
import com.maildock.android.notification.OtpAlert
import com.maildock.android.notification.OtpNotificationManager
import com.maildock.android.push.PushPayloadProcessor
import com.maildock.android.push.PushTransportManager
import com.maildock.android.sync.MailSyncWorker
import com.maildock.android.ui.util.copyOtpToClipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import uniffi.maildock_uniffi.FfiAppSettingsView
import uniffi.maildock_uniffi.MailDockCore

val Context.mailDock: MailDockRuntime
    get() = (applicationContext as MailDockApplication).runtime

class MailDockRuntime internal constructor(private val context: Context) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault = AndroidKeystoreVault()
    val preferences = MobilePreferences(context, vault)
    val notifications = OtpNotificationManager(context)
    val repository = MailDockRepository(
        open = {
            val db = context.getDatabasePath("maildock.db")
            db.parentFile?.mkdirs()
            MailDockCore(dbPath = db.absolutePath, vault = vault)
        },
        notifyOtp = { event, settings ->
            deliverNewOtp(OtpAlert.from(event), settings)
        },
        notifyMail = { event, settings ->
            if (settings.notifyOnNewMail) {
                notifications.showNewMailNotification(MailAlert.from(event))
            }
        },
    )
    val payloads = PushPayloadProcessor(
        open = repository::openAndDedupPushMessage,
        notify = { alert -> deliverNewOtp(alert, repository.getSettings()) },
        wake = { MailSyncWorker.enqueueOneShot(context, "push_wake") },
    )
    val push = PushTransportManager(context, this)

    private suspend fun deliverNewOtp(alert: OtpAlert, settings: FfiAppSettingsView) {
        val autoCopied = alert.autoCopied || (settings.autoCopyOtp && tryAutoCopyOtp(alert.otpCode))
        if (settings.notifyOnOtp) {
            notifications.showOtpNotification(alert.copy(autoCopied = autoCopied))
        }
    }

    private suspend fun tryAutoCopyOtp(code: String): Boolean = runCatching {
        withContext(Dispatchers.Main.immediate) {
            copyOtpToClipboard(context, code)
        }
        true
    }.getOrDefault(false)
}
