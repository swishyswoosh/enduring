package app.enduring

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal data class CalendarRaster(val bytes: ByteArray, val mime: String, val width: Int, val height: Int)

private const val MAX_PIXELS = 16_777_216
// Some codecs allocate a full source-sized working image even when asked for a thumbnail.
private const val BUFFERED_PIXELS = 4_194_304
private const val MAX_CHUNKS = 4096
private fun validSize(w: Int, h: Int) = w in 1..8192 && h in 1..8192 && w.toLong() * h <= MAX_PIXELS
private fun ByteArray.u(i: Int) = this[i].toInt() and 255
private fun ByteArray.be16(i: Int) = (u(i) shl 8) or u(i + 1)
private fun ByteArray.be32(i: Int) = (be16(i) shl 16) or be16(i + 2)
private fun ByteArray.le16(i: Int) = u(i) or (u(i + 1) shl 8)
private fun ByteArray.le24(i: Int) = le16(i) or (u(i + 2) shl 16)
private fun ByteArray.le32(i: Int) = le24(i) or (u(i + 3) shl 24)
private fun ByteArray.ascii(i: Int, text: String) =
    i >= 0 && i <= size - text.length && text.indices.all { u(i + it) == text[it].code }

private class ImageBytes(private val original: ByteArray) {
    private var output: ByteArrayOutputStream? = null
    private var start = 0
    fun omit(from: Int, until: Int) {
        val copy = output ?: ByteArrayOutputStream().also { output = it }
        copy.write(original, start, from - start)
        start = until
    }
    fun finish(): ByteArray {
        val copy = output ?: return original
        copy.write(original, start, original.size - start)
        return copy.toByteArray()
    }
}

internal fun prepareCalendarRaster(bytes: ByteArray, allowLosslessWebp: Boolean = false): CalendarRaster? = when {
    bytes.size >= 33 && bytes.u(0) == 137 && bytes.ascii(1, "PNG\r\n\u001a\n") -> bytes.png()
    bytes.size >= 4 && bytes.be16(0) == 0xffd8 -> bytes.jpeg()
    bytes.size >= 14 && (bytes.ascii(0, "GIF87a") || bytes.ascii(0, "GIF89a")) -> bytes.gif()
    bytes.size >= 20 && bytes.ascii(0, "RIFF") && bytes.ascii(8, "WEBP") -> bytes.webp(allowLosslessWebp)
    else -> null
}

// Adam7 scanlines include a filter byte and are padded to a whole byte in each pass.
private fun pngScanBytes(w: Int, h: Int, bits: Int, interlaced: Boolean): Long {
    fun pass(x: Int, y: Int, dx: Int, dy: Int): Long {
        if (w <= x || h <= y) return 0
        val columns = (w - x + dx - 1) / dx
        val rows = (h - y + dy - 1) / dy
        return rows * (1L + (columns * bits + 7) / 8)
    }
    return if (interlaced) pass(0, 0, 8, 8) + pass(4, 0, 8, 8) + pass(0, 4, 4, 8) + pass(2, 0, 4, 4) +
        pass(0, 2, 2, 4) + pass(1, 0, 2, 2) + pass(0, 1, 1, 2) else pass(0, 0, 1, 1)
}

