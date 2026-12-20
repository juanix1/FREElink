package com.freelink.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SessionCipherTest {
    @Test
    fun encryptsAndDecryptsWithMessageIdBoundAsAad() {
        val key = ByteArray(32) { it.toByte() }
        val cipher = SessionCipher(key)
        val plain = "FREElink offline message".toByteArray()
        val encrypted = cipher.encrypt("message-123", plain)

        assertArrayEquals(plain, cipher.decrypt("message-123", encrypted))
        assertNotEquals(plain.toList(), encrypted.toList())
        cipher.destroy()
    }

    @Test(expected = javax.crypto.AEADBadTagException::class)
    fun rejectsWrongMessageId() {
        val cipher = SessionCipher(ByteArray(32) { 7 })
        val encrypted = cipher.encrypt("original-id", "hello".toByteArray())
        cipher.decrypt("different-id", encrypted)
    }

    @Test(expected = javax.crypto.AEADBadTagException::class)
    fun rejectsTamperedCiphertext() {
        val cipher = SessionCipher(ByteArray(32) { 9 })
        val encrypted = cipher.encrypt("message-456", "hello".toByteArray())
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        cipher.decrypt("message-456", encrypted)
    }

    @Test(expected = IllegalStateException::class)
    fun refusesEncryptionAfterDestroy() {
        val cipher = SessionCipher(ByteArray(32) { 3 })
        cipher.destroy()
        cipher.encrypt("message-after-destroy", "hello".toByteArray())
    }

    @Test(expected = IllegalStateException::class)
    fun refusesDecryptionAfterDestroy() {
        val cipher = SessionCipher(ByteArray(32) { 4 })
        val encrypted = cipher.encrypt("message-before-destroy", "hello".toByteArray())
        cipher.destroy()
        cipher.decrypt("message-before-destroy", encrypted)
    }

    @Test
    fun encryptsAndDecryptsEmptyPayload() {
        val cipher = SessionCipher(ByteArray(32) { 6 })
        val encrypted = cipher.encrypt("empty-payload", ByteArray(0))
        assertArrayEquals(ByteArray(0), cipher.decrypt("empty-payload", encrypted))
        cipher.destroy()
    }

    @Test
    fun copiesCallerKeyMaterial() {
        val suppliedKey = ByteArray(32) { 5 }
        val cipher = SessionCipher(suppliedKey)
        suppliedKey.fill(0)
        val plain = "key copy check".toByteArray()
        val encrypted = cipher.encrypt("key-copy", plain)
        assertArrayEquals(plain, cipher.decrypt("key-copy", encrypted))
        cipher.destroy()
    }

}
