package com.maildock.android.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.maildock.android.core.mailDock
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

class MailDockFcmService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = saveFcmToken(token)

    override fun onMessageReceived(message: RemoteMessage) {
        if (!acceptFcm()) return
        val payload = message.data["maildock_payload"] ?: JSONObject(message.data).apply {
            // FCM's data map is string-only. Restore the JSON types Rust expects.
            optString("v").toIntOrNull()?.let { put("v", it) }
            optString("encrypted").toBooleanStrictOrNull()?.let { put("encrypted", it) }
            for (key in listOf("envelope", "payload")) {
                if (has(key)) runCatching { JSONObject(getString(key)) }.getOrNull()?.let { put(key, it) }
            }
        }.toString()
        // Firebase invokes this on a worker thread. Finish the local claim and schedule work before returning.
        runBlocking { mailDock.payloads.process(payload) }
    }
}