private fun ByteArray.png(): CalendarRaster? {
    if (be32(8) != 13 || !ascii(12, "IHDR")) return null
    val width = be32(16)
    val height = be32(20)
    val bitDepth = u(24)
    val colorType = u(25)
    val compressionMethod = u(26)
    val filterMethod = u(27)
    val interlaceMethod = u(28)
    val channels = when (colorType) {
        0 -> if (bitDepth in listOf(1, 2, 4, 8, 16)) 1 else 0
        2 -> if (bitDepth == 8 || bitDepth == 16) 3 else 0
        3 -> if (bitDepth in listOf(1, 2, 4, 8)) 1 else 0
        4 -> if (bitDepth == 8 || bitDepth == 16) 2 else 0
        6 -> if (bitDepth == 8 || bitDepth == 16) 4 else 0
        else -> 0
    }
    if (!validSize(width, height) || channels == 0) return null
    if (compressionMethod != 0 || filterMethod != 0 || interlaceMethod > 1) return null
    val interlaced = interlaceMethod == 1
    val expected = pngScanBytes(width, height, bitDepth * channels, interlaced)
    if (interlaced) {
        val bytesPerPixel = maxOf(4, channels * ((bitDepth + 7) / 8))
        if (width.toLong() * height * bytesPerPixel > BUFFERED_PIXELS * 4) return null
    }
    val retained = ImageBytes(this)
    val inflate = Inflater()
    val scratch = ByteArray(8192)
    val crc = CRC32()
    var palette = false
    var transparent = false
    var inData = false
    var endedData = false
    var offset = 8
    try {
        repeat(MAX_CHUNKS) {
            if (offset > size - 12) return null
            val length = be32(offset)
            if (length < 0 || length > size - offset - 12) return null
            val data = offset + 8
            val end = data + length
            crc.reset()
            crc.update(this, offset + 4, length + 4)
            if (crc.value.toInt() != be32(end)) return null
            val type = String(this, offset + 4, 4, Charsets.US_ASCII)
            if (inData && type != "IDAT") endedData = true
            when (type) {
                "IHDR" -> if (offset != 8) return null
                "PLTE" -> {
                    if (palette || inData || length !in 3..768 || length % 3 != 0) return null
                    palette = true
                }
                "tRNS" -> {
                    if (transparent || inData || length !in 1..256) return null
                    transparent = true
                }
                "IDAT" -> {
                    if (endedData || inflate.finished() && length != 0 || colorType == 3 && !palette) return null
                    inData = true
                    inflate.setInput(this, data, length)
                    while (!inflate.needsInput() && !inflate.finished()) {
                        val count = inflate.inflate(scratch)
                        if (inflate.bytesWritten > expected || count == 0 && !inflate.needsInput() && !inflate.finished()) return null
                    }
                    if (inflate.remaining != 0) return null
                }
                "IEND" -> {
                    if (length != 0 || end + 4 != size || !inflate.finished() || inflate.bytesWritten != expected) return null
                    return CalendarRaster(retained.finish(), "image/png", width, height)
                }
                else -> {
                    if (u(offset + 4) !in 'a'.code..'z'.code) return null
                    // Skip ancillary chunks because the image dimensions do not bound their decoded size.
                    retained.omit(offset, end + 4)
                }
            }
            offset = end + 4
        }
        return null
    } catch (_: DataFormatException) {
        return null
    } finally {
        inflate.end()
    }
}

private const val JPEG_MARKER_PREFIX = 0xff
private const val JPEG_STUFFED_BYTE = 0x00
private const val JPEG_FIRST_RESTART_MARKER = 0xd0
private const val JPEG_LAST_RESTART_MARKER = 0xd7
private const val JPEG_START_OF_IMAGE = 0xd8
private const val JPEG_END_OF_IMAGE = 0xd9
private const val JPEG_BASELINE_FRAME = 0xc0
private const val JPEG_EXTENDED_SEQUENTIAL_FRAME = 0xc1
private const val JPEG_PROGRESSIVE_FRAME = 0xc2
private const val JPEG_START_OF_SCAN = 0xda
private const val JPEG_HUFFMAN_TABLE = 0xc4
private const val JPEG_QUANTIZATION_TABLE = 0xdb
private const val JPEG_RESTART_INTERVAL = 0xdd
private const val JPEG_ADOBE_APPLICATION_SEGMENT = 0xee
private const val JPEG_COMMENT = 0xfe
private const val JPEG_FIRST_APPLICATION_SEGMENT = 0xe0
private const val JPEG_LAST_APPLICATION_SEGMENT = 0xef

