package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContractTest {
    private val skill = SkillParts.ALL.joinToString("\n") { it.text }
    private val t0 = 1_800_000_000_000L
    private fun inSkill(list: List<String>) = list.joinToString("|") in skill

    @Test fun everyContractListMatchesSkillTextAndStampFormat() {
        for (list in listOf(
            Contract.WANT_STATUSES, Contract.DUE_KINDS, Contract.EVENT_TYPES,
            Contract.MOVE_ACTIONS, Contract.MOVE_ORIGINS, Contract.MOVE_OUTCOMES,
            Contract.CAPTURE_STATUSES, Contract.PHONE_CHANGE_STATUSES, Contract.PHONE_CHANGE_KINDS,
        )) assertTrue(inSkill(list), list.toString())
        assertTrue(Contract.CLOSING_RESULTS.all { it in Contract.EVENT_TYPES })
        assertTrue("by: {{BY}}" in skill && "'${Contract.PHONE_BY}'" in skill)
        assertTrue(Contract.isGeminiBy("gemini:11"))
        assertFalse(Contract.isGeminiBy("gemini:") || Contract.isGeminiBy("phone") || Contract.isGeminiBy(null))
        assertEquals(11, Contract.geminiVersion("gemini:11"))
        assertNull(Contract.geminiVersion("phone"))
    }

    @Test fun liveChecksAndWorkingSetCountsShareOneMatchAndSelectNoText() {
        assertEquals(ContractCheck.specs.size, IntegrityChecks.contract.size)
        for ((spec, check) in ContractCheck.specs.zip(IntegrityChecks.contract)) {
            assertEquals("${spec.match} RETURN n.id AS id", check.cypher, spec.key)
            assertTrue("CALL { ${spec.match} RETURN count(n) AS ${spec.column} }" in WorkingSetReader.QUERY, spec.key)
            assertTrue("RETURN" !in spec.match && spec.match.startsWith("MATCH"), spec.key)
        }
        val counts = ContractCheck.countCalls() + ContractCheck.columns()
        assertTrue("n.text" !in counts && "n.title" !in counts && "n.body" !in counts && "transcript" !in counts)
        val unknownRule = ContractCheck.specs.first { it.key == ContractCheck.UNKNOWN_CAPTURE_STATUS }.match
        for (s in Contract.CAPTURE_STATUSES) assertTrue("'$s'" in unknownRule)
        assertFalse("'sorted'" in unknownRule)
    }

    @Test fun unstampedStepAtAskedMinuteIsNotAConflict() {
        fun base(step: Intention) = WorkingSet(
            readAt = t0, connection = "c", tz = "UTC", ready = true, profile = emptyMap(), intentions = listOf(step),
            sections = JsonObject(emptyMap()), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        val asked = t0 + 3_600_000L
        val later = PhoneChange("c1", t0, ChangeKind.LATER, ChangeTarget("w1", "x", "T"), mapOf(PhoneChange.UNTIL to asked.toString()), "why", "today")
        assertTrue(Overlay.apply(base(Intention("w1", "Call", asked + 5_000, "remind", "r", "m9", "normal", null, createdMs = t0 + 1_000)), listOf(later), t0).conflicts.isEmpty())
        assertEquals(setOf("c1"), Overlay.apply(base(Intention("w1", "Call", asked + 2 * 60_000L, "remind", "r", "m9", "normal", null, createdMs = t0 + 1_000)), listOf(later), t0).conflicts)
        assertTrue(Overlay.apply(base(Intention("w1", "Call", asked, "remind", "r", "m9", "normal", "gemini:11", createdMs = t0 + 1_000)), listOf(later), t0).conflicts.isEmpty())
    }
}
