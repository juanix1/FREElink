package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerSessionRegistryTest {
    @Test
    fun routesOnlyToTheRequestedAuthenticatedPeer() {
        val registry = PeerSessionRegistry()
        val sentToA = mutableListOf<MessageEnvelope>()
        val sentToB = mutableListOf<MessageEnvelope>()
        registry.register("peer-a") { sentToA += it }
        registry.register("peer-b") { sentToB += it }
        val message = MessageEnvelope.text("origin", "peer-b", "hello")

        assertTrue(registry.sendTo("peer-b", message))
        assertTrue(sentToA.isEmpty())
        assertEquals(listOf(message), sentToB)
    }

    @Test
    fun unknownPeerIsNotBroadcastToOtherConnections() {
        val registry = PeerSessionRegistry()
        val sent = mutableListOf<MessageEnvelope>()
        registry.register("known-peer") { sent += it }

        assertFalse(registry.sendTo("unknown-peer", MessageEnvelope.text("origin", "unknown-peer", "hello")))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun staleDisconnectCannotRemoveReplacementSession() {
        val registry = PeerSessionRegistry()
        val old = registry.register("peer") { }
        val replacement = registry.register("peer") { }

        assertFalse(registry.unregister(old))
        assertTrue(registry.contains("peer"))
        assertTrue(registry.unregister(replacement))
        assertFalse(registry.contains("peer"))
    }

    @Test
    fun failedOldSenderDoesNotRemoveReplacementSession() {
        val registry = PeerSessionRegistry()
        val old = registry.register("peer") { throw IllegalStateException("socket closed") }
        val replacementSent = mutableListOf<MessageEnvelope>()
        val replacement = registry.register("peer") { replacementSent += it }
        val message = MessageEnvelope.text("origin", "peer", "hello")

        assertFalse(registry.sendTo("peer", message.copy(id = "message-old")))
        assertTrue(registry.contains("peer"))
        assertTrue(registry.sendTo("peer", message))
        assertEquals(listOf(message), replacementSent)
        assertFalse(registry.unregister(old))
        assertTrue(registry.unregister(replacement))
    }

    @Test
    fun rejectsInvalidPeerIds() {
        val registry = PeerSessionRegistry()
        try {
            registry.register("bad\npeer") { }
            throw AssertionError("Expected invalid peer ID to be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
