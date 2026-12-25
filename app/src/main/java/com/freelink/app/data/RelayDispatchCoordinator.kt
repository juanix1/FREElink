package com.freelink.app.data

/**
 * Connects the durable relay queue to active authenticated peer sessions.
 *
 * The registry must only contain sessions created after the peer-authentication layer
 * has verified the remote identity. A successful sendTo() means queued to the local
 * transport writer; it is not proof of remote receipt. The next-hop ACK is separate.
 */
class RelayDispatchCoordinator(
    private val queue: RelayAttemptQueue,
    private val sessions: PeerSessionRegistry
) {
    data class DispatchResult(
        val considered: Int,
        val queuedToTransport: Int,
        val waitingForPeer: Int,
        val stateUpdateFailures: Int
    )

    @Synchronized
    fun dispatchDue(
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 100
    ): DispatchResult {
        val due = queue.pendingForwardingAttempts(nowMillis, limit.coerceIn(1, 500))
        var queued = 0
        var waiting = 0
        var stateFailures = 0

        due.forEach { attempt ->
            val sentToTransport = sessions.sendTo(attempt.peerId, attempt.envelope)
            if (sentToTransport) {
                if (queue.markForwardingSent(attempt.envelope.id, attempt.peerId, nowMillis)) {
                    queued++
                } else {
                    stateFailures++
                }
            } else {
                if (queue.markForwardingRetry(
                    attempt.envelope.id,
                    attempt.peerId,
                    NO_AUTHENTICATED_SESSION,
                    nowMillis
                )) {
                    waiting++
                } else {
                    stateFailures++
                }
            }
        }

        return DispatchResult(
            considered = due.size,
            queuedToTransport = queued,
            waitingForPeer = waiting,
            stateUpdateFailures = stateFailures
        )
    }

    /** Called only for an ACK received on the same authenticated peer session. */
    fun acknowledgeNextHop(
        messageId: String,
        authenticatedPeerId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = queue.acknowledgeForwardingHop(messageId, authenticatedPeerId, nowMillis)

    companion object {
        private const val NO_AUTHENTICATED_SESSION = "No authenticated live session for next hop"
    }
}
