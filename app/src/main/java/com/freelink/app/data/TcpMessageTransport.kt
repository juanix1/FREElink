package com.freelink.app.data

import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Validates acknowledgement identifiers before they enter delivery-state callbacks. */
internal fun validateAcknowledgementId(messageId: String): String {
    require(messageId.isNotBlank() && messageId.length <= 64 &&
        !messageId.any { it.isISOControl() }) { "Invalid acknowledgement ID" }
    return messageId
}

/**
 * Length-prefixed TCP transport for a Wi-Fi Direct group.
 *
 * This is a transport layer only: it does not authenticate a peer or provide
 * end-to-end encryption. Callers must not treat a successful socket write as
 * recipient delivery; only a validated recipient acknowledgement may do that.
 */
class TcpMessageTransport(
    private val listener: Listener,
    private val io: ExecutorService = Executors.newCachedThreadPool()
) : Closeable {
    interface Listener {
        fun onConnected()
        fun onMessage(envelope: MessageEnvelope)
        fun onAcknowledgement(messageId: String)
        fun onDisconnected(reason: String)
    }

    private val closed = AtomicBoolean(false)
    private val disconnectNotified = AtomicBoolean(false)
    private val writer: ExecutorService = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(100)
    )
    @Volatile private var socket: Socket? = null
    @Volatile private var connectingSocket: Socket? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var output: DataOutputStream? = null

    fun host(port: Int = DEFAULT_PORT) {
        check(!closed.get()) { "Transport is closed" }
        try {
            io.execute {
                try {
                    val listening = ServerSocket(port, 1, InetAddress.getByName("0.0.0.0"))
                    // Publish the listening socket under the same lock used by close().
                    // This prevents close() from missing a socket created concurrently.
                    val shouldAccept = synchronized(this@TcpMessageTransport) {
                        if (closed.get()) {
                            false
                        } else {
                            server = listening
                            true
                        }
                    }
                    if (!shouldAccept) {
                        listening.close()
                        return@execute
                    }
                    val accepted = listening.accept()
                    if (closed.get()) {
                        accepted.close()
                        return@execute
                    }
                    attach(accepted)
                } catch (error: Exception) {
                    if (!closed.get()) fail(error.message ?: "Unable to host connection")
                }
            }
        } catch (_: RejectedExecutionException) {
            if (!closed.get()) fail("Transport is closing")
        }
    }

    fun connect(hostAddress: String, port: Int = DEFAULT_PORT) {
        check(!closed.get()) { "Transport is closed" }
        try {
            io.execute {
                var lastError: Exception? = null
                for (attempt in 1..CONNECT_ATTEMPTS) {
                    if (closed.get()) return@execute
                    val connected = Socket()
                    val shouldConnect = synchronized(this@TcpMessageTransport) {
                        if (closed.get()) {
                            false
                        } else {
                            // Keep an in-flight socket visible so close() can abort connect().
                            connectingSocket = connected
                            true
                        }
                    }
                    if (!shouldConnect) {
                        connected.close()
                        return@execute
                    }
                    try {
                        connected.connect(
                            java.net.InetSocketAddress(hostAddress, port),
                            CONNECT_TIMEOUT_MS
                        )
                        synchronized(this@TcpMessageTransport) {
                            if (closed.get()) {
                                try { connected.close() } catch (_: Exception) {}
                                if (connectingSocket === connected) connectingSocket = null
                                return@execute
                            }
                            if (connectingSocket === connected) connectingSocket = null
                            attach(connected)
                        }
                        return@execute
                    } catch (error: Exception) {
                        lastError = error
                        synchronized(this@TcpMessageTransport) {
                            if (connectingSocket === connected) connectingSocket = null
                        }
                        try { connected.close() } catch (_: Exception) {}
                        if (attempt < CONNECT_ATTEMPTS) {
                            try { Thread.sleep(RETRY_DELAY_MS * attempt) } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                return@execute
                            }
                        }
                    }
                }
                if (!closed.get()) fail(lastError?.message ?: "Unable to connect")
            }
        } catch (_: RejectedExecutionException) {
            if (!closed.get()) fail("Transport is closing")
        }
    }

    @Synchronized
    private fun attach(connected: Socket) {
        if (closed.get()) {
            try { connected.close() } catch (_: Exception) {}
            return
        }
        try {
            socket = connected
            output = DataOutputStream(connected.getOutputStream())
            listener.onConnected()
            if (closed.get()) return
            io.execute { readLoop(connected) }
        } catch (error: Exception) {
            try { connected.close() } catch (_: Exception) {}
            if (!closed.get()) fail(error.message ?: "Unable to attach socket")
        }
    }

    /**
     * Queue frames on a dedicated single writer so Compose/UI callbacks never block on socket I/O.
     * A bounded queue prevents an offline or stalled peer from consuming unbounded memory.
     */
    fun send(envelope: MessageEnvelope) {
        val bytes = JSONObject()
            .put("type", TYPE_MESSAGE)
            .put("message", envelope.toJson())
            .toString()
            .toByteArray(Charsets.UTF_8)
        enqueueFrame(bytes)
    }

    fun acknowledge(messageId: String) {
        validateAcknowledgementId(messageId)
        val bytes = JSONObject()
            .put("type", TYPE_ACK)
            .put("id", messageId)
            .toString()
            .toByteArray(Charsets.UTF_8)
        enqueueFrame(bytes)
    }

    private fun enqueueFrame(bytes: ByteArray) {
        check(!closed.get()) { "Transport is closed" }
        check(output != null) { "No connected peer" }
        require(bytes.size in 1..MAX_FRAME_BYTES) { "Message frame is too large" }
        try {
            writer.execute {
                try {
                    check(!closed.get()) { "Transport is closed" }
                    val stream = output ?: throw IllegalStateException("No connected peer")
                    stream.writeInt(bytes.size)
                    stream.write(bytes)
                    stream.flush()
                } catch (error: Exception) {
                    val wasOpen = !closed.get()
                    close()
                    if (wasOpen) reportDisconnected(error.message ?: "Message write failed")
                }
            }
        } catch (_: RejectedExecutionException) {
            throw IllegalStateException("Message queue is full or transport is closing")
        }
    }

    private fun fail(reason: String) {
        val wasOpen = !closed.get()
        close()
        if (wasOpen) reportDisconnected(reason)
    }

    private fun reportDisconnected(reason: String) {
        if (disconnectNotified.compareAndSet(false, true)) {
            listener.onDisconnected(reason)
        }
    }

    private fun readLoop(connected: Socket) {
        var disconnectReason = "Peer disconnected"
        try {
            val input = DataInputStream(connected.getInputStream())
            while (!closed.get() && !connected.isClosed) {
                val size = try {
                    input.readInt()
                } catch (_: EOFException) {
                    break
                }
                if (size !in 1..MAX_FRAME_BYTES) throw IllegalArgumentException("Invalid frame length")
                val bytes = ByteArray(size)
                input.readFully(bytes)
                val frame = JSONObject(FrameUtf8Decoder.decode(bytes))
                when (frame.getString("type")) {
                    TYPE_MESSAGE -> {
                        val envelope = MessageEnvelope.fromJson(frame.getString("message"))
                        listener.onMessage(envelope)
                    }
                    TYPE_ACK -> listener.onAcknowledgement(validateAcknowledgementId(frame.getString("id")))
                    else -> throw IllegalArgumentException("Unknown frame type")
                }
            }
        } catch (error: SocketException) {
            // Closing a socket is the normal way to stop the reader.
        } catch (error: Exception) {
            disconnectReason = error.message ?: "Connection interrupted"
        } finally {
            val wasOpen = !closed.get()
            close()
            if (wasOpen) reportDisconnected(disconnectReason)
        }
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { socket?.close() } catch (_: Exception) {}
        try { connectingSocket?.close() } catch (_: Exception) {}
        try { server?.close() } catch (_: Exception) {}
        socket = null
        connectingSocket = null
        server = null
        output = null
        writer.shutdownNow()
        io.shutdownNow()
    }

    companion object {
        const val DEFAULT_PORT = 38_741
        const val MAX_FRAME_BYTES = 16 * 1024
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val CONNECT_ATTEMPTS = 5
        private const val RETRY_DELAY_MS = 500L
        private const val TYPE_MESSAGE = "message"
        private const val TYPE_ACK = "ack"
    }
}
