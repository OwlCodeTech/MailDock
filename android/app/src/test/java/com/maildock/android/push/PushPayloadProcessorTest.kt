package com.maildock.android.push

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import uniffi.maildock_uniffi.FfiPushOtpPayload

class PushPayloadProcessorTest {
    private val envelope = """{"v":1,"alg":"AES-256-GCM","nonceB64":"abc","ctB64":"def"}"""
    private val wrapper = JSONObject().put("event", "message").put("message", envelope).toString()

    @Test fun keepsRawEnvelopeAndUnwrapsNtfy() {
        assertEquals(envelope, PushPayloadProcessor.unwrap(envelope))
        assertEquals(envelope, PushPayloadProcessor.unwrap(wrapper))
        val relay = """{"encrypted":true,"envelope":$envelope}"""
        assertEquals(relay, PushPayloadProcessor.unwrap(relay))
    }

    @Test fun ignoresMalformedFramesAndHeartbeats() {
        listOf("", "[]", "broken", """{"event":"open"}""", """{"event":"keepalive"}""",
            """{"event":"message","message":"not JSON"}""").forEach {
            assertNull(PushPayloadProcessor.unwrap(it))
        }
    }

    @Test fun onlyFirstClaimNotifiesAndWakes() = runTest {
        val calls = mutableListOf<String>()
        val event = FfiPushOtpPayload("e", "a", "work", "#fff", "sender", "subject", "001122", " id ", 1u, 2u, 3L)
        var next: FfiPushOtpPayload? = event
        val processor = PushPayloadProcessor(
            open = { calls += it; next.also { next = null } },
            notify = { calls += it.dedupKey; calls += it.otpCode },
            wake = { calls += "sync" },
        )
        processor.process(wrapper)
        processor.process(envelope)
        assertEquals(listOf(envelope, "mid:id", "001122", "sync", envelope), calls)
    }

    @Test fun failedAuthenticationDoesNotWakeOrNotify() = runTest {
        val processor = PushPayloadProcessor({ error("unauthenticated") }, { fail() }, { fail() })
        processor.process(envelope)
    }
}
