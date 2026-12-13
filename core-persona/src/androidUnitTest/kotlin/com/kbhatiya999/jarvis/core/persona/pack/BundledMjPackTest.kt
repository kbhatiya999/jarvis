package com.kbhatiya999.jarvis.core.persona.pack

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plan 77/2.3, 77/2.6: the committed starter pack passes the BUNDLED rules, installs, and upgrades version 3. */
class BundledMjPackTest {
    private fun root() = Files.createTempDirectory("personas").toFile().apply { deleteOnExit() }
    private fun bundledZip() = File("../app/src/main/assets/personas/mj/mj.zip")

    private fun zipBytes(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun bundledMjPackIsValidWithMediaAndInstalls() {
        val z = bundledZip()
        assertTrue(z.isFile)
        assertTrue(z.length() <= 5L * 1024 * 1024, "bundled zip is ${z.length()} bytes")

        val r = PackValidator().validateFile(z, PackMode.BUNDLED)
        assertEquals(emptyList(), r.errors)
        val m = r.manifest!!
        assertEquals("mj", m.id)
        assertEquals(4, m.version)
        assertEquals(2, m.stills.size)
        assertEquals(1, m.audio.size)
        assertTrue(m.clips.isEmpty())
        assertNull(m.font)

        val allowedLicenses = setOf("CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0")
        val assets = m.stills + m.clips + m.audio + listOfNotNull(m.font)
        for (asset in assets) {
            assertTrue(asset.credit.isNotBlank(), "${asset.file}: blank credit")
            assertTrue(asset.sourceUrl.startsWith("https://"), "${asset.file}: non-https sourceUrl ${asset.sourceUrl}")
            assertTrue(asset.license in allowedLicenses, "${asset.file}: disallowed license ${asset.license}")
        }

        val installer = PackInstaller(root())
        val installed = assertIs<PackInstallResult.Installed>(z.inputStream().use { installer.install(it, PackMode.BUNDLED) })
        assertFalse(installed.replaced)
        assertEquals(4, installer.manifest("mj")?.version)
        val dir = installer.dir("mj")!!
        for (asset in assets) {
            assertTrue(File(dir, asset.file).isFile, "missing unpacked asset ${asset.file}")
        }
    }

    @Test fun bundledMjPackUpgradesInstalledVersion3() {
        val z = bundledZip()
        val installer = PackInstaller(root())
        val v3Manifest = """{"schema":2,"id":"mj","name":"Michael Jackson","version":3,"aspects":["9:16"],"stills":[],""" +
            """"tokens":{"dark":true,"colors":{"primary":"#FFFFFF"},"typography":{"bodyStyle":"sans"},"shape":{"r":4}},""" +
            """"coach":{"styleInstructions":"s","decisionLenses":[],"linesByPurpose":{}}}"""
        val v3Zip = zipBytes("manifest.json" to v3Manifest.toByteArray())
        val initial = assertIs<PackInstallResult.Installed>(installer.install(v3Zip.inputStream(), PackMode.BUNDLED))
        assertFalse(initial.replaced)
        assertEquals(3, installer.manifest("mj")?.version)

        val upgraded = assertIs<PackInstallResult.Installed>(z.inputStream().use { installer.install(it, PackMode.BUNDLED) })
        assertTrue(upgraded.replaced)
        assertEquals("mj", upgraded.manifest.id)
        assertEquals(4, upgraded.manifest.version)
        val current = installer.manifest("mj")
        assertEquals(4, current?.version)
        assertEquals(2, current?.stills?.size)
        assertEquals(1, current?.audio?.size)
    }
}
