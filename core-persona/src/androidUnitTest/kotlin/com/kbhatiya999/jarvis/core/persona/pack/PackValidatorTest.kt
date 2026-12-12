package com.kbhatiya999.jarvis.core.persona.pack

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Plan 77/2.1, 77/2.5: the Kotlin validator against the studio fixtures (tools/persona_studio/tests/fixtures/). */
class PackValidatorTest {
    private val fixtures = File("../tools/persona_studio/tests/fixtures")
    private val validator = PackValidator()

    private fun codes(name: String, mode: PackMode = PackMode.SAF): Set<PackErrorCode> =
        validator.validateFile(File(fixtures, name), mode).errors.map { it.code }.toSet()

    @Test fun goodMinimalIsValid() {
        val r = validator.validateFile(File(fixtures, "good_minimal.zip"), PackMode.SAF)
        assertEquals(emptyList(), r.errors)
        assertNotNull(r.manifest)
        assertTrue(r.isValid)
    }

    @Test fun badFixturesYieldExactlyTheirCode() {
        val table = mapOf(
            "bad_zip_slip.zip" to PackErrorCode.ZIP_SLIP,
            "bad_oversize.zip" to PackErrorCode.TOO_LARGE,
            "bad_bomb.zip" to PackErrorCode.BOMB,
            "bad_no_manifest.zip" to PackErrorCode.NO_MANIFEST,
            "bad_aspect.zip" to PackErrorCode.BAD_ASPECT,
            "bad_symlink.zip" to PackErrorCode.SYMLINK,
            "bad_extension.zip" to PackErrorCode.BAD_EXTENSION,
            "bad_name.zip" to PackErrorCode.BAD_NAME,
        )
        for ((zip, code) in table) assertEquals(setOf(code), codes(zip), zip)
    }

    @Test fun notAZip() {
        val f = File.createTempFile("junk", ".zip").apply { writeText("not a zip at all, just text, long enough to pass") }
        assertEquals(PackErrorCode.NOT_ZIP, validator.validateFile(f, PackMode.SAF).errors.single().code)
        f.delete()
    }

    @Test fun zipTooLargeForBundledOnly() {
        val z = File(fixtures, "good_minimal.zip")
        val tiny = PackValidator(PackLimits(bundledZipBytesMax = 10))
        assertEquals(PackErrorCode.ZIP_TOO_LARGE, tiny.validateFile(z, PackMode.BUNDLED).errors.single().code)
        assertTrue(tiny.validateFile(z, PackMode.SAF).isValid)
    }

    @Test fun tooManyEntries() {
        val z = zip((0..200).map { "f$it.json" to "{}".toByteArray() })
        assertEquals(setOf(PackErrorCode.TOO_MANY_ENTRIES), validator.validateFile(z, PackMode.SAF).errors.map { it.code }.toSet())
    }

    @Test fun badManifest() {
        val z = zip(listOf("manifest.json" to """{"schema":2,"id":"X"}""".toByteArray()))
        val r = validator.validateFile(z, PackMode.SAF)
        assertTrue(r.errors.isNotEmpty() && r.errors.all { it.code == PackErrorCode.BAD_MANIFEST })
        val z2 = zip(listOf("manifest.json" to "{not json".toByteArray()))
        assertEquals(PackErrorCode.BAD_MANIFEST, validator.validateFile(z2, PackMode.SAF).errors.single().code)
    }

