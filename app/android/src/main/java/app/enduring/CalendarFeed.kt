package app.enduring

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.DateTimeException
import java.time.MonthDay
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class CalendarInputException internal constructor(message: String) : Exception(message)

internal data class CalendarFeedEntry(val month: Int, val day: Int, val body: String, val citation: String?)

private val integerLiteral = Regex("-?(?:0|[1-9][0-9]*)")
private val entryFields = setOf("month", "day", "excerpt", "citation")

internal fun parseCalendarFeed(text: String): List<CalendarFeedEntry> {
    rejectLiteralControlCharacters(text)
    val entries = try {
        Json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonArray
    } catch (_: SerializationException) {
        null
    } ?: throw CalendarInputException("The calendar must contain a JSON array of entries.")
    if (entries.size > 366) throw CalendarInputException("The calendar can have at most 366 entries.")
    val dates = mutableSetOf<MonthDay>()
    return entries.mapIndexed { index, value ->
        val row = index + 1
        val entry = value as? JsonObject
            ?: throw CalendarInputException("Entry $row must be a JSON object.")
        if (!entryFields.containsAll(entry.keys)) {
            throw CalendarInputException("Entry $row has an unrecognized field.")
        }
        val month = entry.integer("month", row)
        val day = entry.integer("day", row)
        val date = try {
            MonthDay.of(month, day)
        } catch (_: DateTimeException) {
            throw CalendarInputException("Entry $row has an invalid month or day.")
        }
        if (!dates.add(date)) throw CalendarInputException("The calendar has more than one entry for $month/$day.")
        val body = (entry["excerpt"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() }
            ?: throw CalendarInputException("Entry $row needs nonblank excerpt text.")
        val citation = entry["citation"]?.let {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
                ?: throw CalendarInputException("The citation in entry $row must be text.")
        }
        CalendarFeedEntry(month, day, body, citation)
    }
}

// The tree parser accepts literal control characters inside strings. JSON requires escapes.
private fun rejectLiteralControlCharacters(text: String) {
    var inString = false
    var escaped = false
    for (character in text) {
        if (character < ' ' && (inString || character !in "\t\r\n")) {
            throw CalendarInputException("The calendar contains an invalid JSON control character.")
        }
        when {
            escaped -> escaped = false
            character == '"' -> inString = !inString
            inString && character == '\\' -> escaped = true
        }
    }
}

private fun JsonObject.integer(field: String, row: Int): Int = (this[field] as? JsonPrimitive)
    ?.takeUnless { it.isString }?.content?.takeIf(integerLiteral::matches)?.toIntOrNull()
    ?: throw CalendarInputException("The $field in entry $row must be an integer.")

internal fun validateCalendarUrl(value: String): URI {
    val url = try {
        URI(value.trim())
    } catch (_: URISyntaxException) {
        null
    }
    if (url == null || !url.scheme.equals("https", ignoreCase = true) || url.host.isNullOrEmpty() ||
        url.rawUserInfo != null || url.rawFragment != null || (url.port != -1 && url.port !in 1..65535)
    ) {
        throw CalendarInputException("Enter a valid HTTPS calendar URL without a fragment or a username and password.")
    }
    return url
}

internal fun calendarRedirect(current: URI, location: String?): URI {
    val target = location?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw CalendarInputException("The calendar server returned an invalid redirect.")
    try {
        val resolved = if (target.startsWith('?')) {
            current.toASCIIString().substringBefore('?') + target
        } else {
            current.resolve(target).toASCIIString()
        }
        return validateCalendarUrl(resolved)
    } catch (_: IllegalArgumentException) {
        throw CalendarInputException("The calendar server returned an invalid redirect.")
    } catch (_: CalendarInputException) {
        throw CalendarInputException("The calendar server redirected to an invalid HTTPS URL.")
    }
}

private const val MAX_FEED_BYTES = 2 * 1024 * 1024
private const val HTTP_TIMEOUT_MILLIS = 8_000
private const val TOTAL_DOWNLOAD_MILLIS = 25_000L
private const val MAX_REDIRECTS = 4

internal fun readCalendarText(stream: InputStream): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = stream.read(buffer)
        if (count == -1) break
        if (output.size() + count > MAX_FEED_BYTES) throw oversizedCalendar()
        output.write(buffer, 0, count)
    }
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
    } catch (_: CharacterCodingException) {
        throw CalendarInputException("The calendar must use UTF-8 text.")
    }
}

private fun oversizedCalendar() = CalendarInputException("The calendar exceeds the 2 MB download limit.")

private val feedClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .readTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .build()

internal suspend fun downloadCalendar(
    url: URI,
    client: OkHttpClient = feedClient,
    totalTimeoutMillis: Long = TOTAL_DOWNLOAD_MILLIS,
): List<CalendarFeedEntry> = withTimeoutOrNull(totalTimeoutMillis) { requestCalendar(url, client) }
    ?: throw CalendarInputException("The calendar download timed out.")

private suspend fun requestCalendar(url: URI, client: OkHttpClient): List<CalendarFeedEntry> {
    var destination = url
    try {
        for (hop in 0..MAX_REDIRECTS) {
            val request = Request.Builder().url(destination.toASCIIString())
                .header("Accept", "application/json, text/json;q=0.9, text/plain;q=0.8")
                .build()
            val entries = client.newCall(request).readResponse { response ->
                when (val status = response.code) {
                    200 -> {
                        val body = response.body ?: throw CalendarInputException("The calendar response is empty.")
                        if (body.contentLength() > MAX_FEED_BYTES) throw oversizedCalendar()
                        parseCalendarFeed(readCalendarText(body.byteStream()))
                    }
                    301, 302, 303, 307, 308 -> {
                        if (hop == MAX_REDIRECTS) throw CalendarInputException("The calendar server redirected too many times.")
                        destination = calendarRedirect(destination, response.header("Location"))
                        null
                    }
                    else -> throw CalendarInputException("The calendar server returned HTTP $status.")
                }
            }
            if (entries != null) return entries
        }
    } catch (_: IOException) {
        throw CalendarInputException("Could not download the calendar. Check the connection and the calendar URL.")
    } catch (_: SecurityException) {
        throw CalendarInputException("Could not connect to the calendar server securely.")
    } catch (_: IllegalArgumentException) {
        throw CalendarInputException("The calendar server returned an invalid HTTPS URL.")
    }
    throw CalendarInputException("Could not download the calendar.")
}

private suspend fun <T> Call.readResponse(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use(read)
            } catch (error: Exception) {
                continuation.resumeWithException(error)
                return
            }
            continuation.resume(result)
        }
    })
}
