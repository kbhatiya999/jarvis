package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core day-planning anchor merging, wall-safe anchor saves, and v19/v18 setHorizon behaviour. */
class DayPlanningPhase2Test {
    private fun fresh(graph: FakeGraph = FakeGraph()): Triple<Jarvis, Memory, Long> {
        val platform = FakePlatform(1_000_000_000_000L + 29_600_000L)
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.inboxWall = true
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
        return Triple(jarvis, m, platform.now)
    }

    private fun connKey(m: Memory) = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}"

    private fun wsWith(
        m: Memory,
        now: Long,
        handshake: Contract.Handshake? = Contract.Handshake(19, 5, Contract.FEATURES.toSet(), now),
        basicsAnchors: List<Basics.Anchor> = emptyList(),
        personAnchors: List<Basics.Anchor> = emptyList(),
        routines: List<JsonObject> = emptyList(),
    ): WorkingSet {
        val basicsPayload = if (basicsAnchors.isEmpty()) null else """{"anchors":${Basics.anchorsToJson(basicsAnchors)}}"""
        val personJson = if (personAnchors.isEmpty()) null else Basics.anchorsToJson(personAnchors)
        val ws = WorkingSet(
            readAt = now, connection = connKey(m), tz = "UTC", ready = true,
            profile = mapOf("name" to "kb", "timezone" to "UTC"),
            intentions = emptyList(),
            sections = JsonObject(mapOf("routines" to JsonArray(routines), "deadlines" to JsonArray(emptyList()), "hurdles" to JsonArray(emptyList()))),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null,
            geminiBy = handshake?.skillVersion?.let { "gemini:$it" },
            basicsPayload = basicsPayload, handshake = handshake, personAnchorsJson = personJson,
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

    @Test fun effectiveAnchorsMergeAndWireIntoDayInput() {
        val (_, m, now) = fresh()
        wsWith(
            m, now,
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Lunch", 12 * 60 + 30, "meal")),
            personAnchors = listOf(Basics.Anchor("Wake", 7 * 60 + 30, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")),
            routines = listOf(row("id" to "r-band", "title" to "Morning stretch", "essential" to true, "time_anchor" to "morning", "vis" to "normal")),
        )
        m.settings.savePhoneAnchors(listOf(Basics.Anchor("Wake", 8 * 60, "wake")))
        m.settings.freeFromHour = 18
        m.settings.sleepHours = 8

        val eff = m.effectiveAnchors()
        assertEquals(8 * 60, eff.first { it.kind == "wake" }.atMin)
        assertEquals(23 * 60, eff.first { it.kind == "sleep" }.atMin)
        assertEquals(12 * 60 + 30, eff.first { it.kind == "meal" }.atMin)

        val input = m.dayInput()!!
        assertEquals(eff, input.anchors)
        assertEquals(18 * 60, input.freeFromMin)
        assertEquals(8, input.sleepHours)
        val morningBlock = input.blocks.single { it.id == "r-band" }
        assertEquals(8 * 60, morningBlock.startMin)
        assertTrue(morningBlock.flexible)
    }

    @Test fun savePhoneAnchorsBehindWallQueuesCaptureAndNeverWritesPersonDirectly() {
        val wallGraph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }
        val (_, mWall, now) = fresh(wallGraph)
        wsWith(mWall, now)
        val anchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep"))

        val msgWall = mWall.savePhoneAnchors(anchors)
        assertTrue("queued" in msgWall, msgWall)
        assertEquals(anchors, mWall.settings.phoneAnchors())
        assertTrue(wallGraph.calls.filter { it.third }.all { WalledGraph.allowed(it.first) })
        assertTrue(wallGraph.calls.any { it.third && it.first == Inbox.STATEMENT })
        assertTrue(mWall.changes.all().any { it.kind == ChangeKind.NOTE && it.target.id == "me" && it.transport == Transport.CAPTURE })
    }

    @Test fun setHorizonOnV19SynthesizesCatalogueItemArmsAlarmAndHidesFuture() = runBlocking<Unit> {
        val (jarvis, m, now) = fresh()
        m.catalogue.value = Catalogue.Saved(
            listOf(CatalogueEntry("t-draft", listOf("Task"), "Draft architecture memo", "Work", "active", horizon = "week", fit = "desk", criticality = 2)),
            now, connKey(m),
        )
        wsWith(m, now, handshake = Contract.Handshake(19, 5, Contract.FEATURES.toSet(), now),
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")))

        val res = m.setHorizon("Draft architecture memo", "today", "evening", Source.TEXT)
        assertTrue(res.ok, res.text)
        val reorg = m.changes.all().single { it.kind == ChangeKind.REORG }
        assertEquals("set_horizon", reorg.values[PhoneChange.OP])
        assertEquals("today", reorg.values[PhoneChange.TO])
        assertEquals("evening", reorg.values["band"])
        assertNotNull(reorg.values[PhoneChange.UNTIL])

        val dl = m.currentWorkingSet()!!.deadlines.single { it.id == "t-draft" }
        assertEquals("today", dl.horizon)
        assertEquals("evening", dl.timeAnchor)
        assertTrue(jarvis.agent.timedReminders.pending().any { it.aboutId == "t-draft" })

        val demote = m.setHorizon("t-draft", "future", null, Source.TEXT)
        assertTrue(demote.ok, demote.text)
        assertTrue(m.currentWorkingSet()!!.deadlines.none { it.id == "t-draft" })
        assertTrue(jarvis.agent.timedReminders.pending().none { it.aboutId == "t-draft" })
    }

    @Test fun setHorizonOnV18DowngradesToNotePlusCaptureAndUpdatesOverlay() = runBlocking<Unit> {
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("cap-v18")) else qr(emptyList()) }
        val (_, m, now) = fresh(graph)
        m.catalogue.value = Catalogue.Saved(
            listOf(CatalogueEntry("t-v18", listOf("Task"), "Pay quarterly tax", "Finance", "active", horizon = "week", fit = "desk")),
            now, connKey(m),
        )
        wsWith(m, now, handshake = Contract.Handshake(18, 5, (Contract.FEATURES - Contract.F_DAY_PLAN).toSet(), now),
            basicsAnchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep")))

        val res = m.setHorizon("Pay quarterly tax", "today", "afternoon", Source.VOICE)
        assertTrue(res.ok, res.text)
        assertTrue(m.changes.all().none { it.kind == ChangeKind.REORG })
        val note = m.changes.all().single { it.kind == ChangeKind.NOTE }
        assertEquals(Transport.CAPTURE, note.transport)
        assertTrue(graph.calls.any { it.third && it.first == Inbox.STATEMENT })
        assertEquals("afternoon", m.currentWorkingSet()!!.deadlines.single { it.id == "t-v18" }.timeAnchor)
    }
}
