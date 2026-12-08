package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 21/3.2: the phone's copy as its change log leaves it: every kind, idempotent over a base that already has the change, orphans, conflicts, HIDE, WITHDRAW. */
class OverlayTest {
    private val t0 = 1_800_000_000_000L

    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to json(v) })

    private fun base(intentions: List<Intention> = listOf(
        Intention("w2", "Device purchase", t0 + 60_000, "remind", "buy it", "m1", "normal", "phone-skill", t0 - 1_000),
        Intention("w3", "Call Mom", t0 + 120_000, "check-in", "see how she is", "m2", "normal", "gemini:11", t0 - 1_000),
    )) = WorkingSet(
        readAt = t0, connection = "api:x", tz = "UTC", ready = true, profile = emptyMap(), intentions = intentions,
        sections = JsonObject(mapOf(
            "routines" to JsonArray(listOf(row("id" to "r1", "title" to "Gym", "reported" to null, "vis" to "normal"))),
            "deadlines" to JsonArray(listOf(row("id" to "w1", "title" to "Submit the form", "due_ms" to t0 + 3_600_000, "hard" to true, "upd_ms" to t0 - 5_000, "vis" to "normal"))),
            "appointments" to JsonArray(listOf(row("id" to "a1", "title" to "Dentist", "at_ms" to t0 + 7_200_000, "vis" to "normal"))),
            "hurdles" to JsonArray(listOf(row("id" to "h1", "hurdle" to "Phone distraction", "want" to "Submit the form", "vis" to "normal"))),
        )),
        unsortedRaw = 0, unsortedInbox = 1, oldestUnsortedMs = null, geminiBy = null, unsortedJournal = 2,
    )

    private var n = 0
    private fun change(kind: ChangeKind, id: String?, vararg v: Pair<String, String>, at: Long = t0, transport: Transport = Transport.PHONE_CHANGE, status: ChangeStatus = ChangeStatus.UNSENT, vis: String = "normal") =
        PhoneChange("c${n++}", at, kind, ChangeTarget(id, "x", "Title of $id", vis), v.toMap(), "why", "today", transport = transport, status = status)

    private fun view(b: WorkingSet, vararg c: PhoneChange) = Overlay.apply(b, c.toList(), t0)
    private fun reported(ws: WorkingSet, id: String) = ws.list("routines").first { it["id"]!!.let { x -> (x as JsonPrimitive).content } == id }["reported"].let { (it as? JsonPrimitive)?.contentOrNull }

    @Test fun withNoEntriesTheViewIsTheBase() {
        val b = base()
        val r = view(b)
        assertEquals(b, r.view)
        assertTrue(r.conflicts.isEmpty() && r.orphans.isEmpty())
    }

    @Test fun anOutcomeSetsTheRoutineReportedAndADoneDeadlineOrStepLeaves() {
        val b = base()
        assertEquals("done", reported(view(b, change(ChangeKind.DONE, "r1")).view, "r1"))
        assertEquals("partial", reported(view(b, change(ChangeKind.PARTIAL, "r1")).view, "r1"))
        val doneForm = view(b, change(ChangeKind.DONE, "w1")).view
        assertTrue(doneForm.list("deadlines").isEmpty(), "a done deadline leaves the list")
        val skipped = view(b, change(ChangeKind.SKIPPED, "w2")).view
        assertTrue(skipped.intentions.none { it.aboutId == "w2" }, "done or skipped ends the step")
        assertTrue(view(b, change(ChangeKind.MISSED, "w2")).view.intentions.any { it.aboutId == "w2" }, "missed keeps the step")
    }

    @Test fun ackAndCancelEndTheStepAndLaterAndWorkingOnItReplaceIt() {
        val b = base()
        assertTrue(view(b, change(ChangeKind.ACK_STEP, "w2")).view.intentions.none { it.aboutId == "w2" })
        assertTrue(view(b, change(ChangeKind.CANCEL_STEP, "w3")).view.intentions.none { it.aboutId == "w3" })
        val later = view(b, change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 3_600_000).toString())).view.intentions.single { it.aboutId == "w2" }
        assertEquals(t0 + 3_600_000, later.dueMs); assertEquals("remind", later.action, "the action is kept")
        val working = view(b, change(ChangeKind.WORKING_ON_IT, "w2", PhoneChange.UNTIL to (t0 + 2_700_000).toString())).view.intentions.single { it.aboutId == "w2" }
        assertEquals("check-in", working.action); assertEquals(t0 + 2_700_000, working.dueMs)
    }

    @Test fun aNewReminderIsAPhoneItemAndAFollowUpPlansTheNextRaise() {
        val b = base()
        val remind = change(ChangeKind.REMIND, "phone:abc", PhoneChange.TEXT to "pay rent", PhoneChange.AT to (t0 + 600_000).toString())
        val v = view(b, remind).view
        val step = v.intentions.single { it.aboutId == "phone:abc" }
        assertEquals("remind", step.action); assertEquals("pay rent", step.reason); assertEquals("phone", step.by)
        assertTrue("phone:abc" in v.changedOnPhone)
        val f = view(b, change(ChangeKind.FOLLOW_UP, "w2", PhoneChange.AT to (t0 + 900_000).toString(), PhoneChange.TEXT to "still waiting")).view.intentions.single { it.aboutId == "w2" }
        assertEquals(t0 + 900_000, f.dueMs)
    }

    @Test fun aRaisedStepLeavesTheViewButANewerPlanStays() {
        val b = base(listOf(Intention("w2", "Device", t0 - 60_000, "remind", moveId = "m1"), Intention("w3", "Mom", t0 + 3_600_000, "check-in", moveId = "m3")))
        val v = view(b, change(ChangeKind.RAISED, "w2", PhoneChange.ANSWER to "answered"), change(ChangeKind.RAISED, "w3", PhoneChange.ANSWER to "ignored")).view
        assertTrue(v.intentions.none { it.aboutId == "w2" }, "an answered step is not raised again")
        assertTrue(v.intentions.any { it.aboutId == "w3" }, "a step due much later is a newer plan, not the one raised")
    }

    @Test fun journalAndNoteCountPendingButHideAndTimedReminderChangeNothingElse() {
        val b = base()
        val v = view(b, change(ChangeKind.JOURNAL, null, transport = Transport.CAPTURE), change(ChangeKind.JOURNAL, null, vis = "vault", transport = Transport.CAPTURE), change(ChangeKind.NOTE, null, transport = Transport.CAPTURE), change(ChangeKind.TIMED_REMINDER, null)).view
        assertEquals(3, v.unsortedJournal, "one more (the vault one is not counted)"); assertEquals(2, v.unsortedInbox)
        assertEquals(b.intentions, v.intentions)
    }

    @Test fun hideRemovesTheItemFromEverySectionLocally() {
        val b = base()
        val v = view(b, change(ChangeKind.HIDE, "a1", transport = Transport.LOCAL), change(ChangeKind.HIDE, "w2", transport = Transport.LOCAL), change(ChangeKind.HIDE, "h1", transport = Transport.LOCAL)).view
        assertTrue(v.list("appointments").isEmpty() && v.list("hurdles").isEmpty() && v.intentions.none { it.aboutId == "w2" })
        assertTrue(v.changedOnPhone.isEmpty(), "a local hide is not a change Gemini has to apply")
    }

    @Test fun withdrawSkipsTheNamedEntriesAndSettledOnesChangeNothing() {
        val b = base()
        val done = change(ChangeKind.DONE, "r1")
        val later = change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 9_000_000).toString())
        val withdraw = change(ChangeKind.WITHDRAW, null, PhoneChange.IDS to "${done.id}, ${later.id}")
        val v = view(b, done, later, withdraw).view
        assertEquals(null, reported(v, "r1")); assertEquals(t0 + 60_000, v.intentions.single { it.aboutId == "w2" }.dueMs)
        val settled = view(b, done.copy(status = ChangeStatus.APPLIED)).view
        assertEquals(null, reported(settled, "r1"), "an applied entry is history: the real records say it")
    }

    @Test fun anEntryWhoseItemIsGoneIsAnOrphanShownNotApplied() {
        val b = base()
        val r = view(b, change(ChangeKind.DONE, "gone-item"), change(ChangeKind.HIDE, "gone-too", transport = Transport.LOCAL))
        assertEquals(setOf("c${n - 2}"), r.orphans, "the local hide of a missing item is not listed")
        assertEquals(b.list("deadlines"), r.view.list("deadlines"))
    }

    @Test fun aNewerPlanOrUpdateInTheRealRecordsFlagsAConflictButTheSameChangeDoesNot() {
        val newer = base(listOf(Intention("w2", "Device", t0 + 60_000, "remind", moveId = "m9", by = "gemini:11", createdMs = t0 + 500)))
        val later = change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 1_000).toString(), at = t0)
        assertEquals(setOf(later.id), view(newer, later).conflicts, "Gemini planned a different step after the entry")
        val same = change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 60_000).toString(), at = t0)
        assertTrue(view(newer, same).conflicts.isEmpty(), "Gemini already did exactly this")
        val form = change(ChangeKind.DONE, "w1", at = t0 - 10_000)
        assertEquals(setOf(form.id), view(base(), form).conflicts, "the deadline was updated after the entry")
    }

    @Test fun anEntryIsIdempotentOverABaseThatAlreadyHasTheChange() {
        val b = base()
        val entries = listOf(change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 3_600_000).toString()), change(ChangeKind.DONE, "r1"), change(ChangeKind.ACK_STEP, "w3"))
        val once = Overlay.apply(b, entries, t0).view
        val twice = Overlay.apply(once, entries, t0).view
        assertEquals(once.intentions.map { it.aboutId to it.dueMs }, twice.intentions.map { it.aboutId to it.dueMs })
        assertEquals(reported(once, "r1"), reported(twice, "r1"))
        assertNotNull(once.intentions.singleOrNull { it.aboutId == "w2" })
        assertFalse(once.intentions.any { it.aboutId == "w3" })
    }

    @Test fun ruleRoutinesPatchOnOutcomesRescheduleConflictAndSelectiveConflictSkip() {
        val ruleWs = WorkingSet(
            readAt = t0, connection = "api:x", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000, "remind", "buy it", "m1", "normal", "gemini:22", t0 + 500)),
            sections = JsonObject(mapOf(
                "routine_rules" to JsonArray(listOf(
                    row("id" to "rr1", "title" to "Leave by 9:40", "today" to false, "rrule" to "FREQ=WEEKLY;BYDAY=TU,WE,TH", "win_start" to 580, "win_end" to 590, "upd_ms" to t0 + 500, "vis" to "normal"),
                )),
                "deadlines" to JsonArray(listOf(row("id" to "w1", "title" to "Submit the form", "due_ms" to t0 + 3_600_000, "hard" to true, "upd_ms" to t0 + 500, "vis" to "normal"))),
            )),
            unsortedRaw = 0, unsortedInbox = 1, oldestUnsortedMs = null, geminiBy = null,
        )
        // Done report on a ruleRoutine patches ruleRoutines even when upd_ms is newer; stale LATER nudge is skipped.
        val doneRule = change(ChangeKind.DONE, "rr1", PhoneChange.FOR_DATE to "2026-12-08", at = t0)
        val staleResched = change(ChangeKind.REORG, "rr1", PhoneChange.OP to "reschedule", PhoneChange.TO to "1,3,5", at = t0)
        val staleLater = change(ChangeKind.LATER, "w2", PhoneChange.UNTIL to (t0 + 9_000_000).toString(), at = t0)
        val staleOutcomeOnDeadline = change(ChangeKind.DONE, "w1", at = t0)

        val res = Overlay.apply(ruleWs, listOf(doneRule, staleResched, staleLater, staleOutcomeOnDeadline), t0) { "2026-12-08" }
        assertTrue(staleResched.id in res.conflicts, "RESCHEDULE conflicts against newer Gemini rrule routine")
        assertTrue(staleLater.id in res.conflicts, "LATER conflicts against newer Gemini Intention")
        assertTrue(staleOutcomeOnDeadline.id in res.conflicts)
        assertEquals("done", res.view.ruleRoutines.single().reported, "ruleRoutine reflects local DONE outcome")
        assertEquals(t0 + 60_000, res.view.intentions.single { it.aboutId == "w2" }.dueMs, "conflicted LATER skipped cleanly")
        assertTrue(res.view.deadlines.isEmpty(), "explicit outcome DONE still preserved locally despite conflict flag")
    }
}
