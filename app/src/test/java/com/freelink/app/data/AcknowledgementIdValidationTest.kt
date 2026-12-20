package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AcknowledgementIdValidationTest {
    @Test
    fun acceptsValidMessageId() {
        assertEquals("message-123", validateAcknowledgementId("message-123"))
    }

    @Test
    fun rejectsBlankId() {
        assertThrows(IllegalArgumentException::class.java) {
            validateAcknowledgementId("  ")
        }
    }

    @Test
    fun rejectsOversizedId() {
        assertThrows(IllegalArgumentException::class.java) {
            validateAcknowledgementId("x".repeat(65))
        }
    }

    @Test
    fun rejectsControlCharacters() {
        assertThrows(IllegalArgumentException::class.java) {
            validateAcknowledgementId("message\n123")
        }
    }
}
