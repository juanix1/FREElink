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
import android.content.pm.PackageManager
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
        // Shared service identifier: only devices advertising this UUID appear in FREElink discovery.
        private val FREELINK_SERVICE_UUID =
            ParcelUuid.fromString("8c2e6f10-7a4b-4d91-a5c3-1f0e9b7d6201")
    }

    private var status by mutableStateOf("Ready to discover nearby FREElink phones")
    private var isDiscovering by mutableStateOf(false)
    private val nearbyDevices = mutableStateMapOf<String, String>()

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var bleAdvertiser: BluetoothLeAdvertiser? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.all { it } || hasRequiredPermissions()) {
                startDiscovery()
            } else {
                status = "Bluetooth permissions are required to find nearby FREElink phones."
            }
        }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val displayName = try {
                device.name?.takeIf { it.isNotBlank() } ?: "Nearby FREElink phone"
            } catch (_: SecurityException) {
                "Nearby FREElink phone"
            }
            runOnUiThread {
                nearbyDevices[device.address] = displayName
                status = if (nearbyDevices.isEmpty()) {
                    "Searching for FREElink phones…"
                } else {
                    "Found ${nearbyDevices.size} nearby FREElink phone(s)"
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            runOnUiThread {
                status = "Bluetooth scan failed (code $errorCode). Try again."
                isDiscovering = false
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            runOnUiThread {
                if (isDiscovering) status = "Visible to nearby FREElink phones. Searching…"
            }
        }

        override fun onStartFailure(errorCode: Int) {
            runOnUiThread {
                status = "This phone cannot advertise right now (code $errorCode). Scanning may still work."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = manager?.adapter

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
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun hasRequiredPermissions(): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestPermissionsAndDiscover() {
        if (bluetoothAdapter == null) {
            status = "Bluetooth is not available on this phone."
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
            status = "Bluetooth permission is missing. Please allow it and try again."
            return
        }

        val adapter = bluetoothAdapter
        if (adapter == null) {
            status = "Bluetooth is not available on this phone."
            return
        }
        if (!adapter.isEnabled) {
            status = "Please turn on Bluetooth, then tap Find nearby devices again."
            return
        }

        val scanner = adapter.bluetoothLeScanner
        val advertiser = adapter.bluetoothLeAdvertiser
        if (scanner == null) {
            status = "Bluetooth LE scanning is unavailable on this phone."
            return
        }

        stopBluetoothOperations()
        nearbyDevices.clear()
        bleScanner = scanner
        bleAdvertiser = advertiser

        try {
            val filter = ScanFilter.Builder()
                .setServiceUuid(FREELINK_SERVICE_UUID)
                .build()
            val scanSettings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(listOf(filter), scanSettings, scanCallback)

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

            isDiscovering = true
            status = "Searching for nearby FREElink phones… Keep this screen open."
        } catch (securityException: SecurityException) {
            status = "Bluetooth permission was denied. Allow it in Settings and try again."
            isDiscovering = false
        } catch (exception: Exception) {
            status = "Could not start Bluetooth discovery: ${exception.message ?: "unknown error"}"
            isDiscovering = false
        }
    }

    private fun stopBluetoothOperations() {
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
    }

    private fun stopDiscovery() {
        stopBluetoothOperations()
        isDiscovering = false
        status = "Discovery stopped."
    }

    override fun onDestroy() {
        stopBluetoothOperations()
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
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF071411)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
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
                        if (devices.isEmpty()) "No devices found yet" else "${devices.size} nearby device(s)",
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
                Text("NEARBY FREElink PHONES", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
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
                "STAGE 2 • BLUETOOTH DISCOVERY • VERSION 0.2.0",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color(0xFF6F8980),
                fontSize = 10.sp
            )
        }
    }
}
