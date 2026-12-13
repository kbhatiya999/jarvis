package com.kbhatiya999.jarvis.core.memory

/**
 * 30/2.2 The contract between the Gemini skill (the writer) and the app (the reader) as one object: the words both sides use for statuses, outcomes, kinds and the `by` stamp. Until now they were shared
 * by convention and had drifted (a Capture status `sorted` the skill never lists, no node stamped `gemini:*`). Every list is written in the order the skill's text writes it, and `ContractTest`
 * checks each against the skill ([SkillParts]), so a change on one side without the other fails the build. Nothing here reads or writes the graph.
 */
object Contract {
    /** `Want.status`. */
    val WANT_STATUSES = listOf("forming", "active", "waiting", "done", "dropped", "declined", "lapsed")

    /** `Want.due_kind`. */
    val DUE_KINDS = listOf("hard", "soft", "none")

    /** `Want.criticality`, 0 to 3. */
    val CRITICALITY = 0..3

    /** `Event.type` the skill writes (plus `journal`). Legacy `nudge_*` events are retired in schema 7. */
    val EVENT_TYPES = listOf("said", "happened", "transition", "done", "partial", "missed", "skipped", "unsure", "observation", "decline", "refiled", "review")

    /** Valid `repeat` values on `:Appointment` and must-confirm day `:Task` (schema 7). */
    val REPEAT_VALUES = listOf("daily", "weekdays", "weekly", "monthly")

    /** `Note.kind` values (schema 7 adds `checklist`). */
    val NOTE_KINDS = listOf("note", "principle", "protocol", "lesson", "dynamic", "price", "checklist")

    /** The result events of a routine day (a report closes the day's slot): `done`, `skipped`, `missed` close it, `partial` and `unsure` leave it open (the skill's TODAY 2). */
    val CLOSING_RESULTS = setOf("done", "skipped", "missed")

    /** Nudge action kinds (`Want.nudge_action` / `Event.action`). */
    val MOVE_ACTIONS = listOf("remind", "coach-toward", "check-in", "encourage", "seek-context", "rescue", "connect-people", "just-talk", "hold")

    /** Nudge origins (`Event.origin`). */
    val MOVE_ORIGINS = listOf("prompted", "noticed")

    /** Nudge outcome states used internally and in `nudge_<outcome>` Events. */
    val MOVE_OUTCOMES = listOf("pending", "acted", "snoozed", "ignored", "dismissed", "unknown")

    /** `Capture.status`: the phone writes `new`, only the skill settles it. Anything else (the graph holds 16 `sorted`) is outside the contract. */
    val CAPTURE_STATUSES = listOf("new", "filed", "discarded", "needs-asking")

    /** `PhoneChange.status`: `new` is the phone's, the other three are the skill's settle. */
    val PHONE_CHANGE_STATUSES = listOf("new", "applied", "rejected", "needs-asking")

    /** `PhoneChange.kind`, as written to the graph. */
    val PHONE_CHANGE_KINDS = listOf("done", "skipped", "partial", "missed", "ack_step", "later", "cancel_step", "working_on_it", "remind", "raised", "follow_up", "journal", "note", "timed_reminder", "withdraw", "spoke", "lapsed", "reorg")

    /** Schema v6 (`PROJECT-10`): `Experience.kind` passive log kinds. */
    val EXPERIENCE_KINDS = listOf("health_dip", "purchase_obs", "life_event")

    /** Schema v6 (`PROJECT-10`): Stateful `Resolution.status` experiment lifecycle values. */
    val RESOLUTION_STATUSES = listOf("trying", "worked", "failed", "superseded")

    /** What the stamp of the Gemini skill starts with: `gemini:<skill version>`. */
    const val GEMINI_BY_PREFIX = "gemini:"

    /** The `by` of what the phone's own model wrote, and of what the phone wrote itself. */
    const val PHONE_SKILL_BY = "phone-skill"
    const val PHONE_BY = "phone"

    /** `gemini:11` for "11" ([SkillText.SKILL_VERSION]): the stamp every write of that skill version carries. */
    fun geminiBy(version: String): String = "$GEMINI_BY_PREFIX$version"

    /** True for a `by` the Gemini skill wrote (any version). */
    fun isGeminiBy(by: String?): Boolean = by != null && by.startsWith(GEMINI_BY_PREFIX) && by.length > GEMINI_BY_PREFIX.length

