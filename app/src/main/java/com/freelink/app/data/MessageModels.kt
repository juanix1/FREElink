package com.freelink.app.data

import org.json.JSONObject
import java.util.UUID

/**
 * Versioned, transport-neutral message envelope. Payloads are UTF-8 text in this first MVP.
 * The envelope is routing metadata, not proof that a recipient has received the message.
 */
data class MessageEnvelope(
    val id: String = UUID.randomUUID().toString(),
    val senderId: String,
    val recipientId: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val expiresAtMillis: Long,
    val hopLimit: Int = DEFAULT_HOP_LIMIT,
    val payload: String,
    val protocolVersion: Int = CURRENT_PROTOCOL_VERSION
) {
    init {
        require(id.isNotBlank() && id.length <= MAX_ID_LENGTH && !id.any { it.isISOControl() }) {
            "Invalid message ID"
        }
        require(senderId.isNotBlank() && senderId.length <= MAX_IDENTITY_LENGTH &&
            !senderId.any { it.isISOControl() }) { "Invalid sender ID" }
        require(recipientId.isNotBlank() && recipientId.length <= MAX_IDENTITY_LENGTH &&
            !recipientId.any { it.isISOControl() }) { "Invalid recipient ID" }
        require(createdAtMillis > 0 && expiresAtMillis > createdAtMillis) {
            "Invalid message timestamps"
        }
        require(createdAtMillis <= System.currentTimeMillis() + MAX_FUTURE_SKEW_MILLIS) {
            "Message creation time is too far in the future"
        }
        require(expiresAtMillis - createdAtMillis in 1..DEFAULT_TTL_MILLIS) {
            "Message expiry exceeds the maximum message lifetime"
        }
        require(hopLimit in 0..DEFAULT_HOP_LIMIT) { "Invalid hop limit" }
        require(payload.isNotBlank() && payload.length <= MAX_TEXT_LENGTH) {
            "Invalid message payload"
        }
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
            "Message payload exceeds the UTF-8 byte limit"
        }
        require(payload.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }) {
            "Message payload contains unsupported control characters"
        }
        require(protocolVersion == CURRENT_PROTOCOL_VERSION) { "Unsupported message protocol" }
    }

    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean =
        expiresAtMillis <= nowMillis

    fun canRelay(nowMillis: Long = System.currentTimeMillis()): Boolean =
        !isExpired(nowMillis) && hopLimit > 0

    fun forwarded(): MessageEnvelope = copy(hopLimit = (hopLimit - 1).coerceAtLeast(0))

    fun toJson(): String = JSONObject()
        .put("v", protocolVersion)
        .put("id", id)
        .put("from", senderId)
        .put("to", recipientId)
        .put("created", createdAtMillis)
        .put("expires", expiresAtMillis)
        .put("hops", hopLimit)
        .put("payload", payload)
        .toString()

    companion object {
        const val CURRENT_PROTOCOL_VERSION = 1
        const val DEFAULT_HOP_LIMIT = 5
        const val MAX_ID_LENGTH = 64
        const val MAX_IDENTITY_LENGTH = 128
        const val MAX_FUTURE_SKEW_MILLIS = 5L * 60L * 1000L
        const val DEFAULT_TTL_MILLIS = 24L * 60L * 60L * 1000L

        fun text(senderId: String, recipientId: String, body: String): MessageEnvelope =
            MessageEnvelope(
                senderId = senderId,
                recipientId = recipientId,
                expiresAtMillis = System.currentTimeMillis() + DEFAULT_TTL_MILLIS,
                payload = body
            )

        fun fromJson(json: String): MessageEnvelope {
            val value = JSONObject(json)
            require(value.getInt("v") == CURRENT_PROTOCOL_VERSION) { "Unsupported message protocol" }
            val id = value.getString("id")
            val sender = value.getString("from")
            val recipient = value.getString("to")
            val created = value.getLong("created")
            val expires = value.getLong("expires")
            val hops = value.getInt("hops")
            val body = value.getString("payload")
            return MessageEnvelope(
                id = id,
                senderId = sender,
                recipientId = recipient,
                createdAtMillis = created,
                expiresAtMillis = expires,
                hopLimit = hops,
                payload = body,
                protocolVersion = value.getInt("v")
            )
        }

        const val MAX_TEXT_LENGTH = 8_000
        const val MAX_PAYLOAD_BYTES = 8_000
    }
}

enum class MessageState {
    QUEUED, SENT_TO_PEER, DELIVERED, FAILED
}

data class StoredMessage(
    val envelope: MessageEnvelope,
    val state: MessageState,
    val received: Boolean
)


/** Durable status for one message's forwarding attempt to one immediate peer. */
enum class RelayAttemptState {
    QUEUED, WAITING_ACK, RETRY, ACCEPTED, FAILED, CANCELLED
}

data class PersistedRelayAttempt(
    val peerId: String,
    val envelope: MessageEnvelope,
    val attemptCount: Int,
    val state: RelayAttemptState,
    val nextAttemptAtMillis: Long
)
