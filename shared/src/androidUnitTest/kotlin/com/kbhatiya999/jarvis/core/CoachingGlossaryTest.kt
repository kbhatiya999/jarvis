package com.kbhatiya999.jarvis.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 53/1.3 Verifies shared CoachingGlossary contents and Settings -> Help -> Glossary routing. */
class CoachingGlossaryTest {
    @Test
    fun holdsThreeSectionsAndAllTwelveTerms() {
        assertEquals(3, CoachingGlossary.SECTIONS.size)
        val all = CoachingGlossary.SECTIONS.flatMap { it.entries }
        assertEquals(12, all.size)

        val terms = all.map { it.term }
        for (expected in listOf(
            "Pre-event coaching (prep_lead_min)",
            "In-window coaching",
            "Transition coaching",
            "Post-event coaching",
            "Bookend coaching",
            "Rescue coaching",
            "Hard Landscape",
            "Day Mode",
            "Knowledge–Execution Cliff",
            "WOOP Loop (Obstacle + Protocol)",
            "App Fidelity (vs. Split-Brain)",
            "Holistic Redesign + Post-Audit (Q_PARA_ALL -> Q_AUDIT)",
        )) {
            assertTrue(expected in terms, "Missing term: $expected")
        }

        val md = CoachingGlossary.asCopyText()
        assertTrue("## Coaching Modes" in md && "## PARA + GTD + WOOP Modeling" in md && "## Skill <-> App Contract" in md)
        for (t in terms) assertTrue("**$t:**" in md)
    }

    @Test
    fun helpLinksGlossaryAndMainActivityRoutesIt() {
        val dir = File("../app/src/main/java/com/kbhatiya999/jarvis")
        val help = File(dir, "HelpScreen.kt").readText()
        val glossary = File(dir, "GlossaryScreen.kt").readText()
        val main = File(dir, "MainActivity.kt").readText()
        assertTrue("vm.open(\"glossary\", \"help\")" in help)
        assertTrue("vm.screen == \"glossary\" -> GlossaryScreen(vm)" in main)
        assertTrue("CoachingGlossary.SECTIONS" in glossary && "CoachingGlossary.asCopyText()" in glossary)
    }
}
