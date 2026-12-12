package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 30/3.1 to 30/3.4 Page 28's simulated week (Wed 2 to Tue 8 December 2026) run through the real planner, gate, batch, ledger and idle look, the way `Memory.wake` runs them: a pure loop, no model. Every talk the gate admits
 * is taken as spoken and ignored (the worst case for the back-off); what is said is not the question, how often and when is.
 */
class SpeakWeekTest {
    private val clock = UtcClock { 0 }
    private fun at(day: String, hhmm: String) = clock.parseLocal("${day}T$hhmm")!!
    private val rules = WakeRules(enabled = true, quietHours = true, minGapMs = 20 * 60_000L, eveningHour = 19)
    private val budget = SpeakPolicy.Budget()
    private val batch = Batch.Rules()

    private data class Talk(val at: Long, val reason: WakeReason, val spoken: List<String>, val offered: List<String>, val channel: SpeakPolicy.Channel)
    private class Week(val talks: List<Talk>, val plans: List<WakePlan>, val ledger: Ledger)

    private fun deadline(id: String, due: Long, hard: Boolean, lead: Int, crit: Int = 0) =
        mapOf("id" to id, "title" to id, "due_ms" to due, "hard" to hard, "crit" to crit, "lead_days" to lead, "steps" to emptyList<Any>(), "vis" to "normal")

    /** The fixture: [urgentWednesday] of Wednesday's ten 09:00 steps serve a deadline due that evening; the rest serve nothing urgent. */
    private fun fixture(urgentWednesday: Int): WorkingSet {
        val wed = "2026-12-02"
        val row = mapOf(
            "ready" to json(1),
            "deadlines" to json(
                (1..urgentWednesday).map { deadline("w$it", at(wed, "18:00"), hard = true, lead = 1) } + listOf(
                    deadline("tax", at("2026-12-06", "23:59"), hard = true, lead = 3),
                    deadline("milestone", at("2026-12-09", "19:00"), hard = false, lead = 3),
                    deadline("overdue-fix", at("2026-12-01", "12:00"), hard = false, lead = 0, crit = 3),
                ),
            ),
        )
        val steps = (1..10).map { Intention("w$it", "Item $it", at(wed, "09:00"), moveId = "m$it") } +
            (11..13).map { Intention("w$it", "Evening $it", at(wed, "19:00"), moveId = "m$it") } +
            Intention("w14", "Monday step", at("2026-12-07", "10:30"), moveId = "m14")
        return WorkingSetReader.fromRow(row, at(wed, "00:05"), "c", "UTC").copy(intentions = steps)
    }