private fun ByteArray.jpeg(): CalendarRaster? {
    var offset = 2
    var width = 0
    var height = 0
    var components = 0
    var progressive = false
    var inScanData = false
    var scans = 0
    var segments = 0
    val retained = ImageBytes(this)
    while (offset < size) {
        if (inScanData) while (offset < size && u(offset) != JPEG_MARKER_PREFIX) offset++
        val start = offset
        if (offset >= size || u(offset) != JPEG_MARKER_PREFIX) return null
        while (offset < size && u(offset) == JPEG_MARKER_PREFIX) offset++
        if (offset == size) return null
        val marker = u(offset++)
        if (inScanData && (marker == JPEG_STUFFED_BYTE || marker in JPEG_FIRST_RESTART_MARKER..JPEG_LAST_RESTART_MARKER)) {
            continue
        }
        inScanData = false
        if (++segments > MAX_CHUNKS) return null
        if (marker == JPEG_END_OF_IMAGE) {
            return if (scans > 0 && offset == size) CalendarRaster(retained.finish(), "image/jpeg", width, height) else null
        }
        if (offset > size - 2 || marker in JPEG_FIRST_RESTART_MARKER..JPEG_START_OF_IMAGE) return null
        val length = be16(offset)
        if (length < 2 || length > size - offset) return null
        when (marker) {
            JPEG_BASELINE_FRAME, JPEG_EXTENDED_SEQUENTIAL_FRAME, JPEG_PROGRESSIVE_FRAME -> {
                if (width != 0 || length < 11 || u(offset + 2) != 8) return null
                height = be16(offset + 3)
                width = be16(offset + 5)
                components = u(offset + 7)
                progressive = marker == JPEG_PROGRESSIVE_FRAME
                if (!validSize(width, height) || components !in 1..4 || length != 8 + 3 * components) return null
            }
            JPEG_START_OF_SCAN -> {
                if (components == 0 || length < 8) return null
                val count = u(offset + 2)
                if (count !in 1..components || length != 6 + 2 * count || ++scans > 32) return null
                // Progressive and component-separated sequential scans allocate full coefficient arrays.
                if ((progressive || count < components || scans > 1) && width * height > BUFFERED_PIXELS) return null
                if (width.toLong() * height * scans > 64L * 1024 * 1024) return null
                inScanData = true
            }
            JPEG_HUFFMAN_TABLE, JPEG_QUANTIZATION_TABLE, JPEG_RESTART_INTERVAL -> Unit
            in JPEG_FIRST_APPLICATION_SEGMENT..JPEG_LAST_APPLICATION_SEGMENT, JPEG_COMMENT -> {
                if (!(marker == JPEG_ADOBE_APPLICATION_SEGMENT && length == 14 && ascii(offset + 2, "Adobe"))) {
                    retained.omit(start, offset + length)
                }
            }
            else -> return null
        }
        offset += length
    }
    return null
}

private const val GIF_TRAILER = 0x3b
private const val GIF_EXTENSION = 0x21
private const val GIF_GRAPHIC_CONTROL = 0xf9
private const val GIF_IMAGE_DESCRIPTOR = 0x2c
private const val GIF_COLOR_TABLE_FLAG = 0x80
private const val GIF_COLOR_TABLE_SIZE_MASK = 0x07

private fun ByteArray.gif(): CalendarRaster? {
    val canvasWidth = le16(6)
    val canvasHeight = le16(8)
    if (!validSize(canvasWidth, canvasHeight) || canvasWidth * canvasHeight > BUFFERED_PIXELS || u(lastIndex) != GIF_TRAILER) return null
    fun colorTableSize(packedFields: Int): Int =
        if ((packedFields and GIF_COLOR_TABLE_FLAG) == 0) 0 else 3 * (2 shl (packedFields and GIF_COLOR_TABLE_SIZE_MASK))
    var offset = 13 + colorTableSize(u(10))
    val retained = ImageBytes(this)
    fun blocks(start: Int): Int {
        var pos = start
        while (pos < size) {
            val length = u(pos++)
            if (length == 0) return pos
            if (length > size - pos) break
            pos += length
        }
        return -1
    }
    repeat(MAX_CHUNKS) {
        if (offset > size - 2) return null
        when (u(offset)) {
            GIF_EXTENSION -> {
                val end = blocks(offset + 2)
                if (end < 0) return null
                if (u(offset + 1) == GIF_GRAPHIC_CONTROL) {
                    if (end - offset != 8 || u(offset + 2) != 4) return null
                } else retained.omit(offset, end)
                offset = end
            }
            GIF_IMAGE_DESCRIPTOR -> {
                if (offset > size - 10) return null
                val frameWidth = le16(offset + 5)
                val frameHeight = le16(offset + 7)
                val frameLeft = le16(offset + 1)
                val frameTop = le16(offset + 3)
                if (frameWidth == 0 || frameHeight == 0) return null
                if (frameLeft + frameWidth > canvasWidth || frameTop + frameHeight > canvasHeight) return null
                val lzw = offset + 10 + colorTableSize(u(offset + 9))
                if (lzw >= size || u(lzw) !in 2..8) return null
                val end = blocks(lzw + 1)
                if (end < 0 || end > lastIndex) return null
                if (end != lastIndex) retained.omit(end, lastIndex)
                return CalendarRaster(retained.finish(), "image/gif", canvasWidth, canvasHeight)
            }
            else -> return null
        }
    }
    return null
}

