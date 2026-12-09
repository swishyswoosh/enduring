package app.enduring

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 29], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarImageSecurityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.MAGENTA)
            return ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun readerAndWidgetCannotContactAServiceOnThePhone() = runBlocking {
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            val hit = AtomicBoolean(false)
            val picture = png(2, 3)
            server.soTimeout = 1400
            val listener = thread {
                try {
                    repeat(2) {
                        server.accept().use { socket ->
                            hit.set(true)
                            val reply = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${picture.size}\r\nConnection: close\r\n\r\n"
                            socket.getOutputStream().write(reply.toByteArray() + picture)
                        }
                    }
                } catch (_: SocketTimeoutException) { }
            }
            val url = "http://127.0.0.1:${server.localPort}/image.png"
            try {
                val widgetLimit = widgetImageLimit(1080, 2400, sizeCount = 2)
                for (size in listOf(CalendarImages.READER_MAX_DIMENSION, widgetLimit)) {
                    assertNull(CalendarImages.load(context, url, size))
                }
                assertFalse(hit.get())
            } finally {
                listener.join(3000)
            }
        }
    }

    private val publicUrl = "https://pictures.example.org/today"
    private fun loader(reply: (Request) -> Response.Builder): CalendarImageLoader =
        CalendarImageLoader(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            reply(request).request(request).protocol(Protocol.HTTP_1_1).message("Test response").build()
        }.build())

    private fun picture(bytes: ByteArray, type: String) = Response.Builder().code(200)
        .body(bytes.toResponseBody(type.toMediaType()))

    @Test fun queuedImageUsesTheOriginalDeadline() = runBlocking {
        val bytes = png(2, 3)
        val firstStarted = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.query == "first") firstStarted.countDown()
            Thread.sleep(950)
            picture(bytes, "image/png").request(request).protocol(Protocol.HTTP_1_1).message("Test response").build()
        }.build()
        val loader = CalendarImageLoader(client, overallTimeoutMillis = 1500L)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            loader.load("$publicUrl?first", 320)
        }
        assertTrue(withContext(Dispatchers.IO) { firstStarted.await(2, TimeUnit.SECONDS) })
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            loader.load("$publicUrl?queued", 320)
        }
        requireNotNull(first.await()).recycle()
        val second = queued.await()
        second?.recycle()
        assertNull(second)
    }

    @Test fun bothSurfacesRenderPublicPicturesAtTheirOwnSize() = runBlocking {
        val bytes = png(1600, 800)
        val images = loader { picture(bytes, "application/octet-stream") }
        for ((target, want) in listOf(1440 to 800, 320 to 200)) {
            val bitmap = requireNotNull(images.load(publicUrl, target))
            try {
                assertEquals(want, bitmap.width)
                assertEquals(want / 2, bitmap.height)
                assertEquals(Color.MAGENTA, bitmap.getPixel(0, 0))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun rejectsInvalidFilesActiveContentAndOversizedSourceDimensions() = runBlocking {
        val png = png(2, 3)
        val badDimensions = png.copyOf().also {
            // Change IHDR dimensions and CRC without allocating a huge test bitmap.
            java.nio.ByteBuffer.wrap(it).putInt(16, 8192).putInt(20, 8192)
            val crc = java.util.zip.CRC32().apply { update(it, 12, 17) }
            java.nio.ByteBuffer.wrap(it).putInt(29, crc.value.toInt())
        }
        val cases = listOf(
            png to "text/html", png to "image/jpeg", png.copyOf(30) to "image/png",
            "<svg onload='alert(1)'/>".toByteArray() to "image/png",
            badDimensions to "image/png", png(8193, 2) to "image/png",
        )
        for ((bytes, type) in cases) {
            assertNull(loader { picture(bytes, type) }.load(publicUrl, 320))
        }
    }

    @Test fun streamedImageCannotExceedTheByteLimitWithAnUnknownLength() = runBlocking {
        val body = object : ResponseBody() {
            override fun contentType() = "image/png".toMediaType()
            override fun contentLength() = -1L
            private val data = Buffer().write(ByteArray(8 * 1024 * 1024 + 1))
            override fun source() = data
        }
        assertNull(loader { Response.Builder().code(200).body(body) }.load(publicUrl, 320))
    }

    @Test fun imageRedirectsRecheckDestinationAndNeverDowngradeHttps() = runBlocking {
        val bytes = png(2, 3)
        for (location in listOf("https://127.0.0.1/private", "http://pictures.example.org/downgrade",
            "file:///private", "https://account:token@other.example.org/photo")) {
            var followed = false
            val images = loader { request ->
                if (request.url.toString() == publicUrl) {
                    Response.Builder().code(302).header("Location", location).body("".toResponseBody())
                } else {
                    followed = true
                    picture(bytes, "image/png")
                }
            }
            assertNull(images.load(publicUrl, 320))
            assertFalse(followed)
        }
        val redirected = loader { request ->
            if (request.url.toString() == publicUrl)
                Response.Builder().code(302).header("Location", "https://cdn.example.org/img").body("".toResponseBody())
            else picture(bytes, "image/png")
        }
        val bitmap = requireNotNull(redirected.load(publicUrl, 320))
        assertEquals(2, bitmap.width)
        bitmap.recycle()
    }

    @Suppress("DEPRECATION")
    @Test fun decodesOrdinaryJpegGifAndStillWebpPictures() = runBlocking {
        val source = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.MAGENTA)
        val jpeg = ByteArrayOutputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 90, it); it.toByteArray() }
        val webp = ByteArrayOutputStream().use { source.compress(Bitmap.CompressFormat.WEBP, 90, it); it.toByteArray() }
        source.recycle()
        val gif = java.util.Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==")
        for ((bytes, type, width) in listOf(Triple(jpeg, "image/jpeg", 7), Triple(webp, "image/webp", 7),
            Triple(gif, "image/gif", 1))) {
            val image = requireNotNull(loader { picture(bytes, type) }.load(publicUrl, 320)) { type }
            assertEquals(width, image.width)
            image.recycle()
        }
    }

    @Test fun protectedPictureRequestsCannotBypassAConfiguredProxy() = runBlocking {
        var selections = 0
        var routes = 0
        val selector = object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> {
                selections++
                return listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", 9)))
            }
            override fun connectFailed(uri: java.net.URI, address: java.net.SocketAddress, error: java.io.IOException) = Unit
        }
        val client = OkHttpClient.Builder().proxySelector(selector).eventListener(object : okhttp3.EventListener() {
            override fun connectStart(call: okhttp3.Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy) {
                routes++
            }
        }).build()
        assertNull(CalendarImageLoader(client).load(publicUrl, 320))
        assertTrue(selections > 0)
        assertEquals(0, routes)
    }
}
