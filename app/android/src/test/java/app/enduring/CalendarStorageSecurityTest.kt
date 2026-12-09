package app.enduring

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.testing.asSnapshot
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CalendarStorageSecurityTest {
    @Test fun aNameBeyondTheEditorLimitCannotBeSavedByRenaming() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        try {
            val repository = CalendarRepository(context, store)
            val previous = SavedCalendar("bounded-name", "Original", "https://example.org/calendar.json", "")
            store.calendars().insertCalendar(previous)

            val failure = runCatching {
                repository.updateCalendar(previous.id, "a".repeat(121), requireNotNull(previous.url))
            }.exceptionOrNull()

            assertTrue(failure is CalendarInputException)
            assertEquals(previous, repository.calendar(previous.id))
        } finally {
            store.close()
        }
    }

    @Test fun invalidReplacementLeavesThePreviousCalendarAndSearchIndexUsable() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val repo = CalendarRepository.open(context)
        val excerpt = "A garden. <script>alert(1)</script> '); DROP TABLE excerpt; --"
        val valid = """[{"month":2,"day":29,"excerpt":"$excerpt","citation":"[source](https://example.org)"}]"""
        val invalid = """[{"month":1,"day":1,"excerpt":"partial update"},{"month":2,"day":2,"image":"ftp://example.org/image.jpg"}]"""
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val serving = thread {
                for (feed in listOf(valid, invalid)) server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { }
                    val bytes = feed.toByteArray()
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(headers.toByteArray() + bytes)
                }
            }
            val url = "http://127.0.0.1:${server.localPort}"
            val saved = repo.addCalendar("Garden", "$url/calendar")
            val failure = runCatching { repo.updateCalendar(saved.id, "Changed", "$url/replacement") }.exceptionOrNull()
            serving.join(5000)
            assertTrue(failure is CalendarInputException)
            assertEquals("Garden", repo.calendar(saved.id)?.name)
            assertEquals("127.0.0.1", repo.calendar(saved.id)?.privateOriginAddress)
            assertEquals(excerpt, repo.forDate(saved.id, 2, 29)?.body)
            assertNull(repo.forDate(saved.id, 1, 1))
            val hit = repo.observeSearch("garden", saved.id).asSnapshot().single()
            assertTrue(snippetParts(hit.excerpt).any { it.highlighted && it.text.equals("garden", true) })
        }
    }

    @Test fun privatePicturesDoNotBlockAScheduledFeedUpdate() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        markNetworkConnected(context)
        val store = ExcerptStore.open(context)
        try {
            val repo = CalendarRepository(context, store)
            val original = """{"version":1,"entries":[{"month":3,"day":1,"excerpt":"Original passage."}]}"""
            val updated = """{"version":2,"entries":[
                {"month":3,"day":1,"excerpt":"Corrected passage."},
                {"month":3,"day":2,"excerpt":"Keep this excerpt.","citation":"Keep this credit.","image":"http://127.0.0.1/private.jpg"},
                {"month":3,"day":3,"image":"https://home.example.local/private.jpg"},
                {"month":3,"day":4,"image":"https://example.org/public.jpg"}
            ]}"""
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                val listener = serveCalendars(server, original, updated)
                val saved = repo.addCalendar("Saved", "http://localhost:${server.localPort}/feed")
                repo.refreshRemoteCalendars()
                listener.join(3000)

                assertEquals(2L, store.calendars().feedState(saved.id)?.version)
                assertEquals("Corrected passage.", repo.forDate(saved.id, 3, 1)?.body)
                assertEquals(1, repo.observeSearch("corrected", saved.id).asSnapshot().size)
                val withExcerpt = requireNotNull(repo.forDate(saved.id, 3, 2))
                assertEquals("Keep this excerpt.", withExcerpt.body)
                assertEquals("Keep this credit.", withExcerpt.citation)
                assertNull(withExcerpt.imageUrl)
                assertNull(repo.forDate(saved.id, 3, 3))
                assertEquals("https://example.org/public.jpg", repo.forDate(saved.id, 3, 4)?.imageUrl)
            }
        } finally {
            store.close()
        }
    }

    @Test fun renamingALanCalendarRevalidatesItsCurrentPeer() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        try {
            val repo = CalendarRepository(context, store)
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val url = "http://localhost:${server.localPort}/feed"
                store.calendars().insertCalendar(SavedCalendar("lan", "Old name", url, "127.0.0.2"))
                val listener = serveCalendars(server, """[{"month":5,"day":1,"excerpt":"From the new address."}]""")
                val saved = repo.updateCalendar("lan", "New name", url)
                listener.join(3000)

                assertEquals("New name", saved.name)
                assertEquals("127.0.0.1", saved.privateOriginAddress)
                assertEquals(saved, repo.calendar(saved.id))
                assertEquals("From the new address.", repo.forDate(saved.id, 5, 1)?.body)
            }
        } finally {
            store.close()
        }
    }

    @Test fun scheduledRefreshKeepsTheLatestVersionedCopy() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        markNetworkConnected(context)
        val store = ExcerptStore.open(context)
        try {
            val repo = CalendarRepository(context, store)
            fun feed(version: Int, text: String): String =
                """{"version":$version,"entries":[{"month":3,"day":1,"excerpt":"$text"}]}"""
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                val listener = serveCalendars(
                    server, feed(2, "Keep this copy."), feed(2, "Same version."),
                    feed(1, "Older version."), feed(3, "Newer version."), feed(1, "A different feed."),
                )
                val origin = "http://localhost:${server.localPort}"
                val saved = repo.addCalendar("Saved", "$origin/feed")
                repeat(2) {
                    repo.refreshRemoteCalendars()
                    assertEquals("Keep this copy.", repo.forDate(saved.id, 3, 1)?.body)
                    assertEquals(2L, store.calendars().feedState(saved.id)?.version)
                }
                repo.refreshRemoteCalendars()
                assertEquals("Newer version.", repo.forDate(saved.id, 3, 1)?.body)
                assertEquals(3L, store.calendars().feedState(saved.id)?.version)
                val replaced = repo.updateCalendar(saved.id, saved.name, "$origin/replacement")
                listener.join(3000)
                assertEquals("$origin/replacement", replaced.url)
                assertEquals("A different feed.", repo.forDate(saved.id, 3, 1)?.body)
                assertEquals(1L, store.calendars().feedState(saved.id)?.version)
            }
        } finally {
            store.close()
        }
    }

    @Test fun renamingAnOlderPublicCalendarCanStillBeDoneOffline() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        try {
            val initial = SavedCalendar("public", "Old name", "https://calendar.invalid/feed")
            store.calendars().insertCalendar(initial)
            val repo = CalendarRepository(context, store)
            assertEquals(initial.copy(name = "New name"), repo.updateCalendar(initial.id, "New name", initial.url!!))
        } finally {
            store.close()
        }
    }

    @Test fun oversizedRowsFromAnOlderInstallRemainSafeToOpenAndSearch() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val db = ExcerptStore.open(context)
        try {
            val dao = db.calendars()
            dao.insertCalendar(SavedCalendar("old", "Saved", null))
            val large = "a".repeat(200_000)
            dao.insertExcerpts(listOf(StoredExcerpt(calendarId="old", month=3, day=1, body=large,
                citation=large, imageUrl="https://example.org/$large")))
            val saved = requireNotNull(dao.forDate("old", 3, 1))
            assertTrue(saved.body.length <= 32_768)
            assertTrue(saved.citation!!.length <= 4096)
            assertNull(saved.imageUrl)
            val search = Pager(PagingConfig(pageSize = 40)) { dao.search("\"a*\"", "old") }
            assertTrue(search.flow.asSnapshot().single().excerpt.length <= 4096)
        } finally {
            db.close()
        }
    }

    @Test fun legacyControlsCannotDisguiseTheExcerptCitationOrSearchResult() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val db = ExcerptStore.open(context)
        val saved = SavedCalendar("legacy", "Legacy", null)
        try {
            db.calendars().insertCalendar(saved)
            db.calendars().insertExcerpts(listOf(StoredExcerpt(calendarId=saved.id, month=1, day=1,
                body="garden\u202e \u0001wrong\u0002", citation="credit\u202e", imageUrl=null)))
        } finally { db.close() }
        val repo = CalendarRepository.open(context)
        val entry = requireNotNull(repo.observeExcerpt(saved.id, 1, 1).first())
        assertEquals("garden� �wrong�", entry.body)
        assertEquals("credit�", entry.citation)
        assertEquals(entry, repo.forDate(saved.id, 1, 1))
        val hit = repo.observeSearch("garden", saved.id).asSnapshot().single()
        assertEquals("garden� �wrong�", hit.excerpt)
    }

    @Test fun oldRowsWithEmbeddedNullsCannotMasqueradeAsValidReplacements() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val db = ExcerptStore.open(context)
        try {
            val dao = db.calendars()
            dao.insertCalendar(SavedCalendar("old", "Saved", null))
            val url = "https://example.org/image.jpg"
            dao.insertExcerpts(listOf(
                StoredExcerpt(calendarId="old", month=1, day=1, body="clean\u0000hidden", citation=null, imageUrl=null),
                StoredExcerpt(calendarId="old", month=1, day=2, body="clean", citation="credit\u0000hidden", imageUrl=null),
                StoredExcerpt(calendarId="old", month=1, day=3, body="clean", citation=null, imageUrl=url + "\u0000hidden"),
            ))
            assertNull(dao.forDate("old", 1, 3)?.imageUrl)
            val old = dao.calendarEntries("old")
            assertNotEquals(CalendarFeedEntry(1, 1, "clean", null, null), old[0])
            assertNotEquals(CalendarFeedEntry(1, 2, "clean", "credit", null), old[1])
            assertNotEquals(CalendarFeedEntry(1, 3, "clean", null, url), old[2])
        } finally { db.close() }
    }

    @Test fun upgradingVersionFiveKeepsSavedCalendarsAndTheirSearchIndex() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        val old = SavedCalendar("test", "My calendar", "http://intranet.local/calendar")
        store.calendars().insertCalendar(old)
        store.calendars().insertExcerpts(listOf(StoredExcerpt(calendarId=old.id, month=1, day=3,
            body="A searchable passage.", citation=null, imageUrl=null)))
        store.close()
        context.openOrCreateDatabase("calendars.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("PRAGMA foreign_keys = OFF")
            db.execSQL("CREATE TABLE old_calendar (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, url TEXT)")
            db.execSQL("INSERT INTO old_calendar SELECT id,name,url FROM calendar")
            db.execSQL("DROP TABLE calendar")
            db.execSQL("ALTER TABLE old_calendar RENAME TO calendar")
            db.execSQL("DROP TABLE room_master_table")
            db.version = 5
        }
        val upgraded = ExcerptStore.open(context)
        try {
            assertEquals(old, upgraded.calendars().calendar(old.id))
            assertEquals("A searchable passage.", upgraded.calendars().forDate(old.id, 1, 3)?.body)
            val search = Pager(PagingConfig(pageSize = 40)) { upgraded.calendars().search("passage", old.id) }
            assertEquals(1, search.flow.asSnapshot().size)
        } finally { upgraded.close() }
    }

    @Suppress("DEPRECATION")
    @Test fun unchangedResponsePinsThePeerOfAnUpgradedLanCalendar() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        markNetworkConnected(context)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 2500
            val url = "http://127.0.0.1:${server.localPort}/feed"
            val store = ExcerptStore.open(context)
            store.calendars().insertCalendar(SavedCalendar("lan", "Saved calendar", url))
            store.calendars().insertExcerpts(listOf(StoredExcerpt(calendarId="lan", month=10, day=1,
                body="Keep this.", citation=null, imageUrl=null)))
            store.calendars().saveFeedState(CalendarFeedState("lan", 1,
                CalendarValidators(calendarResourceKey(url), "\"same\"", null)))
            val served = java.util.concurrent.atomic.AtomicBoolean()
            val listener = thread {
                try {
                    server.accept().use { socket ->
                        val headers = socket.getInputStream().bufferedReader()
                        while (!headers.readLine().isNullOrEmpty()) { }
                        socket.getOutputStream().write("HTTP/1.1 304 Not Modified\r\nConnection: close\r\n\r\n".toByteArray())
                        served.set(true)
                    }
                } catch (_: java.net.SocketTimeoutException) { }
            }
            val repo = CalendarRepository(context, store)
            repo.refreshRemoteCalendars()
            listener.join(3000)
            assertTrue("cached calendar was revalidated", served.get())
            assertEquals("127.0.0.1", repo.calendar("lan")?.privateOriginAddress)
            assertEquals("Keep this.", repo.forDate("lan", 10, 1)?.body)
            store.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun markNetworkConnected(context: Context) {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        val wifi = org.robolectric.shadows.ShadowNetworkInfo.newInstance(
            android.net.NetworkInfo.DetailedState.CONNECTED, android.net.ConnectivityManager.TYPE_WIFI, 0, true,
            android.net.NetworkInfo.State.CONNECTED,
        )
        org.robolectric.Shadows.shadowOf(manager).setActiveNetworkInfo(wifi)
        assertNotNull(manager.activeNetwork)
    }

    private fun serveCalendars(server: ServerSocket, vararg bodies: String): Thread {
        server.soTimeout = 2500
        return thread {
            try {
                for (body in bodies) server.accept().use { socket ->
                    val headers = socket.getInputStream().bufferedReader()
                    while (!headers.readLine().isNullOrEmpty()) { }
                    val bytes = body.toByteArray()
                    val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(response.toByteArray())
                        write(bytes)
                    }
                }
            } catch (_: java.net.SocketTimeoutException) { }
        }
    }
}
