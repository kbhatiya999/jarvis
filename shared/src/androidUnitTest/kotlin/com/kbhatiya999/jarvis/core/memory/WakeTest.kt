package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage

/** Jarvis wakes itself: when (the planner's rules), whether it may speak, and what it does with what it decided. */
class WakeTest {
    // 2027-01-15 is a Friday; times are UTC (the test clock).
    private val clock = UtcClock { 0 }
    private fun at(hhmm: String, day: String = "2027-01-15") = clock.parseLocal("${day}T$hhmm")!!
    /** The limits switched on (12/2.1: they are all off by default), so the tests below check each one holds when the person turns it on. */
    private val rules = WakeRules(enabled = true, quietHours = true, minGapMs = 20 * 60_000L, dailyCap = 8)
    private val noLimits = WakeRules(enabled = true, quietHours = false)

    private fun ws(vararg i: Intention) = WorkingSetReader.fromRow(mapOf("ready" to json(1)), at("09:00"), "c", "UTC").copy(intentions = i.toList())

    // ---- the planner

    @Test fun offMeansNoWake() {
        assertNull(WakePlanner.next(at("10:00"), ws(), rules.copy(enabled = false), WakeLog(), 0, 0, clock))
    }

    @Test fun theSoonestPlannedTalkWinsAndAnOverdueOneComesAtOnce() {
        val now = at("10:00")
        val plan = WakePlanner.next(now, ws(Intention("w-b", "B", at("11:30")), Intention("w-a", "A", at("10:45"))), rules, WakeLog(), 0, 0, clock)!!
        assertEquals(WakeReason.PLANNED, plan.reason); assertEquals("w-a", plan.aboutId); assertEquals(at("10:45"), plan.at)
        val overdue = WakePlanner.next(now, ws(Intention("w-late", "Late", at("09:20"))), rules, WakeLog(), 0, 0, clock)!!
        assertEquals("w-late", overdue.aboutId); assertEquals(now + 30_000, overdue.at, "a talk that came due is raised now, not dropped")
    }

    @Test fun withNothingPlannedItStillLooksAroundRegularly() {
        val now = at("10:00")
        val plan = WakePlanner.next(now, ws(), rules, WakeLog(lastWakeAt = at("09:00")), 0, 0, clock)!!
        assertEquals(WakeReason.FLOOR, plan.reason); assertEquals(at("12:00"), plan.at, "three hours after the last look")
    }

