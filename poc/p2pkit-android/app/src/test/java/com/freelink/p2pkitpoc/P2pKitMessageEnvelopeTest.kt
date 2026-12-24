package com.freelink.p2pkitpoc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class P2pKitMessageEnvelopeTest {
    @Test
    fun jsonRoundTripPreservesProductionV1Fields() {
        val envelope = P2pKitMessageEnvelope.text(
            senderId = "peer-a",
            recipientId = "peer-b",
            body = "hello offline",
            nowMillis = System.currentTimeMillis()
        )

        assertEquals(envelope, P2pKitMessageEnvelope.fromJson(envelope.toJson()))
    }

    @Test
    fun relayDecrementsHopBudgetAndAppendsRelayExactlyOnce() {
        val envelope = P2pKitMessageEnvelope.text(
            "origin", "destination", "relay me", nowMillis = System.currentTimeMillis()
        )

        val forwarded = envelope.forwardedBy("relay-1")

        assertEquals(envelope.hopLimit - 1, forwarded.hopLimit)
        assertEquals(listOf("origin", "relay-1"), forwarded.visitedDeviceIds)
        assertThrows(IllegalArgumentException::class.java) {
            forwarded.forwardedBy("relay-1")
        }
    }

    @Test
    fun expiredMessageCannotBeRelayed() {
        val envelope = P2pKitMessageEnvelope.text(
            "origin", "destination", "expired", nowMillis = System.currentTimeMillis()
        )

        assertTrue(envelope.isExpired(envelope.expiresAtMillis))
        assertFalse(envelope.canRelay(envelope.expiresAtMillis))
    }

    @Test
    fun sessionBindingRejectsSpoofedSenderAndWrongRecipient() {
        val envelope = P2pKitMessageEnvelope.text(
            "peer-a", "peer-b", "hello", nowMillis = System.currentTimeMillis()
        )

        assertThrows(IllegalArgumentException::class.java) {
            envelope.validateSession("attacker", "peer-b")
        }
        assertThrows(IllegalArgumentException::class.java) {
            envelope.validateSession("peer-a", "another-device")
        }
        envelope.validateSession("peer-a", "peer-b")
    }

    @Test
    fun unsupportedProtocolVersionIsRejected() {
        val json = P2pKitMessageEnvelope.text(
            "peer-a", "peer-b", "hello", nowMillis = System.currentTimeMillis()
        ).toJson().replace("\"v\":1", "\"v\":99")

        assertThrows(IllegalArgumentException::class.java) {
            P2pKitMessageEnvelope.fromJson(json)
        }
    }
}
