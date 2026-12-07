package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 38/x.y Hand over takes everything that needs sorting, counts the phone's changes one way, writes them first, and each Queue button is idempotent. */
class HandOverEverythingTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 get() = platform.now

    private class Rig(val m: Memory, val host: FakeHost, val graph: FakeGraph, val writesBeforeCopy: MutableList<Int>)

    private fun rig(failWrites: Boolean = false, raw: Int = 0, journal: Int = 0, talksWaiting: Int = 0, basicsAtMs: Long? = null): Rig {
        platform.files.clear()
        val host = FakeHost()
        val seen = mutableListOf<Int>()
        val graph = FakeGraph { s, p, w ->
            if (w && failWrites) throw RuntimeException("offline")
            if (w) seen += host.prompts.size
            if (w) qr(listOf("id"), *(p["changes"] as? JsonArray)?.map { listOf(it.jsonObject["id"]!!.jsonPrimitive.content) }?.toTypedArray() ?: arrayOf(listOf("x"))) else qr(emptyList())
        }
        val m = Memory(jarvis, graph, FakeChat())
        jarvis.active.quietHours = false
        m.handOffHost = host
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            inboxWall = true; clearChangesReady(); clearHandedOverReady(); clearPendingHandOffs(); clearWaiting(); saveLedger(Ledger.EMPTY); saveWakeLog(WakeLog()); quietUntil = 0L
            handoverBatchSize = Offload.BATCH_100; lastSplitNotice = null
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
        }
        m.setBase(WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = emptyList(), sections = JsonObject(emptyMap()), unsortedRaw = raw, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
            unsortedJournal = journal, basicsAtMs = basicsAtMs,
            sync = PhoneSyncInfo(null, emptyList(), emptyMap(), capturesWaiting = talksWaiting, capturesOldestMs = if (talksWaiting > 0) t0 - 3_600_000L else null),
        ))
        return Rig(m, host, graph, seen)
    }

    private fun entry(id: String, kind: ChangeKind = ChangeKind.ACK_STEP, transport: Transport = Transport.PHONE_CHANGE) =
        PhoneChange(id, t0, kind, ChangeTarget("w2", "planned", "Device purchase"), emptyMap(), "w", "today", transport = transport)

    // ---- 38/4.1 the duplicate

    /** 38/4.1 Reproduced: Queue "file unsorted", then "sort the journal", then "file unsorted" again put the first request in the tray twice. */
    @Test fun tappingQueueFirstThenSecondThenFirstAgainQueuesTheFirstOnce() {
        val r = rig()
        r.m.sortInGemini(open = false)
        r.m.sortJournalInGemini(open = false)
        r.m.sortInGemini(open = false)
        val texts = r.m.settings.waiting().map { it.text }
        assertEquals(listOf(Memory.SORT_REQUEST, Memory.JOURNAL_SORT_REQUEST), texts, "each request is in the tray once")
        assertEquals("Already queued.", r.m.sortInGemini(open = false))
        r.m.refreshBasicsFromGemini(open = false); r.m.refreshBasicsFromGemini(open = false); r.m.sortJournalInGemini(open = false)
        assertEquals(3, r.m.settings.waiting().size)
        assertTrue(r.m.isQueued(Memory.SORT_REQUEST) && r.m.isQueued(Memory.JOURNAL_SORT_REQUEST) && r.m.isQueued(Basics.REQUEST))
    }

    // ---- 38/2.1 one count

    @Test fun theCardAndTheHandOverCountThePhonesChangesTheSameWay() = runBlocking<Unit> {
        val r = rig()
        r.m.changes.add(entry("a")); r.m.changes.add(entry("b", ChangeKind.CANCEL_STEP))
        r.m.changes.add(entry("cap", ChangeKind.JOURNAL, Transport.CAPTURE)) // a talk, not a change
        r.m.changes.add(entry("loc", ChangeKind.RAISED, Transport.LOCAL))
        r.m.changes.add(entry("sp", ChangeKind.SPOKE))
        assertEquals(2, r.m.backlog().changes)
        assertEquals(2, r.m.phoneChangesWaiting())
        r.m.handOffBacklog()
        val prompt = r.host.prompts.single().first
        assertTrue("check what the phone did: 2 changes from the phone waiting" in prompt, prompt)
    }

    // ---- 38/2.2 everything, once, with no Queue first

    @Test fun handOverTakesTheTalksTheChangesTheUnsortedTheJournalTheBasicsAndTheTray() = runBlocking<Unit> {
        val r = rig(raw = 3, journal = 2, talksWaiting = 11)
        r.m.changesReady(ChangesReady.Ready("talk-bcf7", 0, 0, t0 - 10_000L))
        r.m.changes.add(entry("a"))
        r.m.settings.addWaiting(TrayItem("t1", "plan my week", t0, Source.TEXT, "deep", emptyList(), null))
        val note = r.m.handOffBacklog()
        assertEquals("Copied (fake).", note)
        val prompt = r.host.prompts.single().first
        assertTrue("file my talks" in prompt && "capture=talk-bcf7" in prompt && "11 talks" in prompt, "the named talk and all that wait: $prompt")
        assertTrue("check what the phone did: 1 change from the phone waiting" in prompt, prompt)
        assertTrue(Memory.SORT_REQUEST in prompt && Memory.JOURNAL_SORT_REQUEST in prompt && Basics.REQUEST in prompt && "plan my week" in prompt, prompt)
        assertEquals(emptyList(), r.m.settings.waiting(), "all of it fitted: nothing is left in the tray")
        assertTrue(r.writesBeforeCopy.isNotEmpty() && r.writesBeforeCopy.all { it == 0 }, "the phone's changes were written to the graph before the hand-off was copied")
        assertEquals(ChangeStatus.SENT, r.m.changes.all().single { it.id == "a" }.status)
    }

    @Test fun anAlreadyQueuedRequestIsNotAddedAgainByHandOver() = runBlocking<Unit> {
        val r = rig(raw = 3)
        r.m.sortInGemini(open = false)
        r.m.handOffBacklog()
        val prompt = r.host.prompts.single().first
        assertEquals(1, Regex(Regex.escape(Memory.SORT_REQUEST)).findAll(prompt).count(), prompt)
    }

    @Test fun anUpToDateGraphWithNothingToSortHandsOverNothingExtra() = runBlocking<Unit> {
        val r = rig(basicsAtMs = t0 - 60_000L)
        assertEquals("Opened (fake).", r.m.handOffBacklog(), "nothing waits: Gemini just opens")
        assertEquals(emptyList(), r.host.prompts)
    }

    @Test fun whenTheChangesCannotBeWrittenTheyAreNotClaimedAsWaitingInGemini() = runBlocking<Unit> {
        val r = rig(failWrites = true, talksWaiting = 2)
        r.m.changes.add(entry("a"))
        val note = r.m.handOffBacklog()
        val prompt = r.host.prompts.single().first
        assertFalse("check what the phone did" in prompt, "the phone's change is not in the graph: Gemini is not told to look for it: $prompt")
        assertTrue("file my talks" in prompt, "the talks still go")
        assertTrue("1 change" in note && "not" in note, "the person is told: $note")
        assertEquals(ChangeStatus.UNSENT, r.m.changes.all().single().status)
    }

    // ---- 38/2.3 the limit

    @Test fun whatDoesNotFitStaysInTheTrayAndIsSaid() = runBlocking<Unit> {
        val r = rig(raw = 3, journal = 1, basicsAtMs = t0 - 60_000L)
        repeat(105) { r.m.settings.addWaiting(TrayItem("t$it", "ask number $it", t0 + it, Source.TEXT, "deep", emptyList(), null)) }
        val note = r.m.handOffBacklog()
        val left = r.m.settings.waiting()
        assertEquals(105 + 2 - Offload.BUNDLE_MAX_ITEMS, left.size, "the sort and the journal go first, the person's requests wait their turn")
        assertTrue("Sent ${Offload.BUNDLE_MAX_ITEMS} of 107 — ${left.size} still queued" in note && "ask number" in note, note)
    }

    @Test fun handToGeminiFromVoiceReturnsSplitNoticeInToolResultWhenAutoLaunchSplitsTray() = runBlocking<Unit> {
        var prepared = 0
        val autoHost = object : HandOffHost {
            val prompts = mutableListOf<Pair<String, Boolean>>()
            override fun canAutoLaunch() = true
            override fun prepareForLaunch() { prepared++ }
            override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String {
                prompts += prompt to interactive
                return "Copied (fake)."
            }
        }
        val r = rig()
        r.m.handOffHost = autoHost
        r.m.settings.handoverBatchSize = Offload.BATCH_50
        repeat(52) { i ->
            r.m.settings.addWaiting(TrayItem("t$i", "queued item $i", t0 + i, Source.TEXT, "deep", emptyList(), null))
        }
        val talk = Talk(0).apply { notes = "User wants a deep dive on heat pumps" }
        var out: JsonObject? = null
        r.m.handToGeminiFromVoice("deep research on heat pumps", talk, confirmed = true) { out = it }

        val res = out!!["result"]!!.jsonPrimitive.content
        val split = r.m.settings.lastSplitNotice
        assertTrue(split != null && "Sent 50 of 53 — 3 still queued" in split, "expected split notice: $split")
        assertTrue("Opened Gemini and copied your request. Note: $split" in res, res)
        assertTrue("remaining items stay queued" in res && "end_conversation" in res, res)
        assertEquals(1, prepared)
        assertEquals(1, autoHost.prompts.size)
        assertTrue(autoHost.prompts.single().second)
        assertEquals(3, r.m.settings.waiting().size)
    }

    // ---- 38/1.1, 1.2 the screen

    private val tab get() = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis/GeminiTabScreen.kt").readText()

    @Test fun theTabHasAQuestionMarkWithAShortHelp() {
        assertTrue("action = { HelpIconButton { help = true } }" in tab, "the ? is in the top bar")
        assertTrue("HandOverHelp.LINES" in tab && "HandOverHelp.TITLE" in tab)
        assertTrue(HandOverHelp.LINES.size <= 3 && HandOverHelp.LINES.all { it.length <= 110 }, "a few short lines, no wall of text")
        val text = HandOverHelp.LINES.joinToString(" ")
        assertTrue("Waiting" in text && "Queue" in text && "Hand over" in text && "do not have to queue first" in text)
        assertTrue("fun HelpIconButton(" in java.io.File("../app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt").readText(), "a kit icon button")
    }

    @Test fun theTabReadsTopToBottomListQueueThenHandOverAndQueueIsGreenAndShowsQueued() {
        val waiting = tab.substringAfter("Block(\"Waiting\")").substringBefore("if (failedCount > 0)")
        assertTrue(waiting.indexOf("QueueButton(\"file") in 1 until waiting.indexOf("\"Open App\""), "Queue comes before handover buttons")
        assertTrue("\"Open Web\"" in waiting && "\"Copy\"" in waiting, "Sync tab exposes App, Web, and Copy handover buttons")
        assertTrue("tray.forEach" in waiting.substringBefore("QueueButton("), "the list is first")
        assertTrue("ButtonKind.Done, enabled = !queued" in tab && "\"Queued: \$what\"" in tab, "green, and a second tap is not possible: it shows as queued")
        assertTrue(Regex("""memory\.isQueued\(Memory\.SORT_REQUEST\)""").containsMatchIn(tab) && "memory.handOffBacklog(" in tab)
        assertFalse("fillMaxWidth" in tab)
    }

    @Test fun copyOnlyCopiesBundleWithoutLaunchingAndSyncDrainClearsSentQueue() = runBlocking<Unit> {
        val r = rig(talksWaiting = 1, basicsAtMs = t0 - 60_000L)
        r.m.changesReady(ChangesReady.Ready("talk-1", 1, 0, t0 - 5000L))
        r.m.changes.add(entry("ch1"))
        val copyNote = r.m.handOffBacklog(copyOnly = true)
        assertTrue("Copied only (fake)." in copyNote, copyNote)
        assertEquals(0, r.host.prompts.size, "copyOnly does not launch Gemini")
        assertEquals(1, r.host.copiedOnly.size)
        assertTrue("src=sync" in r.host.copiedOnly.single() && "Jarvis Memory (Neo4j)" in r.host.copiedOnly.single(), r.host.copiedOnly.single())
        assertEquals(ChangeStatus.SENT, r.m.changes.all().single { it.id == "ch1" }.status)
        assertEquals(1, r.m.settings.handedOverReady().size)
        assertEquals(1, r.m.settings.pendingHandOffs().size)

        // When Neo4j reports captures_waiting = 0 and unsettled_changes = 0, refreshWorkingSet empties QueueStrip & Sync to 0.
        val m2 = Memory(Jarvis.fresh(FakePlatform()), FakeGraph { s, _, w ->
            if (!w && "captures_waiting" in s) qr(
                listOf("ready", "captures_waiting", "unsettled_changes", "sync_version"),
                listOf("1", 0, 0, 9),
            ) else qr(emptyList())
        }, FakeChat()).also {
            it.handOffHost = FakeHost()
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
                lastSplitNotice = "Sent 50 of 51 — 1 still queued."
            }
            it.changes.add(PhoneChange("ch1", t0, ChangeKind.ACK_STEP, ChangeTarget("w2", "planned", "Device"), emptyMap(), "w", "today", status = ChangeStatus.SENT))
            it.settings.addHandedOverReady(listOf(ChangesReady.Ready("talk-1", 1, 0, t0)))
            it.settings.addPendingHandOff(PendingHandOff("file my talks", t0))
        }
        m2.refreshWorkingSet()
        assertEquals(0, m2.queueView().count)
        assertFalse(m2.backlog().any)
        assertEquals(null, m2.settings.lastSplitNotice)
        assertTrue(m2.settings.handedOverReady().isEmpty())
        assertTrue(m2.settings.pendingHandOffs().isEmpty())
        assertEquals(ChangeStatus.APPLIED, m2.changes.all().single { it.id == "ch1" }.status)
    }

    // ---- 38/3.1 skill 14

    @Test fun skill14FilesSeveralTalksANamedOnesFirstAndSaysHowManyAreLeft() {
        val skill = SkillText.gemini()
        assertEquals("21", SkillText.SKILL_VERSION)
        assertFalse("File one Capture per turn" in skill || "one Capture per turn" in skill, "the one-per-turn rule is gone")
        assertTrue("File several Captures in one request" in skill && "the capture=<id> ids the request names first" in skill && "File up to 50" in skill, "named first, then oldest, up to fifty")
        assertTrue("filed N, M left" in skill && "offer to go on" in skill, "it says how many are left")
        assertTrue("do every one in turn, never only the first" in skill, "a bundle is not stopped after its first item")
        assertTrue("CASE WHEN c.id IN \$ids THEN" in skill && "LIMIT 50" in skill, "CAPTURES orders the named ids first")
        assertTrue("one batch per turn" in skill, "the phone's changes are applied as before")
    }

    @Test fun nativeFillUsesPasteFirstAndGuardsBinderSize() {
        val watcher = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt").readText()
        val fillFn = watcher.substringAfter("private fun fill(").substringBefore("private fun micStep(")
        assertTrue("nativePastedAt" in fillFn && "ACTION_PASTE" in fillFn, "native fill pastes from clipboard first")
        assertTrue(fillFn.indexOf("ACTION_PASTE") < fillFn.indexOf("ACTION_SET_TEXT"), "ACTION_PASTE precedes ACTION_SET_TEXT fallback")
        assertTrue("text.length > MAX_SET_TEXT_CHARS" in fillFn && "MAX_SET_TEXT_CHARS = 4_000" in watcher, "large prompts never pass over Accessibility Binder Bundle")
    }
}

