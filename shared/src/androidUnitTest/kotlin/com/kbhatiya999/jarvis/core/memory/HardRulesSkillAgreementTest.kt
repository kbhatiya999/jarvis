package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 123/1.1 Verifies that the Gemini skill text ([SkillParts]) agrees with every hard GTD/PARA rule, cap,
 * bucket, visibility rule and vocabulary defined once in [HardRules] (in the `domain` module).
 * The skill text itself is hashed and pasted into Gemini, so these tests pin agreement without editing its bytes.
 */
class HardRulesSkillAgreementTest {
    private val skill = SkillParts.ALL.joinToString("\n") { it.text }

    private fun numberWord(n: Int): String = when (n) {
        2 -> "two"
        3 -> "three"
        else -> n.toString()
    }

    @Test fun capsAndThresholdsMatchSkillText() {
        assertTrue(
            "check ${HardRules.ACTIVE_PROJECT_CAP} active Projects cap first" in SkillParts.SHAPE_FILE_PROJECT.text,
            "SHAPE_FILE_PROJECT active project cap",
        )
        assertTrue(
            "more than ${HardRules.ACTIVE_PROJECT_CAP} active Projects" in SkillParts.CHARTER_CLEANSE.text,
            "CHARTER_CLEANSE active project cap",
        )
        assertTrue(
            "active Project trims to <= ${HardRules.ACTIVE_PROJECT_CAP}" in SkillParts.ASK_AUDIT.text,
            "ASK_AUDIT active project cap",
        )
        assertTrue(
            "active_projects > ${HardRules.ACTIVE_PROJECT_CAP} AS over_project_cap" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT active project cap",
        )
        assertTrue(
            "pushed back ${HardRules.NEGLECT_THRESHOLD} or more times" in SkillParts.GRAPH_ASK.text,
            "GRAPH_ASK neglect threshold",
        )
        assertTrue(
            "pushed back ${HardRules.NEGLECT_THRESHOLD} or more times" in SkillParts.CHARTER_CLEANSE.text,
            "CHARTER_CLEANSE neglect threshold",
        )
        assertTrue(
            "else ${numberWord(HardRules.DEFAULT_STEP_WINDOW_HOURS)} hours on" in SkillParts.CHARTER_PLAN.text,
            "CHARTER_PLAN default step window hours",
        )
        assertTrue(
            "duration('P${HardRules.STALE_INBOX_DAYS}D')" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT stale_inbox_notes days",
        )
        assertTrue(
            "duration('P${HardRules.STUCK_PASSED_DAYS}D')" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT zombie_deadlines days",
        )
        assertTrue(
            "duration('P${HardRules.STALE_WAITING_DAYS}D')" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT stale_waiting days",
        )
        assertTrue(
            "duration('P${HardRules.DEAD_ROUTINE_MONTH_DAYS}D') ELSE duration('P${HardRules.DEAD_ROUTINE_DAYS}D')" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT dead_routines windows",
        )
        assertTrue(
            "duration('P${HardRules.FRESH_DAYS}D')" in SkillParts.Q_FRESH.text,
            "Q_FRESH lookback days",
        )
        assertTrue(
            "when ${numberWord(HardRules.STEP_LOAD_PER_HOUR)} are already planned in its hour" in SkillParts.CHARTER_PLAN.text,
            "CHARTER_PLAN step load per hour",
        )
        assertTrue(
            "steps >= ${HardRules.STEP_LOAD_PER_HOUR}" in SkillParts.Q_STEP_LOAD.text,
            "Q_STEP_LOAD step load per hour",
        )
        assertTrue(
            "offered for ${HardRules.UNDO_WINDOW_DAYS} days" in SkillParts.CHARTER_REORG.text,
            "CHARTER_REORG undo window days",
        )
        assertTrue(
            "repeat_times (up to ${HardRules.MAX_REPEAT_TIMES})" in SkillParts.HOST_EDIT,
            "HOST_EDIT max repeat times",
        )
        assertTrue(
            "LIMIT ${HardRules.REORG_MAX_IDS}" in SkillParts.Q_WAITING.text,
            "Q_WAITING limit matches REORG_MAX_IDS",
        )
        assertTrue(
            "[..${HardRules.REORG_MAX_IDS}] AS stalled_projects" in SkillParts.Q_AUDIT.text,
            "Q_AUDIT stalled_projects cap matches REORG_MAX_IDS",
        )
        assertTrue(
            "older than ${HardRules.GEMINI_BASICS_REFRESH_HOURS} hours" in SkillParts.ASK_BASICS.text,
            "ASK_BASICS refresh hours",
        )
        assertTrue(
            "at most ${HardRules.BASICS_MAX_PAYLOAD_CHARS} characters" in SkillParts.GRAPH_BASICS.text,
            "GRAPH_BASICS payload max chars",
        )
        // T57 (145/11.1, 145/11.2): Gemini filing reads 6,000 chars of up to 20 talks per turn;
        // HardRules.MAX_CAPTURES_PER_BATCH (50) governs Offload.BATCH_50 handover bundles.
        assertTrue(
            "up to 20 per turn" in SkillParts.FILING_CAPTURES.text &&
                "LIMIT 20" in SkillParts.Q_CAPTURES.text,
            "captures filing turn cap (20 per turn)",
        )
        assertTrue(
            "oldest ${HardRules.MAX_PHONE_CHANGES_PER_BATCH}" in SkillParts.FILING_PHONE_CHANGES.text &&
                "LIMIT ${HardRules.MAX_PHONE_CHANGES_PER_BATCH}" in SkillParts.Q_PHONE_CHANGES.text,
            "phone changes batch cap",
        )
    }

