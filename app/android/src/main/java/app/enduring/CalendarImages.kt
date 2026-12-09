package app.enduring

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request

internal object CalendarImages {
    const val READER_MAX_DIMENSION = 1440
    private const val CACHE_BYTES = 32L * 1024 * 1024
    @Volatile private var sharedLoader: CalendarImageLoader? = null

    suspend fun load(context: Context, url: String, maxDimension: Int): Bitmap? {
        val loader = sharedLoader ?: synchronized(this) {
            sharedLoader ?: CalendarImageLoader(OkHttpClient.Builder()
                .cache(Cache(File(context.cacheDir, "calendar-images"), CACHE_BYTES))
                .callTimeout(8, TimeUnit.SECONDS)
                .build()).also { sharedLoader = it }
        }
        return loader.load(url, maxDimension)
    }
}

internal fun widgetImageLimit(displayWidthPx: Int, displayHeightPx: Int, sizeCount: Int): Int {
    // A widget's RemoteViews can use six bytes per display pixel for bitmaps in all size variants.
    // Keep room for both orientations and budget four bytes per pixel of each ARGB bitmap.
    val pixelsPerSize = displayWidthPx.toDouble() * displayHeightPx * 6 / (4.0 * maxOf(2, sizeCount))
    return sqrt(pixelsPerSize).toInt().coerceIn(1, CalendarImages.READER_MAX_DIMENSION)
}

internal class CalendarImageLoader(
    network: OkHttpClient,
    private val overallTimeoutMillis: Long = 12_000L,
) {
    private val client = network.forPublicDestinations()
    private val permits = Semaphore(1)
    private val offline = CacheControl.Builder().onlyIfCached().maxStale(30, TimeUnit.DAYS).build()

    suspend fun load(url: String, maxDimension: Int): Bitmap? {
        require(maxDimension in 1..CalendarImages.READER_MAX_DIMENSION)
        val initial = try {
            validateImageUrl(url)
        } catch (_: CalendarInputException) {
            return null
        }
        var decoded: Bitmap? = null
        try {
            val result = withTimeoutOrNull(overallTimeoutMillis) {
                permits.withPermit {
                    val image = withTimeoutOrNull(8000) { fetch(initial, null) }
                        ?: withTimeoutOrNull(1500) { fetch(initial, offline) } ?: return@withPermit null
                    withContext(Dispatchers.Default) {
                        image.decode(maxDimension).also { decoded = it }
                    }
                }
            }
            if (result != null) decoded = null
            return result
        } finally {
            // Cancellation may prevent a decoded bitmap from reaching the caller.
            decoded?.recycle()
        }
    }

    private suspend fun fetch(initial: URI, cache: CacheControl?): EncodedPicture? {
        var url = initial
        try {
            for (hop in 0..4) {
                val request = Request.Builder().url(url.toASCIIString())
                    .header("Accept-Encoding", "identity")
                    .apply { if (cache != null) cacheControl(cache) }.build()
                var next: URI? = null
                val image = client.newCall(request).readResponse { response ->
                    val body = response.body
                    when (response.code) {
                        301, 302, 303, 307, 308 -> {
                            if (hop < 4) next = requirePublicHost(calendarRedirect(url, response.header("Location")))
                            null
                        }
                        200 -> {
                            val encoding = response.header("Content-Encoding")
                            val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
                            if (encoding != null && !encoding.equals("identity", true) ||
                                type != null && type !in imageTypes && type != "application/octet-stream" ||
                                body.contentLength() > MAX_IMAGE_BYTES || body.source().request(MAX_IMAGE_BYTES + 1)
                            ) null else EncodedPicture(body.bytes(), type)
                        }
                        else -> null
                    }
                }
                url = next ?: return image
            }
        } catch (_: IOException) {
            return null
        } catch (_: CalendarInputException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        return null
    }
}

private const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
private val imageTypes = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
// Older system libwebp Huffman decoders are vulnerable even for a small lossless bitstream
// (CVE-2023-4863). Compressed alpha uses the same decoder inside an otherwise lossy picture.
internal fun patchedWebpDecoder(patchLevel: String?): Boolean = try {
    patchLevel != null && !LocalDate.parse(patchLevel).isBefore(LocalDate.of(2023, 10, 6))
} catch (_: DateTimeParseException) {
    false
}

private class EncodedPicture(val bytes: ByteArray, val contentType: String?) {
    fun decode(maxDimension: Int): Bitmap? {
        val raster = prepareCalendarRaster(bytes, patchedWebpDecoder(Build.VERSION.SECURITY_PATCH)) ?: return null
        val format = raster.mime
        val data = raster.bytes
        if (contentType != null && contentType != "application/octet-stream" && contentType != format) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outMimeType != format || options.outWidth != raster.width || options.outHeight != raster.height) return null

        val longest = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while ((longest - 1) / sample >= maxDimension) sample *= 2
        options.inJustDecodeBounds = false
        options.inScaled = false
        options.inSampleSize = sample
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        if (bitmap.width > maxDimension || bitmap.height > maxDimension ||
            bitmap.allocationByteCount > maxDimension * maxDimension * 4) {
            bitmap.recycle()
            return null
        }
        return bitmap
    }
}
