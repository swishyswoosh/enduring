package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf

internal fun hasValidatedInternet(context: Context): Boolean =
    context.getSystemService(ConnectivityManager::class.java)?.hasValidatedInternet() == true

private fun ConnectivityManager.hasValidatedInternet(): Boolean =
    getNetworkCapabilities(activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

internal fun validatedInternet(context: Context): Flow<Boolean> =
    validatedInternetEvents(context) {}

internal suspend fun monitorValidatedInternet(context: Context, onChange: (Boolean) -> Unit) {
    validatedInternetEvents(context, onChange).collect {}
}

private fun validatedInternetEvents(context: Context, onChange: (Boolean) -> Unit): Flow<Boolean> {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return flowOf(false)
    return callbackFlow {
        fun publish(connected: Boolean) {
            onChange(connected)
            trySend(connected)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var defaultNetwork: Network? = null

            override fun onAvailable(network: Network) {
                defaultNetwork = network
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (network == defaultNetwork) {
                    publish(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                }
            }

            override fun onLost(network: Network) {
                if (network == defaultNetwork) {
                    defaultNetwork = null
                    publish(false)
                }
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            publish(manager.hasValidatedInternet())
            close()
            return@callbackFlow
        }
        publish(manager.hasValidatedInternet())
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.conflate()
}
