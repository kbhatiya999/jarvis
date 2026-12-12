package com.kbhatiya999.jarvis.core.persona.pack

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

class NotZipException(message: String) : Exception(message)

/**
 * Plan 77/2.1: [PackEntries] over a zip FILE on the JVM/Android. The central directory is parsed by hand (java.util.zip hides
 * the unix mode and the UTF-8 flag that SYMLINK and BAD_NAME need); entry bytes are read through java.util.zip with a counted loop.
 * At most `entriesMax + 1` records are parsed, so a zip claiming 65535 entries cannot cost memory but still trips TOO_MANY_ENTRIES.
 */
class FilePackEntries private constructor(private val file: File, override val zipBytes: Long, override val entries: List<PackEntry>) : PackEntries, AutoCloseable {
    private val zip: ZipFile by lazy { ZipFile(file) }

    override fun read(name: String, maxBytes: Long): ByteArray? {
        val ze = zip.getEntry(name) ?: return null
        zip.getInputStream(ze).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    override fun close() { runCatching { zip.close() } }

    companion object {
        private const val ENTRIES_PARSE_MAX = 201

        /** @throws NotZipException when the file is not a readable zip. */
        fun open(file: File, entriesMax: Int = ENTRIES_PARSE_MAX - 1): FilePackEntries {
            val len = file.length()
            if (len < 22) throw NotZipException("file is too small to be a zip")
            RandomAccessFile(file, "r").use { raf ->
                val tailLen = minOf(len, 22L + 65535L).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(len - tailLen)
                raf.readFully(tail)
                var eocd = -1
                for (i in tailLen - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() && tail[i + 2] == 5.toByte() && tail[i + 3] == 6.toByte()) { eocd = i; break }
                }
                if (eocd < 0) throw NotZipException("no end-of-central-directory record")
                val total = le16(tail, eocd + 10)
                val cdSize = le32(tail, eocd + 12)
                val cdOffset = le32(tail, eocd + 16)
                if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) throw NotZipException("zip64 is not supported")
                if (cdOffset + cdSize > len) throw NotZipException("central directory is out of range")
                val wanted = minOf(total, entriesMax + 1)
                val list = ArrayList<PackEntry>()
                raf.seek(cdOffset)
                val hdr = ByteArray(46)
                for (n in 0 until wanted) {
                    raf.readFully(hdr)
                    if (le32(hdr, 0) != 0x02014b50L) throw NotZipException("bad central directory record")
                    val flags = le16(hdr, 8)
                    val comp = le32(hdr, 20)
                    val size = le32(hdr, 24)
                    val nameLen = le16(hdr, 28)
                    val skip = le16(hdr, 30) + le16(hdr, 32)
                    val made = le16(hdr, 4)
                    val ext = le32(hdr, 38)
                    val nameBytes = ByteArray(nameLen)
                    raf.readFully(nameBytes)
                    raf.seek(raf.filePointer + skip)
                    val unixMode = if ((made ushr 8) == 3) (ext ushr 16).toInt() and 0xFFFF else 0
                    list += PackEntry(
                        name = String(nameBytes, Charsets.UTF_8),
                        isSymlink = (unixMode and 0xF000) == 0xA000,
                        utf8Flag = (flags and 0x800) != 0,
                        declaredSize = size,
                        compressedSize = comp,
                    )
                }
                return FilePackEntries(file, len, list)
            }
        }

        private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        private fun le32(b: ByteArray, i: Int) = (le16(b, i).toLong()) or (le16(b, i + 2).toLong() shl 16)
    }
}

/** Validates the zip file at [file]; NOT_ZIP when it cannot be opened. */
fun PackValidator.validateFile(file: File, mode: PackMode): PackResult = try {
    FilePackEntries.open(file).use { validate(it, mode) }
} catch (e: NotZipException) {
    PackResult(listOf(PackError(PackErrorCode.NOT_ZIP, "${file.name}: ${e.message}")), null)
} catch (e: java.io.IOException) {
    PackResult(listOf(PackError(PackErrorCode.NOT_ZIP, "${file.name}: ${e.message}")), null)
}
