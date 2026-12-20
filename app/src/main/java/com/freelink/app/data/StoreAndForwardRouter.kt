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
        return if (inserted) IncomingDecision.Accepted else IncomingDecision.Duplicate
    }

    fun messagesToForward(excludedPeerId: String? = null): List<MessageEnvelope> =
        store.queuedForRelay().map { it.envelope }
            .filter { it.recipientId != localDeviceId && it.canRelay() }
            .filter { excludedPeerId == null || it.senderId != excludedPeerId }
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
