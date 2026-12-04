package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 31/6.2 The Goal kind, as the phone reads it. A Goal is `:Goal:Note`, never `:Want`: so nothing that nudges, raises or counts as slipping ever sees it; it is reviewed ([Reviews]). Only Gemini writes one (the skill's
 * `set a goal`); the phone reads it from the catalogue copy and shows it on the ladder ([Ladder]) and on Structure.
 *
 * The owner's 14 levels are the vocabulary of `horizon` ([Level]); they show as six rungs; only the three long rungs (Season, Year, Direction) are stored as Goals. Everything shorter already has a home (a Project
 * with a date, a Routine, a Task). [kindFor] is the rule the skill's text states in words (G1 to G5): the skill proposes, a test holds both to the same answer.
 */
object Goals {
    /** The 14 levels, shortest first. [wire] is what `Goal.horizon` holds; [days] the usual span; [rung] the ladder row it belongs to ([Ladder] keys). */
    enum class Level(val wire: String, val phrase: String, val days: Int, val rung: String) {
        DAILY("1d", "daily", 1, Ladder.TODAY), THREE_DAYS("3d", "3 days", 3, Ladder.TODAY),
        WEEKLY("1w", "weekly", 7, Ladder.WEEK), TWO_WEEKS("2w", "two-weekly", 14, Ladder.WEEK),
        MONTHLY("1m", "monthly", 30, Ladder.MONTH), TWO_MONTHS("2m", "2-monthly", 61, Ladder.MONTH),
        SIX_MONTHS("6m", "6-monthly", 183, Ladder.SEASON),
        YEARLY("1y", "yearly", 365, Ladder.YEAR), TWO_YEARS("2y", "2-yearly", 730, Ladder.YEAR), THREE_YEARS("3y", "3-yearly", 1095, Ladder.YEAR),
        FIVE_YEARS("5y", "5-year", 1825, Ladder.DIRECTION), TEN_YEARS("10y", "10-year", 3650, Ladder.DIRECTION), TWENTY_YEARS("20y", "20-year", 7300, Ladder.DIRECTION), LIFETIME("life", "lifetime", 36500, Ladder.DIRECTION);

        /** True for the levels stored as a Goal (Season, Year, Direction); the shorter ones are Projects, Routines and Tasks. */
        val stored: Boolean get() = rung == Ladder.SEASON || rung == Ladder.YEAR || rung == Ladder.DIRECTION

        companion object { fun parse(wire: String?): Level? = entries.firstOrNull { it.wire == wire } }
    }

    /** The words `horizon` may hold, as the skill writes them (all 14). */
    val HORIZONS: List<String> = Level.entries.map { it.wire }

    /** The words a stored Goal's horizon may hold (6 months and longer). */
    val STORED_HORIZONS: List<String> = Level.entries.filter { it.stored }.map { it.wire }

    /** `Goal.status`. */
    val STATUSES = listOf("active", "paused", "achieved", "revised", "dropped")
    val LIVE = setOf("active", "paused")

    /** The caps the skill proposes and the screen shows: 3 Season goals, 5 Year goals, 7 Directions (merge or pause before adding). */
    val CAPS: Map<String, Int> = mapOf(Ladder.SEASON to 3, Ladder.YEAR to 5, Ladder.DIRECTION to 7)

    /** The Area the Direction goals live in (created on the owner's yes, by the skill's `set a goal`). */
    const val LIFE_AREA = "life"

    /** What a thing the person says is filed as. */
    enum class Kind { GOAL, PROJECT, TASK, ROUTINE }

    /** A goal that finishes within this many days is a Project (two months, the Month rung). */
    const val PROJECT_MAX_DAYS = Ladder.MONTH_DAYS

    /**
     * The skill's kind rule (G1 to G5) as a function: [repeats] a repeat word with a rhythm is a Routine; [oneStep] one step, once, is a Task; an outcome with a "done" sentence that finishes within
     * [PROJECT_MAX_DAYS] days is a Project; a longer aim the person can say how they would know ([measured]: a number, a yes or no state of life, or just "what should be true") is a Goal; several steps with
     * no such measure stay a Project (with a date or the word open). Never a Want of its own.
     */
    fun kindFor(repeats: Boolean, oneStep: Boolean, daysToDone: Int?, measured: Boolean): Kind = when {
        repeats -> Kind.ROUTINE
        oneStep -> Kind.TASK
        daysToDone != null && daysToDone <= PROJECT_MAX_DAYS -> Kind.PROJECT
        measured -> Kind.GOAL
        else -> Kind.PROJECT
    }

    /** A stored goal as the phone reads it from the catalogue. [parentIds] are the goals it `ADVANCES`; [reviewedMs] is `last_reviewed_at`. */
    data class Goal(
        val id: String, val title: String, val level: Level?, val rung: String, val status: String, val createdMs: Long?, val targetMs: Long?,
        val measure: String?, val unit: String?, val targetValue: Double?, val currentValue: Double?, val parentIds: List<String>, val homeId: String?,
        val reviewedMs: Long?, val reviewEveryDays: Int?, val visibility: String = "normal",
    ) {
        /** The halfway instant between creation and target date (null without both), where a Season goal is reviewed. */
        val midpointMs: Long? get() = if (createdMs != null && targetMs != null && targetMs > createdMs) createdMs + (targetMs - createdMs) / 2 else null
    }

    /** The live goals of [catalogue] (not archived, active or paused), most distant first within a rung order of the ladder. Private ones are left out when [privateAllowed] is false. */
    fun of(catalogue: List<CatalogueEntry>, privateAllowed: Boolean = true): List<Goal> =
        catalogue.filter { "Goal" in it.kinds && !it.archived && (it.status ?: "active") in LIVE && (privateAllowed || it.visibility == "normal") }.map { e ->
            val level = Level.parse(e.horizon)
            Goal(e.id, e.title, level, level?.rung ?: Ladder.SEASON, e.status ?: "active", e.createdMs, e.targetMs, e.measure, e.unit, e.targetValue, e.currentValue, e.advancesIds, e.homeId, e.reviewedMs, e.reviewEveryDays, e.visibility)
        }.sortedWith(compareBy({ order(it.rung) }, { it.targetMs ?: Long.MAX_VALUE }, { it.title }))

    private fun order(rung: String) = listOf(Ladder.DIRECTION, Ladder.YEAR, Ladder.SEASON).indexOf(rung).let { if (it < 0) 9 else it }

    /** What a rung holds over its cap, as a hint ("3 Season goals, the most the ladder holds: merge or pause before adding"), or null while there is room. */
    fun capLine(rung: String, count: Int): String? = CAPS[rung]?.takeIf { count >= it }?.let { "$count ${rungWord(rung)} goals, the most the ladder holds: merge or pause before adding" }

    /** "Season", "Year", "Direction". */
    fun rungWord(rung: String): String = rung.replaceFirstChar { it.uppercase() }
}
