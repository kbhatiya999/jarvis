package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.agent.UtcClock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.FreeRouter
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.Connection
import dev.freellm.LlmEvent
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.RunPolicy
import dev.freellm.RunState
import dev.freellm.FreeLlm
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall

/**
 * 76/5.2 The item inspector's mutations (due, horizon, nudge, fit, pause, wait, resume, next action, area review, history) moved out of [Memory]
 * as extensions: [Memory] keeps every public member as a one-line forwarder, so no caller changed. First step of the delegate split of Memory.kt.
 */

/** Builds a live view of one item (from projected Catalogue + WorkingSet overlay) for [ItemDetailScreen]. */
internal fun Memory.itemDetailImpl(id: String): ItemDetail? {
    val cleanId = id.trim()
    if (cleanId.isEmpty()) return null
    val ws = currentWorkingSet()
    val catList = projectedCatalogue()
    val cat = catList.firstOrNull { it.id == cleanId }
    val dl = ws?.deadlines.orEmpty().firstOrNull { it.id == cleanId }
    val rt = ws?.routines.orEmpty().firstOrNull { it.id == cleanId }
    val ap = ws?.appointments.orEmpty().firstOrNull { it.id == cleanId }
    val wf = ws?.waitingFor.orEmpty().firstOrNull { it.id == cleanId }
    val step = ws?.intentions.orEmpty().firstOrNull { it.aboutId == cleanId }
    val pendingRemind = changes.all().firstOrNull {
        !it.settled && it.kind == ChangeKind.REMIND && "${ChangeTarget.PHONE_PREFIX}${it.id}" == cleanId
    }
    if (cat == null && dl == null && rt == null && ap == null && wf == null && step == null && pendingRemind == null) {
        return null
    }
    val kind = cat?.let { ParaTree.kindOf(it) }
        ?: when {
            ap != null -> "Appointment"
            rt != null -> "Routine"
            else -> pendingRemind?.target?.kind?.takeIf { it.isNotBlank() } ?: "Task"
        }
    val title = cat?.title
        ?: dl?.title
        ?: rt?.title
        ?: ap?.title
        ?: wf?.title
        ?: step?.about
        ?: pendingRemind?.values?.get(PhoneChange.TEXT)?.takeIf { it.isNotBlank() }
        ?: pendingRemind?.target?.title
        ?: cleanId
    val code = cat?.code ?: dl?.code ?: rt?.code ?: ap?.code ?: wf?.code ?: step?.code
    val altCodes = (cat?.altCodes.orEmpty() + dl?.altCodes.orEmpty() + step?.altCodes.orEmpty()).distinct()
    val pendingSync = cleanId.startsWith(ChangeTarget.PHONE_PREFIX) ||
        changes.all().any {
            !it.settled && !it.bookkeeping && it.kind != ChangeKind.WITHDRAW &&
                (it.target.id == cleanId || "${ChangeTarget.PHONE_PREFIX}${it.id}" == cleanId)
        }
    val status = cat?.status ?: if (wf != null) "waiting" else "active"
    val paused = cat?.waitingOn == "paused" && status == "waiting"
    val horizon = dl?.horizon ?: cat?.horizon
    val band = dl?.timeAnchor ?: rt?.timeAnchor ?: cat?.timeAnchor
    val fit = dl?.fit ?: step?.fit?.takeIf { it.isNotBlank() } ?: cat?.fit
    val dueMs = dl?.dueMs ?: cat?.dueMs
    val dueKind = cat?.dueKind ?: if (dl?.hard == true) "hard" else if (dl?.dueMs != null) "soft" else "none"
    val startsMs = ap?.atMs ?: cat?.startsMs
    val endsMs = ap?.endMs ?: cat?.endsMs
    val nudgeMs = step?.dueMs ?: dl?.nextNudgeMs ?: cat?.nudgeMs
    val heavy = (cat?.heavy == true) || (ws?.heavyIds?.contains(cleanId) == true)
    val homeId = cat?.homeId ?: cat?.servesId
    val homeTitle = cat?.home ?: homeId?.let { hid -> catList.firstOrNull { it.id == hid }?.title }
    val paraAnchor = runCatching { paraPath(cat?.servesId ?: cleanId)?.anchor }.getOrNull()
        ?: if (kind in setOf("Project", "Area", "Resource")) cleanId else cat?.homeId

    val matchingHurdles = ws?.hurdles.orEmpty().filter { it.matches(cleanId, title) }
    val hurdles = (matchingHurdles.map { it.title } + cat?.blockedBy.orEmpty()).distinct()
    val protocols = matchingHurdles.flatMap { it.ways }.filter { it.isNotBlank() }.distinct()
    val dependsOn = cat?.needs.orEmpty()

    val childTasks = if (kind == "Project") {
        catList.filter { it.homeId == cleanId && !it.archived && "Task" in it.kinds && it.status != "dropped" }
            .sortedWith(
                compareBy<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.status == "done" }
                    .thenBy { it.stepOrder ?: Int.MAX_VALUE }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
            .map { child ->
                val childDl = ws?.deadlines.orEmpty().firstOrNull { it.id == child.id }
                ItemChildTask(
                    id = child.id,
                    title = child.title,
                    code = child.code,
                    status = child.status,
                    horizon = childDl?.horizon ?: child.horizon,
                    fit = childDl?.fit ?: child.fit,
                    dueMs = childDl?.dueMs ?: child.dueMs,
                    dueKind = child.dueKind,
                    pendingSync = child.id.startsWith(ChangeTarget.PHONE_PREFIX) || ws?.changedOnPhone?.contains(child.id) == true,
                )
            }
    } else emptyList()

    val openTasks = if (kind == "Project") {
        childTasks.count { it.status == null || it.status == "active" }.takeIf { childTasks.isNotEmpty() || cat?.openTasks == null }
            ?: cat?.openTasks
    } else null
    val doneTasks = if (kind == "Project") cat?.doneTasks else null

    return ItemDetail(
        id = cleanId,
        title = title,
        kind = kind,
        code = code,
        altCodes = altCodes,
        pendingSync = pendingSync,
        status = status,
        paused = paused,
        archived = cat?.archived == true,
        visibility = cat?.visibility ?: dl?.visibility ?: rt?.visibility ?: ap?.visibility ?: wf?.visibility ?: step?.visibility ?: "normal",
        homeId = homeId,
        homeTitle = homeTitle,
        servesId = cat?.servesId,
        paraAnchor = paraAnchor,
        horizon = horizon,
        band = band,
        fit = fit,
        dueMs = dueMs,
        dueKind = dueKind,
        startsMs = startsMs,
        endsMs = endsMs,
        nudgeMs = nudgeMs,
        winStart = rt?.winStart ?: cat?.winStart,
        winEnd = rt?.winEnd ?: cat?.winEnd,
        prepLeadMin = rt?.prepLeadMin ?: ap?.prepLeadMin ?: cat?.prepLeadMin,
        waitingOn = wf?.waitingOn?.takeIf { it.isNotBlank() } ?: cat?.waitingOn,
        wakeAtMs = wf?.wakeMs ?: cat?.wakeAtMs,
        heavy = heavy,
        outcome = cat?.outcome,
        openTasks = openTasks,
        doneTasks = doneTasks,
        childTasks = childTasks,
        hurdles = hurdles,
        protocols = protocols,
        dependsOn = dependsOn,
        auditMark = cat?.auditMark,
        auditReason = cat?.auditReason,
        body = cat?.body,
    )
}

