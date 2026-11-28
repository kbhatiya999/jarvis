package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.stringListJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The model lists (free tier, newest first) and the ticks that choose which models run light and heavy requests. */
class ModelChoiceTest {
    private class Harness(val platform: FakePlatform = FakePlatform()) {
        fun settings() = MemorySettings(platform, { null }) { }
    }

    private val free = ModelCatalog.defaults.filter { it.tier == Tier.FREE }

    @Test fun everyProvidersFreeModelsAreListedNewestFirst() {
        for (p in Provider.entries) {
            val dates = free.filter { it.provider == p }.map { it.released ?: error("${it.id} has no release date") }
            assertTrue(dates.isNotEmpty(), "$p has free models")
            assertEquals(dates.sortedDescending(), dates, "$p: latest to oldest")
        }
        assertEquals("gemini-4-hydrogen", free.first { it.provider == Provider.GEMINI }.id, "Google's newest free model leads")
    }

    @Test fun modelsTheProvidersHaveRetiredAreNotListed() {
        val retired = listOf(
            "gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-3.7-flash", "gemini-3.5-flash", // Google: deprecated, or only forwarding to a newer model
            "llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen/qwen3.6-27b", "qwen/qwen3-32b", "meta-llama/llama-4-scout-17b-16e-instruct", // Groq: shut down for free accounts
        )
        assertEquals(emptyList(), ModelCatalog.defaults.map { it.id }.filter { it in retired })
        val paidOnlyAtGoogle = listOf("gemini-4-carbon", "gemini-4-neon", "gemini-4-argon", "gemini-3.1-pro-preview")
        assertEquals(emptyList(), ModelCatalog.defaults.filter { it.provider == Provider.GEMINI }.map { it.id }.filter { it in paidOnlyAtGoogle })
    }

    @Test fun idsAreUniqueAndAPaidModelIsNeverTickedUntilThePersonTicksIt() {
        assertEquals(ModelCatalog.defaults.size, ModelCatalog.defaults.map { it.ref }.toSet().size)
        assertTrue(ModelCatalog.defaults.filter { it.tier == Tier.PAID }.all { it.roles.isEmpty() }, "a paid model is never suggested")
        for (c in TaskClass.entries) assertTrue(ModelCatalog.suggested(c).none { ref -> ModelCatalog.defaults.first { it.ref == ref }.tier == Tier.PAID })
        assertTrue(ModelCatalog.suggested(TaskClass.LIGHT).isNotEmpty() && ModelCatalog.suggested(TaskClass.HEAVY).isNotEmpty())
    }

    @Test fun untilSomethingIsTickedTheSuggestedModelsAreTheTicked() {
        val s = Harness().settings()
        assertEquals(ModelCatalog.suggested(TaskClass.LIGHT), s.chosen(TaskClass.LIGHT))
        assertEquals(ModelCatalog.suggested(TaskClass.HEAVY), s.chosen(TaskClass.HEAVY))
        assertFalse(s.hasOwnChoice(TaskClass.LIGHT))
        // a lite model is suggested for light requests and not for heavy ones
        val lite = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite")
        assertTrue(s.isChecked(TaskClass.LIGHT, lite) && !s.isChecked(TaskClass.HEAVY, lite))
    }

    @Test fun lightAndHeavyAreTickedSeparatelyAndKeepTheListsOrder() {
        val h = Harness(); val s = h.settings()
        val lite = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite"); val big = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
        s.setChecked(TaskClass.HEAVY, lite, true)
        assertTrue(s.isChecked(TaskClass.HEAVY, lite) && s.isChecked(TaskClass.HEAVY, big), "ticking one does not untick the others")
        assertTrue(s.chosen(TaskClass.HEAVY).indexOf(big) < s.chosen(TaskClass.HEAVY).indexOf(lite), "the newest listed first, whatever the order of ticking")
        s.setChecked(TaskClass.LIGHT, big, false)
        assertFalse(s.isChecked(TaskClass.LIGHT, big)); assertTrue(s.isChecked(TaskClass.HEAVY, big), "light and heavy are separate")
        assertTrue(s.hasOwnChoice(TaskClass.LIGHT))
        val again = h.settings()
        assertEquals(s.chosen(TaskClass.LIGHT), again.chosen(TaskClass.LIGHT), "kept across a restart")
        assertEquals(s.chosen(TaskClass.HEAVY), again.chosen(TaskClass.HEAVY))
    }

