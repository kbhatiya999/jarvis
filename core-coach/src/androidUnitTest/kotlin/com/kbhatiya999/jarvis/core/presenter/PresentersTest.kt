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

/** 76/3.1 The presenters, with no Compose and no Memory: values in, state out. */
class PresentersTest {
    private val reads = FakeReads()
    private val actions = FakeActions(reads)
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    // ---- World
    @Test fun worldGoesToARootAndBackThroughTheTrail() {
        val w = WorldPresenter()
        w.onIntent(WorldIntent.Go(Destination.Broadsheet()))
        w.onIntent(WorldIntent.Go(Destination.Pensieve()))
        assertEquals(Destination.Pensieve(), w.state.value.root)
        w.onIntent(WorldIntent.Back)
        assertEquals(Destination.Broadsheet(), w.state.value.root)
        w.onIntent(WorldIntent.Back)
        assertEquals(Destination.Stage, w.state.value.root)
    }

    @Test fun aSheetOpensOverTheRootAndBackClosesItFirst() {
        val w = WorldPresenter()
        w.onIntent(WorldIntent.Go(Destination.Landscape))
        w.onIntent(WorldIntent.Go(Destination.ItemSheet("i1")))
        assertEquals(Destination.Landscape, w.state.value.root)
        assertEquals(Destination.ItemSheet("i1"), w.state.value.sheet)
        w.onIntent(WorldIntent.Back)
        assertNull(w.state.value.sheet)
        assertEquals(Destination.Landscape, w.state.value.root)
    }

    @Test fun theSheetGoesBesideTheRootWhenTheWindowIsWideAndKeepsItsPlaceAcrossTheFold() {
        val w = WorldPresenter()
        w.onIntent(WorldIntent.Go(Destination.Pensieve()))
        w.onIntent(WorldIntent.Go(Destination.QueueSheet))
        assertEquals(SpatialResolver.SheetPlacement.OVERLAY, w.state.value.placement)
        w.onIntent(WorldIntent.WindowChanged(wide = true))
        assertEquals(SpatialResolver.SheetPlacement.BESIDE, w.state.value.placement)
        assertEquals(Destination.Pensieve(), w.state.value.root)
        assertEquals(Destination.QueueSheet, w.state.value.sheet)
        w.onIntent(WorldIntent.WindowChanged(wide = false))
        assertEquals(SpatialResolver.SheetPlacement.OVERLAY, w.state.value.placement)
    }

    @Test fun theWorldComesBackFromAProcessDeathSnapshot() {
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
    }

    @Test fun screenNamesResolveToTheNewPlaces() {
        assertEquals(Destination.Broadsheet(BroadsheetPage.TALK), SpatialResolver.fromScreen("chat"))
        assertEquals(Destination.Broadsheet(BroadsheetPage.TODAY), SpatialResolver.fromScreen("show today"))
        assertEquals(Destination.Pensieve(), SpatialResolver.fromScreen("review"))
        assertEquals(Destination.Landscape, SpatialResolver.fromScreen("structure"))
        assertEquals(Destination.Journal, SpatialResolver.fromScreen("the journal tab"))
        assertEquals(Destination.Settings(SettingsGroup.HELP_ADVANCED), SpatialResolver.fromScreen("help"))
        assertEquals(Destination.ItemSheet("x"), SpatialResolver.fromScreen("item", "x"))
        assertNull(SpatialResolver.fromScreen("item"), "an item with no id is nowhere")
        assertNull(SpatialResolver.fromScreen("the moon"))
        val w = WorldPresenter()
        w.onIntent(WorldIntent.OpenScreen("journal"))
        assertEquals(Destination.Journal, w.state.value.root)
    }

    @Test fun everyDestinationSurvivesItsOwnKey() {
        val all = listOf(Destination.Stage, Destination.Broadsheet(BroadsheetPage.TALK), Destination.Pensieve(), Destination.Pensieve(PensieveSection.WEEKLY), Destination.Journal, Destination.Atlas,
            Destination.Settings(), Destination.Settings(SettingsGroup.PRIVACY_DATA), Destination.ItemSheet("a:b"), Destination.QueueSheet, Destination.PersonaSheet)
        for (d in all) assertEquals(d, Destination.parse(d.key()), d.key())
    }

