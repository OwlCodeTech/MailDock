package com.maildock.android.core

import android.content.Context
import com.maildock.android.MailDockApplication
import com.maildock.android.notification.OtpAlert
import com.maildock.android.notification.OtpNotificationManager
import com.maildock.android.push.PushPayloadProcessor
import com.maildock.android.push.PushTransportManager
import com.maildock.android.sync.MailSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import uniffi.maildock_uniffi.MailDockCore

val Context.mailDock: MailDockRuntime
    get() = (applicationContext as MailDockApplication).runtime

class MailDockRuntime internal constructor(context: Context) {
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
        notifyOtp = { notifications.showOtpNotification(OtpAlert.from(it)) },
    )
    val payloads = PushPayloadProcessor(
        open = repository::openAndDedupPushMessage,
        notify = { if (repository.getSettings().notifyOnOtp) notifications.showOtpNotification(it) },
        wake = { MailSyncWorker.enqueueOneShot(context, "push_wake") },
    )
    val push = PushTransportManager(context, this)
}
