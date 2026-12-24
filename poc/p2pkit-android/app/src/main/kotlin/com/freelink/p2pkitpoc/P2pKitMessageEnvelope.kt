package com.freelink.p2pkitpoc

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * PoC copy of FREElink's transport-neutral MessageEnvelope v1 schema.
 *
 * It intentionally mirrors the production JSON keys so the secure P2pKit
 * session can be exercised before the production app adopts a secure channel.
 */
data class P2pKitMessageEnvelope(
    val id: String = UUID.randomUUID().toString(),
    val senderId: String,
    val recipientId: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val hopLimit: Int = DEFAULT_HOP_LIMIT,
    val payload: String,
    val visitedDeviceIds: List<String> = listOf(senderId),
    val protocolVersion: Int = CURRENT_PROTOCOL_VERSION
) {
    init {
        require(validId(id, MAX_ID_LENGTH)) { "Invalid message ID" }
        require(validId(senderId, MAX_IDENTITY_LENGTH)) { "Invalid sender ID" }
        require(validId(recipientId, MAX_IDENTITY_LENGTH)) { "Invalid recipient ID" }
        require(createdAtMillis > 0 && expiresAtMillis > createdAtMillis) {
            "Invalid message timestamps"
        }
        require(expiresAtMillis - createdAtMillis in 1..MAX_TTL_MILLIS) {
            "Message expiry exceeds the maximum lifetime"
        }
        require(createdAtMillis <= System.currentTimeMillis() + MAX_FUTURE_SKEW_MILLIS) {
            "Message creation time is too far in the future"
        }
        require(hopLimit in 0..DEFAULT_HOP_LIMIT) { "Invalid hop limit" }
        require(visitedDeviceIds.size <= DEFAULT_HOP_LIMIT + 1) { "Relay path is too long" }
        require(visitedDeviceIds.distinct().size == visitedDeviceIds.size) {
            "Relay path contains a loop"
        }
        require(visitedDeviceIds.all { validId(it, MAX_IDENTITY_LENGTH) }) {
            "Relay path contains an invalid device ID"
        }
        require(senderId in visitedDeviceIds) { "Relay path must include the original sender" }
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

    fun forwardedBy(relayDeviceId: String): P2pKitMessageEnvelope {
        require(canRelay()) { "Message has no remaining relay hops" }
        require(validId(relayDeviceId, MAX_IDENTITY_LENGTH)) { "Invalid relay device ID" }
        require(relayDeviceId !in visitedDeviceIds) { "Relay loop detected" }
        return copy(
            hopLimit = hopLimit - 1,
            visitedDeviceIds = visitedDeviceIds + relayDeviceId
        )
    }

    /** Bind application sender/recipient fields to the authenticated P2pKit session. */
    fun validateSession(authenticatedSenderId: String, localRecipientId: String) {
        require(senderId == authenticatedSenderId) {
            "Envelope sender does not match authenticated peer"
        }
        require(recipientId == localRecipientId) {
            "Envelope recipient does not match this device"
        }
    }

    fun toJson(): String = JSONObject()
        .put("v", protocolVersion)
        .put("id", id)
        .put("from", senderId)
        .put("to", recipientId)
        .put("created", createdAtMillis)
        .put("expires", expiresAtMillis)
        .put("hops", hopLimit)
        .put("payload", payload)
        .put("visited", JSONArray().apply { visitedDeviceIds.forEach { put(it) } })
        .toString()

    companion object {
        const val CURRENT_PROTOCOL_VERSION = 1
        const val DEFAULT_HOP_LIMIT = 5
        const val MAX_ID_LENGTH = 64
        const val MAX_IDENTITY_LENGTH = 128
        const val MAX_FUTURE_SKEW_MILLIS = 5L * 60L * 1000L
        const val MAX_TTL_MILLIS = 24L * 60L * 60L * 1000L
        const val MAX_TEXT_LENGTH = 8_000
        const val MAX_PAYLOAD_BYTES = 8_000

        fun text(
            senderId: String,
            recipientId: String,
            body: String,
            nowMillis: Long = System.currentTimeMillis()
        ) = P2pKitMessageEnvelope(
            senderId = senderId,
            recipientId = recipientId,
            createdAtMillis = nowMillis,
            expiresAtMillis = nowMillis + MAX_TTL_MILLIS,
            payload = body
        )

        fun fromJson(json: String): P2pKitMessageEnvelope {
            val value = JSONObject(json)
            val visitedJson = value.getJSONArray("visited")
            val visited = (0 until visitedJson.length()).map { visitedJson.getString(it) }
            return P2pKitMessageEnvelope(
                id = value.getString("id"),
                senderId = value.getString("from"),
                recipientId = value.getString("to"),
                createdAtMillis = value.getLong("created"),
                expiresAtMillis = value.getLong("expires"),
                hopLimit = value.getInt("hops"),
                payload = value.getString("payload"),
                visitedDeviceIds = visited,
                protocolVersion = value.getInt("v")
            )
        }

        private fun validId(value: String, maxLength: Int): Boolean =
            value.isNotBlank() && value.length <= maxLength && !value.any { it.isISOControl() }
    }
}
