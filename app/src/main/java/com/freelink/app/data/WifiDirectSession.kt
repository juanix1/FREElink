package com.freelink.app.data

import android.annotation.SuppressLint
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.WpsInfo
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Establishes a Wi-Fi Direct group and starts the TCP message transport.
 * The UI must register WIFI_P2P_CONNECTION_CHANGED_ACTION and call
 * onConnectionChanged() when that broadcast arrives.
 *
 * A session is single-use: after close(), late framework callbacks are ignored.
 */
class WifiDirectSession(
    private val manager: WifiP2pManager,
    private val channel: WifiP2pManager.Channel,
    private val listener: Listener
) : Closeable {
    interface Listener : TcpMessageTransport.Listener {
        fun onConnectionState(message: String)
    }

    private val closed = AtomicBoolean(false)
    private val startedForGroup = AtomicBoolean(false)
    @Volatile private var transportGeneration = 0L
    @Volatile private var transport: TcpMessageTransport? = null

    @SuppressLint("MissingPermission")
    fun connect(deviceAddress: String) {
        check(!closed.get()) { "Wi-Fi Direct session is closed" }
        require(deviceAddress.isNotBlank()) { "Peer device address is required" }
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        listener.onConnectionState("Requesting Wi-Fi Direct connection…")
        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (closed.get()) return
                listener.onConnectionState("Connection requested. Waiting for group formation…")
            }

            override fun onFailure(reason: Int) {
                if (closed.get()) return
                listener.onConnectionState("Wi-Fi Direct connection failed (code $reason).")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun onConnectionChanged() {
        if (closed.get()) return
        manager.requestConnectionInfo(channel) { info ->
            // Framework callbacks can arrive after close() or after the group has changed.
            if (closed.get()) return@requestConnectionInfo
            if (!info.groupFormed) {
                if (startedForGroup.compareAndSet(true, false)) {
                    synchronized(this) {
                        transportGeneration++
                        transport?.close()
                        transport = null
                    }
                    listener.onConnectionState("Wi-Fi Direct connection lost.")
                }
                return@requestConnectionInfo
            }
            if (!startedForGroup.compareAndSet(false, true)) return@requestConnectionInfo
            val address = info.groupOwnerAddress?.hostAddress
            if (address.isNullOrBlank()) {
                startedForGroup.set(false)
                listener.onConnectionState("Wi-Fi Direct group has no reachable owner address.")
                return@requestConnectionInfo
            }
            if (closed.get()) {
                startedForGroup.set(false)
                return@requestConnectionInfo
            }

            val generation = synchronized(this) {
                if (closed.get()) {
                    startedForGroup.set(false)
                    return@requestConnectionInfo
                }
                ++transportGeneration
            }
            val next = TcpMessageTransport(object : TcpMessageTransport.Listener {
                override fun onConnected() {
                    if (isCurrentTransport(generation)) listener.onConnected()
                }

                override fun onMessage(envelope: MessageEnvelope) {
                    if (isCurrentTransport(generation)) listener.onMessage(envelope)
                }

                override fun onAcknowledgement(messageId: String) {
                    if (isCurrentTransport(generation)) listener.onAcknowledgement(messageId)
                }

                override fun onDisconnected(reason: String) {
                    if (isCurrentTransport(generation)) listener.onDisconnected(reason)
                }
            })
            synchronized(this) {
                if (closed.get() || generation != transportGeneration) {
                    startedForGroup.set(false)
                    next.close()
                    return@requestConnectionInfo
                }
                transport = next
                try {
                    if (info.isGroupOwner) {
                        listener.onConnectionState("Connected to Wi-Fi Direct group. Waiting for a peer socket…")
                        next.host()
                    } else {
                        listener.onConnectionState("Wi-Fi Direct group formed. Opening message channel…")
                        next.connect(address)
                    }
                } catch (error: Exception) {
                    transport = null
                    startedForGroup.set(false)
                    next.close()
                    if (!closed.get()) {
                        listener.onConnectionState(error.message ?: "Could not start the message transport.")
                    }
                }
            }
        }
    }

    private fun isCurrentTransport(generation: Long): Boolean =
        !closed.get() && transportGeneration == generation

    fun send(envelope: MessageEnvelope) {
        check(!closed.get()) { "Wi-Fi Direct session is closed" }
        transport?.send(envelope) ?: throw IllegalStateException("No Wi-Fi Direct message channel")
    }

    fun acknowledge(messageId: String) {
        check(!closed.get()) { "Wi-Fi Direct session is closed" }
        transport?.acknowledge(messageId) ?: throw IllegalStateException("No Wi-Fi Direct message channel")
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        startedForGroup.set(false)
        transportGeneration++
        transport?.close()
        transport = null
    }
}
