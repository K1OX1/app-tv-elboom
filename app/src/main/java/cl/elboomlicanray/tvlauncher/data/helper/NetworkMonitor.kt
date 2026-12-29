package cl.elboomlicanray.tvlauncher.data.helper

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

enum class NetworkType {
    WIFI,
    ETHERNET,
    DISCONNECTED
}

data class NetworkStatus(
    val type: NetworkType = NetworkType.DISCONNECTED,
    val transportType: NetworkType = NetworkType.DISCONNECTED,
    val isConnected: Boolean = false,
    val hasValidatedInternet: Boolean = false
)

object NetworkMonitor {

    @Volatile
    var currentStatusSnapshot: NetworkStatus = NetworkStatus()
        private set

    fun readCurrentStatus(context: Context): NetworkStatus {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkStatus(NetworkType.DISCONNECTED, NetworkType.DISCONNECTED, isConnected = false, hasValidatedInternet = false)
        val activeNetwork = cm.activeNetwork
            ?: return NetworkStatus(NetworkType.DISCONNECTED, NetworkType.DISCONNECTED, isConnected = false, hasValidatedInternet = false)
        val caps = cm.getNetworkCapabilities(activeNetwork)
            ?: return NetworkStatus(NetworkType.DISCONNECTED, NetworkType.DISCONNECTED, isConnected = false, hasValidatedInternet = false)

        val hasInternetCap = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

        val transport = when {
            isEthernet -> NetworkType.ETHERNET
            isWifi -> NetworkType.WIFI
            hasInternetCap -> NetworkType.WIFI
            else -> NetworkType.DISCONNECTED
        }

        val status = when {
            !hasInternetCap || transport == NetworkType.DISCONNECTED ->
                NetworkStatus(NetworkType.DISCONNECTED, NetworkType.DISCONNECTED, isConnected = false, hasValidatedInternet = false)
            else ->
                NetworkStatus(
                    type = transport,
                    transportType = transport,
                    isConnected = true,
                    hasValidatedInternet = isValidated
                )
        }
        currentStatusSnapshot = status
        return status
    }

    fun observeNetwork(context: Context): Flow<NetworkStatus> = callbackFlow {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            val offline = NetworkStatus(NetworkType.DISCONNECTED, NetworkType.DISCONNECTED, false, false)
            currentStatusSnapshot = offline
            trySend(offline)
            close()
            return@callbackFlow
        }

        trySend(readCurrentStatus(appContext))

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(readCurrentStatus(appContext))
            }

            override fun onLost(network: Network) {
                trySend(readCurrentStatus(appContext))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(readCurrentStatus(appContext))
            }
        }

        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: Exception) {
            try {
                val request = NetworkRequest.Builder().build()
                cm.registerNetworkCallback(request, callback)
            } catch (_: Exception) {}
        }

        awaitClose {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {}
        }
    }.distinctUntilChanged()
}
