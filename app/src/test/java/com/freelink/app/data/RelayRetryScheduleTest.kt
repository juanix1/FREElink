package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayRetryScheduleTest {
    @Test
    fun retryDelayUsesExponentialBackoff() {
        assertEquals(5_000L, RelayRetrySchedule.retryDelayMillis(0))
        assertEquals(10_000L, RelayRetrySchedule.retryDelayMillis(1))
        assertEquals(20_000L, RelayRetrySchedule.retryDelayMillis(2))
    }

    @Test
    fun retryDelayIsCapped() {
        assertEquals(300_000L, RelayRetrySchedule.retryDelayMillis(6))
        assertEquals(300_000L, RelayRetrySchedule.retryDelayMillis(20))
    }

    @Test
    fun retryBudgetStopsAtConfiguredAttemptLimit() {
        assertFalse(RelayRetrySchedule.isExhausted(7))
        assertTrue(RelayRetrySchedule.isExhausted(8))
        assertTrue(RelayRetrySchedule.isExhausted(20))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeAttemptCountIsRejected() {
        RelayRetrySchedule.retryDelayMillis(-1)
    }
}
