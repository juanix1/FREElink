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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
    @Volatile private var socket: Socket? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var output: DataOutputStream? = null

    fun host(port: Int = DEFAULT_PORT) {
        io.execute {
            try {
                val listening = ServerSocket(port, 1, InetAddress.getByName("0.0.0.0"))
                server = listening
                val accepted = listening.accept()
                if (closed.get()) {
                    accepted.close()
                    return@execute
                }
                attach(accepted)
            } catch (error: Exception) {
                if (!closed.get()) listener.onDisconnected(error.message ?: "Unable to host connection")
            }
        }
    }

    fun connect(hostAddress: String, port: Int = DEFAULT_PORT) {
        io.execute {
            var lastError: Exception? = null
            for (attempt in 1..CONNECT_ATTEMPTS) {
                if (closed.get()) return@execute
                val connected = Socket()
                try {
                    connected.connect(
                        java.net.InetSocketAddress(hostAddress, port),
                        CONNECT_TIMEOUT_MS
                    )
                    if (closed.get()) {
                        connected.close()
                        return@execute
                    }
                    attach(connected)
                    return@execute
                } catch (error: Exception) {
                    lastError = error
                    try { connected.close() } catch (_: Exception) {}
                    if (attempt < CONNECT_ATTEMPTS) {
                        try { Thread.sleep(RETRY_DELAY_MS * attempt) } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@execute
                        }
                    }
                }
            }
            if (!closed.get()) listener.onDisconnected(lastError?.message ?: "Unable to connect")
        }
    }

    private fun attach(connected: Socket) {
        socket = connected
        output = DataOutputStream(connected.getOutputStream())
        listener.onConnected()
        io.execute { readLoop(connected) }
    }

    @Synchronized
    fun send(envelope: MessageEnvelope) {
        check(!closed.get()) { "Transport is closed" }
        val stream = output ?: throw IllegalStateException("No connected peer")
        val bytes = JSONObject()
            .put("type", TYPE_MESSAGE)
            .put("message", envelope.toJson())
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FRAME_BYTES) { "Message frame is too large" }
        stream.writeInt(bytes.size)
        stream.write(bytes)
        stream.flush()
    }

    @Synchronized
    fun acknowledge(messageId: String) {
        check(!closed.get()) { "Transport is closed" }
        val stream = output ?: throw IllegalStateException("No connected peer")
        val bytes = JSONObject()
            .put("type", TYPE_ACK)
            .put("id", messageId)
            .toString()
            .toByteArray(Charsets.UTF_8)
        stream.writeInt(bytes.size)
        stream.write(bytes)
        stream.flush()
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
                val frame = JSONObject(String(bytes, Charsets.UTF_8))
                when (frame.getString("type")) {
                    TYPE_MESSAGE -> {
                        val envelope = MessageEnvelope.fromJson(frame.getString("message"))
                        listener.onMessage(envelope)
                    }
                    TYPE_ACK -> listener.onAcknowledgement(frame.getString("id"))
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
            if (wasOpen) listener.onDisconnected(disconnectReason)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { socket?.close() } catch (_: Exception) {}
        try { server?.close() } catch (_: Exception) {}
        socket = null
        server = null
        output = null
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
