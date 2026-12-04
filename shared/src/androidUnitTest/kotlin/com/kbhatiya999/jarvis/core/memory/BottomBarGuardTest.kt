package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 09/3.1 and 09/3.6 (31/2.4 added Structure after Today, 34/1.2 added Gemini after Wake): the bottom row is Chat, Today, Structure, Wake, Gemini, Journal, Settings, in that order. Wake, the round button in the middle, is not a tab: it goes nowhere and wakes Jarvis up from any screen.
 * What a tap on it does is decided by shared logic (`WakeAction`, tested), and the message bar of the chat and Today is one piece of the kit.
 */
class BottomBarGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun theRowIsChatTodayWakeJournalSettingsAndWakeIsNotATab() {
        val kit = code("UiKit.kt")
        val bar = kit.substringAfter("fun BottomBar(").substringBefore("private fun RowScope.BarTab")
        val order = listOf("BarTab(\"chat\"", "BarTab(\"today\"", "WakeButton(awake, onWake)", "BarTab(\"gemini\"", "BarTab(\"journal\"", "BarTab(\"settings\"")
        val at = order.map { bar.indexOf(it) }
        assertTrue(at.all { it >= 0 }, "every slot is in the bar: $at")
        assertEquals(at.sorted(), at, "left to right: Chat, Today, Wake, Gemini, Journal, Settings")
        assertFalse("BarTab(\"wake\"" in kit || "onSelect(\"wake\")" in kit, "Wake is a button, not a tab")
        assertTrue("Ui.Accent else Ui.Quiet" in kit && "if (awake) \"Sleep\" else \"Wake\"" in kit, "it shows asleep or awake")
    }

    @Test fun everyTopLevelScreenShowsTheBarWithTheWakeButtonAndJournalIsOne() {
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"journal\"" in main && "JournalScreen(vm)" in main, "the Journal is a top-level screen")
        assertTrue("rememberWakeButton(vm)" in main && "awake = wake.awake" in main && "onWake = wake.onTap" in main, "the bar gets the Wake button's state and tap")
        assertTrue("\"journal\" -> \"journal\"" in main, "the Journal tab is selected on it")
    }

    @Test fun aTapOnWakeIsDecidedBySharedLogicAndTheMessageBarIsOnePieceOfTheKit() {
        val wake = code("WakeButton.kt")
        for (call in listOf("WakeAction.next(", "ActiveModeService.sleep(", "ActiveModeService.wake(", "rememberActiveSwitch(vm)")) assertTrue(call in wake, "WakeButton.kt uses $call")
        assertTrue("fun MessageBar(" in code("UiKit.kt"))
        assertTrue("MessageBar(vm)" in code("ChatScreen.kt") && "MessageBar(" in code("TodayScreen.kt"), "Chat and Today share the one message bar")
        assertFalse("placeholder = { Text(\"Message Jarvis\") }" in code("ChatScreen.kt"), "the chat no longer draws its own")
    }
}
