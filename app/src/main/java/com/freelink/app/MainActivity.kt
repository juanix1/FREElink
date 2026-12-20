package com.freelink.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class MainActivity : ComponentActivity() {
    companion object {
        private val FREELINK_SERVICE_UUID =
            ParcelUuid.fromString("8c2e6f10-7a4b-4d91-a5c3-1f0e9b7d6201")
    }

    private var status by mutableStateOf("Ready to discover nearby devices")
    private var isDiscovering by mutableStateOf(false)
    private val nearbyDevices = mutableStateMapOf<String, String>()
    private val wifiPeers = mutableStateMapOf<String, WifiP2pDevice>()
    private val chatLines = mutableStateListOf<String>()
    private var messageDraft by mutableStateOf("")
    private var connectionStatus by mutableStateOf("Not connected")
    private var isMessageChannelConnected by mutableStateOf(false)
    private var localDeviceId: String = ""
    private var messageStore: com.freelink.app.data.MessageStore? = null
    private val databaseExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var activityDestroyed = false
    @Volatile private var wifiSessionGeneration = 0L
    private var wifiSession: com.freelink.app.data.WifiDirectSession? = null

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var bleAdvertiser: BluetoothLeAdvertiser? = null

    private var wifiP2pManager: WifiP2pManager? = null
    private var wifiP2pChannel: WifiP2pManager.Channel? = null
    private var wifiReceiverRegistered = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasRequiredPermissions()) {
                startDiscovery()
            } else {
                status = "Nearby-device permissions are needed. Allow them in App settings and try again."
            }
        }

    private val wifiDirectReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        discoverWifiDirectPeers()
                    } else {
                        status = "Wi-Fi Direct is disabled. Turn on Wi-Fi and try again."
                    }
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    if (wifiSession == null) wifiSession = createWifiSession()
                    wifiSession?.onConnectionChanged()
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (hasRequiredPermissions()) {
                        try {
                            wifiP2pManager?.requestPeers(wifiP2pChannel) { peers ->
                                val found = peers.deviceList
                                runOnUiThread {
                                    found.forEach { device ->
                                        wifiPeers[device.deviceAddress] = device
                                        val label = device.deviceName
                                            ?.takeIf { it.isNotBlank() }
                                            ?: "Wi-Fi Direct device"
                                        nearbyDevices["wifi:${device.deviceAddress}"] = "$label (Wi-Fi Direct)"
                                    }
                                    updateDiscoveryStatus()
                                }
                            }
                        } catch (_: SecurityException) {
                            status = "Wi-Fi Direct permission was denied."
                        }
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val displayName = try {
                device.name?.takeIf { it.isNotBlank() } ?: "FREElink device"
            } catch (_: SecurityException) {
                "FREElink device"
            }
            runOnUiThread {
                nearbyDevices["ble:${device.address}"] = "$displayName (Bluetooth LE)"
                updateDiscoveryStatus()
            }
        }

        override fun onScanFailed(errorCode: Int) {
            runOnUiThread {
                status = "Bluetooth scan failed (code $errorCode). Wi-Fi Direct discovery may still work."
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            runOnUiThread { updateDiscoveryStatus() }
        }

        override fun onStartFailure(errorCode: Int) {
            runOnUiThread {
                status = "Bluetooth advertising unavailable (code $errorCode). Other discovery may still work."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = bluetoothManager?.adapter

        wifiP2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        wifiP2pChannel = wifiP2pManager?.initialize(this, mainLooper, null)
        localDeviceId = getSharedPreferences("freelink_identity", MODE_PRIVATE).let { prefs ->
            prefs.getString("device_id", null) ?: java.util.UUID.randomUUID().toString().also {
                prefs.edit().putString("device_id", it).apply()
            }
        }
        messageStore = com.freelink.app.data.MessageStore(this)
        executeDatabaseTask {
            try {
                messageStore?.pruneExpired()
                val recent = messageStore?.recentMessages().orEmpty()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        recent.forEach { stored ->
                            chatLines.add(
                                if (stored.received) "${stored.envelope.senderId.take(8)}: ${stored.envelope.payload}"
                                else "Me: ${stored.envelope.payload}"
                            )
                        }
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        connectionStatus = error.message ?: "Could not load local message history"
                    }
                }
            }
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF64E6C2),
                    background = Color(0xFF071411),
                    surface = Color(0xFF10231D)
                )
            ) {
                FreeLinkHome(
                    status = status,
                    isDiscovering = isDiscovering,
                    devices = nearbyDevices.values.toList(),
                    peers = wifiPeers.values.map { it.deviceAddress to (it.deviceName ?: "Wi-Fi Direct peer") },
                    connectionStatus = connectionStatus,
                    isMessageChannelConnected = isMessageChannelConnected,
                    chatLines = chatLines,
                    messageDraft = messageDraft,
                    onMessageDraftChange = { messageDraft = it },
                    onConnectPeer = { connectToPeer(it) },
                    onSendMessage = { sendMessage() },
                    onClearHistory = { clearMessageHistory() },
                    onDisconnectPeer = { disconnectPeer() },
                    onDiscoveryClick = {
                        if (isDiscovering) stopDiscovery() else requestPermissionsAndDiscover()
                    }
                )
            }
        }
    }

    private fun requiredPermissions(): Array<String> {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions += Manifest.permission.BLUETOOTH_SCAN
            permissions += Manifest.permission.BLUETOOTH_CONNECT
            permissions += Manifest.permission.BLUETOOTH_ADVERTISE
        } else {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
        }

        if (Build.VERSION.SDK_INT >= 33) {
            permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        } else if (Build.VERSION.SDK_INT <= 32 &&
            Manifest.permission.ACCESS_FINE_LOCATION !in permissions
        ) {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
        }
        return permissions.toTypedArray()
    }

    private fun hasRequiredPermissions(): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestPermissionsAndDiscover() {
        if (bluetoothAdapter == null && wifiP2pManager == null) {
            status = "This phone does not expose Bluetooth or Wi-Fi Direct."
            return
        }
        if (!hasRequiredPermissions()) {
            permissionLauncher.launch(requiredPermissions())
            return
        }
        startDiscovery()
    }

    @Suppress("MissingPermission")
    private fun startDiscovery() {
        if (!hasRequiredPermissions()) {
            status = "Nearby-device permission is missing. Allow it and try again."
            return
        }

        stopWirelessOperations()
        nearbyDevices.clear()
        wifiPeers.clear()
        isDiscovering = true
        status = "Starting Bluetooth and Wi-Fi Direct discovery…"

        startBluetoothDiscovery()
        startWifiDirectDiscovery()
    }

    @Suppress("MissingPermission")
    private fun startBluetoothDiscovery() {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            status = "Bluetooth is unavailable; checking Wi-Fi Direct instead."
            return
        }
        if (!adapter.isEnabled) {
            status = "Turn on Bluetooth and Wi-Fi, then tap Find nearby devices again."
            return
        }

        val scanner = adapter.bluetoothLeScanner
        val advertiser = adapter.bluetoothLeAdvertiser
        if (scanner == null) {
            status = "Bluetooth LE scanning unavailable; checking Wi-Fi Direct instead."
            return
        }

        try {
            bleScanner = scanner
            bleAdvertiser = advertiser
            val filter = ScanFilter.Builder()
                .setServiceUuid(FREELINK_SERVICE_UUID)
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(listOf(filter), settings, scanCallback)

            if (advertiser != null) {
                val advertiseSettings = AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    .build()
                val advertiseData = AdvertiseData.Builder()
                    .addServiceUuid(FREELINK_SERVICE_UUID)
                    .setIncludeDeviceName(false)
                    .build()
                advertiser.startAdvertising(advertiseSettings, advertiseData, advertiseCallback)
            }
        } catch (_: SecurityException) {
            status = "Bluetooth permission denied; Wi-Fi Direct discovery may still work."
        } catch (exception: Exception) {
            status = "Bluetooth could not start: ${exception.message ?: "unknown error"}"
        }
    }

    private fun startWifiDirectDiscovery() {
        val manager = wifiP2pManager
        val channel = wifiP2pChannel
        if (manager == null || channel == null) {
            status = "Wi-Fi Direct is not supported on this phone; Bluetooth discovery may still work."
            return
        }

        if (!wifiReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(wifiDirectReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(wifiDirectReceiver, filter)
            }
            wifiReceiverRegistered = true
        }
        discoverWifiDirectPeers()
    }

    @Suppress("MissingPermission")
    private fun discoverWifiDirectPeers() {
        val manager = wifiP2pManager ?: return
        val channel = wifiP2pChannel ?: return
        try {
            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runOnUiThread { updateDiscoveryStatus() }
                }

                override fun onFailure(reason: Int) {
                    runOnUiThread {
                        status = "Wi-Fi Direct discovery unavailable (code $reason). Bluetooth scanning may still work."
                    }
                }
            })
        } catch (_: SecurityException) {
            status = "Wi-Fi Direct permission denied. Check Nearby devices permission."
        } catch (exception: Exception) {
            status = "Wi-Fi Direct could not start: ${exception.message ?: "unknown error"}"
        }
    }

    private fun isCurrentWifiSession(generation: Long): Boolean =
        !activityDestroyed && wifiSessionGeneration == generation

    private fun createWifiSession(): com.freelink.app.data.WifiDirectSession {
        val manager = wifiP2pManager ?: throw IllegalStateException("Wi-Fi Direct unavailable")
        val channel = wifiP2pChannel ?: throw IllegalStateException("Wi-Fi Direct channel unavailable")
        val generation = ++wifiSessionGeneration
        return com.freelink.app.data.WifiDirectSession(
            manager,
            channel,
            object : com.freelink.app.data.WifiDirectSession.Listener {
                override fun onConnectionState(message: String) {
                    if (!isCurrentWifiSession(generation)) return
                    runOnUiThread {
                        if (!isCurrentWifiSession(generation) || isFinishing || isDestroyed) return@runOnUiThread
                        isMessageChannelConnected = false
                        connectionStatus = message
                        status = message
                    }
                }

                override fun onConnected() {
                    if (!isCurrentWifiSession(generation)) return
                    runOnUiThread {
                        if (!isCurrentWifiSession(generation) || isFinishing || isDestroyed) return@runOnUiThread
                        isMessageChannelConnected = true
                        connectionStatus = "Message channel connected"
                    }
                    // Recover messages left in the durable outbox after a disconnect or restart.
                    // Capture this exact session: a later reconnect must never receive this session's retry batch.
                    val retrySession = wifiSession
                    executeDatabaseTask {
                        if (!isCurrentWifiSession(generation)) return@executeDatabaseTask
                        try {
                            val pending = messageStore?.pendingOutgoing().orEmpty()
                            if (pending.isNotEmpty()) {
                                runOnUiThread {
                                    if (!isCurrentWifiSession(generation) ||
                                        wifiSession !== retrySession ||
                                        !isMessageChannelConnected ||
                                        isFinishing || isDestroyed
                                    ) return@runOnUiThread
                                    var sent = 0
                                    pending.forEach { stored ->
                                        if (!isCurrentWifiSession(generation) ||
                                            wifiSession !== retrySession ||
                                            !isMessageChannelConnected
                                        ) return@forEach
                                        try {
                                            retrySession?.send(stored.envelope)
                                            if (retrySession != null) sent++
                                        } catch (_: Exception) {
                                            // Leave unsent entries QUEUED for the next reconnect.
                                        }
                                    }
                                    connectionStatus = if (sent > 0) {
                                        "Re-sent $sent pending message(s); awaiting recipient acknowledgements"
                                    } else {
                                        "Connected. Pending outbox messages could not be sent yet."
                                    }
                                }
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                if (isCurrentWifiSession(generation) && !isFinishing && !isDestroyed) {
                                    connectionStatus = error.message ?: "Could not recover pending messages"
                                }
                            }
                        }
                    }
                }

                override fun onMessage(envelope: com.freelink.app.data.MessageEnvelope) {
                    if (!isCurrentWifiSession(generation)) return
                    // Bind both persistence and its ACK to the session that delivered this frame.
                    val receivingSession = wifiSession
                    if (receivingSession == null) return
                    // SQLite and Keystore operations must not run on the main thread.
                    executeDatabaseTask {
                        if (!isCurrentWifiSession(generation) || wifiSession !== receivingSession) {
                            return@executeDatabaseTask
                        }
                        try {
                            val inserted = messageStore?.insert(
                                envelope,
                                com.freelink.app.data.MessageState.DELIVERED,
                                true
                            ) ?: false
                            // ACK only after the inbox write succeeds. Re-ack duplicates so a
                            // sender can recover if its previous ACK was lost. Never ACK via a
                            // replacement session if the original connection has disappeared.
                            if (isCurrentWifiSession(generation) && wifiSession === receivingSession) {
                                receivingSession.acknowledge(envelope.id)
                            }
                            if (inserted) {
                                runOnUiThread {
                                    if (isCurrentWifiSession(generation) && !isFinishing && !isDestroyed) {
                                        chatLines.add("${envelope.senderId.take(8)}: ${envelope.payload}")
                                    }
                                }
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                if (isCurrentWifiSession(generation) && !isFinishing && !isDestroyed) {
                                    connectionStatus = error.message ?: "Could not save incoming message"
                                }
                            }
                        }
                    }
                }

                override fun onAcknowledgement(messageId: String) {
                    if (!isCurrentWifiSession(generation)) return
                    executeDatabaseTask {
                        if (!isCurrentWifiSession(generation)) return@executeDatabaseTask
                        val updated = try {
                            messageStore?.acknowledgeOutgoing(messageId) ?: false
                        } catch (_: Exception) {
                            false
                        }
                        if (updated) {
                            runOnUiThread {
                                if (isCurrentWifiSession(generation) && !isFinishing && !isDestroyed) {
                                    connectionStatus = "Message acknowledged by connected peer"
                                }
                            }
                        }
                    }
                }

                override fun onDisconnected(reason: String) {
                    if (!isCurrentWifiSession(generation)) return
                    runOnUiThread {
                        if (!isCurrentWifiSession(generation) || isFinishing || isDestroyed) return@runOnUiThread
                        isMessageChannelConnected = false
                        connectionStatus = "Disconnected: $reason"
                    }
                }
            }
        )
    }

    @Suppress("MissingPermission")
    private fun connectToPeer(address: String) {
        if (!hasRequiredPermissions()) {
            permissionLauncher.launch(requiredPermissions())
            return
        }
        try {
            isMessageChannelConnected = false
            wifiSessionGeneration++
            wifiSession?.close()
            wifiSession = createWifiSession()
            wifiSession?.connect(address)
        } catch (error: Exception) {
            connectionStatus = error.message ?: "Could not start Wi-Fi Direct connection"
        }
    }

    @Suppress("MissingPermission")
    private fun disconnectPeer() {
        wifiSessionGeneration++
        wifiSession?.close()
        wifiSession = null
        isMessageChannelConnected = false
        connectionStatus = "Disconnecting…"
        val manager = wifiP2pManager
        val channel = wifiP2pChannel
        if (manager == null || channel == null) {
            connectionStatus = "Disconnected"
            return
        }
        try {
            manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runOnUiThread { connectionStatus = "Disconnected" }
                }
                override fun onFailure(reason: Int) {
                    runOnUiThread {
                        connectionStatus = "Message channel closed; Wi-Fi Direct group could not be removed (code $reason)."
                    }
                }
            })
        } catch (_: SecurityException) {
            connectionStatus = "Message channel closed; permission denied while removing Wi-Fi Direct group."
        }
    }

    private fun clearMessageHistory() {
        connectionStatus = "Clearing local message history…"
        executeDatabaseTask {
            try {
                messageStore?.clearAllMessages()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        chatLines.clear()
                        connectionStatus = "Local message history cleared"
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        connectionStatus = error.message ?: "Could not clear message history"
                    }
                }
            }
        }
    }

    private fun sendMessage() {
        val body = messageDraft.trim()
        if (body.isEmpty()) return
        val targetSession = wifiSession
        val targetGeneration = wifiSessionGeneration
        if (!isMessageChannelConnected || targetSession == null) {
            connectionStatus = "Connect to a peer before sending."
            return
        }
        val envelope = com.freelink.app.data.MessageEnvelope.text(localDeviceId, "direct-peer", body)
        messageDraft = ""
        connectionStatus = "Saving message to outbox…"
        executeDatabaseTask {
            try {
                // Persist before queueing the frame: a fast recipient may ACK immediately.
                // Keep the state QUEUED until a recipient ACK confirms durable inbox storage.
                val stored = messageStore?.insert(
                    envelope,
                    com.freelink.app.data.MessageState.QUEUED,
                    false
                ) ?: false
                if (!stored) throw IllegalStateException("Message could not be saved to the local outbox")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        // Never send a delayed database result through a different peer session.
                        // The durable outbox entry remains queued if the connection changed.
                        chatLines.add("Me: $body")
                        if (
                            wifiSessionGeneration != targetGeneration ||
                            wifiSession !== targetSession ||
                            !isMessageChannelConnected
                        ) {
                            connectionStatus = "Saved to outbox. Connection changed before sending; reconnect to retry."
                            return@runOnUiThread
                        }
                        try {
                            targetSession.send(envelope)
                            connectionStatus = "Message queued; waiting for recipient acknowledgement"
                        } catch (sendError: Exception) {
                            // Keep the durable outbox entry for a later retry instead of losing it.
                            connectionStatus = "Saved to outbox. Not sent yet: ${sendError.message ?: "connection unavailable"}"
                        }
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        messageDraft = body
                        connectionStatus = error.message ?: "Message could not be saved"
                    }
                }
            }
        }
    }

    private fun updateDiscoveryStatus() {
        if (isDiscovering) {
            status = if (nearbyDevices.isEmpty()) {
                "Searching with Bluetooth LE and Wi-Fi Direct. Keep this screen open."
            } else {
                "Found ${nearbyDevices.size} nearby wireless peer(s). Discovery only; not connected yet."
            }
        }
    }

    private fun stopWirelessOperations() {
        try {
            bleScanner?.stopScan(scanCallback)
        } catch (_: SecurityException) {
        }
        try {
            bleAdvertiser?.stopAdvertising(advertiseCallback)
        } catch (_: SecurityException) {
        }
        bleScanner = null
        bleAdvertiser = null

        if (wifiReceiverRegistered) {
            try {
                unregisterReceiver(wifiDirectReceiver)
            } catch (_: IllegalArgumentException) {
            }
            wifiReceiverRegistered = false
        }
    }

    private fun stopDiscovery() {
        stopWirelessOperations()
        isDiscovering = false
        status = "Discovery stopped."
    }

    /**
     * Serializes database work and rejects callbacks submitted after Activity teardown.
     * Tasks accepted before teardown are allowed to drain before the database is closed.
     */
    private fun executeDatabaseTask(task: () -> Unit) {
        if (activityDestroyed) return
        try {
            databaseExecutor.execute {
                // Do not re-check activityDestroyed here: accepted writes must drain.
                task()
            }
        } catch (_: RejectedExecutionException) {
            // A late Bluetooth/Wi-Fi callback may race with Activity destruction.
        }
    }

    override fun onDestroy() {
        activityDestroyed = true
        wifiSessionGeneration++
        stopWirelessOperations()
        wifiSession?.close()
        // Queue database closure behind any operation already running, then reject new work.
        try {
            databaseExecutor.execute { messageStore?.close() }
        } catch (_: RejectedExecutionException) {
            messageStore?.close()
        }
        databaseExecutor.shutdown()
        super.onDestroy()
    }
}

