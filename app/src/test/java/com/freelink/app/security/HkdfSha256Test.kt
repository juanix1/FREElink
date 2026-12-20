package com.freelink.app.security

import org.junit.Assert.assertEquals
import org.junit.Test

class HkdfSha256Test {
    @Test
    fun matchesRfc5869Sha256TestCaseOne() {
        val ikm = ByteArray(22) { 0x0b.toByte() }
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")

        val output = HkdfSha256.derive(ikm, salt, info, 42)

        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            output.toHex()
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutputLongerThanRfcLimit() {
        HkdfSha256.derive(byteArrayOf(1), byteArrayOf(), byteArrayOf(), 255 * 32 + 1)
    }

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
