package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** 30/2.2 How many nodes break each rule of the [Contract] right now (counts only: no id, no text ever leaves the graph for this). */
data class ContractCounts(
    val stepsPastWindow: Int = 0,
    val staleNudges: Int = 0,
    val pendingHolds: Int = 0,
    val unknownCaptureStatus: Int = 0,
    val unstampedRecent: Int = 0,
    val hardNoStep: Int = 0,
    val routinesNoWindow: Int = 0,
    /** 31/1.1 The kind checks (see [ContractCheck.KIND_KEYS]). */
    val reminderAsDeadline: Int = 0,
    val formingNoSchedule: Int = 0,
    val kindHomeWrong: Int = 0,
    val projectNoTask: Int = 0,
    val projectNoDate: Int = 0,
    val stuckHard: Int = 0,
    val archivedStillActive: Int = 0,
) {
    operator fun get(key: String): Int = when (key) {
        ContractCheck.STEPS_PAST_WINDOW -> stepsPastWindow
        ContractCheck.STALE_NUDGES -> staleNudges
        ContractCheck.PENDING_HOLDS -> pendingHolds
        ContractCheck.UNKNOWN_CAPTURE_STATUS -> unknownCaptureStatus
        ContractCheck.UNSTAMPED_RECENT -> unstampedRecent
        ContractCheck.HARD_NO_STEP -> hardNoStep
        ContractCheck.ROUTINES_NO_WINDOW -> routinesNoWindow
        ContractCheck.REMINDER_AS_DEADLINE -> reminderAsDeadline
        ContractCheck.FORMING_NO_SCHEDULE -> formingNoSchedule
        ContractCheck.KIND_HOME_WRONG -> kindHomeWrong
        ContractCheck.PROJECT_NO_TASK -> projectNoTask
        ContractCheck.PROJECT_NO_DATE -> projectNoDate
        ContractCheck.STUCK_HARD -> stuckHard
        ContractCheck.ARCHIVED_STILL_ACTIVE -> archivedStillActive
        else -> 0
    }
}

/**
 * 30/2.2 The conformance read: one [Spec] per rule, each written once as the `MATCH` that finds the nodes that break it. The same text is the working set's counts (a `CALL` per spec, [countCalls]) and the
 * live integrity check ([IntegrityChecks.contract], which returns the ids), so the number on Today and the list a person can ask for cannot disagree. [findings] and [line] are pure.
 * The rules are measured, not enforced: nothing here writes.
 */
object ContractCheck {
    const val STEPS_PAST_WINDOW = "steps_past_window"
    const val STALE_NUDGES = "stale_nudges"
    const val PENDING_HOLDS = "pending_holds"
    const val UNKNOWN_CAPTURE_STATUS = "unknown_capture_status"
    const val UNSTAMPED_RECENT = "unstamped_recent"
    const val HARD_NO_STEP = "hard_no_step"
    const val ROUTINES_NO_WINDOW = "routines_no_window"

    /** 31/1.1 The kind checks: is a thing the kind it says it is, and does it live where the structure says. */
    const val REMINDER_AS_DEADLINE = "reminder_as_deadline"
    const val FORMING_NO_SCHEDULE = "forming_no_schedule"
    const val KIND_HOME_WRONG = "kind_home_wrong"
    const val PROJECT_NO_TASK = "project_no_task"
    const val PROJECT_NO_DATE = "project_no_date"
    const val STUCK_HARD = "stuck_hard"
    const val ARCHIVED_STILL_ACTIVE = "archived_still_active"

    /** 31/1.1 The keys of the kind checks, in order: the PARA screen reads them as badges ([ParaTree.Badge]). */
    val KIND_KEYS = listOf(REMINDER_AS_DEADLINE, FORMING_NO_SCHEDULE, KIND_HOME_WRONG, PROJECT_NO_TASK, PROJECT_NO_DATE, STUCK_HARD, ARCHIVED_STILL_ACTIVE)

    /** 31/1.2 A hard deadline is stuck when it passed this long ago, or was raised [STUCK_RAISES] times with no real answer in this many days (and is not critical): the Stuck card and [STUCK_HARD] share it. */
    const val STUCK_PASSED_DAYS = HardRules.STUCK_PASSED_DAYS
    const val STUCK_RAISES = HardRules.STUCK_RAISES
    const val STUCK_MAX_CRITICALITY = HardRules.STUCK_MAX_CRITICALITY

    /** [match] binds the node as `n` and ends with its `WHERE`; [phrase] says it for Today with the count in front ("steps past their time"). */
    class Spec(val key: String, val label: String, val phrase: String, val match: String) {
        /** The count column in the working set's row. */
        val column get() = "c_$key"

        /** The check as the integrity list runs it: the ids of what breaks the rule (zero rows on a healthy graph). */
        val idCypher get() = "$match RETURN n.id AS id"
    }

