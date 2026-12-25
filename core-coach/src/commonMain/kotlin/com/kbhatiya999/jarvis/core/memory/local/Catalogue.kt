package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.domain.CatalogueCachePort
import com.kbhatiya999.jarvis.domain.CatalogueRepositoryPort
import com.kbhatiya999.jarvis.domain.CatalogueSnapshot
import com.kbhatiya999.jarvis.domain.CatalogueSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One item of memory by its title: what it is, where it lives, its status. Never its long text. */
data class CatalogueEntry(
    val id: String, val kinds: List<String>, val title: String, val home: String?, val status: String?,
    val visibility: String = "normal", val updatedMs: Long = 0, val archived: Boolean = false,
    /** 31/2.1 What the structure view needs, all read-only and all optional (a copy saved before they existed has none, and the screen then says less, never guesses). [homeId] and [homeKind] are the `IN` home (null when archived or none); a Project's Area is [servesId] (a Project is not `IN` anything). */
    val homeId: String? = null, val homeKind: String? = null, val servesId: String? = null,
    val createdMs: Long? = null, val dueMs: Long? = null, val dueKind: String? = null, val leadDays: Int? = null, val criticality: Int = 0, val essential: Boolean = false, val nudgeMs: Long? = null,
    /** A Project's own `progress` (0 to 1), its open and done Tasks, the title of the first open Task and the time of its earliest pending step. */
    val progress: Double? = null, val openTasks: Int? = null, val doneTasks: Int? = null, val nextTask: String? = null, val stepMs: Long? = null,
    /** A Routine's schedule: whether it has any of `days`, `rrule`, `win_start`, `time_anchor`, `next_due_at` (null: not read). */
    val hasSchedule: Boolean? = null,
    /** 31/6.1 A Principle's `kind` (value, preference, boundary): the Direction rung of the goal ladder counts the values. */
    val principleKind: String? = null,
    /** 31/6.2 A Goal's `horizon`, `target_date`, `measure`, `unit`, `target_value`, `current_value`; the goals any Project, Routine or Goal `ADVANCES`; and when the item was last reviewed (a Goal's `last_reviewed_at`, an Area's `reviewed_at`). */
    val horizon: String? = null, val targetMs: Long? = null, val measure: String? = null, val unit: String? = null, val targetValue: Double? = null, val currentValue: Double? = null,
    val advancesIds: List<String> = emptyList(), val reviewedMs: Long? = null, val reviewEveryDays: Int? = null,
    /** 40/2.2 What an item needs first (the titles of the active wants it `DEPENDS_ON`) and what is in its way (the titles of the open Obstacles that `BLOCKS` it): Today says them in one plain line under the row. */
    val needs: List<String> = emptyList(), val blockedBy: List<String> = emptyList(),
    /** 40/1.3 How many live `IN` homes the item has (an Archive home does not count); null in a copy saved before it was read. Two or more is the "Two homes" health signal ([com.kbhatiya999.jarvis.core.memory.ParaHealth]). */
    val homeCount: Int? = null,
    /** 41/1.2 GTD context (`desk`, `home`, `calls`, `anywhere`) and whether an undated Project is open-ended on purpose (`open_ended`). */
    val fit: String? = null, val openEnded: Boolean = false,
    /** 47/1.1 GTD date/time fields on Appointment, Routine, Project, and Want. */
    val startsMs: Long? = null, val endsMs: Long? = null, val winStart: Long? = null, val winEnd: Long? = null,
    val timeAnchor: String? = null, val outcome: String? = null, val waitingOn: String? = null, val wakeAtMs: Long? = null, val heavy: Boolean = false,
    /** 47/2.1 Short human-friendly Want code (e.g. `TASK-12`) and any superseded alias codes (`alt_codes`). */
    val code: String? = null, val altCodes: List<String> = emptyList(),
    /** 52/2.1 Optional advance prep lead minutes on `:Routine` / `:Appointment`. */
    val prepLeadMin: Int? = null,
    /** 56/1.1 Count of active/waiting `:Task` or `:Routine` children on a `:Project`, plus additive `@jarvis audit` markers (`audit_mark`, `audit_reason`). */
    val nextActions: Int? = null,
    val auditMark: String? = null,
    val auditReason: String? = null,
    /** Plan 59: True when `n.essential` is explicitly set (not null) in Neo4j; preserves [essential] fallback. */
    val essentialSet: Boolean = false,
    /** Plan 59: True when a Routine uses a period/every-N quota (`target_per_period` or `every_days`). */
    val hasQuota: Boolean = false,
    /** Small Win #6: Pending Gemini-evolved follow-up (`n.nudge_action`, `n.nudge_reason`). */
    val nudgeAction: String? = null,
    val nudgeReason: String? = null,
    /** Quick Win: Original `[:FROM]->(Event)` quote that created this node. */
    val originQuote: String? = null,
    /** Schema v6 (`PROJECT-10`): Optional future timestamp until which this milestone/task stays silently parked. */
    val parkedUntilMs: Long? = null,
    /** Plan 66: Area `standard` / `charter` surfaced in Horizon 2: Areas of Focus. */
    val standard: String? = null,
    /** 84/6.1: The ids of the wants this one `DEPENDS_ON` ([StepOrder]), and when it entered `waiting`. */
    val needsIds: List<String> = emptyList(),
    val waitingSinceMs: Long? = null,
    /** 84/7.1 Bounded `:Note` body snippet (up to 500 chars, normal visibility only: never private or vault) kept offline for note viewing & local search. */
    val body: String? = null,
    /** 86/1.2 Repeat cadence (`daily`, `weekdays`, `weekly`, `monthly`, `yearly`, `every:<N>:<days|weeks|months>`) on `:Appointment` and must-confirm `:Task`. */
    val repeat: String? = null,
    /** T27 When true, a repeating chore counts forward from when it was last done (`done_at`). */
    val countFromDone: Boolean = false,
    val doneAtMs: Long? = null,
    /** T26 Bill fields on `:Appointment`: `is_bill` marks a bill even when `amount` is unknown; `amount_overrides` holds per-day JSON overrides. */
    val isBill: Boolean = false,
    val amount: Double? = null,
    val amountOverrides: String? = null,
    /** 86/1.5 True when the owner marked this `:Area` as fine to stay quiet (`Area.quiet_ok`). */
    val quietOk: Boolean = false,
    /** 87/0.1 v2 fields, all optional: the note's kind (`day_info`, `horizon`, a link has [url]), its date or horizon level, a tickler date,
     *  and an action's minutes, energy and a project's focus star. */
    val noteKind: String? = null, val onDate: String? = null, val level: Int? = null, val url: String? = null,
    val ticklerDate: String? = null, val minutes: Int? = null, val energy: String? = null, val focus: Boolean = false,
)

