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

class CalendarFeedHttpTest {
    @Test fun refreshRevalidatesTheSameEffectiveUrlAndAccepts304() = runBlocking {
        val source = requireHttpUrl("https://example.test/latest")
        val etag = "\"calendar-3\""
        var redirects = 0
        var downloads = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath == "/latest") {
                redirects++
                assertEquals(null, request.header("If-None-Match"))
                request.testResponse(302).header("Location", "https://cdn.example.test/release").build()
            } else {
                assertEquals("cdn.example.test", request.url.host)
                downloads++
                if (downloads == 1) {
                    assertEquals(null, request.header("If-None-Match"))
                    request.testResponse(200, body = """{"version":3,"entries":[]}""").header("ETag", etag).build()
                } else {
                    assertEquals(etag, request.header("If-None-Match"))
                    request.testResponse(304).build()
                }
            }
        }.build()
        val first = checkNotNull(downloadCalendar(source, client).payload)
        assertEquals(3L, first.feed.version)
        assertEquals(null, downloadCalendar(source, client, validators = first.validators).payload)
        assertEquals(2, redirects)
        assertEquals(2, downloads)
    }

    @Test fun aRedirectToANewReleaseDoesNotReuseTheOldValidator() = runBlocking {
        val source = requireHttpUrl("https://example.test/latest")
        val lastModified = "Mon, 30 Nov 2026 12:00:00 GMT"
        var edition = "old"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath == "/latest") {
                request.testResponse(302).header("Location", "/$edition").build()
            } else if (request.header("If-Modified-Since") == lastModified) {
                assertEquals("/old", request.url.encodedPath)
                request.testResponse(304).build()
            } else {
                val version = if (edition == "old") 1 else 2
                request.testResponse(200, body = """{"version":$version,"entries":[]}""")
                    .header("Last-Modified", lastModified).build()
            }
        }.build()
        val first = checkNotNull(downloadCalendar(source, client).payload)
        assertEquals(null, downloadCalendar(source, client, validators = first.validators).payload)
        edition = "new"
        val next = checkNotNull(downloadCalendar(source, client, validators = first.validators).payload)
        assertEquals(2L, next.feed.version)
    }

    @Test fun ignoresUnsafeValidatorsSavedByAnOlderVersion() = runBlocking {
        val source = requireHttpUrl("https://example.test/calendar")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(null, request.header("If-None-Match"))
            assertEquals(null, request.header("If-Modified-Since"))
            request.testResponse(200, body = "[]").build()
        }.build()
        val saved = CalendarValidators(calendarResourceKey(source.toString()), "\"" + "a".repeat(1024) + "\"", "one\r\ntwo")
        assertEquals(emptyList<CalendarEntry>(), downloadCalendar(source, client, validators = saved).payload?.feed?.entries)
    }

    @Test fun validatesHttpAndHttpsUrlsAndKeepsEncodedQueryTokensIntact() {
        val url = "https://feeds.example.test/calendar%20one.json?access=private%2Bmarker"
        assertEquals(url, requireHttpUrl(url).toASCIIString())
        assertEquals(url.replace("https:", "http:"), requireHttpUrl(url.replace("https:", "http:")).toASCIIString())
        listOf("ftp://example.test/?private-marker", "https://user:private-marker@example.test/",
            "https://example.test/file#private-marker", "https:///private-marker").forEach { input ->
            val error = assertThrows(CalendarInputException::class.java) { requireHttpUrl(input) }
            assertFalse(error.message.orEmpty().contains("private-marker"))
            assertEquals(null, error.cause)
        }
    }

    @Test fun redirectPreservesHttpsAndUsesOnlyDestinationQuery() {
        val current = requireHttpUrl("https://feeds.example.test/data/feed?token=private-marker")
        assertEquals("https://cdn.example.test/calendar?new=abc",
            resolveHttpRedirect(current, "//cdn.example.test/calendar?new=abc").toASCIIString())
        assertEquals("https://feeds.example.test/new.json", resolveHttpRedirect(current, "../new.json").toASCIIString())
        assertEquals("https://feeds.example.test/data/feed?token=updated",
            resolveHttpRedirect(current, "?token=updated").toASCIIString())
        assertThrows(CalendarInputException::class.java) { resolveHttpRedirect(current, "http://example.test/") }
    }

    @Test fun importsJsonFromAnHttpCalendar() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val reply = """[{"month":1,"day":1,"excerpt":"An HTTP calendar."}]""".toByteArray()
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val request = socket.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) { /* Drain the request headers before replying. */ }
                    val output = socket.getOutputStream()
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${reply.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(reply)
                    output.flush()
                }
            }
            val url = requireHttpUrl("http://127.0.0.1:${server.localPort}/calendar.json")
            assertEquals("An HTTP calendar.", downloadCalendar(url).payload?.feed?.entries?.single()?.body)
            assertEquals("http://127.0.0.1:${server.localPort}/another.json",
                resolveHttpRedirect(url, "another.json").toASCIIString())
            assertEquals("https://example.test/calendar.json",
                resolveHttpRedirect(url, "https://example.test/calendar.json").toASCIIString())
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
                        while (!request.readLine().isNullOrEmpty()) { /* Drain the CONNECT headers before the timed reply. */ }
                        val output = socket.getOutputStream()
                        for (byte in "HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray()) {
                            output.write(byte.toInt())
                            output.flush()
                            firstHeaderByte.countDown()
                            Thread.sleep(100)
                        }
                    }
                } catch (_: IOException) {
                    // A timed-out request can close the connection while the fixture is still writing.
                } catch (_: InterruptedException) {
                    // Test cleanup can interrupt the delay between response bytes.
                }
            }
            try {
                val client = OkHttpClient.Builder()
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(loopback, server.localPort)))
                    .readTimeout(500, TimeUnit.MILLISECONDS)
                    .build()
                val endpoint = requireHttpUrl("https://calendar.example.test/calendar")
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