    private fun run(urgentWednesday: Int, quietHours: Boolean = true, asleep: (Long) -> Boolean = { false }, meeting: (Long) -> Boolean = { false }): Week {
        val r = rules.copy(quietHours = quietHours)
        val ws = fixture(urgentWednesday)
        val end = at("2026-12-09", "00:00")
        var now = at("2026-12-02", "00:05")
        var log = WakeLog(lastWakeAt = now)
        var ledger = Ledger.EMPTY
        var seen: IdleLook.Seen? = null
        val talks = ArrayList<Talk>(); val plans = ArrayList<WakePlan>()
        var guard = 0
        while (guard++ < 3000) {
            val plan = WakePlanner.next(now, ws, r, log, 0, 0, clock, ledger = ledger) ?: break
            if (plan.at >= end) break
            plans += plan
            now = plan.at
            val today = clock.localDate(now); val hour = clock.hour(now)
            val dayStart = clock.parseLocal("${today}T00:00")!!
            val limits = SpeakPolicy.Limits(
                quietHoursNow = r.isQuiet(hour), spokenToday = if (log.day == today) log.spokenToday else 0, gapMs = WakePlanner.gap(r, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow,
            )
            val state = SpeakPolicy.State(dayStart, hour, limits, asleep = asleep(now), meeting = meeting(now))
            log = log.copy(lastWakeAt = now)
            if (SpeakPolicy.hold(limits, now, SpeakPolicy.Kind.ITEM, clock::describe) != null) continue
            if (plan.reason == WakeReason.FLOOR && state.night) continue
            val steps = WakeCandidates.steps(ws, emptyList(), now, emptyList(), emptySet(), emptyList(), ledger)
            val entries = WakeCandidates.entries(plan, ws, now, steps, emptyList(), ledger, batch, budget.voiceFromUrgency, null)
            val decided = entries.map { it.candidate to SpeakPolicy.decide(it.candidate, state, ledger, budget, now, clock::describe) }
            val a = Batch.assemble(decided, batch)
            val digestRows = a.digested.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "kept for the digest") }
            if (a.channel == null) { ledger = ledger.with(digestRows); continue }
            val fingerprint = if (plan.reason == WakeReason.FLOOR) IdleLook.fingerprint(ws, a.spoken + a.offered + listOfNotNull(a.rhythm), IdleLook.sensesClass(true, false), IdleLook.dayPart(hour), ledger, dayStart) else null
            if (fingerprint != null && seen != null && IdleLook.unchanged(seen, fingerprint)) { ledger = ledger.with(digestRows); continue }
            // the talk happens and is ignored
            val spokenRows = a.spoken.map { Ledger.row(it, now, now, a.channel!!, Reaction.IGNORED) }
            val offeredRows = a.offered.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "offered") }
            val rhythmRow = listOfNotNull(a.rhythm).map { Ledger.row(it, now, now, a.channel!!, Reaction.IGNORED) }
            ledger = ledger.with(digestRows + spokenRows + offeredRows + rhythmRow)
            talks += Talk(now, plan.reason, a.spoken.map { it.id }, a.offered.map { it.id }, a.channel!!)
            log = log.copy(
                day = today, spokenToday = (if (log.day == today) log.spokenToday else 0) + 1, lastSpokeAt = now, ignoredInARow = log.ignoredInARow + 1,
                eveningDay = if (plan.reason == WakeReason.EVENING) today else log.eveningDay,
            )
        }
        assertTrue(guard < 3000, "the week ended: the planner does not spin")
        return Week(talks, plans, ledger)
    }

    private fun day(t: Talk) = clock.localDate(t.at)

    /** 30/3.1 At most six talks a day, whatever the week holds. */
    @Test fun noMoreThanSixTalksADay() {
        val w = run(urgentWednesday = 3)
        val perDay = w.talks.groupBy(::day).mapValues { it.value.size }
        assertTrue(perDay.values.all { it <= 6 }, "talks per day: $perDay")
    }

    /** 30/3.1 and 30/3.4 With quiet hours on nothing is said between 23:00 and 07:00; with them off the night still has no look around. */
    @Test fun nothingIsSaidWhileAsleepAndNoLookRunsInTheNight() {
        val on = run(3)
        assertTrue(on.talks.none { clock.hour(it.at) !in 7..22 }, "talks at: " + on.talks.map { clock.describe(it.at) })
        val off = run(3, quietHours = false)
        val night = off.talks.filter { clock.hour(it.at) !in 7..22 }
        assertTrue(night.none { it.reason == WakeReason.FLOOR }, "no regular look talks in the night: " + night.map { it.reason })
        assertTrue(off.plans.none { it.reason == WakeReason.FLOOR && clock.hour(it.at) !in 7..22 }, "none is even planned there")
    }

    /** 30/3.3 Wednesday's ten steps at 09:00 are ONE talk (page 28 had ten), three spoken and seven offered or kept, and none of them is planned again. */
    @Test fun wednesdaysTenNineOClockStepsAreOneTalk() {
        val w = run(urgentWednesday = 3)
        val nine = w.talks.filter { it.at in at("2026-12-02", "09:00")..at("2026-12-02", "09:20") }
        assertEquals(1, nine.size, "one talk: " + nine)
        assertEquals(3, nine.single().spoken.size); assertEquals(listOf("w1", "w2", "w3"), nine.single().spoken.sorted())
        val later = w.plans.filter { it.reason == WakeReason.PLANNED && it.at > at("2026-12-02", "09:30") && it.aboutId in (1..10).map { n -> "w$n" } }
        assertTrue(later.isEmpty(), "dealt with, not planned again: $later")
        assertTrue((1..10).all { w.ledger.handled(ReminderIdentity.key("w$it", at("2026-12-02", "09:00")).toString()) }, "every one has a row")
    }

    /** 30/3.3 With five urgent steps three are spoken and two offered, in the same one talk. */
    @Test fun fiveUrgentStepsAreThreeSpokenAndTwoOffered() {
        val w = run(urgentWednesday = 5)
        val nine = w.talks.single { it.at in at("2026-12-02", "09:00")..at("2026-12-02", "09:20") }
        assertEquals(3, nine.spoken.size); assertEquals(2, nine.offered.size)
        assertEquals(setOf("w1", "w2", "w3", "w4", "w5"), (nine.spoken + nine.offered).toSet())
    }

    /** 30/3.1 The week's total is far below the 36 talks page 28 counted, in the worst case of every talk ignored. */
    @Test fun theWeekIsFarBelowThirtySixTalks() {
        val w = run(3)
        assertTrue(w.talks.size in 1..20, "talks in the week: ${w.talks.size}: " + w.talks.map { clock.describe(it.at) + " " + it.reason })
    }

    /**
     * 30/4.1 The week again with the person asleep from 23:00 to 07:00 (quiet hours off, so the signal alone holds) and in a meeting every day from 09:00 to 10:30: not one voice talk falls in either, and the totals
     * (the Week's own numbers: talks and notifications that were posted, items kept for the digest) are printed for the handover.
     */
    @Test fun nothingIsSpokenWhileAsleepOrInAMeeting() {
        val asleep = { t: Long -> clock.hour(t).let { it >= 23 || it < 7 } }
        val inMeeting = { t: Long -> clock.parseLocal("${clock.localDate(t)}T09:00")!!.let { s -> t >= s && t < s + 90 * 60_000L } }
        val w = run(3, quietHours = false, asleep = asleep, meeting = inMeeting)
        assertTrue(w.talks.none { it.channel == SpeakPolicy.Channel.VOICE && (asleep(it.at) || inMeeting(it.at)) }, "voice talks at: " + w.talks.filter { it.channel == SpeakPolicy.Channel.VOICE }.map { clock.describe(it.at) })
        assertTrue(w.talks.none { asleep(it.at) }, "nothing at all while asleep (a note would wake them): " + w.talks.map { clock.describe(it.at) })
        val voice = w.talks.count { it.channel == SpeakPolicy.Channel.VOICE }; val notes = w.talks.count { it.channel == SpeakPolicy.Channel.NOTIFY }
        val digests = w.ledger.rows.count { it.channel == SpeakPolicy.Channel.DIGEST }
        println("WEEK30 asleep+meeting totals: talks=$voice notifications=$notes digest rows=$digests")
        assertTrue(voice in 1..20, "talks: $voice")
        val plain = run(3, quietHours = false)
        println("WEEK30 plain totals (quiet hours off): talks=${plain.talks.count { it.channel == SpeakPolicy.Channel.VOICE }} notifications=${plain.talks.count { it.channel == SpeakPolicy.Channel.NOTIFY }} digest rows=${plain.ledger.rows.count { it.channel == SpeakPolicy.Channel.DIGEST }}")
        val on = run(3)
        println("WEEK30 default totals (quiet hours on): talks=${on.talks.count { it.channel == SpeakPolicy.Channel.VOICE }} notifications=${on.talks.count { it.channel == SpeakPolicy.Channel.NOTIFY }} digest rows=${on.ledger.rows.count { it.channel == SpeakPolicy.Channel.DIGEST }}")
    }
}
