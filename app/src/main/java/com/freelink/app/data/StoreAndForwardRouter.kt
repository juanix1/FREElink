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
     * Returns eligible envelopes with a decremented hop limit.
     *
     * Last-hop exclusion is deliberately not attempted here: senderId identifies
     * the original author, not the peer that most recently forwarded the packet.
     * A transport/router integration must track the immediate ingress peer before
     * selecting egress peers, otherwise the message may bounce between relays.
     */
    fun messagesToForward(): List<MessageEnvelope> =
        store.queuedForRelay().map { it.envelope }
            .filter { it.recipientId != localDeviceId && it.canRelay() }
            .map { it.forwarded() }

    fun acknowledgeFinalDelivery(messageId: String) {
        store.updateState(messageId, MessageState.DELIVERED)
    }

    sealed class IncomingDecision {
        data object Duplicate : IncomingDecision()
        data class Accepted(val messageStored: Boolean = true) : IncomingDecision()
        data class Rejected(val reason: String) : IncomingDecision()
    }
}
