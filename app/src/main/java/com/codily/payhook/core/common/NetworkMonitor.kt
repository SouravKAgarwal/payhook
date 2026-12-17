package com.codily.payhook.core.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * Shared connectivity utilities for querying active internet capability and observing
 * network availability changes safely across Activity and Service lifecycles.
 */
object NetworkMonitor {

    fun isNetworkAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            isNetworkAvailable(cm)
        } catch (_: Exception) {
            true
        }
    }

    fun isNetworkAvailable(connectivityManager: ConnectivityManager): Boolean {
        return try {
            val network = connectivityManager.activeNetwork ?: return false
            val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    fun registerInternetCallback(
        context: Context,
        requireValidated: Boolean = false,
        onAvailable: () -> Unit,
        onLost: () -> Unit = {},
    ): Pair<ConnectivityManager, ConnectivityManager.NetworkCallback>? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val builder = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (requireValidated) {
            builder.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onAvailable()
            }

            override fun onLost(network: Network) {
                onLost()
            }
        }
        return try {
            cm.registerNetworkCallback(builder.build(), callback)
            cm to callback
        } catch (_: Exception) {
            null
        }
    }

    fun unregisterCallback(
        connectivityManager: ConnectivityManager?,
        callback: ConnectivityManager.NetworkCallback?,
    ) {
        if ((connectivityManager == null) || (callback == null)) return
        try {
            connectivityManager.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
    }
}
