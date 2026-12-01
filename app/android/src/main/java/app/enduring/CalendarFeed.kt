package app.enduring

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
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
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class CalendarInputException internal constructor(message: String) : Exception(message)

internal data class CalendarFeedEntry(
    val month: Int,
    val day: Int,
    val body: String,
    val citation: String?,
    val imageUrl: String?,
)

internal data class CalendarFeed(val version: Long?, val entries: List<CalendarFeedEntry>) {
    fun entriesByDate(): List<CalendarFeedEntry> =
        entries.sortedWith(compareBy(CalendarFeedEntry::month, CalendarFeedEntry::day))
}

internal data class CalendarValidators(val resourceKey: String, val etag: String?, val lastModified: String?)

internal data class DownloadedCalendar(val feed: CalendarFeed, val validators: CalendarValidators?)

private val integerLiteral = Regex("-?(?:0|[1-9][0-9]*)")
private val entryFields = setOf("month", "day", "excerpt", "citation", "image")

internal fun parseCalendarFeed(text: String): CalendarFeed {
    rejectLiteralControlCharacters(text)
    val root = try {
        Json.parseToJsonElement(text.removePrefix("\uFEFF"))
    } catch (_: SerializationException) {
        throw invalidCalendarFormat()
    }
    return when (root) {
        is JsonArray -> CalendarFeed(null, parseEntries(root))
        is JsonObject -> {
            val version = (root["version"] as? JsonPrimitive)
                ?.takeUnless { it.isString }?.content?.takeIf(integerLiteral::matches)
                ?.toLongOrNull()?.takeIf { it > 0 }
                ?: throw CalendarInputException("The calendar version must be a positive integer.")
            val entries = root["entries"] as? JsonArray ?: throw invalidCalendarFormat()
            CalendarFeed(version, parseEntries(entries))
        }
        else -> throw invalidCalendarFormat()
    }
}

private fun invalidCalendarFormat() =
    CalendarInputException("Use a JSON array of entries or a JSON object with a version and entries.")

private fun parseEntries(entries: JsonArray): List<CalendarFeedEntry> {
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
        val imageUrl = entry["image"]?.let { value ->
            val image = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw invalidImageUrl(row)
            try {
                validateCalendarUrl(image).toASCIIString()
            } catch (_: CalendarInputException) {
                throw invalidImageUrl(row)
            }
        }
        val body = entry["excerpt"]?.let { value ->
            (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw CalendarInputException("The excerpt in entry $row must be text.")
        }.orEmpty()
        if (body.isBlank() && imageUrl == null) {
            throw CalendarInputException("Entry $row needs an excerpt or an image.")
        }
        val citation = entry["citation"]?.let {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
                ?: throw CalendarInputException("The citation in entry $row must be text.")
        }
        CalendarFeedEntry(month, day, body.takeUnless(String::isBlank).orEmpty(), citation, imageUrl)
    }
}

private fun invalidImageUrl(row: Int) =
    CalendarInputException("The image in entry $row must be a direct HTTP(S) URL.")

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

