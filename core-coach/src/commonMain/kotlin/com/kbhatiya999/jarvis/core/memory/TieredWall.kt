package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Large Win #1: Tiered `inboxWall` (`Tier A` vs `Tier B`).
 *
 * Allows strict, exact-matched Cypher templates for bounded single-node scalar updates on existing
 * `Want`/`Task`/`Routine`/`Project`/`Appointment` nodes and singleton `State {slot: 'day_mode'}` — atomically
 * recording a `:PhoneChange {status: 'applied'}` audit node and bumping `PhoneSync.version` in the same
 * transaction (`~300–500 ms` with zero Chrome hops). Arbitrary writes and multi-node reasoning remain blocked
 * by [WalledGraph] and routed through Tier B (`GeminiPromptComposer` -> Chrome).
 */
object TieredWall {
    const val KIND = "tier-a"

    val ALLOWED_HORIZONS = HardRules.HORIZONS.toSet()
    val ALLOWED_STATUSES = setOf("done", "active", "waiting")
    val ALLOWED_FITS = HardRules.GTD_CONTEXTS.toSet()
    private val ALLOWED_NODE_KINDS = setOf("Want", "Task", "Routine", "Project", "Appointment")

    /** Exact allowlisted Tier A scalar update + `:PhoneChange` ('applied') + `PhoneSync` bump. */
    const val DIRECT_NODE_STATEMENT =
        "MATCH (n:Want {id: \$id}) " +
            "WHERE (n:Task OR n:Routine OR n:Project OR n:Appointment) AND NOT n:Legacy " +
            "SET n.essential = CASE WHEN \$set_essential THEN \$essential ELSE n.essential END, " +
            "n.win_start = CASE WHEN \$set_win_start THEN toInteger(\$win_start) ELSE n.win_start END, " +
            "n.win_end = CASE WHEN \$clear_win_end THEN null WHEN \$set_win_end THEN toInteger(\$win_end) ELSE n.win_end END, " +
            "n.prep_lead_min = CASE WHEN \$set_prep_lead THEN toInteger(\$prep_lead_min) ELSE n.prep_lead_min END, " +
            "n.due_at = CASE WHEN \$set_due THEN datetime({epochMillis: toInteger(\$due_ms)}) ELSE n.due_at END, " +
            "n.next_nudge_at = CASE WHEN \$clear_nudge THEN null WHEN \$set_nudge THEN datetime({epochMillis: toInteger(\$nudge_ms)}) ELSE n.next_nudge_at END, " +
            "n.wake_at = CASE WHEN \$set_status AND \$status = 'waiting' THEN CASE WHEN \$set_nudge THEN datetime({epochMillis: toInteger(\$nudge_ms)}) ELSE null END ELSE n.wake_at END, " +
            "n.horizon = CASE WHEN \$set_horizon AND \$horizon IN ['today', 'week', 'month', 'future'] THEN \$horizon ELSE n.horizon END, " +
            "n.fit = CASE WHEN \$set_fit AND \$fit IN ['desk', 'home', 'calls', 'errands', 'anywhere'] THEN \$fit ELSE n.fit END, " +
            "n.status = CASE WHEN \$set_status AND \$status IN ['done', 'active', 'waiting'] THEN \$status ELSE n.status END, " +
            "n.done_at = CASE WHEN \$set_done_at OR (\$set_status AND \$status = 'done') THEN datetime({epochMillis: toInteger(\$now_ms)}) ELSE n.done_at END, " +
            "n.waiting_since = CASE WHEN \$set_status AND \$status = 'waiting' THEN coalesce(n.waiting_since, datetime({epochMillis: toInteger(\$now_ms)})) WHEN \$set_status AND \$status IN ['active', 'done'] THEN null ELSE n.waiting_since END, " +
            "n.waiting_on = CASE WHEN \$set_waiting_on THEN left(\$waiting_on, 200) ELSE n.waiting_on END, " +
            "n.window_end = CASE WHEN \$clear_window_end THEN null ELSE n.window_end END, " +
            "n.nudge_action = null, n.nudge_reason = null, " +
            "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.by = 'phone' " +
            "WITH n " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = \$change_kind, pch.target = n.id, " +
            "pch.target_title = left(coalesce(n.title, \$target_title), 200), " +
            "pch.target_kind = coalesce(\$target_kind, head([l IN labels(n) WHERE l IN ['Routine', 'Task', 'Project', 'Appointment']])), " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(n.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH n " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN n.id AS id, sync.version AS sync_version"

    /** Exact allowlisted Tier A Day Mode update (`:State {slot: 'day_mode'}`) + `:PhoneChange` ('applied') + `PhoneSync` bump. */
    const val DIRECT_DAY_MODE_STATEMENT =
        "MERGE (s:State {slot: 'day_mode'}) " +
            "ON CREATE SET s.id = 'day_mode' " +
            "SET s.value = \$mode, s.expires_at = datetime({epochMillis: toInteger(\$expires_ms)}), " +
            "s.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), s.by = 'phone' " +
            "WITH s " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = 'day_mode', " +
            "pch.target_title = 'Day Mode', pch.target_kind = 'State', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = 'normal', pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH s " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN s.slot AS id, sync.version AS sync_version"

    /** Exact allowlisted Tier A Area review update (`:Area.reviewed_at`) + `:PhoneChange` ('applied') + `PhoneSync` bump. */
    const val DIRECT_AREA_REVIEWED_STATEMENT =
        "MATCH (a:Area {id: \$id}) " +
            "WHERE coalesce(a.archived, false) = false AND NOT a:Legacy " +
            "SET a.reviewed_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "a.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "a.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "a.by = 'phone' " +
            "WITH a " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = a.id, " +
            "pch.target_title = left(coalesce(a.title, \$target_title), 200), " +
            "pch.target_kind = 'Area', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(a.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH a " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN a.id AS id, sync.version AS sync_version"

    /** 86/1.2 Allowlisted Tier A direct Appointment create (`:Appointment:Want:Note`, `APPOINTMENT-N` code) + `:PhoneChange` + `PhoneSync` bump. */
    const val DIRECT_CREATE_APPOINTMENT_STATEMENT =
        "MERGE (ctr:Counter {id: 'codes'}) " +
            "ON CREATE SET ctr.project = 0, ctr.task = 0, ctr.routine = 0, ctr.appointment = 0 " +
            "SET ctr.appointment = coalesce(ctr.appointment, 0) + 1 " +
            "WITH ctr.appointment AS seq " +
            "MERGE (n:Appointment:Want:Note {id: \$id}) " +
            "ON CREATE SET " +
            "n.code = 'APPOINTMENT-' + toString(seq), " +
            "n.status = 'active', " +
            "n.visibility = coalesce(\$visibility, 'normal'), " +
            "n.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
            "SET n.title = left(\$title, 200), " +
            "n.starts_at = datetime({epochMillis: toInteger(\$starts_ms)}), " +
            "n.ends_at = CASE WHEN \$has_end THEN datetime({epochMillis: toInteger(\$ends_ms)}) ELSE null END, " +
            "n.repeat = CASE WHEN \$has_repeat AND (\$repeat IN ['daily', 'weekdays', 'weekly', 'monthly', 'yearly'] OR \$repeat =~ '^every:[1-9][0-9]*:(days|weeks|months)$') THEN \$repeat ELSE null END, " +
            "n.prep_lead_min = CASE WHEN \$has_prep_lead THEN toInteger(\$prep_lead_min) ELSE null END, " +
            "n.lead_days = CASE WHEN \$has_lead_days THEN toInteger(\$lead_days) ELSE null END, " +
            "n.count_from_done = CASE WHEN \$count_from_done THEN true ELSE null END, " +
            "n.is_bill = CASE WHEN \$is_bill THEN true ELSE null END, " +
            "n.amount = CASE WHEN \$has_amount THEN toFloat(\$amount) ELSE null END, " +
            "n.amount_overrides = CASE WHEN \$has_amount_overrides THEN left(\$amount_overrides, 4000) ELSE null END, " +
            "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.by = 'phone' " +
            "WITH n " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = n.id, " +
            "pch.target_title = left(n.title, 200), " +
            "pch.target_kind = 'Appointment', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(n.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH n " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN n.id AS id, sync.version AS sync_version"

    /** 86/1.2 Allowlisted Tier A direct Appointment move/edit (`starts_at`/`ends_at`/`repeat`/`prep_lead_min`) + `:PhoneChange` + `PhoneSync` bump. */
    const val DIRECT_MOVE_APPOINTMENT_STATEMENT =
        "MATCH (n:Appointment:Want {id: \$id}) " +
            "WHERE NOT n:Legacy " +
            "SET n.starts_at = datetime({epochMillis: toInteger(\$starts_ms)}), " +
            "n.ends_at = CASE WHEN \$has_end THEN datetime({epochMillis: toInteger(\$ends_ms)}) ELSE null END, " +
            "n.repeat = CASE WHEN \$has_repeat AND (\$repeat IN ['daily', 'weekdays', 'weekly', 'monthly', 'yearly'] OR \$repeat =~ '^every:[1-9][0-9]*:(days|weeks|months)$') THEN \$repeat ELSE null END, " +
            "n.prep_lead_min = CASE WHEN \$has_prep_lead THEN toInteger(\$prep_lead_min) ELSE null END, " +
            "n.lead_days = CASE WHEN \$has_lead_days THEN toInteger(\$lead_days) ELSE null END, " +
            "n.count_from_done = CASE WHEN \$count_from_done THEN true ELSE null END, " +
            "n.is_bill = CASE WHEN \$is_bill THEN true ELSE null END, " +
            "n.amount = CASE WHEN \$has_amount THEN toFloat(\$amount) ELSE null END, " +
            "n.amount_overrides = CASE WHEN \$has_amount_overrides THEN left(\$amount_overrides, 4000) ELSE null END, " +
            "n.visibility = CASE WHEN \$is_bill AND coalesce(n.visibility, 'normal') = 'normal' THEN 'private' ELSE n.visibility END, " +
            "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.by = 'phone' " +
            "WITH n " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = n.id, " +
            "pch.target_title = left(coalesce(n.title, \$target_title), 200), " +
            "pch.target_kind = 'Appointment', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(n.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH n " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN n.id AS id, sync.version AS sync_version"

    /** 86/1.2 Allowlisted Tier A direct Appointment cancel (`status = 'dropped'`) + `:PhoneChange` + `PhoneSync` bump. */
    const val DIRECT_CANCEL_APPOINTMENT_STATEMENT =
        "MATCH (n:Appointment:Want {id: \$id}) " +
            "WHERE NOT n:Legacy " +
            "SET n.status = 'dropped', " +
            "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.by = 'phone' " +
            "WITH n " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = n.id, " +
            "pch.target_title = left(coalesce(n.title, \$target_title), 200), " +
            "pch.target_kind = 'Appointment', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(n.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH n " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN n.id AS id, sync.version AS sync_version"

    /** 86/1.4 Allowlisted Tier A direct Checklist body update (`:Note {kind: 'checklist'}`) + `:PhoneChange` + `PhoneSync` bump. */
    const val DIRECT_CHECKLIST_BODY_STATEMENT =
        "MATCH (n:Note {id: \$id, kind: 'checklist'}) " +
            "WHERE NOT n:Legacy AND NOT (n)-[:IN]->(:Archive) " +
            "SET n.body = \$body, " +
            "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "n.by = 'phone' " +
            "WITH n " +
            "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET " +
            "pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = n.id, " +
            "pch.target_title = left(coalesce(n.title, \$target_title), 200), " +
            "pch.target_kind = 'Checklist', " +
            "pch.values = \$change_values, pch.why = left(\$change_why, 300), pch.source = \$change_source, " +
            "pch.capture = null, pch.at = datetime({epochMillis: toInteger(\$now_ms)}), " +
            "pch.visibility = coalesce(n.visibility, \$visibility, 'normal'), " +
            "pch.note = left(\$change_note, 200), " +
            "pch.settled_at = datetime({epochMillis: toInteger(\$now_ms)}), pch.settled_by = 'phone' " +
            "WITH n " +
            "MERGE (sync:PhoneSync {id: 'phone'}) " +
            "SET sync.version = coalesce(sync.version, 0) + 1, sync.at = datetime({epochMillis: toInteger(\$now_ms)}), sync.by = 'phone' " +
            "RETURN n.id AS id, sync.version AS sync_version"

    fun allowed(statement: String): Boolean =
        statement == DIRECT_NODE_STATEMENT ||
            statement == DIRECT_DAY_MODE_STATEMENT ||
            statement == DIRECT_AREA_REVIEWED_STATEMENT ||
            statement == DIRECT_CREATE_APPOINTMENT_STATEMENT ||
            statement == DIRECT_MOVE_APPOINTMENT_STATEMENT ||
            statement == DIRECT_CANCEL_APPOINTMENT_STATEMENT ||
            statement == DIRECT_CHECKLIST_BODY_STATEMENT ||
            statement in V2Statements.ALL // 87/0.2 the GTD writes of the v2 screens

    fun canApplyDirectNode(itemId: String, spec: DirectKnob.Spec, entry: CatalogueEntry?): Boolean {
        if (itemId.isBlank() || !spec.hasAny) return false
        if (entry == null || entry.archived) return false
        if (entry.kinds.none { it in ALLOWED_NODE_KINDS }) return false
        if (spec.newHorizon != null && spec.newHorizon !in ALLOWED_HORIZONS) return false
        if (spec.status != null && spec.status !in ALLOWED_STATUSES) return false
        if (spec.fit != null && spec.fit !in ALLOWED_FITS) return false
        return true
    }

    fun canApplyDirectAreaReviewed(areaId: String, entry: CatalogueEntry?): Boolean =
        areaId.isNotBlank() && entry != null && !entry.archived && "Area" in entry.kinds

    fun canApplyDirectChecklist(noteId: String, entry: CatalogueEntry?): Boolean =
        noteId.isNotBlank() && entry != null && !entry.archived && "Checklist" in entry.kinds

    fun buildDirectNodeWrite(
        changeId: String,
        itemId: String,
        title: String,
        targetKind: String,
        visibility: String,
        source: String,
        why: String,
        spec: DirectKnob.Spec,
        nowMs: Long,
    ): QueuedWrite {
        val valuesJson = buildJsonObject {
            put("op", "tier_a_direct")
            spec.essential?.let { put("essential", it) }
            spec.winStartMin?.let { put("win_start", it) }
            if (spec.clearWindowEnd) put("win_end", JsonNull) else spec.winEndMin?.let { put("win_end", it) }
            spec.prepLeadMin?.let { put("prep_lead_min", it) }
            spec.dueAtMs?.let { put("due_at_ms", it) }
            spec.nextNudgeAtMs?.let { put("next_nudge_at_ms", it) }
            spec.newHorizon?.let { put("horizon", it) }
            spec.fit?.let { put("fit", it) }
            spec.status?.let { put("status", it) }
            spec.waitingOn?.let { put("waiting_on", it) }
            if (spec.markDoneAt) put("done_at_ms", nowMs)
        }.toString()
        val changeKind = when {
            spec.status == "done" || spec.markDoneAt -> "done"
            spec.status == "waiting" -> "reorg"
            else -> "reorg"
        }
        val params = buildJsonObject {
            put("id", itemId)
            put("set_essential", spec.essential != null)
            put("essential", spec.essential ?: false)
            put("set_win_start", spec.winStartMin != null)
            put("win_start", spec.winStartMin ?: 0L)
            put("clear_win_end", spec.clearWindowEnd)
            put("set_win_end", spec.winEndMin != null)
            put("win_end", spec.winEndMin ?: 0L)
            put("set_prep_lead", spec.prepLeadMin != null)
            put("prep_lead_min", spec.prepLeadMin ?: 0)
            put("set_due", spec.dueAtMs != null)
            put("due_ms", spec.dueAtMs ?: 0L)
            put("clear_nudge", (spec.status == "done" || spec.status == "waiting") && spec.nextNudgeAtMs == null)
            put("set_nudge", spec.nextNudgeAtMs != null)
            put("nudge_ms", spec.nextNudgeAtMs ?: 0L)
            put("set_horizon", spec.newHorizon != null)
            put("horizon", spec.newHorizon.orEmpty())
            put("set_fit", spec.fit != null)
            put("fit", spec.fit.orEmpty())
            put("set_status", spec.status != null)
            put("status", spec.status.orEmpty())
            put("set_done_at", spec.markDoneAt)
            put("set_waiting_on", spec.waitingOn != null)
            put("waiting_on", spec.waitingOn.orEmpty())
            put("clear_window_end", spec.clearWindowEnd)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("change_kind", changeKind)
            put("target_title", title.take(200))
            put("target_kind", targetKind.ifBlank { "Routine" })
            put("change_values", valuesJson)
            put("change_why", why.ifBlank { spec.summary }.take(300))
            put("change_source", source.ifBlank { "app" })
            put("visibility", visibility.ifBlank { "normal" })
            put("change_note", "Tier A direct write by phone (${spec.summary})".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_NODE_STATEMENT, params, nowMs)
    }

    fun buildDirectDayModeWrite(
        changeId: String,
        mode: DayMode,
        dateStr: String,
        source: String,
        reason: String,
        nowMs: Long,
        expiresMs: Long,
    ): QueuedWrite {
        val valuesJson = buildJsonObject {
            put("op", "day_mode")
            put("mode", mode.id)
            put("date", dateStr)
        }.toString()
        val params = buildJsonObject {
            put("mode", mode.id)
            put("expires_ms", expiresMs)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("change_values", valuesJson)
            put("change_why", reason.ifBlank { "Day Mode set to ${mode.label}" }.take(300))
            put("change_source", source.ifBlank { "app" })
            put("change_note", "Tier A direct State {slot:'day_mode'}=${mode.id} ($dateStr)".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_DAY_MODE_STATEMENT, params, nowMs)
    }

    fun buildDirectAreaReviewedWrite(
        changeId: String,
        areaId: String,
        title: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
    ): QueuedWrite {
        val valuesJson = buildJsonObject {
            put("op", "mark_area_reviewed")
            put("reviewed_at_ms", nowMs)
        }.toString()
        val params = buildJsonObject {
            put("id", areaId)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("target_title", title.take(200))
            put("change_values", valuesJson)
            put("change_why", why.ifBlank { "Marked Area reviewed" }.take(300))
            put("change_source", source.ifBlank { "review" })
            put("visibility", visibility.ifBlank { "normal" })
            put("change_note", "Tier A direct Area.reviewed_at by phone".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_AREA_REVIEWED_STATEMENT, params, nowMs)
    }

    fun buildCreateAppointmentWrite(
        changeId: String,
        appointmentId: String,
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        visibility: String,
        source: String,
        nowMs: Long,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): QueuedWrite {
        val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
        val cleanPrep = prepLeadMin?.takeIf { it > 0 }
        val cleanLead = leadDays?.takeIf { it > 0 }
        val cleanAmount = amount?.takeIf { it.isFinite() && it >= 0.0 }
        val cleanOverrides = amountOverrides?.trim()?.takeIf { it.isNotEmpty() }?.take(4000)
        val effectiveBill = isBill || cleanAmount != null || cleanOverrides != null
        val effectiveVisibility = if (effectiveBill && visibility.trim().lowercase() == "normal") "private" else visibility.ifBlank { "normal" }
        val valuesJson = buildJsonObject {
            put("op", "create_appointment")
            put("title", title.take(200))
            put("starts_ms", startsMs)
            endsMs?.let { put("ends_ms", it) }
            cleanRepeat?.let { put("repeat", it) }
            cleanPrep?.let { put("prep_lead_min", it) }
            cleanLead?.let { put("lead_days", it) }
            if (countFromDone && cleanRepeat != null) put("count_from_done", true)
            if (effectiveBill) put("is_bill", true)
            cleanAmount?.let { put("amount", it) }
            cleanOverrides?.let { put("amount_overrides", it) }
        }.toString()
        val params = buildJsonObject {
            put("id", appointmentId)
            put("title", title.trim().take(200))
            put("starts_ms", startsMs)
            put("has_end", endsMs != null && endsMs > startsMs)
            put("ends_ms", endsMs ?: 0L)
            put("has_repeat", cleanRepeat != null)
            put("repeat", cleanRepeat.orEmpty())
            put("has_prep_lead", cleanPrep != null)
            put("prep_lead_min", cleanPrep ?: 0)
            put("has_lead_days", cleanLead != null)
            put("lead_days", cleanLead ?: 0)
            put("count_from_done", countFromDone && cleanRepeat != null)
            put("is_bill", effectiveBill)
            put("has_amount", cleanAmount != null)
            put("amount", cleanAmount ?: 0.0)
            put("has_amount_overrides", cleanOverrides != null)
            put("amount_overrides", cleanOverrides.orEmpty())
            put("visibility", effectiveVisibility)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("change_values", valuesJson)
            put("change_why", "Added appointment: ${title.trim().take(120)}".take(300))
            put("change_source", source.ifBlank { "calendar" })
            put("change_note", "Tier A direct create :Appointment by phone".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_CREATE_APPOINTMENT_STATEMENT, params, nowMs)
    }

    fun buildMoveAppointmentWrite(
        changeId: String,
        appointmentId: String,
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        visibility: String,
        source: String,
        nowMs: Long,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): QueuedWrite {
        val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
        val cleanPrep = prepLeadMin?.takeIf { it > 0 }
        val cleanLead = leadDays?.takeIf { it > 0 }
        val cleanAmount = amount?.takeIf { it.isFinite() && it >= 0.0 }
        val cleanOverrides = amountOverrides?.trim()?.takeIf { it.isNotEmpty() }?.take(4000)
        val effectiveBill = isBill || cleanAmount != null || cleanOverrides != null
        val effectiveVisibility = if (effectiveBill && visibility.trim().lowercase() == "normal") "private" else visibility.ifBlank { "normal" }
        val valuesJson = buildJsonObject {
            put("op", "move_appointment")
            put("starts_ms", startsMs)
            endsMs?.let { put("ends_ms", it) }
            cleanRepeat?.let { put("repeat", it) }
            cleanPrep?.let { put("prep_lead_min", it) }
            cleanLead?.let { put("lead_days", it) }
            if (countFromDone && cleanRepeat != null) put("count_from_done", true)
            if (effectiveBill) put("is_bill", true)
            cleanAmount?.let { put("amount", it) }
            cleanOverrides?.let { put("amount_overrides", it) }
        }.toString()
        val params = buildJsonObject {
            put("id", appointmentId)
            put("starts_ms", startsMs)
            put("has_end", endsMs != null && endsMs > startsMs)
            put("ends_ms", endsMs ?: 0L)
            put("has_repeat", cleanRepeat != null)
            put("repeat", cleanRepeat.orEmpty())
            put("has_prep_lead", cleanPrep != null)
            put("prep_lead_min", cleanPrep ?: 0)
            put("has_lead_days", cleanLead != null)
            put("lead_days", cleanLead ?: 0)
            put("count_from_done", countFromDone && cleanRepeat != null)
            put("is_bill", effectiveBill)
            put("has_amount", cleanAmount != null)
            put("amount", cleanAmount ?: 0.0)
            put("has_amount_overrides", cleanOverrides != null)
            put("amount_overrides", cleanOverrides.orEmpty())
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("target_title", title.take(200))
            put("change_values", valuesJson)
            put("change_why", "Moved appointment: ${title.take(120)}".take(300))
            put("change_source", source.ifBlank { "calendar" })
            put("visibility", effectiveVisibility)
            put("change_note", "Tier A direct move :Appointment by phone".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_MOVE_APPOINTMENT_STATEMENT, params, nowMs)
    }

    fun buildCancelAppointmentWrite(
        changeId: String,
        appointmentId: String,
        title: String,
        visibility: String,
        source: String,
        nowMs: Long,
    ): QueuedWrite {
        val valuesJson = buildJsonObject {
            put("op", "cancel_appointment")
            put("status", "dropped")
        }.toString()
        val params = buildJsonObject {
            put("id", appointmentId)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("target_title", title.take(200))
            put("change_values", valuesJson)
            put("change_why", "Cancelled appointment: ${title.take(120)}".take(300))
            put("change_source", source.ifBlank { "calendar" })
            put("visibility", visibility.ifBlank { "normal" })
            put("change_note", "Tier A direct cancel :Appointment by phone".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_CANCEL_APPOINTMENT_STATEMENT, params, nowMs)
    }

    fun buildDirectChecklistBodyWrite(
        changeId: String,
        noteId: String,
        title: String,
        body: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
    ): QueuedWrite {
        val valuesJson = buildJsonObject {
            put("op", "update_checklist_body")
            put("why", why.take(120))
        }.toString()
        val params = buildJsonObject {
            put("id", noteId)
            put("body", body)
            put("now_ms", nowMs)
            put("change_id", changeId)
            put("target_title", title.take(200))
            put("change_values", valuesJson)
            put("change_why", why.ifBlank { "Updated checklist" }.take(300))
            put("change_source", source.ifBlank { "lists" })
            put("visibility", visibility.ifBlank { "normal" })
            put("change_note", "Tier A direct Checklist body by phone".take(200))
        }
        return QueuedWrite(changeId, KIND, DIRECT_CHECKLIST_BODY_STATEMENT, params, nowMs)
    }
}
