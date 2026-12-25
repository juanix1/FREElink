package com.freelink.p2pkitpoc

import com.freelink.app.voice.VoiceAudioEngine
import com.freelink.app.voice.VoiceCallController
import com.freelink.app.voice.VoiceCallSnapshot
import dev.p2pkit.core.P2pSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.Closeable

/**
 * Owns the one-to-one call controller, Android microphone/speaker engine and one pinned P2pKit
 * session. The P2pKit session is already Noise-authenticated; this runtime is created only for
 * sessions admitted by the app's fingerprint trust policy.
 */
class P2pKitVoiceCallRuntime(
    session: P2pSession,
    scope: CoroutineScope,
    private val onStateChanged: (VoiceCallSnapshot) -> Unit,
    private val onRuntimeError: (String) -> Unit
) : Closeable {

    private lateinit var controller: VoiceCallController
    @Volatile private var ringTimeoutJob: Job? = null

    private val transport = P2pKitVoiceCallTransport(
        session = session,
        parentScope = scope,
        secureSessionVerified = true,
        onFailure = { message ->
            if (::controller.isInitialized) controller.onTransportFailure(message)
            else onRuntimeError(message)
        }
    )

    private val audio = VoiceAudioEngine(object : VoiceAudioEngine.Listener {
        override fun onCapturedFrame(pcm16Mono16Khz: ByteArray) {
            if (::controller.isInitialized) controller.onCapturedAudio(pcm16Mono16Khz)
        }

        override fun onAudioError(message: String) {
            if (::controller.isInitialized) controller.onAudioFailure(message)
            else onRuntimeError(message)
        }
    })

    init {
        controller = VoiceCallController(
            transport = transport,
            audio = audio,
            listener = object : VoiceCallController.Listener {
                override fun onCallChanged(snapshot: VoiceCallSnapshot) {
                    onStateChanged(snapshot)
                    ringTimeoutJob?.cancel()
                    if (snapshot.state == com.freelink.app.voice.VoiceCallState.OUTGOING_RINGING ||
                        snapshot.state == com.freelink.app.voice.VoiceCallState.INCOMING_RINGING
                    ) {
                        val ringingCallId = snapshot.callId
                        ringTimeoutJob = scope.launch {
                            delay(CALL_RING_TIMEOUT_MILLIS)
                            val current = controller.currentCall()
                            if (current.callId == ringingCallId &&
                                current.state == snapshot.state
                            ) {
                                if (current.state == com.freelink.app.voice.VoiceCallState.OUTGOING_RINGING) {
                                    controller.cancelOutgoing()
                                } else {
                                    controller.rejectIncoming()
                                }
                                onRuntimeError("Call timed out because nobody answered.")
                            }
                        }
                    }
                }
                override fun onCallError(message: String) = onRuntimeError(message)
            }
        )
    }

    fun currentCall(): VoiceCallSnapshot = controller.currentCall()
    fun call(): String = controller.startOutgoing(transportPeerId)
    fun accept(): Boolean = controller.acceptIncoming()
    fun reject(): Boolean = controller.rejectIncoming()
    fun cancel(): Boolean = controller.cancelOutgoing()
    fun hangUp(): Boolean = controller.hangUp()
    fun mute(muted: Boolean): Boolean = controller.setMuted(muted)

    fun onIncomingBinaryFrame(authenticatedPeerId: String, bytes: ByteArray): Boolean =
        controller.onRemoteFrame(authenticatedPeerId, bytes)

    private val transportPeerId: String = session.peer.id.value

    override fun close() {
        ringTimeoutJob?.cancel()
        controller.close()
        transport.close()
    }

    private companion object {
        const val CALL_RING_TIMEOUT_MILLIS = 30_000L
    }
}
