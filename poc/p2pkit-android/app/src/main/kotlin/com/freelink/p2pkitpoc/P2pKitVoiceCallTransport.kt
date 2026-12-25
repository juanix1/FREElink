package com.freelink.p2pkitpoc

import dev.p2pkit.core.P2pMessage
import dev.p2pkit.core.P2pSession
import com.freelink.app.voice.SecureVoiceCallTransport
import com.freelink.app.voice.VoiceCallControlFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Binary call data adapter for one already fingerprint-pinned P2pKit session.
 *
 * P2pKit's secure-v2 session supplies peer authentication and encrypted transport. The caller
 * must pass secureSessionVerified=true only after the app's pairing/fingerprint policy succeeds.
 * Control messages use a reliable bounded queue; live audio uses a small drop-oldest queue to
 * prefer fresh speech over stale buffered audio.
 */
class P2pKitVoiceCallTransport(
    private val session: P2pSession,
    parentScope: CoroutineScope,
    private val secureSessionVerified: Boolean,
    private val onFailure: (String) -> Unit = {}
) : SecureVoiceCallTransport, Closeable {

    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val controlQueue = Channel<ByteArray>(CONTROL_QUEUE_CAPACITY)
    private val mediaQueue = Channel<ByteArray>(
        capacity = MEDIA_QUEUE_CAPACITY,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    override val isAuthenticatedAndEncrypted: Boolean
        get() = secureSessionVerified && !closed.get()

    private val writer = scope.launch(Dispatchers.IO) {
        try {
            while (isActive && !closed.get()) {
                val urgent = controlQueue.tryReceive().getOrNull()
                val next = urgent ?: select<ByteArray?> {
                    controlQueue.onReceiveCatching { it.getOrNull() }
                    mediaQueue.onReceiveCatching { it.getOrNull() }
                }
                if (next != null) session.send(P2pMessage.Binary(next))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!closed.get()) onFailure(error.message ?: "Secure voice transport failed")
            close()
        }
    }

    override fun sendControl(frame: VoiceCallControlFrame) {
        check(isAuthenticatedAndEncrypted) { "No verified encrypted P2pKit session" }
        val result = controlQueue.trySend(frame.encode())
        check(result.isSuccess) { "Voice control queue is full or closed" }
    }

    override fun sendMedia(encodedFrame: ByteArray) {
        check(isAuthenticatedAndEncrypted) { "No verified encrypted P2pKit session" }
        require(encodedFrame.size in 1..MAX_MEDIA_FRAME_BYTES) { "Invalid voice media frame size" }
        check(mediaQueue.trySend(encodedFrame.copyOf()).isSuccess) {
            "Voice media queue is closed"
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        controlQueue.close()
        mediaQueue.close()
        writer.cancel()
        scope.cancel()
    }

    private companion object {
        const val CONTROL_QUEUE_CAPACITY = 16
        const val MEDIA_QUEUE_CAPACITY = 12
        const val MAX_MEDIA_FRAME_BYTES = 2_048
    }
}