/** 47/3.1 Loads merged Neo4j `:Event` history (without raw `was` blobs) + local unsettled [PhoneChange]/[QueuedWrite] timeline. */
internal suspend fun Memory.loadItemHistoryImpl(id: String): List<ItemHistory.Entry> {
    val cleanId = id.trim()
    if (cleanId.isEmpty()) return emptyList()
    val local = ItemHistory.fromLocalChanges(cleanId, changes.all(), queue.items(), copyReport.value.conflicts, now)
    if (cleanId.startsWith(ChangeTarget.PHONE_PREFIX) || !settings.neo4jConfigured || !settings.graphReady) {
        return local
    }
    val graphEntries = try {
        val stmt = ItemHistory.timelineStatement(cleanId, privateAllowed = true)
        ItemHistory.fromGraphRows(reader.read(stmt.text, stmt.json))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    return ItemHistory.merge(graphEntries, local)
}

/** Convenience wrapper for `setHorizon` used by [ItemDetailScreen]. */
internal suspend fun Memory.setItemHorizonImpl(id: String, horizon: String, band: String? = null): EditNowResult =
    setHorizon(id, horizon, band, Source.TEXT)

/** 47/3.2 Updates planned reminder/nudge (`atMs == null` clears it) for item [id]. */
internal suspend fun Memory.setItemNudgeImpl(id: String, atMs: Long?): EditNowResult {
    val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
    val cand = Candidate(detail.id, detail.kind.lowercase(), detail.title, detail.dueMs, detail.visibility, code = detail.code, altCodes = detail.altCodes)
    return if (atMs == null) cancelReminder(cand) else later(cand, atMs)
}

internal fun Memory.patchLocalNodeFit(itemId: String, cleanFit: String, updatedAtMs: Long) {
    patchCatalogue { cur ->
        cur.map { c -> if (c.id == itemId) c.copy(fit = cleanFit, updatedMs = updatedAtMs) else c }
    }
    patchWs { cur ->
        fun patchRow(o: JsonObject): JsonObject =
            if (o.str("id") != itemId) o else JsonObject(o + mapOf("fit" to JsonPrimitive(cleanFit), "upd_ms" to JsonPrimitive(updatedAtMs)))
        cur.copy(
            sections = JsonObject(
                cur.sections + mapOf(
                    "routines" to JsonArray(cur.list("routines").map(::patchRow)),
                    "routine_rules" to JsonArray(cur.list("routine_rules").map(::patchRow)),
                    "deadlines" to JsonArray(cur.list("deadlines").map(::patchRow)),
                ),
            ),
        )
    }
}

/** 47/3.2 + 67/1.2 Sets GTD context (`desk | home | calls | anywhere`) on item [id], using Tier A direct Cypher when eligible behind `inboxWall`. */
internal suspend fun Memory.setItemFitImpl(id: String, fit: String): EditNowResult {
    val cleanFit = fit.trim().lowercase()
    if (cleanFit !in TieredWall.ALLOWED_FITS) {
        return EditNowResult(false, "Context must be desk, home, calls, or anywhere.")
    }
    val entry = projectedCatalogue().firstOrNull { it.id == id }
    val spec = DirectKnob.Spec(summary = "context @$cleanFit", fit = cleanFit)
    if (wall && TieredWall.canApplyDirectNode(id, spec, entry) && settings.neo4jConfigured && settings.graphReady && entry != null) {
        val t0 = jarvis.platform.nowMillis()
        val w = TieredWall.buildDirectNodeWrite(
            changeId = "tier-a:fit:$id:$t0",
            itemId = id,
            title = entry.title,
            targetKind = ParaTree.kindOf(entry),
            visibility = entry.visibility,
            source = "app",
            why = spec.summary,
            spec = spec,
            nowMs = t0,
        )
        var fallbackToTierB = false
        try {
            val res = graph.run(w.statement, w.params, write = true)
            val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
            if (res.rows.isNotEmpty()) {
                patchLocalNodeFit(id, cleanFit, t0)
                recomputeView()
                planNextWake()
                val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
                JarvisLog.i("TieredWall", "Tier A set_fit $id -> @$cleanFit in ${elapsedMs}ms (sync=$syncVer) -> :PhoneChange(applied)")
                jarvis.chats.note(Message.ROUTE, "tier A direct write · ${entry.code ?: entry.title} · @$cleanFit (${elapsedMs}ms)")
                return EditNowResult(true, "Updated context of “${entry.title}” to @$cleanFit (${elapsedMs}ms).")
            }
            fallbackToTierB = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
                fallbackToTierB = true
            } else {
                patchLocalNodeFit(id, cleanFit, t0)
                recomputeView()
                planNextWake()
                queue.add(w)
                JarvisLog.w("TieredWall", "Tier A set_fit offline for $id; queued direct write", e)
                jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${entry.code ?: entry.title} · @$cleanFit")
                return EditNowResult(true, "Saved @$cleanFit locally and queued direct sync.")
            }
        }
        if (!fallbackToTierB) {
            return EditNowResult(true, "Updated context of “${entry.title}” to @$cleanFit.")
        }
    }
    return runItemMutation(
        id = id,
        op = ReorgRequest.Op.SET_FIT,
        arg = ReorgRequest.Arg(fit = cleanFit),
        why = "context @$cleanFit",
        fallbackFeature = Contract.F_ITEM_CODES,
        queueKind = "set_fit",
        directCypher = "MATCH (w:Want {id: \$id}) SET w.fit = \$to, w.updated_at = datetime({epochMillis: \$now}) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id",
        directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id))
            put("to", JsonPrimitive(cleanFit))
            put("why", JsonPrimitive("context @$cleanFit"))
            put("now", JsonPrimitive(now))
        },
        replyText = "Updated context of “%s” to @$cleanFit.",
    )
}

