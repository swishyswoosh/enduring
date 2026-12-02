package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal fun validatedInternet(context: Context): Flow<Boolean> {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return flowOf(false)
    return callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(Unit)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(Unit)
            }

            override fun onLost(network: Network) {
                trySend(Unit)
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        trySend(Unit)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.conflate().map {
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T : Any> loadReaderImage(
    internet: Flow<Boolean>,
    resumed: Flow<Boolean>,
    load: suspend () -> T?,
    show: (T?) -> Unit,
) {
    var attempted = false
    // A fresh subscription reads the default network again after backgrounding.
    resumed.distinctUntilChanged()
        .flatMapLatest { if (it) internet else flowOf(false) }
        .distinctUntilChanged()
        .conflate()
        .firstOrNull { canRetry ->
            val isRetry = attempted
            if (isRetry && !canRetry) return@firstOrNull false
            attempted = true
            val image = load()
            show(image)
            image != null || isRetry
        }
}
