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
            require(id.isNotBlank() && id.length <= 64) { "Invalid message ID" }
            require(sender.isNotBlank() && sender.length <= 128) { "Invalid sender ID" }
            require(recipient.isNotBlank() && recipient.length <= 128) { "Invalid recipient ID" }
            require(created > 0 && expires > created) { "Invalid message timestamps" }
            require(hops in 0..DEFAULT_HOP_LIMIT) { "Invalid hop limit" }
            require(body.isNotBlank() && body.length <= MAX_TEXT_LENGTH) { "Invalid message payload" }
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
