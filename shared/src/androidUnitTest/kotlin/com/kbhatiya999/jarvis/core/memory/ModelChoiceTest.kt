package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.stringListJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ModelRef
import dev.freellm.Provider

/** The model lists (free tier, newest first) and the ticks that choose which models run light and heavy requests. */
class ModelChoiceTest {
    private class Harness(val platform: FakePlatform = FakePlatform()) {
        fun settings() = MemorySettings(platform, { null }) { }
    }

    private val free = ModelCatalog.defaults.filter { it.tier == Tier.FREE }

    @Test fun idsAreUniqueAndAPaidModelIsNeverTickedUntilThePersonTicksIt() {
        assertEquals(ModelCatalog.defaults.size, ModelCatalog.defaults.map { it.ref }.toSet().size)
        assertTrue(ModelCatalog.defaults.filter { it.tier == Tier.PAID }.all { it.roles.isEmpty() }, "a paid model is never suggested")
        for (c in TaskClass.entries) assertTrue(ModelCatalog.suggested(c).none { ref -> ModelCatalog.defaults.first { it.ref == ref }.tier == Tier.PAID })
        assertTrue(ModelCatalog.suggested(TaskClass.LIGHT).isNotEmpty() && ModelCatalog.suggested(TaskClass.HEAVY).isNotEmpty())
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

    /** 12/2.2: the daily limit is none by default; "reset everyone" sets the old value to none once and later choices stay. */
}
