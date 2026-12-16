package app.enduring

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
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

internal data class CalendarFeed(
    val version: Long?,
    val entries: List<CalendarEntry>,
    val description: String? = null,
) {
    fun entriesByDate(): List<CalendarEntry> =
        entries.sortedWith(compareBy(CalendarEntry::month, CalendarEntry::day))
}

internal data class CalendarValidators(val resourceKey: String, val etag: String?, val lastModified: String?)

internal data class CalendarFeedPayload(
    val feed: CalendarFeed,
    val validators: CalendarValidators?,
)

internal data class CalendarCheck(val payload: CalendarFeedPayload?, val confirmedRoute: CalendarRoute)

private const val HTTP_TIMEOUT_MILLIS = 8_000
internal const val TOTAL_DOWNLOAD_MILLIS = 25_000L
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

// Request gzip explicitly so OkHttp leaves the body compressed.
// Bound the compressed and decompressed bodies even when Content-Length is absent.
internal fun Response.calendarText(): String {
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

internal val feedClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .readTimeout(HTTP_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
    .build()

internal val publicFeedClient = feedClient.forPublicDestinations()

// A 304 still lets a saved LAN calendar record its verified peer.
internal suspend fun downloadCalendar(
    url: URI,
    client: OkHttpClient = feedClient,
    totalTimeoutMillis: Long = TOTAL_DOWNLOAD_MILLIS,
    validators: CalendarValidators? = null,
    route: CalendarRoute = CalendarRoute.VerifyPeer,
): CalendarCheck {
    return withTimeoutOrNull(totalTimeoutMillis) {
        val origin = CalendarOrigin(client, url, route)
        val payload = requestCalendar(url, origin.client, validators, redirectedClient = client)
        CalendarCheck(payload, origin.confirmedRoute)
    } ?: throw CalendarInputException("The calendar download timed out.")
}

private suspend fun requestCalendar(
    url: URI,
    client: OkHttpClient,
    validators: CalendarValidators?,
    redirectedClient: OkHttpClient = client,
): CalendarFeedPayload? {
    var destination = url
    var leftOrigin = false
    val restricted by lazy { if (redirectedClient === feedClient) publicFeedClient else redirectedClient.forPublicDestinations() }
    try {
        for (hop in 0..MAX_REDIRECTS) {
            val resourceKey = calendarResourceKey(destination.toASCIIString())
            val request = buildCalendarRequest(destination, resourceKey, validators)
            val transport = if (leftOrigin) restricted else client
            val response = transport.newCall(request).readResponse {
                it.toDownloadResponse(request, destination, resourceKey, canRedirect = hop < MAX_REDIRECTS)
            }
            when (response) {
                is DownloadResponse.Feed -> return response.payload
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

private fun buildCalendarRequest(
    destination: URI,
    resourceKey: String,
    validators: CalendarValidators?,
): Request = Request.Builder().url(destination.toASCIIString())
    .cacheControl(CacheControl.FORCE_NETWORK)
    .header("Accept", "application/json, text/json;q=0.9, text/plain;q=0.8")
    .header("Accept-Encoding", "gzip")
    .apply {
        // Send validators only for the URL that supplied them.
        if (validators?.resourceKey == resourceKey) {
            val etag = validEntityTag(validators.etag)
            val lastModified = validLastModified(validators.lastModified)
            if (etag != null) header("If-None-Match", etag)
            else if (lastModified != null) header("If-Modified-Since", lastModified)
        }
    }
    .build()

private fun Response.toDownloadResponse(
    request: Request,
    destination: URI,
    resourceKey: String,
    canRedirect: Boolean,
): DownloadResponse = when (code) {
    200 -> DownloadResponse.Feed(
        CalendarFeedPayload(parseCalendarFeed(calendarText()), validators(resourceKey)),
    )
    304 -> {
        if (request.header("If-None-Match") == null && request.header("If-Modified-Since") == null) {
            throw CalendarInputException("The calendar server returned HTTP 304 without a matching local copy.")
        }
        DownloadResponse.Unchanged
    }
    301, 302, 303, 307, 308 -> {
        if (!canRedirect) throw CalendarInputException("The calendar server redirected too many times.")
        DownloadResponse.Redirect(resolveHttpRedirect(destination, header("Location")))
    }
    else -> throw CalendarInputException("The calendar server returned HTTP $code.")
}

private sealed interface DownloadResponse {
    data class Feed(val payload: CalendarFeedPayload) : DownloadResponse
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

// Hash the exact response URL to scope validators and keep query tokens out of storage.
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
