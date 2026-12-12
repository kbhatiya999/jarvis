package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 09/3.1 and 09/3.6 (31/2.4 added Structure after Today, 34/1.2 added Gemini after Wake): the bottom row is Chat, Today, Structure, Wake, Gemini, Journal, Settings, in that order. Wake, the round button in the middle, is not a tab: it goes nowhere and wakes Jarvis up from any screen.
 * What a tap on it does is decided by shared logic (`WakeAction`, tested), and the message bar of the chat and Today is one piece of the kit.
 */
class BottomBarGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun theRowIsChatNowWakeReviewStructureAndWakeIsNotATab() {
        val kit = code("UiKit.kt")
        val bar = kit.substringAfter("fun BottomBar(").substringBefore("private fun RowScope.BarTab")
        val order = listOf("BarTab(\"chat\"", "BarTab(\"now\"", "WakeButton(awake, onWake)", "BarTab(\"review\"", "BarTab(\"para\"")
        val at = order.map { bar.indexOf(it) }
        assertTrue(at.all { it >= 0 }, "every slot is in the bar: $at")
        assertEquals(at.sorted(), at, "left to right: Chat, Now, Wake, Review, Structure")
        assertFalse("BarTab(\"wake\"" in kit || "onSelect(\"wake\")" in kit, "Wake is a button, not a tab")
        assertTrue("Ui.Accent else Ui.Quiet" in kit && "if (awake) \"Sleep\" else \"Wake\"" in kit, "it shows asleep or awake")
    }

    @Test fun theRailOnAWideWindowHasTheSameSlotsInTheSameOrder() {
        val kit = code("UiKit.kt")
        val rail = kit.substringAfter("fun NavRail(").substringBefore("private fun RailTab")
        val at = listOf("RailTab(\"chat\"", "RailTab(\"now\"", "if (awake) \"Sleep\" else \"Wake\"", "RailTab(\"review\"", "RailTab(\"para\"").map { rail.indexOf(it) }
        assertTrue(at.all { it >= 0 }, "every slot is in the rail: $at")
        assertEquals(at.sorted(), at, "top to bottom: Chat, Now, Wake, Review, Structure")
        assertTrue("onWake" in rail && "onClickLabel = if (awake)" in rail, "the rail's Wake button works like the bar's")
    }

    @Test fun everyTopLevelScreenShowsTheBarWithTheWakeButtonAndJournalIsReachable() {
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"journal\"" in main && "JournalScreen(vm)" in main, "the Journal is routed")
        assertTrue("vm.open(\"journal\")" in code("ChatScreen.kt"), "the Journal opens from Chat menu")
        assertTrue("rememberWakeButton(vm)" in main && main.split("awake = wake.awake").size == 3 && main.split("onWake = wake.onTap").size == 3, "the bar and the rail both get the Wake button's state and tap")
    }

    @Test fun aTapOnWakeIsDecidedBySharedLogicAndTheMessageBarIsOnePieceOfTheKit() {
        val wake = code("WakeButton.kt")
        for (call in listOf("WakeAction.next(", "ActiveModeService.sleep(", "ActiveModeService.wake(", "rememberActiveSwitch(vm)")) assertTrue(call in wake, "WakeButton.kt uses $call")
        assertTrue("fun MessageBar(" in code("UiKit.kt"))
        assertTrue("MessageBar(vm)" in code("ChatScreen.kt") && "MessageBar(" in code("NowScreen.kt"), "Chat and Now share the one message bar")
        assertFalse("placeholder = { Text(\"Message Jarvis\") }" in code("ChatScreen.kt"), "the chat no longer draws its own")
    }
}
