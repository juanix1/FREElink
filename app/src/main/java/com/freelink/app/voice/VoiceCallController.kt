package com.freelink.app.voice

import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * A transport implementation must bind every callback to the authenticated remote peer and
 * provide confidentiality + integrity for both control and media frames. The legacy TCP
 * message transport is deliberately not a valid implementation of this interface.
 */
interface SecureVoiceCallTransport {
    val isAuthenticatedAndEncrypted: Boolean
    fun sendControl(frame: VoiceCallControlFrame)
    fun sendMedia(encodedFrame: ByteArray)
}

/** Small adapter surface so the call state machine can be tested without Android audio hardware. */
interface VoiceAudioSession : Closeable {
    fun start()
    fun stop()
    fun playFrame(pcm16Mono16Khz: ByteArray): Boolean
}

enum class VoiceCallState {
    IDLE,
    OUTGOING_RINGING,
    INCOMING_RINGING,
    CONNECTED,
    ENDED,
    FAILED
}

data class VoiceCallSnapshot(
    val state: VoiceCallState,
    val callId: String? = null,
    val peerId: String? = null,
    val isMuted: Boolean = false,
    val error: String? = null
)

/**
 * One-to-one call lifecycle and media bridge.
 *
 * This class intentionally refuses to start unless its transport explicitly guarantees an
 * authenticated, encrypted peer channel. Routing calls over intermediate mesh relays is a
 * separate stage and must not be implemented by forwarding raw microphone frames.
 */
