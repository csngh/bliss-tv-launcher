package com.example.projectorlauncher

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The three looks of a home screen status button: switched off, switched on but unused, and in use. */
enum class LinkState { Off, On, Connected }

class LinkStates(val wifi: LinkState, val bluetooth: LinkState, val cast: LinkState) {
    companion object { val Unknown = LinkStates(LinkState.Off, LinkState.Off, LinkState.Off) }
}

/** Whether Bluetooth connections can be read. From Android 12 this needs the Nearby devices permission. */
fun hasBluetoothAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/**
 * Reads the Wi-Fi, Bluetooth and Cast state. Cast is "on" while Wi-Fi is connected, because that is when a phone or laptop
 * can reach the projector, and "connected" while Android reports a wireless display. Receiver apps that do not register
 * one cannot be seen from outside, so for those the button stays "on".
 */
private fun readLinks(context: Context): LinkStates {
    val wifiOn = runCatching { context.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)
    val wifiConnected = wifiOn && runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm?.allNetworks?.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } == true
    }.getOrDefault(false)
    val wifi = if (!wifiOn) LinkState.Off else if (wifiConnected) LinkState.Connected else LinkState.On

    val adapter = runCatching {
        @Suppress("DEPRECATION")
        context.getSystemService(BluetoothManager::class.java)?.adapter ?: BluetoothAdapter.getDefaultAdapter()
    }.getOrNull()
    val btOn = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    val btConnected = btOn && hasBluetoothAccess(context) && runCatching {
        // Headset, audio, input device (remotes and keyboards) and low energy accessories.
        intArrayOf(1, 2, 4, 7).any { adapter?.getProfileConnectionState(it) == android.bluetooth.BluetoothProfile.STATE_CONNECTED }
    }.getOrDefault(false)
    val bluetooth = if (!btOn) LinkState.Off else if (btConnected) LinkState.Connected else LinkState.On

    val casting = runCatching {
        context.getSystemService(DisplayManager::class.java)?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.isNotEmpty() == true
    }.getOrDefault(false)
    val cast = if (!wifiConnected) LinkState.Off else if (casting) LinkState.Connected else LinkState.On
    return LinkStates(wifi, bluetooth, cast)
}

/** Live state for the home screen buttons. Changes arrive as broadcasts; a slow check covers the ones that do not. */
@Composable
fun rememberLinkStates(): LinkStates {
    val context = LocalContext.current.applicationContext
    var states by remember { mutableStateOf(LinkStates.Unknown) }
    var tick by remember { mutableStateOf(0) }
    val resumed = rememberIsResumed()
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { tick++ }
        }
        @Suppress("DEPRECATION")
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    LaunchedEffect(resumed, tick) {
        if (!resumed) return@LaunchedEffect
        states = withContext(Dispatchers.IO) { readLinks(context) }
        while (true) {
            delay(5_000)
            states = withContext(Dispatchers.IO) { readLinks(context) }
        }
    }
    return states
}
