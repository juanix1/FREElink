package com.freelink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayDispatchCoordinatorTest {
    private class FakeQueue(
        val due: List<PersistedRelayAttempt>
    ) : RelayAttemptQueue {
        val sent = mutableListOf<Pair<String, String>>()
        val retries = mutableListOf<Triple<String, String, String>>()
        val acknowledgements = mutableListOf<Pair<String, String>>()

        override fun pendingForwardingAttempts(nowMillis: Long, limit: Int) = due.take(limit)

        override fun markForwardingSent(messageId: String, peerId: String, nowMillis: Long): Boolean {
            sent += messageId to peerId
            return true
        }

        override fun markForwardingRetry(
            messageId: String,
            peerId: String,
            reason: String,
            nowMillis: Long
        ): Boolean {
            retries += Triple(messageId, peerId, reason)
            return true
        }

        override fun acknowledgeForwardingHop(
            messageId: String,
            peerId: String,
            nowMillis: Long
        ): Boolean {
            acknowledgements += messageId to peerId
            return true
        }
    }

    private fun attempt(peerId: String, body: String): PersistedRelayAttempt {
        val original = MessageEnvelope.text("origin", "destination", body)
        val forwarded = original.forwardedBy("relay")
        return PersistedRelayAttempt(
            peerId = peerId,
            envelope = forwarded,
            attemptCount = 0,
            state = RelayAttemptState.QUEUED,
            nextAttemptAtMillis = 1L
        )
    }

    @Test
    fun dispatchSendsOnlyToMatchingRegisteredPeerAndRecordsQueueing() {
        val toA = mutableListOf<MessageEnvelope>()
        val toB = mutableListOf<MessageEnvelope>()
        val registry = PeerSessionRegistry()
        registry.register("peer-a") { toA += it }
        registry.register("peer-b") { toB += it }
        val queue = FakeQueue(listOf(attempt("peer-b", "hello")))
        val result = RelayDispatchCoordinator(queue, registry).dispatchDue(nowMillis = 10L)

        assertEquals(1, result.considered)
        assertEquals(1, result.queuedToTransport)
        assertEquals(0, result.waitingForPeer)
        assertEquals(0, result.stateUpdateFailures)
        assertTrue(toA.isEmpty())
        assertEquals(1, toB.size)
        assertEquals(listOf(queue.due.single().envelope.id to "peer-b"), queue.sent)
        assertTrue(queue.retries.isEmpty())
    }

    @Test
    fun unavailablePeerIsScheduledForRetryAndNeverBroadcast() {
        val toKnownPeer = mutableListOf<MessageEnvelope>()
        val registry = PeerSessionRegistry()
        registry.register("other-peer") { toKnownPeer += it }
        val queued = attempt("offline-peer", "relay me")
        val queue = FakeQueue(listOf(queued))

        val result = RelayDispatchCoordinator(queue, registry).dispatchDue(nowMillis = 20L)

        assertEquals(0, result.queuedToTransport)
        assertEquals(1, result.waitingForPeer)
        assertTrue(toKnownPeer.isEmpty())
        assertEquals(1, queue.retries.size)
        assertEquals(queued.envelope.id, queue.retries.single().first)
        assertEquals("offline-peer", queue.retries.single().second)
    }

    @Test
    fun acknowledgesOnlyTheImmediateNextHopPassedByCaller() {
        val queue = FakeQueue(emptyList())
        val coordinator = RelayDispatchCoordinator(queue, PeerSessionRegistry())

        assertTrue(coordinator.acknowledgeNextHop("message-1", "next-hop", nowMillis = 30L))
        assertEquals(listOf("message-1" to "next-hop"), queue.acknowledgements)
        assertFalse(queue.acknowledgements.any { it.second == "final-recipient" })
    }

    @Test
    fun failedTransportSendIsNotReportedAsQueued() {
        val registry = PeerSessionRegistry()
        registry.register("peer") { throw IllegalStateException("socket closed") }
        val queued = attempt("peer", "retry this")
        val queue = FakeQueue(listOf(queued))

        val result = RelayDispatchCoordinator(queue, registry).dispatchDue(nowMillis = 40L)

        assertEquals(0, result.queuedToTransport)
        assertEquals(1, result.waitingForPeer)
        assertFalse(registry.contains("peer"))
        assertEquals(1, queue.retries.size)
    }
}
