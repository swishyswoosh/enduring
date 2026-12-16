package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class InitialCalendarTest {
    private val mindfulnessUrl =
        "https://raw.githubusercontent.com/swishyswoosh/enduring/main/data/calendars/Mindfulness/Mindfulness.json"

    @Test fun firstLaunchSeedsTheBundledCalendarEvenWhenTheNetworkStalls() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectTestWifi(context)
        val stalledRequest = StalledRequest()
        val client = stalledRequest.client { it.testResponse(503, "Unavailable").build() }
        withTestExcerptStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            val launch = async { repo.seedBundledCalendarIfEmpty() }
            try {
                withTimeout(3_000) {
                    // Check the local copy when startup returns or the test client intercepts a request.
                    kotlinx.coroutines.selects.select<Unit> {
                        launch.onAwait { }
                        stalledRequest.started.onAwait { }
                    }
                }
                assertNotNull(repo.forDate(BUNDLED_CALENDAR_ID, 2, 29))
                launch.await()
                val refresh = async { runCatching { repo.refreshInitialCalendar() } }
                withTimeout(3_000) { stalledRequest.started.await() }
                withTimeout(3_000) { repo.seedBundledCalendarIfEmpty() }
                assertNotNull(repo.forDate(BUNDLED_CALENDAR_ID, 2, 29))
                stalledRequest.release()
                assertTrue(refresh.await().exceptionOrNull() is CalendarInputException)
            } finally {
                stalledRequest.release()
            }
        }
    }

    @Test fun firstLaunchDownloadsTheSelectedCalendarFromItsSavedUrl() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectTestWifi(context)
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.toString()
            request.testResponse(
                200, "OK", """{"version":2,"entries":[{"month":1,"day":1,"excerpt":"From the public feed."}]}""",
            ).header("ETag", "\"current\"").build()
        }.build()
        withTestExcerptStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.seedBundledCalendarIfEmpty()
            val selectedId = EnduringPreferences(context).selectedCalendarId
            assertTrue(requests.isEmpty())
            assertNotNull(repo.forDate(selectedId, 2, 29))
            assertTrue(CalendarRefreshJob.initialPending(context))

            repo.refreshInitialCalendar()
            assertEquals(listOf(mindfulnessUrl), requests)
            assertEquals(SavedCalendar(selectedId, "Mindfulness", mindfulnessUrl, ""), repo.firstCalendar())
            assertEquals("From the public feed.", repo.forDate(selectedId, 1, 1)?.body)
            assertEquals("\"current\"", store.calendars().feedState(selectedId)?.validators?.etag)
            assertNull(repo.forDate(selectedId, 2, 29))

            CalendarRepository(context, store, client).seedBundledCalendarIfEmpty()
            assertEquals(listOf(mindfulnessUrl), requests)
        }
    }

    @Test fun firstLaunchOfflineSeedsAnEditableAndRemovableSavedCalendar() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        val client = OkHttpClient.Builder().addInterceptor { error("An offline launch cannot request a feed.") }.build()
        withTestExcerptStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.seedBundledCalendarIfEmpty()
            val selectedId = EnduringPreferences(context).selectedCalendarId
            assertEquals(SavedCalendar(selectedId, "Mindfulness", mindfulnessUrl), repo.firstCalendar())
            assertNotNull(repo.forDate(selectedId, 2, 29))
            assertEquals(listOf(selectedId), store.calendars().remoteIds())
            assertNotNull(store.calendars().feedState(selectedId)?.version)

            repo.updateCalendar(selectedId, "My Mindfulness", mindfulnessUrl)
            val reopened = CalendarRepository(context, store, client)
            reopened.seedBundledCalendarIfEmpty()
            assertEquals("My Mindfulness", reopened.calendar(selectedId)?.name)

            val other = SavedCalendar("other", "Another calendar", "https://example.org/calendar.json")
            store.calendars().insertCalendar(other)
            assertTrue(reopened.selectCalendar(other.id))
            reopened.deleteCalendar(selectedId)
            CalendarRepository(context, store, client).seedBundledCalendarIfEmpty()
            assertNull(reopened.calendar(selectedId))
            assertNull(reopened.forDate(selectedId, 2, 29))
            assertEquals(other, reopened.firstCalendar())
        }
    }

    @Test fun scheduledFirstRefreshDoesNotDownloadAnEditedCalendarUrl() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectTestWifi(context)
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            assertEquals(mindfulnessUrl, chain.request().url.toString())
            chain.request().testResponse(503, "Unavailable").build()
        }.build()
        withTestExcerptStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.seedBundledCalendarIfEmpty()
            val selectedId = EnduringPreferences(context).selectedCalendarId
            val editedUrl = "https://example.org/another.json"
            val saved = checkNotNull(repo.calendar(selectedId))
            store.calendars().updateCalendar(saved.copy(url = editedUrl))
            repo.refreshInitialCalendar()
            assertEquals(0, requests)
            assertEquals(editedUrl, repo.calendar(selectedId)?.url)
            assertNotNull(repo.forDate(selectedId, 2, 29))
        }
    }

    @Test fun canRenameMindfulnessWhileItsFirstRefreshIsStalled() = runBlocking {
        withStalledInitialRefresh { repo, _, finish ->
            val renamed = withTimeout(3_000) {
                repo.updateCalendar(BUNDLED_CALENDAR_ID, "My Mindfulness", mindfulnessUrl)
            }
            assertEquals("My Mindfulness", renamed.name)
            finish()
            assertEquals("My Mindfulness", repo.calendar(BUNDLED_CALENDAR_ID)?.name)
            assertEquals("From the initial refresh.", repo.forDate(BUNDLED_CALENDAR_ID, 1, 1)?.body)
        }
    }

    @Test fun editingTheUrlDiscardsAnInFlightFirstRefresh() = runBlocking {
        withStalledInitialRefresh { repo, store, finish ->
            val replacement = withTimeout(3_000) {
                repo.updateCalendar(BUNDLED_CALENDAR_ID, "Replacement", "https://example.org/calendar.json")
            }
            finish()
            assertEquals(replacement, repo.calendar(BUNDLED_CALENDAR_ID))
            assertEquals("From the replacement URL.", repo.forDate(BUNDLED_CALENDAR_ID, 1, 1)?.body)
            assertEquals(2L, store.calendars().feedState(BUNDLED_CALENDAR_ID)?.version)
        }
    }

    @Test fun removingMindfulnessDiscardsAnInFlightFirstRefresh() = runBlocking {
        withStalledInitialRefresh { repo, store, finish ->
            store.calendars().insertCalendar(SavedCalendar("other", "Another calendar", null))
            assertTrue(repo.selectCalendar("other"))
            withTimeout(3_000) { repo.deleteCalendar(BUNDLED_CALENDAR_ID) }
            finish()
            assertNull(repo.calendar(BUNDLED_CALENDAR_ID))
            assertNull(repo.forDate(BUNDLED_CALENDAR_ID, 1, 1))
        }
    }

    @Test fun upgradingKeepsThePreviouslyDownloadedMindfulnessEntries() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        withTestExcerptStore(context) { store ->
            val dao = store.calendars()
            dao.insertCalendar(SavedCalendar(BUNDLED_CALENDAR_ID, "Mindfulness", null))
            dao.insertExcerpts(listOf(StoredExcerpt(
                calendarId = BUNDLED_CALENDAR_ID, month = 4, day = 2, body = "Previously downloaded.",
                citation = null, imageUrl = null,
            )))
            dao.saveFeedState(CalendarFeedState(BUNDLED_CALENDAR_ID, 2, null))
        }
        context.openOrCreateDatabase("calendars.db", Context.MODE_PRIVATE, null).use { it.version = 6 }

        withTestExcerptStore(context) { store ->
            val dao = store.calendars()
            assertEquals(mindfulnessUrl, dao.calendar(BUNDLED_CALENDAR_ID)?.url)
            assertEquals("Previously downloaded.", dao.forDate(BUNDLED_CALENDAR_ID, 4, 2)?.body)
            assertEquals(2L, dao.feedState(BUNDLED_CALENDAR_ID)?.version)
            assertEquals(listOf(BUNDLED_CALENDAR_ID), dao.remoteIds())
        }
    }

    private fun installBundledAsset(context: Context) {
        val assetArchive = File(context.cacheDir, "calendar-test-assets.zip")
        ZipOutputStream(assetArchive.outputStream()).use { archive ->
            archive.putNextEntry(ZipEntry("assets/default-calendar.json"))
            File("src/main/assets/default-calendar.json").inputStream().use { it.copyTo(archive) }
            archive.closeEntry()
        }
        ReflectionHelpers.callInstanceMethod<Int>(
            context.assets, "addAssetPath",
            ReflectionHelpers.ClassParameter.from(String::class.java, assetArchive.absolutePath),
        )
    }

    private suspend fun withStalledInitialRefresh(
        test: suspend (CalendarRepository, ExcerptStore, finishRefresh: suspend () -> Unit) -> Unit,
    ) {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectTestWifi(context)
        val stalledRequest = StalledRequest()
        val client = stalledRequest.client(shouldStall = { it.url.toString() == mindfulnessUrl }) { request ->
            val initial = request.url.toString() == mindfulnessUrl
            val version = if (initial) 3 else 2
            val excerpt = if (initial) "From the initial refresh." else "From the replacement URL."
            request.testResponse(
                200, "OK", """{"version":$version,"entries":[{"month":1,"day":1,"excerpt":"$excerpt"}]}""",
            ).build()
        }
        withTestExcerptStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.seedBundledCalendarIfEmpty()
            coroutineScope {
                val refresh = async { repo.refreshInitialCalendar() }
                try {
                    withTimeout(3_000) { stalledRequest.started.await() }
                    test(repo, store) {
                        stalledRequest.release()
                        withTimeout(3_000) { refresh.await() }
                    }
                } finally {
                    stalledRequest.release()
                }
            }
        }
    }

    private class StalledRequest {
        val started = CompletableDeferred<Unit>()
        private val releaseLatch = CountDownLatch(1)

        fun client(
            shouldStall: (Request) -> Boolean = { true },
            respond: (Request) -> Response,
        ): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (shouldStall(request)) {
                started.complete(Unit)
                check(releaseLatch.await(10, TimeUnit.SECONDS))
            }
            respond(request)
        }.build()

        fun release() = releaseLatch.countDown()
    }
}
