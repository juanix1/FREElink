package com.freelink.p2pkitpoc

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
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
import dev.p2pkit.core.ExperimentalP2pApi
import dev.p2pkit.core.P2pKit
import dev.p2pkit.core.P2pSession
import dev.p2pkit.core.PeerAuthorizationPolicy
import dev.p2pkit.core.PeerFingerprint
import dev.p2pkit.core.SecurityMode
import dev.p2pkit.provisioning.android.android
import dev.p2pkit.transport.lan.lan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Isolated P2pKit rc16 consumer PoC using manual IP over a Wi-Fi Direct group.
 * Wi-Fi Direct forms the offline group; P2pKit supplies the authenticated
 * Noise session over its LAN TCP transport. This is not production code.
 */
@OptIn(ExperimentalP2pApi::class)
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val observerJobs = mutableListOf<Job>()
    private val observedSessions = mutableSetOf<String>()

    private var kit: P2pKit? = null
    private var activeSession: P2pSession? = null
    private var messageBridge: P2pKitSessionBridge? = null
    private val voiceRuntimes = mutableMapOf<String, P2pKitVoiceCallRuntime>()
    private var wifiP2p: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false
    private var pendingPermissionAction: (() -> Unit)? = null
    private var groupOwnerAddress: String? = null
    private var isGroupOwner = false

    private lateinit var status: TextView
    private lateinit var deviceMac: EditText
    private lateinit var remoteHost: EditText
    private lateinit var remotePort: EditText
    private lateinit var peerQr: EditText
    private lateinit var message: EditText

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val network = intent.getParcelableExtra(
                        WifiP2pManager.EXTRA_NETWORK_INFO
                    ) as? NetworkInfo
                    if (network?.isConnected == true) requestConnectionInfo()
                    else {
                        groupOwnerAddress = null
                        isGroupOwner = false
                        status.append("\nWi-Fi Direct group disconnected.")
                    }
                }
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE, -1
                    ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    status.append("\nWi-Fi Direct enabled=$enabled")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            text = "FREElink secure transport PoC. Create or join a Wi-Fi Direct group."
        }
        deviceMac = EditText(this).apply { hint = "Wi-Fi Direct peer MAC address" }
        remoteHost = EditText(this).apply { hint = "Group owner's IP address" }
        remotePort = EditText(this).apply {
            hint = "Group owner's P2pKit TCP port"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        peerQr = EditText(this).apply { hint = "Other phone's full pairing QR" }
        message = EditText(this).apply { hint = "Test message" }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(status, matchWidth())
            addButton("Create Wi-Fi Direct group (host)") { createGroup() }
            addButton("Discover Wi-Fi Direct peers") { discoverPeers() }
            addView(deviceMac, matchWidth())
            addButton("Join selected Wi-Fi Direct peer") { connectWifiPeer() }
            addButton("Start secure P2pKit listener") { startKit() }
            addButton("Refresh local manual endpoint") { refreshEndpoint() }
            addView(peerQr, matchWidth())
            addButton("Trust peer QR") { trustPeerQr() }
            addView(remoteHost, matchWidth())
            addView(remotePort, matchWidth())
            addButton("Connect to trusted group owner") { connectManualPeer() }
            addView(message, matchWidth())
            addButton("Send test message") { sendMessage() }
            addButton("Show saved inbox/outbox") { showSavedMessages() }
            addButton("Call connected peer") { startVoiceCall() }
            addButton("Accept incoming call") { acceptVoiceCall() }
            addButton("Reject incoming call") { rejectVoiceCall() }
            addButton("Cancel outgoing call") { cancelVoiceCall() }
            addButton("Hang up") { hangUpVoiceCall() }
            addButton("Mute / unmute") { toggleVoiceMute() }
        }
        setContentView(ScrollView(this).apply { addView(layout) })
        initializeWifiDirect()
    }

    private fun LinearLayout.addButton(label: String, action: () -> Unit) {
        addView(Button(this@MainActivity).apply {
            text = label
            setOnClickListener { action() }
        }, matchWidth())
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun initializeWifiDirect() {
        wifiP2p = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        channel = wifiP2p?.initialize(this, mainLooper, null)
        if (wifiP2p == null || channel == null) {
            status.append("\nWi-Fi Direct is unavailable on this device.")
            return
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
        receiverRegistered = true
    }

    private fun requiredP2pPermission() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION

    private fun withP2pPermission(action: () -> Unit) {
        val permission = requiredP2pPermission()
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) action()
        else {
            pendingPermissionAction = action
            requestPermissions(arrayOf(permission), PERMISSION_REQUEST)
        }
    }

    private fun withAudioPermission(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingPermissionAction = action
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST)
        }
    }

    @Deprecated("Android permission callback retained for API 26+ compatibility.")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        val action = pendingPermissionAction
        pendingPermissionAction = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            action?.invoke()
        } else status.append("\nPermission denied. Allow the requested permission and try again.")
    }

    @SuppressLint("MissingPermission")
    private fun createGroup() = withP2pPermission {
        val manager = wifiP2p ?: return@withP2pPermission
        val p2pChannel = channel ?: return@withP2pPermission
        manager.createGroup(p2pChannel, actionListener("Create group"))
    }

    @SuppressLint("MissingPermission")
    private fun discoverPeers() = withP2pPermission {
        val manager = wifiP2p ?: return@withP2pPermission
        val p2pChannel = channel ?: return@withP2pPermission
        manager.discoverPeers(p2pChannel, actionListener("Discover peers"))
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        if (checkSelfPermission(requiredP2pPermission()) != PackageManager.PERMISSION_GRANTED) return
        val manager = wifiP2p ?: return
        val p2pChannel = channel ?: return
        manager.requestPeers(p2pChannel) { peers ->
            val rows = peers.deviceList.joinToString("\n") {
                "${it.deviceName} | ${it.deviceAddress} | status=${it.status}"
            }.ifBlank { "No Wi-Fi Direct peers found." }
            status.append("\n\nWi-Fi Direct peers:\n$rows")
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectWifiPeer() = withP2pPermission {
        val address = deviceMac.text.toString().trim()
        if (address.isBlank()) {
            status.append("\nEnter a peer MAC address from the discovery list.")
            return@withP2pPermission
        }
        val manager = wifiP2p ?: return@withP2pPermission
        val p2pChannel = channel ?: return@withP2pPermission
        val config = WifiP2pConfig().apply {
            deviceAddress = address
            wps.setup = WpsInfo.PBC
        }
        manager.connect(p2pChannel, config, actionListener("Connect to $address"))
    }

    private fun actionListener(operation: String) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {
            status.append("\n$operation request accepted by Android.")
        }
        override fun onFailure(reason: Int) {
            status.append("\n$operation failed. Reason=$reason")
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfo() {
        if (checkSelfPermission(requiredP2pPermission()) != PackageManager.PERMISSION_GRANTED) return
        val manager = wifiP2p ?: return
        val p2pChannel = channel ?: return
        manager.requestConnectionInfo(p2pChannel) { info ->
            isGroupOwner = info.isGroupOwner
            groupOwnerAddress = info.groupOwnerAddress?.hostAddress
            status.append(
                "\nWi-Fi Direct connected. Role=${if (isGroupOwner) "group owner" else "client"}; " +
                    "group owner IP=${groupOwnerAddress ?: "unavailable"}"
            )
            refreshEndpoint()
        }
    }

    private fun buildKit(pins: Set<PeerFingerprint>): P2pKit =
        P2pKit.create {
            appId = AppId(APP_ID)
            deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "FREElink test device"
            if (pins.isNotEmpty()) {
                security {
                    mode = SecurityMode.AuthenticatedV2(
                        authorization = PeerAuthorizationPolicy.PinnedOnly(pins)
                    )
                }
            }
            transports { lan(this@MainActivity.applicationContext) }
            networkProvisioning {
                enableManualIpFallback = true
                android(this@MainActivity.applicationContext)
            }
        }

    private suspend fun buildKitOffMain(pins: Set<PeerFingerprint>) =
        withContext(Dispatchers.IO) { buildKit(pins) }

    private suspend fun startServices(created: P2pKit) {
        // Wi-Fi Direct provides discovery; manual IP bypasses mDNS on the P2P link.
        created.start()
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
        messageBridge?.close()
        messageBridge = P2pKitSessionBridge(
            applicationContext,
            created.localPeerId.value,
            scope,
            onIncomingMessage = { envelope ->
                status.append("\nInbox: " + envelope.payload)
            },
            onStatus = { line -> status.append("\n" + line) },
            onVoiceFrame = { peerId, bytes ->
                val accepted = voiceRuntimes[peerId]?.onIncomingBinaryFrame(peerId, bytes) ?: false
                if (!accepted) status.append("\nIgnored voice frame from $peerId (no active matching call).")
            }
        )
        observerJobs += scope.launch {
            created.incomingSessions.collect { session ->
                activeSession = session
                attachVoiceRuntime(session)
                messageBridge?.attach(session)
                observeSessionState(session)
                status.append("\nAuthenticated incoming session from ${session.peer.id.value}.")
            }
        }
    }

    private fun startKit() {
        if (kit != null) {
            status.append("\nP2pKit is already running.")
            refreshEndpoint()
            return
        }
        scope.launch {
            try {
                val pins = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getStringSet(TRUSTED_PINS, emptySet()).orEmpty()
                    .mapNotNull { PeerFingerprint.parseOrNull(it) }.toSet()
                val created = buildKitOffMain(pins)
                kit = created
                startServices(created)
                status.append(
                    "\nP2pKit listener started. Local fingerprint=${created.localFingerprint}" +
                        "\nPairing QR (share through a trusted channel):\n${created.localPairingQr}"
                )
                refreshEndpoint(created)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status.append("\nP2pKit startup failed closed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun refreshEndpoint() {
        val current = kit ?: run {
            status.append("\nStart P2pKit first.")
            return
        }
        refreshEndpoint(current)
    }

    private fun refreshEndpoint(current: P2pKit) {
        scope.launch {
            try {
                val info = current.networkProvisioning.getManualConnectionInfo()
                if (info == null) {
                    status.append("\nNo manual endpoint available. Confirm P2pKit listener is running.")
                } else {
                    status.append(
                        "\nP2pKit TCP port=${info.port}; local addresses=${info.hostAddresses.joinToString()}"
                    )
                    if (isGroupOwner) {
                        status.append(
                            "\nSHARE FROM HOST PHONE: ${groupOwnerAddress ?: "group owner IP pending"}:${info.port}"
                        )
                    } else {
                        status.append(
                            "\nGroup owner IP=${groupOwnerAddress ?: "pending"}. Enter the host phone's shared port."
                        )
                    }
                }
            } catch (error: Exception) {
                status.append("\nManual endpoint lookup failed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun trustPeerQr() {
        val current = kit ?: run {
            status.append("\nStart P2pKit first.")
            return
        }
        val qr = peerQr.text.toString().trim()
        if (qr.isBlank()) {
            status.append("\nPaste the other phone's full pairing QR.")
            return
        }
        scope.launch {
            try {
                val fingerprint = current.parsePeerPairingQr(qr)
                    ?: error("Pairing QR is invalid or belongs to a different app ID.")
                val pins = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getStringSet(TRUSTED_PINS, emptySet()).orEmpty().toMutableSet()
                pins += fingerprint.value
                val trusted = pins.mapNotNull { PeerFingerprint.parseOrNull(it) }.toSet()

                messageBridge?.close()
                messageBridge = null
                voiceRuntimes.values.toList().forEach { it.close() }
                voiceRuntimes.clear()
                current.stop()
                kit = null
                activeSession = null
                observerJobs.forEach { it.cancel() }
                observerJobs.clear()

                val paired = buildKitOffMain(trusted)
                kit = paired
                startServices(paired)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putStringSet(TRUSTED_PINS, trusted.map { it.value }.toSet())
                    .apply()
                status.append("\nPeer QR validated and pinned. Incoming/outgoing sessions use exact fingerprint allowlist.")
                refreshEndpoint(paired)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status.append("\nPeer trust failed closed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun connectManualPeer() {
        val current = kit ?: run {
            status.append("\nStart P2pKit first.")
            return
        }
        val host = remoteHost.text.toString().trim()
        val port = remotePort.text.toString().trim().toIntOrNull()
            ?: run {
                status.append("\nEnter the host phone's numeric TCP port.")
                return
            }
        val qr = peerQr.text.toString().trim()
        if (host.isBlank() || qr.isBlank()) {
            status.append("\nEnter the group owner's IP and its full pairing QR.")
            return
        }

        scope.launch {
            try {
                val fingerprint = current.parsePeerPairingQr(qr)
                    ?: error("Pairing QR is invalid or belongs to a different app ID.")
                val saved = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getStringSet(TRUSTED_PINS, emptySet()).orEmpty()
                check(fingerprint.value in saved) { "Trust the peer QR first." }

                val peer = current.networkProvisioning.createManualPeer(host, port, fingerprint)
                val session = current.connect(peer, fingerprint)
                activeSession = session
                messageBridge?.attach(session)
                attachVoiceRuntime(session)
                observeSessionState(session)
                status.append("\nAuthenticated manual-IP session connected to ${session.peer.id.value}.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status.append("\nManual-IP connection failed: ${error.message ?: error::class.java.simpleName}")
            }
        }
    }

    private fun observeSessionState(session: P2pSession) {
        if (!observedSessions.add(session.id)) return
        observerJobs += scope.launch {
            session.state.collect { state ->
                if (state == ConnectionState.Closed || state == ConnectionState.Failed) {
                    if (activeSession === session) activeSession = null
                    voiceRuntimes.remove(session.peer.id.value)?.close()
                }
            }
        }
    }

    private fun attachVoiceRuntime(session: P2pSession) {
        val peerId = session.peer.id.value
        voiceRuntimes.remove(peerId)?.close()
        voiceRuntimes[peerId] = P2pKitVoiceCallRuntime(
            session = session,
            scope = scope,
            onStateChanged = { snapshot ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.append("\nVoice call with ${session.peer.name}: ${snapshot.state}" +
                            (if (snapshot.isMuted) " (muted)" else ""))
                    }
                }
            },
            onRuntimeError = { message ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) status.append("\nVoice call error: $message")
                }
            }
        )
        status.append("\nVoice-call channel prepared for authenticated peer $peerId.")
    }

    private fun activeVoiceRuntime(): P2pKitVoiceCallRuntime? {
        val session = activeSession ?: run {
            status.append("\nConnect to a trusted peer before starting a call.")
            return null
        }
        return voiceRuntimes[session.peer.id.value] ?: run {
            status.append("\nVoice-call channel is not ready for this peer.")
            null
        }
    }

    private fun startVoiceCall() = withAudioPermission {
        val runtime = activeVoiceRuntime() ?: return@withAudioPermission
        try {
            val callId = runtime.call()
            status.append("\nCalling peer. Call ID=$callId")
        } catch (error: Exception) {
            status.append("\nCould not start call: ${error.message ?: error::class.java.simpleName}")
        }
    }

    private fun acceptVoiceCall() = withAudioPermission {
        val runtime = activeVoiceRuntime() ?: return@withAudioPermission
        if (!runtime.accept()) status.append("\nNo incoming call is waiting to be accepted.")
    }

    private fun rejectVoiceCall() {
        if (activeVoiceRuntime()?.reject() != true) status.append("\nNo incoming call to reject.")
    }

    private fun cancelVoiceCall() {
        if (activeVoiceRuntime()?.cancel() != true) status.append("\nNo outgoing call to cancel.")
    }

    private fun hangUpVoiceCall() {
        if (activeVoiceRuntime()?.hangUp() != true) status.append("\nNo active call to hang up.")
    }

    private fun toggleVoiceMute() {
        val runtime = activeVoiceRuntime() ?: return
        val nextMuted = !runtime.currentCall().isMuted
        if (runtime.mute(nextMuted)) status.append("\nMicrophone ${if (nextMuted) "muted" else "unmuted"}.")
    }

    private fun sendMessage() {
        val session = activeSession ?: run {
            status.append("\nConnect to a peer or wait for an authenticated incoming session.")
            return
        }
        val bridge = messageBridge ?: run {
            status.append("\nStart the secure message bridge first.")
            return
        }
        val text = message.text.toString()
        if (text.isBlank()) return
        scope.launch {
            try {
                val envelope = bridge.sendDirect(session.peer.id.value, text)
                status.append(
                    "\nOutgoing message " + envelope.id +
                        " persisted. Delivery status will update after the authenticated recipient receipt."
                )
                message.text.clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status.append("\nSend failed: " + (error.message ?: error::class.java.simpleName))
            }
        }
    }

    private fun showSavedMessages() {
        val bridge = messageBridge ?: run {
            status.append("\nStart the secure message bridge first.")
            return
        }
        scope.launch {
            try {
                val saved = bridge.recentMessages()
                val summary = saved.joinToString("\n") { stored ->
                    val direction = if (stored.received) "INBOX" else "OUTBOX"
                    direction + " | " + stored.state + " | " +
                        stored.envelope.senderId + " -> " + stored.envelope.recipientId +
                        " | " + stored.envelope.payload
                }.ifBlank { "No saved messages yet." }
                status.append("\n\nSaved inbox/outbox:\n" + summary)
            } catch (error: Exception) {
                status.append("\nCould not load saved messages: " + (error.message ?: error::class.java.simpleName))
            }
        }
    }

    override fun onDestroy() {
        val current = kit
        messageBridge?.close()
        messageBridge = null
        voiceRuntimes.values.toList().forEach { it.close() }
        voiceRuntimes.clear()
        observerJobs.forEach { it.cancel() }
        if (receiverRegistered) {
            try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) { }
        }
        scope.launch {
            try { current?.stop() } catch (_: Exception) { } finally { scope.cancel() }
        }
        super.onDestroy()
    }

    private companion object {
        const val APP_ID = "com.freelink.shared-poc"
        const val PREFS = "freelink_p2pkit_poc"
        const val TRUSTED_PINS = "trusted_fingerprints_v1"
        const val PERMISSION_REQUEST = 7201
    }
}
