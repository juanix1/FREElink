package com.freelink.app.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMediaFrameTest {
    @Test
    fun encodesAndDecodesPcmFrame() {
        val pcm = ByteArray(VoiceMediaFrame.PCM_FRAME_BYTES) { (it % 127).toByte() }
        val original = VoiceMediaFrame("call-123", 42, pcm)

        val decoded = VoiceMediaFrame.decode(original.encode())

        assertEquals(original.callId, decoded.callId)
        assertEquals(original.sequence, decoded.sequence)
        assertArrayEquals(original.pcm16Mono16Khz, decoded.pcm16Mono16Khz)
    }

    @Test
    fun rejectsTruncatedAndTrailingBytes() {
        val encoded = VoiceMediaFrame("call-123", 1, ByteArray(640)).encode()
        assertDecodeFails(encoded.copyOf(encoded.size - 1))
        assertDecodeFails(encoded + byteArrayOf(0))
    }

    @Test
    fun rejectsWrongMagicVersionAndPayloadLength() {
        val encoded = VoiceMediaFrame("call-123", 1, ByteArray(640)).encode()
        val wrongMagic = encoded.copyOf().also { it[0] = 0 }
        val wrongVersion = encoded.copyOf().also { it[4] = 2 }
        val wrongLength = encoded.copyOf().also { it[encoded.size - 641] = 1 }
        assertDecodeFails(wrongMagic)
        assertDecodeFails(wrongVersion)
        assertDecodeFails(wrongLength)
    }

    @Test
    fun sequenceGuardRejectsReplayAndOutOfOrderFrames() {
        val guard = VoiceMediaSequenceGuard()
        assertTrue(guard.accept(0))
        assertTrue(guard.accept(1))
        assertFalse(guard.accept(1))
        assertFalse(guard.accept(0))
        assertFalse(guard.accept(-1))
        assertTrue(guard.accept(2))
        guard.reset()
        assertTrue(guard.accept(0))
    }

    private fun assertDecodeFails(bytes: ByteArray) {
        try {
            VoiceMediaFrame.decode(bytes)
            throw AssertionError("Expected malformed media frame to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