/** 67/1.2 Tier A atomic Area review stamp (`:Area.reviewed_at` + `:PhoneChange {status: 'applied'}` + `PhoneSync` bump). */
internal suspend fun Memory.markAreaReviewedImpl(areaId: String, source: String = "review"): EditNowResult {
    val entry = projectedCatalogue().firstOrNull { it.id == areaId && !it.archived && "Area" in it.kinds }
        ?: return EditNowResult(false, "Area not found in memory.")
    val t0 = jarvis.platform.nowMillis()
    patchCatalogue { cur ->
        cur.map { c -> if (c.id == areaId) c.copy(reviewedMs = t0, updatedMs = t0) else c }
    }
    recomputeView()
    if (!TieredWall.canApplyDirectAreaReviewed(areaId, entry)) {
        return EditNowResult(false, "Area cannot be stamped right now.")
    }
    val w = TieredWall.buildDirectAreaReviewedWrite(
        changeId = "tier-a:area-review:$areaId:$t0",
        areaId = areaId,
        title = entry.title,
        visibility = entry.visibility,
        source = source,
        why = "Area “${entry.title}” marked reviewed",
        nowMs = t0,
    )
    if (!settings.neo4jConfigured || !settings.graphReady) {
        queue.add(w)
        JarvisLog.i("TieredWall", "Tier A mark_area_reviewed queued locally (Neo4j unready) for $areaId")
        return EditNowResult(true, "Marked “${entry.title}” reviewed locally and queued direct sync.")
    }
    return try {
        val res = graph.run(w.statement, w.params, write = true)
        val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
        if (res.rows.isNotEmpty()) {
            val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
            JarvisLog.i("TieredWall", "Tier A mark_area_reviewed $areaId in ${elapsedMs}ms (sync=$syncVer) -> :PhoneChange(applied)")
            jarvis.chats.note(Message.ROUTE, "tier A area reviewed · ${entry.title} (${elapsedMs}ms)")
            EditNowResult(true, "Marked “${entry.title}” reviewed (${elapsedMs}ms).")
        } else {
            EditNowResult(false, "Area “${entry.title}” was not found in Neo4j.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
            JarvisLog.w("TieredWall", "Tier A mark_area_reviewed blocked by wall for $areaId", e)
            EditNowResult(false, "Could not mark “${entry.title}” reviewed right now.")
        } else {
            queue.add(w)
            JarvisLog.w("TieredWall", "Tier A mark_area_reviewed offline for $areaId; queued direct write", e)
            jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${entry.title} · mark_area_reviewed")
            EditNowResult(true, "Marked “${entry.title}” reviewed locally and queued direct sync.")
        }
    }
}

/** 47/3.2 Updates due date/firmness (`due_kind = hard|soft|none`) or Appointment `starts_at`/`ends_at`. */
internal suspend fun Memory.setItemDueImpl(id: String, dueMs: Long?, dueKind: String, endMs: Long? = null): EditNowResult {
    val cleanKind = dueKind.trim().lowercase()
    if (cleanKind !in setOf("hard", "soft", "none")) {
        return EditNowResult(false, "Due kind must be hard, soft, or none.")
    }
    val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
    if (detail.kind != "Appointment" && cleanKind != "none" && dueMs == null) {
        return EditNowResult(false, "Pick a date/time for a $cleanKind deadline.")
    }
    if (detail.kind != "Appointment" && dueMs != null && wall) {
        val entry = projectedCatalogue().firstOrNull { it.id == id }
        val (nextNudge, clearWin, nextHz) = DirectKnob.dueMoveCleanup(dueMs, jarvis.agent.clock, now)
        val spec = DirectKnob.Spec(
            dueAtMs = dueMs,
            nextNudgeAtMs = nextNudge,
            clearWindowEnd = clearWin,
            newHorizon = nextHz,
            summary = "due ${jarvis.agent.clock.describe(dueMs)}",
        )
        if (entry != null && TieredWall.canApplyDirectNode(id, spec, entry) && settings.neo4jConfigured && settings.graphReady) {
            val t0 = jarvis.platform.nowMillis()
            val w = TieredWall.buildDirectNodeWrite(
                changeId = "tier-a:due:$id:$t0",
                itemId = id,
                title = entry.title,
                targetKind = ParaTree.kindOf(entry),
                visibility = entry.visibility,
                source = "item",
                why = spec.summary,
                spec = spec,
                nowMs = t0,
            )
            val synth = PhoneChange(
                "tier-a:due:$id:$t0",
                t0,
                ChangeKind.REORG,
                ChangeTarget(id, ParaTree.kindOf(entry), entry.title, entry.visibility),
                mapOf(
                    PhoneChange.OP to ReorgRequest.Op.MOVE_DATE.wire,
                    PhoneChange.TO to dueMs.toString(),
                    PhoneChange.DUE_KIND to cleanKind,
                ),
                spec.summary,
                "item",
            )
            try {
                val res = graph.run(w.statement, w.params, write = true)
                if (res.rows.isNotEmpty()) {
                    patchWs { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), t0, catalogueItems(), jarvis.agent.clock::localDate).view
                    }
                    patchCatalogue { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), t0)
                    }
                    recomputeView()
                    planNextWake()
                    return EditNowResult(true, "Updated timing for “${entry.title}”.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!(e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL)) {
                    if (e is GraphException && e.unreachable) graphDownAt = t0
                    patchWs { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), t0, catalogueItems(), jarvis.agent.clock::localDate).view
                    }
                    patchCatalogue { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), t0)
                    }
                    queue.add(w)
                    recomputeView()
                    planNextWake()
                    return EditNowResult(true, "Saved timing locally and queued direct sync.")
                }
            }
        }
    }
    val why = when {
        detail.kind == "Appointment" && dueMs != null -> "appointment -> ${jarvis.agent.clock.describe(dueMs)}"
        cleanKind == "none" && dueMs == null -> "cleared deadline"
        else -> "due ${dueMs?.let(jarvis.agent.clock::describe).orEmpty()} ($cleanKind)".trim()
    }
    val directCypher = if (detail.kind == "Appointment") {
        val sets = buildList {
            if (dueMs != null) add("w.starts_at = datetime({epochMillis: \$to})")
            if (endMs != null) add("w.ends_at = datetime({epochMillis: \$endMs})")
            add("w.updated_at = datetime({epochMillis: \$now})")
        }.joinToString(", ")
        "MATCH (w:Appointment {id: \$id}) SET $sets " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
    } else {
        "MATCH (w:Want {id: \$id}) SET w.due_at = CASE WHEN \$dueKind = 'none' AND \$to IS NULL THEN null WHEN \$to IS NOT NULL THEN datetime({epochMillis: \$to}) ELSE w.due_at END, w.due_kind = \$dueKind, w.updated_at = datetime({epochMillis: \$now}) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
    }
    val directParams = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(id))
        put("to", dueMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("endMs", endMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("dueKind", JsonPrimitive(cleanKind))
        put("why", JsonPrimitive(why))
        put("now", JsonPrimitive(now))
    }
    val reply = if (cleanKind == "none" && dueMs == null) "Cleared deadline on “%s”." else "Updated timing for “%s”."
    return runItemMutation(
        id = id,
        op = ReorgRequest.Op.MOVE_DATE,
        arg = ReorgRequest.Arg(atMs = dueMs, dueKind = cleanKind, endMs = endMs),
        why = why,
        fallbackFeature = Contract.F_REORG,
        queueKind = "move_date",
        directCypher = directCypher,
        directParams = directParams,
        replyText = reply,
    )
}