    // ---- Stage
    @Test fun theStageShowsThePersonaTheFirstActionAndTheQueue() {
        reads.now = nowState(pick("t1", "Call the bank"))
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.TALK, "a", "talk", 1L, QueueView.Action.NONE, n = 2)), attentionLevel = QueueView.AttentionLevel.WARM)
        reads.active = PersonaPluginRegistry.MJ_ID
        val opened = ArrayList<Destination>()
        val s = StagePresenter(reads) { opened += it }
        s.onIntent(StageIntent.Refresh)
        with(s.state.value) {
            assertEquals("Call the bank", headline); assertEquals(2, queueCount); assertEquals(QueueView.AttentionLevel.WARM, queueLevel)
            assertEquals(PersonaPluginRegistry.MJ.displayName, personaName); assertTrue(themed); assertNotNull(badge)
        }
        s.onIntent(StageIntent.OpenQueue); s.onIntent(StageIntent.OpenPersona); s.onIntent(StageIntent.OpenToday)
        assertEquals(listOf(Destination.QueueSheet, Destination.PersonaSheet, Destination.Broadsheet(BroadsheetPage.TODAY)), opened)
    }

    @Test fun theStageSaysSoWhenNothingIsLeft() {
        val s = StagePresenter(reads)
        s.onIntent(StageIntent.Refresh)
        assertEquals("Nothing is left today.", s.state.value.headline)
        assertFalse(s.state.value.themed)
    }

    // ---- Broadsheet
    @Test fun todayLoadsForTheChosenFilterAndPagesSwitch() {
        val b = BroadsheetPresenter(reads, actions)
        b.onIntent(BroadsheetIntent.SetFilter(GtdContext.HOME))
        assertEquals(GtdContext.HOME, b.state.value.gtd)
        assertEquals(listOf(GtdContext.HOME), reads.nowAsked)
        assertNotNull(b.state.value.today)
        b.onIntent(BroadsheetIntent.ShowPage(BroadsheetPage.TALK))
        assertEquals(BroadsheetPage.TALK, b.state.value.page)
    }

    @Test fun blockingNeedsAWordAndThenShowsTheResultOnce() {
        val b = BroadsheetPresenter(reads, actions)
        b.onIntent(BroadsheetIntent.Block("i1", "Send form", " "))
        assertTrue(actions.blocked.isEmpty())
        val first = b.state.value.message
        assertNotNull(first)
        b.onIntent(BroadsheetIntent.Block("i1", "Send form", "waiting for the stamp"))
        assertEquals(listOf(Triple("i1", "Send form", "waiting for the stamp")), actions.blocked)
        assertEquals("Blocked Send form.", b.state.value.message?.text)
        assertNotEquals(first?.revision, b.state.value.message?.revision, "the same notice twice still counts as new")
    }

    @Test fun anItemOpensItsSheet() {
        val opened = ArrayList<Destination>()
        BroadsheetPresenter(reads, actions) { opened += it }.onIntent(BroadsheetIntent.OpenItem("i9"))
        assertEquals(listOf<Destination>(Destination.ItemSheet("i9")), opened)
    }

    // ---- Landscape (PARA)
    @Test fun landscapeReadsTheTreeAndMarksAnAreaReviewedOnlyIfItIsThere() {
        reads.tree = emptyTree().copy(areas = listOf(ParaTree.Area("a1", "Health", 0, emptyMap(), emptyList(), emptyList(), emptyList())))
        val l = LandscapePresenter(reads, actions, scope)
        assertNull(l.state.value.tree)
        l.onIntent(LandscapeIntent.Refresh)
        assertEquals(1, l.state.value.tree!!.areas.size)
        l.onIntent(LandscapeIntent.MarkReviewed("nope"))
        assertTrue(actions.reviewed.isEmpty())
        assertEquals("That area is not here.", l.state.value.message?.text)
        l.onIntent(LandscapeIntent.MarkReviewed("a1"))
        assertEquals(listOf("a1"), actions.reviewed)
        assertEquals("Reviewed.", l.state.value.message?.text)
    }

    // ---- Journal (a full page)
    @Test fun theJournalSearchesAndFiltersByMoodNewestFirst() {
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

    // ---- Pensieve (review and triage)
    @Test fun pensieveReadsWaitingAndWalksTheThreeWeeklyStages() {
        reads.tree = emptyTree().copy(waiting = listOf(ParaTree.Waiting("w1", "Reply from landlord", "Task", "landlord")))
        val opened = ArrayList<Destination>()
        val p = PensievePresenter(reads) { opened += it }
        p.onIntent(PensieveIntent.Refresh)
        assertEquals(listOf("w1"), p.state.value.waiting.map { it.id })
        p.onIntent(PensieveIntent.ShowSection(PensieveSection.WEEKLY))
        assertEquals(PensieveSection.WEEKLY, p.state.value.section)
        repeat(5) { p.onIntent(PensieveIntent.NextStage) }
        assertEquals(2, p.state.value.weeklyStage, "three stages: the last is 2")
        repeat(5) { p.onIntent(PensieveIntent.PreviousStage) }
        assertEquals(0, p.state.value.weeklyStage)
        p.onIntent(PensieveIntent.OpenItem("w1"))
        assertEquals(listOf<Destination>(Destination.ItemSheet("w1")), opened)
    }

    // ---- ItemSheet
    @Test fun anItemLoadsAndAMissingOneIsSaidNotThrown() {
        reads.items = mapOf("a" to detail("a", "Pay rent", homeId = "h"))
        val opened = ArrayList<Destination>()
        val s = ItemSheetPresenter(reads, { opened += it })
        s.onIntent(ItemSheetIntent.Load("a"))
        assertEquals("Pay rent", s.state.value.detail?.title)
        s.onIntent(ItemSheetIntent.OpenHome)
        assertEquals(listOf<Destination>(Destination.ItemSheet("h")), opened)
        s.onIntent(ItemSheetIntent.Load("gone"))
        assertTrue(s.state.value.missing && s.state.value.detail == null)
        s.onIntent(ItemSheetIntent.OpenHome)
        assertEquals(1, opened.size)
    }

    // ---- QueueSheet and Gemini and Memory (76/4.4)
    @Test fun handOverGoesToGeminiOnceAndShowsTheLine() {
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.REQUEST, "r", "check", 1L, QueueView.Action.DROP)))
        val g = GeminiMemoryPresenter(reads, actions, scope)
        g.onIntent(GeminiMemoryIntent.Refresh)
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertEquals(1, actions.handOvers)
        assertEquals("Handed over.", g.state.value.message?.text)
        assertFalse(g.state.value.handingOver)
    }

    @Test fun anEmptyQueueHandsNothingOverAndAFailureIsShown() {
        val g = GeminiMemoryPresenter(reads, actions, scope)
        g.onIntent(GeminiMemoryIntent.Refresh)
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertEquals(0, actions.handOvers)
        assertEquals("Nothing is queued for Gemini.", g.state.value.message?.text)
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.TALK, "t", "talk", 1L, QueueView.Action.NONE)))
        actions.failHandOver = true
        g.onIntent(GeminiMemoryIntent.Refresh)
        g.onIntent(GeminiMemoryIntent.HandOver)
        assertTrue(g.state.value.message!!.text.startsWith("Could not hand over"))
        assertFalse(g.state.value.handingOver)
    }

    @Test fun theQueueSheetNeverHandsOverItOnlyProcessesDropsAndUndoes() {
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.REQUEST, "r", "check", 1L, QueueView.Action.DROP)))
        var opened = 0
        var closed = 0
        val q = QueueSheetPresenter(reads, actions, openGeminiMemory = { opened++ }, close = { closed++ })
        q.onIntent(QueueIntent.Refresh)
        q.onIntent(QueueIntent.Process)
        q.onIntent(QueueIntent.OpenGeminiMemory)
        assertEquals(2, opened)
        assertEquals(0, actions.handOvers, "Process opens the place that hands over; it does not hand over")
        q.onIntent(QueueIntent.Drop("r")); q.onIntent(QueueIntent.Undo("c"))
        assertEquals(listOf("r"), actions.dropped); assertEquals(listOf("c"), actions.undone)
        q.onIntent(QueueIntent.Close)
        assertEquals(1, closed)
    }

    @Test fun processOnAnEmptyQueueSaysSoAndOpensNothing() {
        var opened = 0
        val q = QueueSheetPresenter(reads, actions, openGeminiMemory = { opened++ })
        q.onIntent(QueueIntent.Refresh)
        q.onIntent(QueueIntent.Process)
        assertEquals(0, opened)
        assertEquals("Nothing is queued for Gemini.", q.state.value.message?.text)
    }

    // ---- PersonaSheet
    @Test fun aPersonaIsChosenOnlyFromTheListAndMarkedActive() {
        val p = PersonaSheetPresenter(reads, actions)
        p.onIntent(PersonaIntent.Refresh)
        assertEquals(PersonaPluginRegistry.DEFAULT_ID, p.state.value.options.single { it.active }.id)
        p.onIntent(PersonaIntent.Select("nobody"))
        assertEquals("That persona is not here.", p.state.value.message?.text)
        assertEquals(PersonaPluginRegistry.DEFAULT_ID, reads.active)
        p.onIntent(PersonaIntent.Select(PersonaPluginRegistry.MJ_ID))
        assertEquals(PersonaPluginRegistry.MJ_ID, reads.active)
        assertEquals(PersonaPluginRegistry.MJ_ID, p.state.value.options.single { it.active }.id)
    }

    // ---- Atlas
    @Test fun theAtlasListsEveryPlaceAndShowsTheQueueCount() {
        reads.queue = QueueView.View(listOf(QueueView.Entry(QueueView.Kind.TALK, "t", "talk", 1L, QueueView.Action.NONE, n = 3)))
        val opened = ArrayList<Destination>()
        val a = AtlasPresenter(reads) { opened += it }
        a.onIntent(AtlasIntent.Refresh)
        assertEquals(3, a.state.value.entries.single { it.destination == Destination.QueueSheet }.count)
        assertEquals(9, a.state.value.entries.size)
        assertTrue(a.state.value.entries.any { it.destination == Destination.Journal }, "the journal is a page reached from the atlas")
        a.onIntent(AtlasIntent.Open(Destination.Journal))
        assertEquals(listOf<Destination>(Destination.Journal), opened)
    }

    // ---- Settings
    @Test fun settingsHasSevenGroupsAnAdvancedFoldAndOnlyBadgesAboveZero() {
        reads.badges = mapOf(SettingsGroup.GEMINI_MEMORY to 2, SettingsGroup.PRIVACY_DATA to 0)
        val s = SettingsPresenter(reads)
        assertEquals(7, s.state.value.groups.size)
        assertEquals(listOf("Gemini and Memory", "Coaching and Voice", "Models and Keys", "Permissions and Phone", "Look and Language", "Privacy and Data", "Help and Advanced"), s.state.value.groups.map { it.label })
        assertEquals(listOf("Usage", "Logs", "Phone copy snapshot", "Run setup again", "Custom model entry"), s.state.value.advancedEntries)
        s.onIntent(SettingsIntent.Refresh)
        assertEquals(mapOf(SettingsGroup.GEMINI_MEMORY to 2), s.state.value.badges)
        s.onIntent(SettingsIntent.OpenGroup(SettingsGroup.MODELS_KEYS))
        assertEquals(SettingsGroup.MODELS_KEYS, s.state.value.open)
        s.onIntent(SettingsIntent.CloseGroup)
        assertNull(s.state.value.open)
        s.onIntent(SettingsIntent.ToggleAdvanced)
        assertTrue(s.state.value.advancedOpen)
    }
}
