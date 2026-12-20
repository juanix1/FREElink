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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    companion object {
        private val FREELINK_SERVICE_UUID =
            ParcelUuid.fromString("8c2e6f10-7a4b-4d91-a5c3-1f0e9b7d6201")
    }

    private var status by mutableStateOf("Ready to discover nearby devices")
    private var isDiscovering by mutableStateOf(false)
    private val nearbyDevices = mutableStateMapOf<String, String>()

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

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (hasRequiredPermissions()) {
                        try {
                            wifiP2pManager?.requestPeers(wifiP2pChannel) { peers ->
                                val found = peers.deviceList
                                runOnUiThread {
                                    found.forEach { device ->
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

    override fun onDestroy() {
        stopWirelessOperations()
        super.onDestroy()
    }
}

@androidx.compose.runtime.Composable
private fun FreeLinkHome(
    status: String,
    isDiscovering: Boolean,
    devices: List<String>,
    onDiscoveryClick: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF071411)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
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

            Button(onClick = onDiscoveryClick, modifier = Modifier.fillMaxWidth()) {
                Text(if (isDiscovering) "Stop discovery" else "Find nearby devices")
            }

            if (devices.isNotEmpty()) {
                Text("NEARBY WIRELESS PEERS", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(devices) { name ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))
                        ) {
                            Text(name, modifier = Modifier.padding(16.dp), color = Color.White)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))
            Text(
                "STAGE 2 • BLUETOOTH + WI-FI DIRECT • VERSION 0.3.0",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color(0xFF6F8980),
                fontSize = 10.sp
            )
        }
    }
}
