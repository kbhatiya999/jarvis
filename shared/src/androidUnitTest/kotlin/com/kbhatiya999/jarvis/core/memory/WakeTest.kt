package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Output
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.agent.Trigger
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import dev.freellm.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core wake scheduling, quiet hours, SpeakPolicy gating, privacy, focus-loss recovery, and morning fallback (wall ON). */
class WakeTest {
    private val clock = UtcClock { 0 }
    private fun at(hhmm: String, day: String = "2027-01-15") = clock.parseLocal("${day}T$hhmm")!!
    private val rules = WakeRules(enabled = true, quietHours = true, minGapMs = 20 * 60_000L, dailyCap = 8)
    private val noLimits = WakeRules(enabled = true, quietHours = false)
    private fun ws(vararg i: Intention) = WorkingSetReader.fromRow(mapOf("ready" to json(1)), at("09:00"), "c", "UTC").copy(intentions = i.toList())

    private fun mustStayQuiet(now: Long, r: WakeRules, log: WakeLog, quietUntil: Long, quotaUntil: Long): String? = SpeakPolicy.hold(
        SpeakPolicy.Limits(
            enabled = r.enabled, quietUntilMs = quietUntil, quietHoursNow = r.isQuiet(clock.hour(now)), dailyCap = r.dailyCap,
            spokenToday = if (log.day == clock.localDate(now)) log.spokenToday else 0,
            gapMs = WakePlanner.gap(r, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow, quotaUntilMs = quotaUntil,
        ),
        now, SpeakPolicy.Kind.ITEM, clock::describe,
    )

    // ---- planner & SpeakPolicy pure rules

    @Test fun plannerRespectsOffSoonestOverdueAndQuietRanges() {
        assertNull(WakePlanner.next(at("10:00"), ws(), rules.copy(enabled = false), WakeLog(), 0, 0, clock))

        val now = at("10:00")
        val plan = WakePlanner.next(now, ws(Intention("w-b", "B", at("11:30")), Intention("w-a", "A", at("10:45"))), rules, WakeLog(), 0, 0, clock)!!
        assertEquals(WakeReason.PLANNED, plan.reason); assertEquals("w-a", plan.aboutId); assertEquals(at("10:45"), plan.at)
        val overdue = WakePlanner.next(now, ws(Intention("w-late", "Late", at("09:20"))), rules, WakeLog(), 0, 0, clock)!!
        assertEquals("w-late", overdue.aboutId); assertEquals(now + 30_000, overdue.at)

        val night = WakePlanner.next(at("22:30"), ws(Intention("w", "Pay", at("23:30"))), rules, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(at("07:00", "2027-01-16"), night.at)
        assertEquals(WakeReason.PLANNED, night.reason)

        val two = rules.copy(quietRanges = listOf(HourRange(23, 7), HourRange(13, 15)))
        assertEquals(at("15:00"), WakePlanner.next(at("12:30"), ws(Intention("w", "Call", at("13:30"))), two, WakeLog(lastWakeAt = at("12:00")), 0, 0, clock)!!.at)
        val all = rules.copy(quietRanges = listOf(HourRange(0, 12), HourRange(12, 0)))
        assertEquals(at("08:00"), WakePlanner.firstAwake(at("08:00"), all, clock))
    }

    @Test fun quietUntilLoopGuardAndDailyCapAreEnforced() {
        val now = at("10:00")
        val near = WakePlanner.next(now, ws(Intention("w", "A", now + 60_000)), rules, WakeLog(lastWakeAt = now - 2 * 60_000), 0, 0, clock)!!
        assertEquals(now - 2 * 60_000 + WakePlanner.WAKE_LOOP_GUARD_MS, near.at)
        val quiet = WakePlanner.next(now, ws(Intention("w", "A", now + 60_000)), rules, WakeLog(), quietUntil = at("15:00"), quotaUntil = 0, clock = clock)!!
        assertEquals(at("15:00"), quiet.at)
        val capped = WakePlanner.next(at("16:00"), ws(Intention("w", "A", at("17:00"))), rules, WakeLog(day = "2027-01-15", spokenToday = rules.dailyCap), 0, 0, clock)!!
        assertEquals(at("07:00", "2027-01-16"), capped.at)
    }

    @Test fun holdEnforcesQuietGapCapAndIgnoredBackOff() {
        val now = at("12:00")
        assertNull(mustStayQuiet(now, rules, WakeLog(), 0, 0))
        assertEquals("quiet hours", mustStayQuiet(at("02:00"), rules, WakeLog(), 0, 0))
        assertTrue(mustStayQuiet(now, rules, WakeLog(), at("13:00"), 0)!!.startsWith("you asked for quiet"))
        assertTrue("done" in mustStayQuiet(now, rules, WakeLog(day = "2027-01-15", spokenToday = 8), 0, 0)!!)
        assertTrue("spoke up" in mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 10 * 60_000), 0, 0)!!)
        assertTrue("ignored" in mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 25 * 60_000, ignoredInARow = 2), 0, 0)!!)
        assertEquals(rules.minGapMs * 8, WakePlanner.gap(rules, WakeLog(ignoredInARow = 9)))
    }

    @Test fun anIgnoredItemBacksOffPerItemAndAnAnswerClearsIt() {
        val now = at("10:00")
        val step = Intention("w", "Pay", at("10:10"), moveId = "m2")
        fun row(due: Long, atMs: Long, r: Reaction) = Ledger.row(SpeakPolicy.Candidate("w", SpeakPolicy.Origin.STEP, 2, due, "w"), atMs, atMs, SpeakPolicy.Channel.VOICE, r)
        val first = Ledger.EMPTY.with(listOf(row(at("08:00"), at("09:30"), Reaction.IGNORED)))
        assertEquals(at("10:30"), WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:30")), 0, 0, clock, ledger = first)!!.at)
        val second = first.with(listOf(row(at("09:40"), at("09:50"), Reaction.IGNORED)))
        assertEquals(at("11:50"), WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:50")), 0, 0, clock, ledger = second)!!.at)
        val answered = first.settleLatest(Reaction.ANSWERED).let { Ledger(it.rows.map { r -> r.copy(reaction = Reaction.ANSWERED) }) }
        assertEquals(at("10:10"), WakePlanner.next(now, ws(step), noLimits, WakeLog(lastWakeAt = at("09:30")), 0, 0, clock, ledger = answered)!!.at)
    }

    @Test fun regularLookSkipsNightWindowEvenWhenQuietHoursOff() {
        val plan = WakePlanner.next(at("22:30"), ws(), noLimits, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(WakeReason.FLOOR, plan.reason); assertEquals(at("07:00", "2027-01-16"), plan.at)
        assertEquals(at("01:17"), WakePlanner.next(at("01:15"), ws(Intention("w", "Test", at("01:17"))), noLimits, WakeLog(lastWakeAt = at("00:00")), 0, 0, clock)!!.at)
    }

    // ---- wake execution behind the fixed inbox wall

    private class Host(val senses: Senses = Senses(canSpeak = true, headphones = true)) : ProactiveHost {
        val offered = mutableListOf<String>(); val shownTexts = mutableListOf<String>(); val answers = mutableListOf<String>(); val handOffs = mutableListOf<String>()
        override fun senses() = senses
        override fun snapshot() = SenseSnapshot()
        override fun offerTalk(text: String, shown: String) { offered += text; shownTexts += shown }
        override fun offerHandOff(prompt: String) { handOffs += prompt }
        override fun answer(text: String) { answers += text }
    }

    private fun wsRow(dueMs: Long, action: String = "check-in"): Map<String, JsonElement> = mapOf(
        "ready" to json(1), "name" to json("kb"), "timezone" to json("UTC"),
        "moves" to json(listOf(mapOf("move" to "m1", "action" to action, "reason" to "the form is due at five", "due_ms" to dueMs, "about_id" to "w-form", "about" to "Submit the form", "vis" to "normal", "by" to "gemini:4"))),
    )

    private fun privateRow(dueMs: Long) = wsRow(dueMs) + ("moves" to json(listOf(
        mapOf("move" to "m1", "action" to "check-in", "reason" to "the results", "due_ms" to dueMs, "about_id" to "w-health", "about" to "Doctor's results", "vis" to "private", "by" to "gemini:4"),
    )))

    private fun step(n: Int, due: Long, about: String = "w$n", action: String = "remind") =
        mapOf("move" to "m$n", "action" to action, "reason" to "step $n", "due_ms" to due, "about_id" to about, "about" to "Item $n", "vis" to "normal", "by" to "gemini:4")

    private fun rowOf(moves: List<Map<String, Any>>, deadlines: List<Map<String, Any>> = emptyList()): Map<String, JsonElement> =
        mapOf("ready" to json(1), "name" to json("kb"), "timezone" to json("UTC"), "moves" to json(moves)) +
            if (deadlines.isEmpty()) emptyMap() else mapOf("deadlines" to json(deadlines))

    private fun hardDeadline(id: String, title: String, dueMs: Long, lead: Int = 3) =
        mapOf("id" to id, "title" to title, "due_ms" to dueMs, "hard" to true, "lead_days" to lead, "crit" to 0, "vis" to "normal")

    private val defaultNow = 1_000_000_000_000L + 29_600_000L

    private fun env(
        chat: FakeChat,
        row: Map<String, JsonElement>,
        host: Host = Host(),
        planCheck: QueryResult? = null,
    ): Triple<Jarvis, FakePlatform, Memory> {
        val platform = FakePlatform(defaultNow)
        val jarvis = Jarvis.fresh(platform)
        val graph = FakeGraph { s, _, _ ->
            when {
                s == WorkingSetReader.QUERY -> qr(row.keys.toList(), row.values.toList())
                s == PlanCheck.QUERY -> planCheck ?: qr(emptyList())
                else -> qr(emptyList())
            }
        }
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.proactiveHost = host
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; proactive = true; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L; quietUntil = 0L
            saveWakeLog(WakeLog()); saveLedger(Ledger.EMPTY); saveIdleLook(null); morningDay = ""; morningPendingUntil = 0L; bandEndKey = ""; dailyNoticeDay = ""; clearChangesReady()
            voiceFromUrgency = 0; speakBudget = 0
            Reviews.Kind.entries.forEach { setReviewOff(it.wire, true) }
        }
        jarvis.active.quietHours = false
        jarvis.saveApiKey("gemini-test-key")
        return Triple(jarvis, platform, m)
    }

    @Test fun plannedTalkSpeaksWhenCurrentAndSkipsWhenMovedOrDone() = runBlocking {
        val chat = FakeChat(call("speak", "text" to "The form is due at five. Shall we start on it now?"))
        val (_, p1, m1) = env(chat, wsRow(defaultNow))
        val o = m1.wake(WakePlan(p1.now, WakeReason.PLANNED, "w-form", "m1"))
        assertIs<Outcome.Speak>(o)
        assertTrue(o.proactive && "Shall we start on it now?" in o.prompt)
        assertEquals(1, m1.settings.wakeLog().spokenToday)
        assertTrue("YOU WOKE ON YOUR OWN" in (chat.seen.single().first() as ChatMessage.System).text)

        val c2 = FakeChat(call("speak", "text" to "never"))
        val (_, p2, m2) = env(c2, wsRow(defaultNow + 5 * 3_600_000L))
        assertIs<Outcome.Silent>(m2.wake(WakePlan(p2.now, WakeReason.PLANNED, "w-form", "m1")))
        assertTrue(c2.models.isEmpty())

        val c3 = FakeChat(call("speak", "text" to "never"))
        val (_, p3, m3) = env(c3, wsRow(defaultNow), planCheck = qr(listOf("status", "archived", "pending", "nudge"), listOf("done", false, 1, true)))
        assertIs<Outcome.Silent>(m3.wake(WakePlan(p3.now, WakeReason.PLANNED, "w-form", "m1")))
        assertTrue(c3.models.isEmpty())
    }

    @Test fun inQuietHoursNoModelIsAsked() = runBlocking {
        val chat = FakeChat(call("speak", "text" to "never"))
        val (_, p, m) = env(chat, wsRow(defaultNow))
        m.settings.quietUntil = p.now + 3_600_000
        val o = m.wake(WakePlan(p.now, WakeReason.FLOOR))
        assertIs<Outcome.Silent>(o); assertTrue("quiet until" in o.why)
        assertTrue(chat.models.isEmpty())
    }

    @Test fun unansweredTalkRecordsRaisedAndBacksOffThenAnswerResets() = runBlocking {
        val (_, p, m) = env(FakeChat(call("speak", "text" to "Ready for the gym?")), wsRow(defaultNow))
        m.wake(WakePlan(p.now, WakeReason.PLANNED, "w-form", "m1"))
        m.talkEnded(userSpoke = false)
        assertEquals(1, m.settings.wakeLog().ignoredInARow)
        assertTrue(m.changes.all().any { it.kind == ChangeKind.RAISED })
        m.talkEnded(userSpoke = false)
        assertEquals(2, m.settings.wakeLog().ignoredInARow)
        m.talkEnded(userSpoke = true)
        assertEquals(0, m.settings.wakeLog().ignoredInARow)
    }

    @Test fun privateTalkRespectsHeadphonesAndPrivateAloudModes() = runBlocking {
        suspend fun run(mode: String, headphones: Boolean): Outcome.Speak {
            val (jarvis, p, m) = env(FakeChat(call("speak", "text" to "Your results are in.")), privateRow(defaultNow), Host(Senses(canSpeak = true, headphones = headphones)))
            jarvis.active.privateAloud = mode
            return m.wake(WakePlan(p.now, WakeReason.PLANNED, "w-health", "m1")) as Outcome.Speak
        }
        val off = run(ActiveMode.PRIVATE_HEADPHONES, false)
        assertFalse(off.voiceOk)
        assertEquals("Something private for you. Tap Talk to hear it.", off.notifyText)
        assertTrue(run(ActiveMode.PRIVATE_HEADPHONES, true).voiceOk)
        // T14 (145/5.1, BEHAVIOR_SPEC §3, ADR-028 #10): private talk is never spoken aloud without headphones.
        assertFalse(run(ActiveMode.PRIVATE_ALWAYS, false).voiceOk)
        assertTrue(run(ActiveMode.PRIVATE_ALWAYS, true).voiceOk)
        assertFalse(run(ActiveMode.PRIVATE_NEVER, true).voiceOk)
    }

    @Test fun stepReturnsToViewWhenWaitingGivesUp() = runBlocking<Unit> {
        val (jarvis, p, m) = env(FakeChat(call("speak", "text" to "Your form is due at five.")), wsRow(defaultNow))
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        fun inView() = m.currentWorkingSet()?.intentions.orEmpty().any { it.aboutId == "w-form" }
        val first = m.wake(WakePlan(p.now, WakeReason.PLANNED, "w-form", "m1")) as Outcome.Speak
        assertFalse(inView())
        m.settings.saveWakeLog(m.settings.wakeLog().copy(waitTries = 8))
        jarvis.agent.onProactiveUndelivered!!.invoke(first)
        assertTrue(inView())
    }

    @Test fun tenStepsDueTogetherBecomeOneTalkWithThreeSpokenAndSevenDigested() = runBlocking<Unit> {
        val moves = (1..10).map { step(it, defaultNow) }
        val chat = FakeChat(call("speak", "text" to "Three things for now. Shall we start?"))
        val (_, p, m) = env(chat, rowOf(moves))
        assertIs<Outcome.Speak>(m.wake(WakePlan(p.now, WakeReason.PLANNED, "w1", "m1")))
        assertEquals(1, chat.models.size)
        val ledger = m.settings.ledger()
        assertEquals(3, ledger.rows.count { it.channel == SpeakPolicy.Channel.VOICE })
        assertEquals(7, ledger.rows.count { it.channel == SpeakPolicy.Channel.DIGEST })
        assertEquals(1, ledger.spent(p.now - p.now.mod(86_400_000L)))
    }

    @Test fun urgencyAndBudgetGateKeepNonUrgentItemsInDigestWithoutModelCalls() = runBlocking<Unit> {
        val c1 = FakeChat(call("speak", "text" to "never"))
        val (_, p1, m1) = env(c1, rowOf(listOf(step(1, defaultNow, about = "w-water"))))
        m1.settings.voiceFromUrgency = SpeakPolicy.DEFAULT_VOICE_FROM
        assertIs<Outcome.Silent>(m1.wake(WakePlan(p1.now, WakeReason.PLANNED, "w-water", "m1")))
        assertTrue(c1.models.isEmpty())

        // T16 (145/12.1, BEHAVIOR_SPEC §3): a hard/dated deadline is exempt from the daily nudge cap;
        // verify both that exemption and that a non-protected item is still held by budget = 1.
        val c2 = FakeChat(call("speak", "text" to "Milestone is coming up."))
        val (_, p2, m2) = env(c2, rowOf(listOf(step(1, defaultNow, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", defaultNow + 2 * 86_400_000L))))
        m2.settings.speakBudget = 1; m2.settings.voiceFromUrgency = 2
        val spentLedger = Ledger.EMPTY.with(listOf(Ledger.row(SpeakPolicy.Candidate("w-other", SpeakPolicy.Origin.STEP, 2, defaultNow - 3_600_000L, "Other"), defaultNow - 3_600_000L, defaultNow - 3_600_000L, SpeakPolicy.Channel.VOICE, Reaction.ANSWERED)))
        m2.settings.saveLedger(spentLedger)
        val o = m2.wake(WakePlan(p2.now, WakeReason.PLANNED, "w-hard", "m1"))
        assertIs<Outcome.Speak>(o)
        val dayStart = p2.now - p2.now.mod(86_400_000L)
        val optional = SpeakPolicy.Candidate("w-opt", SpeakPolicy.Origin.STEP, urgency = 2, dueMs = null, title = "Tidy notes")
        val held = SpeakPolicy.decide(optional, SpeakPolicy.State(dayStart, 10), spentLedger, SpeakPolicy.Budget(perDay = 1, urgentReserve = 0, voiceFromUrgency = 2), p2.now)
        assertIs<SpeakPolicy.Decision.Digest>(held); assertTrue("budget of 1" in held.reason)
    }

    @Test fun asleepKeepsInDigestAndMeetingNotifiesQuietly() = runBlocking<Unit> {
        val c1 = FakeChat(call("speak", "text" to "never"))
        val (_, p1, m1) = env(c1, rowOf(listOf(step(1, defaultNow, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", defaultNow + 86_400_000L / 2))), Host(Senses(canSpeak = true, headphones = true, asleep = true)))
        assertIs<Outcome.Silent>(m1.wake(WakePlan(p1.now, WakeReason.PLANNED, "w-hard", "m1")))
        assertTrue(c1.models.isEmpty())
        assertEquals(SpeakPolicy.Channel.DIGEST, m1.settings.ledger().rows.last().channel)

        val host = Host(Senses(canSpeak = true, headphones = true, calendarOn = true, inMeeting = true))
        val (_, p2, m2) = env(FakeChat(call("speak", "text" to "Milestone is due.")), rowOf(listOf(step(1, defaultNow, about = "w-hard")), listOf(hardDeadline("w-hard", "Milestone", defaultNow + 86_400_000L / 2))), host)
        assertIs<Outcome.Silent>(m2.wake(WakePlan(p2.now, WakeReason.PLANNED, "w-hard", "m1")))
        assertTrue(host.offered.isNotEmpty() && m2.settings.ledger().rows.last().channel == SpeakPolicy.Channel.NOTIFY)
    }

    @Test fun morningDeliversDeterministicallyOnQuotaAndMarksDayOnlyOnDelivery() = runBlocking<Unit> {
        val date = clock.localDate(defaultNow)
        val morningAt = at("08:30", date)
        val row = rowOf(emptyList()) + mapOf(
            "routines" to json(listOf(mapOf("id" to "r-gym", "title" to "Morning workout", "essential" to true, "today" to false, "win_start" to 7 * 60, "win_end" to 10 * 60, "vis" to "normal", "days" to listOf(1, 2, 3, 4, 5, 6, 7)))),
            "hurdles" to json(listOf(mapOf("id" to "h1", "hurdle" to "Snooze trap", "want" to "Morning workout", "want_id" to "r-gym", "ways" to listOf("Shoes by bed"), "vis" to "normal"))),
        )
        val (jarvis, platform, m) = env(FakeChat(), row)
        platform.now = morningAt
        m.settings.geminiQuotaUntil = morningAt + 3_600_000L
        m.settings.saveWakeLog(WakeLog(day = date, lastSpokeAt = morningAt - 60_000L))
        jarvis.active.cooldownSeconds = 3_600
        val testAgent = Agent(jarvis.platform, CoroutineScope(Dispatchers.Unconfined)).also {
            it.clock = jarvis.agent.clock
            it.register(WakeFeature(m))
            it.onProactiveDelivered = jarvis.agent.onProactiveDelivered
            it.onProactiveUndelivered = jarvis.agent.onProactiveUndelivered
        }
        val spoken = mutableListOf<Outcome.Speak>()
        testAgent.output = Output { o -> spoken += o; true }
        testAgent.schedule(WakeFeature.TIMER, morningAt, WakePlan(morningAt, WakeReason.MORNING).payload())
        testAgent.onAlarm(WakeFeature.TIMER)
        assertEquals(1, spoken.size)
        assertEquals(Memory.MORNING_TAG, spoken.single().tag)
        assertTrue("Morning workout" in spoken.single().fallbackText && "Shoes by bed" in spoken.single().fallbackText)
        assertEquals(date, m.settings.morningDay)

        m.settings.morningDay = ""
        m.settings.saveWakeLog(WakeLog())
        jarvis.active.ifCannotSpeak = ActiveMode.CANNOT_WAIT
        val deferred = m.wake(WakePlan(morningAt, WakeReason.MORNING)) as Outcome.Speak
        jarvis.agent.onProactiveUndelivered!!.invoke(deferred)
        assertEquals("", m.settings.morningDay)
        platform.now = m.settings.wakeLog().retryAt
        val retried = m.wake(WakePlan(platform.now, WakeReason.RETRY)) as Outcome.Speak
        jarvis.agent.onProactiveDelivered!!.invoke(retried)
        assertEquals(date, m.settings.morningDay)
    }

    @Test fun focusLossDuringOpeningWakeSpeechFallsBackWithoutIgnoredStrike() = runBlocking<Unit> {
        val now = at("10:00", clock.localDate(defaultNow))
        val prevSpoke = now - 3_600_000L
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val (jarvis, platform, m) = env(FakeChat(call("speak", "text" to "Submit the form is due at five.")), wsRow(now), host)
        platform.now = now
        jarvis.active.enabled = true; jarvis.active.cooldownSeconds = 0
        m.settings.saveWakeLog(WakeLog(day = clock.localDate(now), lastSpokeAt = prevSpoke))
        val o = m.wake(WakePlan(now, WakeReason.PLANNED, "w-form", "m1")) as Outcome.Speak
        assertTrue(m.changes.all().any { it.kind == ChangeKind.RAISED && it.values[PhoneChange.ANSWER] == PhoneChange.RAISED_NOW })

        m.talkInterrupted(o)
        val after = m.settings.wakeLog()
        assertEquals(listOf("Submit the form is due at five."), host.offered)
        assertEquals(0, after.ignoredInARow)
        assertEquals(0, after.spokenToday)
        assertEquals(prevSpoke, after.lastSpokeAt)
        assertTrue(after.retryAt > now)
        assertEquals(SpeakPolicy.Channel.NOTIFY, m.settings.ledger().rows.single().channel)
        assertFalse(m.changes.all().any { it.kind == ChangeKind.RAISED })
    }

    @Test fun timedReminderInterruptedByFocusRevertsSaidAndFallsBack() = runBlocking<Unit> {
        val now = at("15:00", clock.localDate(defaultNow))
        val host = Host(Senses(canSpeak = true, headphones = true, inUse = true))
        val (jarvis, platform, m) = env(FakeChat(), rowOf(emptyList()), host)
        platform.now = now
        val dueAt = now + 60_000L
        val reminder = assertIs<TimedReminders.Result.Ok>(jarvis.agent.timedReminders.add("Call the dentist", clock.localDate(dueAt) + "T15:01")).reminder
        platform.now = dueAt
        val timerKey = "reminder:${reminder.id}@$dueAt"
        val spoken = jarvis.agent.timedReminders.handle(Trigger.Timer(timerKey, "reminder:${reminder.id}", "", dueAt)) as Outcome.Speak
        assertEquals(TimedReminders.Status.SAID, jarvis.agent.timedReminders.items.value.first { it.id == reminder.id }.status)

        m.talkInterrupted(spoken)
        assertEquals(TimedReminders.Status.SAID, jarvis.agent.timedReminders.items.value.first { it.id == reminder.id }.status)
        assertFalse(m.settings.ledger().rows.any { it.origin == SpeakPolicy.Origin.TIMER && it.item == "timer:${reminder.id}" })
        // 145/40.117 + 145/40.123: interrupted person-set reminders route to notifyTypedReminder/notifyReminder, never proactiveHost.
        assertEquals(emptyList(), host.offered)
        assertEquals(listOf("Reminder" to "Call the dentist"), platform.notifications)
    }

    @Test fun exactTimerAndNoticeGatingRespectBudgetAndHourlyLimit() = runBlocking<Unit> {
        val (_, p, m) = env(FakeChat(), rowOf(emptyList()))
        m.recordTimerSaid("w-form", "Submit the form", p.now, "r1")
        assertEquals(0, m.settings.ledger().spent(p.now - p.now.mod(86_400_000L)))
        p.now += 3_600_000L + 1 // the timer above already used this hour
        assertIs<SpeakPolicy.Decision.Notify>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "changes-ready", "2 changes"))
        assertIs<SpeakPolicy.Decision.Digest>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "changes-ready", "3 changes"))
        assertIs<SpeakPolicy.Decision.Digest>(m.admit(SpeakPolicy.Origin.OPEN_GEMINI)) // no hand-off is under way, so there is nothing to open
        m.settings.quietUntil = p.now + 3_600_000L
        assertIs<SpeakPolicy.Decision.Digest>(m.admit(SpeakPolicy.Origin.CHANGES_READY, "other-notice", "x"))
    }
}
