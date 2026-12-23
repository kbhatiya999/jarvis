package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.AskWindows
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.WakeCandidates
import com.kbhatiya999.jarvis.core.memory.Pause
import com.kbhatiya999.jarvis.core.memory.DayReport
import com.kbhatiya999.jarvis.core.memory.RoutineRhythm
import com.kbhatiya999.jarvis.core.memory.ContractCheck
import com.kbhatiya999.jarvis.core.memory.ContractCounts
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.Ledger
import com.kbhatiya999.jarvis.core.memory.Reaction
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.core.memory.Slipping
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy
import com.kbhatiya999.jarvis.core.memory.Urgency
import com.kbhatiya999.jarvis.domain.WorkingSetCachePort
import com.kbhatiya999.jarvis.domain.WorkingSetSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** A talk Jarvis planned: a pending Move with a time (or a want's next_nudge_at). [dueMs] is when it should be raised. */
data class Intention(
    val aboutId: String, val about: String, val dueMs: Long, val action: String = "check-in", val reason: String = "",
    val moveId: String? = null, val visibility: String = "normal", val by: String? = null,
    /** 21/3.2 When the step was planned (the Move's `at`): a step planned after a phone change was made is Gemini's newer word, so the change is flagged as in conflict. */
    val createdMs: Long? = null,
    /** 30/2.1 The latest time the step is still useful (the Move's `window_end`, which the skill does not write yet): null means the default of [com.kbhatiya999.jarvis.core.memory.ContractCheck.DEFAULT_WINDOW_HOURS] hours after [dueMs]. */
    val windowEndMs: Long? = null,
    /** 30/7.2 Where the step fits (the Move's `fit`: desk, home, calls or anywhere); empty when the skill that planned it did not write one. The gate reads it ([com.kbhatiya999.jarvis.core.memory.SpeakPolicy.fitBlock]). */
    val fit: String = "",
    /** 47/2.3 Persistent execution code (`PROJECT-N`, `TASK-N`, `ROUTINE-N`, `APPOINTMENT-N`) when set on `:Want`. */
    val code: String? = null,
    val altCodes: List<String> = emptyList(),
)

/**
 * What Jarvis already knows, kept on the phone so a request does not start by reading the graph: the profile, the next talks it planned, today and
 * tomorrow, deadlines and hurdles, what happened lately, what was said lately and how much is unsorted, the sensed state, and which skill version
 * Gemini runs. Rebuilt from the graph in one read; a copy, never the truth. [connection] is the database it was read from (a different login
 * makes it stale).
 */
data class WorkingSet(
    val readAt: Long,
    val connection: String,
    val tz: String,
    val ready: Boolean,
    val profile: Map<String, String>,
    val intentions: List<Intention>,
    val sections: JsonObject,
    val unsortedRaw: Int,
    val unsortedInbox: Int,
    val oldestUnsortedMs: Long?,
    val geminiBy: String?,
    /** Journal entries Gemini has not sorted yet (vault ones are never counted) and when the last entry was written. Counts only: the words of an entry are never in the working set. */
    val unsortedJournal: Int = 0,
    val lastJournalMs: Long? = null,
    /** 14/3.1 The Basics record as last written (by Gemini or the phone): when, by whom and its JSON payload. A snapshot with a time, never the truth ([com.kbhatiya999.jarvis.core.memory.Basics]). */
    val basicsAtMs: Long? = null,
    val basicsBy: String? = null,
    val basicsPayload: String? = null,
    /** 21/5.1 What Gemini last wrote about the phone's change log (version, settled entries, Capture statuses); null before the first read that carries it. */
    val sync: PhoneSyncInfo? = null,
    /** 21/3.2 The ids of the items a change on this phone touches and Gemini has not applied: only the view has any (the base never does). */
    val changedOnPhone: Set<String> = emptySet(),
    /** 30/2.2 How many nodes break each rule of the contract (counts only), or null when the row carries none (a copy saved before it existed). */
    val contract: ContractCounts? = null,
    /** 30/7.1 What the skill's `Contract` node says (null: no node, so the skill never introduced itself and no feature that needs it is on). Replaces the search of every `by`. */
    val handshake: Contract.Handshake? = null,
    /** 86/0.4 Closed/reacted raises of the last 14 days (counts and ids only), built from the phone's log and ledger. */
    val history: List<History> = emptyList(),
    /** 40/4.1 The ask windows the graph holds (`AskWindow` nodes the skill wrote), read-only: when Jarvis may bring things up on its own. Empty when none were written. */
    val askWindows: AskWindows.Windows = AskWindows.Windows.EMPTY,
    /** 40/4.3 The ids of the items the graph marks `heavy` (written only by the skill): they are asked about first ([HeavyAsk]). The phone never marks one. */
    val heavyIds: Set<String> = emptySet(),
    /** 42/2.1 Phone-editable durable anchors JSON stored on `Person {id: 'me'}.anchors` (merged over [basicsPayload] anchors). */
    val personAnchorsJson: String? = null,
    /** 52/1.2 Maximum `updated_at` across active non-vault graph nodes, used to force instant Catalogue/Horizon refresh after ad-hoc Gemini redesigns. */
    val maxUpdatedMs: Long? = null,
    /** 138/1.1 The ids of items with a `NEEDS_ASKING` phone change waiting for the person's answer: only the view has any (the base never does). */
    val needsAsking: Set<String> = emptySet(),
    /** 140/1.1 The ids of items with a `PROPOSED` phone change waiting for on-phone review: only the view has any (the base never does). */
    val proposedOnPhone: Set<String> = emptySet(),
) {
    /** 30/6.3 One closed step of the graph's history: what Jarvis planned ([action]), who it was about, when it was due and made, and what the person did ([outcome]: acted, ignored, snoozed, dismissed). No words. */
    data class History(val action: String, val outcome: String, val aboutId: String, val dueMs: Long?, val atMs: Long?)

    /** 42/2.1 Durable anchors read from `Person {id: 'me'}.anchors`. */
    val personAnchors: List<com.kbhatiya999.jarvis.core.memory.Basics.Anchor>
        get() = com.kbhatiya999.jarvis.core.memory.Basics.parseAnchorsJson(personAnchorsJson)

    /** 40/4.5 + 42/2.1 The day's hard constraints (`personAnchors` merged over `Basics.payload.anchors`). Empty when neither has any. */
    val anchors: List<com.kbhatiya999.jarvis.core.memory.Basics.Anchor>
        get() = com.kbhatiya999.jarvis.core.memory.Basics.mergeAnchors(
            emptyList(),
            personAnchors,
            com.kbhatiya999.jarvis.core.memory.Basics.anchors(basicsPayload),
        )

    /** 42/2.1 Combines local phone-edited anchors ([phoneAnchors]) over `Person.anchors` and `Basics.payload.anchors`. */
    fun mergedAnchors(phoneAnchors: List<com.kbhatiya999.jarvis.core.memory.Basics.Anchor>): List<com.kbhatiya999.jarvis.core.memory.Basics.Anchor> =
        com.kbhatiya999.jarvis.core.memory.Basics.mergeAnchors(
            phoneAnchors,
            personAnchors,
            com.kbhatiya999.jarvis.core.memory.Basics.anchors(basicsPayload),
        )

    /** 40/4.5 The items pushed back three times or more, as the skill counted them (the Basics payload's `migrate_check`), read-only. */
    val migrateCheck: List<com.kbhatiya999.jarvis.core.memory.Basics.Migrating> get() = com.kbhatiya999.jarvis.core.memory.Basics.migrateCheck(basicsPayload)

    /** The version of the skill Gemini last wrote with ("4"), or null if Gemini has not written yet. */
    val geminiSkillVersion: String? get() = geminiBy?.removePrefix("gemini:")?.takeIf { it.isNotBlank() }

    /** 65/1.2 Live non-expired `State {slot: 'day_mode'}` from Neo4j, or null when unset/expired. */
    fun activeDayMode(now: Long): DayMode? = list("state")
        .firstOrNull { it.str("slot") == "day_mode" && (it.long("until_ms")?.let { u -> u > now } ?: true) }
        ?.let { DayMode.parse(it.str("value")) }

    fun list(name: String): List<JsonObject> = (sections[name] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    /** What is in the way of an active want, for a screen to list (the app has no JSON of its own). [ways] are WOOP if-then Protocols that RESOLVES it. */
    data class Hurdle(
        val title: String,
        val want: String,
        val dueMs: Long?,
        val id: String? = null,
        val ways: List<String> = emptyList(),
        val wantId: String? = null,
        val visibility: String = "normal",
    ) {
        /** 42/1.2 Matches a want by [wantId] first, falling back to case-insensitive title match. */
        fun matches(id: String?, title: String): Boolean =
            (wantId != null && id != null && wantId == id) || want.equals(title, ignoreCase = true)
    }

    val hurdles: List<Hurdle> get() = list("hurdles").mapNotNull { o ->
        Hurdle(
            o.str("hurdle") ?: return@mapNotNull null,
            o.str("want").orEmpty(),
            o.long("due_ms"),
            o.str("id"),
            (o["ways"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
            o.str("want_id"),
            o.str("vis") ?: "normal",
        )
    }

    /** Unsorted Note waiting in Inbox (`NOT (n)-[:IN]->()`). */
    data class InboxItem(
        val id: String,
        val title: String,
        val visibility: String = "normal",
        val createdMs: Long? = null,
    )

    val inbox: List<InboxItem> get() = list("inbox").mapNotNull { o ->
        InboxItem(
            id = o.str("id") ?: return@mapNotNull null,
            title = o.str("title") ?: return@mapNotNull null,
            visibility = o.str("vis") ?: "normal",
            createdMs = o.long("created_ms"),
        )
    }

    /** 41/2.2 GTD Waiting For: wants blocked on someone else or an external reply (status waiting, waiting_on != paused). */
    data class WaitingFor(val id: String, val title: String, val waitingOn: String, val person: String?, val wakeMs: Long?, val visibility: String = "normal", val code: String? = null, val altCodes: List<String> = emptyList(), val parkedUntilMs: Long? = null, val sinceMs: Long? = null)

    val waitingFor: List<WaitingFor> get() = list("waiting_for").mapNotNull { o ->
        WaitingFor(
            o.str("id") ?: return@mapNotNull null,
            o.str("title").orEmpty(),
            o.str("waiting_on").orEmpty(),
            o.str("person"),
            o.long("wake_ms"),
            o.str("vis") ?: "normal",
            o.str("code"),
            o.strList("alt_codes"),
            o.long("parked_until_ms"),
            o.long("since_ms"),
        )
    }

    /** A routine due today, for Today to list. [reported] is how today's went (done, skipped, partial, missed, unsure), or null while nothing was said. [winStart] and [winEnd] are minutes after local midnight. */
    data class Routine(
        val id: String, val title: String, val essential: Boolean, val winStart: Long?, val winEnd: Long?, val reported: String?, val visibility: String,
        /** 30/2.3 What the schedule is made from: `days` (ISO 1 to 7), `rrule`, `next_due_at`, `time_anchor`, and whether an active hard deadline depends on the routine. */
        val days: Set<Int> = emptySet(), val rrule: String? = null, val nextDueMs: Long? = null, val timeAnchor: String? = null, val tied: Boolean = false,
        /** 31/4.1 The new rhythms, the pause and the end date, and 31/4.2 the reports of the last 35 days (the day each is FOR, its type and count). */
        val rhythm: RoutineRhythm = RoutineRhythm(), val reports: List<DayReport> = emptyList(),
        val code: String? = null, val altCodes: List<String> = emptyList(),
        val prepLeadMin: Int? = null, val updatedMs: Long? = null, val by: String? = null,
        val nudgeAction: String? = null, val nudgeReason: String? = null,
    )
    private fun routineOf(o: JsonObject): Routine? = Routine(
        o.str("id") ?: return null, o.str("title").orEmpty(), o.bool("essential") == true, o.long("win_start"), o.long("win_end"), o.str("reported"), o.str("vis") ?: "normal",
        ((o["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() } ?: emptyList()).toSet(), o.str("rrule"), o.long("next_due_ms"), o.str("time_anchor"), o.bool("tied") == true,
        rhythmOf(o), reportsOf(o), o.str("code"), o.strList("alt_codes"),
        o.long("prep_lead_min")?.toInt(), o.long("upd_ms"), o.str("by"),
        o.str("nudge_action"), o.str("nudge_reason"),
    )

    /** The routines due today by the graph's own day test (`days`, `next_due_at`), for Today and the prompt. */
    val routines: List<Routine> get() = list("routines").mapNotNull(::routineOf)

    /** 30/2.3 Routines read only because they have an `rrule` (the graph cannot evaluate it): the phone decides whether one is due on a day ([com.kbhatiya999.jarvis.core.memory.RoutineSchedule]). */
    val ruleRoutines: List<Routine> get() = list("routine_rules").mapNotNull(::routineOf)

    /** A project or task due soon, for Today to list. */
    data class Deadline(
        val id: String, val title: String, val dueMs: Long?, val hard: Boolean, val visibility: String,
        /** 30/2.1 What the urgency and the slipping test are made from: `lead_days`, `criticality`, `essential`, the want's `next_nudge_at` and the Moves about it from the last day. */
        val leadDays: Int? = null, val criticality: Int = 0, val essential: Boolean = false, val nextNudgeMs: Long? = null, val steps: List<Slipping.Step> = emptyList(),
        /** 41/2.2 GTD context (`desk`, `home`, `calls`, `anywhere`) and BuJo horizon (`today`, `week`, `month`, `future`). */
        val fit: String? = null, val horizon: String? = null,
        /** 42/2.2 Optional time-of-day band (`morning`, `afternoon`, `evening`, `night`) or clock anchor on `:Want`. */
        val timeAnchor: String? = null,
        /** 47/1.1 Optional end of the current nudge window (`window_end` on `:Want`). */
        val nudgeWindowMs: Long? = null,
        val code: String? = null, val altCodes: List<String> = emptyList(),
        val nudgeAction: String? = null, val nudgeReason: String? = null,
        val parkedUntilMs: Long? = null, val waitingOn: String? = null,
        val dueKind: String? = null,
        val repeat: String? = null,
        val countFromDone: Boolean = false,
        val doneAtMs: Long? = null,
    ) {
        val due: Urgency.Due get() = Urgency.Due(dueMs, hard, leadDays, criticality, essential)
        val plan: Slipping.Plan get() = Slipping.Plan(nextNudgeMs, steps)
        fun urgency(now: Long): Int = Urgency.of(due, now)
        fun slipping(now: Long): Boolean = Slipping.isSlipping(due, plan, now)
    }
    /** Deadlines in the order the read left them: most urgent first (30/2.1). */
    val deadlines: List<Deadline> get() = list("deadlines").mapNotNull(::deadlineOf)

    /** A fixed block of time. 21/2.1 it has an id so the phone's copy can name it; 86/1.2 carries optional `repeat` (`daily`, `weekdays`, `weekly`, `monthly`, `yearly`, `every:<N>:<days|weeks|months>`); T27 adds `leadDays`, `countFromDone`, `doneAtMs`. */
    data class Appointment(
        val title: String,
        val atMs: Long?,
        val visibility: String,
        val id: String? = null,
        val endMs: Long? = null,
        val code: String? = null,
        val altCodes: List<String> = emptyList(),
        val prepLeadMin: Int? = null,
        val repeat: String? = null,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
        val doneAtMs: Long? = null,
        val isBill: Boolean = false,
        val amount: Double? = null,
        val amountOverrides: String? = null,
    )
    val appointments: List<Appointment> get() = list("appointments").mapNotNull { o ->
        Appointment(
            o.str("title") ?: return@mapNotNull null,
            o.long("at_ms"),
            o.str("vis") ?: "normal",
            o.str("id"),
            o.long("end_ms"),
            o.str("code"),
            o.strList("alt_codes"),
            o.long("prep_lead_min")?.toInt(),
            o.str("repeat"),
            o.long("lead_days")?.toInt(),
            o.bool("count_from_done") == true,
            o.long("done_ms"),
            o.bool("is_bill") == true,
            (o["amount"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(),
            o.str("amount_overrides"),
        )
    }
}

fun deadlineOf(o: JsonObject): WorkingSet.Deadline? = WorkingSet.Deadline(
    o.str("id") ?: return null, o.str("title").orEmpty(), o.long("due_ms"), o.bool("hard") == true, o.str("vis") ?: "normal",
    o.long("lead_days")?.toInt(), o.long("crit")?.toInt() ?: 0, o.bool("essential") == true, o.long("nudge_ms"),
    (o["steps"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { st -> Slipping.Step(st.str("action") ?: return@mapNotNull null, st.long("due_ms"), st.long("at_ms") ?: return@mapNotNull null) } ?: emptyList(),
    fit = o.str("fit"), horizon = o.str("horizon"), timeAnchor = o.str("time_anchor"), nudgeWindowMs = o.long("win_ms"),
    code = o.str("code"), altCodes = o.strList("alt_codes"),
    nudgeAction = o.str("nudge_action"), nudgeReason = o.str("nudge_reason"),
    parkedUntilMs = o.long("parked_until_ms"), waitingOn = o.str("waiting_on"),
    dueKind = o.str("due_kind"),
    repeat = o.str("repeat"),
    countFromDone = o.bool("count_from_done") == true,
    doneAtMs = o.long("done_ms"),
)

/**
 * 21/5.1 What the read says Gemini did with the phone's change log: the last `PhoneSync.version` (null before Gemini ever synced), the entries it settled in the last 14 days (id, status,
 * note) and the status of each Capture the phone tracks. A copy, with the working set it came in.
 */
data class PhoneSyncInfo(
    val version: Long?, val settled: List<Settled>, val captures: Map<String, String>,
    /** 33/4.3 Captures in the graph still waiting for Gemini (status new or needs-asking), whoever wrote them, and the oldest one's end (epoch ms). */
    val capturesWaiting: Int = 0, val capturesOldestMs: Long? = null,
    /** 46/1.3 PhoneChanges in Neo4j still status new or needs-asking (null when synthetic/omitted by tests). */
    val unsettledChanges: Int? = null,
) {
    data class Settled(val id: String, val status: String, val note: String?)

    companion object {
        fun fromRow(row: Map<String, JsonElement>): PhoneSyncInfo {
            fun objs(k: String) = (row[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            fun num(k: String) = (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }?.toInt()
            return PhoneSyncInfo(
                version = (row["sync_version"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() },
                settled = objs("settled").mapNotNull { o -> Settled(o.str("id") ?: return@mapNotNull null, o.str("status") ?: return@mapNotNull null, o.str("note")) },
                captures = objs("captures").mapNotNull { o -> (o.str("id") ?: return@mapNotNull null) to (o.str("status") ?: return@mapNotNull null) }.toMap(),
                capturesWaiting = num("captures_waiting") ?: 0,
                capturesOldestMs = (row["captures_oldest_ms"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() },
                unsettledChanges = num("unsettled_changes"),
            )
        }
    }
}

/** 31/4.1 The rhythm fields of a routine row (the working-set and horizon reads name them the same). */
fun rhythmOf(o: JsonObject): RoutineRhythm = RoutineRhythm(
    perPeriod = o.long("per_period")?.toInt(), period = o.str("period"),
    daysAllowed = ((o["days_allowed"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() } ?: emptyList()).toSet(),
    everyDays = o.long("every_days")?.toInt(), everyFrom = o.str("every_from"), onMiss = o.str("on_miss"), pauseUntil = o.str("pause_until"), endsOn = o.str("ends_on"),
)

/** 31/4.2 The reports of a routine row: `[{d: 'YYYY-MM-DD', t: type, c: count}]`. */
fun reportsOf(o: JsonObject): List<DayReport> = (o["reports"] as? JsonArray)?.mapNotNull { e ->
    val r = e as? JsonObject ?: return@mapNotNull null
    DayReport(r.str("d") ?: return@mapNotNull null, r.str("t") ?: return@mapNotNull null, r.long("c")?.toInt()?.coerceAtLeast(1) ?: 1)
} ?: emptyList()

/** The one read that builds a [WorkingSet]. Read-only; datetimes come back as epoch milliseconds (the memory cannot return them directly). */
object WorkingSetReader {
    /** `x.epochMillis` only when x really is a datetime (an old string value must not break the whole read). */
    private fun ms(x: String) = "CASE WHEN $x IS :: ZONED DATETIME THEN $x.epochMillis END"

    /**
     * 30/2.1 Every `collect(...)[..N]` is preceded by an `ORDER BY` in its own block (what is kept is what matters most, not what the store happened to return first), the deadline window is each deadline's
     * own lead (the default [DEADLINE_DEFAULT_LEAD_DAYS] with none, at least a day) bounded below by [DEADLINE_OVERDUE_DAYS], and the Cypher carries what [Urgency] and [Slipping] are made of.
     * 30/2.2 The counts of the contract checks come with the same row ([ContractCheck.countCalls]).
     */
    /** T19 Unsorted inbox notes, plus already-sorted active non-archived notes/tasks whose tickler date has arrived in the user's timezone. */
    private const val INBOX_DUE =
        "((n:Note AND NOT (n)-[:IN]->() AND n.convert_review IS NULL AND NOT EXISTS { MATCH (:Legacy)-[:BECAME]->(n) } AND NOT coalesce(n.kind, '') IN ['horizon', 'day_info'] AND n.file_to IS NULL AND coalesce(n.tickler_date, '') <= toString(date({timezone: \$tz})) AND n.clarified_at IS NULL)" +
            " OR (n.tickler_date IS NOT NULL AND n.convert_review IS NULL AND NOT coalesce(n.kind, '') IN ['horizon', 'day_info'] AND n.tickler_date <> '' AND n.tickler_date <= toString(date({timezone: \$tz})) AND coalesce(n.status, 'active') = 'active' AND NOT (n)-[:IN]->(:Archive)))"

    val QUERY = """
OPTIONAL MATCH (a:Archive {id: 'archive'}) WITH count(a) AS ready
OPTIONAL MATCH (p:Person {id: 'me'}) WITH ready, p
CALL { MATCH (w:Want) WHERE ${Pause.active("w")} AND w.next_nudge_at >= datetime() - duration('P1D') AND w.next_nudge_at <= datetime() + duration('P2D') AND NOT (w)-[:IN]->(:Archive) AND coalesce(w.visibility, 'normal') <> 'vault'
  WITH w ORDER BY w.next_nudge_at, w.id
  RETURN collect({move: 'want:' + w.id, action: coalesce(w.nudge_action, 'remind'), reason: coalesce(w.nudge_reason, w.title), due_ms: ${ms("w.next_nudge_at")}, made_ms: ${ms("w.updated_at")}, window_ms: ${ms("w.window_end")}, fit: w.fit, about_id: w.id, about: w.title, code: w.code, alt_codes: coalesce(w.alt_codes, []), vis: coalesce(w.visibility, 'normal'), by: coalesce(w.by, 'phone')})[..30] AS moves }
CALL { RETURN [] AS nudges }
CALL { MATCH (n:Appointment) WHERE ${Pause.active("n")} AND ((n.starts_at >= datetime() - duration('PT12H') AND n.starts_at <= datetime() + duration('P90D')) OR n.repeat IN ['daily', 'weekdays', 'weekly', 'monthly', 'yearly'] OR (n.repeat IS NOT NULL AND n.repeat STARTS WITH 'every:')) AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  WITH n ORDER BY n.starts_at, n.id
  RETURN collect({id: n.id, code: n.code, alt_codes: coalesce(n.alt_codes, []), title: n.title, at_ms: ${ms("n.starts_at")}, end_ms: ${ms("n.ends_at")}, prep_lead_min: n.prep_lead_min, repeat: n.repeat, lead_days: n.lead_days, count_from_done: coalesce(n.count_from_done, false), done_ms: ${ms("n.done_at")}, is_bill: coalesce(n.is_bill, false), amount: n.amount, amount_overrides: n.amount_overrides, vis: coalesce(n.visibility, 'normal')})[..100] AS appointments }
CALL { MATCH (n:Routine) WHERE ${Pause.active("n")} AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault' AND (date({timezone: ${'$'}tz}).dayOfWeek IN coalesce(n.days, []) OR date(n.next_due_at) = date({timezone: ${'$'}tz}) OR n.rrule IS NOT NULL OR n.target_per_period IS NOT NULL OR n.every_days IS NOT NULL)
  OPTIONAL MATCH (e:Event {key: n.id + '|' + toString(date({timezone: ${'$'}tz}))})
  WITH n, e, coalesce((date({timezone: ${'$'}tz}).dayOfWeek IN coalesce(n.days, []) OR date(n.next_due_at) = date({timezone: ${'$'}tz})) AND n.target_per_period IS NULL AND n.every_days IS NULL, false) AS today ORDER BY coalesce(n.essential, false) DESC, n.win_start, n.id
  RETURN collect({id: n.id, code: n.code, alt_codes: coalesce(n.alt_codes, []), title: n.title, essential: coalesce(n.essential, false), win_start: n.win_start, win_end: n.win_end, prep_lead_min: n.prep_lead_min, upd_ms: ${ms("n.updated_at")}, by: coalesce(n.by, 'phone'), reported: e.type, today: today, days: n.days, rrule: n.rrule, time_anchor: n.time_anchor, next_due_ms: ${ms("n.next_due_at")},
    per_period: n.target_per_period, period: n.period, days_allowed: n.days_allowed, every_days: n.every_days, every_from: n.every_from, on_miss: n.on_miss, pause_until: toString(n.pause_until), ends_on: toString(n.ends_on),
    reports: [(r:Event)-[:ABOUT]->(n) WHERE r.key IS NOT NULL AND r.type IN ['done', 'skipped', 'missed', 'partial', 'unsure'] AND r.at >= datetime() - duration('P40D') | {d: right(r.key, 10), t: r.type, c: coalesce(r.count, 1)}][..45],
    tied: EXISTS { MATCH (d:Want)-[:DEPENDS_ON]->(n) WHERE d.status = 'active' AND d.due_kind = 'hard' } OR EXISTS { MATCH (n)-[:IN]->(pr:Project) WHERE pr.status = 'active' AND pr.due_kind = 'hard' },
    nudge_action: n.nudge_action, nudge_reason: n.nudge_reason,
    vis: coalesce(n.visibility, 'normal')})[..30] AS routines }
CALL { MATCH (n:Want) WHERE (n:Project OR n:Task) AND ${Pause.active("n")} AND ((n.due_at >= datetime() - duration({days: $DEADLINE_OVERDUE_DAYS}) AND n.due_at <= datetime() + duration({days: CASE WHEN coalesce(n.lead_days, $DEADLINE_DEFAULT_LEAD_DAYS) < 1 THEN 1 ELSE coalesce(n.lead_days, $DEADLINE_DEFAULT_LEAD_DAYS) END})) OR coalesce(n.horizon, '') = 'today') AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  WITH n ORDER BY coalesce(n.horizon = 'today', false) DESC, coalesce(n.due_kind = 'hard', false) DESC, coalesce(n.criticality, 0) DESC, n.due_at IS NULL, n.due_at, n.id
  RETURN collect({id: n.id, code: n.code, alt_codes: coalesce(n.alt_codes, []), title: n.title, due_ms: ${ms("n.due_at")}, hard: coalesce(n.due_kind = 'hard', false), due_kind: n.due_kind, repeat: n.repeat, crit: coalesce(n.criticality, 0), lead_days: n.lead_days, count_from_done: coalesce(n.count_from_done, false), done_ms: ${ms("n.done_at")}, essential: coalesce(n.essential, false), nudge_ms: ${ms("n.next_nudge_at")}, win_ms: ${ms("n.window_end")}, fit: n.fit, horizon: n.horizon, time_anchor: n.time_anchor, nudge_action: n.nudge_action, nudge_reason: n.nudge_reason, parked_until_ms: ${ms("n.parked_until")}, waiting_on: n.waiting_on,
    steps: CASE WHEN n.next_nudge_at IS :: ZONED DATETIME THEN [{action: coalesce(n.nudge_action, 'remind'), due_ms: n.next_nudge_at.epochMillis, at_ms: ${ms("n.updated_at")}}] ELSE [] END, upd_ms: ${ms("n.updated_at")}, vis: coalesce(n.visibility, 'normal')})[..30] AS deadlines }
CALL { MATCH (o:Obstacle)-[:BLOCKS]->(w:Want) WHERE ${Pause.active("w")} AND NOT (w)-[:IN]->(:Archive) AND NOT (o)-[:IN]->(:Archive) AND NOT coalesce(o.status, 'active') IN ['resolved', 'dropped', 'done'] AND coalesce(o.visibility, 'normal') <> 'vault'
  WITH o, w ORDER BY w.due_at IS NULL, w.due_at, coalesce(w.criticality, 0) DESC, o.id
  RETURN collect({id: o.id, hurdle: o.title, want: w.title, want_id: w.id, due_ms: ${ms("w.due_at")}, ways: [(r:Note {kind: 'protocol'})-[:RESOLVES]->(o) | r.title][..2], vis: coalesce(o.visibility, 'normal')})[..10] AS hurdles }
CALL { MATCH (e:Event)-[:ABOUT]->(w) WHERE e.type IN ['done', 'partial', 'missed', 'skipped', 'unsure'] AND e.at >= datetime() - duration('P2D')
  WITH e, w ORDER BY e.at DESC, e.id
  RETURN collect({type: e.type, about: w.title, at_ms: ${ms("e.at")}, vis: coalesce(e.visibility, 'normal')})[..15] AS outcomes }
CALL { MATCH (e:Event {type: 'said'}) WHERE (e.at >= datetime() - duration('P3D') OR (e.tickler_date IS NOT NULL AND e.sorted_at IS NULL)) AND e.converted_from IS NULL AND coalesce(e.visibility, 'normal') <> 'vault' AND coalesce(e.tickler_date, '') <= toString(date({timezone: ${'$'}tz}))
  WITH e ORDER BY e.at DESC, e.id
  RETURN collect({id: e.id, words: left(e.title, 160), at_ms: ${ms("e.at")}, sorted: e.sorted_at IS NOT NULL OR EXISTS { MATCH (x)-[:FROM]->(e) }, vis: coalesce(e.visibility, 'normal')})[..12] AS fresh }
CALL { MATCH (e:Event {type: 'said'}) WHERE e.sorted_at IS NULL AND e.converted_from IS NULL AND NOT EXISTS { MATCH (x)-[:FROM]->(e) }
  RETURN count(e) AS unsorted_raw, min(${ms("e.at")}) AS oldest_ms }
CALL { OPTIONAL MATCH (n:Note|Task) WHERE $INBOX_DUE
  RETURN count(n) AS unsorted_inbox }
CALL { MATCH (n:Note|Task) WHERE $INBOX_DUE AND coalesce(n.visibility, 'normal') <> 'vault' AND n.title IS NOT NULL
  WITH n ORDER BY n.created_at DESC, n.id
  RETURN collect({id: n.id, title: n.title, vis: coalesce(n.visibility, 'normal'), created_ms: ${ms("n.created_at")}})[..30] AS inbox }
CALL { MATCH (e:Event {type: 'journal'}) WHERE e.sorted_at IS NULL AND NOT EXISTS { MATCH (x)-[:FROM]->(e) } AND coalesce(e.visibility, 'private') <> 'vault'
  RETURN count(e) AS unsorted_journal }
CALL { OPTIONAL MATCH (e:Event {type: 'journal'}) WITH e ORDER BY e.at DESC LIMIT 1 RETURN ${ms("e.at")} AS last_journal_ms }
CALL { MATCH (s:State) WHERE s.value IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at > datetime())
  WITH s ORDER BY s.slot
  RETURN collect({slot: s.slot, value: s.value, until_ms: ${ms("s.expires_at")}}) AS state }
CALL { MATCH (t:Talk) WHERE t.ended_at >= datetime() - duration('P7D') AND coalesce(t.visibility, 'private') <> 'vault' WITH t ORDER BY t.ended_at DESC LIMIT 5
  RETURN collect({id: t.id, summary: left(t.summary, 160), at_ms: ${ms("t.ended_at")}, source: t.source, vis: coalesce(t.visibility, 'private')}) AS recent_talks }
CALL { OPTIONAL MATCH (c:Contract {id: 'contract'}) RETURN c.skill_version AS contract_skill, c.schema_version AS contract_schema, c.features AS contract_features, ${ms("c.as_of")} AS contract_ms,
  CASE WHEN c.skill_version IS NULL THEN null ELSE 'gemini:' + toString(c.skill_version) END AS gemini_by }
CALL { MATCH (a:AskWindow) WHERE a.status = 'active' AND coalesce(a.visibility, 'normal') <> 'vault' WITH a ORDER BY a.created_at, a.id
  RETURN collect({id: a.id, days: a.days, ranges: a.ranges, per_go: a.per_go, per_day: a.per_day, topic: a.topic, about: [(a)-[:GOVERNS]->(w:Want) | w.id]})[..30] AS ask_windows }
CALL { MATCH (w:Want) WHERE w.heavy = true AND ${Pause.active("w")} AND NOT (w)-[:IN]->(:Archive) AND coalesce(w.visibility, 'normal') <> 'vault' WITH w ORDER BY w.id RETURN collect(w.id)[..60] AS heavy_ids }
CALL { WITH p OPTIONAL MATCH (b:Basics {id: 'basics'}) WHERE p IS NULL OR p.anchors IS NULL RETURN ${ms("b.as_of")} AS basics_ms, b.by AS basics_by, b.payload AS basics_payload }
CALL { OPTIONAL MATCH (s:PhoneSync {id: 'phone'}) RETURN s.version AS sync_version }
CALL { MATCH (n) WHERE (n:Want OR n:Note OR n:Area OR n:Resource OR n:Obstacle OR n:Person) AND coalesce(n.visibility, 'normal') <> 'vault'
  WITH max(CASE WHEN n.updated_at IS :: ZONED DATETIME THEN n.updated_at END) AS mx
  RETURN CASE WHEN mx IS :: ZONED DATETIME THEN mx.epochMillis END AS max_upd_ms }
CALL { MATCH (p:PhoneChange) WHERE p.status IN ['applied', 'rejected', 'needs-asking'] AND (p.id IN ${'$'}sent OR coalesce(p.settled_at, p.at) >= datetime() - duration('P30D'))
  WITH p ORDER BY p.id IN ${'$'}sent DESC, coalesce(p.settled_at, p.at) DESC, p.id
  RETURN collect({id: p.id, status: p.status, note: left(p.note, 200)})[..150] AS settled }
CALL { MATCH (c:Capture) WHERE c.id IN ${'$'}tracked WITH c ORDER BY c.id RETURN collect({id: c.id, status: c.status})[..200] AS captures }
CALL { MATCH (c:Capture) WHERE c.status IN ['new', 'needs-asking'] RETURN count(c) AS captures_waiting, min(${ms("coalesce(c.ended_at, c.started_at)")}) AS captures_oldest_ms }
CALL { MATCH (p:PhoneChange) WHERE p.status IN ['new', 'needs-asking'] RETURN count(p) AS unsettled_changes }
CALL { MATCH (w:Want) WHERE w.status = 'waiting' AND coalesce(w.waiting_on, '') <> 'paused' AND NOT (w)-[:IN]->(:Archive) AND coalesce(w.visibility, 'normal') <> 'vault'
  OPTIONAL MATCH (w)-[:INVOLVES {role: 'waiting_on'}]->(wp:Person)
  WITH w, wp ORDER BY w.wake_at IS NULL, w.wake_at, w.id
  RETURN collect({id: w.id, code: w.code, alt_codes: coalesce(w.alt_codes, []), title: w.title, waiting_on: coalesce(w.waiting_on, ''), person: wp.title, wake_ms: ${ms("w.wake_at")}, parked_until_ms: ${ms("w.parked_until")}, since_ms: ${ms("w.waiting_since")}, vis: coalesce(w.visibility, 'normal')})[..25] AS waiting_for }
${ContractCheck.countCalls()}
RETURN ready, p.name AS name, p.pronoun_subject AS pronoun_subject, p.pronoun_object AS pronoun_object, p.pronoun_possessive AS pronoun_possessive, p.timezone AS timezone, p.language AS language, p.anchors AS person_anchors, moves, nudges, appointments, routines, deadlines, hurdles, waiting_for, outcomes, fresh, inbox, unsorted_raw, oldest_ms, unsorted_inbox, unsorted_journal, last_journal_ms, state, recent_talks, gemini_by, contract_skill, contract_schema, contract_features, contract_ms, ask_windows, heavy_ids, basics_ms, basics_by, basics_payload, sync_version, settled, captures, captures_waiting, captures_oldest_ms, unsettled_changes, max_upd_ms, ${ContractCheck.columns()}
""".trim()

    /** 30/2.1 The deadline window: a deadline with no `lead_days` is read from this many days before it is due, and one overdue by more than [DEADLINE_OVERDUE_DAYS] days no longer fills the list. */
    const val DEADLINE_DEFAULT_LEAD_DAYS = 3
    const val DEADLINE_OVERDUE_DAYS = 14

    /** 30/6.3 At most this many closed steps of the last 14 days come with the read. */
    const val HISTORY_MAX = 300

    private val SECTIONS = listOf("appointments", "hurdles", "waiting_for", "outcomes", "talks", "fresh", "inbox", "state", "recent_talks")
    private val PROFILE = listOf("name", "pronoun_subject", "pronoun_object", "pronoun_possessive", "timezone", "language")

    /**
     * Reads the working set's one row. [tz] is the user's timezone as last known (the day's routines are counted in it). Null when the graph
     * returned no row (it always returns one when the read works). Throws GraphException.
     */
    suspend fun readRow(graph: GraphStore, tz: String, tracked: List<String> = emptyList(), sent: List<String> = emptyList()): Map<String, JsonElement>? {
        // 33/4.1 [sent] are the ids the phone sent and has not seen settled: matched first, whatever their age, so a long wait cannot hide one
        val r = graph.run(QUERY, JsonObject(mapOf(
            "tz" to JsonPrimitive(tz), "tracked" to JsonArray(tracked.map { JsonPrimitive(it) }), "sent" to JsonArray(sent.map { JsonPrimitive(it) }),
        )))
        val first = r.rows.firstOrNull() ?: return null
        return r.fields.zip(first).toMap()
    }

    fun fromRow(row: Map<String, JsonElement>, now: Long, connection: String, tz: String): WorkingSet {
        fun text(k: String) = (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        fun objs(k: String) = (row[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val profile = PROFILE.mapNotNull { k -> text(k)?.let { k to it } }.toMap()
        val moves = objs("moves").mapNotNull { o ->
            val due = o.long("due_ms") ?: return@mapNotNull null
            Intention(o.str("about_id") ?: return@mapNotNull null, o.str("about").orEmpty(), due, o.str("action") ?: "check-in", o.str("reason").orEmpty(), o.str("move"), o.str("vis") ?: "normal", o.str("by"), o.long("made_ms"), o.long("window_ms"), o.str("fit").orEmpty(), o.str("code"), o.strList("alt_codes"))
        }
        // A want's next_nudge_at with no pending Move for it (written by hand, or by an older skill) still counts as a planned talk.
        val nudges = objs("nudges").mapNotNull { o ->
            val due = o.long("due_ms") ?: return@mapNotNull null
            val id = o.str("about_id") ?: return@mapNotNull null
            if (moves.any { it.aboutId == id && kotlin.math.abs(it.dueMs - due) < 60_000 }) null else Intention(id, o.str("about").orEmpty(), due, visibility = o.str("vis") ?: "normal")
        }
        return WorkingSet(
            readAt = now, connection = connection, tz = profile["timezone"] ?: tz,
            ready = (row["ready"] as? JsonPrimitive)?.contentOrNull?.let { it != "0" } ?: true,
            profile = profile,
            intentions = (moves + nudges).sortedBy { it.dueMs },
            sections = JsonObject(
                SECTIONS.associateWith { k -> JsonArray(objs(k)) } + mapOf(
                    // 30/2.3 the routines the graph's own day test chose, and (apart) those read only for their rrule.
                    "routines" to JsonArray(objs("routines").filter { it.bool("today") != false }),
                    "routine_rules" to JsonArray(objs("routines").filter { it.bool("today") == false }),
                    // 30/2.1 + 42/2.2 most urgent first (the read keeps the 30 that matter; this orders them with the full rule).
                    "deadlines" to JsonArray(Urgency.order(objs("deadlines"), now, { o -> deadlineOf(o)?.due ?: Urgency.Due(null, false) }, { it.str("title").orEmpty() })),
                ),
            ),
            unsortedRaw = (row["unsorted_raw"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            unsortedInbox = (row["unsorted_inbox"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            oldestUnsortedMs = (row["oldest_ms"] as? JsonPrimitive)?.longOrNull,
            geminiBy = text("gemini_by"),
            unsortedJournal = (row["unsorted_journal"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            lastJournalMs = (row["last_journal_ms"] as? JsonPrimitive)?.longOrNull,
            basicsAtMs = (row["basics_ms"] as? JsonPrimitive)?.longOrNull,
            basicsBy = text("basics_by"),
            basicsPayload = text("basics_payload"),
            sync = PhoneSyncInfo.fromRow(row),
            contract = ContractCheck.fromRow(row),
            handshake = handshakeOf(row),
            askWindows = AskWindows.fromRows(objs("ask_windows")),
            heavyIds = (row["heavy_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull }?.toSet().orEmpty(),
            history = objs("history").mapNotNull { o -> WorkingSet.History(o.str("a") ?: return@mapNotNull null, o.str("o") ?: return@mapNotNull null, o.str("i") ?: return@mapNotNull null, o.long("d"), o.long("t")) },
            personAnchorsJson = text("person_anchors") ?: (row["person_anchors"] as? JsonArray)?.toString(),
            maxUpdatedMs = (row["max_upd_ms"] as? JsonPrimitive)?.longOrNull,
        )
    }

    /** 30/7.1 The `Contract` node as the read returned it: null when the row says no skill version (no node, or a copy saved before the handshake existed). */
    private fun handshakeOf(row: Map<String, JsonElement>): Contract.Handshake? {
        fun num(k: String) = (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }?.toInt()
        val skill = num("contract_skill") ?: return null
        val features = (row["contract_features"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()
        return Contract.Handshake(skill, num("contract_schema"), features, (row["contract_ms"] as? JsonPrimitive)?.longOrNull)
    }

    /**
     * The working set as the model reads it, in plain lines with the time it was read. [describe] writes a time for the user ("Sat 2:30 pm").
     * Private items are left out when [privateAllowed] is false (a third-party provider), as the graph tools do.
     */
    fun render(ws: WorkingSet, describe: (Long) -> String, privateAllowed: Boolean, planOnly: Boolean = false): String {
        fun ok(o: JsonObject) = privateAllowed || (o.str("vis") ?: "normal") == "normal"
        fun okI(i: Intention) = privateAllowed || i.visibility == "normal"
        fun quote(s: String?) = "\"${s.orEmpty()}\""
        fun mins(m: Long?) = m?.let { "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}" }
        val lines = ArrayList<String>()
        val staleUndatedIds = ws.deadlines.filter { NowPicker.isStaleUndatedNudge(it, ws.readAt) }.mapTo(HashSet()) { it.id }
        ws.intentions.filter { okI(it) && (WakeCandidates.isOwn(it) || it.aboutId !in staleUndatedIds) }.take(8).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Talks you planned: " + l.joinToString("; ") { "${describe(it.dueMs)} ${it.action} about ${quote(it.about)} (id ${it.aboutId})" + if (it.reason.isNotBlank()) ": ${it.reason}" else "" }
        }
        if (planOnly) return header(ws, describe) + if (lines.isEmpty()) "No talks planned in this window." else lines.joinToString("\n")
        ws.list("appointments").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Appointments: " + l.joinToString("; ") { "${it.long("at_ms")?.let(describe) ?: "?"} ${quote(it.str("title"))}" } }
        ws.list("routines").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Routines due today: " + l.joinToString("; ") { o ->
                val window = listOfNotNull(mins(o.long("win_start")), mins(o.long("win_end"))).joinToString("–")
                quote(o.str("title")) + (if (o.bool("essential") == true) " (essential)" else "") + (if (window.isNotEmpty()) " $window" else "") + (o.str("reported")?.let { " reported $it" } ?: " not reported yet")
            }
        }
        ws.list("deadlines").filter { ok(it) && it.str("id") !in staleUndatedIds }.takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Deadlines close: " + l.joinToString("; ") {
                val whenPart = it.long("due_ms")?.let { ms -> "due ${describe(ms)}" } ?: if (it.str("horizon") == "today") "for today" else "due ?"
                "${quote(it.str("title"))} $whenPart" + (if (it.bool("hard") == true) " (hard)" else "") + " (id ${it.str("id")})"
            }
        }
        if (staleUndatedIds.isNotEmpty()) lines += "Overdue undated nudges (quiet): ${staleUndatedIds.size}"
        ws.list("waiting_for").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Waiting for: " + l.joinToString("; ") { o ->
                quote(o.str("title")) + (o.str("person")?.let { " ($it)" } ?: "") + (o.long("wake_ms")?.let { " follow up ${describe(it)}" } ?: "") + " (id ${o.str("id")})"
            }
        }
        ws.list("hurdles").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Hurdles: " + l.joinToString("; ") { o ->
                "${quote(o.str("hurdle"))} blocks ${quote(o.str("want"))}" + (o.long("due_ms")?.let { " (due ${describe(it)})" } ?: "") +
                    ((o["ways"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotEmpty() }?.let { w -> ", ways through: ${w.joinToString(", ") { quote(it) }}" } ?: "")
            }
        }
        ws.list("outcomes").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Lately: " + l.joinToString("; ") { "${it.str("type")} ${quote(it.str("about"))} (${it.long("at_ms")?.let(describe) ?: "?"})" } }
        ws.list("talks").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "What you raised lately: " + l.joinToString("; ") { "${it.str("action")} about ${quote(it.str("about"))} → ${it.str("outcome")}" + if (it.str("by")?.startsWith("gemini") == true) " (in Gemini)" else "" } }
        ws.list("fresh").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Said lately: " + l.joinToString("; ") { "${quote(it.str("words"))} (${it.long("at_ms")?.let(describe) ?: "?"}${if (it.bool("sorted") == true) "" else ", not filed yet"})" } }
        // 14/8.3 What was said lately with Jarvis, one line per talk (private ones withheld from a third party).
        if (!planOnly) ws.list("recent_talks").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Talks lately (chat and voice, kept as Talk records): " + l.joinToString("; ") { "${it.long("at_ms")?.let(describe) ?: "?"} ${quote(it.str("summary"))}" + (it.str("source")?.let { s -> " ($s)" } ?: "") }
        }
        if (!planOnly && ws.personAnchors.isEmpty()) ws.basicsAtMs?.let { at ->
            lines += "Basics (a snapshot " + (com.kbhatiya999.jarvis.core.memory.Basics.writer(ws.basicsBy)?.let { "$it wrote" } ?: "written") + " ${describe(at)}, not the truth): " + (com.kbhatiya999.jarvis.core.memory.Basics.summary(ws.basicsPayload) ?: "nothing in it")
        }
        if (ws.unsortedRaw + ws.unsortedInbox > 0) lines += "Unsorted: ${ws.unsortedRaw} raw, ${ws.unsortedInbox} in the inbox" + (ws.oldestUnsortedMs?.let { ", oldest ${describe(it)}" } ?: "")
        ws.list("state").takeIf { it.isNotEmpty() }?.let { l -> lines += "Now: " + l.joinToString("; ") { "${it.str("slot")} ${it.str("value")}" + (it.long("until_ms")?.let { u -> " until ${describe(u)}" } ?: "") } }
        return header(ws, describe) + if (lines.isEmpty()) "Nothing planned, due or recent in this window." else lines.joinToString("\n")
    }

    /**
     * 14/2.1 What this text is: the planned talks and reminders Gemini prioritised, and what is near, as a window read at one time. It is a filtered view, not everything and not the truth about how
     * things stand: how things stand is read from the graph (14/2.4), and this is used for one thing, saying what is planned next. Every prompt that carries it starts with this line.
     */
    fun header(ws: WorkingSet, describe: (Long) -> String): String =
        "(read ${describe(ws.readAt)}; $WINDOW_NOTE)\n"

    const val WINDOW_NOTE = "a filtered window: the talks and reminders Gemini prioritised and what is near (yesterday to two days ahead), not everything and not the truth about how things stand"
}

/** Keeps the working set in a file, so a cold start already knows something. */
class WorkingSetStore(private val platform: Platform) : WorkingSetCachePort {
    override fun loadSummary(): WorkingSetSummary? = load()?.toDomainSummary()

    fun load(): WorkingSet? = try {
        val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return null) as? JsonObject ?: return null
        val row = (o["row"] as? JsonObject) ?: return null
        WorkingSetReader.fromRow(row, o.long("readAt") ?: 0L, o.str("connection").orEmpty(), o.str("tz") ?: "UTC").let { it.copy(readAt = o.long("readAt") ?: 0L) }
    } catch (e: Exception) {
        null
    }

    /** Saves what the graph returned (so a later version of the app can read more of it) with when and from where it was read. */
    fun save(row: Map<String, JsonElement>, readAt: Long, connection: String, tz: String) {
        platform.writeFile(FILE, JsonObject(mapOf(
            "readAt" to JsonPrimitive(readAt), "connection" to JsonPrimitive(connection), "tz" to JsonPrimitive(tz), "row" to JsonObject(row),
        )).toString())
    }

    override fun clear() = platform.deleteFile(FILE)

    companion object {
        const val FILE = "working_set.json"
    }
}

fun WorkingSet.toDomainSummary(): WorkingSetSummary = WorkingSetSummary(
    readAt = readAt, sourceKey = connection, timeZone = tz, ready = ready, profile = profile,
    unsortedRaw = unsortedRaw, unsortedInbox = unsortedInbox, unsortedJournal = unsortedJournal,
    lastJournalMs = lastJournalMs, maxUpdatedMs = maxUpdatedMs,
)

/**
 * 86/0.4 Builds `talks` (last 2 days, max 10) and `history` (last 14 days, excluding vault) from the phone's own records
 * (`RAISED` entries in [changes] and [ledger] rows) after the graph read, without counting one raise twice.
 */
object PhoneLog {
    const val TALKS_WINDOW_MS = 2 * 86_400_000L
    const val HISTORY_WINDOW_MS = 14 * 86_400_000L
    const val TALKS_MAX = 10
    private const val MATCH_WINDOW_MS = 10 * 60_000L

    private data class Entry(
        val aboutId: String,
        val title: String,
        val action: String,
        val outcome: String?,
        val atMs: Long,
        val dueMs: Long?,
        val visibility: String,
    )

    private fun changeSpokeAt(c: PhoneChange): Long {
        val raw = c.id.removeSuffix(":now")
        return raw.substringAfterLast(':', "").toLongOrNull() ?: c.at
    }

    private fun outcomeFromAnswer(answer: String?): String? = when (answer) {
        PhoneChange.ANSWERED -> "acted"
        PhoneChange.IGNORED -> "ignored"
        else -> null
    }

    private fun outcomeFromReaction(reaction: Reaction): String? = when (reaction) {
        Reaction.ANSWERED -> "acted"
        Reaction.IGNORED -> "ignored"
        Reaction.DECLINED -> "snoozed"
        Reaction.NOT_TODAY -> "dismissed"
        else -> null
    }

    fun apply(
        ws: WorkingSet,
        changes: List<PhoneChange>,
        ledger: Ledger,
        catalogue: List<CatalogueEntry>,
        now: Long,
    ): WorkingSet {
        // Deduplicate paired `:now` and settled RAISED entries sharing the same raise id.
        val raisedByKey = LinkedHashMap<String, PhoneChange>()
        for (c in changes) {
            if (c.kind != ChangeKind.RAISED || c.target.id.isNullOrBlank()) continue
            val key = c.id.removeSuffix(":now")
            val prev = raisedByKey[key]
            val cIsNow = c.values[PhoneChange.ANSWER] == PhoneChange.RAISED_NOW
            val prevIsNow = prev?.values?.get(PhoneChange.ANSWER) == PhoneChange.RAISED_NOW
            if (prev == null || (prevIsNow && !cIsNow) || (prevIsNow == cIsNow && c.at >= prev.at)) {
                raisedByKey[key] = c
            }
        }
        val raisedChanges = raisedByKey.values.toMutableList()
        val matchedChange = BooleanArray(raisedChanges.size)

        val catById = catalogue.associateBy { it.id }
        val sectionItems: Map<String, Pair<String?, String?>> = buildMap {
            for (k in listOf("deadlines", "routines", "routine_rules", "waiting_for", "appointments")) {
                for (o in ws.list(k)) {
                    val id = o.str("id") ?: continue
                    put(id, o.str("title") to o.str("vis"))
                }
            }
            for (i in ws.intentions) {
                if (i.aboutId !in this) put(i.aboutId, i.about to i.visibility)
            }
        }

        fun resolveVis(itemId: String, change: PhoneChange?, rowTitle: String): String {
            change?.target?.visibility?.takeIf { it.isNotBlank() }?.let { return it }
            catById[itemId]?.visibility?.takeIf { it.isNotBlank() }?.let { return it }
            sectionItems[itemId]?.second?.takeIf { it.isNotBlank() }?.let { return it }
            // Private coaching pitches blank LedgerRow.title intentionally; avoid exposing blank-title unknowns.
            return if (rowTitle.isBlank()) "private" else "normal"
        }

        fun resolveTitle(itemId: String, change: PhoneChange?, rowTitle: String): String =
            change?.target?.title?.takeIf { it.isNotBlank() }
                ?: rowTitle.takeIf { it.isNotBlank() }
                ?: catById[itemId]?.title?.takeIf { it.isNotBlank() }
                ?: sectionItems[itemId]?.first?.takeIf { it.isNotBlank() }
                ?: itemId

        val combined = ArrayList<Entry>()
        val eligibleKinds = setOf(SpeakPolicy.Kind.ITEM, SpeakPolicy.Kind.LOOK, SpeakPolicy.Kind.RETRY)
        val rows = ledger.rows
            .filter {
                it.item.isNotBlank() &&
                    it.channel != SpeakPolicy.Channel.DIGEST &&
                    it.reaction != Reaction.UNDELIVERED &&
                    it.reaction != Reaction.NONE &&
                    it.origin.kind in eligibleKinds &&
                    it.origin != SpeakPolicy.Origin.HISTORY
            }
            .sortedByDescending { it.at }

        for (r in rows) {
            val exact = raisedChanges.indices.firstOrNull {
                !matchedChange[it] && raisedChanges[it].target.id == r.item && changeSpokeAt(raisedChanges[it]) == r.at
            }
            val matchIdx = exact ?: raisedChanges.indices
                .filter {
                    !matchedChange[it] &&
                        raisedChanges[it].target.id == r.item &&
                        kotlin.math.abs(changeSpokeAt(raisedChanges[it]) - r.at) <= MATCH_WINDOW_MS
                }
                .minByOrNull { kotlin.math.abs(changeSpokeAt(raisedChanges[it]) - r.at) }
                ?: -1
            val c = if (matchIdx >= 0) {
                matchedChange[matchIdx] = true
                raisedChanges[matchIdx]
            } else null
            val vis = resolveVis(r.item, c, r.title)
            if (vis == "vault") continue
            val outcome = outcomeFromReaction(r.reaction) ?: outcomeFromAnswer(c?.values?.get(PhoneChange.ANSWER))
            val action = (c?.values?.get(PhoneChange.ACTION) ?: r.action).ifBlank { "check-in" }
            combined += Entry(
                aboutId = r.item,
                title = resolveTitle(r.item, c, r.title),
                action = action,
                outcome = outcome,
                atMs = r.at,
                dueMs = r.dueMs ?: r.at,
                visibility = vis,
            )
        }

        for (idx in raisedChanges.indices) {
            if (matchedChange[idx]) continue
            val c = raisedChanges[idx]
            val id = c.target.id ?: continue
            val vis = resolveVis(id, c, c.target.title)
            if (vis == "vault") continue
            val spokeAt = changeSpokeAt(c)
            combined += Entry(
                aboutId = id,
                title = resolveTitle(id, c, c.target.title),
                action = c.values[PhoneChange.ACTION].orEmpty().ifBlank { "check-in" },
                outcome = outcomeFromAnswer(c.values[PhoneChange.ANSWER]),
                atMs = spokeAt,
                dueMs = c.long(PhoneChange.DUE) ?: spokeAt,
                visibility = vis,
            )
        }

        val historyEntries = combined.filter { it.outcome != null && it.atMs >= now - HISTORY_WINDOW_MS }.toMutableList()
        val seenHistory = historyEntries.mapTo(HashSet()) { it.aboutId to ReminderIdentity.minute(it.atMs) }
        for (r in ledger.rows) {
            if (r.origin != SpeakPolicy.Origin.HISTORY || r.item.isBlank() || r.at < now - HISTORY_WINDOW_MS) continue
            val vis = resolveVis(r.item, null, r.title.ifBlank { "history" })
            if (vis == "vault") continue
            val outcome = outcomeFromReaction(r.reaction) ?: continue
            if (!seenHistory.add(r.item to ReminderIdentity.minute(r.at))) continue
            historyEntries += Entry(
                aboutId = r.item,
                title = r.title,
                action = r.action.ifBlank { "check-in" },
                outcome = outcome,
                atMs = r.at,
                dueMs = r.dueMs ?: r.at,
                visibility = vis,
            )
        }

        val talksJson = JsonArray(
            combined
                .filter { it.atMs >= now - TALKS_WINDOW_MS }
                .sortedByDescending { it.atMs }
                .take(TALKS_MAX)
                .map { e ->
                    JsonObject(
                        mapOf(
                            "action" to JsonPrimitive(e.action),
                            "outcome" to JsonPrimitive(e.outcome ?: PhoneChange.RAISED_NOW),
                            "about" to JsonPrimitive(e.title),
                            "at_ms" to JsonPrimitive(e.atMs),
                            "by" to JsonPrimitive("phone"),
                            "vis" to JsonPrimitive(e.visibility),
                        ),
                    )
                },
        )
        val historyList = historyEntries
            .sortedByDescending { it.atMs }
            .take(WorkingSetReader.HISTORY_MAX)
            .map { e ->
                WorkingSet.History(
                    action = e.action,
                    outcome = e.outcome!!,
                    aboutId = e.aboutId,
                    dueMs = e.dueMs,
                    atMs = e.atMs,
                )
            }

        return ws.copy(
            sections = JsonObject(ws.sections + ("talks" to talksJson)),
            history = historyList,
        )
    }
}

fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
fun JsonObject.strList(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull } ?: emptyList()
