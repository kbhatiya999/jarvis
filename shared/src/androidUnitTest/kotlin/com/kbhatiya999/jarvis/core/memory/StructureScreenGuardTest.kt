package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Screens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 31/1.2, 31/2.2, 31/2.3 and 31/2.4 Source guards for the wiring that has no pure test: the bottom bar has the Structure tab next to Today, Today no longer draws the health line and links its rows to their home,
 * the screen is reached from Settings and from `show_screen`, and a menu action goes through the request preview and the one inbox path (no model).
 */
class StructureScreenGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    @Test fun theBottomBarHasTheStructureTabNextToToday() {
        val bar = code("UiKit.kt").substringAfter("fun BottomBar(").substringBefore("private fun RowScope.BarTab")
        val order = listOf("BarTab(\"chat\"", "BarTab(\"today\"", "BarTab(\"para\"", "WakeButton(awake, onWake)", "BarTab(\"gemini\"", "BarTab(\"journal\"", "BarTab(\"settings\"").map { bar.indexOf(it) }
        assertTrue(order.all { it >= 0 }, "every slot is in the bar: $order")
        assertEquals(order.sorted(), order, "Chat, Today, Structure, Wake, Journal, Settings")
        assertTrue("\"Structure\"" in bar)
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"para\" -> ParaScreen(vm)" in main && "vm.screen == \"para\"" in main.substringBefore("val imeUp"), "a top-level screen with the bar")
        assertTrue("\"para\" -> \"para\"" in main, "the tab is selected on it")
        assertEquals(listOf("chat", "today", "para", "journal", "settings"), Screens.ALL)
    }

    @Test fun todayNoLongerDrawsTheHealthLineAndTheStructureScreenDoes() {
        val today = code("TodayScreen.kt")
        assertFalse("ContractCheck" in today, "the memory health line moved off Today")
        assertFalse("ws?.contract" in today)
        val para = code("ParaScreen.kt")
        assertTrue("ContractCheck.line(it, ws.geminiBy)" in para, "and onto the Structure screen")
    }

    @Test fun todayKeepsWhatIsTiedToTimeAndLinksEachRowToItsHome() {
        val today = code("TodayScreen.kt")
        for (s in listOf("\"Needs you\"", "\"Stuck\"", "\"Appointments\"", "\"Routines today\"", "\"Due today\"", "memory.digestItems()")) assertTrue(s in today, s)
        assertFalse("memory.backlog()" in today || "handOffBacklog" in today, "36/2.2 the Waiting card moved to the Gemini tab")
        assertFalse("\"Due soon\"" in today, "the long list of deadlines is Coming up on the Structure screen")
        assertTrue("\"Coming up\"" in code("ParaScreen.kt"))
        assertTrue(Regex("""ParaLink\(vm, (c\.id|item\.id)\)""").findAll(today).count() >= 3, "Needs you, the Stuck card and the rows link to their home")
        assertTrue("vm.openPara(path.anchor)" in today && "memory.paraPath(id)" in today)
        assertTrue("fun openPara(" in code("JarvisViewModel.kt") && "go(\"para\")" in code("JarvisViewModel.kt"))
    }

    @Test fun theStructureScreenScrollsToTheFocusedRowAndUsesOnlyTheKit() {
        val para = code("ParaScreen.kt")
        assertTrue("vm.paraFocus" in para && "bringIntoView()" in para && "bringIntoViewRequester(" in para)
        for (kit in listOf("Page(\"Structure\"", "Group(", "PrefRow(", "OverflowMenu", "AppButton(", "ChoiceChip(", "Block(")) assertTrue(kit in para, kit)
        assertFalse(Regex("""(?<![A-Za-z])(Button|TextButton|OutlinedButton|IconButton)\(""").containsMatchIn(para), "no Material button")
    }

    @Test fun theRowMenuIsRenameMoveToPauseConvertToTerminateOrRetire() {
        assertEquals(listOf("Rename", "Move to", "Pause", "Convert to", "Terminate", "Retire", "Merge into", "Resume", "Undo", "Achieved", "Re-parent to"), ParaTree.Action.entries.map { it.label }) // 31/5.2 and 5.4 the last three
        val para = code("ParaScreen.kt")
        assertTrue("memory.reorgPreview(op, d.target, d.arg)" in para && "memory.askGeminiToReorganise(p)" in para, "an action is previewed, then sent through the one inbox path")
        assertTrue("AppButton(\"Queue\"" in para, "36/1.3 the request is queued, the Gemini tab hands it over")
    }

    @Test fun theStructureIsReachedFromSettingsFromShowScreenAndFromTheBar() {
        assertTrue("PrefRow(\"Your structure\"" in code("GeminiAppScreen.kt") && "vm.go(\"para\")" in code("GeminiAppScreen.kt"), "Settings, Memory & Gemini")
        assertEquals("para", Screens.parse("show me the structure"))
        assertEquals("para", Screens.parse("open the projects"))
        assertEquals(Screens.TODAY, Screens.parse("plan"))
        assertEquals("para", Screens.route(Screens.PARA)); assertEquals("Structure", Screens.label(Screens.PARA))
    }

    @Test fun sendingARequestWritesNoModelRequestAndNoGraphWrite() {
        val src = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt").readText()
        val fn = src.substringAfter("fun askGeminiToReorganise(").substringBefore("\n    }\n")
        assertFalse("captureTalk(" in fn || "followTalkNow" in fn || "sweepTalk" in fn || "attempt(" in fn, "the mind is not run for a request that is already exact")
        assertTrue("Inbox.of(talk" in fn && "captures.add(c)" in fn && "changesReady(" in fn)
    }
}
