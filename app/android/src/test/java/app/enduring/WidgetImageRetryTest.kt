package app.enduring

import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetImageRetryTest {
    @Test fun anOfflineFailureSchedulesRecoveryAfterTheInitialRenderCompletes() = runBlocking {
        var connected = false
        var redrawsQueued = 0
        val initial = loadWidgetPicture(
            afterReconnect = false,
            isConnected = { connected },
            load = { null as String? },
            scheduleRetry = { redrawsQueued++ },
        )
        assertNull(initial)
        assertEquals(1, redrawsQueued)

        connected = true
        val recovered = loadWidgetPicture(
            afterReconnect = true,
            isConnected = { connected },
            load = { "same day's image" },
            scheduleRetry = { redrawsQueued++ },
        )
        assertEquals("same day's image", recovered)
        assertEquals(1, redrawsQueued)
    }

    @Test fun reconnectDuringAnOfflineLoadStillQueuesRecovery() = runBlocking {
        var connected = false
        var redrawsQueued = 0
        loadWidgetPicture<String>(false, { connected }, load = {
            connected = true
            null
        }, scheduleRetry = { redrawsQueued++ })
        assertEquals(1, redrawsQueued)
    }

    @Test fun disconnectAndReconnectDuringAnOnlineLoadQueuesRecovery() = runBlocking {
        val observer = CompletableDeferred<(Boolean) -> Unit>()
        var redrawsQueued = 0
        loadWidgetPicture<String>(
            afterReconnect = false,
            isConnected = { true },
            load = {
                val report = withTimeoutOrNull(1000L) { observer.await() }
                report?.invoke(false)
                report?.invoke(true)
                null
            },
            scheduleRetry = { redrawsQueued++ },
            monitorInternet = { report ->
                observer.complete(report)
                awaitCancellation()
            },
        )
        assertEquals(1, redrawsQueued)
    }

    @Test fun aFailedRecoveryRenderDoesNotScheduleItselfAgain() = runBlocking {
        var redrawsQueued = 0
        loadWidgetPicture<String>(
            true, { false }, load = { null }, scheduleRetry = { redrawsQueued++ },
            monitorInternet = { error("a reconnect render must not open a monitor") },
        )
        assertEquals(0, redrawsQueued)
    }

    @Test fun finishingRecoveryAllowsANewOfflineRenderToQueueWork() = runBlocking {
        val state = mutablePreferencesOf(WidgetRevision to 1L, WidgetRetryRender to true)
        var redrawsQueued = 0
        val first = loadWidgetPicture(
            afterReconnect = state[WidgetRetryRender] == true,
            isConnected = { true },
            load = { "network response without a cached copy" },
            scheduleRetry = { redrawsQueued++ },
        )
        assertTrue(state.finishWidgetImageRetry(1L))
        assertNull(state[WidgetRetryRender])
        assertEquals("network response without a cached copy", first)

        val resized = loadWidgetPicture<String>(
            afterReconnect = state[WidgetRetryRender] == true,
            isConnected = { false },
            load = { null },
            scheduleRetry = { redrawsQueued++ },
        )
        assertNull(resized)
        assertEquals(1, redrawsQueued)
    }

    @Test fun aLateRecoveryCannotClearTheMarkerForANewerRevision() {
        val state = mutablePreferencesOf(WidgetRevision to 2L, WidgetRetryRender to true)
        assertFalse(state.finishWidgetImageRetry(1L))
        assertEquals(true, state[WidgetRetryRender])
        assertTrue(state.finishWidgetImageRetry(2L))
        assertFalse(state.finishWidgetImageRetry(2L))
    }

    @Test fun anOfflineCacheHitAndAnOnlineFailureDoNotQueueWork() = runBlocking {
        var redrawsQueued = 0
        val cached = loadWidgetPicture(false, { false }, load = { "cached" }, scheduleRetry = { redrawsQueued++ })
        val failed = loadWidgetPicture<String>(false, { true }, load = { null }, scheduleRetry = { redrawsQueued++ })
        assertEquals("cached", cached)
        assertNull(failed)
        assertEquals(0, redrawsQueued)
    }

    @Test fun leavingTheCompositionCancelsAnInProgressLoadWithoutSchedulingWork() = runBlocking {
        val loadStarted = CompletableDeferred<Unit>()
        var redrawsQueued = 0
        val render = launch {
            loadWidgetPicture<String>(false, { false }, load = {
                loadStarted.complete(Unit)
                awaitCancellation()
            }, scheduleRetry = { redrawsQueued++ })
        }
        loadStarted.await()
        render.cancelAndJoin()
        assertEquals(0, redrawsQueued)
    }
}
