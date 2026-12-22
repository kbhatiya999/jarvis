package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.CopyReport
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.StepOrder
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.local.str
import com.kbhatiya999.jarvis.core.memory.neo4j.toDomainPatch
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemMutationCommandPort
import com.kbhatiya999.jarvis.domain.MemoryReadPort
import com.kbhatiya999.jarvis.domain.TierACommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 131/1.1 Item inspector detail view, merged `:Event` + local history timeline, and everyday GTD item mutations
 * (`setFit`, `markAreaReviewed`, `setDue`, `waitFor`, `pause`, `resume`, `addProjectNextAction`).
 * Extracted from `ItemMutations.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class ItemMutationsUseCase(
    private val settings: MemorySettings,
    private val changes: PhoneChangeLog,
    private val queue: WriteQueue,
    private val memoryReads: MemoryReadPort,
    private val captures: CaptureWriter,
    private val tierACommands: TierACommandPort,
    private val itemMutationCommands: ItemMutationCommandPort,
    private val chats: Chats,
    private val copyReport: Watchable<CopyReport>,
    private val runLock: Mutex,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val wall: () -> Boolean,
    private val isGraphReady: () -> Boolean,
    private val currentWorkingSet: () -> WorkingSet?,
    private val catalogueItems: () -> List<CatalogueEntry>,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val paraPath: (String) -> ParaTree.Path?,
    private val patchWs: ((WorkingSet) -> WorkingSet) -> Unit,
    private val patchCatalogue: ((List<CatalogueEntry>) -> List<CatalogueEntry>) -> Unit,
    private val setGraphDownAt: (Long) -> Unit,
    private val recomputeView: () -> Unit,
    private val planNextWake: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
    private val setHorizon: suspend (String, String, String?, Source) -> EditNowResult,
    private val cancelReminder: suspend (Candidate) -> EditNowResult,
    private val later: suspend (Candidate, Long) -> EditNowResult,
    private val cancelForAbout: (String) -> Unit,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String, Map<String, String>) -> Unit,
    private val capture: suspend (String, Source, Boolean) -> String?,
    private val addToTray: (text: String, source: Source, why: String, saved: List<String>, captured: String?) -> Unit,
) {
    /** Builds a live view of one item (from projected Catalogue + WorkingSet overlay) for [ItemDetailScreen]. */
    fun itemDetail(id: String): ItemDetail? {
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
                // 86/0.4 Local/RAISED entries stay on the phone and never sync to Neo4j.
                !it.settled && !it.bookkeeping && it.kind != ChangeKind.WITHDRAW && it.kind != ChangeKind.RAISED &&
                    it.transport != Transport.LOCAL &&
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
            StepOrder.sort(catList.filter { it.homeId == cleanId && !it.archived && "Task" in it.kinds && it.status != "dropped" })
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
    suspend fun loadItemHistory(id: String): List<ItemHistory.Entry> {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return emptyList()
        val local = ItemHistory.fromLocalChanges(cleanId, changes.all(), queue.items(), copyReport.value.conflicts, now())
        if (cleanId.startsWith(ChangeTarget.PHONE_PREFIX) || !isGraphReady()) {
            return local
        }
        val graphEntries = try {
            memoryReads.readItemHistory(cleanId, privateAllowed = true).map { r ->
                ItemHistory.Entry(
                    id = r.id,
                    atMs = r.atMs,
                    kind = r.kind,
                    title = r.title,
                    detail = r.detail,
                    pending = false,
                    conflicting = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        return ItemHistory.merge(graphEntries, local)
    }

    /** Convenience wrapper for `setHorizon` used by [ItemDetailScreen]. */
    suspend fun setItemHorizon(id: String, horizon: String, band: String? = null): EditNowResult =
        setHorizon(id, horizon, band, Source.TEXT)

    /** 47/3.2 Updates planned reminder/nudge (`atMs == null` clears it) for item [id]. */
    suspend fun setItemNudge(id: String, atMs: Long?): EditNowResult {
        val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
        val cand = Candidate(detail.id, detail.kind.lowercase(), detail.title, detail.dueMs, detail.visibility, code = detail.code, altCodes = detail.altCodes)
        return if (atMs == null) cancelReminder(cand) else later(cand, atMs)
    }

    private fun patchLocalNodeFit(itemId: String, cleanFit: String, updatedAtMs: Long) {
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
    suspend fun setItemFit(id: String, fit: String): EditNowResult {
        val cleanFit = fit.trim().lowercase()
        if (cleanFit !in TieredWall.ALLOWED_FITS) {
            return EditNowResult(false, "Context must be desk, home, calls, or anywhere.")
        }
        val entry = projectedCatalogue().firstOrNull { it.id == id }
        val spec = DirectKnob.Spec(summary = "context @$cleanFit", fit = cleanFit)
        if (wall() && TieredWall.canApplyDirectNode(id, spec, entry) && isGraphReady() && entry != null) {
            val t0 = now()
            var fallbackToTierB = false
            when (
                val res = tierACommands.updateItemFields(
                    changeId = "tier-a:fit:$id:$t0",
                    itemId = id,
                    title = entry.title,
                    targetKind = ParaTree.kindOf(entry),
                    visibility = entry.visibility,
                    source = "app",
                    why = spec.summary,
                    patch = spec.toDomainPatch(),
                    nowMs = t0,
                    sendNow = true,
                    queueOnFailure = true,
                )
            ) {
                is CommandResult.Applied -> {
                    val elapsedMs = (now() - t0).coerceAtLeast(1L)
                    patchLocalNodeFit(id, cleanFit, t0)
                    recomputeView()
                    planNextWake()
                    JarvisLog.i("TieredWall", "Tier A set_fit $id -> @$cleanFit in ${elapsedMs}ms (sync=${res.syncVersion}) -> :PhoneChange(applied)")
                    chats.note(Message.ROUTE, "tier A direct write · ${entry.code ?: entry.title} · @$cleanFit (${elapsedMs}ms)")
                    return EditNowResult(true, "Updated context of “${entry.title}” to @$cleanFit (${elapsedMs}ms).")
                }
                CommandResult.NotFound, CommandResult.Refused, is CommandResult.Failed -> {
                    fallbackToTierB = true
                }
                is CommandResult.Queued -> {
                    patchLocalNodeFit(id, cleanFit, t0)
                    recomputeView()
                    planNextWake()
                    JarvisLog.w("TieredWall", "Tier A set_fit offline for $id; queued direct write (${res.errorMessage})")
                    chats.note(Message.ROUTE, "tier A queued offline · ${entry.code ?: entry.title} · @$cleanFit")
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
            directWrite = { itemMutationCommands.setFit(id, cleanFit, "context @$cleanFit", now()) },
            replyText = "Updated context of “%s” to @$cleanFit.",
        )
    }

    /** 67/1.2 Tier A atomic Area review stamp (`:Area.reviewed_at` + `:PhoneChange {status: 'applied'}` + `PhoneSync` bump). */
    suspend fun markAreaReviewed(areaId: String, source: String = "review"): EditNowResult {
        val entry = projectedCatalogue().firstOrNull { it.id == areaId && !it.archived && "Area" in it.kinds }
            ?: return EditNowResult(false, "Area not found in memory.")
        val t0 = now()
        patchCatalogue { cur ->
            cur.map { c -> if (c.id == areaId) c.copy(reviewedMs = t0, updatedMs = t0) else c }
        }
        recomputeView()
        if (!TieredWall.canApplyDirectAreaReviewed(areaId, entry)) {
            return EditNowResult(false, "Area cannot be stamped right now.")
        }
        val sendNow = isGraphReady()
        return when (
            val res = tierACommands.markAreaReviewed(
                changeId = "tier-a:area-review:$areaId:$t0",
                areaId = areaId,
                title = entry.title,
                visibility = entry.visibility,
                source = source,
                why = "Area “${entry.title}” marked reviewed",
                nowMs = t0,
                sendNow = sendNow,
            )
        ) {
            is CommandResult.Applied -> {
                val elapsedMs = (now() - t0).coerceAtLeast(1L)
                JarvisLog.i("TieredWall", "Tier A mark_area_reviewed $areaId in ${elapsedMs}ms (sync=${res.syncVersion}) -> :PhoneChange(applied)")
                chats.note(Message.ROUTE, "tier A area reviewed · ${entry.title} (${elapsedMs}ms)")
                EditNowResult(true, "Marked “${entry.title}” reviewed (${elapsedMs}ms).")
            }
            CommandResult.NotFound -> EditNowResult(false, "Area “${entry.title}” was not found in Neo4j.")
            CommandResult.Refused -> {
                JarvisLog.w("TieredWall", "Tier A mark_area_reviewed blocked by wall for $areaId")
                EditNowResult(false, "Could not mark “${entry.title}” reviewed right now.")
            }
            is CommandResult.Queued -> {
                if (!sendNow) {
                    JarvisLog.i("TieredWall", "Tier A mark_area_reviewed queued locally (Neo4j unready) for $areaId")
                } else {
                    JarvisLog.w("TieredWall", "Tier A mark_area_reviewed offline for $areaId; queued direct write (${res.errorMessage})")
                    chats.note(Message.ROUTE, "tier A queued offline · ${entry.title} · mark_area_reviewed")
                }
                EditNowResult(true, "Marked “${entry.title}” reviewed locally and queued direct sync.")
            }
            is CommandResult.Failed -> EditNowResult(false, "Could not mark “${entry.title}” reviewed right now.")
        }
    }

    /** 47/3.2 Updates due date/firmness (`due_kind = hard|soft|none`) or Appointment `starts_at`/`ends_at`. */
    suspend fun setItemDue(id: String, dueMs: Long?, dueKind: String, endMs: Long? = null): EditNowResult {
        val cleanKind = dueKind.trim().lowercase()
        if (cleanKind !in setOf("hard", "soft", "none")) {
            return EditNowResult(false, "Due kind must be hard, soft, or none.")
        }
        val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
        if (detail.kind != "Appointment" && cleanKind != "none" && dueMs == null) {
            return EditNowResult(false, "Pick a date/time for a $cleanKind deadline.")
        }
        val c = clock()
        if (detail.kind != "Appointment" && dueMs != null && wall()) {
            val entry = projectedCatalogue().firstOrNull { it.id == id }
            val (nextNudge, clearWin, nextHz) = DirectKnob.dueMoveCleanup(dueMs, c, now())
            val spec = DirectKnob.Spec(
                dueAtMs = dueMs,
                nextNudgeAtMs = nextNudge,
                clearWindowEnd = clearWin,
                newHorizon = nextHz,
                summary = "due ${c.describe(dueMs)}",
            )
            if (entry != null && TieredWall.canApplyDirectNode(id, spec, entry) && isGraphReady()) {
                val t0 = now()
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
                when (
                    val res = tierACommands.updateItemFields(
                        changeId = "tier-a:due:$id:$t0",
                        itemId = id,
                        title = entry.title,
                        targetKind = ParaTree.kindOf(entry),
                        visibility = entry.visibility,
                        source = "item",
                        why = spec.summary,
                        patch = spec.toDomainPatch(),
                        nowMs = t0,
                        sendNow = true,
                        queueOnFailure = true,
                    )
                ) {
                    is CommandResult.Applied -> {
                        patchWs { cur ->
                            Overlay.apply(cur, listOf(synth), t0, catalogueItems(), c::localDate).view
                        }
                        patchCatalogue { cur ->
                            Overlay.projectCatalogue(cur, listOf(synth), t0)
                        }
                        recomputeView()
                        planNextWake()
                        return EditNowResult(true, "Updated timing for “${entry.title}”.")
                    }
                    is CommandResult.Queued -> {
                        if (res.unreachable) setGraphDownAt(t0)
                        patchWs { cur ->
                            Overlay.apply(cur, listOf(synth), t0, catalogueItems(), c::localDate).view
                        }
                        patchCatalogue { cur ->
                            Overlay.projectCatalogue(cur, listOf(synth), t0)
                        }
                        recomputeView()
                        planNextWake()
                        return EditNowResult(true, "Saved timing locally and queued direct sync.")
                    }
                    CommandResult.NotFound, CommandResult.Refused, is CommandResult.Failed -> Unit
                }
            }
        }
        val why = when {
            detail.kind == "Appointment" && dueMs != null -> "appointment -> ${c.describe(dueMs)}"
            cleanKind == "none" && dueMs == null -> "cleared deadline"
            else -> "due ${dueMs?.let(c::describe).orEmpty()} ($cleanKind)".trim()
        }
        val reply = if (cleanKind == "none" && dueMs == null) "Cleared deadline on “%s”." else "Updated timing for “%s”."
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.MOVE_DATE,
            arg = ReorgRequest.Arg(atMs = dueMs, dueKind = cleanKind, endMs = endMs),
            why = why,
            fallbackFeature = Contract.F_REORG,
            directWrite = {
                if (detail.kind == "Appointment") {
                    itemMutationCommands.setAppointmentTiming(id, dueMs, endMs, cleanKind, why, now())
                } else {
                    itemMutationCommands.setDue(id, dueMs, cleanKind, why, now())
                }
            },
            replyText = reply,
        )
    }

    /** 47/3.2 Marks [id] as GTD Waiting For (`waiting_on` + `waiting_since` + optional `wake_at` follow-up). */
    suspend fun waitForItem(id: String, waitingOn: String, wakeMs: Long? = null): EditNowResult {
        val who = waitingOn.trim()
        if (who.isEmpty()) return EditNowResult(false, "Say who or what it is waiting on.")
        val c = clock()
        if (wall() && isGraphReady()) {
            val entry = projectedCatalogue().firstOrNull { it.id == id }
            val spec = DirectKnob.Spec(
                status = "waiting",
                waitingOn = who,
                nextNudgeAtMs = wakeMs,
                clearWindowEnd = true,
                summary = "waiting on $who",
            )
            if (entry != null && TieredWall.canApplyDirectNode(id, spec, entry)) {
                val t0 = now()
                val synth = PhoneChange(
                    "tier-a:wait:$id:$t0",
                    t0,
                    ChangeKind.REORG,
                    ChangeTarget(id, ParaTree.kindOf(entry), entry.title, entry.visibility),
                    buildMap { put(PhoneChange.OP, ReorgRequest.Op.WAIT_FOR.wire); put(PhoneChange.TO, who); wakeMs?.let { put(PhoneChange.UNTIL, it.toString()) } },
                    spec.summary,
                    "item",
                )
                when (
                    val res = tierACommands.updateItemFields(
                        changeId = "tier-a:wait:$id:$t0",
                        itemId = id,
                        title = entry.title,
                        targetKind = ParaTree.kindOf(entry),
                        visibility = entry.visibility,
                        source = "item",
                        why = spec.summary,
                        patch = spec.toDomainPatch(),
                        nowMs = t0,
                        sendNow = true,
                        queueOnFailure = true,
                    )
                ) {
                    is CommandResult.Applied -> {
                        patchWs { cur ->
                            Overlay.apply(cur, listOf(synth), t0, catalogueItems(), c::localDate).view
                        }
                        patchCatalogue { cur ->
                            Overlay.projectCatalogue(cur, listOf(synth), t0)
                        }
                        cancelForAbout(id)
                        recomputeView()
                        planNextWake()
                        return EditNowResult(true, "Marked “${entry.title}” as waiting on $who.")
                    }
                    is CommandResult.Queued -> {
                        if (res.unreachable) setGraphDownAt(t0)
                        patchWs { cur ->
                            Overlay.apply(cur, listOf(synth), t0, catalogueItems(), c::localDate).view
                        }
                        patchCatalogue { cur ->
                            Overlay.projectCatalogue(cur, listOf(synth), t0)
                        }
                        cancelForAbout(id)
                        recomputeView()
                        planNextWake()
                        return EditNowResult(true, "Saved waiting status locally and queued direct sync.")
                    }
                    CommandResult.NotFound, CommandResult.Refused, is CommandResult.Failed -> Unit
                }
            }
        }
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.WAIT_FOR,
            arg = ReorgRequest.Arg(waitingOn = who, atMs = wakeMs),
            why = "waiting on $who",
            fallbackFeature = Contract.F_ITEM_CODES,
            directWrite = { itemMutationCommands.waitFor(id, who, wakeMs, "waiting on $who", now()) },
            replyText = "Marked “%s” as waiting on $who.",
        )
    }

    /** 47/3.2 Pauses [id] until [wakeMs]. */
    suspend fun pauseItem(id: String, wakeMs: Long): EditNowResult {
        val why = "paused until ${clock().describe(wakeMs)}"
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.PAUSE,
            arg = ReorgRequest.Arg(atMs = wakeMs),
            why = why,
            fallbackFeature = Contract.F_PAUSE,
            directWrite = { itemMutationCommands.pause(id, wakeMs, why, now()) },
            replyText = "Paused “%s” until ${clock().describe(wakeMs)}.",
        )
    }

    /** 47/3.2 Resumes a paused/waiting item back to active. */
    suspend fun resumeItem(id: String): EditNowResult = runItemMutation(
        id = id,
        op = ReorgRequest.Op.RESUME,
        arg = ReorgRequest.Arg(),
        why = "resumed",
        fallbackFeature = Contract.F_PAUSE,
        directWrite = { itemMutationCommands.resume(id, now()) },
        replyText = "Resumed “%s”.",
    )

    /** 47/3.2 Adds a child next-action Task under [projectId] with immediate local projection and atomic `:Counter` allocation when `!wall`. */
    suspend fun addProjectNextAction(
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
        val why = "added next action: $cleanTitle"
        return runItemMutation(
            id = projectId,
            op = ReorgRequest.Op.ADD_TASK,
            arg = ReorgRequest.Arg(title = cleanTitle, horizon = "today", band = cleanBand, fit = cleanFit),
            why = why,
            fallbackFeature = Contract.F_ITEM_CODES,
            directWrite = {
                itemMutationCommands.addProjectNextAction(
                    projectId = projectId,
                    taskId = taskId,
                    saidId = "said:$taskId",
                    title = cleanTitle,
                    band = cleanBand,
                    fit = cleanFit,
                    why = why,
                    nowMs = now(),
                )
            },
            replyText = "Added “$cleanTitle” to “%s”.",
        )
    }

    /** Shared execution pipeline for everyday GTD item mutations (`!wall` Neo4j+Event vs `wall` REORG/Capture + Overlay). */
    suspend fun runItemMutation(
        id: String,
        op: ReorgRequest.Op,
        arg: ReorgRequest.Arg,
        why: String,
        fallbackFeature: String,
        directWrite: suspend () -> CommandResult,
        replyText: String,
    ): EditNowResult = runLock.withLock {
        val detail = itemDetail(id) ?: return@withLock EditNowResult(false, "I could not find that item in memory.")
        if (!wall() && !isGraphReady()) {
            return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        }
        val c = clock()
        val at = now()
        val catSnapshot = catalogueItems()
        val target = ChangeTarget(detail.id, detail.kind, detail.title, detail.visibility)
        val preview = ReorgRequest.preview(
            op,
            ReorgRequest.Target(detail.id, detail.title, detail.kind),
            catSnapshot,
            arg,
            c::describe,
        )
        val changeId = "reorg:${SaidWords.newId()}"
        val synth = PhoneChange(changeId, at, ChangeKind.REORG, target, preview.values, why, "item")

        if (!wall()) {
            directWrite()
            patchWs { cur ->
                Overlay.apply(cur, listOf(synth), at, catSnapshot, c::localDate).view
            }
            patchCatalogue { cur ->
                Overlay.projectCatalogue(cur, listOf(synth), at)
            }
        } else if (Contract.supports(currentWorkingSet()?.handshake, fallbackFeature)) {
            changes.add(synth)
        } else {
            val captureSentence = preview.request
            val talk = Talk(at).apply {
                where = "item"
                proposals = listOf(preview.proposal)
                endTurn(at, captureSentence, "")
            }
            recordCapture(talk, ChangeKind.NOTE, "item", target, captureSentence, preview.values)
            capture(captureSentence, Source.TEXT, true)
            val cap = Inbox.of(talk, at)
            if (cap != null) {
                if (isGraphReady()) captures.add(cap)
                addToTray(captureSentence, Source.TEXT, why, listOf("item update for Gemini"), cap.id)
            }
        }

        if (op == ReorgRequest.Op.PAUSE || op == ReorgRequest.Op.WAIT_FOR) {
            cancelForAbout(detail.id)
        }
        recomputeView()
        planNextWake()
        schedulePhoneSend()
        return@withLock EditNowResult(true, replyText.replace("%s", detail.title))
    }
}
