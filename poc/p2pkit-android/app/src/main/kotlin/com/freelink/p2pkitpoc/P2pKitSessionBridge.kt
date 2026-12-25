package com.freelink.p2pkitpoc

import android.content.Context
import com.freelink.app.data.MessageEnvelope
import com.freelink.app.data.MessageState
import com.freelink.app.data.MessageStore
import com.freelink.app.data.PeerSessionRegistry
import com.freelink.app.data.RelayDispatchCoordinator
import com.freelink.app.data.StoreAndForwardRouter
import com.freelink.app.data.StoredMessage
import com.freelink.app.security.LocalVault
import dev.p2pkit.core.ConnectionState
import dev.p2pkit.core.P2pMessage
import dev.p2pkit.core.P2pSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Connects authenticated P2pKit sessions to FREElink's encrypted store-and-forward engine.
 *
 * This bridge routes messages only over already-authenticated sessions. A local socket write
 * is not delivery: next-hop receipts and final-recipient receipts are handled separately.
 */
class P2pKitSessionBridge(
    context: Context,
    private val localPeerId: String,
    parentScope: CoroutineScope,
    private val onIncomingMessage: (MessageEnvelope) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onVoiceFrame: (String, ByteArray) -> Unit = { _, _ -> }
) : AutoCloseable {
    private val bridgeScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob())
    private val store = MessageStore(context.applicationContext, LocalVault())
    private val registry = PeerSessionRegistry()
    private val router = StoreAndForwardRouter(localPeerId, store)
    private val relayDispatcher = RelayDispatchCoordinator(router, registry)
    private val workers = ConcurrentHashMap<String, SessionWorker>()
    @Volatile private var closed = false

    private val relayMaintenanceJob: Job = bridgeScope.launch(Dispatchers.IO) {
        while (isActive) {
            try {
                scheduleQueuedRelays()
                relayDispatcher.dispatchDue()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onStatus("Relay maintenance deferred: " + (error.message ?: error::class.java.simpleName))
            }
            delay(RELAY_MAINTENANCE_INTERVAL_MILLIS)
        }
    }

    fun attach(session: P2pSession) {
        check(!closed) { "Session bridge is closed" }
        val peerId = session.peer.id.value
        require(peerId.isNotBlank() && peerId != localPeerId) { "Invalid remote peer identity" }

        val worker = SessionWorker(session, peerId)
        worker.registration = registry.register(peerId) { envelope -> worker.enqueue(envelope) }
        workers.put(peerId, worker)?.close()
        worker.start()
        onStatus("Authenticated session registered for " + peerId + ".")
        dispatchPendingFor(peerId)
        dispatchPendingFinalReceiptsFor(peerId)
        bridgeScope.launch(Dispatchers.IO) { scheduleQueuedRelays() }
    }

    suspend fun sendDirect(recipientPeerId: String, body: String): MessageEnvelope {
        check(!closed) { "Session bridge is closed" }
        require(recipientPeerId.isNotBlank() && recipientPeerId != localPeerId) {
            "Invalid message recipient"
        }
        val envelope = MessageEnvelope.text(localPeerId, recipientPeerId, body)
        val inserted = withContext(Dispatchers.IO) {
            store.insert(envelope, MessageState.QUEUED, received = false)
        }
        check(inserted) { "Could not persist outgoing message" }

        withContext(Dispatchers.IO) {
            store.updateState(envelope.id, MessageState.SENT_TO_PEER)
        }
        if (registry.sendTo(recipientPeerId, envelope)) {
            onStatus("Message " + envelope.id + " saved and queued to the authenticated peer session.")
        } else {
            withContext(Dispatchers.IO) {
                store.updateState(envelope.id, MessageState.QUEUED)
            }
            onStatus("Message " + envelope.id + " saved in the encrypted outbox; recipient is not connected.")
        }
        return envelope
    }

    suspend fun recentMessages(): List<StoredMessage> =
        withContext(Dispatchers.IO) { store.recentMessages() }

    fun connectedPeerIds(): Set<String> = registry.connectedPeerIds()

    private fun dispatchPendingFor(peerId: String) {
        bridgeScope.launch {
            val pending = withContext(Dispatchers.IO) { store.pendingOutgoing() }
            pending.filter { it.envelope.recipientId == peerId }.forEach { stored ->
                withContext(Dispatchers.IO) {
                    store.updateState(stored.envelope.id, MessageState.SENT_TO_PEER)
                }
                if (registry.sendTo(peerId, stored.envelope)) {
                    onStatus("Queued outbox message " + stored.envelope.id + " dispatched after peer reconnect.")
                } else {
                    withContext(Dispatchers.IO) {
                        store.updateState(stored.envelope.id, MessageState.QUEUED)
                    }
                }
            }
        }
    }

    /**
     * Replays persisted reverse-path final receipts when the previous hop reconnects.
     * Replays are intentionally idempotent: the origin validates the message ID and recipient.
     */
    private fun dispatchPendingFinalReceiptsFor(peerId: String) {
        bridgeScope.launch(Dispatchers.IO) {
            val receipts = store.pendingFinalReceipts(peerId)
            receipts.forEach { raw ->
                val ack = runCatching { P2pKitHopAck.fromJson(raw) }.getOrNull()
                if (ack == null) {
                    onStatus("Skipped an invalid persisted final receipt for " + peerId + ".")
                    return@forEach
                }
                val sent = workers[peerId]?.sendControl(ack) ?: false
                if (sent) {
                    onStatus("Replayed persisted final-recipient receipt " + ack.messageId + " to " + peerId + ".")
                }
            }
        }
    }

    /**
     * Re-evaluates every durable received message when peers appear and on the maintenance
     * tick. This allows a relay stored while isolated to resume when its next hop reconnects.
     */
    private suspend fun scheduleQueuedRelays() {
        val peers = registry.connectedPeerIds()
        if (peers.isEmpty()) return
        withContext(Dispatchers.IO) {
            store.queuedForRelay().forEach { stored ->
                if (stored.envelope.recipientId != localPeerId) {
                    val ingressPeerId = stored.envelope.visitedDeviceIds.lastOrNull() ?: return@forEach
                    router.persistForwardingCandidates(
                        ingressPeerId = ingressPeerId,
                        connectedPeerIds = peers
                    )
                }
            }
        }
        val result = relayDispatcher.dispatchDue()
        if (result.queuedToTransport > 0 || result.waitingForPeer > 0) {
            onStatus(
                "Relay dispatch: " + result.queuedToTransport + " queued, " +
                    result.waitingForPeer + " waiting for an authenticated next hop."
            )
        }
    }

    private suspend fun handleIncoming(
        session: P2pSession,
        authenticatedPeerId: String,
        raw: String
    ) {
        val frameType = runCatching { JSONObject(raw).optString("type") }.getOrNull()
        if (frameType == P2pKitHopAck.TYPE) {
            handleAcknowledgement(authenticatedPeerId, P2pKitHopAck.fromJson(raw))
            return
        }

        val envelope = MessageEnvelope.fromJson(raw)
        require(envelope.visitedDeviceIds.firstOrNull() == envelope.senderId) {
            "Message route does not begin with its original sender"
        }
        require(envelope.visitedDeviceIds.lastOrNull() == authenticatedPeerId) {
            "Message's last relay hop does not match the authenticated peer"
        }
        require(localPeerId !in envelope.visitedDeviceIds) {
            "Message already visited this device"
        }
        require(!envelope.isExpired()) { "Message expired before delivery" }

        // The encrypted SQLite insert completes before this device acknowledges or forwards.
        val decision = withContext(Dispatchers.IO) { router.acceptIncoming(envelope) }
        when (decision) {
            is StoreAndForwardRouter.IncomingDecision.Rejected ->
                error(decision.reason)
            StoreAndForwardRouter.IncomingDecision.Duplicate -> Unit
            is StoreAndForwardRouter.IncomingDecision.Accepted -> Unit
        }

        if (envelope.recipientId == localPeerId) {
            val finalRoute = envelope.visitedDeviceIds + localPeerId
            session.send(
                P2pMessage.Text(
                    P2pKitHopAck(
                        messageId = envelope.id,
                        fromPeerId = localPeerId,
                        toPeerId = authenticatedPeerId,
                        finalRecipientAccepted = true,
                        receivedAtMillis = System.currentTimeMillis(),
                        routePath = finalRoute,
                        finalRecipientId = localPeerId
                    ).toJson()
                )
            )
            if (decision is StoreAndForwardRouter.IncomingDecision.Accepted) {
                onIncomingMessage(envelope)
                onStatus("Message " + envelope.id + " persisted in encrypted inbox; final receipt sent.")
            } else {
                onStatus("Duplicate " + envelope.id + " was already stored; final receipt resent.")
            }
            return
        }

        // A relay hop acknowledges durable acceptance to its ingress peer, not final delivery.
        val hopRoute = envelope.visitedDeviceIds + localPeerId
        session.send(
            P2pMessage.Text(
                P2pKitHopAck(
                    messageId = envelope.id,
                    fromPeerId = localPeerId,
                    toPeerId = authenticatedPeerId,
                    finalRecipientAccepted = false,
                    receivedAtMillis = System.currentTimeMillis(),
                    routePath = hopRoute
                ).toJson()
            )
        )
        if (decision is StoreAndForwardRouter.IncomingDecision.Accepted) {
            onStatus("Message " + envelope.id + " stored for relay; next-hop receipt sent.")
        } else {
            onStatus("Duplicate relay message " + envelope.id + " already stored; receipt resent.")
        }
        scheduleQueuedRelays()
    }

    private suspend fun handleAcknowledgement(
        authenticatedPeerId: String,
        ack: P2pKitHopAck
    ) {
        val localRouteIndex = ack.validateReverseRoute(authenticatedPeerId, localPeerId)
        if (!ack.finalRecipientAccepted) {
            require(localRouteIndex == ack.routePath.lastIndex - 1) {
                "A next-hop acceptance receipt must come from the immediate downstream peer"
            }
            val accepted = withContext(Dispatchers.IO) {
                relayDispatcher.acknowledgeNextHop(ack.messageId, authenticatedPeerId)
            }
            onStatus(
                if (accepted) "Immediate next hop accepted " + ack.messageId + "."
                else "Received a hop receipt for " + ack.messageId + " with no pending relay attempt."
            )
            return
        }

        // A final receipt also proves that this relay's immediate downstream hop accepted it.
        withContext(Dispatchers.IO) {
            relayDispatcher.acknowledgeNextHop(ack.messageId, authenticatedPeerId)
        }

        if (localRouteIndex == 0) {
            val delivered = withContext(Dispatchers.IO) {
                val updated = store.acknowledgeOutgoing(
                    ack.messageId,
                    requireNotNull(ack.finalRecipientId)
                )
                if (updated) store.cancelRelayAttempts(ack.messageId)
                updated
            }
            onStatus(
                if (delivered) "Final-recipient receipt confirmed for " + ack.messageId + "."
                else "Final receipt for " + ack.messageId + " did not match a pending outgoing message."
            )
            return
        }

        val stored = withContext(Dispatchers.IO) {
            store.findMessage(ack.messageId)
        }
        require(stored != null && stored.received) {
            "Final receipt does not match a message stored by this relay"
        }
        require(stored.envelope.senderId == ack.routePath.first()) {
            "Final receipt origin does not match the stored message"
        }
        require(stored.envelope.recipientId == ack.finalRecipientId) {
            "Final receipt recipient does not match the stored message"
        }

        val previousPeerId = ack.routePath[localRouteIndex - 1]
        val forwarded = ack.copy(
            fromPeerId = localPeerId,
            toPeerId = previousPeerId,
            receivedAtMillis = System.currentTimeMillis()
        )
        val persisted = withContext(Dispatchers.IO) {
            store.persistFinalReceipt(
                messageId = ack.messageId,
                previousPeerId = previousPeerId,
                receiptJson = forwarded.toJson(),
                expiresAtMillis = stored.envelope.expiresAtMillis
            )
        }
        require(persisted) { "Could not persist reverse-path final receipt" }
        val sent = workers[previousPeerId]?.sendControl(forwarded) ?: false
        onStatus(
            if (sent) "Forwarded and persisted final-recipient receipt for " + ack.messageId + "."
            else "Final receipt for " + ack.messageId + " is safely queued for previous hop " + previousPeerId + "."
        )
    }

    private inner class SessionWorker(
        private val session: P2pSession,
        val peerId: String
    ) : AutoCloseable {
        private val outbound = Channel<MessageEnvelope>(capacity = OUTBOUND_QUEUE_CAPACITY)
        private val jobs = mutableListOf<Job>()
        lateinit var registration: PeerSessionRegistry.Registration

        fun enqueue(envelope: MessageEnvelope) {
            val result = outbound.trySend(envelope)
            if (result.isFailure) {
                bridgeScope.launch { detach(this@SessionWorker) }
                error("Authenticated peer writer queue is full or closed")
            }
        }

        suspend fun sendControl(ack: P2pKitHopAck): Boolean = try {
            session.send(P2pMessage.Text(ack.toJson()))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

        fun start() {
            jobs += bridgeScope.launch(Dispatchers.IO) {
                for (envelope in outbound) {
                    try {
                        session.send(P2pMessage.Text(envelope.toJson()))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        withContext(Dispatchers.IO) {
                            store.resetOutgoingToQueuedIfUnacknowledged(envelope.id, peerId)
                            store.retryRelayAttempt(
                                envelope.id,
                                peerId,
                                error.message ?: "Relay transport send failed"
                            )
                        }
                        withContext(Dispatchers.Main.immediate) {
                            onStatus(
                                "Send to " + peerId + " failed; " + envelope.id +
                                    " remains queued for retry."
                            )
                        }
                    }
                }
            }

            jobs += bridgeScope.launch {
                session.incoming.collect { incoming ->
                    if (incoming is P2pMessage.Text) {
                        try {
                            handleIncoming(session, peerId, incoming.value)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            onStatus(
                                "Rejected frame from " + peerId + ": " +
                                    (error.message ?: error::class.java.simpleName)
                            )
                        }
                    } else if (incoming is P2pMessage.Binary) {
                        try {
                            onVoiceFrame(peerId, incoming.bytes)
                        } catch (error: Exception) {
                            onStatus(
                                "Rejected voice frame from " + peerId + ": " +
                                    (error.message ?: error::class.java.simpleName)
                            )
                        }
                    }
                }
            }

            jobs += bridgeScope.launch {
                session.state.collect { state ->
                    if (state == ConnectionState.Closed || state == ConnectionState.Failed) {
                        detach(this@SessionWorker)
                    }
                }
            }
        }

        override fun close() {
            store.resetPendingForPeer(peerId)
            outbound.close()
            jobs.forEach { it.cancel() }
            if (::registration.isInitialized) registry.unregister(registration)
        }
    }

    private fun detach(worker: SessionWorker) {
        if (workers.remove(worker.peerId, worker)) {
            worker.close()
            onStatus("Authenticated session closed for " + worker.peerId + ".")
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        relayMaintenanceJob.cancel()
        bridgeScope.cancel()
        workers.values.toList().forEach { it.close() }
        workers.clear()
        store.close()
    }

    private companion object {
        const val OUTBOUND_QUEUE_CAPACITY = 64
        const val RELAY_MAINTENANCE_INTERVAL_MILLIS = 5_000L
    }
}
