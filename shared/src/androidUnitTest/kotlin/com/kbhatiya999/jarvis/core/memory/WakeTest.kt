package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        val floor = WakePlanner.next(at("22:30"), ws(), rules, WakeLog(lastWakeAt = at("22:00")), 0, 0, clock)!!
        assertEquals(WakeReason.MORNING, floor.reason); assertEquals(at("07:00", "2027-01-16"), floor.at)
    }

    @Test fun severalQuietRangesAreAllKept() {
        val two = rules.copy(quietRanges = listOf(HourRange(23, 7), HourRange(13, 15)))
        // 12:30 is open, 13:30 is in the second range: a talk planned then moves to 15:00, not to the morning.
        val plan = WakePlanner.next(at("12:30"), ws(Intention("w", "Call", at("13:30"))), two, WakeLog(lastWakeAt = at("12:00")), 0, 0, clock)!!
        assertEquals(at("15:00"), plan.at); assertEquals(WakeReason.PLANNED, plan.reason)
        assertEquals("quiet hours", WakePlanner.mustStayQuiet(at("13:45"), two, WakeLog(), 0, 0, clock))
        assertNull(WakePlanner.mustStayQuiet(at("15:00"), two, WakeLog(), 0, 0, clock))
        assertNull(WakePlanner.mustStayQuiet(at("13:45"), rules, WakeLog(), 0, 0, clock), "with only the night, the afternoon is open")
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

    @Test fun itMayNotSpeakInQuietHoursTooSoonOrPastTheCapAndBacksOffWhenIgnored() {
        val now = at("12:00")
        assertNull(WakePlanner.mustStayQuiet(now, rules, WakeLog(), 0, 0, clock))
        assertEquals("quiet hours", WakePlanner.mustStayQuiet(at("02:00"), rules, WakeLog(), 0, 0, clock))
        assertTrue(WakePlanner.mustStayQuiet(now, rules, WakeLog(), at("13:00"), 0, clock)!!.startsWith("you asked for quiet"))
        assertTrue("done" in WakePlanner.mustStayQuiet(now, rules, WakeLog(day = "2027-01-15", spokenToday = 8), 0, 0, clock)!!)
        assertTrue("spoke up" in WakePlanner.mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 10 * 60_000), 0, 0, clock)!!)
        assertNull(WakePlanner.mustStayQuiet(now, rules, WakeLog(lastSpokeAt = now - 25 * 60_000), 0, 0, clock), "20 minutes is the gap")
        val ignored = WakeLog(lastSpokeAt = now - 25 * 60_000, ignoredInARow = 2)
        assertTrue("ignored" in WakePlanner.mustStayQuiet(now, rules, ignored, 0, 0, clock)!!, "after two ignored talks the gap doubles")
        assertEquals(rules.minGapMs * 8, WakePlanner.gap(rules, WakeLog(ignoredInARow = 9)), "and grows to at most eight times")
    }

    @Test fun thePlanTravelsInTheTimer() {
        val p = WakePlan(5, WakeReason.PLANNED, "w-a", "m-1")
        assertEquals(p, WakePlan.parse(5, p.payload()))
        assertEquals(WakeReason.FLOOR, WakePlan.parse(5, "").reason)
    }

    // ---- the wake itself

    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private class Host(val senses: Senses = Senses(canSpeak = true, headphones = true)) : ProactiveHost {
        val offered = mutableListOf<String>(); val shownTexts = mutableListOf<String>(); val answers = mutableListOf<String>(); val handOffs = mutableListOf<String>()
        override fun senses() = senses
        override fun snapshot() = com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot()
        override fun offerTalk(text: String, shown: String) { offered += text; shownTexts += shown }
        override fun offerHandOff(prompt: String) { handOffs += prompt }
        override fun answer(text: String) { answers += text }
    }

    private fun wsRow(dueMs: Long): Map<String, JsonElement> = mapOf(
        "ready" to json(1), "name" to json("kb"), "timezone" to json("UTC"),
        "moves" to json(listOf(mapOf("move" to "m1", "action" to "check-in", "reason" to "the form is due at five", "due_ms" to dueMs, "about_id" to "w-form", "about" to "Submit the form", "vis" to "normal", "by" to "gemini:4"))),
    )

    private fun memory(chat: FakeChat, row: Map<String, JsonElement>, host: Host = Host()): Memory {
        platform.files.remove(WorkingSetStore.FILE); platform.files.remove(WriteQueue.FILE)
        val graph = FakeGraph { s, _, _ ->
            when {
                s == WorkingSetReader.QUERY -> qr(row.keys.toList(), row.values.toList())
                s.contains("m.by = 'phone-skill'") -> qr(listOf("id"), listOf("talk-1"))
                s.startsWith("MATCH (m:Move {id: \$id}) SET m.outcome") -> qr(listOf("id"), listOf("talk-1"))
                else -> qr(emptyList())
            }
        }
        val m = Memory(jarvis, graph, chat)
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.proactiveHost = host
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; proactive = true; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L; quietUntil = 0L
            saveWakeLog(WakeLog())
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
        assertTrue("YOU ARE STARTING THIS CONVERSATION" in o.prompt && "Shall we start on it now?" in o.prompt && "ask_jarvis" in o.prompt)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("YOU WOKE ON YOUR OWN" in system && "You planned this moment: check-in about \"Submit the form\"" in system && "(planned in the Gemini app)" in system, system)
        assertEquals(3 + 4, chat.toolsOffered.single(), "the graph's three tools, and speak, stay quiet, quiet-until and the phone's search: no escalation from a wake")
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
        assertTrue(m.settings.wakeLog().followUpAt > platform.now, "Jarvis will look again and say what Gemini changed")
    }

    @Test fun withPowerfulModelsOnABigPileIsSortedAtNight() = runBlocking {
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
        assertNull(WakePlanner.mustStayQuiet(at("01:17"), noLimits, WakeLog(day = "2027-01-15", spokenToday = 50, lastSpokeAt = at("01:16"), ignoredInARow = 5), 0, 0, clock))
    }

    /** 12/2.1: the wait is one setting; set, it holds a planned talk back and the planner knows when it ends. */
    @Test fun theWaitBetweenTalksIsOneSettingAndPlansWhenItEnds() {
        val waits = noLimits.copy(minGapMs = 30 * 60_000L)
        val spoke = at("10:00")
        val plan = WakePlanner.next(at("10:05"), ws(Intention("w", "A", at("10:10"))), waits, WakeLog(lastWakeAt = spoke, lastSpokeAt = spoke), 0, 0, clock)!!
        assertEquals(at("10:30"), plan.at)
        assertTrue("spoke up" in WakePlanner.mustStayQuiet(at("10:10"), waits, WakeLog(lastSpokeAt = spoke), 0, 0, clock)!!)
    }
}