private const val WEBP_EXTENDED_RESERVED_FLAGS = 0xc3
private const val WEBP_EXTENDED_ALPHA_FLAG = 0x10
private const val WEBP_ALPHA_COMPRESSION_MASK = 0x03
private const val WEBP_VP8_INTERFRAME_FLAG = 0x01
private const val WEBP_DIMENSION_BITS = 14
private const val WEBP_DIMENSION_MASK = (1 shl WEBP_DIMENSION_BITS) - 1

private fun ByteArray.webp(allowLossless: Boolean): CalendarRaster? {
    if (le32(4) != size - 8) return null
    var offset = 12
    var canvasWidth = 0
    var canvasHeight = 0
    var width = 0
    var height = 0
    var hasAlphaChunk = false
    val imageChunks = ByteArrayOutputStream()
    repeat(MAX_CHUNKS) {
        if (offset == size) {
            if (width == 0) return null
            if (canvasWidth != 0 && (width != canvasWidth || height != canvasHeight)) return null
            val chunks = imageChunks.toByteArray()
            val sanitized = copyOf(12 + chunks.size)
            val riffSize = sanitized.size - 8
            for (i in 0..3) sanitized[4 + i] = (riffSize ushr (8 * i)).toByte()
            chunks.copyInto(sanitized, 12)
            return CalendarRaster(sanitized, "image/webp", width, height)
        }
        if (offset > size - 8) return null
        val length = le32(offset + 4)
        val data = offset + 8
        if (length < 0 || length > size - data) return null
        val next = data + length + (length and 1)
        if (next > size) return null
        val lossless = ascii(offset, "VP8L")
        when {
            ascii(offset, "VP8X") -> {
                if (offset != 12 || length != 10) return null
                val flags = u(data)
                if ((flags and WEBP_EXTENDED_RESERVED_FLAGS) != 0) return null
                canvasWidth = 1 + le24(data + 4)
                canvasHeight = 1 + le24(data + 7)
                if (!validSize(canvasWidth, canvasHeight)) return null
                imageChunks.write(this, offset, 8)
                imageChunks.write(flags and WEBP_EXTENDED_ALPHA_FLAG)
                imageChunks.write(this, data + 1, 9)
            }
            ascii(offset, "ALPH") -> {
                if (hasAlphaChunk || width != 0 || canvasWidth == 0 || length == 0) return null
                val compression = u(data) and WEBP_ALPHA_COMPRESSION_MASK
                if (compression > 1 || (compression == 1 && !allowLossless)) return null
                hasAlphaChunk = true
                imageChunks.write(this, offset, next - offset)
            }
            ascii(offset, "VP8 ") || lossless -> {
                if (width != 0) return null
                if (lossless) {
                    if (!allowLossless || length < 5 || u(data) != 0x2f || u(data + 4) ushr 5 != 0) return null
                    val packed = le32(data + 1)
                    width = 1 + (packed and WEBP_DIMENSION_MASK)
                    height = 1 + ((packed ushr WEBP_DIMENSION_BITS) and WEBP_DIMENSION_MASK)
                } else {
                    if (length < 10 || (u(data) and WEBP_VP8_INTERFRAME_FLAG) != 0 || u(data + 3) != 0x9d ||
                        u(data + 4) != 1 || u(data + 5) != 0x2a) return null
                    width = le16(data + 6) and WEBP_DIMENSION_MASK
                    height = le16(data + 8) and WEBP_DIMENSION_MASK
                }
                if (!validSize(width, height)) return null
                if ((hasAlphaChunk || lossless) && width * height > BUFFERED_PIXELS) return null
                imageChunks.write(this, offset, next - offset)
            }
            ascii(offset, "ANIM") || ascii(offset, "ANMF") -> return null
            // Drop metadata and unrecognized chunks.
        }
        offset = next
    }
    return null
}
