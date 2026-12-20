package com.freelink.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallControlFrameTest {
    @Test
    fun roundTripsEveryControlType() {
        VoiceCallControlFrame.Type.values().forEach { type ->
            val decoded = VoiceCallControlFrame.decode(
                VoiceCallControlFrame(type, "call-abc-123").encode()
            )
            assertEquals(type, decoded.type)
            assertEquals("call-abc-123", decoded.callId)
        }
    }

    @Test
    fun rejectsTruncationTrailingDataAndUnknownType() {
        val encoded = VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-1").encode()
        assertDecodeFails(encoded.copyOf(encoded.size - 1))
        assertDecodeFails(encoded + byteArrayOf(0))
        assertDecodeFails(encoded.copyOf().also { it[5] = 99 })
    }

    @Test
    fun rejectsInvalidCallIdentifiers() {
        assertInvalid("")
        assertInvalid("bad\ncall")
        assertInvalid("x".repeat(65))
    }

    private fun assertDecodeFails(bytes: ByteArray) {
        try {
            VoiceCallControlFrame.decode(bytes)
            throw AssertionError("Expected invalid call-control frame")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    private fun assertInvalid(id: String) {
        try {
            VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, id)
            throw AssertionError("Expected invalid call ID")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
