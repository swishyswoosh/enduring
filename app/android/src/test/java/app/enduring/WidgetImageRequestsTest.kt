package app.enduring

import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class WidgetImageRequestsTest {
    @Test fun sizeVariantsShareOneRequestEvenIfAWaiterLeavesTheComposition() = runBlocking {
        val requests = WidgetImageRequests<String>(this)
        val key = WidgetImageKey(1L, "https://example.org/photo.jpg", 720)
        val appWidgetOptions = Bundle()
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<String>()
        var loads = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(key, appWidgetOptions) {
                loads++
                started.complete(Unit)
                response.await()
            }
        }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(key, appWidgetOptions) {
                loads++
                response.await()
            }
        }
        first.cancelAndJoin()
        response.complete("one bitmap")
        assertEquals("one bitmap", second.await())
        assertEquals("one bitmap", requests.load(key, appWidgetOptions) { "unexpected second bitmap" })
        assertEquals(1, loads)
        assertEquals("new revision", requests.load(key.copy(revision = 2L), appWidgetOptions) { "new revision" })
    }

    @Test fun aNewLauncherSizeCanRetryAnUnavailableImageAtTheSameDecodeLimit() = runBlocking {
        val requests = WidgetImageRequests<String>(this)
        val key = WidgetImageKey(1L, "https://example.org/photo.jpg", 720)
        val narrow = Bundle()
        val wide = Bundle()

        assertNull(requests.load(key, narrow) { null })
        assertNull(requests.load(key, narrow) { error("same launcher pass must share the failure") })
        assertEquals("recovered", requests.load(key, wide) { "recovered" })
        assertEquals("recovered", requests.load(key, Bundle()) { error("resize must reuse the loaded image") })
    }
}