class VoiceCallController(
    private val transport: SecureVoiceCallTransport,
    private val audio: VoiceAudioSession,
    private val listener: Listener
) : Closeable {

    interface Listener {
        fun onCallChanged(snapshot: VoiceCallSnapshot)
        fun onCallError(message: String)
    }

    private var snapshot = VoiceCallSnapshot(VoiceCallState.IDLE)
    private val outgoingSequence = AtomicLong(0)
    private val incomingSequence = VoiceMediaSequenceGuard()
    @Volatile private var closed = false

    @Synchronized
    fun currentCall(): VoiceCallSnapshot = snapshot

    @Synchronized
    fun startOutgoing(peerId: String): String {
        checkReady()
        require(peerId.isNotBlank() && peerId.length <= 128) { "Invalid peer ID" }
        check(snapshot.state in setOf(VoiceCallState.IDLE, VoiceCallState.ENDED, VoiceCallState.FAILED)) {
            "A call is already active"
        }
        val callId = UUID.randomUUID().toString()
        outgoingSequence.set(0)
        incomingSequence.reset()
        update(VoiceCallSnapshot(VoiceCallState.OUTGOING_RINGING, callId, peerId))
        try {
            transport.sendControl(VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, callId))
        } catch (error: Exception) {
            fail(error.message ?: "Could not send call invitation")
        }
        return callId
    }

    /** Called only after the secure session has decoded a control frame from authenticatedPeerId. */
    @Synchronized
    fun onRemoteControl(authenticatedPeerId: String, frame: VoiceCallControlFrame): Boolean {
        if (closed || authenticatedPeerId.isBlank() || !transport.isAuthenticatedAndEncrypted) return false

        if (frame.type == VoiceCallControlFrame.Type.INVITE) {
            if (snapshot.state !in setOf(VoiceCallState.IDLE, VoiceCallState.ENDED, VoiceCallState.FAILED)) {
                runCatching {
                    transport.sendControl(VoiceCallControlFrame(VoiceCallControlFrame.Type.BUSY, frame.callId))
                }
                return false
            }
            incomingSequence.reset()
            outgoingSequence.set(0)
            update(VoiceCallSnapshot(VoiceCallState.INCOMING_RINGING, frame.callId, authenticatedPeerId))
            return true
        }

        if (frame.callId != snapshot.callId || authenticatedPeerId != snapshot.peerId) return false

        when (frame.type) {
            VoiceCallControlFrame.Type.ACCEPT -> {
                if (snapshot.state != VoiceCallState.OUTGOING_RINGING) return false
                return startAudio()
            }
            VoiceCallControlFrame.Type.REJECT,
            VoiceCallControlFrame.Type.BUSY -> {
                if (snapshot.state != VoiceCallState.OUTGOING_RINGING) return false
                endCall()
            }
            VoiceCallControlFrame.Type.CANCEL -> {
                if (snapshot.state != VoiceCallState.INCOMING_RINGING) return false
                endCall()
            }
            VoiceCallControlFrame.Type.HANG_UP -> {
                if (snapshot.state != VoiceCallState.CONNECTED) return false
                endCall()
            }
            VoiceCallControlFrame.Type.INVITE -> return false
        }
        return true
    }

    @Synchronized
    fun acceptIncoming(): Boolean {
        checkReady()
        if (snapshot.state != VoiceCallState.INCOMING_RINGING) return false
        if (!startAudio()) return false
        return try {
            transport.sendControl(VoiceCallControlFrame(VoiceCallControlFrame.Type.ACCEPT, requireNotNull(snapshot.callId)))
            true
        } catch (error: Exception) {
            fail(error.message ?: "Could not accept call")
            false
        }
    }

    @Synchronized
    fun rejectIncoming(): Boolean {
        if (closed || snapshot.state != VoiceCallState.INCOMING_RINGING) return false
        return sendTerminal(VoiceCallControlFrame.Type.REJECT)
    }

    @Synchronized
    fun cancelOutgoing(): Boolean {
        if (closed || snapshot.state != VoiceCallState.OUTGOING_RINGING) return false
        return sendTerminal(VoiceCallControlFrame.Type.CANCEL)
    }

    @Synchronized
    fun hangUp(): Boolean {
        if (closed || snapshot.state != VoiceCallState.CONNECTED) return false
        return sendTerminal(VoiceCallControlFrame.Type.HANG_UP)
    }

    @Synchronized
    fun setMuted(muted: Boolean): Boolean {
        if (closed || snapshot.state != VoiceCallState.CONNECTED) return false
        update(snapshot.copy(isMuted = muted))
        return true
    }

    /** Decodes a binary P2pKit call-control or media frame from the authenticated session. */
    fun onRemoteFrame(authenticatedPeerId: String, encodedFrame: ByteArray): Boolean {
        return try {
            onRemoteControl(authenticatedPeerId, VoiceCallControlFrame.decode(encodedFrame))
        } catch (_: Exception) {
            onRemoteMedia(authenticatedPeerId, encodedFrame)
        }
    }

    /** Receives a media frame only from the active authenticated peer and active call. */
    @Synchronized
    fun onRemoteMedia(authenticatedPeerId: String, encodedFrame: ByteArray): Boolean {
        if (closed || snapshot.state != VoiceCallState.CONNECTED ||
            authenticatedPeerId != snapshot.peerId || !transport.isAuthenticatedAndEncrypted
        ) return false
        return try {
            val frame = VoiceMediaFrame.decode(encodedFrame)
            if (frame.callId != snapshot.callId || !incomingSequence.accept(frame.sequence)) return false
            audio.playFrame(frame.pcm16Mono16Khz)
        } catch (_: Exception) {
            false
        }
    }

    /** Connect this to VoiceAudioEngine.Listener.onCapturedFrame. */
    @Synchronized
    fun onCapturedAudio(pcm16Mono16Khz: ByteArray) {
        if (closed || snapshot.state != VoiceCallState.CONNECTED || snapshot.isMuted ||
            !transport.isAuthenticatedAndEncrypted
        ) return
        try {
            val frame = VoiceMediaFrame(
                callId = requireNotNull(snapshot.callId),
                sequence = outgoingSequence.getAndIncrement(),
                pcm16Mono16Khz = pcm16Mono16Khz
            )
            transport.sendMedia(frame.encode())
        } catch (error: Exception) {
            fail(error.message ?: "Voice media send failed")
        }
    }

    private fun startAudio(): Boolean {
        return try {
            audio.start()
            incomingSequence.reset()
            outgoingSequence.set(0)
            update(snapshot.copy(state = VoiceCallState.CONNECTED, isMuted = false, error = null))
            true
        } catch (error: Exception) {
            val terminalType = if (snapshot.state == VoiceCallState.INCOMING_RINGING) {
                VoiceCallControlFrame.Type.REJECT
            } else {
                VoiceCallControlFrame.Type.HANG_UP
            }
            snapshot.callId?.let { callId ->
                runCatching { transport.sendControl(VoiceCallControlFrame(terminalType, callId)) }
            }
            fail(error.message ?: "Could not start microphone and speaker")
            false
        }
    }

    private fun sendTerminal(type: VoiceCallControlFrame.Type): Boolean {
        val callId = snapshot.callId ?: return false
        return try {
            transport.sendControl(VoiceCallControlFrame(type, callId))
            endCall()
            true
        } catch (error: Exception) {
            fail(error.message ?: "Could not end call cleanly")
            false
        }
    }

    private fun endCall() {
        audio.stop()
        update(VoiceCallSnapshot(VoiceCallState.ENDED))
    }

    private fun fail(message: String) {
        audio.stop()
        update(VoiceCallSnapshot(VoiceCallState.FAILED, error = message))
        listener.onCallError(message)
    }

    @Synchronized
    fun onTransportFailure(message: String) {
        if (!closed && snapshot.state in setOf(
                VoiceCallState.OUTGOING_RINGING,
                VoiceCallState.INCOMING_RINGING,
                VoiceCallState.CONNECTED
            )
        ) fail(message)
    }

    @Synchronized
    fun onAudioFailure(message: String) {
        if (!closed && snapshot.state == VoiceCallState.CONNECTED) fail(message)
    }

    private fun checkReady() {
        check(!closed) { "Call controller is closed" }
        check(transport.isAuthenticatedAndEncrypted) {
            "Voice calls require an authenticated, encrypted peer transport"
        }
    }

    private fun update(next: VoiceCallSnapshot) {
        snapshot = next
        listener.onCallChanged(next)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        audio.close()
        snapshot = VoiceCallSnapshot(VoiceCallState.ENDED)
        listener.onCallChanged(snapshot)
    }
}
