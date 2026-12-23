package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.Pause
import com.kbhatiya999.jarvis.domain.HorizonAppointmentRecord
import com.kbhatiya999.jarvis.domain.HorizonCachePort
import com.kbhatiya999.jarvis.domain.HorizonRepositoryPort
import com.kbhatiya999.jarvis.domain.HorizonRoutineSummary
import com.kbhatiya999.jarvis.domain.HorizonSnapshot
import com.kbhatiya999.jarvis.domain.HorizonStepRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 31/3.1 What the lookahead engine needs that the working set and the catalogue do not carry: every active routine with the fields its schedule is made from and when it was last done, the pending steps
 * (and reminders) of the next 14 days, and the appointments of the next 14 days. Read-only, counts and ids and titles only, one statement ([QUERY]); kept in a file like the catalogue and read again when older
 * than [MAX_AGE_MS]. The dated wants (deadlines, 60 days) are not read again: the catalogue copy already holds their `due_at`, `due_kind`, `lead_days` and `criticality` (31/2.1).
 */
data class Horizon(
    val readAt: Long = 0, val connection: String = "",
    val routines: List<HRoutine> = emptyList(), val steps: List<HStep> = emptyList(), val appointments: List<HAppointment> = emptyList(),
) {
    /** An active routine: [routine] is the shape [com.kbhatiya999.jarvis.core.memory.RoutineSchedule] evaluates; [done60] counts its `done` reports of the last 60 days and [lastDoneMs] is the latest. */
    data class HRoutine(val routine: WorkingSet.Routine, val done60: Int = 0, val lastDoneMs: Long? = null)

    /** A pending Move with a time: a planned step, or a reminder when [action] is `remind`. [aboutId] is the item it is about. */
    data class HStep(val id: String, val action: String, val aboutId: String, val about: String, val dueMs: Long, val visibility: String = "normal") {
        val isReminder get() = action == "remind"
    }

    data class HAppointment(
        val id: String,
        val title: String,
        val atMs: Long,
        val endMs: Long?,
        val visibility: String = "normal",
        val repeat: String? = null,
        val prepLeadMin: Int? = null,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
        val doneAtMs: Long? = null,
        val isBill: Boolean = false,
        val amount: Double? = null,
        val amountOverrides: String? = null,
    )

    companion object {
        const val FILE = "horizon.json"
        const val MAX_AGE_MS = 3_600_000L

        /** The days of steps and appointments the read covers, and of dated wants the catalogue gives. */
        const val STEP_DAYS = 14
        const val APPOINTMENT_DAYS = 120
        const val DEADLINE_DAYS = 60

        val QUERY = """
CALL { MATCH (n:Routine) WHERE ${Pause.active("n")} AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  OPTIONAL MATCH (e:Event)-[:ABOUT]->(n) WHERE e.type = 'done' AND e.at IS :: ZONED DATETIME AND e.at >= datetime() - duration('P60D')
  WITH n, count(e) AS done_60, max(e.at) AS last_done
  WITH n, done_60, last_done ORDER BY n.id
  RETURN collect({id: n.id, title: n.title, essential: coalesce(n.essential, false), days: n.days, rrule: n.rrule, time_anchor: n.time_anchor, next_due_ms: CASE WHEN n.next_due_at IS :: ZONED DATETIME THEN n.next_due_at.epochMillis END,
    win_start: n.win_start, win_end: n.win_end, done_60: done_60, last_done_ms: CASE WHEN last_done IS :: ZONED DATETIME THEN last_done.epochMillis END, vis: coalesce(n.visibility, 'normal'),
    per_period: n.target_per_period, period: n.period, days_allowed: n.days_allowed, every_days: n.every_days, every_from: n.every_from, on_miss: n.on_miss, pause_until: toString(n.pause_until), ends_on: toString(n.ends_on),
    reports: [(r:Event)-[:ABOUT]->(n) WHERE r.key IS NOT NULL AND r.type IN ['done', 'skipped', 'missed', 'partial', 'unsure'] AND r.at >= datetime() - duration('P40D') | {d: right(r.key, 10), t: r.type, c: coalesce(r.count, 1)}][..45]})[..60] AS routines }
CALL { MATCH (w:Want) WHERE ${Pause.active("w")} AND w.next_nudge_at IS :: ZONED DATETIME AND w.next_nudge_at >= datetime() AND w.next_nudge_at <= datetime() + duration('P${STEP_DAYS}D') AND NOT (w)-[:IN]->(:Archive) AND coalesce(w.visibility, 'normal') <> 'vault'
  WITH w ORDER BY w.next_nudge_at, w.id
  RETURN collect({id: 'want:' + w.id, action: coalesce(w.nudge_action, 'remind'), about_id: w.id, about: w.title, due_ms: w.next_nudge_at.epochMillis, vis: coalesce(w.visibility, 'normal')})[..200] AS steps }
CALL { MATCH (n:Appointment) WHERE ${Pause.active("n")} AND n.starts_at IS :: ZONED DATETIME AND ((n.starts_at >= datetime() AND n.starts_at <= datetime() + duration('P${APPOINTMENT_DAYS}D')) OR n.repeat IN ['daily', 'weekdays', 'weekly', 'monthly', 'yearly'] OR (n.repeat IS NOT NULL AND n.repeat STARTS WITH 'every:')) AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  WITH n ORDER BY n.starts_at, n.id
  RETURN collect({id: n.id, title: n.title, at_ms: n.starts_at.epochMillis, end_ms: CASE WHEN n.ends_at IS :: ZONED DATETIME THEN n.ends_at.epochMillis END, repeat: n.repeat, prep_lead_min: n.prep_lead_min, lead_days: n.lead_days, count_from_done: coalesce(n.count_from_done, false), done_ms: CASE WHEN n.done_at IS :: ZONED DATETIME THEN n.done_at.epochMillis END, is_bill: coalesce(n.is_bill, false), amount: n.amount, amount_overrides: n.amount_overrides, vis: coalesce(n.visibility, 'normal')})[..120] AS appointments }
RETURN routines, steps, appointments
""".trim()

        /** Reads the horizon. Read-only. Throws GraphException. */
        suspend fun read(graph: GraphStore, now: Long, connection: String): Horizon {
            val r = graph.run(QUERY)
            val row = r.rows.firstOrNull()?.let { r.fields.zip(it).toMap() } ?: return Horizon(now, connection)
            return fromRow(row, now, connection)
        }

        fun fromRow(row: Map<String, JsonElement>, now: Long, connection: String): Horizon {
            fun objs(k: String) = (row[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val routines = objs("routines").mapNotNull { o ->
                val id = o.str("id") ?: return@mapNotNull null
                val days = ((o["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() } ?: emptyList()).toSet()
                HRoutine(
                    WorkingSet.Routine(id, o.str("title").orEmpty(), o.bool("essential") == true, o.long("win_start"), o.long("win_end"), null, o.str("vis") ?: "normal", days, o.str("rrule"), o.long("next_due_ms"), o.str("time_anchor"), rhythm = rhythmOf(o), reports = reportsOf(o)),
                    o.long("done_60")?.toInt() ?: 0, o.long("last_done_ms"),
                )
            }
            val steps = objs("steps").mapNotNull { o -> HStep(o.str("id") ?: return@mapNotNull null, o.str("action").orEmpty(), o.str("about_id") ?: return@mapNotNull null, o.str("about").orEmpty(), o.long("due_ms") ?: return@mapNotNull null, o.str("vis") ?: "normal") }
            val appointments = objs("appointments").mapNotNull { o ->
                HAppointment(
                    id = o.str("id") ?: return@mapNotNull null,
                    title = o.str("title").orEmpty(),
                    atMs = o.long("at_ms") ?: return@mapNotNull null,
                    endMs = o.long("end_ms"),
                    visibility = o.str("vis") ?: "normal",
                    repeat = o.str("repeat"),
                    prepLeadMin = o.long("prep_lead_min")?.toInt(),
                    leadDays = o.long("lead_days")?.toInt(),
                    countFromDone = o.bool("count_from_done") == true,
                    doneAtMs = o.long("done_ms"),
                    isBill = o.bool("is_bill") == true,
                    amount = (o["amount"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull(),
                    amountOverrides = o.str("amount_overrides"),
                )
            }
            return Horizon(now, connection, routines, steps, appointments)
        }

        /** Saves what the graph returned (a later version of the app can read more of it). */
        fun save(platform: Platform, row: Map<String, JsonElement>, readAt: Long, connection: String) {
            platform.writeFile(FILE, JsonObject(mapOf("readAt" to JsonPrimitive(readAt), "connection" to JsonPrimitive(connection), "row" to JsonObject(row))).toString())
        }

        fun saveHorizon(platform: Platform, h: Horizon) = save(platform, toRow(h), h.readAt, h.connection)

        fun load(platform: Platform): Horizon = try {
            val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return Horizon()) as JsonObject
            fromRow((o["row"] as? JsonObject) ?: return Horizon(), o.long("readAt") ?: 0L, o.str("connection").orEmpty())
        } catch (e: Exception) {
            Horizon()
        }

        private fun p(v: Any?): JsonElement = when (v) { null -> JsonNull; is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }

        /** The row shape [fromRow] reads, from a [Horizon] (what is saved). */
        fun toRow(h: Horizon): Map<String, JsonElement> = mapOf(
            "routines" to JsonArray(h.routines.map { x ->
                val r = x.routine
                JsonObject(mapOf(
                    "id" to p(r.id), "title" to p(r.title), "essential" to p(r.essential), "days" to JsonArray(r.days.sorted().map { JsonPrimitive(it) }), "rrule" to p(r.rrule), "time_anchor" to p(r.timeAnchor),
                    "next_due_ms" to p(r.nextDueMs), "win_start" to p(r.winStart), "win_end" to p(r.winEnd), "done_60" to p(x.done60), "last_done_ms" to p(x.lastDoneMs), "vis" to p(r.visibility),
                    "per_period" to p(r.rhythm.perPeriod), "period" to p(r.rhythm.period), "days_allowed" to JsonArray(r.rhythm.daysAllowed.sorted().map { JsonPrimitive(it) }), "every_days" to p(r.rhythm.everyDays),
                    "every_from" to p(r.rhythm.everyFrom), "on_miss" to p(r.rhythm.onMiss), "pause_until" to p(r.rhythm.pauseUntil), "ends_on" to p(r.rhythm.endsOn),
                    "reports" to JsonArray(r.reports.map { d -> JsonObject(mapOf("d" to p(d.day), "t" to p(d.type), "c" to p(d.count))) }),
                ))
            }),
            "steps" to JsonArray(h.steps.map { s -> JsonObject(mapOf("id" to p(s.id), "action" to p(s.action), "about_id" to p(s.aboutId), "about" to p(s.about), "due_ms" to p(s.dueMs), "vis" to p(s.visibility))) }),
            "appointments" to JsonArray(h.appointments.map { a -> JsonObject(mapOf("id" to p(a.id), "title" to p(a.title), "at_ms" to p(a.atMs), "end_ms" to p(a.endMs), "repeat" to p(a.repeat), "prep_lead_min" to p(a.prepLeadMin), "lead_days" to p(a.leadDays), "count_from_done" to p(a.countFromDone), "done_ms" to p(a.doneAtMs), "is_bill" to p(a.isBill), "amount" to p(a.amount), "amount_overrides" to p(a.amountOverrides), "vis" to p(a.visibility))) }),
        )
    }
}

fun Horizon.HRoutine.toDomainSummary(): HorizonRoutineSummary = HorizonRoutineSummary(
    id = routine.id, title = routine.title, essential = routine.essential,
    winStart = routine.winStart, winEnd = routine.winEnd, visibility = routine.visibility,
    done60 = done60, lastDoneMs = lastDoneMs,
)

fun Horizon.HStep.toDomain(): HorizonStepRecord = HorizonStepRecord(
    id = id, action = action, aboutId = aboutId, about = about, dueMs = dueMs, visibility = visibility,
)

fun Horizon.HAppointment.toDomain(): HorizonAppointmentRecord = HorizonAppointmentRecord(
    id = id, title = title, atMs = atMs, endMs = endMs, visibility = visibility, repeat = repeat, prepLeadMin = prepLeadMin,
)

fun Horizon.toDomainSnapshot(): HorizonSnapshot = HorizonSnapshot(
    readAt = readAt, sourceKey = connection,
    routines = routines.map { it.toDomainSummary() },
    steps = steps.map { it.toDomain() },
    appointments = appointments.map { it.toDomain() },
)

/** [HorizonCachePort] backed by [Horizon.load] on [platform]. */
class HorizonStore(private val platform: Platform) : HorizonCachePort {
    override fun loadSnapshot(): HorizonSnapshot = Horizon.load(platform).toDomainSnapshot()
}

/** [HorizonRepositoryPort] backed by [Horizon.read] on [graph]. */
class GraphHorizonRepository(private val graph: GraphStore) : HorizonRepositoryPort {
    override suspend fun readSnapshot(nowMs: Long, sourceKey: String): HorizonSnapshot =
        Horizon.read(graph, nowMs, sourceKey).toDomainSnapshot()

    /** Lossless read for the local cache adapter; callers above the adapter see no Cypher or JSON. */
    suspend fun readFull(nowMs: Long, sourceKey: String): Horizon =
        Horizon.read(graph, nowMs, sourceKey)
}
