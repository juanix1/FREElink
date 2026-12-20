package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayRoutingPolicyTest {
    @Test
    fun excludesIngressOriginAndLocalDevice() {
        val message = MessageEnvelope.text("origin", "destination", "hello")
        val nextHops = RelayRoutingPolicy.selectNextHops(
            envelope = message,
            localDeviceId = "relay",
            ingressPeerId = "previous-relay",
            connectedPeerIds = listOf(
                "relay", "previous-relay", "origin", "next-relay", "destination", "next-relay"
            )
        )

        assertEquals(listOf("next-relay", "destination"), nextHops)
    }

    @Test
    fun refusesExpiredOrZeroHopMessages() {
        val message = MessageEnvelope.text("origin", "destination", "hello")
        assertTrue(
            RelayRoutingPolicy.selectNextHops(
                message.copy(hopLimit = 0), "relay", "previous", listOf("next")
            ).isEmpty()
        )
        assertTrue(
            RelayRoutingPolicy.selectNextHops(
                message, "relay", "previous", listOf("next"), nowMillis = message.expiresAtMillis
            ).isEmpty()
        )
    }

    @Test
    fun doesNotForwardMessageAddressedToThisDevice() {
        val message = MessageEnvelope.text("origin", "relay", "hello")
        assertTrue(
            RelayRoutingPolicy.selectNextHops(
                message, "relay", "previous", listOf("next")
            ).isEmpty()
        )
    }
}
