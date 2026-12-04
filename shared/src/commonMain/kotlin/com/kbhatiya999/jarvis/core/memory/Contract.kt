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

    /** `Event.type` the skill writes (plus `journal`, which has its own section of the skill). */
    val EVENT_TYPES = listOf("said", "happened", "transition", "done", "partial", "missed", "skipped", "unsure", "observation", "decline", "refiled", "review")

    /** The result events of a routine day (a report closes the day's slot): `done`, `skipped`, `missed` close it, `partial` and `unsure` leave it open (the skill's TODAY 2). */
    val CLOSING_RESULTS = setOf("done", "skipped", "missed")

    /** `Move.action`. */
    val MOVE_ACTIONS = listOf("remind", "coach-toward", "check-in", "encourage", "seek-context", "rescue", "connect-people", "just-talk", "hold")

    /** `Move.origin`. */
    val MOVE_ORIGINS = listOf("prompted", "noticed")

    /** `Move.outcome`: `pending` until settled. */
    val MOVE_OUTCOMES = listOf("pending", "acted", "snoozed", "ignored", "dismissed", "unknown")

    /** `Capture.status`: the phone writes `new`, only the skill settles it. Anything else (the graph holds 16 `sorted`) is outside the contract. */
    val CAPTURE_STATUSES = listOf("new", "filed", "discarded", "needs-asking")

    /** `PhoneChange.status`: `new` is the phone's, the other three are the skill's settle. */
    val PHONE_CHANGE_STATUSES = listOf("new", "applied", "rejected", "needs-asking")

    /** `PhoneChange.kind`, as written to the graph. */
    val PHONE_CHANGE_KINDS = listOf("done", "skipped", "partial", "missed", "ack_step", "later", "cancel_step", "working_on_it", "remind", "raised", "follow_up", "journal", "note", "timed_reminder", "withdraw", "spoke", "lapsed", "reorg")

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

    /** The version of the graph layout the skill writes (the plan record of 30/7.2, the routine fields of 30/7.4 are version 2; the rhythm fields, `Event.count`, the `was` and `group` of a reorg's records and the Goal label with its `ADVANCES` edge and the `review` Event are version 3). */
    const val SCHEMA_VERSION = 3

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
    val FEATURES = listOf(F_PLAN_RECORD, F_APPLY_SCRIPT, F_SPOKE, F_LAPSED, F_ROUTINE_FIELDS, F_OUTCOME_RULE, F_ROUTINE_RHYTHMS, F_RESULT_FOR_DATE, F_REORG, F_PAUSE, F_UNDO, F_GOALS, F_REVIEWS)

    /** The first skill version that has each feature. A feature stays off on the phone while the handshake says an older skill (or none) wrote the graph. */
    private val SKILL_13 = setOf(F_ROUTINE_RHYTHMS, F_RESULT_FOR_DATE, F_REORG, F_PAUSE, F_UNDO, F_GOALS, F_REVIEWS)
    val FEATURE_SINCE: Map<String, Int> = FEATURES.associateWith { if (it in SKILL_13) 13 else 12 }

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