    /** The skill version in a Gemini stamp, or null for any other `by` (or a stamp that is not a number). */
    fun geminiVersion(by: String?): Int? = if (isGeminiBy(by)) by!!.removePrefix(GEMINI_BY_PREFIX).toIntOrNull() else null

    /** The Cypher list literal of [values] (`['new', 'filed']`), for the checks that name a vocabulary. */
    fun cypherList(values: List<String>): String = values.joinToString(", ", "[", "]") { "'$it'" }

    // ---- 30/7.1 the handshake: which skill wrote the graph, read from one node instead of searching every `by`

    /** The version of the graph layout the skill writes (version 6 adds Schema v6 / PROJECT-10: `parked_until`, `:Experience` -> `:Conclusion`, and stateful `:Resolution`). */
    const val SCHEMA_VERSION = 7

    /** The features the skill of [SkillText.SKILL_VERSION] has, in the words it writes into the `Contract` node. */
    const val F_PLAN_RECORD = "plan_record"
    const val F_APPLY_SCRIPT = "apply_script"
    const val F_SPOKE = "spoke"
    const val F_LAPSED = "lapsed"
    const val F_ROUTINE_FIELDS = "routine_fields"
    const val F_OUTCOME_RULE = "outcome_rule"

    /** 31 (skill 13): the five rhythms, a pause and an end date on a routine (31/4.1); a result for another day that counts (31/4.2); the one-step `reorg` change with its apply scripts (31/5.1, 5.2); a pause that resumes by itself (31/5.3); undo (31/5.4). */
    const val F_ROUTINE_RHYTHMS = "routine_rhythms"
    const val F_RESULT_FOR_DATE = "result_for_date"
    const val F_REORG = "reorg"
    const val F_PAUSE = "pause"
    const val F_UNDO = "reorg_undo"

    /** 31/6.2 to 6.4 (also skill 13): the Goal kind with its shape and its apply script for ending, moving and re-parenting a goal; the review record (an Event `review`, `Goal.last_reviewed_at`, `Area.reviewed_at`). The phone reads goals whatever the skill; these keep what it SENDS off. */
    const val F_GOALS = "goals"
    const val F_REVIEWS = "reviews"

    /**
     * 40 (skill 15): the `AskWindow` node (40/4.1), the neglect request at Hand over that the skill answers by asking keep, schedule or drop (40/4.2, the only one that gates what the phone SENDS), the `heavy` mark on a want
     * (40/4.3), and the BuJo fields (40/4.5: `horizon`, `migration_count`, `last_migrated_at`, the Basics `anchors` and `migrate_check`).
     */
    const val F_ASK_WINDOWS = "ask_windows"
    const val F_NEGLECT = "neglect"
    const val F_HEAVY = "heavy"
    const val F_BUJO = "bujo_fields"
    /** 41 (skill 16): strict PARA Project/Resource shapes (SERVES Area, never IN/Note), GTD Waiting For (`shape.waitFor`), Eisenhower & WOOP coaching. */
    const val F_PARA_SHAPES = "para_shapes"
    const val F_GTD_WAITING = "gtd_waiting"
    /** 42/2.3 (skill 19): approximate `time_anchor` on `:Want`, durable `Person.anchors`, and `set_horizon` phone reorg apply script. */
    const val F_DAY_PLAN = "day_plan"
    /** Skill 20: batched Neo4j `UNWIND` filing & 100-item phone change / capture limits. */
    const val F_BATCH_UNWIND = "batch_unwind"
    /** Skill 21: atomic `:Want` execution item codes (`PROJECT-`, `TASK-`, `ROUTINE-`, `APPOINTMENT-`), `nudge_planned`, and everyday GTD reorg ops (`set_fit`, `wait_for`, `add_task`, extended `move_date`). */
    const val F_ITEM_CODES = "item_codes"
    /** 52/1.1 (skill 22): additive per-item `prep_lead_min` on `:Routine` / `:Appointment` and holistic PARA/Routine shapes & queries. */
    const val F_PREP_LEAD = "prep_lead"
    /** 56/1.1 (skill 23): `@jarvis audit` PARA+GTD multi-CALL audit, additive `audit_mark`/`audit_reason`/`audit_at` markers, and direct Collapse/Expand/Revise shapes. */
    const val F_AUDIT = "audit_toolkit"
    /** Large Win #4 (schema 6): `parked_until`, deterministic check-in scoring, `:Experience` -> `:Conclusion`, and stateful `:Resolution`. */
    const val F_SCHEMA_6 = "schema_v6_redesign"
    /** 86/0.3 (schema 7, skill 25): no new routines, `repeat`, `Note {kind:'checklist'}`, `Area.quiet_ok`, `updated_at`, filed-only `said`, no nudge telemetry. */
    const val F_SCHEMA_7 = "schema_v7"
    val FEATURES = listOf(F_PLAN_RECORD, F_APPLY_SCRIPT, F_SPOKE, F_LAPSED, F_ROUTINE_FIELDS, F_OUTCOME_RULE, F_ROUTINE_RHYTHMS, F_RESULT_FOR_DATE, F_REORG, F_PAUSE, F_UNDO, F_GOALS, F_REVIEWS, F_ASK_WINDOWS, F_NEGLECT, F_HEAVY, F_BUJO, F_PARA_SHAPES, F_GTD_WAITING, F_DAY_PLAN, F_BATCH_UNWIND, F_ITEM_CODES, F_PREP_LEAD, F_AUDIT, F_SCHEMA_6, F_SCHEMA_7)

