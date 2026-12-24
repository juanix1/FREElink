package com.freelink.p2pkitpoc

import org.json.JSONObject

/** Authenticated immediate-peer receipt. A final receipt is used only for direct delivery. */
data class P2pKitHopAck(
    val messageId: String,
    val fromPeerId: String,
    val toPeerId: String,
    val finalRecipientAccepted: Boolean,
    val receivedAtMillis: Long
) {
    init {
        require(validId(messageId, MAX_MESSAGE_ID_LENGTH)) { "Invalid acknowledged message ID" }
        require(validId(fromPeerId, MAX_PEER_ID_LENGTH)) { "Invalid ACK sender ID" }
        require(validId(toPeerId, MAX_PEER_ID_LENGTH)) { "Invalid ACK recipient ID" }
        require(receivedAtMillis > 0) { "Invalid ACK timestamp" }
    }

    fun validateSession(authenticatedPeerId: String, localPeerId: String) {
        require(fromPeerId == authenticatedPeerId) {
            "ACK sender does not match authenticated peer"
        }
        require(toPeerId == localPeerId) {
            "ACK recipient does not match this device"
        }
    }

    fun toJson(): String = JSONObject()
        .put("type", TYPE)
        .put("v", VERSION)
        .put("message_id", messageId)
        .put("from", fromPeerId)
        .put("to", toPeerId)
        .put("final_recipient_accepted", finalRecipientAccepted)
        .put("received_at", receivedAtMillis)
        .toString()

    companion object {
        const val TYPE = "hop_ack"
        const val VERSION = 1
        private const val MAX_MESSAGE_ID_LENGTH = 64
        private const val MAX_PEER_ID_LENGTH = 128

        fun fromJson(json: String): P2pKitHopAck {
            val value = JSONObject(json)
            require(value.getString("type") == TYPE) { "Unsupported control frame" }
            require(value.getInt("v") == VERSION) { "Unsupported ACK protocol" }
            return P2pKitHopAck(
                messageId = value.getString("message_id"),
                fromPeerId = value.getString("from"),
                toPeerId = value.getString("to"),
                finalRecipientAccepted = value.getBoolean("final_recipient_accepted"),
                receivedAtMillis = value.getLong("received_at")
            )
        }

        private fun validId(value: String, maxLength: Int): Boolean =
            value.isNotBlank() && value.length <= maxLength && !value.any { it.isISOControl() }
    }
}
