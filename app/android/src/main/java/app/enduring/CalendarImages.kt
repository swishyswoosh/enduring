package app.enduring

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request

internal object CalendarImages {
    const val READER_MAX_DIMENSION = 1440
    // Keep bitmaps small enough to pass to launchers through RemoteViews.
    const val WIDGET_MAX_DIMENSION = 320
    private const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
    private const val CACHE_BYTES = 32L * 1024 * 1024
    private val offlineCache = CacheControl.Builder().onlyIfCached()
        .maxStale(30, TimeUnit.DAYS).build()

    @Volatile private var sharedClient: OkHttpClient? = null

    private fun client(context: Context): OkHttpClient = sharedClient ?: synchronized(this) {
        sharedClient ?: OkHttpClient.Builder()
            .cache(Cache(File(context.cacheDir, "calendar-images"), CACHE_BYTES))
            .followSslRedirects(false)
            .callTimeout(8, TimeUnit.SECONDS)
            .build().also { sharedClient = it }
    }

    suspend fun load(context: Context, url: String, maxDimension: Int): Bitmap? {
        val request = try {
            Request.Builder().url(validateCalendarUrl(url).toASCIIString()).build()
        } catch (_: CalendarInputException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val client = client(context)
        return fetch(client, request, maxDimension)
            ?: fetch(client, request.newBuilder().cacheControl(offlineCache).build(), maxDimension)
    }

    private suspend fun fetch(client: OkHttpClient, request: Request, maxDimension: Int): Bitmap? = try {
        client.newCall(request).readResponse { response ->
            val body = response.body
            if (!response.isSuccessful || body == null || body.contentLength() > MAX_IMAGE_BYTES ||
                body.source().request(MAX_IMAGE_BYTES + 1)
            ) {
                null
            } else {
                decode(body.bytes(), maxDimension)
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decode(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val longest = maxOf(options.outWidth, options.outHeight)
        var sampleSize = 1
        while ((longest - 1) / sampleSize >= maxDimension) sampleSize *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
