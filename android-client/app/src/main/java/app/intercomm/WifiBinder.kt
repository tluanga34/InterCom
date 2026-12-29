package app.intercomm

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Sends all of the app's traffic, including WebRTC, over Wi-Fi. Without this Android may
 * use mobile data, because the crew router has no internet.
 */
class WifiBinder(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val current = MutableStateFlow<Network?>(null)
    val network: StateFlow<Network?> = current

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            manager.bindProcessToNetwork(network)
            current.value = network
        }

        override fun onLost(network: Network) {
            // Stay bound to the lost network so nothing falls back to mobile data.
            if (current.value == network) current.value = null
        }
    }

    fun start() {
        users++
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        manager.requestNetwork(request, callback)
    }

    fun stop() {
        manager.unregisterNetworkCallback(callback)
        // The screens and a call each hold one of these. Closing the screens must not unbind the call.
        if (--users == 0) manager.bindProcessToNetwork(null)
        current.value = null
    }

    private companion object {
        var users = 0 // Main thread only.
    }
}
