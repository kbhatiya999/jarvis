package com.kbhatiya999.jarvis.core.persona

import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import com.kbhatiya999.jarvis.core.theme.Themes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 76/2.1 The persona plugin engine (plan 75 had no tests): the two built-ins, resolving by id, the strict typed switch matcher, the loose
 * voice matcher, importing a JSON pack (what it clamps, drops and refuses) and the confirmation line a switch speaks.
 */
class PersonaPluginRegistryTest {
    private val reg = PersonaPluginRegistry
    private fun ok(raw: String) = (reg.parseJsonPack(raw) as PersonaImportResult.Ok).plugin
    private fun failed(raw: String) = (reg.parseJsonPack(raw) as PersonaImportResult.Failed).message

    private val hero = """{"id":"hero","displayName":"Hero","voiceTriggers":["hero time"],"audio":{"sampleCatchphrases":["Onward!"]}}"""

    // ---- built-ins

    @Test fun twoBuiltInsAndTheDefaultHasNoLookOrPrompt() {
        assertEquals(listOf("default", "mj"), reg.builtIn.map { it.id })
        assertTrue(reg.builtIn.all { it.builtIn })
        assertNull(reg.DEFAULT.theme); assertNull(reg.DEFAULT.prompt); assertNull(reg.DEFAULT.badgeLabel)
        assertEquals("MJ MODE", reg.MJ.badgeLabel)
        assertNotNull(reg.MJ.theme); assertNotNull(reg.MJ.prompt)
    }

    @Test fun aPersonaThemeBecomesAThemeSpecWithTheSameColours() {
        val t = reg.MJ.theme!!
        val spec = t.toThemeSpec()
        assertEquals(listOf(t.id, t.name, t.dark, t.colors), listOf(spec.id, spec.name, spec.dark, spec.colors))
    }

    // ---- resolving

    @Test fun resolveFindsByIdIgnoringCaseAndFallsBackToTheDefault() {
        assertEquals("mj", reg.resolve("MJ").id)
        assertEquals("mj", reg.resolve("  mj ").id)
        assertEquals("default", reg.resolve(null).id)
        assertEquals("default", reg.resolve("nobody").id)
        assertEquals("hero", reg.resolve("hero", listOf(hero)).id)
    }

    @Test fun anInvalidOrReservedPackIsIgnoredWhenListingAndACustomOneIsAdded() {
        val ids = reg.all(listOf("not json", """{"id":"mj","displayName":"Fake MJ"}""", hero)).map { it.id }
        assertEquals(listOf("default", "mj", "hero"), ids)
        assertEquals("Michael Jackson", reg.all(listOf("""{"id":"mj","displayName":"Fake MJ"}""")).first { it.id == "mj" }.displayName)
    }

    // ---- the strict matcher for typed switch commands

    @Test fun explicitSwitchCommandsSelectThePersona() {
        for (q in listOf("turn on MJ mode", "MJ mode", "Michael Jackson mode.", "switch persona to mj", "enable michael jackson mode!", "Switch to Michael Jackson"))
            assertEquals("mj", reg.matchSwitchCommand(q)?.id, q)
        for (q in listOf("turn off MJ mode", "default persona", "Normal Jarvis.", "reset persona", "switch to default persona"))
            assertEquals("default", reg.matchSwitchCommand(q)?.id, q)
    }

    @Test fun theStrictMatcherNeverHijacksAnOrdinaryRequest() {
        assertNull(reg.matchSwitchCommand(""))
        assertNull(reg.matchSwitchCommand("turn on the lights"))
        assertNull(reg.matchSwitchCommand("what should I do about the Michael Jackson documentary?"))
    }

    @Test fun aCommandOverSeventyTwoCharactersIsASentenceNotACommand() {
        val long = "a".repeat(40) + " " + "b".repeat(40) // 81 characters
        val pack = """{"id":"wordy","displayName":"Wordy","voiceTriggers":["$long"]}"""
        assertEquals("wordy", reg.matchSwitchCommand("a".repeat(30), listOf("""{"id":"wordy","displayName":"Wordy","voiceTriggers":["${"a".repeat(30)}"]}"""))?.id, "a trigger this long still matches")
        assertNull(reg.matchSwitchCommand(long, listOf(pack)), "81 characters is over the cap even when it equals a trigger")
    }

    @Test fun aCustomPersonaIsSwitchedToByItsTriggerOrIdMode() {
        assertEquals("hero", reg.matchSwitchCommand("hero time", listOf(hero))?.id)
        assertEquals("hero", reg.matchSwitchCommand("turn on hero mode", listOf(hero))?.id)
        assertNull(reg.matchSwitchCommand("turn on hero mode"), "without the pack there is no hero")
    }

    // ---- the loose matcher (voice tool)

    @Test fun theVoiceMatcherTakesANameATriggerOrAPhraseThatContainsOne() {
        assertEquals("mj", reg.matchByNameOrPhrase("Michael Jackson")?.id)
        assertEquals("mj", reg.matchByNameOrPhrase("mj")?.id)
        assertEquals("mj", reg.matchByNameOrPhrase("switch it to michael jackson please")?.id)
        assertEquals("default", reg.matchByNameOrPhrase("off")?.id)
        assertEquals("default", reg.matchByNameOrPhrase("turn off mj")?.id)
        assertNull(reg.matchByNameOrPhrase("   "))
        assertNull(reg.matchByNameOrPhrase("somebody else entirely"))
    }

