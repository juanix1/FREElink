package com.freelink.p2pkitpoc

import android.content.Context
import com.freelink.app.data.MessageEnvelope
import com.freelink.app.data.MessageState
import com.freelink.app.data.MessageStore
import com.freelink.app.data.PeerSessionRegistry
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Connects authenticated P2pKit sessions to FREElink's production message model,
 * encrypted SQLite inbox/outbox, and generation-safe PeerSessionRegistry.
 *
 * This PoC bridge handles direct messages only. Multi-hop relay dispatch and
 * durable final receipts across multiple hops remain a separate integration step.
 */
class P2pKitSessionBridge(
    context: Context,
    private val localPeerId: String,
    parentScope: CoroutineScope,
    private val onIncomingMessage: (MessageEnvelope) -> Unit,
    private val onStatus: (String) -> Unit
) : AutoCloseable {
    private val bridgeScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob())
    private val store = MessageStore(context.applicationContext, LocalVault())
    private val registry = PeerSessionRegistry()
    private val workers = ConcurrentHashMap<String, SessionWorker>()
    @Volatile private var closed = false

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

    private suspend fun handleIncoming(session: P2pSession, authenticatedPeerId: String, raw: String) {
        val frameType = runCatching { JSONObject(raw).optString("type") }.getOrNull()
        if (frameType == P2pKitHopAck.TYPE) {
            val ack = P2pKitHopAck.fromJson(raw)
            ack.validateSession(authenticatedPeerId, localPeerId)
            if (ack.finalRecipientAccepted) {
                val delivered = withContext(Dispatchers.IO) {
                    store.acknowledgeOutgoing(ack.messageId, authenticatedPeerId)
                }
                onStatus(
                    if (delivered) {
                        "Final-recipient receipt confirmed for " + ack.messageId + "."
                    } else {
                        "Authenticated receipt received for " + ack.messageId +
                            ", but no matching outgoing message was pending."
                    }
                )
            } else {
                onStatus("Immediate next hop accepted " + ack.messageId + "; this is not final delivery.")
            }
            return
        }

        val envelope = MessageEnvelope.fromJson(raw)
        require(envelope.senderId == authenticatedPeerId) {
            "Direct-message sender does not match the authenticated peer"
        }
        require(envelope.visitedDeviceIds == listOf(authenticatedPeerId)) {
            "Direct-message relay path does not match the authenticated peer"
        }
        require(envelope.recipientId == localPeerId) {
            "This direct-message PoC does not forward messages for another recipient yet"
        }
        require(!envelope.isExpired()) { "Message expired before delivery" }

        // insert() returns only after SQLite has committed the encrypted message.
        // A duplicate is already durable, so it is safe to acknowledge it again.
        val inserted = withContext(Dispatchers.IO) {
            store.insert(envelope, MessageState.QUEUED, received = true)
        }
        val ack = P2pKitHopAck(
            messageId = envelope.id,
            fromPeerId = localPeerId,
            toPeerId = authenticatedPeerId,
            finalRecipientAccepted = true,
            receivedAtMillis = System.currentTimeMillis()
        )
        session.send(P2pMessage.Text(ack.toJson()))

        if (inserted) {
            onIncomingMessage(envelope)
            onStatus("Message " + envelope.id + " persisted in encrypted inbox; final receipt sent.")
        } else {
            onStatus("Duplicate " + envelope.id + " was already stored; receipt resent.")
        }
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
                        }
                        withContext(Dispatchers.Main.immediate) {
                            onStatus(
                                "Send to " + peerId + " failed; " + envelope.id +
                                    " remains queued in the outbox."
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
                    } else {
                        onStatus("Ignored unsupported binary frame from " + peerId + ".")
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
        workers.values.toList().forEach { it.close() }
        workers.clear()
        bridgeScope.cancel()
        store.close()
    }

    private companion object {
        const val OUTBOUND_QUEUE_CAPACITY = 64
    }
}
