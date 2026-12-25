package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 145/40.118 Speak up stays off, and the one-time notice card only shows for affected existing installs. */
class ProactiveStaysOffTest {
    @Test fun resetLimitsOnceKeepsProactiveOffAndHidesCard() {
        val platform = FakePlatform(1_700_000_000_000L)
        val store = platform.store("jarvis_memory")
        store.set("neo4j_url", "neo4j+s://example.databases.neo4j.io")
        store.set("proactive", "false")
        val settings = MemorySettings(platform, { null }, {})

        settings.resetLimitsOnce()

        assertFalse(settings.proactive, "Stored proactive=false must stay false")
        assertEquals("false", store.get("proactive"))
        assertFalse(settings.showProactiveResetCard, "Installs running the fixed reset must never see the card")
    }

    @Test fun existingInstallThatRanOldResetAndHasProactiveTrueSeesCardOnce() {
        val platform = FakePlatform(1_700_000_000_000L)
        val store = platform.store("jarvis_memory")
        store.set("neo4j_url", "neo4j+s://example.databases.neo4j.io")
        store.set("removed_choices_reset", "1")
        store.set("proactive", "true")
        val settings = MemorySettings(platform, { null }, {})

        assertTrue(settings.showProactiveResetCard)

        settings.answerProactiveResetCard(keepOn = false)
        assertFalse(settings.proactive)
        assertFalse(settings.showProactiveResetCard)
    }

    @Test fun keepOnDismissesCardWithoutTurningOffProactive() {
        val platform = FakePlatform(1_700_000_000_000L)
        val store = platform.store("jarvis_memory")
        store.set("neo4j_url", "neo4j+s://example.databases.neo4j.io")
        store.set("removed_choices_reset", "1")
        store.set("proactive", "true")
        val settings = MemorySettings(platform, { null }, {})

        assertTrue(settings.showProactiveResetCard)
        settings.answerProactiveResetCard(keepOn = true)
        assertTrue(settings.proactive)
        assertFalse(settings.showProactiveResetCard)
    }

    @Test fun newInstallOrProactiveFalseNeverSeesCard() {
        val fresh = FakePlatform(1_700_000_000_000L)
        val freshStore = fresh.store("jarvis_memory")
        freshStore.set("removed_choices_reset", "1")
        freshStore.set("proactive", "true")
        val freshSettings = MemorySettings(fresh, { null }, {})
        assertFalse(freshSettings.showProactiveResetCard, "New install must not see the card")

        val off = FakePlatform(1_700_000_000_000L)
        val offStore = off.store("jarvis_memory")
        offStore.set("neo4j_url", "neo4j+s://example.databases.neo4j.io")
        offStore.set("removed_choices_reset", "1")
        offStore.set("proactive", "false")
        val offSettings = MemorySettings(off, { null }, {})
        assertFalse(offSettings.showProactiveResetCard, "Install already set to false must not see the card")
    }
}