/**
 * The dictionary the phone searches before asking the graph: every filed item, person and thing by title (never the vault, never the earlier
 * layout's leftovers). Read whole in one statement (a personal graph is a few thousand items at most) and kept in a file; read again when older
 * than [MAX_AGE_MS], alongside the working set.
 */
object Catalogue {
    const val FILE = "catalogue.json"
    const val MAX_AGE_MS = 6 * 3_600_000L

    val QUERY = """
MATCH (n) WHERE (n:Note OR n:Project OR n:Area OR n:Resource OR n:Person) AND NOT n:Legacy AND coalesce(n.visibility, 'normal') <> 'vault' AND coalesce(n.title, n.name) IS NOT NULL
OPTIONAL MATCH (n)-[:IN]->(h)
WITH n, head(collect(h)) AS h, size([x IN collect(h) WHERE NOT x:Archive]) AS home_count,
  [l IN labels(n) WHERE NOT l IN ['Note', 'Want']] AS raw_kinds
RETURN n.id AS id,
  CASE WHEN size(raw_kinds) = 0 AND n:Note AND n.kind IN ['principle', 'protocol', 'lesson', 'dynamic', 'price', 'checklist'] THEN [toUpper(substring(n.kind, 0, 1)) + substring(n.kind, 1)] ELSE raw_kinds END AS kinds,
  coalesce(n.title, n.name) AS title, CASE WHEN h:Archive THEN null ELSE h.title END AS home,
  n.status AS status, coalesce(n.visibility, 'normal') AS vis, CASE WHEN n.updated_at IS :: ZONED DATETIME THEN n.updated_at.epochMillis END AS updated_ms, coalesce(h:Archive, false) AS archived,
  CASE WHEN h:Archive THEN null ELSE h.id END AS home_id, CASE WHEN h:Archive THEN null ELSE head([l IN labels(h) WHERE l IN ['Area', 'Project', 'Resource', 'Task']]) END AS home_kind,
  head([(n)-[:SERVES]->(a:Area) | a.id]) AS serves_id,
  CASE WHEN n.created_at IS :: ZONED DATETIME THEN n.created_at.epochMillis END AS created_ms,
  CASE WHEN n.due_at IS :: ZONED DATETIME THEN n.due_at.epochMillis END AS due_ms, n.due_kind AS due_kind, n.lead_days AS lead_days, n.criticality AS crit, coalesce(n.essential, false) AS essential,
  CASE WHEN n.next_nudge_at IS :: ZONED DATETIME THEN n.next_nudge_at.epochMillis END AS nudge_ms, n.progress AS progress,
  CASE WHEN n:Project THEN COUNT { MATCH (t:Task)-[:IN]->(n) WHERE t.status = 'active' } END AS open_tasks,
  CASE WHEN n:Project THEN COUNT { MATCH (t:Task)-[:IN]->(n) WHERE t.status = 'done' } END AS done_tasks,
  CASE WHEN n:Project THEN COUNT { MATCH (t)-[:IN]->(n) WHERE (t:Task OR t:Routine) AND t.status IN ['active', 'waiting'] AND NOT (t.status = 'waiting' AND coalesce(t.waiting_on, '') = 'paused' AND coalesce(t.wake_at > datetime(), false)) } END AS next_actions,
  CASE WHEN n:Project THEN head([(t:Task)-[:IN]->(n) WHERE t.status = 'active' | t.title]) END AS next_task,
  CASE WHEN n:Project THEN coalesce(
    head([(t:Task)-[:IN]->(n) WHERE t.status = 'active' AND t.next_nudge_at IS :: ZONED DATETIME | t.next_nudge_at.epochMillis]),
    CASE WHEN n.next_nudge_at IS :: ZONED DATETIME THEN n.next_nudge_at.epochMillis END
  ) END AS step_ms,
  CASE WHEN n:Routine THEN n.days IS NOT NULL OR n.rrule IS NOT NULL OR n.win_start IS NOT NULL OR n.time_anchor IS NOT NULL OR n.next_due_at IS NOT NULL OR n.target_per_period IS NOT NULL OR n.every_days IS NOT NULL END AS has_schedule,
  CASE WHEN n:Note AND n.kind = 'principle' THEN coalesce(n.principle_kind, 'value') END AS principle_kind,
  CASE WHEN n:Want THEN n.horizon END AS horizon,
  null AS target_ms,
  null AS measure, null AS unit, null AS target_value, null AS current_value,
  [] AS advances_ids,
  CASE WHEN n:Area AND n.reviewed_at IS :: ZONED DATETIME THEN n.reviewed_at.epochMillis END AS reviewed_ms,
  CASE WHEN n:Area THEN n.review_every_days END AS review_every_days, home_count,
  n.fit AS fit, coalesce(n.open_ended, false) AS open_ended,
  [(n)-[:DEPENDS_ON]->(d:Want) WHERE d.status IN ['active', 'waiting'] AND coalesce(d.visibility, 'normal') <> 'vault' | d.title][..3] AS needs,
  [(o:Obstacle)-[:BLOCKS]->(n) WHERE NOT coalesce(o.status, 'active') IN ['resolved', 'dropped', 'done'] AND coalesce(o.visibility, 'normal') <> 'vault' | o.title][..3] AS blocked_by,
  CASE WHEN n.starts_at IS :: ZONED DATETIME THEN n.starts_at.epochMillis END AS starts_ms,
  CASE WHEN n.ends_at IS :: ZONED DATETIME THEN n.ends_at.epochMillis END AS ends_ms,
  n.win_start AS win_start, n.win_end AS win_end, n.time_anchor AS time_anchor,
  n.outcome AS outcome, n.waiting_on AS waiting_on,
  CASE WHEN n.wake_at IS :: ZONED DATETIME THEN n.wake_at.epochMillis END AS wake_at_ms,
  coalesce(n.heavy, false) AS heavy,
  n.code AS code, coalesce(n.alt_codes, []) AS alt_codes,
  n.prep_lead_min AS prep_lead_min,
  n.audit_mark AS audit_mark, n.audit_reason AS audit_reason,
  n.essential IS NOT NULL AS essential_set,
  (n:Routine AND (n.target_per_period IS NOT NULL OR n.every_days IS NOT NULL)) AS has_quota,
  n.nudge_action AS nudge_action, n.nudge_reason AS nudge_reason,
  head([(n)-[:FROM]->(fe:Event) WHERE fe.title IS NOT NULL | left(fe.title, 220)]) AS origin_quote,
  CASE WHEN n.parked_until IS :: ZONED DATETIME THEN n.parked_until.epochMillis END AS parked_until_ms,
  CASE WHEN n:Area THEN coalesce(n.standard, n.charter) END AS standard,
  [(n)-[:DEPENDS_ON]->(d:Want) WHERE d.status IN ['active', 'waiting'] | d.id][..12] AS needs_ids,
  CASE WHEN n.waiting_since IS :: ZONED DATETIME THEN n.waiting_since.epochMillis END AS waiting_since_ms,
  CASE WHEN n:Note AND NOT n:Want AND NOT n:Obstacle AND coalesce(n.visibility, 'normal') = 'normal' AND n.body IS NOT NULL THEN left(n.body, 500) END AS body,
  n.repeat AS repeat,
  coalesce(n.count_from_done, false) AS count_from_done,
  CASE WHEN n.done_at IS :: ZONED DATETIME THEN n.done_at.epochMillis END AS done_at_ms,
  coalesce(n.is_bill, false) AS is_bill,
  n.amount AS amount,
  n.amount_overrides AS amount_overrides,
  coalesce(n.quiet_ok, false) AS quiet_ok,
  CASE WHEN n:Note THEN n.kind END AS note_kind, n.on_date AS on_date, n.level AS level, n.url AS url,
  n.tickler_date AS tickler_date, n.minutes AS minutes, n.energy AS energy, coalesce(n.focus, false) AS focus
LIMIT 5000
""".trim()

