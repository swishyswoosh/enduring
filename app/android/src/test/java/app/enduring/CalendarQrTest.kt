package app.enduring

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalendarQrTest {
    @Test
    fun acceptsPlainHttpAndHttpsUrlsWithTheirQueryIntact() {
        for (scheme in listOf("http", "https")) {
            val url = "$scheme://example.org/calendar/My-Calendar.json?key=a%2Bb&v=2"
            assertEquals(CalendarQr(url, "My Calendar"), parseCalendarQr(url))
        }
        assertEquals(CalendarQr("https://example.org", "example.org"), parseCalendarQr("https://example.org"))
        assertEquals("https://example.org/feed", parseCalendarQr("https://example.org/feed")?.url)
    }

    @Test
    fun rejectsOtherQrPayloadsAndInvalidCalendarUrls() {
        for (payload in listOf(
            "A plain message", "Open https://example.org/calendar", "www.example.org/feed",
            "enduring://calendar?url=https://example.org/feed", "file:///calendar.json",
            "https://user:pass@example.org/feed", "http://example.org/feed#fragment", "https://",
        )) {
            assertNull(payload, parseCalendarQr(payload))
        }
    }

    @Test
    fun decodesQrFromCameraLuminanceWithPaddedRows() {
        val url = "https://example.org/calendar.json?v=2"
        val size = 320
        val stride = size + 16
        val offset = 5
        val qr = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size)
        val pixels = ByteArray(offset + stride * (size - 1) + size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[offset + y * stride + x] = if (qr[x, y]) 0 else 0xff.toByte()
            }
        }
        val frame = ByteBuffer.wrap(pixels).apply { position(offset) }
        assertEquals(url, decodeCalendarQr(frame, size, size, stride))
        assertEquals(offset, frame.position())
        assertNull(decodeCalendarQr(frame, size, size, size - 1))
        assertNull(decodeCalendarQr(ByteBuffer.allocate(3), size, size, stride))
    }

    @Test
    fun ignoresAFrameWithoutQrCode() {
        val size = 320
        val frame = ByteBuffer.wrap(ByteArray(size * size) { 0xff.toByte() })
        assertNull(decodeCalendarQr(frame, size, size, size))
    }
}
