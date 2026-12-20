package com.freelink.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SecureTransportFrameCodecTest {
    private fun codec(): SecureTransportFrameCodec {
        val key = ByteArray(32) { (it + 1).toByte() }
        return SecureTransportFrameCodec(SessionCipher(key), SessionCipher(key))
    }

    @Test fun roundTripsAuthenticatedPayload() {
        val sender = codec()
        val receiver = codec()
        val payload = "FREElink secure frame".toByteArray()
        assertArrayEquals(payload, receiver.decode(sender.encode(payload)))
        sender.close()
        receiver.close()
    }

    @Test fun rejectsReplayAndOutOfOrderFrames() {
        val sender = codec()
        val receiver = codec()
        val first = sender.encode(byteArrayOf(1))
        val second = sender.encode(byteArrayOf(2))
        assertArrayEquals(byteArrayOf(1), receiver.decode(first))
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(first) }
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(second.copyOf().also {
            // Change the sequence field while preserving the ciphertext.
            it[12] = 0
            it[13] = 0
            it[14] = 0
            it[15] = 0
            it[16] = 9
        }) }
        sender.close()
        receiver.close()
    }

    @Test fun rejectsTamperingAndMalformedLengths() {
        val sender = codec()
        val receiver = codec()
        val frame = sender.encode(byteArrayOf(4, 5, 6))
        val tampered = frame.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertThrows(javax.crypto.AEADBadTagException::class.java) { receiver.decode(tampered) }
        val malformed = frame.copyOf().also { it[16] = 0 }
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(malformed) }
        sender.close()
        receiver.close()
    }

    @Test fun rejectsEmptyAndOversizedPayloads() {
        val sender = codec()
        assertThrows(IllegalArgumentException::class.java) { sender.encode(byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { sender.encode(ByteArray(16 * 1024 + 1)) }
        sender.close()
    }

    @Test fun closeDestroysDirectionalKeys() {
        val sender = codec()
        sender.close()
        assertThrows(IllegalStateException::class.java) { sender.encode(byteArrayOf(1)) }
    }
}
