package com.freelink.app.data

/** Bounded retry schedule for a relay hop awaiting its immediate peer's receipt. */
object RelayRetrySchedule {
    const val MAX_ATTEMPTS = 8
    const val ACK_TIMEOUT_MILLIS = 30_000L
    private const val BASE_DELAY_MILLIS = 5_000L
    private const val MAX_DELAY_MILLIS = 5 * 60_000L

    fun retryDelayMillis(attemptCount: Int): Long {
        require(attemptCount >= 0) { "Attempt count cannot be negative" }
        return (BASE_DELAY_MILLIS * (1L shl attemptCount.coerceAtMost(6)))
            .coerceAtMost(MAX_DELAY_MILLIS)
    }

    fun isExhausted(attemptCount: Int): Boolean {
        require(attemptCount >= 0) { "Attempt count cannot be negative" }
        return attemptCount >= MAX_ATTEMPTS
    }
}
