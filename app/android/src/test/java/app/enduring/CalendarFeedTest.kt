package app.enduring

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarFeedTest {
    @Test fun sparseCalendarKeepsLeapDayAndMarkdownCitation() {
        val feed = """[{"month":2,"day":29,"excerpt":"A rare day.","citation":"[Source](https://example.test)"},
            {"month":1,"day":1,"excerpt":"A new day."}]"""
        val entries = parseCalendarFeed(feed).entries
        assertEquals(listOf(2 to 29, 1 to 1), entries.map { it.month to it.day })
        assertEquals("A rare day.", entries[0].body)
        assertEquals("[Source](https://example.test)", entries[0].citation)
        assertEquals(null, entries[1].citation)
    }

    @Test fun versionedCalendarAcceptsTheSameEntriesAsALegacyArray() {
        val entries = """[{"month":1,"day":1,"excerpt":"Pause.","citation":"**Source**"}]"""
        val legacy = parseCalendarFeed(entries)
        val versioned = parseCalendarFeed("""{"version":3,"entries":$entries}""")
        assertEquals(null, legacy.version)
        assertEquals(3L, versioned.version)
        assertEquals(legacy.entries, versioned.entries)
        assertEquals(null, legacy.description)
        assertEquals(null, versioned.description)
    }

    @Test fun retainsThePublisherDescription() {
        val feed = parseCalendarFeed(
            """{"version":1,"description":"A brief pause for every day.","entries":[
                {"month":1,"day":1,"excerpt":"Begin with one breath."}
            ]}""",
        )
        assertEquals("A brief pause for every day.", feed.description)
        assertEquals("Begin with one breath.", feed.entries.single().body)
    }

    @Test fun rejectsNonTextCalendarDescriptions() {
        for (description in listOf("42", "null", "[]", "{}")) {
            assertThrows(CalendarInputException::class.java) {
                parseCalendarFeed("""{"version":1,"description":$description,"entries":[]}""")
            }
        }
    }

    @Test fun rejectsInvalidRevisionNumbers() {
        for (version in listOf("0", "-1", "1.5", "\"1\"", "null", "9223372036854775808")) {
            assertThrows(CalendarInputException::class.java) {
                parseCalendarFeed("""{"version":$version,"entries":[]}""")
            }
        }
    }

    @Test fun refreshRevalidatesTheSameEffectiveUrlAndAccepts304() = runBlocking {
        val source = validateCalendarUrl("https://example.test/latest")
        val etag = "\"calendar-3\""
        var redirects = 0
        var downloads = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath == "/latest") {
                redirects++
                assertEquals(null, request.header("If-None-Match"))
                response(request, 302).header("Location", "https://cdn.example.test/release").build()
            } else {
                assertEquals("cdn.example.test", request.url.host)
                downloads++
                if (downloads == 1) {
                    assertEquals(null, request.header("If-None-Match"))
                    response(request, 200, """{"version":3,"entries":[]}""").header("ETag", etag).build()
                } else {
                    assertEquals(etag, request.header("If-None-Match"))
                    response(request, 304).build()
                }
            }
        }.build()
        val first = checkNotNull(downloadCalendar(source, client).calendar)
        assertEquals(3L, first.feed.version)
        assertEquals(null, downloadCalendar(source, client, validators = first.validators).calendar)
        assertEquals(2, redirects)
        assertEquals(2, downloads)
    }

    @Test fun aRedirectToANewReleaseDoesNotReuseTheOldValidator() = runBlocking {
        val source = validateCalendarUrl("https://example.test/latest")
        val lastModified = "Mon, 30 Nov 2026 12:00:00 GMT"
        var edition = "old"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath == "/latest") {
                response(request, 302).header("Location", "/$edition").build()
            } else if (request.header("If-Modified-Since") == lastModified) {
                assertEquals("/old", request.url.encodedPath)
                response(request, 304).build()
            } else {
                val version = if (edition == "old") 1 else 2
                response(request, 200, """{"version":$version,"entries":[]}""")
                    .header("Last-Modified", lastModified).build()
            }
        }.build()
        val first = checkNotNull(downloadCalendar(source, client).calendar)
        assertEquals(null, downloadCalendar(source, client, validators = first.validators).calendar)
        edition = "new"
        val next = checkNotNull(downloadCalendar(source, client, validators = first.validators).calendar)
        assertEquals(2L, next.feed.version)
    }

    @Test fun ignoresUnsafeValidatorsSavedByAnOlderVersion() = runBlocking {
        val source = validateCalendarUrl("https://example.test/calendar")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(null, request.header("If-None-Match"))
            assertEquals(null, request.header("If-Modified-Since"))
            response(request, 200, "[]").build()
        }.build()
        val saved = CalendarValidators(calendarResourceKey(source.toString()), "\"" + "a".repeat(1024) + "\"", "one\r\ntwo")
        assertEquals(emptyList<CalendarFeedEntry>(), downloadCalendar(source, client, validators = saved).calendar?.feed?.entries)
    }

    @Test fun mindfulnessDownloadsOnlyFromThePinnedRepository() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            when (request.url.encodedPath) {
                "/repositories/1478838228" -> response(request, 200, """{"id":1478838228,"owner":{"id":5091566}}""").build()
                else -> response(request, 200, """[{"month":1,"day":1,"excerpt":"An update."}]""").build()
            }
        }.build()

        assertEquals("An update.", downloadMindfulness(client = client).calendar?.feed?.entries?.single()?.body)
        assertEquals(listOf(
            "https://api.github.com/repositories/1478838228",
            "https://api.github.com/repositories/1478838228/contents/data/calendars/Mindfulness/Mindfulness.json?ref=main",
            "https://api.github.com/repositories/1478838228",
        ), requests.map { it.url.toString() })
        assertEquals("application/vnd.github.raw+json", requests[1].header("Accept"))
    }

    @Test fun mindfulnessRejectsAnUnpinnedRepositoryOrOwnerBeforeFetchingContent() = runBlocking {
        for (metadata in listOf(
            """{"id":123,"owner":{"id":5091566}}""",
            """{"id":1478838228,"owner":{"id":123}}""",
        )) {
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                response(chain.request(), 200, metadata).build()
            }.build()
            try {
                downloadMindfulness(client = client)
                throw AssertionError("Expected the GitHub identity check to fail")
            } catch (_: CalendarInputException) {
                assertEquals(1, calls)
            }
        }
    }

    @Test fun mindfulnessDoesNotFollowContentRedirects() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls++
            if (calls == 1) {
                response(request, 200, """{"id":1478838228,"owner":{"id":5091566}}""").build()
            } else {
                response(request, 302).header("Location", "https://other.example.test/feed.json").build()
            }
        }.build()
        try {
            downloadMindfulness(client = client)
            throw AssertionError("Expected the GitHub content redirect to be rejected")
        } catch (_: CalendarInputException) {
            assertEquals(2, calls)
        }
    }

    @Test fun mindfulnessRejectsAnOwnerChangeDuringDownload() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (++calls) {
                1 -> """{"id":1478838228,"owner":{"id":5091566}}"""
                2 -> """[{"month":1,"day":1,"excerpt":"Untrusted update."}]"""
                else -> """{"id":1478838228,"owner":{"id":123}}"""
            }
            response(request, 200, body).build()
        }.build()
        try {
            downloadMindfulness(client = client)
            throw AssertionError("Expected the GitHub owner change to invalidate the update")
        } catch (_: CalendarInputException) {
            assertEquals(3, calls)
        }
    }

    private fun response(request: Request, code: Int, body: String = "") = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("Fixture").body(body.toResponseBody())

    @Test fun acceptsPictureOnlyAndAnExcerptWithABackdrop() {
        val feed = """{"version":1,"entries":[
            {"month":1,"day":1,"image":"http://example.test/first.jpg?key=one%2Btwo"},
            {"month":1,"day":2,"excerpt":"A pause.","image":"https://example.test/backdrop.webp","citation":"**Source**"},
            {"month":1,"day":3,"excerpt":"An ordinary excerpt."}
        ]}"""
        val entries = parseCalendarFeed(feed).entries
        assertEquals("", entries[0].body)
        assertEquals("http://example.test/first.jpg?key=one%2Btwo", entries[0].imageUrl)
        assertEquals("A pause.", entries[1].body)
        assertEquals("https://example.test/backdrop.webp", entries[1].imageUrl)
        assertEquals("**Source**", entries[1].citation)
        assertEquals(null, entries[2].imageUrl)
    }

    @Test fun skipsCitationOnlyDaysAndKeepsTheRestOfTheCalendar() {
        val entries = """[
            {"month":12,"day":1,"excerpt":"Before the gap."},
            {"month":12,"day":2,"citation":"[Source](https://example.test/book)"},
            {"month":12,"day":3,"image":"https://example.test/picture.jpg","citation":"Photo credit."},
            {"month":12,"day":4,"excerpt":"   ","citation":"Another source."}
        ]"""
        for (feed in listOf(entries, """{"version":2,"entries":$entries}""")) {
            val imported = parseCalendarFeed(feed).entries
            assertEquals(listOf(1, 3), imported.map { it.day })
            assertEquals("Before the gap.", imported[0].body)
            assertEquals("https://example.test/picture.jpg", imported[1].imageUrl)
            assertEquals("Photo credit.", imported[1].citation)
        }
    }

    @Test fun skippedCitationStillCountsForDateValidation() {
        val feed = """[{"month":12,"day":1,"citation":"Source."},
            {"month":12,"day":1,"excerpt":"Repeated date."}]"""
        val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(feed) }
        assertTrue(error.message.orEmpty().contains("more than one entry for 12/1"))
    }

    @Test fun rejectsEntriesWithoutContentAndInvalidImageUrls() {
        listOf(
            """{"month":1,"day":1,"citation":"   "}""",
            """{"month":1,"day":1,"image":true}""",
            """{"month":1,"day":1,"image":"ftp://example.test/private-image"}""",
            """{"month":1,"day":1,"image":"https://user:private-image@example.test/a","excerpt":"A pause."}""",
            """{"month":1,"day":1,"image":"/a.jpg"}""",
            """{"month":1,"day":1,"image":"https://example.test/a.jpg","excerpt":true}""",
        ).forEach { entry ->
            val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed("[$entry]") }
            assertFalse(error.message.orEmpty().contains("private-image"))
        }
    }

    @Test fun rejectsInvalidEntryTypesAndDates() {
        val invalidEntries = listOf(
            """{"month":"2","day":29,"excerpt":"A day."}""",
            """{"month":2.0,"day":29,"excerpt":"A day."}""",
            """{"month":2,"day":30,"excerpt":"A day."}""",
            """{"month":4,"day":31,"excerpt":"A day."}""",
            """{"month":2,"day":29,"excerpt":"   "}""",
            """{"month":2,"day":29,"excerpt":true}""",
            """{"month":2,"day":29,"excerpt":"A day.","citation":2}""",
            """{month:2,"day":29,"excerpt":"A day."}""",
        )
        invalidEntries.forEach { entry ->
            assertThrows(entry, CalendarInputException::class.java) { parseCalendarFeed("[$entry]") }
        }
    }

    @Test fun reportsDuplicateDateWithoutDisplayingPrivateExcerpt() {
        val duplicate = """[{"month":2,"day":29,"excerpt":"private marker"},
            {"month":2,"day":29,"excerpt":"Second excerpt"}]"""
        val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(duplicate) }
        assertTrue(error.message.orEmpty().contains("2/29"))
        assertFalse(error.message.orEmpty().contains("private marker"))
        assertEquals(null, error.cause)
    }

    @Test fun rejectsNonArrayMalformedAndTrailingDataWithoutLeakingInput() {
        listOf("{}", "[{private-marker}]", "[] private-marker",
            """[{"month":1,"day":1,"excerpt":"private-marker${'\n'}after"}]""").forEach { feed ->
            val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(feed) }
            assertFalse(error.message.orEmpty().contains("private-marker"))
            assertEquals(null, error.cause)
        }
    }

    @Test fun keepsEscapedLineBreakAndQuoteInExcerpt() {
        val entries = parseCalendarFeed("""[{"month":1,"day":1,"excerpt":"First line.\n\"Second line.\""}]""").entries
        assertEquals("First line.\n\"Second line.\"", entries.single().body)
    }

    @Test fun validatesHttpAndHttpsUrlsAndKeepsEncodedQueryTokensIntact() {
        val url = "https://feeds.example.test/calendar%20one.json?access=private%2Bmarker"
        assertEquals(url, validateCalendarUrl(url).toASCIIString())
        assertEquals(url.replace("https:", "http:"), validateCalendarUrl(url.replace("https:", "http:")).toASCIIString())
        listOf("ftp://example.test/?private-marker", "https://user:private-marker@example.test/",
            "https://example.test/file#private-marker", "https:///private-marker").forEach { input ->
            val error = assertThrows(CalendarInputException::class.java) { validateCalendarUrl(input) }
            assertFalse(error.message.orEmpty().contains("private-marker"))
            assertEquals(null, error.cause)
        }
    }

    @Test fun redirectPreservesHttpsAndUsesOnlyDestinationQuery() {
        val current = validateCalendarUrl("https://feeds.example.test/data/feed?token=private-marker")
        assertEquals("https://cdn.example.test/calendar?new=abc",
            calendarRedirect(current, "//cdn.example.test/calendar?new=abc").toASCIIString())
        assertEquals("https://feeds.example.test/new.json", calendarRedirect(current, "../new.json").toASCIIString())
        assertEquals("https://feeds.example.test/data/feed?token=updated",
            calendarRedirect(current, "?token=updated").toASCIIString())
        assertThrows(CalendarInputException::class.java) { calendarRedirect(current, "http://example.test/") }
    }

    @Test fun importsJsonFromAnHttpCalendar() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val reply = """[{"month":1,"day":1,"excerpt":"An HTTP calendar."}]""".toByteArray()
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val request = socket.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) { /* Read HTTP request headers. */ }
                    val output = socket.getOutputStream()
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${reply.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(reply)
                    output.flush()
                }
            }
            val url = validateCalendarUrl("http://127.0.0.1:${server.localPort}/calendar.json")
            assertEquals("An HTTP calendar.", downloadCalendar(url).calendar?.feed?.entries?.single()?.body)
            assertEquals("http://127.0.0.1:${server.localPort}/another.json",
                calendarRedirect(url, "another.json").toASCIIString())
            assertEquals("https://example.test/calendar.json",
                calendarRedirect(url, "https://example.test/calendar.json").toASCIIString())
        }
    }

    @Test fun deadlineCancelsHeadersThatKeepArrivingBeforeTheReadTimeout() = runBlocking {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { server ->
            val firstHeaderByte = CountDownLatch(1)
            val serverThread = thread(isDaemon = true) {
                try {
                    server.accept().use { socket ->
                        val request = socket.getInputStream().bufferedReader()
                        while (!request.readLine().isNullOrEmpty()) { /* Read the proxy CONNECT request. */ }
                        val output = socket.getOutputStream()
                        for (byte in "HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray()) {
                            output.write(byte.toInt())
                            output.flush()
                            firstHeaderByte.countDown()
                            Thread.sleep(100)
                        }
                    }
                } catch (_: IOException) {
                    // The download closes its socket when the deadline expires.
                } catch (_: InterruptedException) {
                    // The test has finished.
                }
            }
            try {
                val client = OkHttpClient.Builder()
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(loopback, server.localPort)))
                    .readTimeout(500, TimeUnit.MILLISECONDS)
                    .build()
                val endpoint = validateCalendarUrl("https://calendar.example.test/calendar")
                val started = System.nanoTime()
                val error = try {
                    downloadCalendar(endpoint, client, totalTimeoutMillis = 700)
                    throw AssertionError("Expected the calendar download to time out")
                } catch (error: CalendarInputException) {
                    error
                }
                assertEquals("The calendar download timed out.", error.message)
                assertEquals(0L, firstHeaderByte.count)
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000)
            } finally {
                serverThread.interrupt()
            }
        }
    }

    @Test fun boundedReaderRejectsOversizedAndMalformedUtf8Feeds() {
        val size = 2 * 1024 * 1024
        assertEquals(size, readCalendarText(ByteArrayInputStream(ByteArray(size) { 32 })).length)
        assertThrows(CalendarInputException::class.java) {
            readCalendarText(ByteArrayInputStream(ByteArray(size + 1)))
        }
        assertThrows(CalendarInputException::class.java) {
            readCalendarText(ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28)))
        }
    }
}
