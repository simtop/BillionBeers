package com.simtop.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.simtop.core.core.NetworkStatus
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal class AndroidNetworkStatus(context: Context) : NetworkStatus {
  private val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))

  override fun online(): Flow<Boolean> = callbackFlow {
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
          trySend(capabilities.validated())
        }

        override fun onLost(network: Network) {
          trySend(false)
        }
      }
    manager.registerDefaultNetworkCallback(callback)
    trySend(manager.getNetworkCapabilities(manager.activeNetwork).validated())
    awaitClose { manager.unregisterNetworkCallback(callback) }
  }
    .distinctUntilChanged()

  private fun NetworkCapabilities?.validated(): Boolean =
    this != null &&
      hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
