package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.TrayItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiShellContractTest {
    private val tray = Destination.Landscape

    @Test fun layoutBackStackAndQueuePillBoundary() {
        assertEquals(WidthClass.COMPACT, WidthClass.of(599))
        assertEquals(WidthClass.EXPANDED, WidthClass.of(600))
        val shown = ShellState(root = tray, sheet = Destination.PersonaSheet)
        assertEquals(1, UiShellContract.layout(shown, 411).panes)
        assertEquals(SpatialResolver.SheetPlacement.OVERLAY, UiShellContract.layout(shown, 411).placement)
        assertEquals(2, UiShellContract.layout(shown, 840).panes)
        assertEquals(SpatialResolver.SheetPlacement.BESIDE, UiShellContract.layout(shown, 840).placement)
        assertEquals(SpatialResolver.SheetPlacement.NONE, UiShellContract.layout(ShellState(), 840).placement)

        var s = ShellState()
        s = UiShellContract.reduce(s, ShellIntent.Open(tray))
        s = UiShellContract.reduce(s, ShellIntent.Open(Destination.Atlas))
        assertEquals(s, UiShellContract.reduce(s, ShellIntent.Open(Destination.QueueSheet)), "Open(QueueSheet) is ignored")
        s = UiShellContract.reduce(s, ShellIntent.OpenQueue)
        assertEquals(Destination.QueueSheet, s.sheet)
        s = UiShellContract.reduce(s, ShellIntent.Back)
        assertNull(s.sheet)
        assertEquals(Destination.Atlas, s.root)
        s = UiShellContract.reduce(s, ShellIntent.Back)
        assertEquals(tray, s.root)
        s = UiShellContract.reduce(s, ShellIntent.Back)
        assertEquals(Destination.Broadsheet(BroadsheetPage.TALK), s.root)
        assertEquals(s, UiShellContract.reduce(s, ShellIntent.Back))
    }

    @Test fun attentionLevelsAndPillPolicy() {
        fun level(n: Int, failed: Int = 0, hard: Boolean = false) = QueueView.of(
            emptyList(), emptyList(),
            List(n) { TrayItem("t$it", "ask $it", 1L + it, Source.TEXT, "why", emptyList(), null) },
            nowMs = 2L, failedWrites = failed, hasHardDeadline = hard,
        ).attentionLevel

        val cases = listOf(
            Triple(0, 0 to false, QueueView.AttentionLevel.HIDDEN),
            Triple(1, 0 to false, QueueView.AttentionLevel.CALM),
            Triple(2, 0 to false, QueueView.AttentionLevel.CALM),
            Triple(5, 0 to false, QueueView.AttentionLevel.WARM),
            Triple(9, 0 to false, QueueView.AttentionLevel.WARM),
            Triple(10, 0 to false, QueueView.AttentionLevel.URGENT),
            Triple(1, 0 to true, QueueView.AttentionLevel.URGENT),
            Triple(1, 1 to false, QueueView.AttentionLevel.URGENT),
        )
        for ((n, flags, expected) in cases) assertEquals(expected, level(n, flags.first, flags.second), "$n/$flags")

        val entries = { n: Int -> List(n) { QueueView.Entry(QueueView.Kind.REQUEST, "r$it", "x$it", 1L, QueueView.Action.DROP) } }
        assertFalse(UiShellContract.pill(QueueView.View(emptyList())).visible)
        assertFalse(UiShellContract.pill(QueueView.View(entries(4), attentionLevel = QueueView.AttentionLevel.CALM)).processOneTap)
        assertTrue(UiShellContract.pill(QueueView.View(entries(10), attentionLevel = QueueView.AttentionLevel.URGENT)).processOneTap)

        val auth = UiShellContract.pill(QueueView.View(emptyList(), attentionLevel = QueueView.AttentionLevel.URGENT, authIssues = listOf(QueueView.AuthIssue("s", "Sign in again", "memory"))))
        assertTrue(auth.visible)
        assertFalse(auth.processOneTap)
    }

    @Test fun routeTopLevelAndTabMapping() {
        assertTrue(UiShellContract.isTopLevel(null) && UiShellContract.isTopLevel("mind") && UiShellContract.isTopLevel("para"))
        assertFalse(UiShellContract.isTopLevel("settings") || UiShellContract.isTopLevel("gemini") || UiShellContract.isTopLevel("item"))
        assertEquals("now", UiShellContract.navTab("today"))
        assertEquals("review", UiShellContract.navTab("plan"))
        assertEquals("chat", UiShellContract.navTab("settings"))
    }
}
