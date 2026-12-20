package com.freelink.app.data

/**
 * Selects safe next-hop candidates for a received message.
 *
 * Peer IDs must come from an authenticated connection layer. This policy only prevents
 * immediate bounce-back and obvious return-to-origin loops; it is not a mesh protocol,
 * durable route tracker, or proof of delivery.
 */
object RelayRoutingPolicy {
    fun selectNextHops(
        envelope: MessageEnvelope,
        localDeviceId: String,
        ingressPeerId: String,
        connectedPeerIds: Collection<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<String> {
        if (!envelope.canRelay(nowMillis)) return emptyList()
        if (envelope.recipientId == localDeviceId) return emptyList()

        val candidates = connectedPeerIds.asSequence()
            .filter { it.isNotBlank() }
            .filter { it != localDeviceId }
            .filter { it != ingressPeerId }
            .filter { it != envelope.senderId }
            .filter { it !in envelope.visitedDeviceIds }
            .distinct()
            .toList()

        // If the final recipient is directly connected, avoid broadcasting to every peer.
        return if (envelope.recipientId in candidates) {
            listOf(envelope.recipientId)
        } else {
            candidates
        }
    }
}
