package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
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
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    @Test fun theBottomBarHasTheStructureTabNextToReview() {
        val bar = code("UiKit.kt").substringAfter("fun BottomBar(").substringBefore("private fun RowScope.BarTab")
        val order = listOf("BarTab(\"chat\"", "BarTab(\"now\"", "WakeButton(awake, onWake)", "BarTab(\"review\"", "BarTab(\"para\"").map { bar.indexOf(it) }
        assertTrue(order.all { it >= 0 }, "every slot is in the bar: $order")
        assertEquals(order.sorted(), order, "Chat, Now, Wake, Review, Structure")
        assertTrue("\"Structure\"" in bar)
        val main = code("MainActivity.kt")
        val shell = com.kbhatiya999.jarvis.core.CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/UiShellContract.kt").readText()
        assertTrue("vm.screen == \"para\" -> ParaScreen(vm)" in main && "UiShellContract.isTopLevel(vm.screen)" in main, "a top-level screen with the bar")
        assertTrue("\"para\" -> \"para\"" in shell && "\"para\"" in shell.substringAfter("ROOT_ROUTES").substringBefore("\n"), "the tab is selected on it, and it is a top-level route")
        assertEquals(listOf("chat", "now", "review", "para", "journal", "settings", "help"), Screens.ALL)
    }

    @Test fun nowScreenHas3CleanBlocksAndStructureHasPure4Buckets() {
        val now = code("NowScreen.kt")
        for (gone in listOf("ContractCheck", "ws?.contract", "Decide (", "PlanScreen", "ParaLink", "1/2/3-pt", "Next look")) assertFalse(gone in now, "Step 8.3 keeps Now calm: no $gone")
        assertTrue("\"Next Actions\"" in now && "\"Hard Landscape (Calendar)\"" in now && "\"Blocked\"" in now && "What's blocking it?" in now && "memory.nowState(" in now && "vm.open(\"day-plan\", \"now\")" in now)
        val para = code("ParaScreen.kt")
        for (gone in listOf("ContractCheck", "ParaOutline.extras", "Group(\"Health\")", "Plan ahead", "Change something", "setHorizon", "savePhoneAnchors", "handOffPlan", "Plan day", "Plan week")) assertFalse(gone in para, "Structure remains strictly read-only: no $gone")
    }

    @Test fun theStructureScreenScrollsToTheFocusedRowAndUsesOnlyTheKit() {
        val para = code("ParaScreen.kt")
        assertTrue("vm.paraFocus" in para && "bringIntoView()" in para && "bringIntoViewRequester(" in para)
        for (kit in listOf("Page(\"Structure\"", "Group {", "PrefRow(", "AppButton(", "Chip(", "Block(")) assertTrue(kit in para, kit)
        assertFalse(Regex("""(?<![A-Za-z])(Button|TextButton|OutlinedButton|IconButton)\(""").containsMatchIn(para), "no Material button")
    }

    @Test fun theStructureScreenHasPureFourPARABuckets() {
        val para = code("ParaScreen.kt")
        for (gone in listOf("DropdownMenu", "OverflowMenu", "MenuItem(", "RowMenu", "DraftSheet", "Draft(", "askGeminiToReorganise", "reorgPreview", "reorgSheet", "undoable", "\"Queue\"", "\"Undo\"", "ReorgRequest", "ChoiceChip(", "OutlinedTextField", "memory.ask", "queue"))
            assertFalse(gone in para, "no $gone on the Structure screen")
        assertTrue("ParaOutline.top(tree)" in para, "pure 4 PARA buckets")
        assertTrue("ParaOutline.ARCHIVE_NOTE" in para && "Nothing is deleted" in java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaOutline.kt").readText())
        assertFalse("ParaOutline.GOALS" in para || "ParaOutline.LOOK" in para, "no Goals bucket and no Needs-a-look bucket")
    }

    @Test fun theStructureTreeStartsCollapsedAndRemembersWhatIsOpen() {
        val para = code("ParaScreen.kt")
        assertTrue("rememberSaveable { mutableStateOf(\"\") }" in para && "ParaOutline.toggle(" in para && "ParaOutline.top(tree" in para)
        assertTrue("ParaOutline.marker(open)" in para && "level * 16" in para)
        assertTrue("Chip(it, ChipKind.Neutral)" in para && "ParaOutline.statusLabel(" in para)
        assertTrue("ParaOutline.reveal(tree, focus)" in para)
    }

    @Test fun theStructureIsReachedFromShowScreenAndFromTheBar() {
        assertTrue("BottomBar(" in code("MainActivity.kt") && "\"para\"" in code("MainActivity.kt"), "Structure is reached from the bottom bar")
        assertEquals("para", Screens.parse("show me the structure"))
        assertEquals("para", Screens.parse("open the projects"))
        assertEquals(Screens.REVIEW, Screens.parse("plan"))
        assertEquals(Screens.NOW, Screens.parse("today"))
        assertEquals("para", Screens.route(Screens.PARA)); assertEquals("Structure", Screens.label(Screens.PARA))
    }

    @Test fun sendingARequestWritesNoModelRequestAndNoGraphWrite() {
        val src = MemorySources.code()
        val fn = src.substringAfter("fun Memory.askGeminiToReorganiseImpl(").substringBefore("\n}\n")
        assertFalse("captureTalk(" in fn || "followTalkNow" in fn || "sweepTalk" in fn || "attempt(" in fn, "the mind is not run for a request that is already exact")
        assertTrue("Inbox.of(talk" in fn && "captures.add(c)" in fn && "changesReady(" in fn)
    }
}