internal fun validateCalendarUrl(value: String, allowHttp: Boolean = true): URI {
    val url = try {
        URI(value.trim())
    } catch (_: URISyntaxException) {
        null
    }
    val permittedScheme = url?.scheme.equals("https", ignoreCase = true) ||
        (allowHttp && url?.scheme.equals("http", ignoreCase = true))
    if (url == null || !permittedScheme || url.host.isNullOrEmpty() ||
        url.rawUserInfo != null || url.rawFragment != null || (url.port != -1 && url.port !in 1..65535)
    ) {
        val schemes = if (allowHttp) "HTTP(S)" else "HTTPS"
        throw CalendarInputException("Enter a valid $schemes URL without a fragment or a username and password.")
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
        return validateCalendarUrl(resolved, allowHttp = current.scheme.equals("http", ignoreCase = true))
    } catch (_: IllegalArgumentException) {
        throw CalendarInputException("The calendar server returned an invalid redirect.")
    } catch (_: CalendarInputException) {
        throw CalendarInputException("The calendar server redirected to a URL this feed cannot use.")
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

// A null result means the server confirmed the downloaded representation is still current.
internal suspend fun downloadCalendar(
    url: URI,
    client: OkHttpClient = feedClient,
    totalTimeoutMillis: Long = TOTAL_DOWNLOAD_MILLIS,
    validators: CalendarValidators? = null,
): DownloadedCalendar? {
    val result = withTimeoutOrNull(totalTimeoutMillis) {
        // Wrap the nullable response so a 304 can be distinguished from a timeout.
        CompletedDownload(requestCalendar(url, client, validators))
    } ?: throw CalendarInputException("The calendar download timed out.")
    return result.calendar
}

private data class CompletedDownload(val calendar: DownloadedCalendar?)

private const val MINDFULNESS_REPOSITORY_ID = 1478838228L
private const val MINDFULNESS_OWNER_ID = 5091566L
private const val MINDFULNESS_REPOSITORY = "https://api.github.com/repositories/$MINDFULNESS_REPOSITORY_ID"
private const val MINDFULNESS_FEED =
    "$MINDFULNESS_REPOSITORY/contents/data/calendars/Mindfulness/Mindfulness.json?ref=main"

internal suspend fun downloadMindfulness(
    validators: CalendarValidators? = null,
    client: OkHttpClient = feedClient,
): DownloadedCalendar? {
    val result = withTimeoutOrNull(TOTAL_DOWNLOAD_MILLIS) {
        verifyMindfulnessRepository(client)
        val calendar = requestCalendar(
            URI(MINDFULNESS_FEED), client, validators,
            allowRedirects = false,
            accept = "application/vnd.github.raw+json",
        )
        verifyMindfulnessRepository(client)
        CompletedDownload(calendar)
    } ?: throw CalendarInputException("The Mindfulness update timed out.")
    return result.calendar
}

private suspend fun verifyMindfulnessRepository(client: OkHttpClient) {
    val request = Request.Builder().url(MINDFULNESS_REPOSITORY)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .header("Accept", "application/vnd.github+json")
        .build()
    val metadata = try {
        client.newCall(request).readResponse { response ->
            val body = response.body
            if (response.code != 200 || response.request.url != request.url || body == null) {
                throw CalendarInputException("Could not verify the Mindfulness repository.")
            }
            Json.parseToJsonElement(readCalendarText(body.byteStream())) as? JsonObject
        }
    } catch (_: IOException) {
        throw CalendarInputException("Could not verify the Mindfulness repository.")
    } catch (_: SerializationException) {
        throw CalendarInputException("Could not verify the Mindfulness repository.")
    }
    val owner = metadata?.get("owner") as? JsonObject
    if (metadata?.get("id") != JsonPrimitive(MINDFULNESS_REPOSITORY_ID) ||
        owner?.get("id") != JsonPrimitive(MINDFULNESS_OWNER_ID)
    ) {
        throw CalendarInputException("The Mindfulness repository or owner could not be verified.")
    }
}

private suspend fun requestCalendar(
    url: URI,
    client: OkHttpClient,
    validators: CalendarValidators?,
    allowRedirects: Boolean = true,
    accept: String = "application/json, text/json;q=0.9, text/plain;q=0.8",
): DownloadedCalendar? {
    var destination = url
    try {
        for (hop in 0..MAX_REDIRECTS) {
            val resourceKey = calendarResourceKey(destination.toASCIIString())
            val request = Request.Builder().url(destination.toASCIIString())
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Accept", accept)
                .apply {
                    // A redirect can point to a different edition or release.
                    if (validators?.resourceKey == resourceKey) {
                        val etag = validators.etag
                        val lastModified = validators.lastModified
                        if (etag != null) header("If-None-Match", etag)
                        else if (lastModified != null) header("If-Modified-Since", lastModified)
                    }
                }.build()
            val response = client.newCall(request).readResponse { response ->
                if (!allowRedirects && response.request.url != request.url) {
                    throw CalendarInputException("The Mindfulness feed redirected unexpectedly.")
                }
                when (val status = response.code) {
                    200 -> {
                        val body = response.body ?: throw CalendarInputException("The calendar response is empty.")
                        if (body.contentLength() > MAX_FEED_BYTES) throw oversizedCalendar()
                        DownloadResponse.Feed(DownloadedCalendar(
                            parseCalendarFeed(readCalendarText(body.byteStream())),
                            response.validators(resourceKey),
                        ))
                    }
                    304 -> {
                        if (request.header("If-None-Match") == null && request.header("If-Modified-Since") == null) {
                            throw CalendarInputException("The calendar server returned HTTP 304 without a matching local copy.")
                        }
                        DownloadResponse.Unchanged
                    }
                    301, 302, 303, 307, 308 -> {
                        if (!allowRedirects) throw CalendarInputException("The Mindfulness feed redirected unexpectedly.")
                        if (hop == MAX_REDIRECTS) throw CalendarInputException("The calendar server redirected too many times.")
                        DownloadResponse.Redirect(calendarRedirect(destination, response.header("Location")))
                    }
                    else -> throw CalendarInputException("The calendar server returned HTTP $status.")
                }
            }
            when (response) {
                is DownloadResponse.Feed -> return response.calendar
                DownloadResponse.Unchanged -> return null
                is DownloadResponse.Redirect -> destination = response.destination
            }
        }
    } catch (_: IOException) {
        throw CalendarInputException("Could not download the calendar. Check the connection and the calendar URL.")
    } catch (_: SecurityException) {
        throw CalendarInputException("Could not connect to the calendar server securely.")
    } catch (_: IllegalArgumentException) {
        throw CalendarInputException("The calendar server returned an invalid URL.")
    }
    throw CalendarInputException("Could not download the calendar.")
}

private sealed interface DownloadResponse {
    data class Feed(val calendar: DownloadedCalendar) : DownloadResponse
    data object Unchanged : DownloadResponse
    data class Redirect(val destination: URI) : DownloadResponse
}

private val entityTag = Regex("""(?:W/)?"[!#-~]*"""")

private fun Response.validators(resourceKey: String): CalendarValidators? {
    val etag = header("ETag")?.takeIf(entityTag::matches)
    val lastModified = header("Last-Modified")?.takeIf { it.isNotBlank() && it.all { char -> char in ' '..'~' } }
    return if (etag == null && lastModified == null) null else CalendarValidators(resourceKey, etag, lastModified)
}

// Scope validators to the exact response URL without saving redirect URLs or their tokens.
internal fun calendarResourceKey(url: String): String =
    MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal suspend fun <T> Call.readResponse(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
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
