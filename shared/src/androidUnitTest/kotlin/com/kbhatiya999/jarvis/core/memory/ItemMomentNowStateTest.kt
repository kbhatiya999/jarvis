package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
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
}
