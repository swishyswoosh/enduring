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

// Most pictures need no copy. When stripping metadata, retain only the ranges sent to the decoder.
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
    val w = be32(16)
    val h = be32(20)
    val depth = u(24)
    val channels = when (u(25)) {
        0 -> if (depth in listOf(1, 2, 4, 8, 16)) 1 else 0
        2 -> if (depth == 8 || depth == 16) 3 else 0
        3 -> if (depth in listOf(1, 2, 4, 8)) 1 else 0
        4 -> if (depth == 8 || depth == 16) 2 else 0
        6 -> if (depth == 8 || depth == 16) 4 else 0
        else -> 0
    }
    if (!validSize(w, h) || channels == 0 || u(26) != 0 || u(27) != 0 || u(28) > 1) return null
    val interlaced = u(28) == 1
    val expected = pngScanBytes(w, h, depth * channels, interlaced)
    if (interlaced && w.toLong() * h * maxOf(4, channels * ((depth + 7) / 8)) > BUFFERED_PIXELS * 4) return null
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
                    if (endedData || inflate.finished() && length != 0 || u(25) == 3 && !palette) return null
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
                    return CalendarRaster(retained.finish(), "image/png", w, h)
                }
                else -> {
                    if (u(offset + 4) !in 'a'.code..'z'.code) return null
                    // Text, profiles and animation chunks can inflate independently of the picture dimensions.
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

private fun ByteArray.jpeg(): CalendarRaster? {
    var offset = 2
    var w = 0
    var h = 0
    var components = 0
    var progressive = false
    var entropy = false
    var scans = 0
    var segments = 0
    val retained = ImageBytes(this)
    while (offset < size) {
        if (entropy) while (offset < size && u(offset) != 255) offset++
        val start = offset
        if (offset >= size || u(offset) != 255) return null
        while (offset < size && u(offset) == 255) offset++
        if (offset == size) return null
        val marker = u(offset++)
        if (entropy && (marker == 0 || marker in 0xd0..0xd7)) continue
        entropy = false
        if (++segments > MAX_CHUNKS) return null
        if (marker == 0xd9) {
            return if (scans > 0 && offset == size) CalendarRaster(retained.finish(), "image/jpeg", w, h) else null
        }
        if (offset > size - 2 || marker in 0xd0..0xd8) return null
        val length = be16(offset)
        if (length < 2 || length > size - offset) return null
        when (marker) {
            0xc0, 0xc1, 0xc2 -> {
                if (w != 0 || length < 11 || u(offset + 2) != 8) return null
                h = be16(offset + 3)
                w = be16(offset + 5)
                components = u(offset + 7)
                progressive = marker == 0xc2
                if (!validSize(w, h) || components !in 1..4 || length != 8 + 3 * components) return null
            }
            0xda -> {
                if (components == 0 || length < 8) return null
                val count = u(offset + 2)
                if (count !in 1..components || length != 6 + 2 * count || ++scans > 32) return null
                // Progressive and component-separated sequential scans allocate full coefficient arrays.
                if ((progressive || count < components || scans > 1) && w * h > BUFFERED_PIXELS) return null
                if (w.toLong() * h * scans > 64L * 1024 * 1024) return null
                entropy = true
            }
            0xc4, 0xdb, 0xdd -> Unit // Huffman tables, quantization tables, restart interval.
            in 0xe0..0xef, 0xfe -> if (!(marker == 0xee && length == 14 && ascii(offset + 2, "Adobe"))) {
                retained.omit(start, offset + length)
            }
            else -> return null
        }
        offset += length
    }
    return null
}

private fun ByteArray.gif(): CalendarRaster? {
    val w = le16(6)
    val h = le16(8)
    if (!validSize(w, h) || w * h > BUFFERED_PIXELS || u(lastIndex) != 0x3b) return null
    fun tableSize(packed: Int) = if (packed and 128 == 0) 0 else 3 * (2 shl (packed and 7))
    var offset = 13 + tableSize(u(10))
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
            0x21 -> {
                val end = blocks(offset + 2)
                if (end < 0) return null
                if (u(offset + 1) == 0xf9) {
                    if (end - offset != 8 || u(offset + 2) != 4) return null
                } else retained.omit(offset, end)
                offset = end
            }
            0x2c -> {
                if (offset > size - 10) return null
                val fw = le16(offset + 5)
                val fh = le16(offset + 7)
                if (fw == 0 || fh == 0 || le16(offset + 1) + fw > w || le16(offset + 3) + fh > h) return null
                val lzw = offset + 10 + tableSize(u(offset + 9))
                if (lzw >= size || u(lzw) !in 2..8) return null
                val end = blocks(lzw + 1)
                if (end < 0 || end > lastIndex) return null
                if (end != lastIndex) retained.omit(end, lastIndex)
                return CalendarRaster(retained.finish(), "image/gif", w, h)
            }
            else -> return null
        }
    }
    return null
}

