package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ToolCall

/** Where the edit lane's and Today's changes go: [EditWrites] (the old way, into the graph) or [PhoneEdits] (behind the wall, into the phone's change log). */
internal interface EditSink {
    suspend fun apply(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>, capture: suspend () -> String?): EditWrites.Applied
}

/**
 * 21/3.3 and 21/3.4 The same changes as [EditWrites] makes, but behind the inbox wall: each is recorded as an entry in the phone's change log ([PhoneChangeLog]) and never written to real
 * records. The reply says it is done on the phone and waits for Gemini to apply it (it is not in the real memory until then). The result has the same shape as [EditWrites.Applied], so the
 * caller's handling (the exact alarms, the next wake) is one code path.
 */
internal class PhoneEdits(
    private val log: PhoneChangeLog,
    private val clock: AgentClock,
    private val now: () -> Long,
    /** "today" for a tap on Today, "chat" for a typed request. */
    private val source: String,
    private val workingGapMs: Long = ReminderFollowUp.WORKING_GAP_MIN * 60_000L,
    private val shift: (Long) -> Long = { it },
    /** 31/4.2 True when the skill that wrote the graph applies a result for another day (the handshake lists `result_for_date`); with an older skill only today's results are recorded. */
    private val forDate: () -> Boolean = { true },
) : EditSink {
    private fun waits(text: String) = "$text Done on the phone; Gemini applies it to your memory when you ask it to check what the phone did."
    private fun title(c: Candidate) = "“${c.title}”"
    private fun target(c: Candidate) = ChangeTarget(c.id, c.kind, c.title, c.visibility)

    private fun record(kind: ChangeKind, t: ChangeTarget, values: Map<String, String> = emptyMap(), why: String = "", id: String = SaidWords.newId()): PhoneChange =
        PhoneChange(id, now(), kind, t, values, why, source).also { log.add(it) }

    override suspend fun apply(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>, capture: suspend () -> String?): EditWrites.Applied = try {
        when (call.name) {
            EditTools.POSTPONE -> postpone(call, byId, intentions, capture)
            EditTools.MARK -> mark(call, byId)
            EditTools.REMIND -> remind(call, byId, capture)
            EditTools.WORKING -> workingOnIt(call, byId)
            EditTools.CANCEL_TALK -> cancel(call, byId)
            else -> EditWrites.Applied("I do not know how to ${call.name}.", ok = false)
        }
    } catch (e: IllegalArgumentException) {
        EditWrites.Applied("I could not make that change: ${e.message}.", ok = false)
    }

    private fun candidate(call: ToolCall, byId: Map<String, Candidate>): Candidate? = byId[PhoneTools.arg(call, "id")]
    private fun unknown() = EditWrites.Applied("I could not tell which item you mean. Which one?", ok = false)

    private fun timeOf(local: String): Long {
        val at = clock.parseLocal(local) ?: throw IllegalArgumentException("I could not read the time “$local”")
        require(at > now()) { "${clock.describe(at)} has already passed" }
        return at
    }

    private suspend fun postpone(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>, capture: suspend () -> String?): EditWrites.Applied {
        val c = candidate(call, byId) ?: return unknown()
        val given = (call.arguments["until_ms"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        val at = if (given != null) given.also { require(it > now()) { "${clock.describe(it)} has already passed" } } else timeOf(PhoneTools.arg(call, "until"))
        val action = intentions.firstOrNull { it.aboutId == c.id }?.action ?: "check-in"
        val what = PhoneTools.arg(call, "reason").ifEmpty { "moved at your request" }
        // T69: a doubtful direct voice date move keeps the existing alarm until confirmed.
        if (com.kbhatiya999.jarvis.domain.RemarkPolicy.isDoubtful(what)) {
            capture() // 145/39.3: the words are kept for review, not dropped
            return EditWrites.Applied("Did you mean to move ${title(c)}? I kept the existing reminder for now.", ok = false)
        }
        val e = record(ChangeKind.LATER, target(c), mapOf(PhoneChange.UNTIL to at.toString(), PhoneChange.ACTION to action), what)
        return EditWrites.Applied(waits("Moved ${title(c)} to ${clock.describe(at)}."), ok = true, planned = Intention(c.id, c.title, at, action, what, "phone:${e.id}", c.visibility, "phone", e.at))
    }

    private fun mark(call: ToolCall, byId: Map<String, Candidate>): EditWrites.Applied {
        val c = candidate(call, byId) ?: return unknown()
        if (PhoneTools.arg(call, "what").lowercase() == "reminder") {
            record(ChangeKind.ACK_STEP, target(c), why = "done with the reminder")
            return EditWrites.Applied(
                waits("Marked the reminder about ${title(c)} as done. ${title(c)} itself stays open: tell me when it is done. Say \"remind me again in 10 minutes\" to bring the reminder back."),
                ok = true, cancelled = c.id,
            )
        }
        val outcome = PhoneTools.arg(call, "outcome").lowercase()
        val kind = when (outcome) { "done" -> ChangeKind.DONE; "skipped" -> ChangeKind.SKIPPED; "partial" -> ChangeKind.PARTIAL; "missed" -> ChangeKind.MISSED; else -> throw IllegalArgumentException("“$outcome” is not done, partial, missed or skipped") }
        // 31/4.2 a result is FOR a day: "I did it yesterday" is yesterday's, and it always says which day so a second report the same day counts instead of overwriting
        val today = RoutineSchedule.Day.parse(clock.localDate(now())) ?: throw IllegalArgumentException("I could not read today's date")
        val day = ResultDay.resolve(PhoneTools.arg(call, "day").ifEmpty { null }, today)
        if (day != today && !forDate()) return EditWrites.Applied("I can only record today's result until your Gemini skill is updated to version ${Contract.FEATURE_SINCE.getValue(Contract.F_RESULT_FOR_DATE)}: paste it again, then tell me ${ResultDay.label(day, today)}'s result.", ok = false)
        record(kind, target(c), mapOf(PhoneChange.OUTCOME to outcome, PhoneChange.FOR_DATE to day.toString()), PhoneTools.arg(call, "note").ifEmpty { outcome })
        val ends = (kind == ChangeKind.DONE || kind == ChangeKind.SKIPPED) && day == today
        val forLabel = if (day == today) "" else " for ${ResultDay.label(day, today)}"
        return EditWrites.Applied(waits("Marked ${title(c)} as $outcome$forLabel" + (if (ends) " and ended its reminder." else ".")), ok = true, cancelled = c.id.takeIf { ends }, reported = (c.id to outcome).takeIf { day == today })
    }

    private fun cancel(call: ToolCall, byId: Map<String, Candidate>): EditWrites.Applied {
        val c = candidate(call, byId) ?: return unknown()
        record(ChangeKind.CANCEL_STEP, target(c), why = "no longer wanted")
        return EditWrites.Applied(waits("Cancelled the planned step for ${title(c)}."), ok = true, cancelled = c.id)
    }

    private suspend fun remind(call: ToolCall, byId: Map<String, Candidate>, capture: suspend () -> String?): EditWrites.Applied {
        val rawText = PhoneTools.arg(call, "text")
        require(rawText.isNotEmpty()) { "what should I remind you about" }
        if (ReminderFollowUp.subjectless(rawText)) return EditWrites.Applied("Remind you about what? Tell me what it is for and I will set it.", ok = false)
        // T69: a doubtful line (venting, joke, TV speech) never arms an alarm by itself; real bills still pass.
        if (com.kbhatiya999.jarvis.domain.RemarkPolicy.isDoubtful(rawText)) {
            capture()
            return EditWrites.Applied("Did you mean to set a reminder for that? I did not arm an alarm yet.", ok = false)
        }
        val at = timeOf(PhoneTools.arg(call, "at"))
        val nowMs = now()
        val text = DateWords.stripReminderWords(
            rawText,
            today = RoutineSchedule.Day.parse(clock.localDate(nowMs)),
            target = DateWords.saidAt(clock, at),
            targetAtMs = at,
            nowMs = nowMs,
        )
        val about = byId[PhoneTools.arg(call, "about")]?.takeIf { it.kind != "said" }
        val cutoffMs = about?.dueMs ?: at
        val isHard = PhoneTools.arg(call, "due_kind").equals("hard", ignoreCase = true) ||
            about?.dueKind == "hard" ||
            ReminderFollowUp.isReadyByText(rawText)
        val (every, left) = ReminderFollowUp.repeatOf(
            PhoneTools.arg(call, "repeat_every_minutes").ifEmpty { null },
            PhoneTools.arg(call, "repeat_times").ifEmpty { null },
            cutoffMs = cutoffMs,
            nowMs = now(),
        )
        val id = SaidWords.newId()
        val t = about?.let(::target) ?: ChangeTarget("${ChangeTarget.PHONE_PREFIX}$id", "reminder", text.take(120))
        val values = buildMap {
            put(PhoneChange.TEXT, text.take(200)); put(PhoneChange.AT, at.toString()); put(PhoneChange.EVERY, every.toString()); put(PhoneChange.LEFT, left.toString())
            put(PhoneChange.WINDOW_END, cutoffMs.toString())
            if (isHard) {
                put(PhoneChange.DUE_KIND, "hard")
                put(PhoneChange.DUE, cutoffMs.toString())
            }
            about?.let { put(PhoneChange.ABOUT, it.id) }
        }
        val e = record(ChangeKind.REMIND, t, values, text.take(200), id)
        val again = ReminderFollowUp.confirmationSuffix(every, left, clock.describe(cutoffMs), isHard)
        return EditWrites.Applied(waits("I will remind you at ${clock.describe(at)}: “${text.take(120)}”.$again"), ok = true, planned = Intention(t.id!!, t.title, at, "remind", text, "phone:${e.id}", t.visibility, "phone", e.at, windowEndMs = cutoffMs))
    }

    private fun workingOnIt(call: ToolCall, byId: Map<String, Candidate>): EditWrites.Applied {
        val c = candidate(call, byId) ?: return unknown()
        val at = shift(now() + workingGapMs.coerceAtLeast(60_000L))
        val what = "they said they are working on it" + PhoneTools.arg(call, "note").takeIf { it.isNotEmpty() }?.let { ": ${it.take(120)}" }.orEmpty()
        val e = record(ChangeKind.WORKING_ON_IT, target(c), mapOf(PhoneChange.UNTIL to at.toString()), what)
        return EditWrites.Applied(
            waits("Good luck with ${title(c)}. I marked that reminder as done and will check in again at ${clock.describe(at)}."),
            ok = true, planned = Intention(c.id, c.title, at, "check-in", what, "phone:${e.id}", c.visibility, "phone", e.at),
        )
    }

    /** 21/3.5 + 70/1 A reminder nobody answered is raised again: recorded as a follow-up entry (the phone's own plan; Gemini writes the step). */
    fun followUp(want: String, title: String, visibility: String, what: String, atMs: Long, repeatEveryMin: Int, repeatLeft: Int, windowEndMs: Long? = null): EditWrites.Applied {
        val values = buildMap {
            put(PhoneChange.AT, atMs.toString())
            put(PhoneChange.EVERY, repeatEveryMin.toString())
            put(PhoneChange.LEFT, repeatLeft.toString())
            put(PhoneChange.TEXT, what)
            if (windowEndMs != null) put(PhoneChange.WINDOW_END, windowEndMs.toString())
        }
        val e = record(
            ChangeKind.FOLLOW_UP, ChangeTarget(want, "planned", title, visibility),
            values, what,
        )
        return EditWrites.Applied("I will remind you again at ${clock.describe(atMs)}: “${title.take(120)}”.", ok = true, planned = Intention(want, title, atMs, "remind", what, "phone:${e.id}", visibility, "phone", e.at, windowEndMs = windowEndMs))
    }
}