    /** Reads the catalogue. Read-only. Throws GraphException. */
    suspend fun read(graph: GraphStore): List<CatalogueEntry> {
        val r = graph.run(QUERY)
        return r.rows.mapNotNull { row -> entry(JsonObject(r.fields.zip(row).toMap())) }
    }

    private fun entry(o: JsonObject): CatalogueEntry? = CatalogueEntry(
        id = o.str("id") ?: return null,
        kinds = (o["kinds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
        title = o.str("title") ?: return null,
        home = o.str("home"), status = o.str("status"), visibility = o.str("vis") ?: "normal",
        updatedMs = o.long("updated_ms") ?: 0L, archived = o.bool("archived") == true,
        homeId = o.str("home_id"), homeKind = o.str("home_kind"), servesId = o.str("serves_id"), createdMs = o.long("created_ms"), dueMs = o.long("due_ms"), dueKind = o.str("due_kind"),
        leadDays = o.long("lead_days")?.toInt(), criticality = o.long("crit")?.toInt() ?: 0, essential = o.bool("essential") == true, nudgeMs = o.long("nudge_ms"),
        progress = (o["progress"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(), openTasks = o.long("open_tasks")?.toInt(), doneTasks = o.long("done_tasks")?.toInt(),
        nextTask = o.str("next_task"), stepMs = o.long("step_ms"), hasSchedule = o.bool("has_schedule"), principleKind = o.str("principle_kind"),
        horizon = o.str("horizon"), targetMs = o.long("target_ms"), measure = o.str("measure"), unit = o.str("unit"),
        targetValue = (o["target_value"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(), currentValue = (o["current_value"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(),
        advancesIds = (o["advances_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(), reviewedMs = o.long("reviewed_ms"), reviewEveryDays = o.long("review_every_days")?.toInt(), homeCount = o.long("home_count")?.toInt(),
        fit = o.str("fit"), openEnded = o.bool("open_ended") == true,
        needs = (o["needs"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(), blockedBy = (o["blocked_by"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
        startsMs = o.long("starts_ms"), endsMs = o.long("ends_ms"), winStart = o.long("win_start"), winEnd = o.long("win_end"),
        timeAnchor = o.str("time_anchor"), outcome = o.str("outcome"), waitingOn = o.str("waiting_on"), wakeAtMs = o.long("wake_at_ms"),
        heavy = o.bool("heavy") == true,
        code = o.str("code"),
        altCodes = (o["alt_codes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
        prepLeadMin = o.long("prep_lead_min")?.toInt(),
        nextActions = o.long("next_actions")?.toInt(),
        auditMark = o.str("audit_mark"),
        auditReason = o.str("audit_reason"),
        essentialSet = o.bool("essential_set") == true,
        hasQuota = o.bool("has_quota") == true,
        nudgeAction = o.str("nudge_action"),
        nudgeReason = o.str("nudge_reason"),
        originQuote = o.str("origin_quote"),
        parkedUntilMs = o.long("parked_until_ms"),
        standard = o.str("standard"),
        needsIds = (o["needs_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
        waitingSinceMs = o.long("waiting_since_ms"),
        body = o.str("body"),
        repeat = o.str("repeat"),
        countFromDone = o.bool("count_from_done") == true,
        doneAtMs = o.long("done_at_ms"),
        isBill = o.bool("is_bill") == true,
        amount = (o["amount"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(),
        amountOverrides = o.str("amount_overrides"),
        quietOk = o.bool("quiet_ok") == true,
        noteKind = o.str("note_kind"), onDate = o.str("on_date"), level = o.long("level")?.toInt(), url = o.str("url"),
        ticklerDate = o.str("tickler_date"), minutes = o.long("minutes")?.toInt(), energy = o.str("energy"), focus = o.bool("focus") == true,
    )

    fun save(platform: Platform, entries: List<CatalogueEntry>, readAt: Long, connection: String) {
        platform.writeFile(FILE, JsonObject(mapOf(
            "readAt" to JsonPrimitive(readAt),
            "connection" to JsonPrimitive(connection),
            "items" to JsonArray(entries.map { e ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive(e.id), "kinds" to JsonArray(e.kinds.map(::JsonPrimitive)), "title" to JsonPrimitive(e.title),
                    "home" to JsonPrimitive(e.home), "status" to JsonPrimitive(e.status), "vis" to JsonPrimitive(e.visibility),
                    "updated_ms" to JsonPrimitive(e.updatedMs), "archived" to JsonPrimitive(e.archived),
                    "home_id" to JsonPrimitive(e.homeId), "home_kind" to JsonPrimitive(e.homeKind), "serves_id" to JsonPrimitive(e.servesId), "created_ms" to JsonPrimitive(e.createdMs),
                    "due_ms" to JsonPrimitive(e.dueMs), "due_kind" to JsonPrimitive(e.dueKind), "lead_days" to JsonPrimitive(e.leadDays), "crit" to JsonPrimitive(e.criticality),
                    "essential" to JsonPrimitive(e.essential), "nudge_ms" to JsonPrimitive(e.nudgeMs), "progress" to JsonPrimitive(e.progress), "open_tasks" to JsonPrimitive(e.openTasks),
                    "done_tasks" to JsonPrimitive(e.doneTasks), "next_task" to JsonPrimitive(e.nextTask), "step_ms" to JsonPrimitive(e.stepMs), "has_schedule" to JsonPrimitive(e.hasSchedule),
                    "principle_kind" to JsonPrimitive(e.principleKind), "horizon" to JsonPrimitive(e.horizon), "target_ms" to JsonPrimitive(e.targetMs), "measure" to JsonPrimitive(e.measure), "unit" to JsonPrimitive(e.unit),
                    "target_value" to JsonPrimitive(e.targetValue), "current_value" to JsonPrimitive(e.currentValue), "advances_ids" to JsonArray(e.advancesIds.map(::JsonPrimitive)), "reviewed_ms" to JsonPrimitive(e.reviewedMs),
                    "review_every_days" to JsonPrimitive(e.reviewEveryDays), "home_count" to JsonPrimitive(e.homeCount), "fit" to JsonPrimitive(e.fit), "open_ended" to JsonPrimitive(e.openEnded), "needs" to JsonArray(e.needs.map(::JsonPrimitive)), "blocked_by" to JsonArray(e.blockedBy.map(::JsonPrimitive)),
                    "starts_ms" to JsonPrimitive(e.startsMs), "ends_ms" to JsonPrimitive(e.endsMs), "win_start" to JsonPrimitive(e.winStart), "win_end" to JsonPrimitive(e.winEnd),
                    "time_anchor" to JsonPrimitive(e.timeAnchor), "outcome" to JsonPrimitive(e.outcome), "waiting_on" to JsonPrimitive(e.waitingOn), "wake_at_ms" to JsonPrimitive(e.wakeAtMs), "heavy" to JsonPrimitive(e.heavy),
                    "code" to JsonPrimitive(e.code), "alt_codes" to JsonArray(e.altCodes.map(::JsonPrimitive)), "prep_lead_min" to JsonPrimitive(e.prepLeadMin),
                    "next_actions" to JsonPrimitive(e.nextActions), "audit_mark" to JsonPrimitive(e.auditMark), "audit_reason" to JsonPrimitive(e.auditReason),
                    "essential_set" to JsonPrimitive(e.essentialSet), "has_quota" to JsonPrimitive(e.hasQuota),
                    "nudge_action" to JsonPrimitive(e.nudgeAction), "nudge_reason" to JsonPrimitive(e.nudgeReason),
                    "origin_quote" to JsonPrimitive(e.originQuote),
                    "parked_until_ms" to JsonPrimitive(e.parkedUntilMs),
                    "standard" to JsonPrimitive(e.standard),
                    "needs_ids" to JsonArray(e.needsIds.map(::JsonPrimitive)),
                    "waiting_since_ms" to JsonPrimitive(e.waitingSinceMs),
                    "body" to JsonPrimitive(e.body),
                    "repeat" to JsonPrimitive(e.repeat),
                    "count_from_done" to JsonPrimitive(e.countFromDone),
                    "done_at_ms" to JsonPrimitive(e.doneAtMs),
                    "is_bill" to JsonPrimitive(e.isBill),
                    "amount" to JsonPrimitive(e.amount),
                    "amount_overrides" to JsonPrimitive(e.amountOverrides),
                    "quiet_ok" to JsonPrimitive(e.quietOk),
                    "note_kind" to JsonPrimitive(e.noteKind), "on_date" to JsonPrimitive(e.onDate), "level" to JsonPrimitive(e.level), "url" to JsonPrimitive(e.url),
                    "tickler_date" to JsonPrimitive(e.ticklerDate), "minutes" to JsonPrimitive(e.minutes), "energy" to JsonPrimitive(e.energy), "focus" to JsonPrimitive(e.focus),
                ))
            }),
        )).toString())
    }

    /** What was saved: the items, when they were read, and from which database. Empty when nothing was saved or the file is damaged. */
    fun load(platform: Platform): Saved = try {
        val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return Saved()) as JsonObject
        Saved((o["items"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::entry) } ?: emptyList(), o.long("readAt") ?: 0L, o.str("connection").orEmpty())
    } catch (e: Exception) {
        Saved()
    }

    data class Saved(val items: List<CatalogueEntry> = emptyList(), val readAt: Long = 0, val connection: String = "")

    fun asDocs(entries: List<CatalogueEntry>): List<Doc> = entries.map { e ->
        Doc(
            kind = "memory", title = e.title, id = e.id, time = e.updatedMs, visibility = e.visibility,
            text = listOfNotNull(
                e.kinds.joinToString(" ").ifBlank { null }, e.home?.let { "in $it" }, e.status?.takeIf { it != "active" }, if (e.archived) "archived" else null,
                e.body?.takeIf { it.isNotBlank() },
            ).joinToString(", "),
            rank = LocalSearch.paraRank(e),
        )
    }
}

fun CatalogueEntry.toDomainSummary(): CatalogueSummary = CatalogueSummary(
    id = id, kinds = kinds, title = title, home = home, status = status,
    visibility = visibility, updatedMs = updatedMs, archived = archived,
)

/** [CatalogueCachePort] backed by [Catalogue.load] on [platform]. */
class CatalogueStore(private val platform: Platform) : CatalogueCachePort {
    override fun loadSnapshot(): CatalogueSnapshot {
        val saved = Catalogue.load(platform)
        return CatalogueSnapshot(items = saved.items.map { it.toDomainSummary() }, readAt = saved.readAt, sourceKey = saved.connection)
    }

    override fun summaries(): List<CatalogueSummary> = Catalogue.load(platform).items.map { it.toDomainSummary() }
    override fun readAt(): Long = Catalogue.load(platform).readAt
    override fun sourceKey(): String = Catalogue.load(platform).connection
}

/** [CatalogueRepositoryPort] backed by [Catalogue.read] on [graph]. */
class GraphCatalogueRepository(private val graph: GraphStore) : CatalogueRepositoryPort {
    override suspend fun readSummaries(): List<CatalogueSummary> =
        Catalogue.read(graph).map { it.toDomainSummary() }

    /** Lossless read for the local cache adapter; callers above the adapter see no Cypher or JSON. */
    suspend fun readAll(): List<CatalogueEntry> = Catalogue.read(graph)
}