@androidx.compose.runtime.Composable
private fun FreeLinkHome(
    status: String,
    isDiscovering: Boolean,
    devices: List<String>,
    peers: List<Pair<String, String>>,
    connectionStatus: String,
    isMessageChannelConnected: Boolean,
    chatLines: List<String>,
    messageDraft: String,
    onMessageDraftChange: (String) -> Unit,
    onConnectPeer: (String) -> Unit,
    onSendMessage: () -> Unit,
    onClearHistory: () -> Unit,
    onDisconnectPeer: () -> Unit,
    onDiscoveryClick: () -> Unit
) {
    var showClearHistoryConfirmation by androidx.compose.runtime.remember { mutableStateOf(false) }
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF071411)) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("FREElink", color = Color(0xFF64E6C2), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("Connect nearby. Stay connected.", color = Color(0xFFB4C8C0), fontSize = 13.sp)
                }
                Text("● OFFLINE", color = Color(0xFF64E6C2), fontSize = 12.sp)
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("YOUR NETWORK", color = Color(0xFFB4C8C0), fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        if (devices.isEmpty()) "No devices found yet" else "${devices.size} nearby peer(s)",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(status, color = Color(0xFFB4C8C0), fontSize = 13.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("CONNECTION: $connectionStatus", color = Color(0xFF64E6C2), fontSize = 12.sp, modifier = Modifier.weight(1f))
                Button(onClick = onDisconnectPeer, enabled = isMessageChannelConnected) { Text("Disconnect") }
            }
            Button(onClick = onDiscoveryClick, modifier = Modifier.fillMaxWidth()) {
                Text(if (isDiscovering) "Stop discovery" else "Find nearby devices")
            }

            if (peers.isNotEmpty()) {
                Text("CONNECT TO A WI-FI DIRECT PEER", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    peers.take(5).forEach { peer ->
                        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))) {
                            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(peer.second, color = Color.White, modifier = Modifier.weight(1f))
                                Button(onClick = { onConnectPeer(peer.first) }) { Text("Connect") }
                            }
                        }
                    }
                }
            }
            if (devices.isNotEmpty()) {
                Text("NEARBY WIRELESS PEERS", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    devices.take(6).forEach { name ->
                        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))) {
                            Text(name, modifier = Modifier.padding(12.dp), color = Color.White)
                        }
                    }
                }
            }

            Text("MESSAGES", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                chatLines.takeLast(20).forEach { line ->
                    Text(line, color = Color.White, fontSize = 13.sp)
                }
            }
            OutlinedTextField(value = messageDraft, onValueChange = onMessageDraftChange, modifier = Modifier.fillMaxWidth(), label = { Text("Write an offline message") }, maxLines = 3)
            Button(onClick = onSendMessage, modifier = Modifier.fillMaxWidth(), enabled = messageDraft.isNotBlank() && isMessageChannelConnected) { Text("Send message") }
            Button(onClick = { showClearHistoryConfirmation = true }, modifier = Modifier.fillMaxWidth(), enabled = chatLines.isNotEmpty()) { Text("Clear local message history") }
            if (showClearHistoryConfirmation) {
                AlertDialog(
                    onDismissRequest = { showClearHistoryConfirmation = false },
                    title = { Text("Clear message history?") },
                    text = { Text("This permanently deletes all messages stored on this phone, including queued messages. This cannot be undone.") },
                    confirmButton = {
                        Button(onClick = {
                            showClearHistoryConfirmation = false
                            onClearHistory()
                        }) { Text("Delete history") }
                    },
                    dismissButton = {
                        Button(onClick = { showClearHistoryConfirmation = false }) { Text("Cancel") }
                    }
                )
            }
            Text("Experimental direct transport only. Messages are not end-to-end encrypted yet; do not send private information.", color = Color(0xFFFFC46B), fontSize = 11.sp)
            Text(
                "STAGE 3 • DIRECT MESSAGING • VERSION 0.4.0",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color(0xFF6F8980),
                fontSize = 10.sp
            )
        }
    }
}