    /** The first skill version that has each feature. A feature stays off on the phone while the handshake says an older skill (or none) wrote the graph. */
    private val SKILL_13 = setOf(F_ROUTINE_RHYTHMS, F_RESULT_FOR_DATE, F_REORG, F_PAUSE, F_UNDO, F_GOALS, F_REVIEWS)
    private val SKILL_15 = setOf(F_ASK_WINDOWS, F_NEGLECT, F_HEAVY, F_BUJO)
    private val SKILL_16 = setOf(F_PARA_SHAPES, F_GTD_WAITING)
    private val SKILL_19 = setOf(F_DAY_PLAN)
    private val SKILL_20 = setOf(F_BATCH_UNWIND)
    private val SKILL_21 = setOf(F_ITEM_CODES)
    private val SKILL_22 = setOf(F_PREP_LEAD)
    private val SKILL_23 = setOf(F_AUDIT)
    private val SKILL_24 = setOf(F_SCHEMA_6)
    private val SKILL_25 = setOf(F_SCHEMA_7)
    val FEATURE_SINCE: Map<String, Int> = FEATURES.associateWith {
        when (it) {
            in SKILL_25 -> 25
            in SKILL_24 -> 24
            in SKILL_23 -> 23
            in SKILL_22 -> 22
            in SKILL_21 -> 21
            in SKILL_20 -> 20
            in SKILL_19 -> 19
            in SKILL_16 -> 16
            in SKILL_15 -> 15
            in SKILL_13 -> 13
            else -> 12
        }
    }

    /** The skill version this app was built for (the one in [SkillText]). */
    val EXPECTED_SKILL_VERSION: Int get() = SkillText.SKILL_VERSION.toInt()

    /** What the `Contract` node says (null fields: a node with no such value). A missing node is a null [Handshake]: nothing is known, so no feature that needs the skill is on. */
    data class Handshake(val skillVersion: Int?, val schemaVersion: Int?, val features: Set<String>, val asOfMs: Long?) {
        /** True only when the skill that wrote the node is new enough for [feature] and lists it. */
        fun supports(feature: String): Boolean = (skillVersion ?: 0) >= (FEATURE_SINCE[feature] ?: Int.MAX_VALUE) && feature in features
    }

    /** True when [h] says the skill is new enough for [feature]; a missing handshake says no. */
    fun supports(h: Handshake?, feature: String): Boolean = h?.supports(feature) == true

    /**
     * What Today says about the skill's version: null when the skill is the one the app expects (or when nothing can be said yet, [h] null and [known] false); "your Gemini skill is version 8, the app expects
     * 12: paste it again" when they differ; and a line for a graph with no `Contract` node (the skill never introduced itself).
     */
    fun versionLine(h: Handshake?, expected: Int = EXPECTED_SKILL_VERSION): String? = when {
        h?.skillVersion == null -> "Your Gemini skill has not said which version it is (the app expects $expected): paste it again, then use it once."
        h.skillVersion != expected -> "Your Gemini skill is version ${h.skillVersion}, the app expects $expected: paste it again."
        else -> null
    }
}
