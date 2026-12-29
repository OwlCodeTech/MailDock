package com.maildock.android.push

import com.maildock.android.notification.OtpAlert
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.json.JSONObject
import uniffi.maildock_uniffi.FfiPushOtpPayload

class PushPayloadProcessor(
    private val open: suspend (String) -> FfiPushOtpPayload?,
    private val notify: suspend (OtpAlert) -> Unit,
    private val wake: () -> Unit,
) {
    suspend fun process(rawPayload: String) {
        try {
            val json = unwrap(rawPayload) ?: return
            val otp = open(json) ?: return
            try {
                notify(OtpAlert.from(otp))
            } finally {
                wake()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Malformed or unauthenticated network input must not crash a receiver or leak into logs.
        }
    }

    companion object {
        internal fun unwrap(raw: String): String? {
            if (raw.length > 64 * 1024) return null
            return try {
                val obj = JSONObject(raw)
                if (!obj.has("event")) return raw
                if (obj.optString("event") != "message") return null
                val body = obj.opt("message") as? String ?: return null
                JSONObject(body)
                body
            } catch (_: JSONException) {
                null
            }
        }
    }
}
