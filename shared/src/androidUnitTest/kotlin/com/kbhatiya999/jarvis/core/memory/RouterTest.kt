package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import dev.freellm.ModelRef
import dev.freellm.Provider

/** The rule table of docs/v3/03-android-thin-client.md 4.3, one test per rule and the two standing guarantees. */
class RouterTest {
    private val gemini = setOf(Provider.GEMINI)
    private val all = Provider.entries.toSet()

    private fun input(
        source: Source = Source.TEXT,
        needsMemory: Boolean = true,
        taskClass: TaskClass = TaskClass.LIGHT,
        toggle: Boolean = false,
        keys: Set<Provider> = gemini,
        online: Boolean = true,
        configured: Boolean = true,
        reachable: Boolean = true,
        quota: Boolean = false,
        picks: Map<TaskClass, ModelRef> = emptyMap(),
    ) = RouteInput(source, needsMemory, taskClass, toggle, keys, online, configured, reachable, quota, picks.mapValues { listOf(it.value) })

    @Test fun rule1_noMemoryNeeded_isVoiceOnly() {
        assertIs<Route.VoiceOnly>(Router.route(input(needsMemory = false, toggle = true, keys = all)))
    }

    @Test fun rule2_localRunNeedsMemoryOnThePhone() {
        // Toggle ON can only run here, so it cannot fall back to a hand-off.
        assertIs<Route.VoiceOnly>(Router.route(input(toggle = true, keys = all, configured = false)))
        assertIs<Route.VoiceOnly>(Router.route(input(toggle = true, keys = all, reachable = false)))
        // Toggle OFF from a person: Gemini has its own connector, so a hand-off still works and nothing is pretended.
        assertEquals(Route.HandOff, Router.route(input(configured = false)))
        assertEquals(Route.HandOff, Router.route(input(reachable = false, taskClass = TaskClass.LIGHT)))
        // An alarm has nobody to paste: it cannot hand off.
        assertIs<Route.VoiceOnly>(Router.route(input(source = Source.WAKE, configured = false)))
    }

    @Test fun rule3_toggleOn_runsLocallyAndNeverHandsOff() {
        for (cls in TaskClass.entries) for (src in Source.entries) {
            val r = Router.route(input(source = src, taskClass = cls, toggle = true, keys = all))
            assertIs<Route.Local>(r, "toggle ON, $cls, $src")
        }
        // Even with nothing usable it waits; it never hands off.
        assertIs<Route.Defer>(Router.route(input(toggle = true, keys = emptySet())))
        assertIs<Route.Defer>(Router.route(input(toggle = true, keys = gemini, quota = true)))
    }

    @Test fun rule3_toggleOn_usesThePickWhenItsProviderHasAKey() {
        val pick = ModelRef(Provider.GROQ, "my-model")
        val r = Router.route(input(toggle = true, keys = all, taskClass = TaskClass.HEAVY, picks = mapOf(TaskClass.HEAVY to pick)))
        assertEquals(Route.Local(pick), r)
        // The pick's provider has no key: fall back to the catalogue.
        val r2 = Router.route(input(toggle = true, keys = gemini, taskClass = TaskClass.HEAVY, picks = mapOf(TaskClass.HEAVY to pick)))
        assertEquals(Provider.GEMINI, (r2 as Route.Local).model.provider)
    }

    @Test fun toggleOff_neverUsesGroqOrOpenRouter() {
        val pick = ModelRef(Provider.OPENROUTER, "x/y")
        for (cls in TaskClass.entries) for (src in Source.entries) {
            val r = Router.route(input(source = src, taskClass = cls, toggle = false, keys = all, picks = mapOf(cls to pick)))
            if (r is Route.Local) assertEquals(Provider.GEMINI, r.model.provider, "$cls $src")
        }
    }

    @Test fun rule4_toggleOff_light_runsOnGemini() {
        val r = Router.route(input(taskClass = TaskClass.LIGHT))
        assertEquals(Provider.GEMINI, (r as Route.Local).model.provider)
    }

    @Test fun rule4_toggleOff_light_quotaHit_handsOffOrDefers() {
        assertEquals(Route.HandOff, Router.route(input(taskClass = TaskClass.LIGHT, quota = true)))
        assertIs<Route.Defer>(Router.route(input(source = Source.WAKE, taskClass = TaskClass.LIGHT, quota = true)))
        assertEquals(Route.HandOff, Router.route(input(taskClass = TaskClass.LIGHT, keys = emptySet())))
    }

    @Test fun rule5_toggleOff_heavy_handsOff_forVoiceTextAndNotification() {
        for (src in listOf(Source.VOICE, Source.TEXT, Source.NOTIFICATION)) {
            assertEquals(Route.HandOff, Router.route(input(source = src, taskClass = TaskClass.HEAVY)), "$src")
        }
    }

    @Test fun rule6_toggleOff_heavy_alarm_runsOnGemini() {
        val r = Router.route(input(source = Source.WAKE, taskClass = TaskClass.HEAVY))
        assertEquals(Provider.GEMINI, (r as Route.Local).model.provider)
        assertIs<Route.Defer>(Router.route(input(source = Source.WAKE, taskClass = TaskClass.HEAVY, quota = true)))
    }

    @Test fun rule7_offline_defers() {
        assertIs<Route.Defer>(Router.route(input(online = false)))
        assertIs<Route.Defer>(Router.route(input(online = false, toggle = true, keys = all)))
    }

    @Test fun rule1_beatsEverythingElse() {
        assertIs<Route.VoiceOnly>(Router.route(input(needsMemory = false, online = false)))
    }

    @Test fun handOffNeverHappensWithToggleOn_acrossAllInputs() {
        var checked = 0
        for (src in Source.entries) for (cls in TaskClass.entries) for (cfg in listOf(true, false)) for (rch in listOf(true, false))
            for (q in listOf(true, false)) for (keys in listOf(emptySet(), gemini, all)) {
                val r = Router.route(input(source = src, taskClass = cls, toggle = true, configured = cfg, reachable = rch, quota = q, keys = keys))
                assertFalse(r === Route.HandOff, "toggle ON handed off: $src $cls cfg=$cfg rch=$rch q=$q keys=$keys")
                checked++
            }
        assertTrue(checked > 100)
    }
}