    @Test fun geminiHydrogenIsListedButOffByDefault() {
        val hydrogen = ModelRef(Provider.GEMINI, "gemini-4-hydrogen")
        assertTrue(ModelCatalog.listed().any { it.ref == hydrogen }, "it is still in the list, to tick")
        for (c in TaskClass.entries) assertFalse(hydrogen in ModelCatalog.suggested(c), "not suggested for $c")
        val s = Harness().settings()
        for (c in TaskClass.entries) assertFalse(s.isChecked(c, hydrogen), "not ticked for $c on a fresh phone")
        assertTrue(ModelCatalog.first(Role.HEAVY, setOf(Provider.GEMINI))?.id != "gemini-4-hydrogen")
        s.setChecked(TaskClass.HEAVY, hydrogen, true)
        assertTrue(s.isChecked(TaskClass.HEAVY, hydrogen), "the person can still tick it")
    }

    @Test fun aPhoneThatHadHydrogenTickedLosesItOnceAndKeepsItIfTickedAgain() {
        val h = Harness()
        val hydrogen = ModelRef(Provider.GEMINI, "gemini-4-hydrogen"); val flash = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
        // Own choices made before: Hydrogen and a Flash model ticked for heavy, only Hydrogen for light.
        h.platform.store("jarvis_memory").set("chosen_HEAVY", stringListJson(listOf(hydrogen.encode(), flash.encode())))
        h.platform.store("jarvis_memory").set("chosen_LIGHT", stringListJson(listOf(hydrogen.encode())))
        val s = h.settings()
        assertEquals(listOf(flash), s.chosen(TaskClass.HEAVY), "unticked, the rest is left alone")
        assertEquals(emptyList(), s.chosen(TaskClass.LIGHT), "an own choice that held only Hydrogen is now empty, as the screen shows")
        s.setChecked(TaskClass.HEAVY, hydrogen, true)
        assertTrue(s.isChecked(TaskClass.HEAVY, hydrogen))
        assertTrue(h.settings().isChecked(TaskClass.HEAVY, hydrogen), "ticked again, it stays ticked after a restart: the switch-off happens once")
    }

    @Test fun jarvisAsksForGeminiAndGroqAndOpenRouterIsOptional() {
        var gemini: String? = null // the app keeps the Gemini key itself; the settings read and write it through these
        val s = MemorySettings(FakePlatform(), { gemini }) { gemini = it }
        assertEquals(listOf(Provider.GEMINI, Provider.GROQ), s.missingKeys(), "OpenRouter is never asked for")
        assertTrue(Provider.OPENROUTER.optional && !Provider.GEMINI.optional && !Provider.GROQ.optional)
        s.addKey(Provider.GROQ, "Groq key", "gsk_test")
        assertEquals(listOf(Provider.GEMINI), s.missingKeys())
        s.setKey(Provider.GEMINI, "AIza-test")
        assertEquals(emptyList(), s.missingKeys(), "Gemini and Groq are enough: Jarvis opens without OpenRouter")
        s.addKey(Provider.OPENROUTER, "OpenRouter key", "sk-or-v1-test")
        assertEquals(emptyList(), s.missingKeys())
        s.removeKey(Provider.GROQ, s.activeKey(Provider.GROQ)!!.id)
        assertEquals(listOf(Provider.GROQ), s.missingKeys(), "remove one and it is asked for again")
        assertEquals("https://console.groq.com/keys", s.keyPage(Provider.GROQ))
        assertEquals("https://openrouter.ai/settings/keys", s.keyPage(Provider.OPENROUTER))
    }

    @Test fun groqsKeyStepsSayToPickNoExpiration() {
        val steps = ProviderLinks.keySteps(Provider.GROQ)
        assertTrue(steps.any { "Create API Key" in it }, "$steps")
        assertTrue(steps.any { "any name" in it && "No expiration" in it }, "name anything and no expiration: $steps")
        assertTrue(steps.last().startsWith("Paste"))
        val router = ProviderLinks.keySteps(Provider.OPENROUTER)
        assertTrue(router.any { "Individual" in it && "Next" in it } && router.any { "Your API key" in it }, "individual, next, then the key under Your API key: $router")
        for (p in Provider.entries) assertTrue(ProviderLinks.keySteps(p).size >= 3 && ProviderLinks.keySteps(p).none { it.isBlank() }, "$p has steps")
    }

