package app.enduring

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.*
import org.junit.Test

class CalendarRasterTest {
    private fun compressed(bytes: ByteArray) = ByteArrayOutputStream().use { output ->
        DeflaterOutputStream(output).use { it.write(bytes) }
        output.toByteArray()
    }

    private fun chunk(type: String, payload: ByteArray) = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(payload.size)
            out.writeBytes(type)
            out.write(payload)
            out.writeInt(CRC32().apply { update(type.toByteArray()); update(payload) }.value.toInt())
        }
        bytes.toByteArray()
    }

    private val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val header = chunk("IHDR", byteArrayOf(0,0,0,32, 0,0,0,32, 8,2,0,0,0))
    private val end = chunk("IEND", byteArrayOf())
    private fun pixels(scanlines: Int) = chunk("IDAT", compressed(ByteArray(97 * scanlines)))

    @Test fun pngMetadataNeverReachesTheNativeDecoder() {
        val profile = compressed(ByteArray(768_000) { 65 })
        val metadata = chunk("zTXt", byteArrayOf(97, 0, 0) + profile)
        val clean = signature + header + pixels(32) + end
        val supplied = ByteArrayOutputStream().apply {
            write(signature); write(header); repeat(64) { write(metadata) }; write(pixels(32)); write(end)
        }.toByteArray()
        assertArrayEquals(clean, prepareCalendarRaster(supplied)?.bytes)
    }

    @Test fun rejectsTruncatedOrOverinflatedPixelsAndBytesAfterThePngEnd() {
        for (rows in listOf(0, 1, 31, 33)) {
            assertNull(prepareCalendarRaster(signature + header + pixels(rows) + end))
        }
        assertNull(prepareCalendarRaster(signature + header + pixels(32) + end + byteArrayOf(1, 2) + end))
    }

    @Test fun fullSizeInterlacedWorkingBufferMustFitBeforeDecoding() {
        val huge = chunk("IHDR", byteArrayOf(0,0,16,0, 0,0,16,0, 16,6,0,0,1))
        assertNull(prepareCalendarRaster(signature + huge + pixels(32) + end))
    }

    // Build JPEG frame and scan headers without compressed pixels.
    private fun jpegHeader(frame: Int, scans: List<List<Int>>): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeShort(0xffd8)
            val dimension = 4096
            val frameComponentCount = 3
            out.writeShort(0xff00 or frame)
            out.writeShort(17)
            out.writeByte(8)
            out.writeShort(dimension)
            out.writeShort(dimension)
            out.writeByte(frameComponentCount)
            for (id in 1..frameComponentCount) {
                out.writeByte(id)
                out.writeByte(0x11)
                out.writeByte(0)
            }
            for (components in scans) {
                out.writeShort(0xffda)
                out.writeShort(6 + 2 * components.size)
                out.writeByte(components.size)
                for (id in components) {
                    out.writeByte(id)
                    out.writeByte(0)
                }
                out.write(byteArrayOf(0, 63, 0))
            }
            out.writeShort(0xffd9)
        }
        bytes.toByteArray()
    }

    @Test fun largeComponentSeparatedAndProgressiveJpegsAreRejectedBeforeAllocation() {
        val together = listOf(listOf(1, 2, 3))
        assertNotNull(prepareCalendarRaster(jpegHeader(0xc0, together)))
        assertNull(prepareCalendarRaster(jpegHeader(0xc0, listOf(listOf(1), listOf(2), listOf(3)))))
        assertNull(prepareCalendarRaster(jpegHeader(0xc2, together)))
    }

    @Test fun losslessWebpSourceSizeIsCheckedEvenForAWidgetThumbnail() {
        fun header(size: Int) = java.nio.ByteBuffer.allocate(26).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(18).put("WEBPVP8L".toByteArray()).putInt(5)
            .put(0x2f).putInt((size - 1) or ((size - 1) shl 14)).put(0).array()
        assertNull(prepareCalendarRaster(header(128), patchedWebpDecoder("2023-10-05")))
        assertNull(prepareCalendarRaster(header(128), patchedWebpDecoder("unknown")))
        assertNotNull(prepareCalendarRaster(header(128), patchedWebpDecoder("2023-10-06")))
        assertNull(prepareCalendarRaster(header(4096), patchedWebpDecoder("2025-05-01")))
    }
}
