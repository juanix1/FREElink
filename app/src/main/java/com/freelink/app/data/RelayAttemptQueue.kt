package com.freelink.app.data

/** Persistence boundary used by the relay dispatcher. */
interface RelayAttemptQueue {
    fun pendingForwardingAttempts(
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 100
    ): List<PersistedRelayAttempt>

    fun markForwardingSent(
        messageId: String,
        peerId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean

    fun markForwardingRetry(
        messageId: String,
        peerId: String,
        reason: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean

    /** Acknowledges acceptance by the immediate next hop, not final delivery. */
    fun acknowledgeForwardingHop(
        messageId: String,
        peerId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean
}
