package com.kbhatiya999.jarvis.core.persona.pack

import com.kbhatiya999.jarvis.core.persona.PersonaImportResult
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 76/7.1 An installed pack becomes a persona, and a cue's purpose picks its files. */
class PackPersonaTest {
    private fun manifest(id: String) = PackManifest(
        id, "Stage Friend", 2, listOf("9:16"),
        stills = listOf(PackAsset("a.webp", "c", "CC0", "u", aspect = "4:5"), PackAsset("b.webp", "c", "CC0", "u", aspect = "9:16")),
        clips = listOf(PackAsset("w.webp", "c", "CC0", "u", purpose = "wake_greeting")),
        audio = emptyList(), font = null,
        tokens = PackTokens(true, mapOf("primary" to "#F5F0E6", "accent" to "#D4AF37"), "sans", null, emptyMap()),
        coach = PackCoach("Be exact.", listOf("One step."), mapOf("wake_greeting" to listOf("Lights up."))),
        motion = null,
    )

    @Test fun anInstalledPackIsAPersona() {
        val p = PersonaPluginRegistry.resolve("friend", listOf(PackPersona.json(manifest("friend"))))
        assertEquals("Stage Friend", p.displayName)
        assertEquals("STAGE FRIEND", p.badgeLabel)
        assertEquals(0xFFF5F0E6L, p.theme?.colors?.get("text"))
        assertEquals("Be exact.", p.prompt?.styleInstructions)
        assertEquals(listOf("Lights up."), p.audio?.sampleCatchphrases)
    }

    @Test fun aPackWithABuiltInIdLaysOverItAndKeepsTheRest() {
        val base = PersonaPluginRegistry.MJ
        val p = PersonaPluginRegistry.resolve("mj", listOf(PackPersona.json(manifest("mj"), base)))
        assertEquals("Be exact.", p.prompt?.styleInstructions)
        assertEquals(base.voiceTriggers, p.voiceTriggers)
        assertEquals(base.uiCopy, p.uiCopy)
        assertEquals(base.theme?.colors?.get("bad"), p.theme?.colors?.get("bad"))
        assertEquals(1, PersonaPluginRegistry.all(listOf(PackPersona.json(manifest("mj"), base))).count { it.id == "mj" })
    }

    @Test fun aPastedPersonaStillCannotTakeABuiltInId() {
        assertTrue(PersonaPluginRegistry.parseJsonPack(PackPersona.json(manifest("mj"))) is PersonaImportResult.Failed)
    }

    @Test fun theCuePicksTheFiles() {
        val m = manifest("friend")
        assertEquals("b.webp", PackPersona.still(m, "random_stage")?.file)
        assertEquals("w.webp", PackPersona.clip(m, "wake_greeting")?.file)
        assertNull(PackPersona.clip(m, "celebration_done"))
    }
}
