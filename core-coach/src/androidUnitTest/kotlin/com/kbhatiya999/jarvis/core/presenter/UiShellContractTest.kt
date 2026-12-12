package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.TrayItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiShellContractTest {
    private val tray = Destination.Landscape

    @Test fun widthClassSplitsAt600() {
        assertEquals(WidthClass.COMPACT, WidthClass.of(599))
        assertEquals(WidthClass.EXPANDED, WidthClass.of(600))
    }

    @Test fun narrowIsOnePaneWithSheetOverAndWideIsTwoPanesWithSheetBeside() {
        val s = ShellState(root = tray, sheet = Destination.PersonaSheet)
        val narrow = UiShellContract.layout(s, 411)
        assertEquals(1, narrow.panes); assertEquals(SpatialResolver.SheetPlacement.OVERLAY, narrow.placement)
        val wide = UiShellContract.layout(s, 840)
        assertEquals(2, wide.panes); assertEquals(SpatialResolver.SheetPlacement.BESIDE, wide.placement)
        assertEquals(SpatialResolver.SheetPlacement.NONE, UiShellContract.layout(ShellState(), 840).placement)
    }

    @Test fun openingARootKeepsABackStackAndBackWalksIt() {
        var s = ShellState()
        s = UiShellContract.reduce(s, ShellIntent.Open(tray))
        s = UiShellContract.reduce(s, ShellIntent.Open(Destination.Atlas))
        assertEquals(Destination.Atlas, s.root)
        s = UiShellContract.reduce(s, ShellIntent.Back); assertEquals(tray, s.root)
        s = UiShellContract.reduce(s, ShellIntent.Back); assertEquals(Destination.Broadsheet(BroadsheetPage.TALK), s.root)
        assertEquals(s, UiShellContract.reduce(s, ShellIntent.Back), "nothing left to go back to")
    }

    @Test fun backClosesTheSheetFirst() {
        val s = ShellState(root = tray, sheet = Destination.PersonaSheet, back = listOf(Destination.Atlas))
        val one = UiShellContract.reduce(s, ShellIntent.Back)
        assertNull(one.sheet); assertEquals(tray, one.root)
    }

    @Test fun theQueueSheetOpensOnlyFromThePill() {
        val s = ShellState()
        assertEquals(s, UiShellContract.reduce(s, ShellIntent.Open(Destination.QueueSheet)), "Open(QueueSheet) is ignored")
        assertEquals(Destination.QueueSheet, UiShellContract.reduce(s, ShellIntent.OpenQueue).sheet)
        assertNull(UiShellContract.reduce(UiShellContract.reduce(s, ShellIntent.OpenQueue), ShellIntent.CloseSheet).sheet)
    }

    private fun entries(n: Int) = List(n) { QueueView.Entry(QueueView.Kind.REQUEST, "r$it", "x$it", 1L, QueueView.Action.DROP) }
    private fun level(n: Int, failed: Int = 0, hard: Boolean = false) = QueueView.of(
        emptyList(), emptyList(), List(n) { TrayItem("t$it", "ask $it", 1L + it, com.kbhatiya999.jarvis.core.memory.Source.TEXT, "why", emptyList(), null) }, nowMs = 2L, failedWrites = failed, hasHardDeadline = hard,
    ).attentionLevel

    @Test fun levelsFollowRule26() {
        assertEquals(QueueView.AttentionLevel.HIDDEN, level(0))
        for (n in 1..2) assertEquals(QueueView.AttentionLevel.CALM, level(n), "$n queued is neutral")
        assertEquals(QueueView.AttentionLevel.WARM, level(5)); assertEquals(QueueView.AttentionLevel.WARM, level(9))
        assertEquals(QueueView.AttentionLevel.URGENT, level(10), "10 or more is red")
        assertEquals(QueueView.AttentionLevel.URGENT, level(1, hard = true), "a hard cutoff is red")
        assertEquals(QueueView.AttentionLevel.URGENT, level(1, failed = 1), "a failed sync is red")
    }

    @Test fun pillProcessIsOneTapOnlyWhenRed() {
        val calm = QueueView.View(entries(4), attentionLevel = QueueView.AttentionLevel.CALM)
        assertEquals(QueueView.AttentionLevel.CALM, UiShellContract.pill(calm).level)
        assertFalse(UiShellContract.pill(calm).processOneTap)
        val red = QueueView.View(entries(10), attentionLevel = QueueView.AttentionLevel.URGENT)
        assertTrue(UiShellContract.pill(red).processOneTap)
        assertEquals("10 queued", UiShellContract.pill(red).label)
    }

    @Test fun anEmptyQueueHidesThePillButAnAuthIssueShowsIt() {
        assertFalse(UiShellContract.pill(QueueView.View(emptyList())).visible)
        val auth = QueueView.View(emptyList(), attentionLevel = QueueView.AttentionLevel.URGENT, authIssues = listOf(QueueView.AuthIssue("s", "Sign in again", "memory")))
        val pill = UiShellContract.pill(auth)
        assertTrue(pill.visible); assertEquals("Sign-in needed: 1", pill.label); assertFalse(pill.processOneTap)
    }

    @Test fun routeNamesMapToTabsAndTopLevel() {
        assertTrue(UiShellContract.isTopLevel(null) && UiShellContract.isTopLevel("mind") && UiShellContract.isTopLevel("para"))
        assertFalse(UiShellContract.isTopLevel("settings") || UiShellContract.isTopLevel("gemini") || UiShellContract.isTopLevel("item"))
        assertEquals("now", UiShellContract.navTab("today")); assertEquals("review", UiShellContract.navTab("plan")); assertEquals("chat", UiShellContract.navTab("settings"))
    }
}
