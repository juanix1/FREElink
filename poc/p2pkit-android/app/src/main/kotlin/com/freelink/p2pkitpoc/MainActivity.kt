package com.freelink.p2pkitpoc

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.p2pkit.core.AppId
import dev.p2pkit.core.ConnectionState
import dev.p2pkit.core.P2pKit
import dev.p2pkit.core.P2pMessage
import dev.p2pkit.core.P2pSession
import dev.p2pkit.core.PeerAuthorizationPolicy
import dev.p2pkit.core.PeerFingerprint
import dev.p2pkit.core.SecurityMode
import dev.p2pkit.transport.lan.lan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
    private val observerJobs = mutableListOf<Job>()
    private val observedSessionIds = mutableSetOf<String>()
    private var kit: P2pKit? = null
    private var activeSession: P2pSession? = null

    private lateinit var statusView: TextView
    private lateinit var peerIdInput: EditText
    private lateinit var pairingQrInput: EditText
    private lateinit var messageInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusView = TextView(this).apply {
            text = "P2pKit PoC ready. Start discovery on both devices."
        }
        peerIdInput = EditText(this).apply { hint = "Peer ID shown by the other device" }
        pairingQrInput = EditText(this).apply { hint = "Paste the other device's full pairing QR" }
        messageInput = EditText(this).apply { hint = "Test message" }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(statusView, matchWidth())
            addView(Button(this@MainActivity).apply {
                text = "Start identity and LAN discovery"
                setOnClickListener { startKit() }
            }, matchWidth())
            addView(peerIdInput, matchWidth())
            addView(pairingQrInput, matchWidth())
            addView(Button(this@MainActivity).apply {
                text = "Trust peer QR and connect"
                setOnClickListener { trustPeerAndConnect() }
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
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

    private fun buildKit(trustedFingerprints: Set<PeerFingerprint>): P2pKit =
        P2pKit.create {
            appId = AppId(APP_ID)
            deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "FREElink test device"
            if (trustedFingerprints.isNotEmpty()) {
                security {
                    mode = SecurityMode.AuthenticatedV2(
                        authorization = PeerAuthorizationPolicy.PinnedOnly(trustedFingerprints)
                    )
                }
            }
            transports { lan(this@MainActivity.applicationContext) }
        }

    private suspend fun buildKitOffMain(trustedFingerprints: Set<PeerFingerprint>): P2pKit =
        withContext(Dispatchers.IO) {
            // P2pKit performs Android Keystore work during create().
            buildKit(trustedFingerprints)
        }

    private suspend fun startServices(created: P2pKit) {
        created.start()
        created.startAdvertising()
        created.startDiscovery()
        observeKit(created)
    }

    private fun observeKit(created: P2pKit) {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()

        observerJobs += appScope.launch {
            created.peers.collect { peers ->
                val rows = peers.joinToString(separator = "\n") {
                    "${it.name} | ${it.id.value} | ${it.platform}"
                }.ifBlank { "No peers discovered yet." }
                statusView.append("\n\nDiscovered peers:\n$rows")
            }
        }
        observerJobs += appScope.launch {
            created.incomingSessions.collect { session ->
                activeSession = session
                observeSession(session)
                statusView.append("\nAuthenticated incoming session: ${session.peer.id.value}")
            }
        }
    }

    private fun startKit() {
        if (kit != null) {
            statusView.append("\nP2pKit is already initialized on this screen.")
            return
        }
        statusView.text = "Creating persistent secure identity…"
        appScope.launch {
            try {
                val savedPins = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                    .getStringSet(TRUSTED_FINGERPRINTS, emptySet())
                    .orEmpty()
                    .mapNotNull { PeerFingerprint.parseOrNull(it) }
                    .toSet()
                val created = buildKitOffMain(savedPins)
                kit = created
                statusView.text = buildString {
                    appendLine("Local peer ID: ${created.localPeerId.value}")
                    appendLine("Fingerprint: ${created.localFingerprint}")
                    appendLine("Pairing QR (share through a trusted channel):")
                    appendLine(created.localPairingQr ?: "Unavailable")
                    appendLine(
                        if (savedPins.isEmpty()) {
                            "No remote peers pinned yet. Unknown peers are rejected."
                        } else {
                            "Loaded ${savedPins.size} trusted peer fingerprint(s). Other peers are rejected."
                        }
                    )
                    appendLine("Starting LAN transport…")
                }
                startServices(created)
                statusView.append("\nAdvertising and discovery started. No internet rendezvous is used.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusView.append("\nStartup failed closed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun trustPeerAndConnect() {
        val current = kit ?: run {
            statusView.append("\nStart identity and discovery first.")
            return
        }
        val peerId = peerIdInput.text.toString().trim()
        val qr = pairingQrInput.text.toString().trim()
        if (peerId.isBlank() || qr.isBlank()) {
            statusView.append("\nEnter the discovered peer ID and full pairing QR.")
            return
        }

        appScope.launch {
            try {
                // This validates canonical QR text and its exact AppId binding.
                val trustedFingerprint = current.parsePeerPairingQr(qr)
                    ?: error("Pairing QR is invalid or belongs to a different app ID.")

                // Trust is explicit and additive: pairing a new phone must not erase
                // fingerprints already approved by the user.
                val existingPins = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                    .getStringSet(TRUSTED_FINGERPRINTS, emptySet())
                    .orEmpty()
                val trustedFingerprints = existingPins
                    .mapNotNull { PeerFingerprint.parseOrNull(it) }
                    .toMutableSet()
                trustedFingerprints += trustedFingerprint

                statusView.append("\nPeer QR validated. Restarting with ${trustedFingerprints.size} pinned peer(s)…")
                current.stop()
                kit = null
                activeSession = null
                observerJobs.forEach { it.cancel() }
                observerJobs.clear()

                // RejectUnknown is the default. A per-connect pin authorizes the
                // outgoing attempt only; PinnedOnly also authorizes this exact
                // fingerprint when the other device initiates the incoming session.
                val pairedKit = buildKitOffMain(trustedFingerprints)
                kit = pairedKit
                statusView.append("\nLocal fingerprint after restart: ${pairedKit.localFingerprint}")
                startServices(pairedKit)
                // Persist only after the pinned kit has initialized and started.
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                    .putStringSet(TRUSTED_FINGERPRINTS, trustedFingerprints.map { it.value }.toSet())
                    .apply()

                val peer = withTimeout(20_000) {
                    pairedKit.peers.first { peers -> peers.any { it.id.value == peerId } }
                        .first { it.id.value == peerId }
                }
                val session = pairedKit.connect(peer, trustedFingerprint)
                activeSession = session
                observeSession(session)
                statusView.append("\nAuthenticated session connected to ${session.peer.id.value}.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statusView.append("\nPinned connection rejected or timed out: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun observeSession(session: P2pSession) {
        if (!observedSessionIds.add(session.id)) return
        val messageJob = appScope.launch {
            session.incoming.collect { message ->
                when (message) {
                    is P2pMessage.Text ->
                        statusView.append("\nReceived authenticated text: ${message.value}")
                    is P2pMessage.Binary ->
                        statusView.append("\nReceived authenticated binary payload: ${message.sizeBytes} bytes")
                }
            }
        }
        appScope.launch {
            session.state.collect { state ->
                if (state == ConnectionState.Closed || state == ConnectionState.Failed) {
                    messageJob.cancel()
                    if (activeSession === session) activeSession = null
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
        observerJobs.forEach { it.cancel() }
        appScope.launch {
            try {
                current?.stop()
            } catch (_: Exception) {
                // PoC teardown is best effort; it is not delivery evidence.
            } finally {
                appScope.cancel()
            }
        }
        super.onDestroy()
    }

    private companion object {
        const val APP_ID = "com.freelink.shared-poc"
        const val PREFERENCES = "freelink_p2pkit_poc"
        const val TRUSTED_FINGERPRINTS = "trusted_fingerprints_v1"
    }
}
