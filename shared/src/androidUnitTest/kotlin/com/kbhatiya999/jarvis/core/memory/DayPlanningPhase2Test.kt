package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.Tools
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 42/2.1–42/2.3 Phase 2 Memory wiring, durable anchors, instant `setHorizon` (v19 REORG & v18 NOTE/Capture fallback),
 * `planningCandidates`, `Tools` declarations/dispatch, and `Prompts.DAY_PLAN_COACHING`.
 */
class DayPlanningPhase2Test {
    private val jarvis = Jarvis.setUp(FakePlatform(1_000_000_000_000L + 29_600_000L))
    private val platform get() = jarvis.platform as FakePlatform
    private val now get() = platform.now

    @BeforeTest
    fun resetClock() {
        // 2001-09-09T09:59:60 UTC (~10:00 UTC)
        platform.now = 1_000_000_000_000L + 29_600_000L
    }

    private fun memory(graph: FakeGraph = FakeGraph(), wall: Boolean = true): Memory {
        platform.files.remove(WriteQueue.FILE)
        platform.files.remove(PhoneChangeLog.FILE)
        platform.files.remove(WorkingSetStore.FILE)
        platform.files.remove(Catalogue.FILE)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.inboxWall = wall
            it.settings.connectionMode = ConnectionMode.PASSWORD
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
            it.settings.phoneAnchorsJson = null
            it.settings.freeFromHour = 0
            it.settings.sleepHours = 0
            it.settings.clearWaiting()
            it.settings.clearChangesReady()
        }
        return m
    }

    private fun connKey(m: Memory) = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}"

    private fun wsWith(
        m: Memory,
        handshake: Contract.Handshake? = Contract.Handshake(19, 5, Contract.FEATURES.toSet(), now),
        basicsAnchors: List<Basics.Anchor> = emptyList(),
        personAnchors: List<Basics.Anchor> = emptyList(),
        routines: List<JsonObject> = emptyList(),
        deadlines: List<JsonObject> = emptyList(),
        hurdles: List<JsonObject> = emptyList(),
    ): WorkingSet {
        val basicsPayload = if (basicsAnchors.isEmpty()) null else """{"anchors":${Basics.anchorsToJson(basicsAnchors)}}"""
        val personJson = if (personAnchors.isEmpty()) null else Basics.anchorsToJson(personAnchors)
        val ws = WorkingSet(
            readAt = now,
            connection = connKey(m),
            tz = "UTC",
            ready = true,
            profile = mapOf("name" to "kb", "timezone" to "UTC"),
            intentions = emptyList(),
            sections = JsonObject(
                mapOf(
                    "routines" to JsonArray(routines),
                    "deadlines" to JsonArray(deadlines),
                    "hurdles" to JsonArray(hurdles),
                ),
            ),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = handshake?.skillVersion?.let { "gemini:$it" },
            basicsPayload = basicsPayload,
            handshake = handshake,
            personAnchorsJson = personJson,
        )
        m.setBase(ws)
        return ws
    }

    private fun row(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(
        pairs.associate { (k, v) ->
            k to when (v) {
                null -> kotlinx.serialization.json.JsonNull
                is Boolean -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is List<*> -> JsonArray(v.map { JsonPrimitive(it.toString()) })
                else -> JsonPrimitive(v.toString())
            }
        },
    )

    @Test
    fun effectiveAnchorsMergeAndWireIntoDayInputAndTodaySlots() {
        val m = memory()
        wsWith(
            m,
            basicsAnchors = listOf(
                Basics.Anchor("Wake", 7 * 60, "wake"),
                Basics.Anchor("Lunch", 12 * 60 + 30, "meal"),
            ),
            personAnchors = listOf(
                Basics.Anchor("Wake", 7 * 60 + 30, "wake"),
                Basics.Anchor("Sleep", 23 * 60, "sleep"),
            ),
            routines = listOf(
                row("id" to "r-band", "title" to "Morning stretch", "essential" to true, "time_anchor" to "morning", "vis" to "normal"),
            ),
        )
        m.settings.savePhoneAnchors(listOf(Basics.Anchor("Wake", 8 * 60, "wake")))
        m.settings.freeFromHour = 18
        m.settings.sleepHours = 8

        val eff = m.effectiveAnchors()
        assertEquals(8 * 60, eff.first { it.kind == "wake" }.atMin, "phone anchor overrides person and basics")
        assertEquals(23 * 60, eff.first { it.kind == "sleep" }.atMin, "person anchor preserved")
        assertEquals(12 * 60 + 30, eff.first { it.kind == "meal" }.atMin, "basics anchor preserved")

        val input = m.dayInput()!!
        assertEquals(eff, input.anchors)
        assertEquals(18 * 60, input.freeFromMin)
        assertEquals(8, input.sleepHours)
        val morningBlock = input.blocks.single { it.id == "r-band" }
        assertEquals(8 * 60, morningBlock.startMin, "morning band routine resolves from effective wake anchor")
        assertTrue(morningBlock.flexible, "band routine window exceeds SLOT_BLOCK_MAX_MIN")
    }

    @Test
    fun savePhoneAnchorsRespectsWallBehindWallAndWritesDirectlyWhenWallOff() {
        // Behind wall: MUST NOT write Person Cypher directly, only Inbox Capture + NOTE PhoneChange
        val wallGraph = FakeGraph { s, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }
        val mWall = memory(wallGraph, wall = true)
        wsWith(mWall)
        val anchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep"))

        val msgWall = mWall.savePhoneAnchors(anchors)
        assertTrue("queued" in msgWall, msgWall)
        assertEquals(anchors, mWall.settings.phoneAnchors())
        assertTrue(wallGraph.calls.filter { it.third }.all { WalledGraph.allowed(it.first) }, "wall=true must never send non-Capture writes")
        assertTrue(wallGraph.calls.any { it.third && it.first == Inbox.STATEMENT })
        assertTrue(mWall.changes.all().any { it.kind == ChangeKind.NOTE && it.target.id == "me" && it.transport == Transport.CAPTURE })

        // Wall off: writes directly to Person {id: 'me'}.anchors
        val directGraph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("me")) else qr(emptyList()) }
        val mDirect = memory(directGraph, wall = false)
        wsWith(mDirect)
        val msgDirect = mDirect.savePhoneAnchors(anchors)
        assertTrue("updated memory" in msgDirect, msgDirect)
        val personWrite = directGraph.calls.single { it.third && "Person {id: 'me'}" in it.first }
        assertTrue("SET p.anchors = \$anchors" in personWrite.first)
        assertEquals(Basics.anchorsToJson(anchors), personWrite.second["anchors"]!!.jsonPrimitive.content)
    }

    @Test
    fun setHorizonOnV19SynthesizesCatalogueItemImmediatelyArmsAlarmAndHidesFuture() = runBlocking<Unit> {
        val m = memory(wall = true)
        val catItem = CatalogueEntry(
            id = "t-draft",
            kinds = listOf("Task"),
            title = "Draft architecture memo",
            home = "Work",
            status = "active",
            horizon = "week",
            fit = "desk",
            criticality = 2,
        )
        m.catalogue.value = Catalogue.Saved(listOf(catItem), now, connKey(m))
        wsWith(
            m,
            handshake = Contract.Handshake(19, 5, Contract.FEATURES.toSet(), now),
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")),
        )

        // Pick evening band (starts 17:30 UTC > 10:00 UTC now) -> arms exact TimedReminder
        val res = m.setHorizon("Draft architecture memo", "today", "evening", Source.TEXT)
        assertTrue(res.ok, res.text)
        assertTrue("today" in res.text && "Evening" in res.text, res.text)

        val reorg = m.changes.all().single { it.kind == ChangeKind.REORG }
        assertEquals("set_horizon", reorg.values[PhoneChange.OP])
        assertEquals("today", reorg.values[PhoneChange.TO])
        assertEquals("evening", reorg.values["band"])
        assertEquals("Draft architecture memo", reorg.values[PhoneChange.TEXT])
        assertEquals("desk", reorg.values["fit"])
        assertEquals("2", reorg.values["crit"])
        assertNotNull(reorg.values[PhoneChange.UNTIL])
        assertNotNull(reorg.values["win_end"])

        // Overlay.apply with catalogue immediately surfaces the undated task on Now & workingSet
        val view = m.currentWorkingSet()!!
        val dl = view.deadlines.single { it.id == "t-draft" }
        assertEquals("today", dl.horizon)
        assertEquals("evening", dl.timeAnchor)
        assertEquals("Draft architecture memo", m.nowState().primary?.title)
        assertTrue(jarvis.agent.timedReminders.pending().any { it.aboutId == "t-draft" }, "evening band in future arms OS alarm")

        // Moving to future removes from deadlines and cancels OS alarm
        val demote = m.setHorizon("t-draft", "future", null, Source.TEXT)
        assertTrue(demote.ok, demote.text)
        assertTrue(m.currentWorkingSet()!!.deadlines.none { it.id == "t-draft" })
        assertTrue(jarvis.agent.timedReminders.pending().none { it.aboutId == "t-draft" })
    }

    @Test
    fun setHorizonOnV18DowngradesGracefullyToNotePlusCaptureAndUpdatesOverlay() = runBlocking<Unit> {
        val graph = FakeGraph { s, _, w -> if (w) qr(listOf("id"), listOf("cap-v18")) else qr(emptyList()) }
        val m = memory(graph, wall = true)
        val catItem = CatalogueEntry(
            id = "t-v18",
            kinds = listOf("Task"),
            title = "Pay quarterly tax",
            home = "Finance",
            status = "active",
            horizon = "week",
            fit = "desk",
        )
        m.catalogue.value = Catalogue.Saved(listOf(catItem), now, connKey(m))
        val v18Features = (Contract.FEATURES - Contract.F_DAY_PLAN).toSet()
        wsWith(
            m,
            handshake = Contract.Handshake(18, 5, v18Features, now),
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")),
        )

        val res = m.setHorizon("Pay quarterly tax", "today", "afternoon", Source.VOICE)
        assertTrue(res.ok, res.text)
        assertTrue(m.changes.all().none { it.kind == ChangeKind.REORG }, "v18 must not emit REORG set_horizon")
        val note = m.changes.all().single { it.kind == ChangeKind.NOTE }
        assertEquals("set_horizon", note.values[PhoneChange.OP])
        assertEquals("today", note.values[PhoneChange.TO])
        assertEquals("afternoon", note.values["band"])
        assertEquals(Transport.CAPTURE, note.transport)
        assertNotNull(note.capture)
        assertTrue(graph.calls.any { it.third && it.first == Inbox.STATEMENT }, "v18 Capture written")
        assertTrue(m.settings.waiting().any { "Pay quarterly tax" in it.text }, "added to Gemini tray")

        // Overlay.apply still applies NOTE reorgEffect immediately on v18
        val dl = m.currentWorkingSet()!!.deadlines.single { it.id == "t-v18" }
        assertEquals("today", dl.horizon)
        assertEquals("afternoon", dl.timeAnchor)
    }

    @Test
    fun planningCandidatesIncludesBandsFreeSlotsRoutinesHurdlesWeekNextTaskAndStalledProjects() {
        val m = memory()
        wsWith(
            m,
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")),
            routines = listOf(
                row("id" to "r1", "title" to "Workout", "essential" to true, "win_start" to 420, "win_end" to 480, "reported" to null, "vis" to "normal"),
            ),
            deadlines = listOf(
                row("id" to "d1", "title" to "Finish deck", "horizon" to "today", "time_anchor" to "morning", "fit" to "desk", "vis" to "normal"),
            ),
            hurdles = listOf(
                row("id" to "h1", "hurdle" to "Low energy", "want" to "Workout", "want_id" to "r1", "ways" to listOf("Put shoes by door"), "vis" to "normal"),
            ),
        )
        m.catalogue.value = Catalogue.Saved(
            listOf(
                CatalogueEntry("w1", listOf("Task"), "Call dentist", "Health", "active", horizon = "week", fit = "calls"),
                CatalogueEntry("p-active", listOf("Project"), "Kitchen Reno", "Home", "active", openTasks = 2, nextTask = "Measure cabinets"),
                CatalogueEntry("p-stalled", listOf("Project"), "Tax Prep 2026", "Finance", "active", openTasks = 0),
            ),
            now,
            connKey(m),
        )

        val all = m.planningCandidates()
        assertTrue("Bands:" in all && "Morning" in all && "Free slots:" in all, all)
        assertTrue("Workout (essential)" in all && "Low energy" in all && "Put shoes by door" in all, all)
        assertTrue("Finish deck" in all && "band morning" in all, all)
        assertTrue("Call dentist" in all && "@calls" in all, all)
        assertTrue("Kitchen Reno" in all && "Measure cabinets" in all, all)
        assertTrue("Tax Prep 2026" in all && "0 open tasks" in all, all)

        val stalledOnly = m.planningCandidates("stalled")
        assertTrue("Tax Prep 2026" in stalledOnly && "Call dentist" !in stalledOnly, stalledOnly)
    }

    @Test
    fun toolsExposeAndDispatchPlanningCandidatesAndSetHorizonAndMorningWakePassesCoachingRule() = runBlocking<Unit> {
        // 1. Verify declarations & dispatch via jarvis.tools
        val mem = jarvis.memory
        val prevWall = mem.settings.inboxWall
        val prevMode = mem.settings.connectionMode
        val prevUrl = mem.settings.neo4jUrl
        val prevReady = mem.settings.graphReady
        val prevSkillAdded = mem.settings.skillAdded
        val prevAnchors = mem.settings.phoneAnchorsJson
        val prevScope = mem.scope
        val prevCat = mem.catalogue.value
        val prevWs = mem.workingSet.value
        try {
            mem.scope = CoroutineScope(Dispatchers.Unconfined)
            mem.settings.skillAdded = true
            mem.settings.inboxWall = true
            mem.settings.connectionMode = ConnectionMode.PASSWORD
            mem.settings.neo4jUrl = "neo4j+s://tools-test.databases.neo4j.io"
            mem.settings.graphReady = true
            mem.changes.clear()
            val cKey = "api:${mem.settings.neo4jUrl}/${mem.settings.neo4jDatabase}"
            mem.catalogue.value = Catalogue.Saved(
                listOf(
                    CatalogueEntry("cat-1", listOf("Task"), "Book flights", "Travel", "active", horizon = "week", fit = "desk"),
                    CatalogueEntry("p-stall", listOf("Project"), "Garage cleanout", "Home", "active", openTasks = 0),
                ),
                now,
                cKey,
            )
            val ws = WorkingSet(
                readAt = now,
                connection = cKey,
                tz = "UTC",
                ready = true,
                profile = mapOf("name" to "kb"),
                intentions = emptyList(),
                sections = JsonObject(emptyMap()),
                unsortedRaw = 0,
                unsortedInbox = 0,
                oldestUnsortedMs = null,
                geminiBy = "gemini:19",
                handshake = Contract.Handshake(19, 5, Contract.FEATURES.toSet(), now),
            )
            mem.setBase(ws)

            val decls = jarvis.tools.declarations[0].jsonObject["functionDeclarations"]!!.jsonArray
                .map { it.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue(Tools.PLANNING_CANDIDATES in decls)
            assertTrue(Tools.SET_HORIZON in decls)

            var candReply: JsonObject? = null
            jarvis.tools.call(Tools.PLANNING_CANDIDATES, JsonObject(mapOf("filter" to JsonPrimitive("all")))) { candReply = it }
            val candText = candReply?.get("result")?.jsonPrimitive?.content.orEmpty()
            assertTrue("Book flights" in candText && "Garage cleanout" in candText, candText)

            var horizonReply: JsonObject? = null
            jarvis.tools.call(
                Tools.SET_HORIZON,
                JsonObject(mapOf("item" to JsonPrimitive("Book flights"), "horizon" to JsonPrimitive("today"), "band" to JsonPrimitive("evening"))),
            ) { horizonReply = it }
            val horizonText = horizonReply?.get("result")?.jsonPrimitive?.content.orEmpty()
            assertTrue("Moved “Book flights” to today (Evening)." == horizonText, "got: $horizonReply")
            assertTrue(mem.currentWorkingSet()!!.deadlines.any { it.id == "cat-1" && it.horizon == "today" && it.timeAnchor == "evening" })

            val promptsCtx = Prompts.context(emptyList(), "kb")
            assertTrue("planning_candidates" in promptsCtx && "set_horizon" in promptsCtx)
            assertTrue("planning_candidates" in Prompts.MORNING_TALK_RULE && "set_horizon" in Prompts.MORNING_TALK_RULE)
            assertTrue("planning_candidates" in Prompts.DAY_PLAN_COACHING && "set_horizon" in Prompts.DAY_PLAN_COACHING && "hand_to_gemini" in Prompts.DAY_PLAN_COACHING)
        } finally {
            mem.changes.clear()
            mem.settings.phoneAnchorsJson = prevAnchors
            mem.settings.inboxWall = prevWall
            mem.settings.connectionMode = prevMode
            mem.settings.neo4jUrl = prevUrl
            mem.settings.graphReady = prevReady
            mem.settings.skillAdded = prevSkillAdded
            mem.scope = prevScope
            mem.catalogue.value = prevCat
            mem.workingSet.value = prevWs
            jarvis.agent.timedReminders.cancelForAbout("cat-1")
            jarvis.agent.timedReminders.cancelForAbout("t-draft")
        }
    }

    @Test
    fun morningWakeIncludesDayPlanCoachingRuleInPrompt() = runBlocking<Unit> {
        val chat = FakeChat()
        val row = mapOf<String, JsonElement>(
            "ready" to json(1),
            "name" to json("kb"),
            "timezone" to json("UTC"),
            "routines" to json(listOf(mapOf("id" to "r1", "title" to "Hydrate", "essential" to true, "today" to true, "vis" to "normal"))),
        )
        val graph = FakeGraph { s, _, _ ->
            if (s == WorkingSetReader.QUERY) qr(row.keys.toList(), row.values.toList()) else qr(emptyList())
        }
        val m = memory(graph, wall = false).also {
            it.settings.offloadFirst = false
            it.settings.proactive = true
            it.settings.voiceFromUrgency = 0
            it.settings.speakBudget = 0
            it.settings.morningDay = ""
            it.settings.morningPendingUntil = 0L
            it.settings.saveWakeLog(WakeLog())
            it.settings.saveLedger(Ledger.EMPTY)
            it.settings.geminiQuotaUntil = now + 60_000L // triggers deterministic fallback morning brief without model call
            it.proactiveHost = object : ProactiveHost {
                override fun senses() = Senses(canSpeak = true, headphones = true, inUse = true)
                override fun snapshot() = com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot()
                override fun offerTalk(text: String, shown: String) {}
                override fun offerHandOff(prompt: String) {}
                override fun answer(text: String) {}
            }
        }
        val out = m.wake(WakePlan(now, WakeReason.MORNING))
        assertTrue(out is Outcome.Speak, "morning wake speaks: $out")
        assertTrue(Prompts.MORNING_TALK_RULE in out.prompt && Prompts.DAY_PLAN_COACHING in out.prompt, out.prompt)
    }
}
