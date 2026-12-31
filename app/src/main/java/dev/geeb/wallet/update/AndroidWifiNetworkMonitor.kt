package dev.geeb.wallet.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

/**
 * Monitors the active unmetered Wi-Fi network and binds HTTP connections directly to that
 * [Network] so automatic downloads cannot silently fall back to mobile data.
 */
class AndroidWifiNetworkMonitor(context: Context) : UnmeteredWifiMonitor {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val activeNetworks = HashMap<String, Network>()
    private val mapLock = Any()

    override fun currentWifiSession(): WifiNetworkSession? {
        val network = connectivityManager.activeNetwork ?: return null
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return null
        if (!isUnmeteredWifi(capabilities)) return null

        val sessionId = network.toString()
        synchronized(mapLock) {
            activeNetworks[sessionId] = network
        }
        return WifiNetworkSession(
            id = sessionId,
            isValid = {
                val current = connectivityManager.getNetworkCapabilities(network)
                current != null && isUnmeteredWifi(current)
            },
            connectionOpener = { url ->
                val current = connectivityManager.getNetworkCapabilities(network)
                if (current == null || !isUnmeteredWifi(current)) {
                    throw IOException("Unmetered Wi-Fi network is no longer available")
                }
                val connection = network.openConnection(url)
                connection as? HttpsURLConnection
                    ?: throw IOException("Expected HTTPS connection on Wi-Fi network")
            },
        )
    }

    override fun observeWifiLoss(
        session: WifiNetworkSession,
        onLost: () -> Unit,
    ): WifiLossSubscription {
        val boundNetwork = synchronized(mapLock) { activeNetworks[session.id] }
            ?: run {
                onLost()
                return WifiLossSubscription {}
            }

        val triggered = AtomicBoolean(false)
        fun notifyLost() {
            if (triggered.compareAndSet(false, true)) {
                onLost()
            }
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == boundNetwork) {
                    notifyLost()
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (network == boundNetwork && !isUnmeteredWifi(networkCapabilities)) {
                    notifyLost()
                }
            }

            override fun onUnavailable() {
                notifyLost()
            }
        }

        try {
            connectivityManager.registerNetworkCallback(request, callback)
        } catch (_: RuntimeException) {
            notifyLost()
            return WifiLossSubscription {}
        }

        if (!session.isValid()) {
            notifyLost()
        }

        return WifiLossSubscription {
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
            synchronized(mapLock) {
                activeNetworks.remove(session.id)
            }
        }
    }

    private fun isUnmeteredWifi(capabilities: NetworkCapabilities): Boolean =
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}
