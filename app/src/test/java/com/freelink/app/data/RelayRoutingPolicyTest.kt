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

        assertEquals(listOf("destination"), nextHops)
    }

    @Test
    fun fallsBackToOtherPeersWhenRecipientIsNotConnected() {
        val message = MessageEnvelope.text("origin", "far-away-recipient", "hello")
        val nextHops = RelayRoutingPolicy.selectNextHops(
            envelope = message,
            localDeviceId = "relay",
            ingressPeerId = "previous-relay",
            connectedPeerIds = listOf("next-a", "next-b")
        )

        assertEquals(listOf("next-a", "next-b"), nextHops)
    }

    @Test
    fun excludesEveryDeviceAlreadyInRelayPath() {
        val message = MessageEnvelope.text("origin", "far-away", "hello")
            .forwardedBy("relay-one")
            .forwardedBy("relay-two")
        val nextHops = RelayRoutingPolicy.selectNextHops(
            envelope = message,
            localDeviceId = "relay-three",
            ingressPeerId = "relay-two",
            connectedPeerIds = listOf("origin", "relay-one", "relay-two", "relay-three", "fresh-peer")
        )
        assertEquals(listOf("fresh-peer"), nextHops)
    }

    @Test
    fun doesNotSelectAnyPeerWhenEveryCandidateIsAlreadyVisited() {
        val message = MessageEnvelope.text("origin", "destination", "hello")
            .forwardedBy("relay-one")
        val candidates = RelayRoutingPolicy.selectNextHops(
            message, "relay-two", "relay-one",
            listOf("origin", "relay-one", "relay-two")
        )
        assertTrue(candidates.isEmpty())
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
