package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.charset.CharacterCodingException

class FrameUtf8DecoderTest {
    @Test
    fun decodesValidUnicode() {
        val original = "FREElink — habari 👋"
        assertEquals(original, FrameUtf8Decoder.decode(original.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun rejectsMalformedUtf8InsteadOfReplacingBytes() {
        val malformed = byteArrayOf(0xC3.toByte(), 0x28)
        assertThrows(CharacterCodingException::class.java) {
            FrameUtf8Decoder.decode(malformed)
        }
    }

    @Test
    fun rejectsTruncatedUtf8Sequence() {
        val truncated = byteArrayOf(0xF0.toByte(), 0x9F.toByte(), 0x91.toByte())
        assertThrows(CharacterCodingException::class.java) {
            FrameUtf8Decoder.decode(truncated)
        }
    }
}
