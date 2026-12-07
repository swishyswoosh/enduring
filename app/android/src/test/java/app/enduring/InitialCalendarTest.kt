package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class InitialCalendarTest {
    private val mindfulnessUrl =
        "https://raw.githubusercontent.com/swishyswoosh/enduring/main/data/calendars/Mindfulness/Mindfulness.json"

    @Test fun firstLaunchDownloadsTheSelectedCalendarFromItsSavedUrl() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectNetwork(context)
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.toString()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("ETag", "\"current\"")
                .body("""{"version":1,"entries":[{"month":1,"day":1,"excerpt":"From the public feed."}]}""".toResponseBody())
                .build()
        }.build()
        withStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.ensureDefault()
            val selectedId = EnduringPreferences(context).calendarId
            assertEquals(listOf(mindfulnessUrl), requests)
            assertEquals(SavedCalendar(selectedId, "Mindfulness", mindfulnessUrl, ""), repo.firstCalendar())
            assertEquals("From the public feed.", repo.forDate(selectedId, 1, 1)?.body)
            assertEquals("\"current\"", store.calendars().feedState(selectedId)?.validators?.etag)
            assertNull(repo.forDate(selectedId, 2, 29))

            CalendarRepository(context, store, client).ensureDefault()
            assertEquals(listOf(mindfulnessUrl), requests)
        }
    }

    @Test fun firstLaunchOfflineSeedsAnEditableAndRemovableSavedCalendar() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        val client = OkHttpClient.Builder().addInterceptor { error("An offline launch cannot request a feed.") }.build()
        withStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.ensureDefault()
            val selectedId = EnduringPreferences(context).calendarId
            assertEquals(SavedCalendar(selectedId, "Mindfulness", mindfulnessUrl), repo.firstCalendar())
            assertNotNull(repo.forDate(selectedId, 2, 29))
            assertEquals(listOf(selectedId), store.calendars().remoteIds())
            assertNotNull(store.calendars().feedState(selectedId)?.version)

            repo.updateCalendar(selectedId, "My Mindfulness", mindfulnessUrl)
            val reopened = CalendarRepository(context, store, client)
            reopened.ensureDefault()
            assertEquals("My Mindfulness", reopened.calendar(selectedId)?.name)

            val other = SavedCalendar("other", "Another calendar", "https://example.org/calendar.json")
            store.calendars().insertCalendar(other)
            assertTrue(reopened.selectCalendar(other.id))
            reopened.deleteCalendar(selectedId)
            CalendarRepository(context, store, client).ensureDefault()
            assertNull(reopened.calendar(selectedId))
            assertNull(reopened.forDate(selectedId, 2, 29))
            assertEquals(other, reopened.firstCalendar())
        }
    }

    @Test fun firstLaunchKeepsTheBundledCalendarWhenTheFeedFails() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        installBundledAsset(context)
        connectNetwork(context)
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            assertEquals(mindfulnessUrl, chain.request().url.toString())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(503).message("Unavailable").body("".toResponseBody()).build()
        }.build()
        withStore(context) { store ->
            val repo = CalendarRepository(context, store, client)
            repo.ensureDefault()
            val selectedId = EnduringPreferences(context).calendarId
            assertEquals(1, requests)
            assertEquals(mindfulnessUrl, repo.calendar(selectedId)?.url)
            assertNotNull(repo.forDate(selectedId, 2, 29))
        }
    }

    @Test fun upgradingKeepsThePreviouslyDownloadedMindfulnessEntries() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        withStore(context) { store ->
            val dao = store.calendars()
            dao.insertCalendar(SavedCalendar(DEFAULT_CALENDAR_ID, "Mindfulness", null))
            dao.insertExcerpts(listOf(StoredExcerpt(
                calendarId = DEFAULT_CALENDAR_ID, month = 4, day = 2, body = "Previously downloaded.",
                citation = null, imageUrl = null,
            )))
            dao.saveFeedState(CalendarFeedState(DEFAULT_CALENDAR_ID, 2, null))
        }
        context.openOrCreateDatabase("calendars.db", Context.MODE_PRIVATE, null).use { it.version = 6 }

        withStore(context) { store ->
            val dao = store.calendars()
            assertEquals(mindfulnessUrl, dao.calendar(DEFAULT_CALENDAR_ID)?.url)
            assertEquals("Previously downloaded.", dao.forDate(DEFAULT_CALENDAR_ID, 4, 2)?.body)
            assertEquals(2L, dao.feedState(DEFAULT_CALENDAR_ID)?.version)
            assertEquals(listOf(DEFAULT_CALENDAR_ID), dao.remoteIds())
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

    @Suppress("DEPRECATION")
    private fun connectNetwork(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val wifi = ShadowNetworkInfo.newInstance(
            android.net.NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true,
            android.net.NetworkInfo.State.CONNECTED,
        )
        shadowOf(manager).setActiveNetworkInfo(wifi)
        assertNotNull(manager.activeNetwork)
    }

    private suspend fun withStore(context: Context, test: suspend (ExcerptStore) -> Unit) {
        val store = ExcerptStore.open(context)
        try {
            test(store)
        } finally {
            store.close()
        }
    }
}