    // ---- importing a pack

    @Test fun aPackNeedsAnObjectAnIdAndANameAndMayNotTakeABuiltInId() {
        assertTrue("object" in failed("[1,2]"))
        assertTrue("object" in failed("not json at all"))
        assertTrue("id" in failed("""{"displayName":"No Id"}"""))
        assertTrue("displayName" in failed("""{"id":"x"}"""))
        assertTrue("reserved" in failed("""{"id":"MJ","displayName":"Mine"}"""))
        assertTrue("reserved" in failed("""{"id":"default","displayName":"Mine"}"""))
    }

    @Test fun theIdIsCleanedAndAMarkdownFenceIsTolerated() {
        val p = ok("```json\n{\"id\":\"My Hero!\",\"name\":\"Fallback Name\"}\n```")
        assertEquals("my-hero", p.id)
        assertEquals("Fallback Name", p.displayName, "name stands in for displayName")
        assertEquals("Custom imported persona pack", p.subtitle)
        assertFalse(p.builtIn)
    }

    @Test fun numbersAreClampedToWhatTheVaultsCanDo() {
        val low = ok("""{"id":"a","displayName":"A","photo":{"rotationSeconds":1},"audio":{"ttsRate":0.1,"ttsPitch":0.1}}""")
        assertEquals(10, low.photo!!.rotationSeconds); assertEquals(0.6f, low.audio!!.ttsRate); assertEquals(0.6f, low.audio.ttsPitch)
        val high = ok("""{"id":"b","displayName":"B","photo":{"rotationSeconds":99999},"audio":{"ttsRate":9,"ttsPitch":9}}""")
        assertEquals(600, high.photo!!.rotationSeconds); assertEquals(1.6f, high.audio!!.ttsRate); assertEquals(1.6f, high.audio.ttsPitch)
        assertEquals(60, ok("""{"id":"c","displayName":"C","photo":{}}""").photo!!.rotationSeconds, "default rotation")
    }

    @Test fun aThemeKeepsOnlyKnownColourTokensOnTopOfItsBase() {
        val p = ok("""{"id":"t","displayName":"T","theme":{"dark":false,"colors":{"accent":"#112233","bogus":"#ffffff","onAccent":"nonsense"}}}""")
        val th = p.theme!!
        assertEquals("persona-t", th.id); assertEquals("T Theme", th.name); assertFalse(th.dark)
        assertEquals(ThemeSpec.parseHex("#112233"), th.colors["accent"])
        assertFalse("bogus" in th.colors)
        assertEquals(Themes.LIGHT.colors["onAccent"], th.colors["onAccent"], "an unreadable colour leaves the base colour")
        assertEquals(Themes.DARK.colors.keys, ok("""{"id":"u","displayName":"U","theme":{}}""").theme!!.colors.keys, "dark is the default base")
    }

    @Test fun aPromptIsKeptOnlyWhenItSaysSomething() {
        assertNull(ok("""{"id":"p","displayName":"P","prompt":{}}""").prompt)
        val p = ok("""{"id":"q","displayName":"Q","prompt":{"styleInstructions":"  Be bold. ","decisionLenses":["Is it bold?",""]}}""").prompt!!
        assertEquals("Be bold.", p.styleInstructions)
        assertEquals(listOf("Is it bold?"), p.decisionLenses)
    }

    @Test fun gifBucketsMapKeysToPurposesAndUnknownKeysGoToRandom() {
        val g = ok("""{"id":"g","displayName":"G","gifs":{"buckets":{"wake_greeting":["a","b"],"mystery":["c"],"calm_recovery":[]}}}""").gifs!!
        assertEquals(mapOf(PersonaGifPurpose.WAKE_GREETING to listOf("a", "b"), PersonaGifPurpose.RANDOM_STAGE to listOf("c")), g.buckets)
        assertNull(ok("""{"id":"h","displayName":"H","gifs":{"buckets":{}}}""").gifs)
    }

    @Test fun gifPurposeKeysAreReadByKeyOrNameOtherwiseRandom() {
        assertEquals(PersonaGifPurpose.WAKE_GREETING, PersonaGifPurpose.fromKey("wake_greeting"))
        assertEquals(PersonaGifPurpose.CELEBRATION_DONE, PersonaGifPurpose.fromKey(" CELEBRATION_DONE "))
        assertEquals(PersonaGifPurpose.RANDOM_STAGE, PersonaGifPurpose.fromKey(null))
        assertEquals(PersonaGifPurpose.RANDOM_STAGE, PersonaGifPurpose.fromKey("nonsense"))
        assertEquals(6, PersonaGifPurpose.entries.size)
    }

    @Test fun theImportedJsonIsKeptAsWrittenWithoutTheFence() {
        val res = reg.parseJsonPack("```json\n$hero\n```") as PersonaImportResult.Ok
        assertEquals(hero, res.canonicalJson)
    }

    // ---- what a switch says out loud

    @Test fun theConfirmationNamesWhatWasSwitchedTo() {
        assertTrue("Default" in reg.activationConfirmation(reg.DEFAULT))
        assertTrue("MJ Mode" in reg.activationConfirmation(reg.MJ))
        assertEquals("Onward! (Hero active.)", reg.activationConfirmation(ok(hero)))
        assertEquals("Switched to Plain.", reg.activationConfirmation(ok("""{"id":"plain","displayName":"Plain"}""")))
    }
}
