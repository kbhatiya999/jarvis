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

    @Test fun theKindChecksComeAfterTheContractOnesInOrderAndEachIsOneMatch() {
        assertEquals(ContractCheck.KIND_KEYS, kinds)
        assertEquals(kinds, ContractCheck.specs.map { it.key }.takeLast(kinds.size))
        for (k in kinds) {
            val spec = ContractCheck.specs.first { it.key == k }
            assertTrue(spec.match.startsWith("MATCH") && "RETURN" !in spec.match, k)
            assertTrue("CALL { ${spec.match} RETURN count(n) AS ${spec.column} }" in com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.QUERY, "$k is counted in the read")
            assertTrue(IntegrityChecks.contract.any { it.cypher == spec.idCypher }, "$k is a live check with ids")
        }
    }

    @Test fun theChecksOnlyReadAndSelectNoText() {
        val all = kinds.joinToString(" ") { k -> ContractCheck.specs.first { it.key == k }.match }
        for (w in listOf("SET ", "CREATE", "MERGE", "DELETE", "REMOVE", "n.title", "n.body")) assertTrue(w !in all, "no `$w`")
    }

    @Test fun theStuckCheckAndTheStuckCardShareOneRule() {
        val m = ContractCheck.specs.first { it.key == ContractCheck.STUCK_HARD }.match
        assertTrue("P${ContractCheck.STUCK_PASSED_DAYS}D" in m && ">= ${ContractCheck.STUCK_RAISES}" in m && "<= ${ContractCheck.STUCK_MAX_CRITICALITY}" in m)
        assertTrue("'nudge_ignored', 'nudge_snoozed'" in m)
    }

    @Test fun theReminderRuleIsAHardDeadlineWithinAnHourOfItsCreation() {
        val m = ContractCheck.specs.first { it.key == ContractCheck.REMINDER_AS_DEADLINE }.match
        assertTrue("n.due_kind = 'hard'" in m && "n.due_at <= n.created_at + duration('PT1H')" in m)
    }

    @Test fun theCountsComeFromTheRowAndTheLineNamesThem() {
        val row = mapOf(
            "c_reminder_as_deadline" to JsonPrimitive(2), "c_forming_no_schedule" to JsonPrimitive(9), "c_kind_home_wrong" to JsonPrimitive(4), "c_project_no_task" to JsonPrimitive(15),
            "c_project_no_date" to JsonPrimitive(17), "c_stuck_hard" to JsonPrimitive(1), "c_archived_still_active" to JsonPrimitive(4),
        )
        val c = ContractCheck.fromRow(row)!!
        assertEquals(ContractCounts(reminderAsDeadline = 2, formingNoSchedule = 9, kindHomeWrong = 4, projectNoTask = 15, projectNoDate = 17, stuckHard = 1, archivedStillActive = 4), c)
        assertEquals(
            "Memory health: 2 reminders written as hard deadlines, 9 forming routines with no schedule, 4 tasks or protocols with a home that is not PARA, 15 projects with no open task, 17 projects with no date, " +
                "1 hard deadlines that keep coming back, 4 archived items still active or holding steps",
            ContractCheck.line(c, "gemini:12"),
        )
        assertEquals("Memory health: all clear", ContractCheck.line(ContractCounts(), "gemini:12"))
    }
}
