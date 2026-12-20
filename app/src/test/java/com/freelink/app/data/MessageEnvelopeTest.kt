package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEnvelopeTest {
    @Test
    fun envelopeRoundTripsThroughJson() {
        val original = MessageEnvelope.text("sender-device", "recipient-device", "Hello offline")
        val decoded = MessageEnvelope.fromJson(original.toJson())

        assertEquals(original.id, decoded.id)
        assertEquals(original.senderId, decoded.senderId)
        assertEquals(original.recipientId, decoded.recipientId)
        assertEquals(original.payload, decoded.payload)
        assertEquals(original.hopLimit, decoded.hopLimit)
        assertEquals(original.visitedDeviceIds, decoded.visitedDeviceIds)
    }

    @Test
    fun forwardingDecrementsHopLimit() {
        val original = MessageEnvelope.text("a", "b", "hello")
        assertEquals(original.hopLimit - 1, original.forwarded().hopLimit)
        assertTrue(original.forwarded().canRelay())
    }

    @Test
    fun forwardingAddsRelayToPathAndDecrementsHopCount() {
        val original = MessageEnvelope.text("origin", "destination", "hello")
        val forwarded = original.forwardedBy("relay-one")
        assertEquals(original.hopLimit - 1, forwarded.hopLimit)
        assertEquals(listOf("origin", "relay-one"), forwarded.visitedDeviceIds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun forwardingRejectsRelayAlreadyInPath() {
        MessageEnvelope.text("origin", "destination", "hello").forwardedBy("origin")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateVisitedDeviceIds() {
        MessageEnvelope.text("origin", "destination", "hello")
            .copy(visitedDeviceIds = listOf("origin", "relay", "origin"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRelayPathThatOmitsOriginalSender() {
        MessageEnvelope.text("origin", "destination", "hello")
            .copy(visitedDeviceIds = listOf("other-device"))
    }

    @Test
    fun zeroHopMessageCannotBeRelayed() {
        val original = MessageEnvelope.text("a", "b", "hello").copy(hopLimit = 0)
        assertFalse(original.canRelay())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedProtocolVersion() {
        MessageEnvelope.fromJson("""{"v":999,"id":"x","from":"a","to":"b","created":1,"expires":2,"hops":1,"payload":"hello"}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankSenderIdentity() {
        val valid = MessageEnvelope.text("a", "b", "hello")
        MessageEnvelope.fromJson(valid.copy(senderId = " ").toJson())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidExpiryTimestamp() {
        val valid = MessageEnvelope.text("a", "b", "hello")
        MessageEnvelope.fromJson(valid.copy(expiresAtMillis = valid.createdAtMillis).toJson())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMessageExpiryBeyondMaximumLifetime() {
        val now = System.currentTimeMillis()
        MessageEnvelope(
            senderId = "a",
            recipientId = "b",
            createdAtMillis = now,
            expiresAtMillis = now + MessageEnvelope.DEFAULT_TTL_MILLIS + 1,
            payload = "hello"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCreationTimestampTooFarInFuture() {
        val future = System.currentTimeMillis() + MessageEnvelope.MAX_FUTURE_SKEW_MILLIS + 10_000
        MessageEnvelope(
            senderId = "a",
            recipientId = "b",
            createdAtMillis = future,
            expiresAtMillis = future + 1_000,
            payload = "hello"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsControlCharactersInDeviceIdentity() {
        MessageEnvelope.text("sender\u0000device", "recipient", "hello")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedControlCharactersInPayload() {
        MessageEnvelope.text("sender", "recipient", "hello\u0000world")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedPayload() {
        val oversized = "x".repeat(MessageEnvelope.MAX_TEXT_LENGTH + 1)
        val json = MessageEnvelope.text("a", "b", oversized).toJson()
        MessageEnvelope.fromJson(json)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPayloadThatExceedsUtf8ByteLimit() {
        // Each emoji uses four UTF-8 bytes but only two UTF-16 code units.
        val oversizedUtf8 = "😀".repeat(MessageEnvelope.MAX_PAYLOAD_BYTES / 4 + 1)
        MessageEnvelope.text("sender", "recipient", oversizedUtf8)
    }

    @Test
    fun acceptsPayloadAtUtf8ByteLimit() {
        val exactLimit = "😀".repeat(MessageEnvelope.MAX_PAYLOAD_BYTES / 4)
        val message = MessageEnvelope.text("sender", "recipient", exactLimit)
        assertEquals(MessageEnvelope.MAX_PAYLOAD_BYTES, message.payload.toByteArray(Charsets.UTF_8).size)
    }

}
