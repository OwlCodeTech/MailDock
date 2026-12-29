package com.maildock.android.push

import android.content.Context

object FcmTransportFactory {
    fun create(): PushTransport = NoOpFcmTransport()
}

class NoOpFcmTransport : PushTransport {
    override val id = "fcm"
    override val displayName = "FCM"
    override fun isAvailable(context: Context) = false
    override suspend fun start(context: Context) = Unit
    override suspend fun stop(context: Context) = Unit
    override fun statusSummary() = "未配置 google-services.json（已自动降级为无 FCM 模式）"
}
