package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 39/2.1: the Help tab tells how to use Jarvis as moments of a day. The scenarios are short playbooks (a few steps, one short sentence each), every moment has its own id, the bar
 * shows Help last (after Settings), the app routes `help` to the Help screen (no longer to Advanced), and the screen draws a chosen moment with the `Playbook` kit piece.
 */
class HelpGuideTest {
    private val app = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readText()

    @Test fun theScenariosAreShortPlaybooks() {
        val all = HelpGuide.SCENARIOS
        assertTrue(all.size >= 8, "the day is covered: first day, morning, on the go, long talk, sorting, journal, nudges, planning, tidying, updates")
        assertEquals(all.size, all.map { it.id }.toSet().size, "every moment has its own id")
        for (s in all) {
            assertTrue(s.title.isNotBlank() && s.moment.isNotBlank(), s.id)
            assertTrue(s.steps.size in 2..5, "${s.id}: a moment is a few steps, not a manual")
            for (st in s.steps) {
                assertTrue(st.title.length <= 30, "${s.id}: a short title: ${st.title}")
                assertTrue(st.line.length <= 130, "${s.id}: one short sentence on screen (35/1.1): ${st.line}")
            }
        }
    }

    @Test fun theHandOverIsTheIdeaUnderEveryMoment() {
        assertTrue("Hand over" in HelpGuide.IDEA)
        assertTrue(HelpGuide.SCENARIOS.any { s -> s.steps.any { "Hand over" in it.title } }, "one moment walks through the hand-over")
    }

    @Test fun theWordsTheOwnerAskedAboutAreExplained() {
        // 40/5.1 & 41/4.1: words on the current methodology screens are explained plainly
        val terms = HelpGuide.WORDS.map { it.term.lowercase() }
        for (t in listOf("now | review", "blocked", "clear until", "next actions", "waiting for", "queued", "project", "area")) assertTrue(terms.any { t in it }, t)
        for (w in HelpGuide.WORDS) assertTrue(w.meaning.length <= 170, "${w.term}: short")
        assertTrue("HelpGuide.WORDS" in code("HelpScreen.kt"), "the screen shows them")
    }

    @Test fun helpIsReachableAndHasItsOwnScreen() {
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"help\" -> HelpScreen(vm)" in main, "help is its own screen")
        assertTrue("vm.screen == \"help\" -> AdvancedScreen" !in main && "|| vm.screen == \"help\" -> AdvancedScreen" !in main, "no longer an alias of Advanced")
        assertTrue("vm.open(\"help\"" in code("SettingsScreen.kt") || "vm.open(\"help\"" in code("AdvancedScreen.kt"), "reachable from Settings")
        assertEquals(Screens.HELP, Screens.parse("open help"))
        val screen = code("HelpScreen.kt")
        assertTrue("Playbook(" in screen && "HelpGuide.SCENARIOS" in screen, "a moment is drawn as a playbook")
    }
}
