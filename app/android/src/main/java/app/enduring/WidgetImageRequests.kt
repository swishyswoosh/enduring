package app.enduring

import android.os.Bundle
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class WidgetImageKey(val revision: Long?, val url: String?, val maxDimension: Int)

/** Widget size variants can reuse a matching image request within the same Glance session. */
internal class WidgetImageRequests<T : Any>(private val scope: CoroutineScope) {
    private data class Request<T>(
        val key: WidgetImageKey,
        val appWidgetOptions: Bundle,
        val result: Deferred<T?>,
        val hasImage: AtomicBoolean,
    )

    private val lock = Mutex()
    private var latest: Request<T>? = null

    suspend fun load(key: WidgetImageKey, appWidgetOptions: Bundle, load: suspend () -> T?): T? {
        val result = lock.withLock {
            currentCoroutineContext().ensureActive()
            val previous = latest
            if (previous?.key == key && (previous.appWidgetOptions === appWidgetOptions || previous.hasImage.get())) {
                previous.result
            } else {
                previous?.result?.cancel()
                val hasImage = AtomicBoolean(false)
                val pending = scope.async(start = CoroutineStart.LAZY) {
                    load().also { hasImage.set(it != null) }
                }
                latest = Request(key, appWidgetOptions, pending, hasImage)
                pending
            }
        }
        return result.await()
    }
}

internal suspend fun <T> loadWidgetPicture(
    afterReconnect: Boolean,
    isConnected: () -> Boolean,
    load: suspend () -> T?,
    scheduleRetry: () -> Unit,
    monitorInternet: suspend ((Boolean) -> Unit) -> Unit = {},
): T? = coroutineScope {
    if (afterReconnect) return@coroutineScope load()

    val interrupted = AtomicBoolean(!isConnected())
    val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
        monitorInternet { connected -> if (!connected) interrupted.set(true) }
    }
    val image = try {
        load()
    } finally {
        monitor.cancelAndJoin()
    }
    if (image == null && (interrupted.get() || !isConnected())) scheduleRetry()
    image
}
