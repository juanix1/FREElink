package com.freelink.app.security

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Authenticated frame codec for a session whose handshake has already produced
 * independent directional keys. This class does not perform peer authentication,
 * key exchange, or trust confirmation; callers must complete those steps first.
 */
class SecureTransportFrameCodec(
    private val sendCipher: SessionCipher,
    private val receiveCipher: SessionCipher
) : AutoCloseable {
    private val sendSequence = AtomicLong(0)
    private var nextReceiveSequence = 0L
    private val receiveLock = Any()
    @Volatile private var closed = false

    fun encode(plaintext: ByteArray): ByteArray {
        check(!closed) { "Secure frame codec is closed" }
        require(plaintext.isNotEmpty() && plaintext.size <= MAX_PLAINTEXT_BYTES) {
            "Invalid secure frame payload size"
        }
        val sequence = sendSequence.getAndIncrement()
        check(sequence >= 0) { "Secure frame sequence exhausted" }
        val encrypted = sendCipher.encrypt(sequence.toString(), plaintext)
        require(encrypted.size <= MAX_CIPHERTEXT_BYTES) { "Secure frame is too large" }
        return ByteBuffer.allocate(HEADER_BYTES + encrypted.size)
            .putInt(MAGIC)
            .put(VERSION)
            .putLong(sequence)
            .putInt(encrypted.size)
            .put(encrypted)
            .array()
    }

    fun decode(frame: ByteArray): ByteArray = synchronized(receiveLock) {
        check(!closed) { "Secure frame codec is closed" }
        require(frame.size in MIN_FRAME_BYTES..MAX_FRAME_BYTES) { "Invalid secure frame size" }
        val buffer = ByteBuffer.wrap(frame)
        require(buffer.int == MAGIC) { "Invalid secure frame magic" }
        require(buffer.get() == VERSION) { "Unsupported secure frame version" }
        val sequence = buffer.long
        require(sequence >= 0 && sequence == nextReceiveSequence) {
            "Unexpected or replayed secure frame sequence"
        }
        val encryptedLength = buffer.int
        require(encryptedLength == buffer.remaining() &&
            encryptedLength in MIN_CIPHERTEXT_BYTES..MAX_CIPHERTEXT_BYTES) {
            "Invalid secure ciphertext length"
        }
        val encrypted = ByteArray(encryptedLength).also(buffer::get)
        val plaintext = receiveCipher.decrypt(sequence.toString(), encrypted)
        require(plaintext.isNotEmpty() && plaintext.size <= MAX_PLAINTEXT_BYTES) {
            "Invalid decrypted frame payload size"
        }
        nextReceiveSequence++
        plaintext
    }

    override fun close() {
        synchronized(receiveLock) {
            if (closed) return
            closed = true
            sendCipher.destroy()
            if (receiveCipher !== sendCipher) receiveCipher.destroy()
        }
    }

    companion object {
        private const val MAGIC = 0x46524C4B // FRLK
        private const val VERSION: Byte = 1
        private const val HEADER_BYTES = 17
        private const val MIN_CIPHERTEXT_BYTES = 12 + 16
        private const val MAX_PLAINTEXT_BYTES = 16 * 1024
        private const val MAX_CIPHERTEXT_BYTES = MAX_PLAINTEXT_BYTES + MIN_CIPHERTEXT_BYTES
        private const val MIN_FRAME_BYTES = HEADER_BYTES + MIN_CIPHERTEXT_BYTES
        private const val MAX_FRAME_BYTES = HEADER_BYTES + MAX_CIPHERTEXT_BYTES
    }
}
