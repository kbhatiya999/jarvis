package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 31/1.1 The kind checks: seven more `ContractCheck` specs (counts only), each one `MATCH` shared by the working set's count and the live integrity list, in the findings and the one health line.
 * The live counts of 2 Dec 2026 were 2, 9, 4, 15, 17, 1 and 4 (read-only, in handover 31).
 */
class KindChecksTest {
    private val kinds = listOf(
        ContractCheck.REMINDER_AS_DEADLINE, ContractCheck.FORMING_NO_SCHEDULE, ContractCheck.KIND_HOME_WRONG, ContractCheck.PROJECT_NO_TASK,
        ContractCheck.PROJECT_NO_DATE, ContractCheck.STUCK_HARD, ContractCheck.ARCHIVED_STILL_ACTIVE,
    )

    @Test fun theChecksOnlyReadAndSelectNoText() {
        val all = kinds.joinToString(" ") { k -> ContractCheck.specs.first { it.key == k }.match }
        for (w in listOf("SET ", "CREATE", "MERGE", "DELETE", "REMOVE", "n.title", "n.body")) assertTrue(w !in all, "no `$w`")
    }

    @Test fun theStuckCheckAndTheStuckCardShareOneRule() {
        val m = ContractCheck.specs.first { it.key == ContractCheck.STUCK_HARD }.match
        assertTrue("P${ContractCheck.STUCK_PASSED_DAYS}D" in m && "<= ${ContractCheck.STUCK_MAX_CRITICALITY}" in m)
        assertTrue("nudge_" !in m) // 86/0.4 raises are counted on the phone
    }

}
