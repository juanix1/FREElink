package com.freelink.app.data

import android.annotation.SuppressLint
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.WpsInfo
import java.io.Closeable

/**
 * Establishes a Wi-Fi Direct group and starts the TCP message transport.
 * The UI must register WIFI_P2P_CONNECTION_CHANGED_ACTION and call
 * onConnectionChanged() when that broadcast arrives.
 */
class WifiDirectSession(
    private val manager: WifiP2pManager,
    private val channel: WifiP2pManager.Channel,
    private val listener: Listener
) : Closeable {
    interface Listener : TcpMessageTransport.Listener {
        fun onConnectionState(message: String)
    }

    @Volatile private var transport: TcpMessageTransport? = null
    @Volatile private var startedForGroup = false

    @SuppressLint("MissingPermission")
    fun connect(deviceAddress: String) {
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        listener.onConnectionState("Requesting Wi-Fi Direct connection…")
        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                listener.onConnectionState("Connection requested. Waiting for group formation…")
            }

            override fun onFailure(reason: Int) {
                listener.onConnectionState("Wi-Fi Direct connection failed (code $reason).")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun onConnectionChanged() {
        manager.requestConnectionInfo(channel) { info ->
            if (!info.groupFormed) {
                if (startedForGroup) {
                    transport?.close()
                    transport = null
                    startedForGroup = false
                    listener.onConnectionState("Wi-Fi Direct connection lost.")
                }
                return@requestConnectionInfo
            }
            if (startedForGroup) return@requestConnectionInfo
            val address = info.groupOwnerAddress?.hostAddress
            if (address.isNullOrBlank()) {
                listener.onConnectionState("Wi-Fi Direct group has no reachable owner address.")
                return@requestConnectionInfo
            }
            startedForGroup = true
            val next = TcpMessageTransport(listener)
            transport = next
            if (info.isGroupOwner) {
                listener.onConnectionState("Connected to Wi-Fi Direct group. Waiting for a peer socket…")
                next.host()
            } else {
                listener.onConnectionState("Wi-Fi Direct group formed. Opening message channel…")
                next.connect(address)
            }
        }
    }

    fun send(envelope: MessageEnvelope) {
        transport?.send(envelope) ?: throw IllegalStateException("No Wi-Fi Direct message channel")
    }

    fun acknowledge(messageId: String) {
        transport?.acknowledge(messageId) ?: throw IllegalStateException("No Wi-Fi Direct message channel")
    }

    override fun close() {
        transport?.close()
        transport = null
        startedForGroup = false
    }
}
