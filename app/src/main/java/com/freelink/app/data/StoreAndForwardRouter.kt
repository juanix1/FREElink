package com.freelink.app.data

/**
 * Routing policy and durable relay-queue coordinator.
 *
 * Peer IDs supplied here must come from an authenticated connection layer. This class does
 * not authenticate peers and is not yet wired to the live TCP transport.
 */
class StoreAndForwardRouter(
    private val localDeviceId: String,
    private val store: MessageStore
) {
    fun acceptIncoming(envelope: MessageEnvelope): IncomingDecision {
        if (envelope.isExpired()) return IncomingDecision.Rejected("Message expired")
        if (envelope.senderId == localDeviceId || localDeviceId in envelope.visitedDeviceIds) {
            return IncomingDecision.Rejected("Relay path already contains this device")
        }
        val inserted = store.insert(envelope, MessageState.QUEUED, received = true)
        return if (inserted) IncomingDecision.Accepted() else IncomingDecision.Duplicate
    }

    /** Builds candidate next hops from queued messages and connected authenticated peers. */
    fun messagesToForward(
        ingressPeerId: String,
        connectedPeerIds: Collection<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ForwardingCandidate> =
        store.queuedForRelay(nowMillis).flatMap { stored ->
            RelayRoutingPolicy.selectNextHops(
                envelope = stored.envelope,
                localDeviceId = localDeviceId,
                ingressPeerId = ingressPeerId,
                connectedPeerIds = connectedPeerIds,
                nowMillis = nowMillis
            ).mapNotNull { peerId ->
                runCatching {
                    ForwardingCandidate(peerId, stored.envelope.forwardedBy(localDeviceId))
                }.getOrNull()
            }
        }

    /**
     * Saves candidate next hops before any transport send. The forwarded hop limit is persisted,
     * so a restart cannot accidentally restore the original hop budget.
     */
    fun persistForwardingCandidates(
        ingressPeerId: String,
        connectedPeerIds: Collection<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = messagesToForward(ingressPeerId, connectedPeerIds, nowMillis).count { candidate ->
        store.queueRelayAttempt(
            messageId = candidate.envelope.id,
            peerId = candidate.peerId,
            forwardedHopLimit = candidate.envelope.hopLimit,
            forwardedVisitedDeviceIds = candidate.envelope.visitedDeviceIds,
            nowMillis = nowMillis
        )
    }

    /** Due work survives process death and contains the already-decremented envelope. */
    fun pendingForwardingAttempts(
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 100
    ): List<PersistedRelayAttempt> = store.pendingRelayAttempts(nowMillis, limit)

    /** Records an attempted write; it does not claim that the next hop received the message. */
    fun markForwardingSent(messageId: String, peerId: String, nowMillis: Long = System.currentTimeMillis()): Boolean =
        store.markRelayAttemptSent(messageId, peerId, nowMillis)

    fun markForwardingRetry(
        messageId: String,
        peerId: String,
        reason: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = store.retryRelayAttempt(messageId, peerId, reason, nowMillis)

    /** Confirms only acceptance by this immediate relay hop, never final-recipient delivery. */
    fun acknowledgeForwardingHop(
        messageId: String,
        peerId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = store.acknowledgeRelayHop(messageId, peerId, nowMillis)

    fun acknowledgeFinalDelivery(messageId: String) {
        store.updateState(messageId, MessageState.DELIVERED)
        store.cancelRelayAttempts(messageId)
    }

    data class ForwardingCandidate(
        val peerId: String,
        val envelope: MessageEnvelope
    )

    sealed class IncomingDecision {
        data object Duplicate : IncomingDecision()
        data class Accepted(val messageStored: Boolean = true) : IncomingDecision()
        data class Rejected(val reason: String) : IncomingDecision()
    }
}
