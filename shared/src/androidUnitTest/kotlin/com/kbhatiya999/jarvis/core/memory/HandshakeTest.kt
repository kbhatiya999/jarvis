package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/7.1 The contract handshake: what the skill writes, what the app reads, what Today says, and which features stay off. */
class HandshakeTest {
    private fun ws(row: Map<String, Any?>) = WorkingSetReader.fromRow(row.mapValues { json(it.value) } + ("ready" to json(1)), 1_000L, "c", "UTC")

    /** 30/7.1 The skill's handshake statement writes the version the app expects, the schema and every feature, and the skill is pinned to that version. */
    @Test fun theSkillWritesTheVersionTheAppExpects() {
        val text = SkillParts.SHAPE_CONTRACT.text
        assertTrue("MERGE (c:Contract {id: 'contract'})" in text && "c.skill_version = ${Contract.EXPECTED_SKILL_VERSION}" in text && "c.schema_version = ${Contract.SCHEMA_VERSION}" in text, text)
        for (f in Contract.FEATURES) assertTrue("'$f'" in text, f)
        assertEquals("17", SkillText.SKILL_VERSION); assertEquals(17, Contract.EXPECTED_SKILL_VERSION) // 41/7.2
        assertTrue(SkillParts.SHAPE_CONTRACT.geminiOnly && SkillParts.ASK_CONTRACT.geminiOnly && SkillParts.Q_CONTRACT_AGE.geminiOnly)
        assertTrue("first write" in SkillParts.ASK_CONTRACT.text && "CONTRACT AGE" in SkillParts.ASK_CONTRACT.text)
    }

    /** 30/7.1 The app reads the node in the working-set read; a graph with no node has no handshake. */
    @Test fun theWorkingSetReadsTheNode() {
        val h = ws(mapOf("contract_skill" to 13, "contract_schema" to 3, "contract_features" to Contract.FEATURES, "contract_ms" to 5_000L)).handshake!!
        assertEquals(13, h.skillVersion); assertEquals(3, h.schemaVersion); assertEquals(Contract.FEATURES.toSet(), h.features); assertEquals(5_000L, h.asOfMs)
        assertNull(ws(emptyMap()).handshake)
        assertTrue("(c:Contract {id: 'contract'})" in WorkingSetReader.QUERY && "contract_skill" in WorkingSetReader.QUERY)
    }

    /** 30/7.1 Today says which version the skill is, and nothing when it is the expected one. */
    @Test fun todaySaysWhichVersion() {
        assertEquals("Your Gemini skill is version 8, the app expects 17: paste it again.", Contract.versionLine(Contract.Handshake(8, 1, emptySet(), null)))
        assertNull(Contract.versionLine(Contract.Handshake(17, 5, Contract.FEATURES.toSet(), null)))
        assertTrue(Contract.versionLine(null)!!.contains("paste it again"))
    }

    /** 30/7.1 A feature that needs a newer skill stays off: with no handshake, or an older skill, or a node that does not list it. */
    @Test fun featuresThatNeedANewerSkillStayOff() {
        for (f in Contract.FEATURES) {
            assertFalse(Contract.supports(null, f), f)
            assertFalse(Contract.supports(Contract.Handshake(8, 1, Contract.FEATURES.toSet(), null), f), "an old skill: $f")
            assertFalse(Contract.supports(Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, 3, emptySet(), null), f), "not listed: $f")
            assertTrue(Contract.supports(Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, 3, Contract.FEATURES.toSet(), null), f), f)
        }
    }

    /** 30/7.1 The unreliable search of Events and Moves for a `by` stamp is gone: the stamp comes from the node. */
    @Test fun theBySearchIsReplaced() {
        assertFalse("STARTS WITH 'gemini:'" in WorkingSetReader.QUERY)
        assertEquals("gemini:12", ws(mapOf("gemini_by" to "gemini:12")).geminiBy)
    }
}
