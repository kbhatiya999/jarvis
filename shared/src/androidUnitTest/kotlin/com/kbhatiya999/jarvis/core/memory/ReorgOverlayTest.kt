package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 31/5.1 The `reorg` kind on the phone's copy: every op hides, moves or re-times what it names at once and leaves the rest (the overlay), the cascade the preview shows before sending (31/2.3 fixtures:
 * the 17-task project), and the entries that are still waiting reach Plan ahead. 31/5.4 undo is offered for 30 days, once. 31/4.2 a result for another day lands on that day only.
 */
class ReorgOverlayTest {
    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to (when (v) { null -> JsonPrimitive(null as String?); is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); is List<*> -> JsonArray(v.map { JsonPrimitive(it as Number) }); else -> JsonPrimitive(v.toString()) }) })

    private val base = WorkingSet(
        readAt = NOW, connection = "c", tz = "UTC", ready = true, profile = emptyMap(),
        intentions = listOf(Intention("w1", "Submit the form", NOW + 3_600_000, "remind", "r", "m1", "normal", "phone-skill", NOW - 1_000)),
        sections = JsonObject(mapOf(
            "routines" to JsonArray(listOf(row("id" to "r1", "title" to "Gym", "reported" to null, "vis" to "normal", "days" to listOf(1, 3), "win_start" to 420, "win_end" to 480, "rrule" to "FREQ=DAILY"), row("id" to "r2", "title" to "Floss", "reported" to null, "vis" to "normal"))),
            "deadlines" to JsonArray(listOf(row("id" to "w1", "title" to "Submit the form", "due_ms" to NOW + 3_600_000, "hard" to true, "upd_ms" to NOW - 5_000, "vis" to "normal"), row("id" to "w2", "title" to "Pack", "due_ms" to NOW + DAY, "hard" to false, "vis" to "normal"))),
        )),
        unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
    )

    private var n = 0
    private fun reorg(op: String, id: String, at: Long = NOW, status: ChangeStatus = ChangeStatus.SENT, vararg v: Pair<String, String>) =
        PhoneChange("c${n++}", at, ChangeKind.REORG, ChangeTarget(id, "x", "Title of $id", "normal"), mapOf(PhoneChange.OP to op) + v, "why", "para", status = status)

    private fun view(vararg c: PhoneChange) = Overlay.apply(base, c.toList(), NOW) { "2026-12-02" }.view
    private fun ids(ws: WorkingSet, section: String) = ws.list(section).map { it["id"]!!.jsonPrimitive.content }

    @Test fun eachOpDoesWhatItSaysOnTheCopyAtOnce() {
        // hides: terminate, retire, drop, merge_area leave the lists; others stay
        for (op in listOf("terminate", "retire", "drop", "merge_area")) {
            val v = view(reorg(op, "r1")); assertFalse("r1" in ids(v, "routines"), op); assertTrue("r2" in ids(v, "routines"), "$op leaves the others")
        }
        assertFalse("w1" in ids(view(reorg("terminate", "w1")), "deadlines"))
        assertTrue(view(reorg("terminate", "w1")).intentions.isEmpty(), "its steps go with it")
        // pause: hidden until it ends, then shown again whether or not Gemini applied it
        assertFalse("r1" in ids(view(reorg("pause", "r1", v = arrayOf(PhoneChange.TO to (NOW + DAY).toString()))), "routines"))
        assertTrue("r1" in ids(view(reorg("pause", "r1", v = arrayOf(PhoneChange.TO to (NOW - 1).toString()))), "routines"), "a pause that has ended hides nothing")
        // time moves
        assertEquals(NOW + 3 * DAY, view(reorg("move_date", "w1", v = arrayOf(PhoneChange.TO to (NOW + 3 * DAY).toString()))).list("deadlines").first { it["id"]!!.jsonPrimitive.content == "w1" }["due_ms"]!!.jsonPrimitive.content.toLong())
        assertEquals(NOW + 5_000, view(reorg("move_step", "w1", v = arrayOf(PhoneChange.TO to (NOW + 5_000).toString(), "step" to "m1"))).intentions.single().dueMs)
        assertFalse("w1" in ids(view(reorg("only_reminder", "w1")), "deadlines"), "only a reminder: the deadline goes")
        // reschedule: the days and the window are the whole schedule
        val r = view(reorg("reschedule", "r1", v = arrayOf(PhoneChange.TO to "2,4", "win_start" to "600", "win_end" to "660"))).list("routines").first { it["id"]!!.jsonPrimitive.content == "r1" }
        assertEquals(listOf(2, 4), r["days"]!!.jsonArray.map { it.jsonPrimitive.int }); assertEquals("600", r["win_start"]!!.jsonPrimitive.content); assertEquals(null, r["rrule"]!!.jsonPrimitive.contentOrNull)
        // resume, convert, move, undo change nothing on the copy (Gemini's read shows them)
        for (op in listOf("resume", "convert", "move", "undo")) assertEquals(base.list("routines"), view(reorg(op, "r1")).list("routines"), op)
    }

    @Test fun theStatusIsTheEntrys_aRejectedOneChangesNothing() {
        val v = Overlay.apply(base, listOf(reorg("terminate", "r1", status = ChangeStatus.REJECTED)), NOW) { "2026-12-02" }.view
        assertTrue("r1" in ids(v, "routines"), "Gemini said no: the item is back")
    }

    @Test fun aResultForYesterdayLandsOnYesterdayAndNotOnToday() {
        fun done(vararg v: Pair<String, String>) = PhoneChange("d${n++}", NOW, ChangeKind.DONE, ChangeTarget("r1", "Routine", "Gym", "normal"), v.toMap(), "why", "today", status = ChangeStatus.SENT)
        fun gym(c: PhoneChange) = view(c).list("routines").first { it["id"]!!.jsonPrimitive.content == "r1" }
        assertEquals("done", gym(done())["reported"]!!.jsonPrimitive.content, "today's tick marks today")
        val y = gym(done(PhoneChange.FOR_DATE to "2026-12-01", PhoneChange.COUNT to "1"))
        assertEquals(null, y["reported"]!!.jsonPrimitive.contentOrNull, "yesterday's report does not close today's slot")
        assertTrue(y["reports"]!!.jsonArray.any { it.toString().contains("2026-12-01") && it.toString().contains("done") }, y.toString())
        val twice = gym(done(PhoneChange.FOR_DATE to "2026-12-01", PhoneChange.COUNT to "2"))
        assertTrue(twice["reports"]!!.jsonArray.any { it.toString().contains("2026-12-01") && it.toString().contains("\"c\":2") }, twice["reports"].toString())
    }

    // ---- the cascade the preview shows (31/2.3 fixtures)

    private val cat = StructureTestKit.graph()
    private val project = ReorgRequest.Target("p1", "Project 1", "Project")

    @Test fun theCascadeIsCountedFromThePhonesCopyAndItsIdsAreExactlyWhatWasShown() {
        val end = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, project, cat)
        assertEquals("close", end.values[PhoneChange.CASCADE]); assertEquals("17", end.values[PhoneChange.IDS]!!.split(',').size.toString()); assertTrue(end.values[PhoneChange.COUNT]!!.toInt() >= 17)
        val keep = ReorgRequest.preview(ReorgRequest.Op.RETIRE, ReorgRequest.Target("r1", "Routine 1", "Routine"), cat)
        assertEquals("keep", keep.values[PhoneChange.CASCADE]); assertFalse(PhoneChange.IDS in keep.values)
        val pause = ReorgRequest.preview(ReorgRequest.Op.PAUSE, project, cat, ReorgRequest.Arg(atMs = NOW + 7 * DAY))
        assertEquals((NOW + 7 * DAY).toString(), pause.values[PhoneChange.TO]); assertEquals(17, pause.values[PhoneChange.IDS]!!.split(',').size, "a project's open tasks pause with it")
        val merge = ReorgRequest.preview(ReorgRequest.Op.MERGE_AREA, ReorgRequest.Target("a-home", "Home", "Area"), cat, ReorgRequest.Arg(toId = "a-work", toTitle = "Work"))
        assertEquals("rehome:a-work", merge.values[PhoneChange.CASCADE]); assertTrue(merge.values[PhoneChange.COUNT]!!.toInt() > 0)
        assertTrue(merge.touches.any { "then archives the area" in it } && merge.notChanged.any { "nothing is deleted" in it })
        val resume = ReorgRequest.preview(ReorgRequest.Op.RESUME, project, cat)
        assertEquals("resume", resume.values[PhoneChange.OP])
    }

    @Test fun theRequestIsOneReorgChangeWithTheCascadeAndTheCount() {
        val p = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, project, cat)
        val c = ReorgRequest.change(p, NOW, "id1")
        assertEquals(ChangeKind.REORG, c.kind); assertEquals("p1", c.target.id); assertEquals(p.values, c.values)
        assertTrue(PhoneChangeText.describe(c) { "d" }.isNotBlank())
    }

    @Test fun aSentReorgReachesPlanAheadAsAlreadyChanged() {
        val log = listOf(reorg("retire", "r1"), reorg("reschedule", "r2", v = arrayOf(PhoneChange.TO to "1,5")), reorg("pause", "p1", v = arrayOf(PhoneChange.TO to (NOW + DAY).toString())), reorg("terminate", "r9", status = ChangeStatus.APPLIED))
        val pending = ReorgDraft.pending(log)
        assertEquals(3, pending.size, "an applied one is already in the base"); assertTrue(pending.any { it is Lookahead.Change.RoutineOff } && pending.any { it is Lookahead.Change.Rhythm } && pending.any { it is Lookahead.Change.PauseProject })
    }

    // ---- 5.4 undo

    @Test fun anAppliedChangeCanBeUndoneOnceForThirtyDays() {
        val ended = reorg("terminate", "p1", at = NOW - 2 * DAY, status = ChangeStatus.APPLIED)
        val old = reorg("retire", "r1", at = NOW - 40 * DAY, status = ChangeStatus.APPLIED)
        val waiting = reorg("pause", "p2", status = ChangeStatus.SENT)
        assertEquals(listOf(ended.id), ReorgUndo.offered(listOf(ended, old, waiting), NOW).map { it.change.id }, "a waiting one and one older than 30 days are not offered")
        val undo = reorg("undo", "p1", status = ChangeStatus.SENT, v = arrayOf(PhoneChange.GROUP to ended.id))
        assertEquals(emptyList(), ReorgUndo.offered(listOf(ended, undo), NOW), "an undo that is waiting or applied takes the offer away")
        val refused = undo.copy(status = ChangeStatus.REJECTED)
        assertEquals(listOf(ended.id), ReorgUndo.offered(listOf(ended, refused), NOW).map { it.change.id }, "a refused undo gives it back")
        assertTrue(ReorgUndo.offered(listOf(ended), NOW).single().label.startsWith("Terminated"))
        val p = ReorgUndo.preview(ReorgUndo.offered(listOf(ended), NOW).single(), cat) { "d" }
        assertEquals(ended.id, p.values[PhoneChange.GROUP]); assertEquals("undo", p.values[PhoneChange.OP])
    }
}
