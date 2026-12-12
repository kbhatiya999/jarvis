package com.kbhatiya999.jarvis.core.persona.pack

/** Reads the real pixel size from PNG, JPEG or WebP headers without decoding. Returns null when unrecognised. */
object ImageSize {
    fun of(b: ByteArray): Pair<Int, Int>? = try {
        when {
            isPng(b) -> png(b)
            b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> jpeg(b)
            isWebp(b) -> webp(b)
            else -> null
        }?.takeIf { it.first > 0 && it.second > 0 }
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun be16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun be32(b: ByteArray, i: Int) = (be16(b, i) shl 16) or be16(b, i + 2)
    private fun le16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun le24(b: ByteArray, i: Int) = le16(b, i) or (u8(b, i + 2) shl 16)
    private fun tag(b: ByteArray, i: Int, s: String) = s.indices.all { b[i + it] == s[it].code.toByte() }

    private fun isPng(b: ByteArray) = b.size >= 24 && u8(b, 0) == 0x89 && tag(b, 1, "PNG") && tag(b, 12, "IHDR")
    private fun png(b: ByteArray) = be32(b, 16) to be32(b, 20)

    private fun jpeg(b: ByteArray): Pair<Int, Int>? {
        var i = 2
        while (i + 3 < b.size) {
            if (u8(b, i) != 0xFF) { i++; continue }
            val m = u8(b, i + 1)
            if (m == 0xFF) { i++; continue }
            if (m == 0xD8 || m == 0x01 || m in 0xD0..0xD7) { i += 2; continue }
            val len = be16(b, i + 2)
            // SOF0..SOF15 except DHT (C4), JPG (C8), DAC (CC)
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return be16(b, i + 7) to be16(b, i + 5)
            if (len < 2) return null
            i += 2 + len
        }
        return null
    }

    private fun isWebp(b: ByteArray) = b.size >= 25 && tag(b, 0, "RIFF") && tag(b, 8, "WEBP")

    private fun webp(b: ByteArray): Pair<Int, Int>? = when {
        tag(b, 12, "VP8 ") -> {
            // frame tag (3) + start code 9D 01 2A, then 14-bit width and height
            if (u8(b, 23) != 0x9D || u8(b, 24) != 0x01 || u8(b, 25) != 0x2A) null
            else (le16(b, 26) and 0x3FFF) to (le16(b, 28) and 0x3FFF)
        }
        tag(b, 12, "VP8L") -> {
            if (u8(b, 20) != 0x2F) null
            else {
                val bits = u8(b, 21) or (u8(b, 22) shl 8) or (u8(b, 23) shl 16) or (u8(b, 24) shl 24)
                ((bits and 0x3FFF) + 1) to (((bits ushr 14) and 0x3FFF) + 1)
            }
        }
        tag(b, 12, "VP8X") -> (le24(b, 24) + 1) to (le24(b, 27) + 1)
        else -> null
    }
}
