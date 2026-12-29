package com.maildock.android.push

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.maildock.android.core.PushChannelChoice
import com.maildock.android.core.mailDock

object FcmTransportFactory {
    fun create(): PushTransport = FcmPushTransport()
}

internal fun Context.acceptFcm() = when (mailDock.preferences.activePushChannel) {
    PushChannelChoice.AUTO, PushChannelChoice.FCM -> true
    else -> false
}

internal fun Context.saveFcmToken(token: String) {
    mailDock.preferences.fcmDeviceToken = token
    if (acceptFcm()) mailDock.repository.pushStatusChanged("FCM 已注册")
}

class FcmPushTransport : PushTransport {
    override val id = "fcm"
    override val displayName = "FCM"
    @Volatile private var status = "FCM 未连接"

    override fun isAvailable(context: Context) = DeviceEnvironmentDetector.detect(context).isGmsAvailable

    override suspend fun start(context: Context) {
        status = "FCM 注册中"
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (context.acceptFcm()) {
                if (task.isSuccessful) {
                    status = "FCM 已注册"
                    context.saveFcmToken(task.result)
                } else {
                    status = "FCM 注册失败，继续本地收信"
                    context.mailDock.repository.pushStatusChanged(status)
                }
            }
        }
    }

    override suspend fun stop(context: Context) { status = "FCM 未连接" }
    override fun statusSummary() = status
}