    @Test fun missingFileAndAssetTooBig() {
        val missing = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "9:16"))).toByteArray()))
        assertEquals(PackErrorCode.MISSING_FILE, validator.validateFile(missing, PackMode.SAF).errors.single().code)
        val big = java.util.Random(7).let { r -> ByteArray(130_000).also { r.nextBytes(it) } }
        val png = png(90, 160) + big
        val z = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "9:16"))).toByteArray(), "stills/a.png" to png))
        assertEquals(PackErrorCode.ASSET_TOO_BIG, validator.validateFile(z, PackMode.SAF).errors.single().code)
    }

    @Test fun userLocalRefusedWhenBundled() {
        val z = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "9:16", license = "user-local"))).toByteArray(), "stills/a.png" to png(90, 160)))
        assertTrue(validator.validateFile(z, PackMode.SAF).isValid)
        assertEquals(PackErrorCode.USER_LOCAL_BUNDLED, validator.validateFile(z, PackMode.BUNDLED).errors.single().code)
    }

    @Test fun aspectComesFromRealImageNotTheManifest() {
        val z = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "9:16"))).toByteArray(), "stills/a.png" to png(100, 100)))
        assertEquals(PackErrorCode.BAD_ASPECT, validator.validateFile(z, PackMode.SAF).errors.single().code)
        val ok45 = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "4:5"))).toByteArray(), "stills/a.png" to png(80, 100)))
        assertTrue(validator.validateFile(ok45, PackMode.SAF).isValid)
        val within = zip(listOf("manifest.json" to manifest(stills = listOf(still("stills/a.png", "9:16"))).toByteArray(), "stills/a.png" to png(91, 160)))
        assertTrue(validator.validateFile(within, PackMode.SAF).isValid)
    }

    @Test fun spoofedHeaderHitsTheByteCap() {
        val real = ByteArray(3 * 1024 * 1024)
        val spoof = object : PackEntries {
            override val zipBytes = 1000L
            override val entries = listOf(PackEntry("manifest.json", false, true, 100, 100))
            var requestedCap = -1L
            override fun read(name: String, maxBytes: Long): ByteArray? {
                requestedCap = maxBytes
                return if (real.size > maxBytes) null else real
            }
        }
        val r = validator.validate(spoof, PackMode.SAF)
        assertEquals(PackErrorCode.TOO_LARGE, r.errors.single().code)
        assertEquals(100L, spoof.requestedCap)
    }

    @Test fun realZipWithLyingHeaderIsCappedByTheReader() {
        // FilePackEntries.read stops at the cap whatever the zip says
        val z = zip(listOf("a.json" to ByteArray(10_000)))
        FilePackEntries.open(z).use {
            assertEquals(null, it.read("a.json", 5_000))
            assertEquals(10_000, it.read("a.json", 10_000)?.size)
            assertEquals(null, it.read("missing.json", 10))
        }
    }

    @Test fun imageSizeParsers() {
        assertEquals(90 to 160, ImageSize.of(png(90, 160)))
        assertEquals(90 to 160, ImageSize.of(jpeg(90, 160)))
        assertEquals(90 to 160, ImageSize.of(webpLossy(90, 160)))
        assertEquals(90 to 160, ImageSize.of(webpLossless(90, 160)))
        assertEquals(90 to 160, ImageSize.of(webpExtended(90, 160)))
        assertEquals(null, ImageSize.of(ByteArray(40)))
        assertEquals(null, ImageSize.of(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)))
    }

    // ---- helpers ----
    private fun still(file: String, aspect: String, license: String = "CC0") =
        """{"file":"$file","aspect":"$aspect","credit":"x","license":"$license","sourceUrl":"https://x"}"""

    private fun manifest(stills: List<String>) = """{"schema":2,"id":"t1","name":"T","version":1,"aspects":["9:16","4:5"],"stills":[${stills.joinToString(",")}],""" +
        """"tokens":{"dark":true,"colors":{"primary":"#FFFFFF"},"typography":{"bodyStyle":"sans"},"shape":{"r":4}},""" +
        """"coach":{"styleInstructions":"s","decisionLenses":["a"],"linesByPurpose":{"wake_greeting":["hi"]}}}"""

    private fun zip(files: List<Pair<String, ByteArray>>): File {
        val f = File.createTempFile("pack", ".zip")
        f.deleteOnExit()
        ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
        return f
    }

    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun png(w: Int, h: Int) = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
        be32(13) + "IHDR".toByteArray() + be32(w) + be32(h) + byteArrayOf(8, 2, 0, 0, 0)
    private fun jpeg(w: Int, h: Int) = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0,
        0xFF.toByte(), 0xC0.toByte(), 0, 11, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 1, 0, 0, 0)
    private fun le(v: Int, n: Int) = ByteArray(n) { (v ushr (8 * it)).toByte() }
    private fun riff(chunk: ByteArray) = "RIFF".toByteArray() + le(chunk.size + 4, 4) + "WEBP".toByteArray() + chunk
    private fun webpLossy(w: Int, h: Int) = riff("VP8 ".toByteArray() + le(10, 4) + byteArrayOf(0, 0, 0, 0x9D.toByte(), 1, 0x2A) + le(w, 2) + le(h, 2))
    private fun webpLossless(w: Int, h: Int): ByteArray {
        val bits = (w - 1) or ((h - 1) shl 14)
        return riff("VP8L".toByteArray() + le(5, 4) + byteArrayOf(0x2F) + le(bits, 4))
    }
    private fun webpExtended(w: Int, h: Int) = riff("VP8X".toByteArray() + le(10, 4) + le(0, 4) + le(w - 1, 3) + le(h - 1, 3))
}
