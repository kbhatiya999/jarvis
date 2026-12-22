package com.kbhatiya999.jarvis.core.persona

import com.kbhatiya999.jarvis.core.persona.pack.PackAsset
import com.kbhatiya999.jarvis.core.persona.pack.PackCoach
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import com.kbhatiya999.jarvis.core.persona.pack.PackPersona
import com.kbhatiya999.jarvis.core.persona.pack.PackTokens
import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import com.kbhatiya999.jarvis.core.theme.Themes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core persona plugin registry rules: resolution, switch matchers, JSON pack validation/clamping, and pack overlay. */
class PersonaPluginRegistryTest {
    private val reg = PersonaPluginRegistry
    private fun ok(raw: String) = (reg.parseJsonPack(raw) as PersonaImportResult.Ok).plugin
    private fun failed(raw: String) = (reg.parseJsonPack(raw) as PersonaImportResult.Failed).message
    private val hero = """{"id":"hero","displayName":"Hero","voiceTriggers":["hero time"],"audio":{"sampleCatchphrases":["Onward!"]}}"""

    @Test fun resolveAndAllIgnoreInvalidOrReservedPacks() {
        assertEquals("mj", reg.resolve("  MJ ").id)
        assertEquals("default", reg.resolve("nobody").id)
        assertEquals("hero", reg.resolve("hero", listOf(hero)).id)
        val fakeMj = """{"id":"mj","displayName":"Fake MJ"}"""
        assertEquals(listOf("default", "mj", "hero"), reg.all(listOf("not json", fakeMj, hero)).map { it.id })
        assertEquals("Martin James", reg.all(listOf(fakeMj)).first { it.id == "mj" }.displayName)
    }

    @Test fun strictSwitchMatcherMatchesCommandsAndNeverHijacksSentences() {
        val cases = listOf(
            "turn on MJ mode" to "mj",
            "Martin James mode." to "mj",
            "switch persona to mj" to "mj",
            "turn off MJ mode" to "default",
            "reset persona" to "default",
            "" to null,
            "turn on the lights" to null,
            "what should I do about the Martin James documentary?" to null,
        )
        for ((input, expected) in cases) assertEquals(expected, reg.matchSwitchCommand(input)?.id, input)

        val long = "a".repeat(40) + " " + "b".repeat(40) // 81 chars > 72 cap
        val wordy = """{"id":"wordy","displayName":"Wordy","voiceTriggers":["$long"]}"""
        assertNull(reg.matchSwitchCommand(long, listOf(wordy)))
        assertEquals("hero", reg.matchSwitchCommand("hero time", listOf(hero))?.id)
        assertNull(reg.matchSwitchCommand("turn on hero mode"))
    }

    @Test fun voiceMatcherLooseMatching() {
        val cases = listOf(
            "Martin James" to "mj",
            "switch it to martin james please" to "mj",
            "turn off mj" to "default",
            "off" to "default",
            "   " to null,
            "somebody else entirely" to null,
        )
        for ((input, expected) in cases) assertEquals(expected, reg.matchByNameOrPhrase(input)?.id, input)
    }

