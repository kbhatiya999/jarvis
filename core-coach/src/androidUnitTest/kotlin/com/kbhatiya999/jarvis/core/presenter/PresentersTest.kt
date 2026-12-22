package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core presenter rules: navigation, fold/restore, queue hand-over boundary, validation, and filtering. */
class PresentersTest {
    private val reads = FakeReads()
    private val actions = FakeActions(reads)
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun worldNavigationSheetsFoldPlacementAndSnapshotRestore() {
        val w = WorldPresenter()
        w.onIntent(WorldIntent.Go(Destination.Broadsheet()))
        w.onIntent(WorldIntent.Go(Destination.Pensieve()))
        w.onIntent(WorldIntent.Go(Destination.QueueSheet))
        assertEquals(SpatialResolver.SheetPlacement.OVERLAY, w.state.value.placement)

        w.onIntent(WorldIntent.WindowChanged(wide = true))
        assertEquals(SpatialResolver.SheetPlacement.BESIDE, w.state.value.placement)
        assertEquals(Destination.Pensieve(), w.state.value.root)
        assertEquals(Destination.QueueSheet, w.state.value.sheet)

        w.onIntent(WorldIntent.Back)
        assertNull(w.state.value.sheet)
        assertEquals(Destination.Pensieve(), w.state.value.root)
        w.onIntent(WorldIntent.Back)
        assertEquals(Destination.Broadsheet(), w.state.value.root)
        w.onIntent(WorldIntent.Back)
        assertEquals(Destination.Stage, w.state.value.root)

        val a = WorldPresenter()
        a.onIntent(WorldIntent.Go(Destination.Settings(SettingsGroup.COACHING_VOICE)))
        a.onIntent(WorldIntent.Go(Destination.ItemSheet("abc")))
        a.onIntent(WorldIntent.WindowChanged(true))
        val b = WorldPresenter()
        b.onIntent(WorldIntent.Restore(a.state.value.snapshot()))
        assertEquals(Destination.Settings(SettingsGroup.COACHING_VOICE), b.state.value.root)
        assertEquals(Destination.ItemSheet("abc"), b.state.value.sheet)
        assertTrue(b.state.value.wide && b.state.value.restored)
        b.onIntent(WorldIntent.Restore("garbage"))
        assertEquals(Destination.Settings(SettingsGroup.COACHING_VOICE), b.state.value.root, "a bad snapshot changes nothing")

        val all = listOf(
            Destination.Stage, Destination.Broadsheet(BroadsheetPage.TALK), Destination.Pensieve(),
            Destination.Pensieve(PensieveSection.WEEKLY), Destination.Journal, Destination.Atlas,
            Destination.Settings(), Destination.Settings(SettingsGroup.PRIVACY_DATA),
            Destination.ItemSheet("a:b"), Destination.QueueSheet, Destination.PersonaSheet,
        )
        for (d in all) assertEquals(d, Destination.parse(d.key()), d.key())
    }

    @Test fun screenNamesResolveToDestinations() {
        val cases = listOf(
            Triple("chat", null, Destination.Broadsheet(BroadsheetPage.TALK)),
            Triple("show today", null, Destination.Broadsheet(BroadsheetPage.TODAY)),
            Triple("review", null, Destination.Pensieve()),
            Triple("structure", null, Destination.Landscape),
            Triple("the journal tab", null, Destination.Journal),
            Triple("help", null, Destination.Settings(SettingsGroup.HELP_ADVANCED)),
            Triple("item", "x", Destination.ItemSheet("x")),
            Triple("item", null, null),
            Triple("the moon", null, null),
        )
        for ((name, id, expected) in cases) assertEquals(expected, SpatialResolver.fromScreen(name, id), "$name/$id")
        val w = WorldPresenter()
        w.onIntent(WorldIntent.OpenScreen("journal"))
        assertEquals(Destination.Journal, w.state.value.root)
    }