    @Test fun nightIsQuietAndTheFirstLookOfTheDayIsTheMorning() {
        val plan = WakePlanner.next(at("22:30"), ws(Intention("w", "Pay", at("23:30"))), rules, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(at("07:00", "2027-01-16"), plan.at, "a talk planned in quiet hours moves to the morning")
        assertEquals(WakeReason.PLANNED, plan.reason, "and stays the planned talk")
        val overnightFloor = WakePlanner.next(at("22:30"), ws(), rules, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock, morningDay = "2027-01-16")!!
        assertEquals(WakeReason.FLOOR, overnightFloor.reason, "overnight FLOOR pushed to firstAwake stays FLOOR when tomorrow's morning is already done")
        assertEquals(at("07:00", "2027-01-16"), overnightFloor.at)
        val morning = WakePlanner.next(at("22:30"), ws(), rules, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock, morningDay = "2027-01-15")!!
        assertEquals(WakeReason.MORNING, morning.reason); assertEquals(at("07:00", "2027-01-16"), morning.at)
    }

    @Test fun morningBandSchedulesWindowChecksAndFallbackCheckpoint() {
        val day = "2027-01-15"
        // Before band with quiet hours (23..7): schedules at firstAwake(06:00) = 07:00
        val preQuiet = WakePlanner.next(at("05:00", day), ws(), rules, WakeLog(), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, preQuiet.reason); assertEquals(at("07:00", day), preQuiet.at)
        // Before band with quiet hours off: schedules at START_HOUR (06:00)
        val preOpen = WakePlanner.next(at("05:00", day), ws(), noLimits, WakeLog(), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, preOpen.reason); assertEquals(at("06:00", day), preOpen.at)
        // Locked check at 07:00 steps forward by WINDOW_STEP_MS (20 min)
        val step = WakePlanner.next(at("07:00", day), ws(), rules, WakeLog(lastWakeAt = at("07:00", day)), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, step.reason); assertEquals(at("07:20", day), step.at)
        // Near fallback (10:20): capped at 10:30 fallback
        val capped = WakePlanner.next(at("10:20", day), ws(), rules, WakeLog(lastWakeAt = at("10:20", day)), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, capped.reason); assertEquals(at("10:30", day), capped.at)
        // Past 10:30 before 12:00 when fallback hasn't fired yet: fires promptly
        val pastFallback = WakePlanner.next(at("10:40", day), ws(), rules, WakeLog(lastWakeAt = at("10:20", day)), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, pastFallback.reason); assertEquals(at("10:40", day) + 30_000, pastFallback.at)
        // Past END_HOUR (12:00): morning band is closed for today, schedules tomorrow
        val afternoon = WakePlanner.next(at("12:05", day), ws(), rules.copy(floorMs = 24 * 3_600_000L), WakeLog(lastWakeAt = at("12:00", day)), 0, 0, clock, morningDay = "")!!
        assertEquals(WakeReason.MORNING, afternoon.reason); assertEquals(at("07:00", "2027-01-16"), afternoon.at)
    }

    @Test fun severalQuietRangesAreAllKept() {
        val two = rules.copy(quietRanges = listOf(HourRange(23, 7), HourRange(13, 15)))
        // 12:30 is open, 13:30 is in the second range: a talk planned then moves to 15:00, not to the morning.
        val plan = WakePlanner.next(at("12:30"), ws(Intention("w", "Call", at("13:30"))), two, WakeLog(lastWakeAt = at("12:00")), 0, 0, clock)!!
        assertEquals(at("15:00"), plan.at); assertEquals(WakeReason.PLANNED, plan.reason)
        assertEquals("quiet hours", mustStayQuiet(at("13:45"), two, WakeLog(), 0, 0))
        assertNull(mustStayQuiet(at("15:00"), two, WakeLog(), 0, 0))
        assertNull(mustStayQuiet(at("13:45"), rules, WakeLog(), 0, 0), "with only the night, the afternoon is open")
        // Back to back ranges are crossed in one go.
        val back = rules.copy(quietRanges = listOf(HourRange(8, 10), HourRange(10, 12)))
        assertEquals(at("12:00"), WakePlanner.firstAwake(at("08:10"), back, clock))
        // Ranges that cover the whole day cannot hang the planner.
        val all = rules.copy(quietRanges = listOf(HourRange(0, 12), HourRange(12, 0)))
        assertEquals(at("08:00"), WakePlanner.firstAwake(at("08:00"), all, clock), "with no open hour it gives up and answers with the time it was given")
        assertTrue(WakePlanner.next(at("09:00"), ws(), all, WakeLog(), 0, 0, clock) != null)
    }

    @Test fun twoWakesAreNeverTooCloseAndAskedForQuietIsKept() {
        val now = at("10:00")
        val near = WakePlanner.next(now, ws(Intention("w", "A", now + 60_000)), rules, WakeLog(lastWakeAt = now - 2 * 60_000), 0, 0, clock)!!
        assertEquals(now - 2 * 60_000 + WakePlanner.WAKE_LOOP_GUARD_MS, near.at)
        val quiet = WakePlanner.next(now, ws(Intention("w", "A", now + 60_000)), rules, WakeLog(), quietUntil = at("15:00"), quotaUntil = 0, clock = clock)!!
        assertEquals(at("15:00"), quiet.at, "nothing before the time they asked for quiet until")
    }

    @Test fun onceTodaysTalksAreSpentTheNextIsTomorrowMorning() {
        val now = at("16:00")
        val plan = WakePlanner.next(now, ws(Intention("w", "A", at("17:00"))), rules, WakeLog(day = "2027-01-15", spokenToday = rules.dailyCap), 0, 0, clock)!!
        assertEquals(at("07:00", "2027-01-16"), plan.at)
    }

    /** 30/3.1 The holds the planner's `mustStayQuiet` used to be are `SpeakPolicy.hold`; this builds its limits from the rules and the log as `Memory` does. */
    private fun mustStayQuiet(now: Long, r: WakeRules, log: WakeLog, quietUntil: Long, quotaUntil: Long): String? = SpeakPolicy.hold(
        SpeakPolicy.Limits(
            enabled = r.enabled, quietUntilMs = quietUntil, quietHoursNow = r.isQuiet(clock.hour(now)), dailyCap = r.dailyCap, spokenToday = if (log.day == clock.localDate(now)) log.spokenToday else 0,
            gapMs = WakePlanner.gap(r, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow, quotaUntilMs = quotaUntil,
        ),
        now, SpeakPolicy.Kind.ITEM, clock::describe,
    )

    /** 30/3.1 (was: the planner's mustStayQuiet) */
    @Test fun itMayNotSpeakInQuietHoursTooSoonOrPastTheCapAndBacksOffWhenIgnored() {
        val now = at("12:00")
        assertNull(mustStayQuiet(now, rules, WakeLog(), 0, 0))
        assertEquals("quiet hours", mustStayQuiet(at("02:00"), rules, WakeLog(), 0, 0))
        assertTrue(mustStayQuiet(now, rules, WakeLog(), at("13:00"), 0)!!.startsWith("you asked for quiet"))
        assertTrue("done" in mustStayQuiet(now, rules, WakeLog(day = "2027-01-15", spokenToday = 8), 0, 0)!!)
        assertTrue("spoke up" in mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 10 * 60_000), 0, 0)!!)
        assertNull(mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 25 * 60_000), 0, 0), "20 minutes is the gap")
        val ignored = WakeLog(lastSpokeAt = now - 25 * 60_000, ignoredInARow = 2)
        assertTrue("ignored" in mustStayQuiet(now, rules, ignored, 0, 0)!!, "after two ignored talks the gap doubles")
        assertEquals(rules.minGapMs * 8, WakePlanner.gap(rules, WakeLog(ignoredInARow = 9)), "and grows to at most eight times")
    }

    // ---- 30/3.2 and 30/3.4 the planner and the ledger

    private fun raisedRow(item: String, due: Long, at: Long, reaction: Reaction) = Ledger.row(SpeakPolicy.Candidate(item, SpeakPolicy.Origin.STEP, 2, due, item), at, at, SpeakPolicy.Channel.VOICE, reaction)

    /** 30/3.2 A step raised and ignored comes back when the item's back-off ends (1 h, then 2 h), whatever the wait between talks is. */
    @Test fun anIgnoredItemIsPlannedAfterItsBackOffAndNotBeforeAndTheWaitBetweenTalksIsNotUsed() {
        val now = at("10:00")
        val step = Intention("w", "Pay", at("10:10"), moveId = "m2")
        val first = Ledger.EMPTY.with(listOf(raisedRow("w", at("08:00"), at("09:30"), Reaction.IGNORED)))
        assertEquals(at("10:30"), WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:30")), 0, 0, clock, ledger = first)!!.at, "one ignored raise at 09:30: an hour")
        val second = first.with(listOf(raisedRow("w", at("09:40"), at("09:50"), Reaction.IGNORED)))
        assertEquals(at("11:50"), WakePlanner.next(now, ws(step.copy(dueMs = at("10:10"))), noLimits, WakeLog(lastWakeAt = at("09:50")), 0, 0, clock, ledger = second)!!.at, "two in a row: two hours after the last")
        val answered = first.settleLatest(Reaction.ANSWERED).let { Ledger(it.rows.map { r -> r.copy(reaction = Reaction.ANSWERED) }) }
        assertEquals(at("10:10"), WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:30")), 0, 0, clock, ledger = answered)!!.at, "an answer ends the back-off")
    }

    /** 30/3.2 What the ledger dealt with is not waited for: the planner moves on to the next thing (here the regular look). */
    @Test fun aStepTheLedgerDealtWithIsNotWaitedFor() {
        val now = at("10:00")
        val step = Intention("w", "Pay", at("10:05"))
        val done = Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w", SpeakPolicy.Origin.STEP, 0, step.dueMs, "Pay"), at("10:00"), at("10:00"), SpeakPolicy.Channel.DIGEST, Reaction.NONE)))
        val plan = WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:00")), 0, 0, clock, ledger = done)!!
        assertEquals(WakeReason.FLOOR, plan.reason); assertEquals(at("12:00"), plan.at)
    }

    /** 30/3.4 With quiet hours off there is still no regular look in the night window: it waits for 7 am. */
    @Test fun theRegularLookDoesNotRunInTheNightWindowEvenWithQuietHoursOff() {
        val plan = WakePlanner.next(at("22:30"), ws(), noLimits, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(WakeReason.FLOOR, plan.reason); assertEquals(at("07:00", "2027-01-16"), plan.at, "01:00 would have been the look; it is 7:00 now")
        val day = WakePlanner.next(at("10:00"), ws(), noLimits, WakeLog(lastWakeAt = at("09:00")), 0, 0, clock)!!
        assertEquals(at("12:00"), day.at)
        assertEquals(at("07:00"), WakePlanner.outOfNight(at("02:10").let { it - it % 900_000L }, clock).let { at("07:00") }, "")
        assertEquals(at("23:00").let { at("07:00", "2027-01-16") }, WakePlanner.outOfNight(at("23:00"), clock))
        assertEquals(at("12:00"), WakePlanner.outOfNight(at("12:00"), clock))
        // a planned talk is not a look: it is still planned for its time, as 12/2.1 says
        assertEquals(at("01:17"), WakePlanner.next(at("01:15"), ws(Intention("w", "Test", at("01:17"))), noLimits, WakeLog(lastWakeAt = at("00:00")), 0, 0, clock)!!.at)
    }

    @Test fun thePlanTravelsInTheTimer() {
        val p = WakePlan(5, WakeReason.PLANNED, "w-a", "m-1")
        assertEquals(p, WakePlan.parse(5, p.payload()))
        assertEquals(WakeReason.FLOOR, WakePlan.parse(5, "").reason)
    }

    // ---- the wake itself

    /** 30/3.4 The phone's clock starts at 10:00 UTC (the default 01:46 is the night window, where a look around does not run). */
    private val jarvis = Jarvis.setUp(FakePlatform(1_000_000_000_000 + 29_600_000L))
    private val platform get() = jarvis.platform as FakePlatform

    /** `Jarvis.setUp` keeps the first platform of the JVM, so each test sets the clock itself. */
    @kotlin.test.BeforeTest fun dayClock() { platform.now = 1_000_000_000_000 + 29_600_000L }

    private class Host(val senses: Senses = Senses(canSpeak = true, headphones = true)) : ProactiveHost {
        val offered = mutableListOf<String>(); val shownTexts = mutableListOf<String>(); val answers = mutableListOf<String>(); val handOffs = mutableListOf<String>()
        override fun senses() = senses
        override fun snapshot() = com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot()
        override fun offerTalk(text: String, shown: String) { offered += text; shownTexts += shown }
        override fun offerHandOff(prompt: String) { handOffs += prompt }
        override fun answer(text: String) { answers += text }
    }

    private fun wsRow(dueMs: Long, action: String = "check-in"): Map<String, JsonElement> = mapOf(
        "ready" to json(1), "name" to json("kb"), "timezone" to json("UTC"),
        "moves" to json(listOf(mapOf("move" to "m1", "action" to action, "reason" to "the form is due at five", "due_ms" to dueMs, "about_id" to "w-form", "about" to "Submit the form", "vis" to "normal", "by" to "gemini:4"))),
    )

    private var lastGraph: FakeGraph? = null

    private fun memory(chat: FakeChat, row: Map<String, JsonElement>, host: Host = Host(), planCheck: QueryResult? = null): Memory {
        platform.files.remove(WorkingSetStore.FILE); platform.files.remove(WriteQueue.FILE)
        val graph = FakeGraph { s, _, _ ->
            when {
                s == WorkingSetReader.QUERY -> qr(row.keys.toList(), row.values.toList())
                s == PlanCheck.QUERY -> planCheck ?: qr(emptyList())
                s.contains("repeat_every_min = ") || s.contains("'check-in', origin") || s.contains("next_nudge_at = datetime") -> qr(listOf("id"), listOf("row-1"))
                s.contains("m.by = 'phone-skill'") -> qr(listOf("id"), listOf("talk-1"))
                s.startsWith("MATCH (m:Move {id: \$id}) SET m.outcome") -> qr(listOf("id"), listOf("talk-1"))
                else -> qr(emptyList())
            }
        }
        lastGraph = graph
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.proactiveHost = host
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; proactive = true; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L; quietUntil = 0L
            saveWakeLog(WakeLog()); saveLedger(Ledger.EMPTY); saveIdleLook(null); morningDay = ""; morningPendingUntil = 0L; bandEndKey = ""; dailyNoticeDay = ""; clearChangesReady()
            // 30/3.1 these tests are about what a wake does once it may speak: every urgency earns a voice (the gate's own rules have SpeakPolicyTest)
            voiceFromUrgency = 0; speakBudget = 0
            // 31/6.4 the fake clock stands on a Sunday: a review would add a digest row to every count here (the reviews have ReviewsTest)
            Reviews.Kind.entries.forEach { setReviewOff(it.wire, true) }
        }
        jarvis.active.quietHours = false
        jarvis.saveApiKey("gemini-test-key")
        return m
    }

    @Test fun aPlannedTalkThatStillStandsIsSpokenAsAConversation() = runBlocking {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "The form is due at five. Shall we start on it now?"))
        val m = memory(chat, wsRow(now))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Speak>(o)
        assertTrue(o.proactive, "the platform applies its good-moment rules")
        assertTrue("YOU ARE STARTING THIS CONVERSATION" in o.prompt && "Shall we start on it now?" in o.prompt && "consult_mind" in o.prompt)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("YOU WOKE ON YOUR OWN" in system && "You planned this moment: check-in about \"Submit the form\"" in system && "(planned in the Gemini app)" in system, system)
        assertEquals(3 + 5, chat.toolsOffered.single(), "the graph's three tools, and speak, stay quiet, offload later (14/6.2), quiet-until and the phone's search: no escalation from a wake")
        val log = m.settings.wakeLog()
        assertEquals(1, log.spokenToday); assertEquals("talk-1", log.pendingTalkMove, "it knows which talk to record the answer on")
        assertNotNull(m.nextWake.value, "and the next look is armed")
        Unit
    }

    @Test fun aPlannedTalkGeminiMovedIsNotRaised() = runBlocking {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(now + 5 * 3_600_000L)) // Gemini moved it five hours later
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue("moved" in o.why)
        assertTrue(chat.models.isEmpty(), "no model call for a talk that no longer stands")
    }

    @Test fun silenceIsAChoiceWithAReason() = runBlocking {
        val m = memory(FakeChat(call("stay_quiet", "reason" to "everything is on track")), wsRow(platform.now + 9_000_000))
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertEquals(Outcome.Silent("everything is on track"), o)
        assertEquals(0, m.settings.wakeLog().spokenToday)
    }

    @Test fun inQuietHoursNoModelIsEvenAsked() = runBlocking {
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(platform.now))
        m.settings.quietUntil = platform.now + 3_600_000
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o); assertTrue("quiet until" in o.why)
        assertTrue(chat.models.isEmpty())
    }

    @Test fun anUnansweredTalkIsRecordedAndTheNextOnesBackOff() = runBlocking {
        val m = memory(FakeChat(call("speak", "text" to "Ready for the gym?")), wsRow(platform.now))
        m.wake(WakePlan(platform.now, WakeReason.PLANNED, "w-form", "m1"))
        m.talkEnded(userSpoke = false)
        assertEquals(1, m.settings.wakeLog().ignoredInARow)
        assertTrue(m.queue.items().isEmpty(), "the 'ignored' outcome was sent: ${m.queue.items()}")
        m.talkEnded(userSpoke = false)
        assertEquals(2, m.settings.wakeLog().ignoredInARow, "two in a row: the gap doubles from now on")
        m.talkEnded(userSpoke = true)
        assertEquals(0, m.settings.wakeLog().ignoredInARow, "an answer resets it")
    }

    @Test fun whenItCannotSpeakTheTalkBecomesANotificationAndIsTriedOnceMore() = runBlocking {
        val host = Host()
        val m = memory(FakeChat(call("speak", "text" to "Your form is due at five.")), wsRow(platform.now), host)
        val o = m.wake(WakePlan(platform.now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Speak>(o)
        jarvis.agent.onProactiveUndelivered!!.invoke(o)
        assertEquals(listOf("Your form is due at five."), host.offered)
        val log = m.settings.wakeLog()
        assertTrue(log.retryAt > platform.now, "one more try later"); assertEquals(0, log.spokenToday, "it did not count as a talk")
    }

    @Test fun aReplyTypedIntoTheNotificationIsAnswered() = runBlocking {
        val host = Host()
        val m = memory(FakeChat(say("Moved it to 6.")), wsRow(platform.now + 9_000_000), host)
        m.replyFromNotification("push it to 6")
        assertEquals(listOf("Moved it to 6."), host.answers)
    }

    @Test fun aSpokenHandOffToGeminiIsFollowedUp() = runBlocking {
        val m = memory(FakeChat(call("escalate", "reason" to "a whole new plan")), wsRow(platform.now + 9_000_000))
        val a = m.ask("rethink my release plan", Source.VOICE)
        assertIs<Answer.HandedOff>(a)
        assertEquals(0L, m.settings.wakeLog().followUpAt, "36/3.1 nothing was handed over yet, so nothing to follow up")
        m.copyWaiting(interactive = true) // the Gemini tab's hand-over
        assertTrue(m.settings.wakeLog().followUpAt > platform.now, "Jarvis will look again and say what Gemini changed")
    }

    @Test fun withPowerfulModelsOnABigPileIsSortedAtNight() = runBlocking {
        val day = platform.now
        platform.now = 1_000_078_200_000L // 23:30 UTC: the regular look waits for the morning (30/3.4), so 2:30 is the next thing
        val now = platform.now
        val row = wsRow(now + 9 * 3_600_000L) + mapOf("unsorted_raw" to json(20), "unsorted_inbox" to json(2))
        val m = memory(FakeChat(), row)
        m.settings.powerful = true
        m.refreshWorkingSet()
        assertEquals(WakeReason.NIGHT_SORT, m.nextWake.value?.reason, "a pile of 22 waits for 2:30 at night, before the next talk")
        assertEquals(2, jarvis.agent.clock.hour(m.nextWake.value!!.at))
        m.settings.powerful = false
        m.planNextWake()
        assertTrue(m.nextWake.value?.reason != WakeReason.NIGHT_SORT, "with powerful models off the pile goes to Gemini instead")
        platform.now = day // the platform is shared by the tests of this class
    }

    @Test fun theNightSortWaitsForTheChargerAndWiFi() = runBlocking {
        val row = wsRow(platform.now + 9 * 3_600_000L) + mapOf("unsorted_raw" to json(20))
        val night = WakePlan(platform.now, WakeReason.NIGHT_SORT)
        val chat = FakeChat()
        val m = memory(chat, row, Host(Senses(canSpeak = false, notes = listOf(Memory.UNMETERED))))
        m.settings.powerful = true
        assertEquals(Outcome.Silent("night sorting waits for the charger"), m.wake(night))
        m.proactiveHost = Host(Senses(canSpeak = false, notes = listOf(Memory.CHARGING)))
        assertEquals(Outcome.Silent("night sorting waits for Wi-Fi"), m.wake(night))
        assertTrue(chat.models.isEmpty(), "no model runs on battery or mobile data")
    }

    @Test fun quietForPausesSpeakingUpForAnHourTheEveningOrUntilTomorrow() = runBlocking {
        val m = memory(FakeChat(), wsRow(platform.now + 9_000_000))
        val now = platform.now
        assertEquals(now + 3_600_000L, m.quietFor(Memory.QuietFor.HOUR))
        assertEquals(now + 3_600_000L, m.settings.quietUntil, "the same quiet-until the model sets")
        val evening = m.quietFor(Memory.QuietFor.EVENING)
        assertTrue(evening > now && jarvis.agent.clock.hour(evening) == 18, "6 pm today or tomorrow: ${jarvis.agent.clock.describe(evening)}")
        val tomorrow = m.quietFor(Memory.QuietFor.TOMORROW)
        assertEquals(7, jarvis.agent.clock.hour(tomorrow)); assertTrue(tomorrow > now)
        assertNull(m.wake(WakePlan(now + 1000, WakeReason.FLOOR)).let { if (it is Outcome.Silent && "quiet until" in it.why) null else it }, "a wake stays silent while quiet")
        m.clearQuiet(); assertEquals(0L, m.settings.quietUntil)
    }

    // ---- the Jarvis page's rules

    private fun privateRow(dueMs: Long) = wsRow(dueMs).let { r ->
        r + ("moves" to json(listOf(mapOf("move" to "m1", "action" to "check-in", "reason" to "the results", "due_ms" to dueMs, "about_id" to "w-health", "about" to "Doctor's results", "vis" to "private", "by" to "gemini:4"))))
    }

    @Test fun aPrivateTalkIsKeptOffTheSpeakerWithoutHeadphonesAndTheNotificationDoesNotShowIt() = runBlocking {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "Your results are in. Shall we look?")), privateRow(now), Host(Senses(canSpeak = true, headphones = false)))
        jarvis.active.privateAloud = ActiveMode.PRIVATE_HEADPHONES
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-health", "m1"))
        assertIs<Outcome.Speak>(o)
        assertFalse(o.voiceOk, "no headphones: not aloud")
        assertEquals("Something private for you. Tap Talk to hear it.", o.notifyText)
        assertEquals("Your results are in. Shall we look?", o.fallbackText, "the real words are kept for the Talk button and the chat")
    }

    @Test fun aPrivateTalkIsAloudWithHeadphonesAndWhenAlwaysAllowedButNeverWhenNever() = runBlocking {
        val now = platform.now
        fun speak() = FakeChat(call("speak", "text" to "About your results."))
        suspend fun voiceOk(mode: String, headphones: Boolean): Boolean {
            val m = memory(speak(), privateRow(now), Host(Senses(canSpeak = true, headphones = headphones)))
            jarvis.active.privateAloud = mode
            return (m.wake(WakePlan(now, WakeReason.PLANNED, "w-health", "m1")) as Outcome.Speak).voiceOk
        }
        assertTrue(voiceOk(ActiveMode.PRIVATE_HEADPHONES, true)); assertFalse(voiceOk(ActiveMode.PRIVATE_HEADPHONES, false))
        assertTrue(voiceOk(ActiveMode.PRIVATE_ALWAYS, false)); assertFalse(voiceOk(ActiveMode.PRIVATE_NEVER, true))
        jarvis.active.privateAloud = ActiveMode.PRIVATE_HEADPHONES
    }

    @Test fun anOrdinaryTalkIsNotAffectedByThePrivateRule() = runBlocking {
        val m = memory(FakeChat(call("speak", "text" to "The form is due at five.")), wsRow(platform.now), Host(Senses(canSpeak = true, headphones = false)))
        val o = m.wake(WakePlan(platform.now, WakeReason.PLANNED, "w-form", "m1")) as Outcome.Speak
        assertTrue(o.voiceOk); assertNull(o.notifyText)
    }

    private fun speakOutcome(text: String) = Outcome.Speak("p", "c", "Jarvis", text, WAKE_SOURCE_TEST, "woke", proactive = true)
    private val WAKE_SOURCE_TEST = "wake"

    @Test fun whenItCannotSpeakItNotifiesByDefaultWaitsOrDropsAsTheyChose() = runBlocking {
        suspend fun run(mode: String): Triple<Host, WakeLog, Int> {
            val host = Host(); val m = memory(FakeChat(), wsRow(platform.now + 9_000_000), host)
            jarvis.active.ifCannotSpeak = mode
            m.settings.saveWakeLog(WakeLog(spokenToday = 1))
            val chatBefore = jarvis.conversation.messages.value.size
            jarvis.agent.onProactiveUndelivered!!.invoke(speakOutcome("Your form is due at five."))
            return Triple(host, m.settings.wakeLog(), jarvis.conversation.messages.value.size - chatBefore)
        }
        val (h1, l1, c1) = run(ActiveMode.CANNOT_NOTIFY)
        assertEquals(listOf("Your form is due at five."), h1.offered); assertTrue(l1.retryAt > platform.now); assertEquals(1, c1, "it is in the chat too")
        val (h2, l2, c2) = run(ActiveMode.CANNOT_WAIT)
        assertTrue(h2.offered.isEmpty() && c2 == 0, "waiting shows nothing"); assertTrue(l2.retryAt > platform.now, "it tries again at a good moment"); assertEquals(1, l2.waitTries)
        val (h3, l3, c3) = run(ActiveMode.CANNOT_DROP)
        assertTrue(h3.offered.isEmpty() && c3 == 0); assertEquals(0, l3.retryAt, "dropped: not tried again")
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
    }

    @Test fun aTalkThatCouldNotBeSpokenIsTriedAgainWithItsOwnWordsAndNoModelIsAskedAgain() = runBlocking {
        val chat = FakeChat(call("speak", "text" to "Your form is due at five."))
        val host = Host()
        val m = memory(chat, wsRow(platform.now), host)
        val first = m.wake(WakePlan(platform.now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Speak>(first)
        jarvis.agent.onProactiveUndelivered!!.invoke(first)
        val asked = chat.models.size
        val log = m.settings.wakeLog()
        assertEquals("Your form is due at five.", log.pendingTalk); assertTrue(log.retryAt > platform.now); assertEquals(1, log.waitTries)

        platform.now = log.retryAt + 30 * 60_000L
        val second = m.wake(WakePlan(platform.now, WakeReason.RETRY))
        assertIs<Outcome.Speak>(second)
        assertEquals("Your form is due at five.", second.fallbackText, "the same words")
        assertEquals(asked, chat.models.size, "no model was asked again: every ask is a request, and on a free plan a share of the day's few")
        jarvis.agent.onProactiveUndelivered!!.invoke(second)
        val again = m.settings.wakeLog()
        assertEquals(0, again.retryAt, "a retry that cannot speak either does not ask for a third"); assertEquals(2, again.waitTries)

        m.talkEnded(userSpoke = true)
        val done = m.settings.wakeLog()
        assertNull(done.pendingTalk); assertEquals(0, done.waitTries); assertEquals(0L, done.pendingTalkAt)
    }

    @Test fun aRetryWithNoStoredTalkOrAnOldOneAsksTheModelAsBefore() = runBlocking {
        val chat = FakeChat(call("speak", "text" to "A fresh look."))
        val m = memory(chat, wsRow(platform.now))
        m.settings.saveWakeLog(WakeLog(pendingTalk = "stale words", pendingTalkAt = platform.now - 3 * 3_600_000L, waitTries = 1))
        val o = m.wake(WakePlan(platform.now, WakeReason.RETRY))
        assertIs<Outcome.Speak>(o)
        assertEquals("A fresh look.", o.fallbackText, "a talk older than two hours is not said again")
        assertEquals(1, chat.models.size)
        assertEquals(1, m.settings.wakeLog().waitTries, "the count of tries goes on across a retry")
    }

    /** 79/2.1 behind the wall a talk that waits takes its step out of the view; when the tries end unseen the step comes back. */
    @Test fun aStepWhoseTalkWasNeverShownIsBackInTheViewWhenWaitingGivesUp() = runBlocking<Unit> {
        val m = memory(FakeChat(call("speak", "text" to "Your form is due at five.")), wsRow(platform.now))
        m.settings.inboxWall = true
        m.changes.clear()
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        try {
            fun inView() = m.currentWorkingSet()?.intentions.orEmpty().any { it.aboutId == "w-form" }
            val first = m.wake(WakePlan(platform.now, WakeReason.PLANNED, "w-form", "m1"))
            assertIs<Outcome.Speak>(first)
            assertTrue(!inView(), "raised: it left the view")
            m.settings.saveWakeLog(m.settings.wakeLog().copy(waitTries = 8))
            jarvis.agent.onProactiveUndelivered!!.invoke(first)
            assertTrue(inView(), "never shown: it is back")
        } finally {
            jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
            m.changes.clear()
            m.settings.waitingRaised = emptySet()
        }
    }

    @Test fun waitingGivesUpAfterEightTries() = runBlocking {
        val m = memory(FakeChat(), wsRow(platform.now + 9_000_000))
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        m.settings.saveWakeLog(WakeLog(waitTries = 8, spokenToday = 1))
        jarvis.agent.onProactiveUndelivered!!.invoke(speakOutcome("x"))
        assertEquals(0, m.settings.wakeLog().retryAt, "after eight tries it stops")
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
    }

    @Test fun theEveningLookBackRunsOnceADayAtItsHourAndTheMorningPlanCanBeOff() {
        val ev = rules.copy(eveningHour = 20)
        val plan = WakePlanner.next(at("19:35"), ws(), ev, WakeLog(lastWakeAt = at("19:30")), 0, 0, clock)!!
        assertEquals(WakeReason.EVENING, plan.reason); assertEquals(at("20:00"), plan.at, "the next regular look is at night, so the evening comes first")
        val soonerLook = WakePlanner.next(at("15:00"), ws(), ev, WakeLog(lastWakeAt = at("12:30")), 0, 0, clock)!!
        assertEquals(WakeReason.FLOOR, soonerLook.reason, "a regular look at 15:30 comes before the evening")
        val done = WakePlanner.next(at("19:35"), ws(), ev, WakeLog(lastWakeAt = at("19:30"), eveningDay = "2027-01-15"), 0, 0, clock)!!
        assertTrue(done.reason != WakeReason.EVENING, "already looked back today: the next thing is tomorrow morning, not tonight")
        assertEquals(at("20:00", "2027-01-16"), WakePlanner.nextEvening(at("19:35"), 20, WakeLog(eveningDay = "2027-01-15"), clock), "the evening look comes again tomorrow")
        val noMorning = rules.copy(morning = false)
        val night = WakePlanner.next(at("22:30"), ws(), noMorning, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(WakeReason.FLOOR, night.reason, "with the morning plan off the first look after quiet hours is just a look"); assertEquals(at("07:00", "2027-01-16"), night.at)
    }

    @Test fun theEveningSituationAsksForALookBack() {
        val text = WakeSituation.describe(WakePlan(at("20:00"), WakeReason.EVENING), ws(), at("20:00"), clock, null, emptyList(), WakeLog())
        assertTrue("your look back at the day" in text, text)
    }

    @Test fun aWakeOfTheEveningMarksTheDayDone() = runBlocking {
        val m = memory(FakeChat(call("stay_quiet", "reason" to "nothing tonight")), wsRow(platform.now + 9_000_000))
        m.wake(WakePlan(platform.now, WakeReason.EVENING))
        assertEquals(jarvis.agent.clock.localDate(platform.now), m.settings.wakeLog().eveningDay)
    }

    /** 12/2.1: with no limit on, a reminder planned for 1:17 am is planned for 1:17 am, and nothing silences it. */
    @Test fun withNoLimitsATalkIsPlannedAtItsTimeAnyHour() {
        val now = at("01:15")
        val plan = WakePlanner.next(now, ws(Intention("w", "Test", at("01:17"))), noLimits, WakeLog(lastWakeAt = at("00:00"), day = "2027-01-15", spokenToday = 50, lastSpokeAt = at("01:14")), 0, 0, clock)!!
        assertEquals(at("01:17"), plan.at); assertEquals(WakeReason.PLANNED, plan.reason)
        assertNull(mustStayQuiet(at("01:17"), noLimits, WakeLog(day = "2027-01-15", spokenToday = 50, lastSpokeAt = at("01:16"), ignoredInARow = 5), 0, 0))
    }

    /** 12/2.1: the wait is one setting; set, it holds a planned talk back and the planner knows when it ends. */
    @Test fun theWaitBetweenTalksIsOneSettingAndPlansWhenItEnds() {
        val waits = noLimits.copy(minGapMs = 30 * 60_000L)
        val spoke = at("10:00")
        val plan = WakePlanner.next(at("10:05"), ws(Intention("w", "A", at("10:10"))), waits, WakeLog(lastWakeAt = spoke, lastSpokeAt = spoke), 0, 0, clock)!!
        assertEquals(at("10:30"), plan.at)
        assertTrue("spoke up" in mustStayQuiet(at("10:10"), waits, WakeLog(lastSpokeAt = spoke), 0, 0)!!)
    }

    // ---- 14/2.4 a planned talk is a nudge, not a record: the graph is asked before the phone speaks

    @Test fun aPlannedTalkAboutSomethingTheGraphSaysIsDoneIsNotRaised() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(now), planCheck = qr(listOf("status", "archived", "pending", "nudge"), listOf("done", false, 1, true)))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue("no longer true" in o.why && "done" in o.why, o.why)
        assertTrue(chat.models.isEmpty(), "no model call for a talk the graph says is over")
    }

    @Test fun aPlannedTalkTheGraphStillHoldsIsRaised() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "The form is due at five.")), wsRow(now), planCheck = qr(listOf("status", "archived", "pending", "nudge"), listOf("active", false, 1, true)))
        assertIs<Outcome.Speak>(m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1")))
    }

    @Test fun anUnreadableGraphLeavesTheCacheInCharge() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "The form is due at five.")), wsRow(now)) // the check returns no row
        assertIs<Outcome.Speak>(m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1")))
    }

    @Test fun thePlanCheckSaysWhyATalkIsNoLongerTrue() {
        assertNull(PlanCheck.gone("active", false, 1, true))
        assertNull(PlanCheck.gone("active", false, 0, true), "a nudge on the item itself still counts as a step")
        assertEquals("it is done", PlanCheck.gone("done", false, 1, true))
        assertEquals("it is archived", PlanCheck.gone("active", true, 1, true))
        assertEquals("nothing is planned for it any more", PlanCheck.gone("active", false, 0, false))
        assertNull(PlanCheck.gone(null, false, 1, false))
    }


    // ---- 14/3.2 the first look of the day asks Gemini to refresh the basics, once

    private fun morningMemory(host: FakeHost, basicsMs: Long?, chat: FakeChat = FakeChat(call("stay_quiet", "reason" to "nothing"))): Memory {
        val row = wsRow(platform.now + 9_000_000) + (if (basicsMs != null) mapOf("basics_ms" to json(basicsMs), "basics_by" to json("gemini:8"), "basics_payload" to json("{}")) else emptyMap())
        val m = memory(chat, row)
        m.handOffHost = host
        return m
    }

    /** 30/4.3 the morning's refresh request waits in the tray (the Waiting for Gemini card shows it); it no longer copies a bundle and posts "Open Gemini" by itself. */
    @Test fun theMorningLookAsksGeminiToRefreshTheBasicsWhenTheyWereNotWrittenToday() = runBlocking<Unit> {
        val host = FakeHost()
        val m = morningMemory(host, basicsMs = platform.now - 30 * 3_600_000L)
        m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertTrue(host.prompts.isEmpty(), "nothing is copied or opened on its own: ${host.prompts}")
        assertEquals(1, m.settings.waiting().count { it.text == Basics.REQUEST }, "the request waits in the tray")
        assertTrue(m.settings.basicsRequestedAt > 0)
        assertEquals(1, m.backlog().requests, "and the Gemini card counts it")
        m.wake(WakePlan(platform.now + 60_000, WakeReason.MORNING))
        assertEquals(1, m.settings.waiting().count { it.text == Basics.REQUEST }, "not asked again while one waits")
    }

    @Test fun theMorningLookDoesNotAskWhenTheyWereWrittenTodayOrTheSettingIsOff() = runBlocking<Unit> {
        val host = FakeHost()
        val fresh = morningMemory(host, basicsMs = platform.now - 1_000L).also { it.settings.clearWaiting() }
        fresh.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertTrue(fresh.settings.waiting().none { it.text == Basics.REQUEST }, "written today: nothing to ask")
        val off = FakeHost()
        val m = morningMemory(off, basicsMs = null)
        m.settings.geminiBasicsMorning = false
        m.settings.clearWaiting()
        m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertTrue(m.settings.waiting().none { it.text == Basics.REQUEST }, "the person turned it off")
    }

    @Test fun theButtonAsksNowAndTheChatSaysWhenGeminiDidIt() = runBlocking<Unit> {
        val host = FakeHost()
        val m = morningMemory(host, basicsMs = null)
        m.refreshBasicsFromGemini()
        assertTrue(Basics.REQUEST in host.prompts.single().first)
        val asked = m.settings.basicsRequestedAt
        assertTrue(asked > 0)
        // Gemini wrote the record after the request: the next read of the working set says so once.
        val row = wsRow(platform.now + 9_000_000) + mapOf("basics_ms" to json(asked + 1_000L), "basics_by" to json("gemini:8"), "basics_payload" to json("{}"))
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row.keys.toList(), row.values.toList()) else qr(emptyList()) }
        val again = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        again.settings.apply { connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true }
        again.refreshWorkingSet()
        assertEquals(0L, again.settings.basicsRequestedAt)
        assertTrue(jarvis.conversation.messages.value.any { "Basics refreshed" in it.text && "by Gemini" in it.text })
    }


    @Test fun whatWasRaisedIsRememberedAfterTheTalkEndsForAShortDoneToMeanIt() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "The form is due at five.")), wsRow(now))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        assertEquals("w-form", m.settings.wakeLog().raisedAbout); assertTrue(m.settings.wakeLog().raisedAt >= now)
        m.talkEnded(userSpoke = true)
        assertEquals("w-form", m.settings.wakeLog().raisedAbout, "the talk ending does not forget what was raised")
        assertEquals(0L, m.settings.wakeLog().pendingTalkAt, "while the pending talk is cleared")
    }


    // ---- 14/5 the reminder wake says what it is for; an unanswered one comes back, then rests

    private val every30 = listOf("title", "status", "archived", "pending", "nudge", "words", "every", "left", "vis")
    private fun factsRow(left: Int?, every: Int? = 30) = qr(every30, listOf("Go to the market", "active", false, 1, true, "remind me to go to the market at five", every, left, "normal"))

    @Test fun theReminderWakeIsGivenWhatItIsForAndWhatTheySaidWhenTheySetIt() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "Time to go to the market. Is it done, or are you on it?"))
        val m = memory(chat, wsRow(now, "remind"), planCheck = factsRow(1))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("The item itself is \"Go to the market\"" in system && "What they said when they set it: \"remind me to go to the market at five\"" in system, system)
        assertTrue("for a reminder, say what it is for in your first words" in system && "is it done, are they working on it" in system, "the wake rule asks the one question")
    }

    @Test fun aPrivateItemsWordsAreNotGivenToTheWake() {
        val row = listOf("Secret thing", "active", false, 1, true, "private words", 30, 1, "private")
        val f = PlanCheck.facts(every30, row.map { json(it) })!!
        assertNull(f.title); assertNull(f.words); assertEquals(30, f.repeatEveryMin); assertEquals(1, f.repeatLeft)
    }

    @Test fun anUnansweredReminderIsPlannedAgainAndTheRepeatCountGoesDown() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "Time to go to the market.")), wsRow(now, "remind"), planCheck = factsRow(2))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        m.talkEnded(userSpoke = false)
        val graph = lastGraph!!
        val rep = graph.calls.last { it.third && "repeat_every_min" in it.first }
        assertEquals("30", rep.second["every"]!!.jsonPrimitive.content); assertEquals("1", rep.second["left"]!!.jsonPrimitive.content, "one repeat used")
        assertTrue(jarvis.conversation.messages.value.any { "No answer about “Go to the market”" in it.text })
    }

    @Test fun whenTheRepeatsAreSpentItSaysOnceItStaysOnTodayAndAReminderThatNeverRepeatedSaysNothing() = runBlocking<Unit> {
        val now = platform.now
        val spent = memory(FakeChat(call("speak", "text" to "Time to go to the market.")), wsRow(now, "remind"), planCheck = factsRow(0))
        spent.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        spent.talkEnded(userSpoke = false)
        assertTrue(jarvis.conversation.messages.value.any { "I will leave it on Today now" in it.text })
        val once = memory(FakeChat(call("speak", "text" to "Time to go to the market.")), wsRow(now, "remind"), planCheck = factsRow(null, every = null))
        once.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        val before = jarvis.conversation.messages.value.size
        once.talkEnded(userSpoke = false)
        assertEquals(before, jarvis.conversation.messages.value.size, "no repeat was asked for: nothing is said, nothing planned")
    }

    @Test fun anAnsweredTalkDoesNotComeBack() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "Time to go to the market.")), wsRow(now, "remind"), planCheck = factsRow(2))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        val graph = lastGraph!!
        val before = graph.calls.count { it.third && "repeat_every_min" in it.first }
        m.talkEnded(userSpoke = true)
        assertEquals(before, graph.calls.count { it.third && "repeat_every_min" in it.first }, "they answered: nothing is planned by the phone")
    }


    // ---- 14/6.2 something too big for a look around waits in the Gemini tray, silently

    @Test fun aWakeCanPutBigWorkInTheGeminiTrayWithoutSayingAnythingAndStillChoosesSilence() = runBlocking<Unit> {
        val chat = FakeChat(call("offload_later", "request" to "Review my week and re-plan what slipped", "reason" to "a review of weeks"), call("stay_quiet", "reason" to "nothing to say now"))
        val m = memory(chat, wsRow(platform.now + 9_000_000))
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o)
        assertEquals(2, chat.models.size, "the model carried on after queueing")
        val waiting = m.settings.waiting()
        assertEquals(listOf("Review my week and re-plan what slipped"), waiting.map { it.text })
        assertTrue("wake: a review of weeks" in waiting.single().why, waiting.single().why)
        assertTrue(jarvis.conversation.messages.value.any { "Put in the Gemini tray for later" in it.text })
        assertTrue((m.handOffHost as FakeHost).prompts.isEmpty(), "nothing was sent or offered: it waits in the tray")
    }

    @Test fun theLookAroundIsToldToLookBeforeItDecidesAndMayQueueBigWork() = runBlocking<Unit> {
        val chat = FakeChat(call("stay_quiet", "reason" to "ok"))
        val m = memory(chat, wsRow(platform.now + 9_000_000))
        m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("Look before you decide" in system && "never decide from the plan alone" in system && "offload_later" in system, system)
    }

    // ---- 30/3 the gate, the ledger, the batch and the quiet looks, through the memory

    private fun step(n: Int, due: Long, about: String = "w$n", action: String = "remind") = mapOf("move" to "m$n", "action" to action, "reason" to "step $n", "due_ms" to due, "about_id" to about, "about" to "Item $n", "vis" to "normal", "by" to "gemini:4")
    private fun rowOf(moves: List<Map<String, Any>>, deadlines: List<Map<String, Any>> = emptyList()): Map<String, JsonElement> =
        mapOf("ready" to json(1), "name" to json("kb"), "timezone" to json("UTC"), "moves" to json(moves)) + if (deadlines.isEmpty()) emptyMap() else mapOf("deadlines" to json(deadlines))
    private fun hardDeadline(id: String, title: String, dueMs: Long, lead: Int = 3) = mapOf("id" to id, "title" to title, "due_ms" to dueMs, "hard" to true, "lead_days" to lead, "crit" to 0, "vis" to "normal")
    private val dayStart get() = platform.now - platform.now.mod(86_400_000L)

    /** 30/3.3 Wednesday's ten steps on one minute: one talk, one model run that sees them, three spoken in urgency order, seven offered. */
    @Test fun tenStepsDueOnOneMinuteAreOneTalkAndOneModelRun() = runBlocking<Unit> {
        val now = platform.now
        val moves = (1..10).map { step(it, now) }
        val chat = FakeChat(call("speak", "text" to "Three things for now: the first, the second and the third. Shall we start?"))
        val m = memory(chat, rowOf(moves))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w1", "m1"))
        assertIs<Outcome.Speak>(o)
        assertEquals(1, chat.models.size, "one model run for all ten")
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("Several things are due together" in system && "(at most 3)" in system, system)
        assertEquals(3, Regex("""\d\. remind about "Item""").findAll(system).count(), "three are spoken")
        assertTrue("Also waiting, only offered" in system && system.substringAfter("do not read it out): ").substringBefore(". ").count { it == ';' } == 6, "seven are only offered: " + system.substringAfter("Several things"))
        val ledger = m.settings.ledger()
        assertEquals(3, ledger.rows.count { it.channel == SpeakPolicy.Channel.VOICE }); assertEquals(7, ledger.rows.count { it.channel == SpeakPolicy.Channel.DIGEST })
        assertEquals(1, ledger.spent(dayStart), "one talk is one interruption")
        assertEquals(1, m.settings.wakeLog().spokenToday)
        assertTrue(m.nextWake.value?.reason != WakeReason.PLANNED, "all ten are dealt with: none is planned again")
    }

    /** 30/3.1 Only urgency earns a voice: of a hard deadline's step and a water reminder, only the first is raised, the other waits for the digest. */
    @Test fun byDefaultOnlyUrgencyEarnsAVoice() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "The milestone tests are due soon. Where are you with them?"))
        val m = memory(chat, rowOf(listOf(step(1, now, about = "w-hard"), step(2, now, about = "w-water")), listOf(hardDeadline("w-hard", "Milestone tests", now + 2 * 86_400_000L))))
        m.settings.voiceFromUrgency = SpeakPolicy.DEFAULT_VOICE_FROM
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-hard", "m1"))
        assertIs<Outcome.Speak>(o)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        val asked = system.substringBefore("THE USER (from the graph)")
        assertTrue("w-hard" in asked && "w-water" !in asked && "Item 2" !in asked, asked)
        val water = m.settings.ledger().rows.single { it.item == "w-water" }
        assertEquals(SpeakPolicy.Channel.DIGEST, water.channel, "kept for the digest, and dealt with")
        assertEquals(listOf(SpeakPolicy.Channel.DIGEST), m.settings.ledger().digest(dayStart).map { it.channel })
    }

    /** 30/3.1 A refused wake costs nothing: the gate says no before any model is asked. */
    @Test fun aWakeTheGateRefusesMakesNoModelRequest() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, rowOf(listOf(step(1, now, about = "w-water"))))
        m.settings.voiceFromUrgency = SpeakPolicy.DEFAULT_VOICE_FROM
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-water", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue("digest" in o.why, o.why)
        assertTrue(chat.models.isEmpty(), "not urgent: no model, no talk")
        // the budget: one interruption a day, already spent
        val spent = memory(chat, rowOf(listOf(step(1, now, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", now + 86_400_000L / 2))))
        spent.settings.speakBudget = 1; spent.settings.voiceFromUrgency = 2
        spent.settings.saveLedger(Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w-other", SpeakPolicy.Origin.STEP, 2, now - 3_600_000L, "Other"), now - 3_600_000L, now - 3_600_000L, SpeakPolicy.Channel.VOICE, Reaction.ANSWERED))))
        // a deadline due within half a day has urgency 3: it may use the two reserved raises, so the budget of one does not refuse it
        assertIs<Outcome.Speak>(spent.wake(WakePlan(now, WakeReason.PLANNED, "w-hard", "m1")))
    }

    /** 30/3.1 With the day's budget spent, a non-urgent-reserve item goes to the digest and no model is asked. */
    @Test fun whenTheBudgetIsSpentTheNextThingGoesToTheDigestAndNoModelIsAsked() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, rowOf(listOf(step(1, now, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", now + 2 * 86_400_000L))))
        m.settings.speakBudget = 1; m.settings.voiceFromUrgency = 2
        m.settings.saveLedger(Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w-other", SpeakPolicy.Origin.STEP, 2, now - 3_600_000L, "Other"), now - 3_600_000L, now - 3_600_000L, SpeakPolicy.Channel.VOICE, Reaction.ANSWERED))))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-hard", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue("budget of 1" in o.why, o.why)
        assertTrue(chat.models.isEmpty())
        assertEquals(SpeakPolicy.Channel.DIGEST, m.settings.ledger().rows.last().channel)
    }

    /** 30/3.2 An ignored talk sets the item's cooldown (1 h); an addressed answer ends it; "not now" costs two steps. */
    @Test fun theLedgerLearnsHowATalkWentAndTheBackOffFollows() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(call("speak", "text" to "Item 1 is due. Done?")), rowOf(listOf(step(1, now))))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w1", "m1"))
        assertEquals(Reaction.PENDING, m.settings.ledger().rows.single().reaction)
        m.talkEnded(userSpoke = false)
        assertEquals(now + 3_600_000L, m.settings.ledger().cooldownEnd("w1"), "ignored once: an hour")
        // the same item, a new step, ten minutes on: it waits for the hour, whatever cooldownSeconds is (0)
        val next = WakePlanner.next(now + 600_000L, ws(Intention("w1", "Item 1", now + 700_000L, moveId = "m9")), noLimits, WakeLog(lastWakeAt = now), 0, 0, clock, ledger = m.settings.ledger())!!
        assertEquals(now + 3_600_000L, next.at)
        m.settings.saveLedger(Ledger.EMPTY)
        val again = memory(FakeChat(call("speak", "text" to "Item 1 again.")), rowOf(listOf(step(1, now))))
        again.wake(WakePlan(now, WakeReason.PLANNED, "w1", "m1"))
        again.talkEnded(userSpoke = true)
        assertEquals(Reaction.ANSWERED, again.settings.ledger().rows.single().reaction); assertNull(again.settings.ledger().cooldownEnd("w1"))
        again.settings.saveLedger(Ledger.EMPTY)
        val declined = memory(FakeChat(call("speak", "text" to "Item 2.")), rowOf(listOf(step(2, now))))
        declined.wake(WakePlan(now, WakeReason.PLANNED, "w2", "m2"))
        declined.talkEnded(userSpoke = false, declined = true)
        assertEquals(Reaction.DECLINED, declined.settings.ledger().rows.single().reaction)
        assertEquals(now + 2 * 3_600_000L, declined.settings.ledger().cooldownEnd("w2"), "not now: two hours")
    }

    /** 30/3.2 The wake's situation lists what was already raised today. */
    @Test fun theSituationListsWhatWasAlreadyRaisedToday() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("speak", "text" to "Item 2 is due."))
        val m = memory(chat, rowOf(listOf(step(2, now))))
        m.settings.saveLedger(Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w1", SpeakPolicy.Origin.STEP, 2, now - 7_200_000L, "Call the bank"), now - 3_600_000L, now - 3_600_000L, SpeakPolicy.Channel.VOICE, Reaction.ANSWERED))))
        m.wake(WakePlan(now, WakeReason.PLANNED, "w2", "m2"))
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("Already raised today, so do not raise it again: \"Call the bank\"" in system && "answered" in system, system)
    }

    /** 30/3.4 A regular look that found nothing asks no model again while nothing has changed; a new part of the day is a change. */
    @Test fun aRegularLookAtAnUnchangedStateAsksNoModel() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat(call("stay_quiet", "reason" to "all on track"), call("stay_quiet", "reason" to "all on track"))
        // 40/6.3 the deadline has a step planned (a next nudge): the sentinel has nothing to warn about, so the state is the one the model looks at
        val m = memory(chat, rowOf(emptyList(), listOf(hardDeadline("w-hard", "Milestone tests", now + 2 * 86_400_000L) + ("nudge_ms" to now + 5 * 86_400_000L))))
        m.settings.voiceFromUrgency = SpeakPolicy.DEFAULT_VOICE_FROM
        assertEquals(Outcome.Silent("all on track"), m.wake(WakePlan(now, WakeReason.FLOOR)))
        assertEquals(1, chat.models.size)
        platform.now = now + 3_600_000L // an hour later, the same part of the day
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o); assertTrue("nothing changed since" in o.why, o.why)
        assertEquals(1, chat.models.size, "no request")
        platform.now = now + 9 * 3_600_000L // 19:00: a new part of the day
        assertEquals(Outcome.Silent("all on track"), m.wake(WakePlan(platform.now, WakeReason.FLOOR)))
        assertEquals(2, chat.models.size)
    }

    /** 30/3.4 A regular look with nothing urgent in the working set reads it and asks no model. */
    @Test fun aLookWithNothingUrgentAsksNoModelAtAll() = runBlocking<Unit> {
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, rowOf(emptyList()))
        m.settings.voiceFromUrgency = SpeakPolicy.DEFAULT_VOICE_FROM
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o); assertTrue(chat.models.isEmpty(), "the working set is read, no model is asked")
    }

    /** 30/3.4 No look around runs in the night window, whatever the quiet hours say. */
    @Test fun noLookAroundInTheNightWindow() = runBlocking<Unit> {
        val day = platform.now
        platform.now = 1_000_000_000_000L // 01:46 UTC
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, rowOf(emptyList(), listOf(hardDeadline("w-hard", "Milestone", platform.now + 86_400_000L))))
        m.settings.voiceFromUrgency = 0
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o); assertTrue(chat.models.isEmpty(), "no model at night")
        platform.now = day
    }

    /** 30/3.2 The exact timer writes a ledger row (the person's own: never counted in the budget, and it marks the minute as dealt with). */
    @Test fun anExactTimerWritesALedgerRow() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(), rowOf(emptyList()))
        assertNotNull(jarvis.agent.timedReminders.onSaid, "the memory listens to the timers")
        m.recordTimerSaid("w-form", "Submit the form", now, "r1")
        val row = m.settings.ledger().rows.single()
        assertEquals(SpeakPolicy.Origin.TIMER, row.origin); assertEquals(ReminderIdentity.key("w-form", now).toString(), row.key)
        assertEquals(0, m.settings.ledger().spent(dayStart))
        // a timer with no item has its own id
        m.recordTimerSaid(null, "stretch", now, "r2")
        assertEquals("timer:r2", m.settings.ledger().rows.last().item)
    }

    /** 30/3.1 A notice that is not a talk asks the gate: one "changes ready" an hour, the rest kept for the digest. */
    @Test fun aNoticeAsksTheGateAndTheSecondInAnHourIsKept() = runBlocking<Unit> {
        val m = memory(FakeChat(), rowOf(emptyList()))
        assertIs<SpeakPolicy.Decision.Notify>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "changes-ready", "2 changes"))
        assertIs<SpeakPolicy.Decision.Digest>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "changes-ready", "3 changes"))
        assertEquals(listOf(SpeakPolicy.Channel.NOTIFY, SpeakPolicy.Channel.DIGEST), m.settings.ledger().rows.map { it.channel })
        assertEquals(1, m.settings.ledger().spent(dayStart))
        // what the person's own hand-off causes is always admitted
        assertIs<SpeakPolicy.Decision.Notify>(m.admit(SpeakPolicy.Origin.OPEN_GEMINI))
        assertIs<SpeakPolicy.Decision.Notify>(m.admit(SpeakPolicy.Origin.OPEN_GEMINI))
        m.settings.quietUntil = platform.now + 3_600_000L
        assertIs<SpeakPolicy.Decision.Digest>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "other-notice", "x"), "the person's quiet holds a notice too")
        m.settings.quietUntil = 0L
    }

    /** 30/3.1 A talk the phone cannot speak is a quiet notification chosen at the gate, and goes the way an undelivered talk goes. */
    @Test fun whenThePhoneCannotSpeakTheGateChoosesANotification() = runBlocking<Unit> {
        val now = platform.now
        val host = Host(Senses(canSpeak = false, whyNot = "the phone is locked"))
        val m = memory(FakeChat(call("speak", "text" to "Item 1 is due.")), rowOf(listOf(step(1, now))), host)
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w1", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue("raised quietly" in o.why, o.why)
        assertEquals(listOf("Item 1 is due."), host.offered)
        assertEquals(SpeakPolicy.Channel.NOTIFY, m.settings.ledger().rows.single().channel)
        assertEquals(0, m.settings.wakeLog().spokenToday, "a notification is not a talk")
    }

    // ---- 30/5.1 the morning is an event

    /** 30/5.1 + 42/1.1 The first unlock in the morning band schedules MORNING with a pending debounce without burning morningDay before delivery. */
    @Test fun theFirstUnlockOfTheDayIsTheMorningAndASecondIsNot() = runBlocking<Unit> {
        val m = memory(FakeChat(), rowOf(emptyList()))
        jarvis.active.quietHours = true
        val day = platform.now
        platform.now = at("03:00", clock.localDate(day))
        assertFalse(m.onUnlocked(), "an unlock in the quiet window is not the morning")
        assertEquals("", m.settings.morningDay, "and it does not use the day up")
        platform.now = day
        assertTrue(m.onUnlocked()); assertEquals(WakeReason.MORNING, m.nextWake.value?.reason)
        assertEquals("", m.settings.morningDay, "42/1.1 onUnlocked must NOT burn morningDay before delivery")
        assertTrue(m.settings.morningPendingUntil > day)
        assertFalse(m.onUnlocked(), "a duplicate unlock while pending is debounced")
        // Once pending expires without delivery, another unlock can try again; once delivered, the rest of the day is done.
        platform.now = day + Memory.MORNING_PENDING_MS + 1_000L
        assertTrue(m.onUnlocked(), "pending expired without delivery: unlock may retry")
        m.markMorningDelivered()
        assertEquals(clock.localDate(day), m.settings.morningDay)
        assertFalse(m.onUnlocked(), "after delivery a second unlock the same day gets no second brief")
        platform.now = day + 86_400_000L
        assertTrue(m.onUnlocked(), "the next day it works again")
        platform.now = day; jarvis.active.quietHours = false
    }

    /** 30/5.1 + 42/1.2 A passed hard deadline is asked once in the morning brief; after delivery today is quiet, and tomorrow delivers an unplanned morning without repeating the deadline. */
    @Test fun theMorningBriefAsksAboutAPassedDeadlineOnceAndStillDeliversUnplannedMorning() = runBlocking<Unit> {
        val now = platform.now
        val passedDue = now - 3_600_000L
        val chat = FakeChat(
            call("speak", "text" to "The milestone deadline passed. Did it get done?"),
            call("speak", "text" to "Good morning. What 1–3 things matter today?"),
        )
        val m = memory(chat, rowOf(emptyList(), listOf(hardDeadline("w-hard", "Milestone", passedDue))))
        val o = m.wake(WakePlan(now, WakeReason.MORNING))
        assertIs<Outcome.Speak>(o)
        assertEquals(Memory.WAKE_SOURCE, o.source)
        assertEquals(Memory.MORNING_TAG, o.tag)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("morning brief" in system && "never heard how it went" in system && "w-hard" in system, system)
        assertEquals(setOf("w-hard"), m.settings.overdueAsked())
        // Once delivered, a duplicate MORNING wake the same day stays silent without calling a model
        m.markMorningDelivered()
        val sameDay = m.wake(WakePlan(now + 60_000L, WakeReason.MORNING))
        assertIs<Outcome.Silent>(sameDay)
        assertEquals(1, chat.models.size, "no second model run on the same day after delivery")
        // Next day: w-hard is not repeated, and unplanned morning still delivers
        val day = platform.now
        platform.now = day + 86_400_000L
        val o2 = m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertIs<Outcome.Speak>(o2)
        val sys2 = (chat.seen.last().first() as ChatMessage.System).text
        assertTrue("never heard how it went" !in sys2 && "Nothing is scheduled for today yet" in sys2, sys2)
        platform.now = day
    }

    /** 42/1.1 Before 10:30 when locked, MORNING waits quietly without burning morningDay; at 10:30 fallback it notifies and marks morningDay. */
    @Test fun lockedMorningWaitsUntilFallbackThenNotifiesAndMarksDelivered() = runBlocking<Unit> {
        val saved = platform.now
        val date = clock.localDate(saved)
        platform.now = at("08:00", date)
        val host = Host(Senses(canSpeak = true, inUse = false))
        val m = memory(FakeChat(call("speak", "text" to "Good morning.")), rowOf(emptyList()), host)
        val early = m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertIs<Outcome.Silent>(early)
        assertTrue("waiting for unlock" in early.why, early.why)
        assertEquals("", m.settings.morningDay, "locked wait must not burn morningDay")
        assertEquals(at("08:20", date), m.nextWake.value?.at, "next window check scheduled +20 min")

        platform.now = at("10:30", date)
        val fallback = m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertIs<Outcome.Silent>(fallback)
        assertTrue("raised quietly" in fallback.why, fallback.why)
        assertTrue(host.offered.isNotEmpty(), "10:30 fallback posts notification")
        assertEquals(date, m.settings.morningDay, "notification delivery marks morningDay")
        platform.now = saved
    }

    /** 42/1.1 + 42/1.2 Two-stage morningDay delivery through Agent.onProactiveDelivered, plus offline/429 deterministic MorningBrief fallback with WOOP hurdles. */
    @Test fun morningDeliversDeterministicallyOfflineAndOnQuotaAndMarksDayOnlyOnDelivery() = runBlocking<Unit> {
        val saved = platform.now
        val date = clock.localDate(saved)
        platform.now = at("08:30", date)
        val row = rowOf(emptyList()) + mapOf(
            "routines" to json(listOf(mapOf("id" to "r-gym", "title" to "Morning workout", "essential" to true, "today" to false, "win_start" to 7 * 60, "win_end" to 10 * 60, "vis" to "normal", "days" to listOf(1, 2, 3, 4, 5, 6, 7)))),
            "hurdles" to json(listOf(mapOf("id" to "h1", "hurdle" to "Snooze trap", "want" to "Morning workout", "want_id" to "r-gym", "ways" to listOf("Shoes by bed"), "vis" to "normal"))),
        )
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val m = memory(FakeChat(), row, host)
        // Simulate 429 quota pause + cooldown active: SpeakPolicy exempts RHYTHM and fallbackText speaks deterministically!
        m.settings.geminiQuotaUntil = platform.now + 3_600_000L
        m.settings.saveWakeLog(WakeLog(day = date, lastSpokeAt = platform.now - 60_000L))
        jarvis.active.cooldownSeconds = 3_600
        // Test real Agent.deliver -> onProactiveDelivered end-to-end without Dispatchers.Main
        val testAgent = com.kbhatiya999.jarvis.core.agent.Agent(jarvis.platform, CoroutineScope(Dispatchers.Unconfined))
        testAgent.clock = jarvis.agent.clock
        testAgent.register(WakeFeature(m))
        testAgent.onProactiveDelivered = jarvis.agent.onProactiveDelivered
        testAgent.onProactiveUndelivered = jarvis.agent.onProactiveUndelivered
        val spoken = mutableListOf<Outcome.Speak>()
        testAgent.output = com.kbhatiya999.jarvis.core.agent.Output { o -> spoken += o; true }
        testAgent.schedule(WakeFeature.TIMER, platform.now, WakePlan(platform.now, WakeReason.MORNING).payload())
        testAgent.onAlarm(WakeFeature.TIMER)
        jarvis.active.cooldownSeconds = 0

        assertEquals(1, spoken.size, "429 quota pause still delivers Morning Check-in deterministically")
        assertEquals(Memory.MORNING_TAG, spoken.single().tag)
        assertTrue("Morning workout" in spoken.single().fallbackText && "Shoes by bed" in spoken.single().fallbackText, spoken.single().fallbackText)
        assertEquals(date, m.settings.morningDay, "Agent.onProactiveDelivered marked morningDay")

        // CANNOT_WAIT undelivered must NOT burn morningDay until RETRY actually delivers
        m.settings.morningDay = ""
        m.settings.saveWakeLog(WakeLog())
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        try {
            val deferred = m.wake(WakePlan(platform.now, WakeReason.MORNING))
            assertIs<Outcome.Speak>(deferred)
            jarvis.agent.onProactiveUndelivered!!.invoke(deferred)
            assertEquals("", m.settings.morningDay, "CANNOT_WAIT does not burn morningDay before delivery")
            assertEquals(Memory.MORNING_TAG, m.settings.wakeLog().pendingTalkTag)
            platform.now = m.settings.wakeLog().retryAt
            val retried = m.wake(WakePlan(platform.now, WakeReason.RETRY))
            assertIs<Outcome.Speak>(retried)
            assertEquals(Memory.MORNING_TAG, retried.tag)
            jarvis.agent.onProactiveDelivered!!.invoke(retried)
            assertEquals(date, m.settings.morningDay, "RETRY delivery marks morningDay")
        } finally {
            jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
            platform.now = saved
        }
    }

    /** 30/5.2 A Home routine's "Hey Jarvis" opens with the brief the first time a day, marks what it mentions answered, and a second one opens with nothing. */
    @Test fun aHomeRoutineOpensWithTheBriefOnceAndMarksWhatItSaidAnswered() = runBlocking<Unit> {
        val now = platform.now
        val m = memory(FakeChat(), rowOf(listOf(step(1, now, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", now + 86_400_000L / 2))))
        m.settings.saveLedger(Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w-prev", SpeakPolicy.Origin.STEP, 1, now, "Previous"), now - 600_000L, now - 600_000L, SpeakPolicy.Channel.VOICE, Reaction.PENDING))))
        m.refreshWorkingSet()
        val open = m.routineOpening()
        assertNotNull(open); assertTrue("morning brief" in open.instructions && "w-hard" in open.instructions, open.instructions)
        val ledger = m.settings.ledger()
        assertEquals(Reaction.ANSWERED, ledger.rows.first { it.item == "w-prev" }.reaction, "what Jarvis had just raised counts as answered")
        assertTrue(ledger.rows.any { it.item == "w-hard" && it.origin == SpeakPolicy.Origin.ACTED && it.reaction == Reaction.ANSWERED })
        assertNull(m.routineOpening(), "the second routine wake of the day has no brief")
        assertEquals(clock.localDate(now), m.settings.morningDay)
    }

    /** 30/4.1 While asleep a wake costs nothing and the item is kept for the morning; in a meeting it is a quiet notification, never a voice. */
    @Test fun asleepKeepsItForTheMorningAndInAMeetingItIsQuiet() = runBlocking<Unit> {
        val now = platform.now
        val asleepChat = FakeChat(call("speak", "text" to "never"))
        val asleep = memory(asleepChat, rowOf(listOf(step(1, now, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", now + 86_400_000L / 2))), Host(Senses(canSpeak = true, headphones = true, asleep = true)))
        val o = asleep.wake(WakePlan(now, WakeReason.PLANNED, "w-hard", "m1"))
        assertIs<Outcome.Silent>(o); assertTrue(asleepChat.models.isEmpty(), "no model while asleep")
        assertEquals(SpeakPolicy.Channel.DIGEST, asleep.settings.ledger().rows.last().channel)
        val host = Host(Senses(canSpeak = true, headphones = true, calendarOn = true, inMeeting = true))
        val meeting = memory(FakeChat(call("speak", "text" to "Milestone is due.")), rowOf(listOf(step(1, now, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", now + 86_400_000L / 2))), host)
        val o2 = meeting.wake(WakePlan(now, WakeReason.PLANNED, "w-hard", "m1"))
        assertIs<Outcome.Silent>(o2)
        assertTrue(host.offered.isNotEmpty() && meeting.settings.ledger().rows.last().channel == SpeakPolicy.Channel.NOTIFY, "a quiet note: " + o2.why)
        assertEquals(0, meeting.settings.wakeLog().spokenToday)
    }

    /** 30/4.3 The sort time posts the daily notice even with the evening wrap off. */
    @Test fun theSortTimePostsTheDailyNoticeEvenWithTheEveningWrapOff() = runBlocking<Unit> {
        val now = platform.now
        val chat = FakeChat()
        val m = memory(chat, rowOf(emptyList()))
        jarvis.active.eveningLookBack = false
        m.settings.changesReadyNotice = true
        m.settings.addChangesReady(ChangesReady.Ready("t1", 3, 0, now - 3_600_000L))
        val o = m.wake(WakePlan(now, WakeReason.EVENING))
        assertIs<Outcome.Silent>(o); assertTrue(chat.models.isEmpty())
        assertEquals(SpeakPolicy.Origin.DAILY_NOTICE, m.settings.ledger().rows.last().origin)
        assertFalse(m.dailyNotice(), "at most one a day")
        jarvis.active.eveningLookBack = true
    }

    /** 57/1.2 + 57/1.3 Focus loss during opening WAKE_SOURCE speech routes through undelivered/offerTalk without IGNORED strike or burned WakeLog/RAISED_NOW, contrasting with normal ignored talkEnded(). */
    @Test fun focusLossDuringOpeningWakeSpeechFallsBackWithoutBurningOrIgnoredStrike() = runBlocking<Unit> {
        val saved = platform.now
        val now = at("10:00", clock.localDate(saved))
        val prevSpoke = now - 3_600_000L
        platform.now = now
        platform.files.remove(PhoneChangeLog.FILE)
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val chat = FakeChat(call("speak", "text" to "Submit the form is due at five."))
        val m = memory(chat, wsRow(now), host)
        m.changes.clear()
        m.settings.clearTalkAbout()
        ModelCatalog.listed().forEach { m.settings.clearModelStats(it.ref) }
        m.settings.holdProvider(dev.freellm.Provider.GEMINI, 0L)
        m.settings.clearFreeLimit()
        m.settings.activeKey(dev.freellm.Provider.GEMINI)?.let {
            m.settings.wakeKey(dev.freellm.Provider.GEMINI, it.id)
            m.settings.noteKeyHealth(dev.freellm.Provider.GEMINI, it.id, true, "ok")
        }
        jarvis.active.enabled = true
        jarvis.active.cooldownSeconds = 0
        m.settings.inboxWall = true
        m.settings.saveWakeLog(WakeLog(day = clock.localDate(now), lastSpokeAt = prevSpoke))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1"))
        assertTrue(o is Outcome.Speak, "expected Speak, got $o")
        assertEquals(1, m.settings.wakeLog().spokenToday)
        assertEquals(now, m.settings.wakeLog().lastSpokeAt)
        assertTrue(m.changes.all().any { it.kind == ChangeKind.RAISED && it.values[PhoneChange.ANSWER] == PhoneChange.RAISED_NOW })

        // Audio focus interruption before user addressed the opening talk: offerTalk + retryAt, zero IGNORED penalty, unburned lastSpokeAt/RAISED_NOW/talkAbout.
        m.talkInterrupted(o)
        val afterInterrupt = m.settings.wakeLog()
        assertEquals(listOf("Submit the form is due at five."), host.offered)
        assertEquals(0, afterInterrupt.ignoredInARow)
        assertEquals(0, afterInterrupt.spokenToday)
        assertEquals(prevSpoke, afterInterrupt.lastSpokeAt)
        assertTrue(afterInterrupt.retryAt > now)
        val notifyRow = m.settings.ledger().rows.single()
        assertEquals(SpeakPolicy.Channel.NOTIFY, notifyRow.channel)
        assertEquals(Reaction.PENDING, notifyRow.reaction)
        assertFalse(m.changes.all().any { it.kind == ChangeKind.RAISED })
        assertTrue(m.settings.talkAbout().none { it.first == "w-form" && it.second == now })

        // Contrast: a normal unanswered wake talk DOES record IGNORED, increments ignoredInARow, and schedules no retryAt.
        val t2 = now + 60_000L
        platform.now = t2
        val m2 = memory(FakeChat(call("speak", "text" to "Submit the form is due at five.")), wsRow(t2), Host())
        val o2 = m2.wake(WakePlan(t2, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Speak>(o2)
        m2.talkEnded(userSpoke = false)
        assertEquals(1, m2.settings.wakeLog().ignoredInARow)
        assertEquals(0L, m2.settings.wakeLog().retryAt)
        assertEquals(1, m2.settings.ledger().strikes("w-form"))
        platform.now = saved
    }

    /** 57/1.2 + 57/1.3 Interrupted MORNING and BAND_END wakes under CANNOT_WAIT revert prematurely burned morningDay and bandEndKey until RETRY delivers. */
    @Test fun focusLossDuringMorningAndBandEndWithCannotWaitRevertsDeliveredKeys() = runBlocking<Unit> {
        val saved = platform.now
        val date = clock.localDate(saved)
        platform.now = at("08:30", date)
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val m = memory(FakeChat(call("speak", "text" to "Good morning.")), rowOf(emptyList()), host)
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        try {
            val morning = m.wake(WakePlan(platform.now, WakeReason.MORNING))
            assertIs<Outcome.Speak>(morning)
            jarvis.agent.onProactiveDelivered!!.invoke(morning)
            assertEquals(date, m.settings.morningDay)

            m.talkInterrupted(morning)
            assertEquals("", m.settings.morningDay, "CANNOT_WAIT interruption reverts morningDay")
            assertEquals(0, m.settings.wakeLog().spokenToday)
            assertEquals(0, m.settings.wakeLog().ignoredInARow)
            assertTrue(m.settings.wakeLog().retryAt > platform.now)
            assertTrue(host.offered.isEmpty())

            // Band-End check-in interrupted before delivery also reverts bandEndKey under CANNOT_WAIT.
            val start = clock.parseLocal("${date}T00:00")!!
            platform.now = start + 12 * 3_600_000L + 10 * 60_000L
            val bandRow = rowOf(emptyList()) + mapOf(
                "routines" to json(listOf(mapOf("id" to "r-am", "title" to "Walk", "essential" to true, "today" to true, "win_start" to 7 * 60, "win_end" to 12 * 60, "vis" to "normal", "days" to listOf(1, 2, 3, 4, 5, 6, 7)))),
            )
            val mBand = memory(FakeChat(call("speak", "text" to "Morning is wrapping up.")), bandRow, host)
            val band = mBand.wake(WakePlan(platform.now, WakeReason.BAND_END, aboutId = "morning"))
            assertTrue(band is Outcome.Speak, "expected Speak for BAND_END, got $band")
            jarvis.agent.onProactiveDelivered!!.invoke(band)
            assertEquals("$date:morning", mBand.settings.bandEndKey)

            mBand.talkInterrupted(band)
            assertEquals("", mBand.settings.bandEndKey, "CANNOT_WAIT interruption reverts bandEndKey")
            assertEquals(0, mBand.settings.wakeLog().ignoredInARow)
            assertEquals(0, mBand.settings.ledger().strikes("r-am"))
        } finally {
            jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
            platform.now = saved
        }
    }

    /** 57/1.2 + 57/1.3 Interrupted TimedReminders opening speech reverts Status.SAID and Origin.TIMER row, and posts offerTalk or schedules retry. */
    @Test fun timedReminderInterruptedByFocusRevertsSaidAndFallsBack() = runBlocking<Unit> {
        val saved = platform.now
        val now = at("15:00", clock.localDate(saved))
        platform.now = now
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val m = memory(FakeChat(), rowOf(emptyList()), host)
        val dueAt = now + 60_000L
        val res = jarvis.agent.timedReminders.add("Call the dentist", clock.localDate(dueAt) + "T15:01")
        val reminder = assertIs<com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Ok>(res).reminder
        platform.now = dueAt
        val timerKey = "reminder:${reminder.id}@$dueAt"
        val spokenOutcome = jarvis.agent.timedReminders.handle(
            com.kbhatiya999.jarvis.core.agent.Trigger.Timer(timerKey, "reminder:${reminder.id}", "", dueAt),
        )
        assertIs<Outcome.Speak>(spokenOutcome)
        assertEquals(com.kbhatiya999.jarvis.core.agent.TimedReminders.Status.SAID, jarvis.agent.timedReminders.items.value.first { it.id == reminder.id }.status)
        assertTrue(m.settings.ledger().rows.any { it.origin == SpeakPolicy.Origin.TIMER && it.item == "timer:${reminder.id}" })

        // CANNOT_NOTIFY: reverts Status.SAID -> PENDING, removes Origin.TIMER row, and posts offerTalk notification.
        m.talkInterrupted(spokenOutcome)
        assertEquals(com.kbhatiya999.jarvis.core.agent.TimedReminders.Status.PENDING, jarvis.agent.timedReminders.items.value.first { it.id == reminder.id }.status)
        assertFalse(m.settings.ledger().rows.any { it.origin == SpeakPolicy.Origin.TIMER && it.item == "timer:${reminder.id}" })
        assertEquals(listOf("Call the dentist"), host.offered)

        // CANNOT_WAIT: reverts Status.SAID -> PENDING and schedules a retry alarm without notifying.
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        try {
            val host2 = Host()
            m.proactiveHost = host2
            val again = jarvis.agent.timedReminders.handle(
                com.kbhatiya999.jarvis.core.agent.Trigger.Timer("$timerKey:retry", "reminder:${reminder.id}", "", dueAt),
            )
            assertIs<Outcome.Speak>(again)
            m.talkInterrupted(again)
            assertEquals(com.kbhatiya999.jarvis.core.agent.TimedReminders.Status.PENDING, jarvis.agent.timedReminders.items.value.first { it.id == reminder.id }.status)
            assertTrue(host2.offered.isEmpty())
            assertTrue(jarvis.agent.pending().any { it.id == "reminder:${reminder.id}" && it.at > dueAt })
        } finally {
            jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_NOTIFY
            jarvis.agent.timedReminders.cancel("Call the dentist")
            platform.now = saved
        }
    }

    // ---- 76/5.12 characterization of `wakeNow` before it moves out of Memory.kt: the quiet branches no other test names, pinned as they are today

    @Test fun everyWakeIsCountedAndTheSilentOnesToo() = runBlocking<Unit> {
        val today = jarvis.agent.clock.localDate(platform.now)
        val m = memory(FakeChat(call("stay_quiet", "reason" to "all on track"), call("speak", "text" to "Ready for the form?")), wsRow(platform.now + 9_000_000))
        m.settings.addWakeTally(today, Weekly.Tally(0, 0)) // starts at zero whatever an earlier test left
        val before = m.settings.wakeTally()[today] ?: Weekly.Tally(0, 0)
        assertIs<Outcome.Silent>(m.wake(WakePlan(platform.now, WakeReason.FLOOR)))
        val afterSilent = m.settings.wakeTally().getValue(today)
        assertEquals(before.woke + 1, afterSilent.woke); assertEquals(before.silent + 1, afterSilent.silent)
        m.wake(WakePlan(platform.now + 600_000, WakeReason.FLOOR))
        val afterSecond = m.settings.wakeTally().getValue(today)
        assertEquals(afterSilent.woke + 1, afterSecond.woke, "a wake is counted whatever it did")
    }

    @Test fun theMorningLookIsNotRunTwiceInADay() = runBlocking<Unit> {
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(platform.now + 9_000_000))
        m.settings.morningDay = jarvis.agent.clock.localDate(platform.now)
        val o = m.wake(WakePlan(platform.now, WakeReason.MORNING))
        assertEquals(Outcome.Silent("morning check-in already delivered today"), o)
        assertTrue(chat.models.isEmpty(), "no model call for a morning that was already delivered")
    }

    @Test fun aRegularLookDoesNotRunInTheNightWindow() = runBlocking<Unit> {
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(platform.now + 9_000_000))
        platform.now = 1_000_000_000_000 // 01:46 UTC: the night window
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o)
        assertTrue(chat.models.isEmpty(), "no model call at night: ${o.why}")
    }

    @Test fun aWakeWhereNoModelAnswersIsSilentAndSaysSo() = runBlocking<Unit> {
        val m = memory(FakeChat(), wsRow(platform.now + 9_000_000)) // the script is empty: every model call fails
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o)
        assertEquals("no model could think it through now", o.why)
        assertEquals(0, m.settings.wakeLog().spokenToday)
    }

    @Test fun aModelThatAnswersInPlainWordsWithoutAToolIsSpokenAsItIs() = runBlocking<Unit> {
        val m = memory(FakeChat("I looked around, nothing to add."), wsRow(platform.now + 9_000_000))
        val o = m.wake(WakePlan(platform.now, WakeReason.FLOOR))
        assertIs<Outcome.Speak>(o)
        assertTrue("nothing to add" in o.prompt, o.prompt)
        assertEquals(1, m.settings.wakeLog().spokenToday)
    }

    @Test fun aBandEndLookWithNothingOpenIsSilentWithoutAModel() = runBlocking<Unit> {
        val chat = FakeChat(call("speak", "text" to "never"))
        val m = memory(chat, wsRow(platform.now + 9_000_000))
        val o = m.wake(WakePlan(platform.now, WakeReason.BAND_END))
        assertIs<Outcome.Silent>(o)
        assertTrue(chat.models.isEmpty(), "no model call when the band has nothing open: ${o.why}")
    }
}
