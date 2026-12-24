package com.freelink.p2pkitpoc

import android.app.Activity
import android.os.Bundle
import android.os.Build
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.p2pkit.core.AppId
import dev.p2pkit.core.P2pKit
import dev.p2pkit.core.P2pMessage
import dev.p2pkit.core.P2pSession
import dev.p2pkit.transport.lan.lan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Isolated API/consumer smoke test for P2pKit rc16.
 *
 * This app deliberately does not replace FREElink's production transport.
 * It uses P2pKit's LAN (mDNS + TCP) transport so the dependency, identity,
 * pairing, and authenticated-session API can be compiled and later tested
 * independently from FREElink's Wi-Fi Direct implementation.
 */
class MainActivity : Activity() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var kit: P2pKit? = null
    private var activeSession: P2pSession? = null
    private val observedSessionIds = mutableSetOf<String>()

    private lateinit var statusView: TextView
    private lateinit var peerIdInput: EditText
    private lateinit var pairingQrInput: EditText
    private lateinit var messageInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusView = TextView(this).apply { text = "P2pKit PoC ready. Start discovery on both devices." }
        peerIdInput = EditText(this).apply { hint = "Peer ID shown by the other device" }
        pairingQrInput = EditText(this).apply { hint = "Paste the other device's full pairing QR" }
        messageInput = EditText(this).apply { hint = "Test message" }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(statusView, matchWidth())
            addView(Button(this@MainActivity).apply {
                text = "Start authenticated LAN discovery"
                setOnClickListener { startKit() }
            }, matchWidth())
            addView(peerIdInput, matchWidth())
            addView(pairingQrInput, matchWidth())
            addView(Button(this@MainActivity).apply {
                text = "Connect using pinned pairing QR"
                setOnClickListener { connectPinnedPeer() }
            }, matchWidth())
            addView(messageInput, matchWidth())
            addView(Button(this@MainActivity).apply {
                text = "Send test message"
                setOnClickListener { sendTestMessage() }
            }, matchWidth())
        }

        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun matchWidth(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun startKit() {
        if (kit != null) {
            statusView.text = "P2pKit is already initialized on this screen."
            return
        }
        statusView.text = "Creating persistent secure identity…"
        appScope.launch {
            try {
                // P2pKit performs Keystore work during create(), so keep it off the UI thread.
                val created = withContext(Dispatchers.IO) {
                    P2pKit.create {
                        appId = AppId("com.freelink.shared-poc")
                        deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "FREElink test device"
                        transports { lan(this@MainActivity.applicationContext) }
                    }
                }
                kit = created
                statusView.text = buildString {
                    appendLine("Local peer ID: ${created.localPeerId.value}")
                    appendLine("Fingerprint: ${created.localFingerprint}")
                    appendLine("Pairing QR (share through a trusted channel):")
                    appendLine(created.localPairingQr ?: "Unavailable")
                    appendLine("Starting LAN transport…")
                }

                created.start()
                created.startAdvertising()
                created.startDiscovery()

                appScope.launch {
                    created.peers.collect { peers ->
                        val rows = peers.joinToString(separator = "\n") {
                            "${it.name} | ${it.id.value} | ${it.platform}"
                        }.ifBlank { "No peers discovered yet." }
                        statusView.append("\n\nDiscovered peers:\n$rows")
                    }
                }
                appScope.launch {
                    created.incomingSessions.collect { session ->
                        observeSession(session)
                        statusView.append("\nAuthenticated incoming session: ${session.peer.id.value}")
                    }
                }
                statusView.append("\nAdvertising and discovery started. No internet rendezvous is used.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusView.append("\nStartup failed closed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun connectPinnedPeer() {
        val current = kit ?: run {
            statusView.append("\nStart the kit first.")
            return
        }
        val peerId = peerIdInput.text.toString().trim()
        val qr = pairingQrInput.text.toString().trim()
        if (peerId.isBlank() || qr.isBlank()) {
            statusView.append("\nEnter the peer ID and full pairing QR.")
            return
        }

        appScope.launch {
            try {
                val expectedFingerprint = current.parsePeerPairingQr(qr)
                    ?: error("Pairing QR is invalid or belongs to a different FREElink app ID.")
                val peer = current.peers.value.firstOrNull { it.id.value == peerId }
                    ?: error("That peer is not currently discovered.")
                val session = current.connect(peer, expectedFingerprint)
                activeSession = session
                observeSession(session)
                statusView.append("\nAuthenticated session connected to ${session.peer.id.value}.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusView.append("\nPinned connection rejected: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun observeSession(session: P2pSession) {
        if (!observedSessionIds.add(session.id)) return
        appScope.launch {
            session.incoming.collect { message ->
                when (message) {
                    is P2pMessage.Text -> statusView.append("\nReceived authenticated text: ${message.value}")
                    is P2pMessage.Binary -> statusView.append("\nReceived authenticated binary payload: ${message.sizeBytes} bytes")
                }
            }
        }
    }

    private fun sendTestMessage() {
        val session = activeSession ?: run {
            statusView.append("\nConnect to a peer first.")
            return
        }
        val value = messageInput.text.toString()
        if (value.isBlank()) return

        appScope.launch {
            try {
                session.send(P2pMessage.Text(value))
                statusView.append("\nLocal secure-session write completed. This is not a final-delivery receipt.")
                messageInput.text.clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusView.append("\nSend failed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    override fun onDestroy() {
        val current = kit
        appScope.launch {
            try {
                current?.stop()
            } catch (_: Exception) {
                // PoC teardown is best effort; the app never treats it as delivery evidence.
            } finally {
                appScope.cancel()
            }
        }
        super.onDestroy()
    }
}
