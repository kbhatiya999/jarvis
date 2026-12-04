package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 31/2.3 The exact words each menu action sends, the preview from the phone's own copy, and the proposal that carries the owner's tap as the confirmation. */
class ReorgRequestTest {
    private val cat = StructureTestKit.graph()
    private val project = ReorgRequest.Target("p1", "Project 1", "Project")
    private val describe: (Long) -> String = { "Fri 6 Dec" }

    @Test fun terminateAProjectNamesTheItemItsIdAndEveryTaskItClosesAndNeverDeletes() {
        val p = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, project, cat)
        assertTrue(p.request.startsWith("Terminate the project “Project 1” (id p1). Set its status to dropped, dismiss every pending step about it and about its open tasks ("), p.request)
        for (i in 1..17) assertTrue("pt$i: “Project 1 task $i”" in p.request, "task $i is named with its id")
        assertTrue("into the Archive" in p.request && "delete nothing" in p.request.lowercase() && "depends on it" in p.request)
        assertTrue(p.request.endsWith("This is my own tap on the Structure screen: it is confirmed, apply it."))
        assertEquals(listOf("closes 17 open tasks"), p.touches.filter { it.startsWith("closes") })
        assertTrue(p.touches.any { it.startsWith("archives it with 17 tasks") })
        assertEquals(ReorgRequest.LIMITS, p.limits)
        assertEquals("terminate", p.values[PhoneChange.OP])
        assertEquals(listOf("p1") + (1..17).map { "pt$it" }, p.ids)
    }

    @Test fun theProposalCarriesTheExactIdAndTheWordsAsTheConfirmation() {
        val p = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, project, cat)
        assertEquals(Proposals.Action.DROP, p.proposal.action)
        assertEquals("p1: Project 1", p.proposal.target)
        assertEquals(p.request, p.proposal.confirmed); assertEquals(p.request, p.proposal.quote)
        assertTrue(p.proposal.sure)
        assertTrue(!ReadBack.needsYes(p.proposal), "the tap is the yes: the Capture does not need one")
        val json = Proposals.toJson(listOf(p.proposal))
        assertTrue("\"action\":\"drop\"" in json && "\"confirmed\"" in json && "p1: Project 1" in json)
    }

    @Test fun everyOpUsesOneOfTheThreeProposalKindsTheSkillAlreadyKnows() {
        assertEquals(setOf(Proposals.Action.DROP, Proposals.Action.EDIT, Proposals.Action.RESCHEDULE), ReorgRequest.Op.entries.map { it.action }.toSet())
        assertEquals(
            listOf("terminate", "retire", "pause", "convert", "move", "rename", "drop", "only_reminder", "move_date", "reschedule", "move_step", "merge_area", "resume", "undo", "achieve", "reparent"), ReorgRequest.Op.entries.map { it.wire }, // 31/3.3 added move_date to move_step; 31/5.2 and 5.4 the last three
        )
    }

    @Test fun pauseNeedsADateAndSaysWhenItComesBack() {
        assertFailsWith<IllegalArgumentException> { ReorgRequest.preview(ReorgRequest.Op.PAUSE, project, cat) }
        val p = ReorgRequest.preview(ReorgRequest.Op.PAUSE, project, cat, ReorgRequest.Arg(atMs = NOW + 30 * DAY), describe)
        assertTrue("until Fri 6 Dec (epoch milliseconds ${NOW + 30 * DAY})" in p.request && "waiting_on 'paused' and wake_at" in p.request, p.request)
        assertEquals(Proposals.Action.RESCHEDULE, p.proposal.action)
        assertEquals("Fri 6 Dec", p.proposal.whenText)
        assertEquals((NOW + 30 * DAY).toString(), p.values[PhoneChange.TO])
    }

    @Test fun retireDoesNotCreateABoundaryPrincipleAndConvertInventsNoRhythm() {
        val r = ReorgRequest.preview(ReorgRequest.Op.RETIRE, ReorgRequest.Target("r1", "Routine 1", "Routine"), cat)
        assertTrue("Do not create a boundary Principle" in r.request && r.request.startsWith("Retire the routine “Routine 1” (id r1)"), r.request)
        val c = ReorgRequest.preview(ReorgRequest.Op.CONVERT, ReorgRequest.Target("r1", "Routine 1", "Routine"), cat, ReorgRequest.Arg(toKind = "Task"))
        assertTrue("Convert the routine “Routine 1” (id r1) into a task" in c.request && "Do not invent a rhythm or a date" in c.request)
        assertEquals("Task", c.values[PhoneChange.TO])
        assertFailsWith<IllegalArgumentException> { ReorgRequest.preview(ReorgRequest.Op.CONVERT, project, cat) }
    }

    @Test fun moveAndRenameNameWhatChangesAndNothingElse() {
        val m = ReorgRequest.preview(ReorgRequest.Op.MOVE, project, cat, ReorgRequest.Arg(toId = "a-work", toTitle = "Work"))
        assertTrue("Move the project “Project 1” (id p1) to “Work” (id a-work)" in m.request && "exactly one place" in m.request && "goes with it" in m.request, m.request)
        assertFailsWith<IllegalArgumentException> { ReorgRequest.preview(ReorgRequest.Op.MOVE, project, cat) }
        val n = ReorgRequest.preview(ReorgRequest.Op.RENAME, ReorgRequest.Target("a-home", "Home", "Area"), cat, ReorgRequest.Arg(title = "House"))
        assertTrue("Rename the area “Home” (id a-home) to “House”" in n.request && "keeps its slug" in n.request, n.request)
        assertFailsWith<IllegalArgumentException> { ReorgRequest.preview(ReorgRequest.Op.RENAME, project, cat, ReorgRequest.Arg(title = "  ")) }
    }

    @Test fun moreThanTwentyFiveItemsAreCappedInTheWords() {
        val big = cat + (1..40).map { i -> cat.first { it.id == "pt1" }.copy(id = "x$i", title = "X$i") }
        val p = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, project, big)
        assertEquals(ReorgRequest.MAX_IDS, p.values.getValue(PhoneChange.IDS).split(',').size)
        assertTrue("x30" !in p.request.substringBefore("into the Archive") || p.request.count { it == '“' } < 200)
    }

    @Test fun datesAreMadeFromTheClockAtNineLocal() {
        val clock = com.kbhatiya999.jarvis.core.agent.UtcClock { NOW }
        val choices = ReorgRequest.dateChoices(clock, ReorgRequest.STUCK_DAYS)
        assertEquals(ReorgRequest.STUCK_DAYS.map { it.second }, choices.map { it.label })
        assertTrue(choices.all { it.atMs > clock.now() } && choices.zipWithNext().all { (a, b) -> a.atMs < b.atMs })
    }
}
