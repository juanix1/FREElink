package com.freelink.app.data

/**
 * Transport-independent routing policy. A transport adapter supplies authenticated peer IDs
 * and sends the returned envelope; this class never claims end-to-end delivery itself.
 */
class StoreAndForwardRouter(
    private val localDeviceId: String,
    private val store: MessageStore
) {
    fun acceptIncoming(envelope: MessageEnvelope): IncomingDecision {
        if (envelope.isExpired()) return IncomingDecision.Rejected("Message expired")
        if (envelope.senderId == localDeviceId) return IncomingDecision.Rejected("Self-originated loop")
        val inserted = store.insert(envelope, MessageState.QUEUED, received = true)
        return if (inserted) IncomingDecision.Accepted() else IncomingDecision.Duplicate
    }

    /**
     * Builds candidate next hops from queued messages and the currently connected peers.
     * The caller must provide the authenticated immediate ingress peer for each message.
     *
     * This is a routing-policy foundation only: attempts and decremented hop limits are not
     * persisted, acknowledgements are not correlated to individual next hops, and the live
     * TCP transport does not yet invoke this method as a multi-hop relay.
     */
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
            ).map { peerId ->
                ForwardingCandidate(peerId, stored.envelope.forwarded())
            }
        }

    fun acknowledgeFinalDelivery(messageId: String) {
        store.updateState(messageId, MessageState.DELIVERED)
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
