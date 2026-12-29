package com.maildock.android.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.maildock.android.core.mailDock
import kotlinx.coroutines.launch

private const val CONNECTOR = "org.unifiedpush.android.connector."

class MailDockUnifiedPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val runtime = context.mailDock
        val prefs = runtime.preferences
        val token = prefs.registrationToken ?: return
        val pkg = prefs.distributor ?: return
        if (intent.getStringExtra("token") != token) return

        when (intent.action) {
            CONNECTOR + "NEW_ENDPOINT" -> {
                val endpoint = intent.getStringExtra("endpoint") ?: return
                val uri = Uri.parse(endpoint)
                if (uri.scheme != "https" || uri.host.isNullOrEmpty()) return
                prefs.unifiedPushEndpoint = endpoint
                runtime.repository.pushStatusChanged("UnifiedPush 已注册")
            }
            CONNECTOR + "MESSAGE" -> {
                val data = intent.getByteArrayExtra("bytesMessage")?.decodeToString()
                    ?: intent.getStringExtra("message") ?: return
                val pending = goAsync()
                runtime.scope.launch {
                    try {
                        runtime.payloads.process(data)
                    } finally {
                        pending.finish()
                    }
                }
            }
            CONNECTOR + "UNREGISTERED", CONNECTOR + "REGISTRATION_FAILED" -> {
                prefs.registrationToken = null
                prefs.unifiedPushEndpoint = null
                runtime.repository.pushStatusChanged("UnifiedPush 未注册，继续本地收信")
                return
            }
            CONNECTOR + "TEMP_UNAVAILABLE" -> {
                runtime.repository.pushStatusChanged("UnifiedPush 暂不可用，继续本地收信")
                return
            }
            else -> return
        }
        intent.getStringExtra("id")?.takeIf { it.length <= 100 }?.let {
            context.sendToDistributor(pkg, "MESSAGE_ACK", token, it)
        }
    }
}