    /** A pending step is past its window when `window_end` (the latest useful time, written by a later skill) or, without it, two hours after `due_at` has passed. */
    const val DEFAULT_WINDOW_HOURS = HardRules.DEFAULT_STEP_WINDOW_HOURS

    val specs: List<Spec> = listOf(
        Spec(
            STEPS_PAST_WINDOW, "pending steps are past their window", "steps past their time",
            "MATCH (n:Want) WHERE n.next_nudge_at IS :: ZONED DATETIME AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.window_end, n.next_nudge_at + duration('PT${DEFAULT_WINDOW_HOURS}H')) < datetime()",
        ),
        Spec(
            STALE_NUDGES, "a next_nudge_at in the past with no pending step", "stale nudges",
            "MATCH (n:Want) WHERE n.next_nudge_at < datetime() AND NOT (n)-[:IN]->(:Archive)",
        ),
        Spec(
            PENDING_HOLDS, "a hold is still pending (a silence is never raised, so it never closes)", "pending holds",
            "MATCH (n:Event) WHERE false",
        ),
        Spec(
            UNKNOWN_CAPTURE_STATUS, "a Capture has a status the skill does not know", "captures with a status the skill does not know",
            "MATCH (n:Capture) WHERE NOT coalesce(n.status, '') IN ${Contract.cypherList(Contract.CAPTURE_STATUSES)}",
        ),
        Spec(
            UNSTAMPED_RECENT, "an Event of the last 7 days has no by", "recent writes with no stamp",
            "MATCH (n:Event) WHERE n.by IS NULL AND n.converted_from IS NULL AND n.at >= datetime() - duration('P7D')",
        ),
        Spec(
            // The skill's own SLIPPING conditions, so "slipping" means one thing on both sides.
            HARD_NO_STEP, "a hard deadline is in its lead time with no step planned (the skill's SLIPPING)", "hard deadlines in lead with no step",
            Slipping.cypherMatch(),
        ),
        Spec(
            ROUTINES_NO_WINDOW, "an active routine has no window or schedule", "routines with no window",
            "MATCH (n:Routine) WHERE n.status = 'active' AND NOT (n)-[:IN]->(:Archive) AND n.win_start IS NULL AND n.win_end IS NULL AND n.time_anchor IS NULL AND n.days IS NULL AND n.rrule IS NULL AND n.target_per_period IS NULL AND n.every_days IS NULL AND n.next_due_at IS NULL",
        ),
        // ---- 31/1.1 the kind checks.
        Spec(
            // R1/R2 of page 31: "remind me in 2 minutes" was written as a hard deadline due in those minutes (the DKB case).
            REMINDER_AS_DEADLINE, "a hard deadline is due within an hour of when it was made (a reminder written as a deadline)", "reminders written as hard deadlines",
            "MATCH (n:Task) WHERE n.status = 'active' AND n.due_kind = 'hard' AND n.due_at IS :: ZONED DATETIME AND n.created_at IS :: ZONED DATETIME AND n.due_at >= n.created_at AND n.due_at <= n.created_at + duration('PT1H')",
        ),
        Spec(
            FORMING_NO_SCHEDULE, "a forming routine has nothing to schedule (an aim, not a rhythm)", "forming routines with no schedule",
            "MATCH (n:Routine) WHERE n.status = 'forming' AND NOT (n)-[:IN]->(:Archive) AND n.days IS NULL AND n.rrule IS NULL AND n.win_start IS NULL AND n.time_anchor IS NULL AND n.next_due_at IS NULL AND n.target_per_period IS NULL AND n.every_days IS NULL",
        ),
        Spec(
            KIND_HOME_WRONG, "a Task or Protocol is in a Task, or has no Area, Project, Resource or Archive as home", "tasks or protocols with a home that is not PARA",
            "MATCH (n) WHERE (n:Task OR (n:Note AND n.kind = 'protocol')) AND NOT n:Legacy AND (EXISTS { MATCH (n)-[:IN]->(:Task) } OR NOT EXISTS { MATCH (n)-[:IN]->(h) WHERE h:Area OR h:Project OR h:Resource OR h:Archive })",
        ),
        Spec(
            PROJECT_NO_TASK, "an active project has no next action, waiting-for or upcoming appointment", "projects with no next step",
            "MATCH (n:Project) WHERE n.status = 'active' AND NOT (n)-[:IN]->(:Archive) " +
                "AND coalesce(trim(n.waiting_on), '') IN ['', 'paused'] " +
                "AND NOT EXISTS { MATCH (t)-[:IN]->(n) WHERE (t:Task OR t:Routine) AND t.status IN ${Contract.cypherList(HardRules.STALLED_PROJECT_OPEN_STATUSES)} AND NOT (t.status = 'waiting' AND coalesce(t.waiting_on, '') = 'paused' AND coalesce(t.wake_at > datetime(), false)) AND NOT (t)-[:IN]->(:Archive) } " +
                "AND NOT EXISTS { MATCH (a:Appointment)-[:IN]->(n) WHERE a.starts_at IS :: ZONED DATETIME AND a.starts_at > datetime() AND NOT coalesce(a.status, 'active') IN ${Contract.cypherList(StalledProjects.ENDED_STATUSES.toList())} AND NOT (a)-[:IN]->(:Archive) }",
        ),
        Spec(
            // `open_ended` is the field a later skill writes for "a Project that is open on purpose".
            PROJECT_NO_DATE, "an active project has no due date and is not marked open", "projects with no date",
            "MATCH (n:Project) WHERE n.status = 'active' AND NOT (n)-[:IN]->(:Archive) AND n.due_at IS NULL AND coalesce(n.open_ended, false) = false",
        ),
        Spec(
            // 86/0.4 Nudge outcomes live on the phone now, so the graph health check no longer depends on new nudge events; the phone's Stuck card still counts recent raises from the phone log/ledger.
            STUCK_HARD, "a passed hard deadline is stuck: passed for $STUCK_PASSED_DAYS days", "hard deadlines that keep coming back",
            "MATCH (n:Want) WHERE n.status = 'active' AND n.due_kind = 'hard' AND n.due_at IS :: ZONED DATETIME AND n.due_at < datetime() AND coalesce(n.criticality, 0) <= $STUCK_MAX_CRITICALITY AND " +
                "n.due_at < datetime() - duration('P${STUCK_PASSED_DAYS}D')",
        ),
        Spec(
            // Archive moves one `IN` edge and clears nudges/status so archived items never surface alive.
            ARCHIVED_STILL_ACTIVE, "an archived item is still active or still holds a pending step", "archived items still active or holding steps",
            "MATCH (n:Want) WHERE EXISTS { MATCH (n)-[:IN]->(:Archive) } AND (n.status = 'active' OR n.next_nudge_at IS NOT NULL)",
        ),
    )

