package app.enduring

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okio.GzipSource
import okio.buffer

class CalendarInputException internal constructor(message: String) : Exception(message)

internal data class CalendarFeedEntry(
    val month: Int,
    val day: Int,
    val body: String,
    val citation: String?,
    val imageUrl: String?,
)

internal data class CalendarFeed(
    val version: Long?,
    val entries: List<CalendarFeedEntry>,
    val description: String? = null,
) {
    fun entriesByDate(): List<CalendarFeedEntry> =
        entries.sortedWith(compareBy(CalendarFeedEntry::month, CalendarFeedEntry::day))
}

internal data class CalendarValidators(val resourceKey: String, val etag: String?, val lastModified: String?)

internal data class DownloadedCalendar(
    val feed: CalendarFeed,
    val validators: CalendarValidators?,
)

internal data class CalendarCheck(val calendar: DownloadedCalendar?, val connectedPrivatePeer: String = "")

internal fun validateCalendarUrl(value: String, allowHttp: Boolean = true, allowFragment: Boolean = false): URI {
    val url = try {
        value.takeIf { it.length <= MAX_URL_LENGTH }?.let { URI(it.trim()) }
    } catch (_: URISyntaxException) {
        null
    }
    val permittedScheme = url?.scheme.equals("https", ignoreCase = true) ||
        (allowHttp && url?.scheme.equals("http", ignoreCase = true))
    if (url == null || !permittedScheme || url.host.isNullOrEmpty() ||
        url.rawUserInfo != null || (!allowFragment && url.rawFragment != null) ||
        url.toASCIIString().length > MAX_URL_LENGTH || (url.port != -1 && url.port !in 1..65535)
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

private const val HTTP_TIMEOUT_MILLIS = 8_000
private const val TOTAL_DOWNLOAD_MILLIS = 25_000L
private const val MAX_REDIRECTS = 4

private fun readCalendarBytes(stream: InputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = stream.read(buffer)
        if (count == -1) break
        if (output.size() + count > MAX_FEED_BYTES) throw oversizedCalendar()
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

internal fun readCalendarText(stream: InputStream): String {
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(readCalendarBytes(stream))).toString()
    } catch (_: CharacterCodingException) {
        throw CalendarInputException("The calendar must use UTF-8 text.")
    }
}

// Request gzip explicitly so OkHttp leaves the wire bytes intact. Both compressed headers
// and decompressed data must fit the feed budget, including responses without Content-Length.
private fun Response.calendarText(): String {
    if (body.contentLength() > MAX_FEED_BYTES) throw oversizedCalendar()
    val stream = body.byteStream()
    return when {
        header("Content-Encoding").equals("gzip", true) ->
            GzipSource(Buffer().write(readCalendarBytes(stream))).buffer().inputStream().use(::readCalendarText)
        header("Content-Encoding") == null || header("Content-Encoding").equals("identity", true) ->
            readCalendarText(stream)
        else -> throw CalendarInputException("The calendar uses an unsupported content encoding.")
    }
}

private fun oversizedCalendar() = CalendarInputException("The calendar exceeds the 2 MB download limit.")

private val feedClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .readTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .build()

private val publicFeedClient = feedClient.forPublicDestinations()

// A 304 still confirms the peer of the selected origin, even though it carries no new calendar.
internal suspend fun downloadCalendar(
    url: URI,
    client: OkHttpClient = feedClient,
    totalTimeoutMillis: Long = TOTAL_DOWNLOAD_MILLIS,
    validators: CalendarValidators? = null,
    privatePeer: String? = null,
): CalendarCheck {
    return withTimeoutOrNull(totalTimeoutMillis) {
        val origin = CalendarOrigin(client, url, privatePeer)
        val calendar = requestCalendar(url, origin.client, validators, redirectedClient = client)
        CalendarCheck(calendar, origin.connectedPrivatePeer)
    } ?: throw CalendarInputException("The calendar download timed out.")
}

internal const val ENDURING_REPOSITORY_NAME = "swishyswoosh/enduring"
internal const val ENDURING_MINDFULNESS_PATH = "data/calendars/Mindfulness/Mindfulness.json"
private const val ENDURING_REPOSITORY_ID = 1478838228L
private const val ENDURING_OWNER_ID = 5091566L
private const val ENDURING_REPOSITORY = "https://api.github.com/repositories/$ENDURING_REPOSITORY_ID"
private const val MINDFULNESS_FEED = "$ENDURING_REPOSITORY/contents/$ENDURING_MINDFULNESS_PATH?ref=main"

internal suspend fun downloadOfficialCalendars(client: OkHttpClient = publicFeedClient): List<OfficialCalendar> {
    return try {
        withTimeoutOrNull(TOTAL_DOWNLOAD_MILLIS) {
            val repository = requestEnduringJson(client, ENDURING_REPOSITORY)
            if (!matchesRepository(repository, ENDURING_REPOSITORY_ID, ENDURING_OWNER_ID, ENDURING_REPOSITORY_NAME)) {
                throw CalendarInputException("Couldn’t verify the Enduring repository.")
            }
            parseOfficialCalendarTree(requestEnduringJson(client, "$ENDURING_REPOSITORY/git/trees/main?recursive=1"))
        } ?: throw CalendarInputException("The Enduring calendar list timed out.")
    } catch (_: IOException) {
        throw CalendarInputException("Couldn’t load Enduring calendars.")
    }
}

internal suspend fun downloadMindfulness(
    validators: CalendarValidators? = null,
    client: OkHttpClient = publicFeedClient,
): CalendarCheck {
    return withTimeoutOrNull(TOTAL_DOWNLOAD_MILLIS) {
        verifyMindfulnessRepository(client)
        val calendar = requestCalendar(
            URI(MINDFULNESS_FEED), client, validators,
            allowRedirects = false,
            accept = "application/vnd.github.raw+json",
        )
        verifyMindfulnessRepository(client)
        CalendarCheck(calendar)
    } ?: throw CalendarInputException("The Mindfulness update timed out.")
}

private suspend fun verifyMindfulnessRepository(client: OkHttpClient) {
    val matches = try {
        val repository = requestEnduringJson(client, ENDURING_REPOSITORY)
        matchesRepository(repository, ENDURING_REPOSITORY_ID, ENDURING_OWNER_ID)
    } catch (_: IOException) {
        throw CalendarInputException("Could not verify the Mindfulness repository.")
    } catch (_: CalendarInputException) {
        throw CalendarInputException("Could not verify the Mindfulness repository.")
    }
    if (!matches) {
        throw CalendarInputException("The Mindfulness repository or owner could not be verified.")
    }
}

private suspend fun requestEnduringJson(client: OkHttpClient, url: String): String {
    val request = Request.Builder().url(url)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .header("Accept", "application/vnd.github+json")
        .header("Accept-Encoding", "gzip")
        .build()
    return client.newCall(request).readResponse { response ->
        if (response.code != 200 || response.request.url != request.url) {
            throw CalendarInputException("Couldn’t load Enduring calendars.")
        }
        response.calendarText()
    }
}

private suspend fun requestCalendar(
    url: URI,
    client: OkHttpClient,
    validators: CalendarValidators?,
    allowRedirects: Boolean = true,
    accept: String = "application/json, text/json;q=0.9, text/plain;q=0.8",
    redirectedClient: OkHttpClient = client,
): DownloadedCalendar? {
    var destination = url
    var leftOrigin = false
    val restricted by lazy { if (redirectedClient === feedClient) publicFeedClient else redirectedClient.forPublicDestinations() }
    try {
        for (hop in 0..MAX_REDIRECTS) {
            val resourceKey = calendarResourceKey(destination.toASCIIString())
            val request = Request.Builder().url(destination.toASCIIString())
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Accept", accept)
                .header("Accept-Encoding", "gzip")
                .apply {
                    // A redirect can point to a different edition or release.
                    if (validators?.resourceKey == resourceKey) {
                        val etag = validEntityTag(validators.etag)
                        val lastModified = validLastModified(validators.lastModified)
                        if (etag != null) header("If-None-Match", etag)
                        else if (lastModified != null) header("If-Modified-Since", lastModified)
                    }
                }.build()
            val transport = if (leftOrigin) restricted else client
            val response = transport.newCall(request).readResponse { response ->
                if (!allowRedirects && response.request.url != request.url) {
                    throw CalendarInputException("The Mindfulness feed redirected unexpectedly.")
                }
                when (val status = response.code) {
                    200 -> {
                        DownloadResponse.Feed(DownloadedCalendar(
                            parseCalendarFeed(response.calendarText()),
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
                is DownloadResponse.Redirect -> {
                    destination = response.destination
                    if (!url.sameOrigin(destination)) leftOrigin = true
                    if (leftOrigin) requirePublicHost(destination)
                }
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

private fun validEntityTag(value: String?) = value?.takeIf { it.length <= 1024 && entityTag.matches(it) }
private fun validLastModified(value: String?) = value?.takeIf {
    it.length <= 128 && it.isNotBlank() && it.all { char -> char in ' '..'~' }
}

private fun Response.validators(resourceKey: String): CalendarValidators? {
    val etag = validEntityTag(header("ETag"))
    val lastModified = validLastModified(header("Last-Modified"))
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
