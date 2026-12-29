package com.maildock.android.push

import android.content.Context
import com.maildock.android.core.MailDockRuntime
import com.maildock.android.core.PushChannelChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class PushTransportManager internal constructor(
    private val context: Context,
    private val runtime: MailDockRuntime,
) {
    private val prefs = runtime.preferences
    private val fcm = FcmTransportFactory.create()
    private val unified = UnifiedPushTransport(prefs)
    private val socket = NtfyWebSocketTransport(runtime)
    private val mutex = Mutex()
    private var active: PushTransport? = null

    // Periodic local sync remains scheduled independently of remote transport availability.
    suspend fun initialize() = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val profile = DeviceEnvironmentDetector.detect(context)
                val choice = prefs.activePushChannel
                val requested = when (choice) {
                    PushChannelChoice.LOCAL_ONLY -> null
                    PushChannelChoice.FCM -> fcm
                    PushChannelChoice.UNIFIED_PUSH -> unified
                    PushChannelChoice.NTFY_WS -> socket
                    PushChannelChoice.AUTO -> when {
                        profile.recommendedChannel == PushChannelChoice.FCM -> fcm
                        socket.isAvailable(context) -> socket
                        unified.isAvailable(context) -> unified
                        else -> VendorPushRegistry.available(context, profile.oemBrand, runtime.payloads)
                    }
                }
                val next = requested?.takeIf { it.isAvailable(context) }
                if (active != next) active?.stop(context)
                if (next !== unified && prefs.registrationToken != null) unified.stop(context)
                active = next
                next?.start(context)
                val status = when {
                    next != null -> next.statusSummary()
                    requested === fcm && !profile.isFcmCompiled -> fcm.statusSummary()
                    requested != null -> "${requested.displayName} 不可用，继续本地收信"
                    else -> "本地定时收信"
                }
                runtime.repository.pushStatusChanged(status)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                runtime.repository.pushStatusChanged("推送连接失败，继续本地收信")
            }
        }
    }
}
