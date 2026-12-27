package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.ItemMoment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 145/40.145 Ensures nowState and NowBriefUseCase gate passed moments and keep firm/slipping items. */
class ItemMomentNowStateTest {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    @Test fun nowStateAndBriefGatePassedSoupAndPromoteFirmBill() {
        val seedPlatform = FakePlatform(0L)
        val probe = Jarvis.fresh(seedPlatform)
        val nowMs = probe.agent.clock.parseLocal("2026-12-28T00:45")!!
        val soupDue = probe.agent.clock.parseLocal("2026-12-27T19:00")!!
        val billDue = probe.agent.clock.parseLocal("2026-12-26T23:59")!!
        val slipDue = probe.agent.clock.parseLocal("2026-12-27T12:00")!!

        val jarvis = Jarvis.fresh(FakePlatform(nowMs))
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"
                neo4jDatabase = "neo4j"
                neo4jUser = "neo4j"
                neo4jPassword = "pw"
                graphReady = true
            }
        }
        val deadlines = JsonArray(
            listOf(
                buildJsonObject {
                    put("id", JsonPrimitive("d-soup"))
                    put("title", JsonPrimitive("Make soup today"))
                    put("due_ms", JsonPrimitive(soupDue))
                    put("hard", JsonPrimitive(false))
                    put("vis", JsonPrimitive("normal"))
                    put("horizon", JsonPrimitive("today"))
                    put("due_kind", JsonPrimitive("soft"))
                },
                buildJsonObject {
                    put("id", JsonPrimitive("d-bill"))
                    put("title", JsonPrimitive("Pay electricity bill"))
                    put("due_ms", JsonPrimitive(billDue))
                    put("hard", JsonPrimitive(true))
                    put("vis", JsonPrimitive("normal"))
                    put("horizon", JsonPrimitive("today"))
                    put("due_kind", JsonPrimitive("hard"))
                },
                buildJsonObject {
                    put("id", JsonPrimitive("d-tax"))
                    put("title", JsonPrimitive("File tax form"))
                    put("due_ms", JsonPrimitive(slipDue))
                    put("hard", JsonPrimitive(true))
                    put("vis", JsonPrimitive("normal"))
                    put("horizon", JsonPrimitive("today"))
                    put("due_kind", JsonPrimitive("hard"))
                },
            ),
        )
        m.workingSet.value = WorkingSet(
            readAt = nowMs,
            connection = conn,
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = JsonObject(mapOf("deadlines" to deadlines)),
            handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, Contract.FEATURES.toSet(), nowMs),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = "gemini:24",
        )
        m.catalogue.value = Catalogue.Saved(
            readAt = nowMs,
            connection = conn,
            items = listOf(
                CatalogueEntry("d-soup", listOf("Task"), "Make soup today", null, "active", dueMs = soupDue, dueKind = "soft", horizon = "today"),
                CatalogueEntry("d-bill", listOf("Task"), "Pay electricity bill", null, "active", dueMs = billDue, dueKind = "hard", horizon = "today", isBill = true),
                CatalogueEntry("d-tax", listOf("Task"), "File tax form", null, "active", dueMs = slipDue, dueKind = "hard", horizon = "today"),
            ),
        )

        val state = m.nowState()
        assertNotNull(state.primary)
        assertFalse("soup" in state.primary!!.title.lowercase(), "passed soup must not be NowState primary")
        assertTrue(state.alternates.none { "soup" in it.title.lowercase() }, "passed soup must not be in alternates")
        assertEquals("Pay electricity bill", state.primary!!.title)

        val brief = m.nowBrief(privateAllowed = true)
        assertNotNull(brief)
        assertFalse("soup" in brief.lowercase(), "passed soup must not appear in NowBrief")
        assertTrue("Pay electricity bill" in brief)
        assertTrue("File tax form" in brief)
    }

    @Test fun plannedNudgeUsesItemDateAndSkipsPassedMeal() {
        val probe = Jarvis.fresh(FakePlatform(0L))
        val clock = probe.agent.clock
        val nowMs = clock.parseLocal("2026-12-28T00:45")!!
        val soupDue = clock.parseLocal("2026-12-27T19:00")!!
        val billDue = clock.parseLocal("2026-12-26T23:59")!!
        val stepToday = clock.parseLocal("2026-12-28T09:00")!!
        val lunchNow = clock.parseLocal("2026-12-28T16:00")!!
        val lunchDue = clock.parseLocal("2026-12-28T13:00")!!
        val lunchStep = clock.parseLocal("2026-12-28T16:30")!!

        val deadlines = JsonArray(
            listOf(
                buildJsonObject {
                    put("id", JsonPrimitive("d-soup"))
                    put("title", JsonPrimitive("Make soothing tomato soup"))
                    put("due_ms", JsonPrimitive(soupDue))
                    put("hard", JsonPrimitive(false))
                    put("vis", JsonPrimitive("normal"))
                    put("horizon", JsonPrimitive("today"))
                    put("due_kind", JsonPrimitive("soft"))
                },
                buildJsonObject {
                    put("id", JsonPrimitive("d-bill"))
                    put("title", JsonPrimitive("Pay electricity bill"))
                    put("due_ms", JsonPrimitive(billDue))
                    put("hard", JsonPrimitive(true))
                    put("vis", JsonPrimitive("normal"))
                    put("horizon", JsonPrimitive("today"))
                    put("due_kind", JsonPrimitive("hard"))
                },
            ),
        )
        val ws = WorkingSet(
            readAt = nowMs,
            connection = conn,
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = listOf(
                Intention("d-soup", "Make soothing tomato soup", stepToday, moveId = "m-soup"),
                Intention("c-bfast", "Make warm oats breakfast", stepToday, moveId = "m-bfast"),
                Intention("d-bill", "Pay electricity bill", stepToday, moveId = "m-bill"),
            ),
            sections = JsonObject(mapOf("deadlines" to deadlines)),
            handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, Contract.FEATURES.toSet(), nowMs),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = "gemini:24",
        )
        val catById = mapOf(
            "d-soup" to CatalogueEntry("d-soup", listOf("Task"), "Make soothing tomato soup", null, "active", dueMs = soupDue, dueKind = "soft", horizon = "today"),
            "c-bfast" to CatalogueEntry("c-bfast", listOf("Task"), "Make warm oats breakfast", null, "active", dueMs = soupDue, dueKind = "soft", horizon = "today"),
            "d-bill" to CatalogueEntry("d-bill", listOf("Task"), "Pay electricity bill", null, "active", dueMs = billDue, dueKind = "hard", horizon = "today", isBill = true),
        )

        val steps = WakeCandidates.steps(ws, emptyList(), nowMs, emptyList(), emptySet(), emptyList(), Ledger.EMPTY, catById = catById, clock = clock)
        assertEquals(listOf("d-bill"), steps.map { it.aboutId })

        val plan = WakePlanner.next(nowMs, ws, WakeRules(enabled = true, quietHours = false, floor = false), WakeLog(), 0L, 0L, clock, catById = catById)
        assertNotNull(plan)
        assertEquals(WakeReason.PLANNED, plan.reason)
        assertEquals("d-bill", plan.aboutId)

        val billEntry = WakeCandidates.Entry(
            SpeakPolicy.Candidate("d-bill", SpeakPolicy.Origin.STEP, 2, stepToday, "Pay electricity bill"),
            intention = ws.intentions.first { it.aboutId == "d-bill" },
        )
        val desc = WakeSituation.describe(
            plan = plan,
            ws = ws,
            now = nowMs,
            clock = clock,
            senses = null,
            pendingHandOffs = emptyList(),
            log = WakeLog(),
            spoken = listOf(billEntry),
            offered = listOf(
                WakeCandidates.Entry(
                    SpeakPolicy.Candidate("d-bill", SpeakPolicy.Origin.STEP, 2, stepToday, "Pay electricity bill"),
                    intention = ws.intentions.first { it.aboutId == "d-bill" },
                ),
            ),
        )
        assertTrue(clock.describe(billDue) in desc, "WakeSituation must describe the item's date, not the step's")
        assertFalse(clock.describe(stepToday) in desc, "WakeSituation must not substitute the step's time for the item's date")

        val lunchWs = ws.copy(
            intentions = listOf(Intention("d-lunch", "Have lunch with Sam", lunchStep, moveId = "m-lunch")),
            sections = JsonObject(
                mapOf(
                    "deadlines" to JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("d-lunch"))
                                put("title", JsonPrimitive("Have lunch with Sam"))
                                put("due_ms", JsonPrimitive(lunchDue))
                                put("hard", JsonPrimitive(false))
                                put("vis", JsonPrimitive("normal"))
                                put("horizon", JsonPrimitive("today"))
                                put("due_kind", JsonPrimitive("soft"))
                            },
                        ),
                    ),
                ),
            ),
        )
        val lunchSteps = WakeCandidates.steps(lunchWs, emptyList(), lunchNow, emptyList(), emptySet(), emptyList(), Ledger.EMPTY, clock = clock)
        assertEquals(listOf("d-lunch"), lunchSteps.map { it.aboutId })

        // 148/1.2 On QUIET items, keep steps when isOwn or when the step's local date is after the item's date.
        val quietNow = clock.parseLocal("2026-12-28T09:00")!!
        val quietItemDue = clock.parseLocal("2026-12-27T10:00")!!
        val quietStepSameDay = clock.parseLocal("2026-12-27T22:00")!!
        val quietStepNextDay = clock.parseLocal("2026-12-28T10:00")!!
        val quietWs = ws.copy(
            intentions = listOf(
                Intention("q-same", "Sort photos", quietStepSameDay, moveId = "m-q1", by = "gemini:24"),
                Intention("q-next", "Sort books", quietStepNextDay, moveId = "m-q2", by = "gemini:24"),
                Intention("q-own", "Sort receipts", quietStepSameDay, moveId = "m-q3", action = "remind", by = Contract.PHONE_BY),
            ),
            sections = JsonObject(
                mapOf(
                    "deadlines" to JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("q-same")); put("title", JsonPrimitive("Sort photos"))
                                put("due_ms", JsonPrimitive(quietItemDue)); put("hard", JsonPrimitive(false))
                                put("vis", JsonPrimitive("normal")); put("horizon", JsonPrimitive("today")); put("due_kind", JsonPrimitive("soft"))
                            },
                            buildJsonObject {
                                put("id", JsonPrimitive("q-next")); put("title", JsonPrimitive("Sort books"))
                                put("due_ms", JsonPrimitive(quietItemDue)); put("hard", JsonPrimitive(false))
                                put("vis", JsonPrimitive("normal")); put("horizon", JsonPrimitive("today")); put("due_kind", JsonPrimitive("soft"))
                            },
                            buildJsonObject {
                                put("id", JsonPrimitive("q-own")); put("title", JsonPrimitive("Sort receipts"))
                                put("due_ms", JsonPrimitive(quietItemDue)); put("hard", JsonPrimitive(false))
                                put("vis", JsonPrimitive("normal")); put("horizon", JsonPrimitive("today")); put("due_kind", JsonPrimitive("soft"))
                            },
                        ),
                    ),
                ),
            ),
        )
        val quietSteps = WakeCandidates.steps(quietWs, emptyList(), quietNow, emptyList(), emptySet(), emptyList(), Ledger.EMPTY, clock = clock)
        assertEquals(listOf("q-next", "q-own"), quietSteps.map { it.aboutId })
    }

    @Test fun ownStepTimedAfterADoneStillRings() {
        val clock = Jarvis.fresh(FakePlatform(0L)).agent.clock
        val doneAt = clock.parseLocal("2026-12-28T10:00")!!
        val hold = ItemMoment.Hold("2026-12-28", doneAtMs = doneAt)
        fun allows(at: String, isOwn: Boolean) = ItemMomentGate.allowsStep(
            Intention("d-plants", "Water the plants", clock.parseLocal(at)!!), null, null, clock, doneAt, isOwn, hold = hold,
        )
        assertTrue(allows("2026-12-28T18:00", isOwn = true))
        assertFalse(allows("2026-12-28T18:00", isOwn = false))
        assertFalse(allows("2026-12-28T09:00", isOwn = true))
        assertTrue(allows("2026-12-29T09:00", isOwn = false))
    }
}
