package app.enduring

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class AdversarialCalendarTest {
    private fun entry(fields: String) = """[{"month":1,"day":2,$fields}]"""

    @Test fun duplicateFieldsCannotOverrideTheFirstValue() {
        val cases = listOf(
            entry(""""excerpt":"first","\u0065xcerpt":"other""""),
            """{"version":1,"entries":[],"entries":[]}""",
            """{"version":1,"v\u0065rsion":2,"entries":[]}""",
        )
        for (feed in cases) assertThrows(CalendarInputException::class.java) { parseCalendarFeed(feed) }
    }

    @Test fun boundsNestingAndWorkEvenInIgnoredMetadata() {
        for (metadata in listOf("[".repeat(2000) + "0" + "]".repeat(2000),
            List(20_000) { "0" }.joinToString(",", "[", "]"), """{"x":"${"a".repeat(1_000_000)}"}""")) {
            assertThrows(CalendarInputException::class.java) {
                parseCalendarFeed("""{"version":1,"entries":[],"other":$metadata}""")
            }
        }
    }

    @Test fun overlongTextCitationAndImageFieldsAreRejectedBeforeStorage() {
        for ((field, value) in listOf("excerpt" to "a".repeat(32_769),
            "citation" to "a".repeat(4097), "image" to ("https://example.org/" + "a".repeat(4096)))) {
            val fields = if (field == "excerpt") "" else """"excerpt":"One", """
            assertThrows(CalendarInputException::class.java) { parseCalendarFeed(entry("""$fields"$field":"$value"""")) }
        }
    }

    @Test fun rejectsSpoofingControlsAndUnpairedSurrogatesButKeepsReadableUnicode() {
        for (escape in listOf("\\u0000", "\\u0001", "\\u0002", "\\u001b", "\\u007f", "\\u0085",
            "\\u202e", "\\udc00", "\\ud800")) {
            assertThrows(CalendarInputException::class.java) { parseCalendarFeed(entry(""""excerpt":"look${escape}here"""")) }
        }
        val text = parseCalendarFeed(entry(""""excerpt":"שלום\nالعربية\t\ud83c\udf31"""")).entries.single().body
        assertEquals("שלום\nالعربية\t🌱", text)
    }

    @Test fun invalidJsonSyntaxDoesNotProduceUsableEntries() {
        for (invalid in listOf("""[{"month":1,"day":2,"excerpt":"a",}]""",
            """[{"month":1,"day":2,"excerpt":"\q"}]""", """[{"month":01,"day":2,"excerpt":"a"}]""",
            """[{"month":1,"day":2,"excerpt":"a"}]{}""")) {
            assertThrows(CalendarInputException::class.java) { parseCalendarFeed(invalid) }
        }
    }

    @Test fun automaticFeedRedirectCannotReachAnotherLocalService() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { destination ->
            destination.soTimeout = 1200
            val requestSeen = java.util.concurrent.atomic.AtomicBoolean(false)
            val listener = thread {
                try {
                    destination.accept().use { socket ->
                        requestSeen.set(true)
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n[]".toByteArray())
                    }
                } catch (_: java.net.SocketTimeoutException) { }
            }
            val client = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
                if (chain.request().url.host != "calendar.example.org") return@addInterceptor chain.proceed(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Found").body("".toResponseBody())
                    .header("Location", "http://127.0.0.1:${destination.localPort}/private").build()
            }.build()
            try {
                val error = runCatching { downloadCalendar(validateCalendarUrl("http://calendar.example.org/feed"), client) }.exceptionOrNull()
                listener.join(2000)
                assertFalse("calendar redirected an automatic GET to a local service", requestSeen.get())
                assertTrue(error is CalendarInputException)
            } finally {
                listener.join(2000)
            }
        }
    }

    @Test fun untrustedMetadataCannotOverrideThePinnedRepositoryOwner() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/repositories/1486333407", chain.request().url.encodedPath)
            val data = """{"id":1486333407,"full_name":"swishyswoosh/enduring-calendars","owner":{"id":123,"id":5091566}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(data.toResponseBody()).build()
        }.build()
        assertTrue(runCatching { downloadOfficialCalendars(client) }.exceptionOrNull() is CalendarInputException)
    }

    @Test fun compressedCalendarsRespectBothDownloadAndExpandedSizeLimits() = runBlocking {
        fun gzip(text: String): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(output).use { it.write(text.toByteArray()) }
            return output.toByteArray()
        }
        suspend fun download(bytes: ByteArray): CalendarFeed? {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Encoding", "gzip").body(bytes.toResponseBody()).build()
            }.build()
            return downloadCalendar(validateCalendarUrl("https://calendar.example.org/feed"), client).calendar?.feed
        }
        assertEquals("A quote.", download(gzip("""[{"month":1,"day":2,"excerpt":"A quote."}]"""))?.entries?.single()?.body)
        val expanded = gzip(" ".repeat(2 * 1024 * 1024) + "[]")
        assertTrue(runCatching { download(expanded) }.exceptionOrNull() is CalendarInputException)
        val manyMembers = java.io.ByteArrayOutputStream().apply {
            val emptyMember = gzip("")
            repeat(20_000) { write(emptyMember) }
            write(gzip("[]"))
        }.toByteArray()
        val memberError = runCatching { download(manyMembers) }.exceptionOrNull()
        assertTrue(memberError is CalendarInputException)
        assertFalse(memberError?.message.orEmpty().contains("timed out"))
        val oversizedWire = gzip("[]") + ByteArray(2 * 1024 * 1024)
        assertTrue(runCatching { download(oversizedWire) }.exceptionOrNull() is CalendarInputException)
    }

    @Test fun citationsRejectPrivateDestinationsAndInvalidPortsWhileKeepingPageAnchors() {
        val links = citationParts("[one](http://127.0.0.1/private) [two](https://example.org:99999/path) " +
            "[three](content://some.provider/item) [source](https://example.org/book#p12)")
        assertEquals(listOf("https://example.org/book#p12"), links.mapNotNull { it.url })
    }
}