    @Test fun everythingCanBeUntickedAndReset() {
        val s = Harness().settings()
        s.setChosen(TaskClass.LIGHT, emptyList())
        assertTrue(s.chosen(TaskClass.LIGHT).isEmpty(), "nothing ticked stays nothing ticked: the screen says what then happens")
        s.resetChosen(TaskClass.LIGHT)
        assertEquals(ModelCatalog.suggested(TaskClass.LIGHT), s.chosen(TaskClass.LIGHT))
        assertFalse(s.hasOwnChoice(TaskClass.LIGHT))
    }

    @Test fun aNameThePersonAddedCanBeTickedAndUntickedWhenRemoved() {
        val s = Harness().settings()
        val mine = ModelRef(Provider.GROQ, "my/model")
        s.setChecked(TaskClass.HEAVY, mine, true)
        assertFalse(s.isChecked(TaskClass.HEAVY, mine), "a name that is not listed is not ticked")
        s.addCustom(Provider.GROQ, "my/model")
        s.setChecked(TaskClass.HEAVY, mine, true)
        assertTrue(s.isChecked(TaskClass.HEAVY, mine) && s.isChecked(TaskClass.LIGHT, mine).not())
        assertTrue("my/model" in s.inUse(Provider.GROQ))
        s.removeCustom(Provider.GROQ, "my/model")
        assertFalse(mine in s.chosen(TaskClass.HEAVY)); assertTrue("my/model" !in s.inUse(Provider.GROQ))
    }

    @Test fun anOldSinglePickBecomesATickedModelAlongsideTheSuggestedOnes() {
        val h = Harness()
        h.platform.store("jarvis_memory").set("pick_HEAVY", ModelRef(Provider.GEMINI, "gemini-3.6-flash").encode())
        val s = h.settings()
        val heavy = s.chosen(TaskClass.HEAVY)
        assertEquals(ModelRef(Provider.GEMINI, "gemini-3.6-flash"), heavy.first { it.provider == Provider.GEMINI && it.id == "gemini-3.6-flash" })
        assertTrue(heavy.containsAll(ModelCatalog.suggested(TaskClass.HEAVY)), "what was suggested stays")
        assertNull(h.platform.store("jarvis_memory").get("pick_HEAVY"), "migrated once")
        assertTrue(s.hasOwnChoice(TaskClass.HEAVY))
    }

    @Test fun theRouterRunsTheFirstTickedModelWhoseProviderIsAllowed() {
        val all = setOf(Provider.GEMINI, Provider.GROQ, Provider.OPENROUTER)
        val g = ModelRef(Provider.GEMINI, "gemini-3.6-flash"); val q = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        fun route(toggle: Boolean, keys: Set<Provider>, vararg chosen: ModelRef, quota: Boolean = false) =
            Router.route(RouteInput(Source.TEXT, true, TaskClass.HEAVY, toggle, keys, geminiQuotaHit = quota, chosen = mapOf(TaskClass.HEAVY to chosen.toList())))
        assertEquals(Route.Local(q), route(true, all, q, g), "the first ticked, in the order given")
        assertEquals(Route.Local(g), route(true, all, g, q))
        assertEquals(Route.Local(q), route(true, all, g, q, quota = true), "Gemini is out of quota: the next ticked model runs")
        assertEquals(Route.Local(g), route(true, setOf(Provider.GEMINI), q, g), "a ticked model whose provider has no key is skipped")
        val none = route(true, all)
        assertEquals(ModelCatalog.first(Role.HEAVY, all)!!.ref, (none as Route.Local).model, "nothing ticked: the catalogue's first suggestion")
    }

    @Test fun theTalkativenessDialIsTheThreeNumbersAndCustomWhenTheyAreNot() {
        val s = Harness().settings()
        s.talkativeness = Talkativeness.RARELY
        assertEquals(Triple(4, 60, 6), Triple(s.dailyCap, s.minGapMinutes, s.floorHours))
        s.talkativeness = Talkativeness.OFTEN; assertEquals(Talkativeness.OFTEN, s.talkativeness)
        s.talkativeness = Talkativeness.BALANCED; assertEquals(Triple(8, 20, 3), Triple(s.dailyCap, s.minGapMinutes, s.floorHours))
        s.dailyCap = 5
        assertNull(s.talkativeness, "own numbers are Custom")
        s.talkativeness = null; assertEquals(5, s.dailyCap, "choosing Custom changes nothing")
    }
}
