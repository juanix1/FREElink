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
}
