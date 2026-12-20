package io.awgroute

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import io.awgroute.domain.TunnelRecovery

/** Network, power and service callbacks share the main looper. */
internal class RecoveryMonitor(private val context: Context, private val policy: TunnelRecovery) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    fun hasNetwork(): Boolean = connectivity.activeNetwork != null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var current: Network? = null
        private var usable = false
        private var blocked = false
        private var validated = false

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
            if (network != current) blocked = false
            current = network
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            usable = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
            publish(network)
        }

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
            if (network != current) return
            this.blocked = blocked
            publish(network)
        }

        override fun onLost(network: Network) {
            if (network != current) return
            current = null
            policy.networkLost(network.networkHandle)
        }

        private fun publish(network: Network) {
            policy.networkChanged(network.networkHandle, usable && !blocked, validated)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updatePower()
    }

    private fun updatePower() {
        policy.powerChanged(power.isInteractive, power.isDeviceIdleMode, SystemClock.elapsedRealtime())
    }

    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        updatePower()
        connectivity.registerDefaultNetworkCallback(networkCallback, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        connectivity.unregisterNetworkCallback(networkCallback)
        context.unregisterReceiver(receiver)
    }
}
