package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Each lane reads only the parts it needs and stays inside its budget, so a part added for one purpose cannot quietly grow every prompt. */
class SkillKitTest {
    private val ids = SkillParts.ALL.map { it.id }.toSet()

    @Test fun everyLaneHasASpecAndNamesOnlyPartsThatExist() {
        assertEquals(Lane.entries.toSet(), SkillKit.specs.keys)
        for (spec in SkillKit.specs.values) spec.ids?.let { assertTrue(it.all { id -> id in ids }, "${spec.lane}: unknown parts ${it - ids}") }
    }

    @Test fun eachLaneStaysInsideItsBudgetAndTheTableIsPrinted() {
        println("LANE SIZES (static text, chars; tokens ~ chars/4)")
        for (lane in Lane.entries) {
            val n = SkillKit.staticChars(lane)
            println("LANE %-7s %6d chars ~%5d tokens (budget %d)".format(lane.name, n, n / 4, SkillKit.specs.getValue(lane).maxChars))
            assertTrue(n <= SkillKit.specs.getValue(lane).maxChars, "$lane is $n chars, over its budget ${SkillKit.specs.getValue(lane).maxChars}")
        }
    }

    @Test fun theQuickAndDeepSidesStillReadEverythingAndAWakeReadsLessOfIt() {
        for (lane in listOf(Lane.ANSWER, Lane.DEEP)) assertEquals(null, SkillKit.specs.getValue(lane).ids, "$lane reads every part, as before")
        assertTrue(SkillKit.staticChars(Lane.WAKE) < SkillKit.staticChars(Lane.ANSWER) * 7 / 10, "a wake no longer carries the whole skill")
        assertTrue(SkillKit.staticChars(Lane.EDIT) < SkillKit.staticChars(Lane.ANSWER) / 3, "an edit reads a fraction of it")
    }

    @Test fun aWakeKeepsWhatItDecidesWithAndDropsThePlaybookAndFiling() {
        val wake = SkillKit.compose(Lane.WAKE, "Asia/Kolkata", "name kb", "now", 6, false, wake = "It is 6 pm.")
        for (kept in listOf("THE CHARTER", "SLIPPING:", "plan a step", "postpone a planned step", "YOU WOKE ON YOUR OWN", "THE SITUATION: It is 6 pm.", "you woke on your own, as the quick side"))
            assertTrue(kept in wake, "a wake keeps: $kept")
        for (dropped in listOf("WHAT PEOPLE ASK YOU", "FILING what the user tells you", "- capture:", "- archive:", "RECALL (params", "UNSORTED COUNT:", "call escalate with one line"))
            assertFalse(dropped in wake, "a wake drops: $dropped")
        assertFalse("{{" in wake && "§" in wake, "every marker is filled in")
    }

    @Test fun anEditReadsTheFieldsAndTheRulesButNoQueriesOrShapes() {
        val edit = SkillKit.compose(Lane.EDIT, "Asia/Kolkata", "name kb", "now", 8, false)
        for (kept in listOf(":Want fields:", "nudge_action remind", "H2 Never record or claim done", "A2 If one unknown")) assertTrue(kept in edit, "an edit keeps: $kept")
        for (dropped in listOf("THE QUERIES", "Write shapes:", "FILING what", "WHAT PEOPLE ASK YOU", "A1 A new want")) assertFalse(dropped in edit, "an edit drops: $dropped")
    }

    /** 09/1.1: the journal is sorted by the Gemini skill alone; no phone lane (not even the ones that read every part) carries a part flagged for Gemini. */
    @Test fun noPhoneLaneCarriesAGeminiOnlyPart() {
        val only = SkillParts.ALL.filter { it.geminiOnly }
        assertEquals(
            setOf("graph.v6", "graph.v2", "filing.consolidation", "shape.planPhoneStep", "graph.journal", "filing.journal", "shape.journal", "shape.moodReading", "shape.markJournalSorted", "shape.deleteJournal", "ask.journal", "query.journal1", "query.journal2", "graph.rhythm", "charter.kinds", "charter.reorg", "shape.resultOn", "shape.reorgSnapshot", "shape.applyReorgEnd", "shape.applyReorgPause", "shape.applyReorgConvert", "shape.applyReorgMove", "shape.applyReorgArea", "shape.applyReorgTime", "shape.applyReorgRoutine", "shape.applyReorgHorizon", "shape.applyReorgFit", "shape.applyReorgWaitFor", "shape.applyReorgAddTask", "shape.applyReorgUndo", "shape.review", "query.flexRoutines", "query.reorgPreview", "graph.basics", "shape.basics", "ask.basics", "query.basicsAge", "shape.geminiSession", "ask.session", "graph.capture", "filing.captures", "shape.linkCapture", "shape.settleCapture", "shape.batchSaid", "shape.batchTasks", "shape.batchNotes", "shape.settleCaptures", "shape.settlePhoneChange", "shape.phoneSynced", "ask.inbox", "query.capturesCount", "query.captures", "query.same", "graph.phoneChange", "filing.phoneChanges", "ask.phone", "ask.audit", "query.phoneChangesCount", "query.phoneChanges", "graph.contract", "shape.contract", "graph.ask", "shape.askWindow", "shape.retireAskWindow", "shape.setHeavy", "shape.migrate", "charter.cleanse", "shape.routine", "shape.applyResult", "shape.applyPostpone", "shape.applyAck", "shape.applyRaised", "shape.applySpoke", "shape.applyLapsed", "shape.applyWithdraw", "charter.plan", "charter.routines", "ask.contract", "query.contractAge", "query.stepLoad", "shape.fileProject", "shape.fileResource", "shape.fileArea", "shape.areaQuiet", "shape.fileAppointment", "shape.repeat", "shape.fileChecklist", "shape.checklistTick", "shape.checklistReset", "shape.fileObstacle", "shape.experience", "shape.conclusion", "shape.resolution", "shape.moveHome", "shape.waitFor", "shape.endWant", "shape.markAudit", "shape.clearAudit", "shape.mergeNodes", "shape.convertWant", "shape.pauseResume", "shape.endAndArchive", "shape.moveTime", "shape.editItem", "shape.appendNote", "query.waiting", "query.paraAll", "query.audit"),
            only.map { it.id }.toSet(), "exactly the Gemini-only parts (journal, basics, reorg, plan record, 41/1.2 PARA/Waiting shapes, 56/3.x audit shapes, 58/1.2 consolidation/appendNote, and Schema v6 Experience/Conclusion/Resolution shapes; Goal parts retired in 41/7.2) are excluded from phone lanes",
        )
        for (lane in Lane.entries) {
            val text = SkillKit.compose(lane, "Asia/Kolkata", "name kb", "now", 8, false, wake = if (lane == Lane.WAKE) "It is 6 pm." else null)
            // 14/7.2 the brief lane alone carries the Basics record and its write shape (it writes them for the full brief)
            for (p in only.filter { lane != Lane.BRIEF || it.id !in setOf("graph.basics", "shape.basics") }) assertFalse(p.text.take(40) in text, "${lane.name} carries ${p.id}")
        }
        val gemini = SkillText.gemini()
        for (p in only) assertTrue(p.text.take(40) in gemini, "${p.id} is in the Gemini skill")
    }

    @Test fun theBodyOfAFullLaneIsTheBodyTheGeminiSkillIsMadeFrom() {
        assertEquals(SkillParts.body(), SkillParts.body { true })
        assertTrue(SkillParts.body().indexOf("{{HOST}}") > SkillParts.body().indexOf("WHAT PEOPLE ASK YOU"), "the host paragraph hangs on the playbook")
    }
}