/** 47/3.2 Marks [id] as GTD Waiting For (`waiting_on` + `waiting_since` + optional `wake_at` follow-up). */
internal suspend fun Memory.waitForItemImpl(id: String, waitingOn: String, wakeMs: Long? = null): EditNowResult {
    val who = waitingOn.trim()
    if (who.isEmpty()) return EditNowResult(false, "Say who or what it is waiting on.")
    if (wall && settings.neo4jConfigured && settings.graphReady) {
        val entry = projectedCatalogue().firstOrNull { it.id == id }
        val spec = DirectKnob.Spec(
            status = "waiting",
            waitingOn = who,
            nextNudgeAtMs = wakeMs,
            clearWindowEnd = true,
            summary = "waiting on $who",
        )
        if (entry != null && TieredWall.canApplyDirectNode(id, spec, entry)) {
            val t0 = jarvis.platform.nowMillis()
            val w = TieredWall.buildDirectNodeWrite(
                changeId = "tier-a:wait:$id:$t0",
                itemId = id,
                title = entry.title,
                targetKind = ParaTree.kindOf(entry),
                visibility = entry.visibility,
                source = "item",
                why = spec.summary,
                spec = spec,
                nowMs = t0,
            )
            val synth = PhoneChange(
                "tier-a:wait:$id:$t0",
                t0,
                ChangeKind.REORG,
                ChangeTarget(id, ParaTree.kindOf(entry), entry.title, entry.visibility),
                buildMap { put(PhoneChange.OP, ReorgRequest.Op.WAIT_FOR.wire); put(PhoneChange.TO, who); wakeMs?.let { put(PhoneChange.UNTIL, it.toString()) } },
                spec.summary,
                "item",
            )
            try {
                val res = graph.run(w.statement, w.params, write = true)
                if (res.rows.isNotEmpty()) {
                    patchWs { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), t0, catalogueItems(), jarvis.agent.clock::localDate).view
                    }
                    patchCatalogue { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), t0)
                    }
                    jarvis.agent.timedReminders.cancelForAbout(id)
                    recomputeView()
                    planNextWake()
                    return EditNowResult(true, "Marked “${entry.title}” as waiting on $who.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!(e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL)) {
                    if (e is GraphException && e.unreachable) graphDownAt = t0
                    patchWs { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), t0, catalogueItems(), jarvis.agent.clock::localDate).view
                    }
                    patchCatalogue { cur ->
                        com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), t0)
                    }
                    queue.add(w)
                    jarvis.agent.timedReminders.cancelForAbout(id)
                    recomputeView()
                    planNextWake()
                    return EditNowResult(true, "Saved waiting status locally and queued direct sync.")
                }
            }
        }
    }
    val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = \$to, w.waiting_since = coalesce(w.waiting_since, datetime({epochMillis: \$now})), w.wake_at = CASE WHEN \$wake IS NOT NULL THEN datetime({epochMillis: \$wake}) ELSE null END, w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
        "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
        "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
    val directParams = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(id))
        put("to", JsonPrimitive(who))
        put("wake", wakeMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("why", JsonPrimitive("waiting on $who"))
        put("now", JsonPrimitive(now))
    }
    return runItemMutation(
        id = id,
        op = ReorgRequest.Op.WAIT_FOR,
        arg = ReorgRequest.Arg(waitingOn = who, atMs = wakeMs),
        why = "waiting on $who",
        fallbackFeature = Contract.F_ITEM_CODES,
        queueKind = "wait_for",
        directCypher = directCypher,
        directParams = directParams,
        replyText = "Marked “%s” as waiting on $who.",
    )
}

