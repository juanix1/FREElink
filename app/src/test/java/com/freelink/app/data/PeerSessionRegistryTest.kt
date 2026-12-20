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
    fun failedSendCannotRemoveSessionRegisteredWhileOldSendIsInFlight() {
        val registry = PeerSessionRegistry()
        val oldSendStarted = java.util.concurrent.CountDownLatch(1)
        val allowOldSendToFail = java.util.concurrent.CountDownLatch(1)
        val old = registry.register("peer") {
            oldSendStarted.countDown()
            check(allowOldSendToFail.await(2, java.util.concurrent.TimeUnit.SECONDS))
            throw IllegalStateException("old socket failed")
        }
        val oldSendResult = java.util.concurrent.atomic.AtomicBoolean(true)
        val senderThread = Thread {
            oldSendResult.set(
                registry.sendTo("peer", MessageEnvelope.text("origin", "peer", "old"))
            )
        }
        senderThread.start()

        assertTrue(oldSendStarted.await(2, java.util.concurrent.TimeUnit.SECONDS))
        val replacementMessages = mutableListOf<MessageEnvelope>()
        val replacement = registry.register("peer") { replacementMessages += it }
        allowOldSendToFail.countDown()
        senderThread.join(2_000)

        assertFalse(senderThread.isAlive)
        assertFalse(oldSendResult.get())
        assertTrue(registry.contains("peer"))
        val next = MessageEnvelope.text("origin", "peer", "new")
        assertTrue(registry.sendTo("peer", next))
        assertEquals(listOf(next), replacementMessages)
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
