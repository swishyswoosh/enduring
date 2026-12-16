package app.enduring

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExcerptImageTest {
    @Test fun reconnectingRetriesTheFailedImageOnce() = runBlocking {
        val internet = MutableStateFlow(false)
        val resumed = MutableStateFlow(true)
        val results = Channel<String?>(Channel.UNLIMITED)
        var attempts = 0
        val imageLoad = launch {
            loadExcerptImage(internet, resumed, load = {
                if (++attempts == 1) null else "image"
            }, show = { results.trySend(it).getOrThrow() })
        }
        try {
            assertNull(withTimeout(1000) { results.receive() })
            internet.value = true
            assertEquals("image", withTimeout(1000) { results.receive() })
            withTimeout(1000) { imageLoad.join() }
            assertEquals(2, attempts)
        } finally {
            imageLoad.cancelAndJoin()
        }
    }

    @Test fun reconnectingInTheBackgroundRetriesOnResume() = runBlocking {
        var connected = false
        val internet = flow {
            emit(connected)
            awaitCancellation()
        }
        val resumed = MutableStateFlow(true)
        val results = Channel<Int>(Channel.UNLIMITED)
        var attempts = 0
        val imageLoad = launch {
            loadExcerptImage(internet, resumed, load = {
                if (++attempts == 1) null else "image"
            }, show = { results.trySend(attempts).getOrThrow() })
        }
        try {
            assertEquals(1, withTimeout(1000) { results.receive() })
            resumed.value = false
            connected = true
            assertNull(withTimeoutOrNull(100) { results.receive() })
            resumed.value = true
            assertEquals(2, withTimeout(1000) { results.receive() })
            withTimeout(1000) { imageLoad.join() }
        } finally {
            imageLoad.cancelAndJoin()
        }
    }

    @Test fun reconnectionDuringTheInitialLoadCanStillRecoverAfterItFails() = runBlocking {
        val internet = MutableStateFlow(false)
        val resumed = MutableStateFlow(true)
        val started = CompletableDeferred<Unit>()
        val finishInitial = CompletableDeferred<Unit>()
        val results = Channel<String?>(Channel.UNLIMITED)
        var attempts = 0
        val imageLoad = launch {
            loadExcerptImage(internet, resumed, load = {
                if (++attempts == 1) {
                    started.complete(Unit)
                    finishInitial.await()
                    null
                } else "image"
            }, show = { results.trySend(it).getOrThrow() })
        }
        try {
            withTimeout(1000) { started.await() }
            internet.value = true
            finishInitial.complete(Unit)
            assertNull(withTimeout(1000) { results.receive() })
            assertEquals("image", withTimeout(1000) { results.receive() })
            withTimeout(1000) { imageLoad.join() }
            assertEquals(2, attempts)
        } finally {
            imageLoad.cancelAndJoin()
        }
    }

    @Test fun stopsAfterOneRetryEvenIfTheImageStillFails() = runBlocking {
        val internet = MutableStateFlow(false)
        val resumed = MutableStateFlow(true)
        val results = Channel<Int>(Channel.UNLIMITED)
        var attempts = 0
        val imageLoad = launch {
            loadExcerptImage<String>(internet, resumed, load = {
                attempts++
                null
            }, show = { results.trySend(attempts).getOrThrow() })
        }
        try {
            assertEquals(1, withTimeout(1000) { results.receive() })
            internet.value = true
            assertEquals(2, withTimeout(1000) { results.receive() })
            withTimeout(1000) { imageLoad.join() }
            assertEquals(2, attempts)
        } finally {
            imageLoad.cancelAndJoin()
        }
    }
}