private fun ByteArray.webp(allowLossless: Boolean): CalendarRaster? {
    if (le32(4) != size - 8) return null
    var offset = 12
    var canvasW = 0
    var canvasH = 0
    var w = 0
    var h = 0
    var alpha = false
    val imageChunks = ByteArrayOutputStream()
    repeat(MAX_CHUNKS) {
        if (offset == size) {
            if (w == 0 || canvasW != 0 && (w != canvasW || h != canvasH)) return null
            val chunks = imageChunks.toByteArray()
            val sanitized = copyOf(12 + chunks.size)
            val riffSize = sanitized.size - 8
            for (i in 0..3) sanitized[4 + i] = (riffSize ushr (8 * i)).toByte()
            chunks.copyInto(sanitized, 12)
            return CalendarRaster(sanitized, "image/webp", w, h)
        }
        if (offset > size - 8) return null
        val length = le32(offset + 4)
        val data = offset + 8
        if (length < 0 || length > size - data) return null
        val next = data + length + (length and 1)
        if (next > size) return null
        when {
            ascii(offset, "VP8X") -> {
                if (offset != 12 || length != 10 || u(data) and 0xc3 != 0) return null
                canvasW = 1 + le24(data + 4)
                canvasH = 1 + le24(data + 7)
                if (!validSize(canvasW, canvasH)) return null
                imageChunks.write(this, offset, 8)
                imageChunks.write(u(data) and 0x10) // Retain alpha; omit metadata and animation.
                imageChunks.write(this, data + 1, 9)
            }
            ascii(offset, "ALPH") -> {
                if (alpha || w != 0 || canvasW == 0 || length == 0) return null
                val compression = u(data) and 3
                if (compression > 1 || compression == 1 && !allowLossless) return null
                alpha = true
                imageChunks.write(this, offset, next - offset)
            }
            ascii(offset, "VP8 ") || ascii(offset, "VP8L") -> {
                if (w != 0) return null
                if (ascii(offset, "VP8L")) {
                    if (!allowLossless || length < 5 || u(data) != 0x2f || u(data + 4) ushr 5 != 0) return null
                    val packed = le32(data + 1)
                    w = 1 + (packed and 0x3fff)
                    h = 1 + ((packed ushr 14) and 0x3fff)
                } else {
                    if (length < 10 || u(data) and 1 != 0 || u(data + 3) != 0x9d ||
                        u(data + 4) != 1 || u(data + 5) != 0x2a) return null
                    w = le16(data + 6) and 0x3fff
                    h = le16(data + 8) and 0x3fff
                }
                if (!validSize(w, h) || (alpha || ascii(offset, "VP8L")) && w * h > BUFFERED_PIXELS) return null
                imageChunks.write(this, offset, next - offset)
            }
            ascii(offset, "ANIM") || ascii(offset, "ANMF") -> return null
            // Unknown, ICC, EXIF and XMP chunks are never passed to the decoder.
        }
        offset = next
    }
    return null
}