/** 47/3.2 Pauses [id] until [wakeMs]. */
internal suspend fun Memory.pauseItemImpl(id: String, wakeMs: Long): EditNowResult {
    val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = 'paused', w.wake_at = datetime({epochMillis: \$wake}), w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
        "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
        "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
    val directParams = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(id))
        put("wake", JsonPrimitive(wakeMs))
        put("why", JsonPrimitive("paused until ${jarvis.agent.clock.describe(wakeMs)}"))
        put("now", JsonPrimitive(now))
    }
    return runItemMutation(
        id = id,
        op = ReorgRequest.Op.PAUSE,
        arg = ReorgRequest.Arg(atMs = wakeMs),
        why = "paused until ${jarvis.agent.clock.describe(wakeMs)}",
        fallbackFeature = Contract.F_PAUSE,
        queueKind = "pause",
        directCypher = directCypher,
        directParams = directParams,
        replyText = "Paused “%s” until ${jarvis.agent.clock.describe(wakeMs)}.",
    )
}

/** 47/3.2 Resumes a paused/waiting item back to active. */
internal suspend fun Memory.resumeItemImpl(id: String): EditNowResult {
    val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'active', w.waiting_on = null, w.wake_at = null, w.updated_at = datetime({epochMillis: \$now}) " +
        "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'resumed', at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
        "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
    val directParams = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(id))
        put("now", JsonPrimitive(now))
    }
    return runItemMutation(
        id = id,
        op = ReorgRequest.Op.RESUME,
        arg = ReorgRequest.Arg(),
        why = "resumed",
        fallbackFeature = Contract.F_PAUSE,
        queueKind = "resume",
        directCypher = directCypher,
        directParams = directParams,
        replyText = "Resumed “%s”.",
    )
}

