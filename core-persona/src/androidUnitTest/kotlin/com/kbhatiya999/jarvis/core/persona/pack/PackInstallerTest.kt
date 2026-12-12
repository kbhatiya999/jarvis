package com.kbhatiya999.jarvis.core.persona.pack

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Plan 77/2.2: install, replace-only-if-newer, list/delete and counted reads. */
class PackInstallerTest {
    private val fixtures = File("../tools/persona_studio/tests/fixtures")
    private fun root() = Files.createTempDirectory("personas").toFile().apply { deleteOnExit() }
    private fun good() = File(fixtures, "good_minimal.zip")

    private fun manifest(id: String, version: Int) = """{"schema":2,"id":"$id","name":"T","version":$version,"aspects":["9:16"],"stills":[],""" +
        """"tokens":{"dark":true,"colors":{"primary":"#FFFFFF"},"typography":{"bodyStyle":"sans"},"shape":{"r":4}},""" +
        """"coach":{"styleInstructions":"s","decisionLenses":[],"linesByPurpose":{}}}"""

    private fun zipBytes(vararg files: Pair<String, ByteArray>): ByteArray {
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
        return b.toByteArray()
    }

    @Test fun installsGoodPackThenListsAndDeletes() {
        val inst = PackInstaller(root())
        val r = inst.install(good().inputStream(), PackMode.SAF)
        val ok = assertIs<PackInstallResult.Installed>(r)
        assertFalse(ok.replaced)
        assertEquals(listOf(ok.manifest.id), inst.list().map { it.id })
        assertTrue(File(inst.dir(ok.manifest.id)!!, "manifest.json").isFile)
        assertNotNull(inst.manifest(ok.manifest.id))
        assertTrue(inst.delete(ok.manifest.id))
        assertEquals(emptyList(), inst.list())
        assertFalse(inst.delete("../etc"))
    }

    @Test fun replacesOnlyOnHigherVersion() {
        val inst = PackInstaller(root())
        assertIs<PackInstallResult.Installed>(inst.install(zipBytes("manifest.json" to manifest("pk", 2).toByteArray()).inputStream(), PackMode.SAF))
        val same = inst.install(zipBytes("manifest.json" to manifest("pk", 2).toByteArray()).inputStream(), PackMode.SAF)
        assertEquals(PackInstallResult.NotNewer("pk", 2, 2), same)
        val lower = inst.install(zipBytes("manifest.json" to manifest("pk", 1).toByteArray()).inputStream(), PackMode.SAF)
        assertEquals(PackInstallResult.NotNewer("pk", 2, 1), lower)
        val higher = assertIs<PackInstallResult.Installed>(inst.install(zipBytes("manifest.json" to manifest("pk", 3).toByteArray()).inputStream(), PackMode.SAF))
        assertTrue(higher.replaced)
        assertEquals(3, inst.manifest("pk")!!.version)
    }

    @Test fun invalidPackInstallsNothing() {
        val r = root()
        val inst = PackInstaller(r)
        val res = inst.install(File(fixtures, "bad_zip_slip.zip").inputStream(), PackMode.SAF)
        assertEquals(setOf(PackErrorCode.ZIP_SLIP), assertIs<PackInstallResult.Invalid>(res).errors.map { it.code }.toSet())
        assertEquals(emptyList(), inst.list())
        assertEquals(emptyList(), r.listFiles()!!.filter { it.name != ".tmp" })
        assertEquals(0, File(r, ".tmp").listFiles()?.size ?: 0)
    }

    @Test fun streamLargerThanCapIsStoppedWhateverItClaims() {
        var served = 0L
        val endless = object : InputStream() {
            override fun read(): Int { served++; return 7 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { served += len; return len }
        }
        val res = PackInstaller(root()).install(endless, PackMode.SAF)
        assertEquals(PackErrorCode.ZIP_TOO_LARGE, assertIs<PackInstallResult.Invalid>(res).errors.single().code)
        assertTrue(served <= 25L * 1024 * 1024 + 16 * 1024, "read $served bytes")
        val bundled = PackInstaller(root()).install(java.io.ByteArrayInputStream(ByteArray(5 * 1024 * 1024 + 1)), PackMode.BUNDLED)
        assertEquals(PackErrorCode.ZIP_TOO_LARGE, assertIs<PackInstallResult.Invalid>(bundled).errors.single().code)
    }

    @Test fun garbageIsNotZip() {
        val res = PackInstaller(root()).install("hello world, definitely not a zip file".byteInputStream(), PackMode.SAF)
        assertEquals(PackErrorCode.NOT_ZIP, assertIs<PackInstallResult.Invalid>(res).errors.single().code)
    }
}
