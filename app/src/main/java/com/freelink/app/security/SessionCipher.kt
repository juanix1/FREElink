package com.freelink.app.security

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AES-256-GCM message payload protection for a session key produced by the
 * authenticated ECDH + HKDF handshake. The key must never be a raw ECDH secret.
 */
class SessionCipher(sessionKey: ByteArray) {
    private val key = sessionKey.copyOf()
    private val random = SecureRandom()
    private val destroyed = AtomicBoolean(false)

    init {
        require(key.size == KEY_BYTES) { "Session key must be 256 bits" }
    }

    @Synchronized
    fun encrypt(messageId: String, plaintext: ByteArray): ByteArray {
        check(!destroyed.get()) { "Session cipher has been destroyed" }
        require(messageId.isNotBlank()) { "Message ID is required as authenticated data" }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(messageId.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(nonce.size + ciphertext.size)
            .put(nonce)
            .put(ciphertext)
            .array()
    }

    @Synchronized
    fun decrypt(messageId: String, encrypted: ByteArray): ByteArray {
        check(!destroyed.get()) { "Session cipher has been destroyed" }
        require(messageId.isNotBlank()) { "Message ID is required as authenticated data" }
        require(encrypted.size > NONCE_BYTES + TAG_BYTES) { "Encrypted message is truncated" }
        val buffer = ByteBuffer.wrap(encrypted)
        val nonce = ByteArray(NONCE_BYTES).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(messageId.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    @Synchronized
    fun destroy() {
        if (destroyed.compareAndSet(false, true)) key.fill(0)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BYTES = 32
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
    }
}