/** 47/3.2 Adds a child next-action Task under [projectId] with immediate local projection and atomic `:Counter` allocation when `!wall`. */
internal suspend fun Memory.addProjectNextActionImpl(
    projectId: String,
    title: String,
    band: String? = null,
    fit: String? = null,
): EditNowResult {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return EditNowResult(false, "Enter a next action title.")
    val cleanBand = band?.trim()?.lowercase()?.takeIf { LivingDay.TimeBand.parse(it) != null }
    val cleanFit = fit?.trim()?.lowercase()?.takeIf { it in setOf("desk", "home", "calls", "anywhere") } ?: "anywhere"
    val taskId = SaidWords.newId()
    val directCypher = "MATCH (pr:Project {id: \$id}) MERGE (ctr:Counter {id: 'codes'}) ON CREATE SET ctr.project = 0, ctr.task = 0, ctr.routine = 0, ctr.appointment = 0 SET ctr.task = coalesce(ctr.task, 0) + 1 " +
        "WITH pr, ctr.task AS seq " +
        "CREATE (se:Event {id: \$saidId, type: 'said', title: \$title, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
        "CREATE (t:Task:Want:Note {id: \$taskId, code: 'TASK-' + toString(seq), title: \$title, status: 'active', due_kind: 'none', horizon: 'today', time_anchor: \$band, fit: \$fit, created_at: datetime({epochMillis: \$now}), updated_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.default_visibility, pr.visibility, 'normal')}) " +
        "CREATE (t)-[:IN]->(pr) CREATE (t)-[:FROM]->(se) " +
        "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
        "CREATE (ev)-[:ABOUT]->(pr) RETURN t.id AS id"
    val directParams = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(projectId))
        put("taskId", JsonPrimitive(taskId))
        put("saidId", JsonPrimitive("said:$taskId"))
        put("title", JsonPrimitive(cleanTitle))
        put("band", cleanBand?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("fit", JsonPrimitive(cleanFit))
        put("why", JsonPrimitive("added next action: $cleanTitle"))
        put("now", JsonPrimitive(now))
    }
    return runItemMutation(
        id = projectId,
        op = ReorgRequest.Op.ADD_TASK,
        arg = ReorgRequest.Arg(title = cleanTitle, horizon = "today", band = cleanBand, fit = cleanFit),
        why = "added next action: $cleanTitle",
        fallbackFeature = Contract.F_ITEM_CODES,
        queueKind = "add_task",
        directCypher = directCypher,
        directParams = directParams,
        replyText = "Added “$cleanTitle” to “%s”.",
    )
}