    @Test fun queueSheetNeverHandsOverAndGeminiMemoryHandlesEmptyAndFailure() {
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.REQUEST, "r", "check", 1L, QueueView.Action.DROP)))
        var opened = 0
        val q = QueueSheetPresenter(reads, actions, openGeminiMemory = { opened++ })
        q.onIntent(QueueIntent.Refresh)
        q.onIntent(QueueIntent.Process)
        q.onIntent(QueueIntent.Drop("r"))
        q.onIntent(QueueIntent.Undo("c"))
        assertEquals(1, opened)
        assertEquals(0, actions.handOvers, "Process opens GeminiMemory; it never hands over")
        assertEquals(listOf("r"), actions.dropped)
        assertEquals(listOf("c"), actions.undone)

        val g = GeminiMemoryPresenter(reads, actions, scope)
        g.onIntent(GeminiMemoryIntent.Refresh)
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertEquals(1, actions.handOvers)
        assertFalse(g.state.value.handingOver)

        actions.failHandOver = true
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertTrue(g.state.value.message!!.text.startsWith("Could not hand over"))
        assertFalse(g.state.value.handingOver)

        reads.queue = QueueView.View(emptyList())
        q.onIntent(QueueIntent.Refresh)
        q.onIntent(QueueIntent.Process)
        assertEquals(1, opened, "empty queue opens nothing")
        g.onIntent(GeminiMemoryIntent.Refresh)
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertEquals(2, actions.handOvers, "empty queue hands nothing over")
    }

    @Test fun invalidInputsAreRejectedAcrossPresenters() {
        val b = BroadsheetPresenter(reads, actions)
        b.onIntent(BroadsheetIntent.SetFilter(GtdContext.HOME))
        assertEquals(listOf(GtdContext.HOME), reads.nowAsked)
        b.onIntent(BroadsheetIntent.Block("i1", "Send form", " "))
        assertTrue(actions.blocked.isEmpty())
        val first = assertNotNull(b.state.value.message)
        b.onIntent(BroadsheetIntent.Block("i1", "Send form", "waiting for stamp"))
        assertEquals(listOf(Triple("i1", "Send form", "waiting for stamp")), actions.blocked)
        assertNotEquals(first.revision, b.state.value.message?.revision)

        reads.tree = emptyTree().copy(areas = listOf(ParaTree.Area("a1", "Health", 0, emptyMap(), emptyList(), emptyList(), emptyList())))
        val l = LandscapePresenter(reads, actions, scope)
        l.onIntent(LandscapeIntent.Refresh)
        l.onIntent(LandscapeIntent.MarkReviewed("nope"))
        assertTrue(actions.reviewed.isEmpty())
        l.onIntent(LandscapeIntent.MarkReviewed("a1"))
        assertEquals(listOf("a1"), actions.reviewed)

        reads.items = mapOf("a" to detail("a", "Pay rent", homeId = "h"))
        val item = ItemSheetPresenter(reads)
        item.onIntent(ItemSheetIntent.Load("gone"))
        assertTrue(item.state.value.missing && item.state.value.detail == null)

        val persona = PersonaSheetPresenter(reads, actions)
        persona.onIntent(PersonaIntent.Refresh)
        persona.onIntent(PersonaIntent.Select("nobody"))
        assertEquals(PersonaPluginRegistry.DEFAULT_ID, reads.active)
        persona.onIntent(PersonaIntent.Select(PersonaPluginRegistry.MJ_ID))
        assertEquals(PersonaPluginRegistry.MJ_ID, reads.active)
    }

    @Test fun journalSearchesAndFiltersByMoodNewestFirst() {
        reads.entries = listOf(
            JournalEntry("1", "Slept badly", 100, mood = listOf("tired")),
            JournalEntry("2", "Good run in the park", 300, mood = listOf("happy")),
            JournalEntry("3", "Tired after the run", 200, mood = listOf("Tired")),
        )
        val p = JournalPresenter(reads)
        p.onIntent(JournalIntent.Refresh)
        assertEquals(listOf("2", "3", "1"), p.state.value.shown.map { it.id })
        p.onIntent(JournalIntent.Search("run"))
        assertEquals(listOf("2", "3"), p.state.value.shown.map { it.id })
        p.onIntent(JournalIntent.PickMood("tired"))
        assertEquals(listOf("3"), p.state.value.shown.map { it.id })
        assertEquals(listOf("happy", "tired"), p.state.value.moods)
    }

    @Test fun pensieveClampsWeeklyStages() {
        val p = PensievePresenter(reads)
        p.onIntent(PensieveIntent.ShowSection(PensieveSection.WEEKLY))
        repeat(5) { p.onIntent(PensieveIntent.NextStage) }
        assertEquals(2, p.state.value.weeklyStage)
        repeat(5) { p.onIntent(PensieveIntent.PreviousStage) }
        assertEquals(0, p.state.value.weeklyStage)
    }
}