    @Test fun parseJsonPackValidationClampingAndTokenFirewall() {
        val bad = listOf(
            "[1,2]" to "object",
            "not json at all" to "object",
            """{"displayName":"No Id"}""" to "id",
            """{"id":"x"}""" to "displayName",
            """{"id":"MJ","displayName":"Mine"}""" to "reserved",
            """{"id":"default","displayName":"Mine"}""" to "reserved",
        )
        for ((raw, word) in bad) assertTrue(word in failed(raw), "$raw -> ${failed(raw)}")

        val fenced = ok("```json\n{\"id\":\"My Hero!\",\"name\":\"Fallback Name\"}\n```")
        assertEquals("my-hero", fenced.id)
        assertEquals("Fallback Name", fenced.displayName)
        assertFalse(fenced.builtIn)

        val low = ok("""{"id":"a","displayName":"A","photo":{"rotationSeconds":1},"audio":{"ttsRate":0.1,"ttsPitch":0.1}}""")
        assertEquals(10, low.photo!!.rotationSeconds)
        assertEquals(0.6f, low.audio!!.ttsRate)
        assertEquals(0.6f, low.audio.ttsPitch)
        val high = ok("""{"id":"b","displayName":"B","photo":{"rotationSeconds":99999},"audio":{"ttsRate":9,"ttsPitch":9}}""")
        assertEquals(600, high.photo!!.rotationSeconds)
        assertEquals(1.6f, high.audio!!.ttsRate)
        assertEquals(1.6f, high.audio.ttsPitch)

        val th = ok("""{"id":"t","displayName":"T","theme":{"dark":false,"colors":{"accent":"#112233","bogus":"#ffffff","onAccent":"nonsense"}}}""").theme!!
        assertEquals(ThemeSpec.parseHex("#112233"), th.colors["accent"])
        assertFalse("bogus" in th.colors)
        assertEquals(Themes.LIGHT.colors["onAccent"], th.colors["onAccent"])

        assertNull(ok("""{"id":"p","displayName":"P","prompt":{}}""").prompt)
        val q = ok("""{"id":"q","displayName":"Q","prompt":{"styleInstructions":"  Be bold. ","decisionLenses":["Is it bold?",""]}}""").prompt!!
        assertEquals(listOf("Is it bold?"), q.decisionLenses)

        val g = ok("""{"id":"g","displayName":"G","gifs":{"buckets":{"wake_greeting":["a"],"mystery":["c"],"calm_recovery":[]}}}""").gifs!!
        assertEquals(mapOf(PersonaGifPurpose.WAKE_GREETING to listOf("a"), PersonaGifPurpose.RANDOM_STAGE to listOf("c")), g.buckets)
        assertNull(ok("""{"id":"h","displayName":"H","gifs":{"buckets":{}}}""").gifs)
    }

    @Test fun gifPurposeFromKeyFallsBackToRandom() {
        val cases = listOf(
            "wake_greeting" to PersonaGifPurpose.WAKE_GREETING,
            " CELEBRATION_DONE " to PersonaGifPurpose.CELEBRATION_DONE,
            null to PersonaGifPurpose.RANDOM_STAGE,
            "nonsense" to PersonaGifPurpose.RANDOM_STAGE,
        )
        for ((key, expected) in cases) assertEquals(expected, PersonaGifPurpose.fromKey(key), "$key")
    }

    @Test fun packPersonaOverlayAndPastedReservedIdRefused() {
        fun manifest(id: String) = PackManifest(
            id, "Stage Friend", 2, listOf("9:16"),
            stills = listOf(PackAsset("a.webp", "c", "CC0", "u", aspect = "4:5"), PackAsset("b.webp", "c", "CC0", "u", aspect = "9:16")),
            clips = listOf(PackAsset("w.webp", "c", "CC0", "u", purpose = "wake_greeting")),
            audio = emptyList(), font = null,
            tokens = PackTokens(true, mapOf("primary" to "#F5F0E6", "accent" to "#D4AF37"), "sans", null, emptyMap()),
            coach = PackCoach("Be exact.", listOf("One step."), mapOf("wake_greeting" to listOf("Lights up."))),
            motion = null,
        )

        val base = reg.MJ
        val overlaid = reg.resolve("mj", listOf(PackPersona.json(manifest("mj"), base)))
        assertEquals("Be exact.", overlaid.prompt?.styleInstructions)
        assertEquals(base.voiceTriggers, overlaid.voiceTriggers)
        assertEquals(base.theme?.colors?.get("bad"), overlaid.theme?.colors?.get("bad"))
        assertEquals(1, reg.all(listOf(PackPersona.json(manifest("mj"), base))).count { it.id == "mj" })

        assertTrue(reg.parseJsonPack(PackPersona.json(manifest("mj"))) is PersonaImportResult.Failed)
        val m = manifest("friend")
        assertEquals("b.webp", PackPersona.still(m, "random_stage")?.file)
        assertEquals("w.webp", PackPersona.clip(m, "wake_greeting")?.file)
        assertNull(PackPersona.clip(m, "celebration_done"))
    }
}