/** Shared execution pipeline for everyday GTD item mutations (`!wall` Neo4j+Event vs `wall` REORG/Capture + Overlay). */
internal suspend fun Memory.runItemMutation(
    id: String,
    op: ReorgRequest.Op,
    arg: ReorgRequest.Arg,
    why: String,
    fallbackFeature: String,
    queueKind: String,
    directCypher: String,
    directParams: JsonObject,
    replyText: String,
): EditNowResult = runLock.withLock {
    val detail = itemDetail(id) ?: return@withLock EditNowResult(false, "I could not find that item in memory.")
    if (!wall && (!settings.neo4jConfigured || !settings.graphReady)) {
        return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
    }
    val catSnapshot = catalogueItems()
    val target = ChangeTarget(detail.id, detail.kind, detail.title, detail.visibility)
    val preview = ReorgRequest.preview(
        op,
        ReorgRequest.Target(detail.id, detail.title, detail.kind),
        catSnapshot,
        arg,
        jarvis.agent.clock::describe,
    )
    val changeId = "reorg:${SaidWords.newId()}"
    val synth = PhoneChange(changeId, now, ChangeKind.REORG, target, preview.values, why, "item")

    if (!wall) {
        try {
            graph.run(directCypher, directParams, write = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("$queueKind:${detail.id}:$now", queueKind, directCypher, directParams, now))
        }
        patchWs { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), now, catSnapshot, jarvis.agent.clock::localDate).view
        }
        patchCatalogue { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), now)
        }
    } else if (Contract.supports(currentWorkingSet()?.handshake, fallbackFeature)) {
        changes.add(synth)
    } else {
        val captureSentence = preview.request
        val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
            where = "item"
            proposals = listOf(preview.proposal)
            endTurn(now, captureSentence, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "item", target, captureSentence, preview.values)
        capture(captureSentence, Source.TEXT, idWhenQueued = true)
        val c = Inbox.of(talk, now)
        if (c != null) {
            if (settings.neo4jConfigured && settings.graphReady) captures.add(c)
            addToTray(captureSentence, Source.TEXT, why, listOf("item update for Gemini"), c.id)
        }
    }

    if (op == ReorgRequest.Op.PAUSE || op == ReorgRequest.Op.WAIT_FOR) {
        jarvis.agent.timedReminders.cancelForAbout(detail.id)
    }
    recomputeView()
    planNextWake()
    schedulePhoneSend()
    return@withLock EditNowResult(true, replyText.replace("%s", detail.title))
}
