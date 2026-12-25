package com.freelink.p2pkitpoc

import org.json.JSONArray
import org.json.JSONObject

/**
 * Receipt sent over an authenticated immediate-peer session.
 *
 * routePath is ordered from the original sender to the current final recipient. Final receipts
 * travel backwards one authenticated hop at a time; finalRecipientId remains unchanged.
 */
data class P2pKitHopAck(
    val messageId: String,
    val fromPeerId: String,
    val toPeerId: String,
    val finalRecipientAccepted: Boolean,
    val receivedAtMillis: Long,
    val routePath: List<String> = emptyList(),
    val finalRecipientId: String? = null
) {
    init {
        require(validId(messageId, MAX_MESSAGE_ID_LENGTH)) { "Invalid acknowledged message ID" }
        require(validId(fromPeerId, MAX_PEER_ID_LENGTH)) { "Invalid ACK sender ID" }
        require(validId(toPeerId, MAX_PEER_ID_LENGTH)) { "Invalid ACK recipient ID" }
        require(receivedAtMillis > 0) { "Invalid ACK timestamp" }
        require(routePath.size in 2..MAX_ROUTE_LENGTH) { "Invalid ACK route path" }
        require(routePath.distinct().size == routePath.size) { "ACK route contains a loop" }
        require(routePath.all { validId(it, MAX_PEER_ID_LENGTH) }) { "Invalid peer in ACK route" }
        require(routePath.zipWithNext().any { (a, b) -> a == fromPeerId && b == toPeerId } ||
            routePath.zipWithNext().any { (a, b) -> a == toPeerId && b == fromPeerId }) {
            "ACK peers are not adjacent in the route"
        }
        if (finalRecipientAccepted) {
            require(validId(finalRecipientId.orEmpty(), MAX_PEER_ID_LENGTH)) {
                "Final receipt requires a final recipient identity"
            }
            require(routePath.last() == finalRecipientId) {
                "Final recipient does not match the route"
            }
        } else {
            require(finalRecipientId == null) { "Hop receipt cannot name a final recipient" }
        }
    }

    /** Returns this device's index in the origin-to-recipient route. */
    fun validateReverseRoute(authenticatedPeerId: String, localPeerId: String): Int {
        require(fromPeerId == authenticatedPeerId) {
            "ACK sender does not match authenticated peer"
        }
        require(toPeerId == localPeerId) {
            "ACK recipient does not match this device"
        }
        val localIndex = routePath.indexOf(localPeerId)
        require(localIndex >= 0 && localIndex < routePath.lastIndex) {
            "ACK route does not place this device before the final recipient"
        }
        require(routePath[localIndex + 1] == authenticatedPeerId) {
            "ACK did not arrive from the next downstream route peer"
        }
        return localIndex
    }

    fun toJson(): String = JSONObject()
        .put("type", TYPE)
        .put("v", VERSION)
        .put("message_id", messageId)
        .put("from", fromPeerId)
        .put("to", toPeerId)
        .put("final_recipient_accepted", finalRecipientAccepted)
        .put("received_at", receivedAtMillis)
        .put("route_path", JSONArray().apply { routePath.forEach { put(it) } })
        .put("final_recipient_id", finalRecipientId)
        .toString()

    companion object {
        const val TYPE = "hop_ack"
        const val VERSION = 2
        private const val MAX_MESSAGE_ID_LENGTH = 64
        private const val MAX_PEER_ID_LENGTH = 128
        private const val MAX_ROUTE_LENGTH = 7

        private fun validId(value: String, maxLength: Int): Boolean =
            value.isNotBlank() && value.length <= maxLength && !value.any { it.isISOControl() }

        fun fromJson(json: String): P2pKitHopAck {
            val value = JSONObject(json)
            require(value.getString("type") == TYPE) { "Unsupported control frame" }
            require(value.getInt("v") == VERSION) { "Unsupported ACK protocol" }
            val route = value.optJSONArray("route_path")
                ?: throw IllegalArgumentException("ACK route path is required")
            return P2pKitHopAck(
                messageId = value.getString("message_id"),
                fromPeerId = value.getString("from"),
                toPeerId = value.getString("to"),
                finalRecipientAccepted = value.getBoolean("final_recipient_accepted"),
                receivedAtMillis = value.getLong("received_at"),
                routePath = (0 until route.length()).map { route.getString(it) },
                finalRecipientId = value.optString("final_recipient_id").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }
}
