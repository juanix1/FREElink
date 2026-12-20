package com.freelink.app.data

import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe registry for authenticated, live peer connections.
 *
 * The handshake layer must authenticate peerId before registration. This class deliberately
 * does not infer identity from a Wi-Fi Direct MAC address or socket address.
 */
class PeerSessionRegistry {
    fun interface FrameSender {
        fun send(envelope: MessageEnvelope)
    }

    data class Registration internal constructor(
        val peerId: String,
        internal val generation: Long
    )

    private data class Session(
        val registration: Registration,
        val sender: FrameSender
    )

    private val lock = Any()
    private val nextGeneration = AtomicLong(0)
    private val sessions = linkedMapOf<String, Session>()

    /** Registers or replaces the active session for an already-authenticated peer. */
    fun register(peerId: String, sender: FrameSender): Registration {
        require(peerId.isNotBlank() && peerId.length <= MAX_PEER_ID_LENGTH &&
            !peerId.any { it.isISOControl() }) { "Invalid authenticated peer ID" }
        val registration = Registration(peerId, nextGeneration.incrementAndGet())
        synchronized(lock) {
            sessions[peerId] = Session(registration, sender)
        }
        return registration
    }

    /**
     * Removes only the exact session represented by registration. A late disconnect from an
     * older socket cannot unregister a newer connection for the same peer.
     */
    fun unregister(registration: Registration): Boolean = synchronized(lock) {
        val current = sessions[registration.peerId] ?: return@synchronized false
        if (current.registration.generation != registration.generation) {
            return@synchronized false
        }
        sessions.remove(registration.peerId)
        true
    }

    /** Sends to one authenticated destination; never broadcasts as a routing fallback. */
    fun sendTo(peerId: String, envelope: MessageEnvelope): Boolean {
        val session = synchronized(lock) { sessions[peerId] } ?: return false
        return try {
            session.sender.send(envelope)
            true
        } catch (_: Exception) {
            // A failing sender is no longer a usable route. Remove it only if it is
            // still the registered generation; a replacement connection must survive.
            unregister(session.registration)
            false
        }
    }

    fun connectedPeerIds(): Set<String> = synchronized(lock) {
        sessions.keys.toSet()
    }

    fun contains(peerId: String): Boolean = synchronized(lock) {
        sessions.containsKey(peerId)
    }

    companion object {
        private const val MAX_PEER_ID_LENGTH = 128
    }
}