    /** The `CALL` blocks for the working-set read: one count column per spec. Counts only. */
    fun countCalls(): String = specs.joinToString("\n") { "CALL { ${it.match} RETURN count(n) AS ${it.column} }" }

    /** The columns the counts read adds to the row (for the final `RETURN`). */
    fun columns(): String = specs.joinToString(", ") { it.column }

    /** The counts from a working-set row, or null when the row has none of them (a row saved before this existed): then nothing is said, not "all clear". */
    fun fromRow(row: Map<String, JsonElement>): ContractCounts? {
        fun n(k: String): Int? = (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }?.toInt()
        if (specs.none { n(it.column) != null }) return null
        return ContractCounts(
            n("c_$STEPS_PAST_WINDOW") ?: 0, n("c_$STALE_NUDGES") ?: 0, n("c_$PENDING_HOLDS") ?: 0, n("c_$UNKNOWN_CAPTURE_STATUS") ?: 0,
            n("c_$UNSTAMPED_RECENT") ?: 0, n("c_$HARD_NO_STEP") ?: 0, n("c_$ROUTINES_NO_WINDOW") ?: 0,
            n("c_$REMINDER_AS_DEADLINE") ?: 0, n("c_$FORMING_NO_SCHEDULE") ?: 0, n("c_$KIND_HOME_WRONG") ?: 0, n("c_$PROJECT_NO_TASK") ?: 0,
            n("c_$PROJECT_NO_DATE") ?: 0, n("c_$STUCK_HARD") ?: 0, n("c_$ARCHIVED_STILL_ACTIVE") ?: 0,
        )
    }

    /** One broken rule, for a line of text: the [Spec.key] (or [SKILL_UNKNOWN]), how many, and how it reads. */
    data class Finding(val key: String, val count: Int, val text: String)

    const val SKILL_UNKNOWN = "skill_unknown"

    /** What is wrong, in the order of [specs], then the skill not being identified. [geminiBy] is the newest `by` the working set found that starts with `gemini:` (null: none found). */
    fun findings(counts: ContractCounts, geminiBy: String?): List<Finding> = buildList {
        for (s in specs) counts[s.key].takeIf { it > 0 }?.let { add(Finding(s.key, it, "$it ${s.phrase}")) }
        if (!Contract.isGeminiBy(geminiBy)) add(Finding(SKILL_UNKNOWN, 1, "Gemini skill not identified"))
    }

    /** The one line Today shows: "Memory health: 36 steps past their time, 26 stale nudges, Gemini skill not identified" or "Memory health: all clear". */
    fun line(counts: ContractCounts, geminiBy: String?): String =
        findings(counts, geminiBy).let { f -> "Memory health: " + if (f.isEmpty()) "all clear" else f.joinToString(", ") { it.text } }
}
