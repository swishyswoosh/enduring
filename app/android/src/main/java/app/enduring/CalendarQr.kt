package app.enduring

import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer

internal data class CalendarQr(val url: String, val suggestedName: String)

internal fun parseCalendarQr(payload: String): CalendarQr? {
    val url = try {
        validateCalendarUrl(payload)
    } catch (_: CalendarInputException) {
        return null
    }
    val filename = url.rawPath.substringAfterLast('/')
    val suggestedName = if (filename.endsWith(".json", ignoreCase = true)) {
        filename.dropLast(5).takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9 _-]{0,79}")) }
            ?.replace('-', ' ')?.replace('_', ' ')?.trim()
    } else {
        null
    }
    return CalendarQr(url.toASCIIString(), suggestedName ?: url.host)
}

internal fun decodeCalendarQr(frame: ByteBuffer, width: Int, height: Int, rowStride: Int): String? {
    if (width <= 0 || height <= 0 || rowStride < width) return null
    val requiredBytes = rowStride.toLong() * (height - 1) + width
    if (requiredBytes > frame.remaining()) return null

    val source = frame.duplicate()
    val luminance = ByteArray(width * height)
    if (rowStride == width) {
        source.get(luminance)
    } else {
        val start = source.position()
        for (row in 0 until height) {
            source.position(start + row * rowStride)
            source.get(luminance, row * width, width)
        }
    }

    val image = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(image))).text
    } catch (_: ReaderException) {
        null
    }
}
