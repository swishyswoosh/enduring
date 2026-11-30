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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarFeedTest {
    @Test fun sparseCalendarKeepsLeapDayAndMarkdownCitation() {
        val feed = """[{"month":2,"day":29,"excerpt":"A rare day.","citation":"[Source](https://example.test)"},
            {"month":1,"day":1,"excerpt":"A new day."}]"""
        val entries = parseCalendarFeed(feed)
        assertEquals(listOf(2 to 29, 1 to 1), entries.map { it.month to it.day })
        assertEquals("A rare day.", entries[0].body)
        assertEquals("[Source](https://example.test)", entries[0].citation)
        assertEquals(null, entries[1].citation)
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
        val entries = parseCalendarFeed("""[{"month":1,"day":1,"excerpt":"First line.\n\"Second line.\""}]""")
        assertEquals("First line.\n\"Second line.\"", entries.single().body)
    }

    @Test fun validatesHttpsUrlsAndKeepsEncodedQueryTokensIntact() {
        val url = "https://feeds.example.test/calendar%20one.json?access=private%2Bmarker"
        assertEquals(url, validateCalendarUrl(url).toASCIIString())
        listOf("http://example.test/?private-marker", "https://user:private-marker@example.test/",
            "https://example.test/file#private-marker", "https:///private-marker").forEach { input ->
            val error = assertThrows(CalendarInputException::class.java) { validateCalendarUrl(input) }
            assertFalse(error.message.orEmpty().contains("private-marker"))
            assertEquals(null, error.cause)
        }
    }

    @Test fun redirectRequiresHttpsAndUsesOnlyDestinationQuery() {
        val current = validateCalendarUrl("https://feeds.example.test/data/feed?token=private-marker")
        assertEquals("https://cdn.example.test/calendar?new=abc",
            calendarRedirect(current, "//cdn.example.test/calendar?new=abc").toASCIIString())
        assertEquals("https://feeds.example.test/new.json", calendarRedirect(current, "../new.json").toASCIIString())
        assertEquals("https://feeds.example.test/data/feed?token=updated",
            calendarRedirect(current, "?token=updated").toASCIIString())
        assertThrows(CalendarInputException::class.java) { calendarRedirect(current, "http://example.test/") }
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
