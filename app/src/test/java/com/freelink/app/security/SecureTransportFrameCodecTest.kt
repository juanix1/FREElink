package com.freelink.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SecureTransportFrameCodecTest {
    private fun codec(key: ByteArray = ByteArray(32) { (it + 1).toByte() }): SecureTransportFrameCodec =
        SecureTransportFrameCodec(SessionCipher(key), SessionCipher(key))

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
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(second) }
        assertArrayEquals(byteArrayOf(1), receiver.decode(first))
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(first) }
        assertArrayEquals(byteArrayOf(2), receiver.decode(second))
        sender.close()
        receiver.close()
    }

    @Test fun failedAuthenticationDoesNotConsumeTheExpectedSequence() {
        val sender = codec()
        val receiver = codec()
        val validFrame = sender.encode(byteArrayOf(7, 8, 9))
        val tampered = validFrame.copyOf().also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }

        assertThrows(javax.crypto.AEADBadTagException::class.java) { receiver.decode(tampered) }
        assertArrayEquals(byteArrayOf(7, 8, 9), receiver.decode(validFrame))

        sender.close()
        receiver.close()
    }

    @Test fun rejectsFramesEncryptedWithAnotherSessionKey() {
        val sender = codec(ByteArray(32) { 1 })
        val receiver = codec(ByteArray(32) { 2 })
        val frame = sender.encode(byteArrayOf(3, 4, 5))

        assertThrows(javax.crypto.AEADBadTagException::class.java) { receiver.decode(frame) }

        sender.close()
        receiver.close()
    }

    @Test fun rejectsHeaderTamperingAndMalformedLengths() {
        val sender = codec()
        val receiver = codec()
        val frame = sender.encode(byteArrayOf(4, 5, 6))

        val badMagic = frame.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(badMagic) }

        val badVersion = frame.copyOf().also { it[4] = (it[4].toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(badVersion) }

        val malformedLength = frame.copyOf().also { it[16] = 0 }
        assertThrows(IllegalArgumentException::class.java) { receiver.decode(malformedLength) }

        // Header failures must not advance the receive sequence either.
        assertArrayEquals(byteArrayOf(4, 5, 6), receiver.decode(frame))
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
