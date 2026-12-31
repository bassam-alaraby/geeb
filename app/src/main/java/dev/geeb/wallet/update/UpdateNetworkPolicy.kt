package dev.geeb.wallet.update

import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Represents a single unmetered Wi-Fi network snapshot.
 * When [connectionOpener] is provided (on Android via `Network.openConnection`),
 * all HTTP requests and redirects stay strictly bound to that Wi-Fi network
 * and cannot silently fall back to mobile data.
 */
class WifiNetworkSession(
    val id: String,
    val isValid: () -> Boolean = { true },
    val connectionOpener: ((URL) -> HttpsURLConnection)? = null,
) {
    fun openHttpsConnection(url: URL): HttpsURLConnection {
        val opener = connectionOpener
        return if (opener != null) {
            opener(url)
        } else {
            url.openConnection() as HttpsURLConnection
        }
    }
}

fun interface WifiLossSubscription {
    fun close()
}

interface UnmeteredWifiMonitor {
    fun currentWifiSession(): WifiNetworkSession?
    fun observeWifiLoss(session: WifiNetworkSession, onLost: () -> Unit): WifiLossSubscription
}

/**
 * Thread-safe cancellation handle that immediately disconnects an active HTTP stream
 * when Wi-Fi is lost or background updates are disabled mid-transfer.
 */
class DownloadAbortSignal {
    private val lock = Any()
    @Volatile
    var isAborted: Boolean = false
        private set
    private var activeClosable: (() -> Unit)? = null

    fun registerClosable(close: () -> Unit) {
        val closeImmediately: Boolean
        synchronized(lock) {
            if (isAborted) {
                closeImmediately = true
            } else {
                activeClosable = close
                closeImmediately = false
            }
        }
        if (closeImmediately) {
            runCatching { close() }
        }
    }

    fun clearClosable() {
        synchronized(lock) {
            activeClosable = null
        }
    }

    fun abort() {
        val toClose: (() -> Unit)?
        synchronized(lock) {
            isAborted = true
            toClose = activeClosable
            activeClosable = null
        }
        if (toClose != null) {
            runCatching { toClose() }
        }
    }
}
