package com.kbhatiya999.jarvis.core.persona.pack

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Plan 77/2.3: the committed starter pack passes the BUNDLED rules and installs. */
class BundledMjPackTest {
    private fun root() = Files.createTempDirectory("personas").toFile().apply { deleteOnExit() }

    @Test fun bundledMjPackIsValidAndTextOnly() {
        val z = File("../app/src/main/assets/personas/mj/mj.zip")
        val r = PackValidator().validateFile(z, PackMode.BUNDLED)
        assertEquals(emptyList(), r.errors)
        val m = r.manifest!!
        assertEquals("mj", m.id)
        assertTrue(m.stills.isEmpty() && m.clips.isEmpty() && m.audio.isEmpty() && m.font == null)
        assertIs<PackInstallResult.Installed>(PackInstaller(root()).install(z.inputStream(), PackMode.BUNDLED))
    }
}
