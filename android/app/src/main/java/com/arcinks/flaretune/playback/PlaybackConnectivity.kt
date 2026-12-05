package com.arcinks.flaretune.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Observe the active route. A self-hosted instance can be reachable on an unvalidated LAN. */
internal class PlaybackConnectivity(context: Context, onChange: () -> Unit) : AutoCloseable {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private val publish = Runnable { if (!closed) onChange() }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = postChange()
        override fun onLost(network: Network) = postChange()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = postChange()
    }
    private val registered = try {
        if (manager == null) false else {
            if (Build.VERSION.SDK_INT >= 24) manager.registerDefaultNetworkCallback(callback)
            else manager.registerNetworkCallback(NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
            true
        }
    } catch (_: SecurityException) { false }

    val isAvailable: Boolean get() {
        if (!registered || manager == null) return true
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun postChange() {
        handler.removeCallbacks(publish)
        handler.post(publish)
    }

    override fun close() {
        closed = true
        handler.removeCallbacks(publish)
        if (registered) manager?.unregisterNetworkCallback(callback)
    }
}