    @Test fun stalledProjectRuleMatchesSkillAndDomain() {
        val kinds = HardRules.STALLED_PROJECT_TASK_KINDS.joinToString(" OR ") { "t:$it" }
        val statuses = Contract.cypherList(HardRules.STALLED_PROJECT_OPEN_STATUSES)
        val expected = "($kinds) AND t.status IN $statuses"
        assertTrue(expected in SkillParts.Q_AUDIT.text, "Q_AUDIT stalled_projects rule: $expected")
        assertTrue(expected in ContractCheck.specs.first { it.key == ContractCheck.PROJECT_NO_TASK }.match, "ContractCheck PROJECT_NO_TASK rule")
        assertTrue(HardRules.isProjectStalled(hasOpenChildTaskOrRoutine = false))
        assertFalse(HardRules.isProjectStalled(hasOpenChildTaskOrRoutine = true))
    }

    @Test fun bucketsAndContextsMatchSkillText() {
        assertTrue(
            "horizon ${HardRules.HORIZONS.joinToString("|")}" in SkillParts.GRAPH_ASK.text,
            "GRAPH_ASK horizons",
        )
        assertTrue(
            "horizon ${HardRules.HORIZONS.joinToString("|")}" in SkillParts.GRAPH_PHONE_CHANGE.text,
            "GRAPH_PHONE_CHANGE horizons",
        )
        assertTrue(
            "fit ${HardRules.GTD_CONTEXTS.joinToString("|")}" in SkillParts.GRAPH_ACTING.text,
            "GRAPH_ACTING GTD contexts",
        )
        assertTrue(
            "band (${HardRules.TIME_ANCHORS.joinToString("|")})" in SkillParts.GRAPH_PHONE_CHANGE.text,
            "GRAPH_PHONE_CHANGE time_anchor bands",
        )
    }

    @Test fun visibilityAndSecretHandlingMatchSkillText() {
        assertTrue(
            "visibility on every node: ${HardRules.VISIBILITIES.joinToString(", ")}" in SkillParts.GRAPH_VISIBILITY.text,
            "GRAPH_VISIBILITY levels",
        )
        val autoCompact = HardRules.AUTONOMOUS_READ_VISIBILITIES.joinToString(",", "[", "]") { "'$it'" }
        assertTrue(
            "visibility IN $autoCompact" in SkillParts.Q_TODAY_3.text,
            "Q_TODAY_3 autonomous read visibilities",
        )
        assertTrue(
            "visibility = '${HardRules.THIRD_PARTY_VISIBILITIES.single()}'" in SkillParts.THIRD_PARTY,
            "THIRD_PARTY restricts to normal only",
        )
        assertTrue(
            "'${HardRules.SECRET_REDACTED}'" in SkillParts.GRAPH_VISIBILITY.text,
            "GRAPH_VISIBILITY secret redaction placeholder",
        )
    }

    @Test fun vocabulariesMatchSkillText() {
        assertTrue(HardRules.WANT_STATUSES.joinToString("|") in skill, "WANT_STATUSES")
        assertTrue(HardRules.DUE_KINDS.joinToString("|") in skill, "DUE_KINDS")
        assertTrue("criticality ${HardRules.CRITICALITY.first}-${HardRules.CRITICALITY.last}" in skill, "CRITICALITY")
        assertTrue(HardRules.EVENT_TYPES.joinToString("|") in skill, "EVENT_TYPES")
        assertTrue(HardRules.REPEAT_VALUES.joinToString("|") in skill, "REPEAT_VALUES")
        assertTrue(
            HardRules.NOTE_KINDS.joinToString(" | ") { "'$it'" } in SkillParts.GRAPH_NOTES.text,
            "NOTE_KINDS",
        )
        assertTrue(HardRules.MOVE_ACTIONS.joinToString("|") in skill, "MOVE_ACTIONS")
        assertTrue(HardRules.MOVE_ORIGINS.joinToString("|") in skill, "MOVE_ORIGINS")
        assertTrue(HardRules.MOVE_OUTCOMES.joinToString("|") in skill, "MOVE_OUTCOMES")
        assertTrue(HardRules.CAPTURE_STATUSES.joinToString("|") in skill, "CAPTURE_STATUSES")
        assertTrue(HardRules.PHONE_CHANGE_STATUSES.joinToString("|") in skill, "PHONE_CHANGE_STATUSES")
        assertTrue(HardRules.PHONE_CHANGE_KINDS.joinToString("|") in skill, "PHONE_CHANGE_KINDS")
        assertTrue(
            HardRules.EXPERIENCE_KINDS.joinToString("|") { "'$it'" } in SkillParts.GRAPH_V6.text,
            "EXPERIENCE_KINDS",
        )
        assertTrue(
            HardRules.RESOLUTION_STATUSES.joinToString("|") { "'$it'" } in SkillParts.GRAPH_V6.text,
            "RESOLUTION_STATUSES",
        )
        assertEquals(HardRules.ACTIVE_PROJECT_CAP, ParaHealth.ACTIVE_PROJECT_CAP)
        assertEquals(HardRules.NEGLECT_THRESHOLD, Neglect.DEFAULT_THRESHOLD)
        assertEquals(HardRules.MAX_REPEAT_TIMES, ReminderFollowUp.MAX_REPEATS)
        assertEquals(HardRules.REORG_MAX_IDS, ReorgRequest.MAX_IDS)
        assertEquals(HardRules.GEMINI_BASICS_REFRESH_HOURS, Basics.GEMINI_REFRESH_HOURS)
        assertEquals(HardRules.SECRET_REDACTED, MemoryConvert.REDACTED)
        assertEquals(HardRules.HORIZONS.toSet(), TieredWall.ALLOWED_HORIZONS)
        assertEquals(HardRules.GTD_CONTEXTS.toSet(), TieredWall.ALLOWED_FITS)
    }
}
