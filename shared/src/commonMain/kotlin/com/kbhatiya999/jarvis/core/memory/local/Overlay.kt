package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 21/3.2 The phone's copy as its change log leaves it: pure, nothing is read or written. [apply] takes the base (what the real records said at the last read) and the log, and returns the
 * view every screen and the wake planner use, plus which entries are in conflict (the real records changed the item after the entry was made) and which are orphans (the item is not in the
 * base any more: shown, never applied).
 *
 * Each kind sets a value (never adds to one), so an entry is idempotent over a base that already holds the same change (Gemini applied it but has not settled it yet). Entries are applied in
 * the order they were made. Settled entries (applied, rejected) are history and change nothing; entries named by a `WITHDRAW` are skipped; `HIDE` is local and hides the item from the view.
 *
 * 141/1.1 Both [apply] and [projectCatalogue] share [decideReorg] so every `REORG` (and `NOTE` carrying [PhoneChange.OP]) makes the exact same conflict checks, cascades, and tree changes,
 * mirroring `SkillParts.SHAPE_APPLY_REORG_*`. Created `ADD_TASK` items use `task:<changeId>` (the id the apply script mints) with `phone:<changeId>` aliased to it.
 */
object Overlay {
    /** The view, the entries whose item the real records changed after the entry was made, the entries whose item is gone, the `NEEDS_ASKING` entries waiting for the person, and the `PROPOSED` entries waiting for review (`140/1.1`). */
    data class Result(val view: WorkingSet, val conflicts: Set<String>, val orphans: Set<String>, val needsAsking: Set<String> = emptySet(), val proposed: Set<String> = emptySet())

    internal data class PendingStep(
        val aboutId: String,
        val title: String,
        val atMs: Long,
        val action: String,
        val reason: String,
        val moveId: String,
        val visibility: String,
        val createdMs: Long,
        val windowEndMs: Long? = null,
        val fit: String = "",
    )

    internal data class ScheduleUpdate(val days: List<Int>, val winStart: Long?, val winEnd: Long?)

    internal sealed class CatMutation {
        data class Patch(val id: String, val transform: (CatalogueEntry) -> CatalogueEntry) : CatMutation()
        data class Add(val entry: CatalogueEntry) : CatMutation()
    }

    /** 141/1.1 Pure decision describing what one `REORG` (or `NOTE` with `op`) does to both the catalogue tree and the working set. */
    internal sealed class ReorgDecision {
        data object NoOp : ReorgDecision()
        data object Conflict : ReorgDecision()
        data class Apply(
            val op: ReorgRequest.Op,
            val targetId: String,
            val catMutations: List<CatMutation> = emptyList(),
            val hideIds: Set<String> = emptySet(),
            val removeDeadlineIds: Set<String> = emptySet(),
            val removeRoutineIds: Set<String> = emptySet(),
            val removeWaitingIds: Set<String> = emptySet(),
            val clearStepIds: Set<String> = emptySet(),
            val upsertDeadline: JsonObject? = null,
            val upsertWaiting: JsonObject? = null,
            val upsertStep: PendingStep? = null,
            val synthesizeDeadlineFromCatId: String? = null,
            val moveStepToMs: Long? = null,
            val moveStepId: String? = null,
            val updateDueMs: Long? = null,
            val updateDueKind: String? = null,
            val updateEndMs: Long? = null,
            val clearDue: Boolean = false,
            val updateFit: String? = null,
            val updateHorizon: String? = null,
            val updateBand: String? = null,
            val updateTitle: String? = null,
            val updateSchedule: ScheduleUpdate? = null,
        ) : ReorgDecision()
    }

    private val ACTIVE_WAITING_FORMING = setOf("active", "waiting", "forming")
    private val ENDED_STATUSES = setOf("done", "dropped")
    private val HOME_KINDS = setOf("Area", "Project", "Resource")
    private val WANT_KINDS = setOf("Task", "Project", "Routine", "Appointment")
    private val VALID_HORIZONS = setOf("today", "week", "month", "future")
    private val VALID_FITS = setOf("desk", "home", "calls", "errands", "anywhere")

    private fun isWant(e: CatalogueEntry): Boolean = e.kinds.any { it in WANT_KINDS }

    private fun rotatedAltCodes(e: CatalogueEntry): List<String> =
        e.code?.let { if (it in e.altCodes) e.altCodes else e.altCodes + it } ?: e.altCodes

    private fun parseIds(raw: String?): Set<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun idListed(id: String, listed: Set<String>): Boolean =
        id in listed || (id.startsWith(ChangeTarget.TASK_PREFIX) && ChangeTarget.phoneIdFor(id.removePrefix(ChangeTarget.TASK_PREFIX)) in listed)

    /** 140/1.1 + T59 + T69: Only additive, non-doubtful `PROPOSED` entries (new targetless dated/urgent `REMIND` or `REORG op=add_task`) apply before approval. */
    private fun isAdditiveProposal(c: PhoneChange, op: ReorgRequest.Op?): Boolean =
        c.values[PhoneChange.UNSURE] != "true" && (
            (c.kind == ChangeKind.REMIND && c.target.id == null && (c.long(PhoneChange.AT) ?: c.untilMs) != null) ||
                (c.kind == ChangeKind.REORG && op == ReorgRequest.Op.ADD_TASK)
            )

    /** 141/1.1 Maps legacy `phone:<changeId>` references to `task:<changeId>` whenever the corresponding task id is known. */
    private fun resolveItemId(raw: String?, knownTaskIds: Set<String>): String? {
        if (raw == null) return null
        if (raw.startsWith(ChangeTarget.PHONE_PREFIX)) {
            val asTask = ChangeTarget.taskIdFor(raw.removePrefix(ChangeTarget.PHONE_PREFIX))
            if (asTask in knownTaskIds) return asTask
        }
        return raw
    }

    private fun applyCatMutations(catState: LinkedHashMap<String, CatalogueEntry>, mutations: List<CatMutation>) {
        for (m in mutations) {
            when (m) {
                is CatMutation.Add -> if (m.entry.id !in catState) catState[m.entry.id] = m.entry
                is CatMutation.Patch -> catState[m.id]?.let { cur -> catState[m.id] = m.transform(cur) }
            }
        }
    }

    private fun decrementProjectTaskCounts(projectId: String, markDone: Boolean): CatMutation.Patch =
        CatMutation.Patch(projectId) { p ->
            p.copy(
                openTasks = p.openTasks?.let { (it - 1).coerceAtLeast(0) },
                nextActions = p.nextActions?.let { (it - 1).coerceAtLeast(0) },
                doneTasks = if (markDone) p.doneTasks?.plus(1) else p.doneTasks,
            )
        }

    private fun incrementProjectTaskCounts(projectId: String, taskTitle: String): CatMutation.Patch =
        CatMutation.Patch(projectId) { p ->
            p.copy(
                openTasks = (p.openTasks ?: 0) + 1,
                nextActions = p.nextActions?.plus(1),
                nextTask = p.nextTask ?: taskTitle,
            )
        }

    /**
     * 141/1.1 Single pure decision function for any `REORG` entry (or `NOTE` carrying [PhoneChange.OP]),
     * mirroring `SkillParts.SHAPE_APPLY_REORG_*` conflict checks and cascades.
     */
    internal fun decideReorg(
        c: PhoneChange,
        targetId: String,
        catState: Map<String, CatalogueEntry>,
        rawCatById: Map<String, CatalogueEntry>,
        base: WorkingSet?,
        now: Long,
        resolveId: (String?) -> String?,
    ): ReorgDecision {
        val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP]) ?: return ReorgDecision.NoOp
        if (c.transport != Transport.LOCAL && conflicted(c, base, rawCatById, targetId, resolveId)) {
            return ReorgDecision.Conflict
        }
        val currentCat = catState[targetId]
        val currentValues = catState.values

        return when (op) {
            ReorgRequest.Op.TERMINATE, ReorgRequest.Op.RETIRE, ReorgRequest.Op.DROP -> {
                if (currentCat == null) {
                    return ReorgDecision.Apply(
                        op = op,
                        targetId = targetId,
                        hideIds = setOf(targetId),
                        removeWaitingIds = setOf(targetId),
                    )
                }
                if (currentCat.archived || currentCat.status == "dropped") return ReorgDecision.NoOp
                if (currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) return ReorgDecision.Conflict

                val cascade = c.values[PhoneChange.CASCADE]?.trim()?.lowercase()
                val kids = if (cascade == "close") {
                    currentValues.filter { !it.archived && it.homeId == targetId }
                } else {
                    emptyList()
                }
                if (cascade == "close" && kids.isNotEmpty()) {
                    val listed = parseIds(c.values[PhoneChange.IDS])
                    if (kids.any { k -> !idListed(k.id, listed) }) return ReorgDecision.Conflict
                }
                val mutations = ArrayList<CatMutation>()
                mutations += CatMutation.Patch(targetId) {
                    it.copy(
                        status = "dropped",
                        archived = true,
                        homeId = null,
                        home = null,
                        homeKind = null,
                        servesId = null,
                        nudgeMs = null,
                    )
                }
                for (k in kids) {
                    val newStatus = when {
                        "Obstacle" in k.kinds && (k.status == null || k.status == "open") -> "resolved"
                        k.status in ACTIVE_WAITING_FORMING -> "dropped"
                        else -> k.status
                    }
                    mutations += CatMutation.Patch(k.id) {
                        it.copy(
                            status = newStatus,
                            archived = true,
                            homeId = null,
                            home = null,
                            homeKind = null,
                            servesId = null,
                            nudgeMs = null,
                        )
                    }
                }
                // Single task dropped out of a live Project decrements the Project's open counts.
                if (cascade != "close" && "Task" in currentCat.kinds && currentCat.homeKind == "Project" && currentCat.homeId != null && currentCat.status in ACTIVE_WAITING_FORMING) {
                    mutations += decrementProjectTaskCounts(currentCat.homeId!!, markDone = false)
                }
                val hideIds = buildSet {
                    add(targetId)
                    kids.forEach { add(it.id) }
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    hideIds = hideIds,
                    removeWaitingIds = hideIds,
                )
            }

            ReorgRequest.Op.PAUSE -> {
                val to = c.long(PhoneChange.TO)
                // 31/5.3 a pause hides the item until it ends; after that the phone shows it again whether or not Gemini has applied it
                if (to != null && to <= now) return ReorgDecision.NoOp
                if (currentCat == null) {
                    return ReorgDecision.Apply(
                        op = op,
                        targetId = targetId,
                        hideIds = setOf(targetId),
                        removeWaitingIds = setOf(targetId),
                    )
                }
                if (currentCat.archived) return ReorgDecision.Conflict
                if (currentCat.status == "waiting" && currentCat.waitingOn == "paused") return ReorgDecision.NoOp
                if (currentCat.status != null && currentCat.status != "active") return ReorgDecision.Conflict

                // 145/40.56 Do not rewrite child items when a parent is put off; ContainmentGate handles inheritance at read/ring time.
                val affected = listOf(targetId)
                val mutations = affected.map { id ->
                    CatMutation.Patch(id) {
                        it.copy(status = "waiting", waitingOn = "paused", wakeAtMs = to, nudgeMs = null)
                    }
                }
                val hideIds = affected.toSet()
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    hideIds = hideIds,
                    removeWaitingIds = hideIds,
                )
            }

            ReorgRequest.Op.RESUME -> {
                if (currentCat == null) return ReorgDecision.NoOp
                if (currentCat.archived) return ReorgDecision.Conflict
                if (currentCat.status == "active") return ReorgDecision.NoOp
                if (currentCat.status != "waiting" || currentCat.waitingOn != "paused") return ReorgDecision.Conflict

                // 145/40.56 Waking a parent must not wake a child put off on its own, but does wake legacy cascade-paused children sharing its wakeAtMs.
                val parentWake = currentCat.wakeAtMs
                val legacyKids = if (parentWake != null) {
                    currentValues.filter {
                        !it.archived && it.homeId == targetId && isWant(it) &&
                            it.status == "waiting" && it.waitingOn == "paused" && it.wakeAtMs == parentWake
                    }
                } else {
                    emptyList()
                }
                val affected = listOf(targetId) + legacyKids.map { it.id }
                val mutations = affected.map { id ->
                    CatMutation.Patch(id) {
                        it.copy(status = "active", waitingOn = null, waitingSinceMs = null, wakeAtMs = null, nudgeMs = null)
                    }
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    removeWaitingIds = affected.toSet(),
                )
            }

            ReorgRequest.Op.MOVE -> {
                val rawTo = c.values[PhoneChange.TO]?.trim()?.takeIf { it.isNotEmpty() } ?: return ReorgDecision.NoOp
                if (currentCat == null) return ReorgDecision.NoOp
                val destId = resolveId(rawTo) ?: return ReorgDecision.NoOp
                val dest = catState[destId]
                if (dest == null) {
                    return if (catState.isNotEmpty()) ReorgDecision.Conflict else ReorgDecision.NoOp
                }
                val destKind = dest.kinds.firstOrNull { it in HOME_KINDS } ?: return ReorgDecision.Conflict
                if (currentCat.id == dest.id || currentCat.archived || dest.archived) return ReorgDecision.Conflict
                if ("Project" in currentCat.kinds && destKind != "Area") return ReorgDecision.Conflict

                val mutations = ArrayList<CatMutation>()
                if ("Project" in currentCat.kinds) {
                    mutations += CatMutation.Patch(targetId) {
                        it.copy(servesId = dest.id, homeId = null, homeKind = null, home = dest.title)
                    }
                } else {
                    val oldProjectId = currentCat.homeId?.takeIf { currentCat.homeKind == "Project" && it != dest.id }
                    val newProjectId = dest.id.takeIf { destKind == "Project" && it != currentCat.homeId }
                    mutations += CatMutation.Patch(targetId) {
                        it.copy(homeId = dest.id, homeKind = destKind, home = dest.title, servesId = null)
                    }
                    if ("Task" in currentCat.kinds && currentCat.status !in ENDED_STATUSES) {
                        oldProjectId?.let { mutations += decrementProjectTaskCounts(it, markDone = false) }
                        newProjectId?.let { mutations += incrementProjectTaskCounts(it, currentCat.title) }
                    }
                }
                ReorgDecision.Apply(op = op, targetId = targetId, catMutations = mutations)
            }

            ReorgRequest.Op.RENAME -> {
                val newTitle = c.values[PhoneChange.TO]?.trim()?.takeIf { it.isNotEmpty() } ?: return ReorgDecision.NoOp
                val mutations = ArrayList<CatMutation>()
                if (currentCat != null) {
                    mutations += CatMutation.Patch(targetId) { it.copy(title = newTitle) }
                }
                for (child in currentValues) {
                    if (child.homeId == targetId) {
                        mutations += CatMutation.Patch(child.id) { it.copy(home = newTitle) }
                    }
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    updateTitle = newTitle,
                )
            }

            ReorgRequest.Op.CONVERT -> {
                val to = c.values[PhoneChange.TO]?.trim()?.lowercase() ?: return ReorgDecision.NoOp
                if (currentCat == null) return ReorgDecision.NoOp
                if (currentCat.archived || (currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING)) {
                    return ReorgDecision.Conflict
                }
                val how = when {
                    "Routine" in currentCat.kinds && to == "task" -> "r2t"
                    "Project" in currentCat.kinds && to == "task" && currentValues.none { !it.archived && it.homeId == targetId } -> "p2t"
                    "Task" in currentCat.kinds && to == "project" && currentCat.homeKind != "Project" -> "t2p"
                    else -> return ReorgDecision.Conflict
                }
                val mutation = when (how) {
                    "r2t" -> CatMutation.Patch(targetId) { e ->
                        val kinds = e.kinds.filterNot { it == "Routine" }.let { if ("Task" in it) it else listOf("Task") + it }
                        e.copy(
                            kinds = kinds,
                            winStart = null,
                            winEnd = null,
                            timeAnchor = null,
                            hasSchedule = false,
                            hasQuota = false,
                            essential = false,
                            repeat = null,
                            prepLeadMin = null,
                            altCodes = rotatedAltCodes(e),
                            code = null,
                        )
                    }
                    "p2t" -> {
                        val area = currentCat.servesId?.let { catState[it] }
                        CatMutation.Patch(targetId) { e ->
                            val kinds = e.kinds.filterNot { it == "Project" }.let { if ("Task" in it) it else listOf("Task") + it }
                            e.copy(
                                kinds = kinds,
                                outcome = null,
                                homeId = area?.id,
                                homeKind = area?.let { "Area" },
                                home = area?.title,
                                servesId = null,
                                altCodes = rotatedAltCodes(e),
                                code = null,
                            )
                        }
                    }
                    else -> {
                        val area = currentCat.homeId?.takeIf { currentCat.homeKind == "Area" }?.let { catState[it] }
                        CatMutation.Patch(targetId) { e ->
                            val kinds = e.kinds.filterNot { it == "Task" }.let { if ("Project" in it) it else listOf("Project") + it }
                            e.copy(
                                kinds = kinds,
                                outcome = e.outcome ?: e.title,
                                servesId = area?.id,
                                homeId = null,
                                homeKind = null,
                                home = area?.title,
                                altCodes = rotatedAltCodes(e),
                                code = null,
                            )
                        }
                    }
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(mutation),
                    removeRoutineIds = if (how == "r2t") setOf(targetId) else emptySet(),
                )
            }

            ReorgRequest.Op.MERGE_AREA -> {
                val rawTo = c.values[PhoneChange.TO]?.trim()?.takeIf { it.isNotEmpty() }
                if (currentCat == null) {
                    return if (rawTo == null) {
                        ReorgDecision.Apply(
                            op = op,
                            targetId = targetId,
                            hideIds = setOf(targetId),
                            removeWaitingIds = setOf(targetId),
                        )
                    } else {
                        ReorgDecision.NoOp
                    }
                }
                if (currentCat.archived) return ReorgDecision.NoOp
                if ("Area" !in currentCat.kinds || rawTo == null) return ReorgDecision.Conflict
                val destId = resolveId(rawTo) ?: return ReorgDecision.Conflict
                val dest = catState[destId] ?: return ReorgDecision.Conflict
                if (dest.id == targetId || "Area" !in dest.kinds) return ReorgDecision.Conflict

                val inItems = currentValues.filter { !it.archived && it.homeId == targetId }
                val projects = currentValues.filter { !it.archived && it.servesId == targetId }
                val maxCount = c.long(PhoneChange.COUNT)
                if (maxCount != null && (inItems.size + projects.size) > maxCount) {
                    return ReorgDecision.Conflict
                }

                val mutations = ArrayList<CatMutation>()
                for (item in inItems) {
                    mutations += CatMutation.Patch(item.id) {
                        it.copy(homeId = dest.id, homeKind = "Area", home = dest.title)
                    }
                }
                for (proj in projects) {
                    mutations += CatMutation.Patch(proj.id) {
                        it.copy(servesId = dest.id)
                    }
                }
                mutations += CatMutation.Patch(targetId) {
                    it.copy(status = "archived", archived = true, homeId = null, homeKind = null, home = null, nudgeMs = null)
                }
                // Re-homed children stay visible under the receiving Area; only the merged source Area is hidden.
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    hideIds = setOf(targetId),
                    removeWaitingIds = setOf(targetId),
                )
            }

            ReorgRequest.Op.ONLY_REMINDER -> {
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(CatMutation.Patch(targetId) { it.copy(dueMs = null, dueKind = "none") }),
                    removeDeadlineIds = setOf(targetId),
                    clearStepIds = setOf(targetId),
                )
            }

            ReorgRequest.Op.MOVE_DATE -> {
                val toMs = c.long(PhoneChange.TO)
                val endMs = c.long(PhoneChange.END)
                val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                if (toMs == null && dueKind != "none") return ReorgDecision.NoOp
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                val isAppt = base?.appointments?.any { it.id == targetId } == true || currentCat?.kinds?.contains("Appointment") == true
                val mutations = if (currentCat != null) {
                    listOf(
                        CatMutation.Patch(targetId) { e ->
                            when {
                                isAppt -> e.copy(startsMs = toMs ?: e.startsMs, endsMs = endMs ?: e.endsMs)
                                dueKind == "none" && toMs == null -> e.copy(dueMs = null, dueKind = "none")
                                else -> e.copy(dueMs = toMs ?: e.dueMs, dueKind = dueKind ?: e.dueKind)
                            }
                        },
                    )
                } else {
                    emptyList()
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    synthesizeDeadlineFromCatId = if (!isAppt && toMs != null && currentCat != null) targetId else null,
                    updateDueMs = toMs,
                    updateDueKind = dueKind,
                    updateEndMs = endMs,
                    clearDue = !isAppt && dueKind == "none" && toMs == null,
                )
            }

            ReorgRequest.Op.MOVE_STEP -> {
                val toMs = c.long(PhoneChange.TO) ?: return ReorgDecision.NoOp
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(CatMutation.Patch(targetId) { it.copy(nudgeMs = toMs) }),
                    moveStepToMs = toMs,
                    moveStepId = c.values["step"],
                )
            }

            ReorgRequest.Op.RESCHEDULE -> {
                val rawTo = c.values[PhoneChange.TO] ?: return ReorgDecision.NoOp
                val days = rawTo.split(',').mapNotNull { it.trim().toIntOrNull() }
                val winStart = c.long("win_start")
                val winEnd = c.long("win_end")
                if (currentCat != null) {
                    if ("Routine" !in currentCat.kinds || (currentCat.status != null && currentCat.status !in setOf("active", "waiting"))) {
                        return ReorgDecision.Conflict
                    }
                }
                val mutations = if (currentCat != null) {
                    listOf(
                        CatMutation.Patch(targetId) {
                            it.copy(
                                winStart = winStart ?: it.winStart,
                                winEnd = winEnd ?: it.winEnd,
                                hasSchedule = true,
                                hasQuota = false,
                            )
                        },
                    )
                } else {
                    emptyList()
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    updateSchedule = ScheduleUpdate(days, winStart, winEnd),
                )
            }

            ReorgRequest.Op.SET_HORIZON -> {
                val toHorizon = c.values[PhoneChange.TO]?.trim()?.lowercase()?.takeIf { it in VALID_HORIZONS } ?: return ReorgDecision.NoOp
                val band = c.values["band"]?.trim()?.lowercase()?.takeIf { LivingDay.TimeBand.parse(it) != null }
                val stepAt = c.untilMs ?: c.long("win_end")
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                val step = if (band != null && stepAt != null && toHorizon != "future") {
                    PendingStep(
                        aboutId = targetId,
                        title = currentCat?.title ?: c.target.title,
                        atMs = stepAt,
                        action = "check-in",
                        reason = c.why.ifBlank { band },
                        moveId = "phone:${c.id}",
                        visibility = currentCat?.visibility ?: c.target.visibility,
                        createdMs = c.at,
                        windowEndMs = c.long("win_end"),
                        fit = currentCat?.fit ?: c.values["fit"] ?: "",
                    )
                } else {
                    null
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(
                        CatMutation.Patch(targetId) {
                            it.copy(
                                horizon = toHorizon,
                                timeAnchor = if (toHorizon == "future") null else band ?: it.timeAnchor,
                                nudgeMs = if (toHorizon == "future") null else stepAt ?: it.nudgeMs,
                            )
                        },
                    ),
                    removeDeadlineIds = if (toHorizon == "future") setOf(targetId) else emptySet(),
                    clearStepIds = if (toHorizon == "future") setOf(targetId) else emptySet(),
                    upsertStep = step,
                    updateHorizon = toHorizon,
                    updateBand = band,
                )
            }

            ReorgRequest.Op.SET_FIT -> {
                val fit = c.values[PhoneChange.TO]?.trim()?.lowercase()?.takeIf { it in VALID_FITS } ?: return ReorgDecision.NoOp
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(CatMutation.Patch(targetId) { it.copy(fit = fit) }),
                    updateFit = fit,
                )
            }

            ReorgRequest.Op.WAIT_FOR -> {
                if (PhoneChange.TO !in c.values) return ReorgDecision.NoOp
                val who = c.values[PhoneChange.TO]?.trim().orEmpty().ifBlank { currentCat?.waitingOn.orEmpty() }
                if (who.isEmpty()) return ReorgDecision.NoOp
                if (currentCat != null && currentCat.status != null && currentCat.status !in ACTIVE_WAITING_FORMING) {
                    return ReorgDecision.Conflict
                }
                // 145/20.1 once Gemini has filed a spoken waiting-for, the real row replaces the phone's stand-in
                if (targetId.startsWith("wait:") && base?.list("waiting_for").orEmpty().any { it.str("title").equals(c.target.title, ignoreCase = true) }) return ReorgDecision.NoOp
                val existingWait = base?.list("waiting_for")?.firstOrNull { it.str("id") == targetId }
                val waitRow = JsonObject(
                    buildMap {
                        put("id", JsonPrimitive(targetId))
                        put("title", JsonPrimitive(currentCat?.title ?: c.target.title))
                        put("waiting_on", JsonPrimitive(who))
                        c.untilMs?.let { put("wake_ms", JsonPrimitive(it)) }
                        currentCat?.code?.let { put("code", JsonPrimitive(it)) }
                        put("since_ms", JsonPrimitive(existingWait?.long("since_ms") ?: currentCat?.waitingSinceMs ?: c.at))
                        put("vis", JsonPrimitive(currentCat?.visibility ?: c.target.visibility))
                    },
                )
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = listOf(
                        CatMutation.Patch(targetId) {
                            it.copy(
                                status = "waiting",
                                waitingOn = who,
                                waitingSinceMs = it.waitingSinceMs ?: c.at,
                                wakeAtMs = c.untilMs,
                                nudgeMs = null,
                            )
                        },
                    ),
                    removeDeadlineIds = setOf(targetId),
                    clearStepIds = setOf(targetId),
                    upsertWaiting = waitRow,
                )
            }

            ReorgRequest.Op.ADD_TASK -> {
                val taskTitle = (c.values[PhoneChange.TEXT] ?: c.values[PhoneChange.TO])?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return ReorgDecision.NoOp
                if (currentCat != null && (currentCat.archived || "Project" !in currentCat.kinds)) {
                    return ReorgDecision.Conflict
                }
                val childId = ChangeTarget.taskIdFor(c.id)
                val horizon = c.values["horizon"]?.trim()?.lowercase() ?: "today"
                val fit = c.values[PhoneChange.FIT]?.trim()?.lowercase() ?: "anywhere"
                val band = c.values["band"]?.trim()?.lowercase()
                val vis = currentCat?.visibility ?: c.target.visibility
                val mutations = ArrayList<CatMutation>()
                mutations += CatMutation.Add(
                    CatalogueEntry(
                        id = childId,
                        kinds = listOf("Task"),
                        title = taskTitle,
                        home = currentCat?.title ?: c.target.title,
                        status = "active",
                        visibility = vis,
                        homeId = targetId,
                        homeKind = "Project",
                        createdMs = c.at,
                        dueKind = "none",
                        horizon = horizon,
                        fit = fit,
                        timeAnchor = band,
                    ),
                )
                if (currentCat != null && childId !in catState) {
                    mutations += incrementProjectTaskCounts(targetId, taskTitle)
                }
                val deadlineRow = if (horizon != "future") {
                    val rowMap = linkedMapOf<String, JsonElement>(
                        "id" to JsonPrimitive(childId),
                        "title" to JsonPrimitive(taskTitle),
                        "due_ms" to JsonNull,
                        "hard" to JsonPrimitive(false),
                        "crit" to JsonPrimitive(0),
                        "essential" to JsonPrimitive(false),
                        "horizon" to JsonPrimitive(horizon),
                        "vis" to JsonPrimitive(vis),
                        "upd_ms" to JsonPrimitive(c.at),
                        "fit" to JsonPrimitive(fit),
                    )
                    band?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                    JsonObject(rowMap)
                } else {
                    null
                }
                ReorgDecision.Apply(
                    op = op,
                    targetId = targetId,
                    catMutations = mutations,
                    upsertDeadline = deadlineRow,
                )
            }

            // Undo requires Neo4j `:Event {group}` snapshot JSON not stored on the phone.
            ReorgRequest.Op.UNDO -> ReorgDecision.NoOp
        }
    }

    /** The routine row's `reports` with [day]'s [type] report set to [count] (and the other rows kept). */
    private fun reportsWith(o: JsonObject, day: String, type: String, count: Int): JsonArray {
        val rows = (o["reports"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val have = rows.firstOrNull { it.str("d") == day && it.str("t") == type }
        val n = maxOf(count, have?.long("c")?.toInt() ?: 0)
        val row = JsonObject(mapOf("d" to JsonPrimitive(day), "t" to JsonPrimitive(type), "c" to JsonPrimitive(n)))
        return JsonArray(rows.filterNot { it.str("d") == day && it.str("t") == type } + row)
    }

    /** A raised step that is due no later than this after the entry was made is the step that was raised (a later one is a newer plan). */
    const val RAISED_GRACE_MS = 10 * 60_000L

    fun view(base: WorkingSet, log: List<PhoneChange>, now: Long, catalogue: List<CatalogueEntry> = emptyList()): WorkingSet =
        apply(base, log, now, catalogue = catalogue).view

    /** The ids of everything the base names. */
    fun itemIds(base: WorkingSet): Set<String> = buildSet {
        base.intentions.forEach { add(it.aboutId) }
        for (k in listOf("routines", "routine_rules", "deadlines", "appointments", "hurdles", "waiting_for")) base.list(k).forEach { o -> o.str("id")?.let(::add) }
    }

    /**
     * [localDate] gives the local day ("2026-12-02") of an instant: with it a result carries the day it is FOR (31/4.2) and a report for another day does not close today's slot. Without it every result is
     * taken as today's, as before.
     */
    fun apply(base: WorkingSet, log: List<PhoneChange>, now: Long, localDate: ((Long) -> String)? = null): Result =
        apply(base, log, now, emptyList(), localDate)

    /**
     * Overload carrying [catalogue] so `SET_HORIZON` can synthesize a `deadlines` row immediately for undated catalogue items promoted to `today` and both views share [decideReorg].
     */
    fun apply(base: WorkingSet, log: List<PhoneChange>, now: Long, catalogue: List<CatalogueEntry>, localDate: ((Long) -> String)? = null): Result {
        val withdrawn = PhoneChangeDeps.withdrawnIds(log)
        // 33/4.2 + 138/1.1 Keep NEEDS_ASKING entries in the view (marked in `Result.needsAsking` and `WorkingSet.needsAsking`) so Gemini's question never disappears silently.
        val entries = log.filter { !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn }.sortedBy { it.at }
        if (entries.isEmpty()) return Result(base.copy(changedOnPhone = emptySet(), needsAsking = emptySet(), proposedOnPhone = emptySet()), emptySet(), emptySet(), emptySet(), emptySet())

        val rawCatById = LinkedHashMap<String, CatalogueEntry>(catalogue.size)
        val catState = LinkedHashMap<String, CatalogueEntry>(catalogue.size)
        for (e in catalogue) {
            rawCatById[e.id] = e
            catState[e.id] = e
        }
        val baseIds = itemIds(base)
        val knownTaskIds = buildSet {
            addAll(baseIds)
            addAll(rawCatById.keys)
            for (e in entries) {
                if (e.kind == ChangeKind.REORG && ReorgRequest.Op.parse(e.values[PhoneChange.OP]) == ReorgRequest.Op.ADD_TASK) {
                    add(ChangeTarget.taskIdFor(e.id))
                }
            }
        }
        val resolveId: (String?) -> String? = { raw -> resolveItemId(raw, knownTaskIds) }
        val known = buildSet {
            addAll(baseIds)
            for (e in entries) {
                for (cid in ChangeTarget.createdIds(e)) add(cid)
                if (e.kind == ChangeKind.REMIND) resolveId(e.target.id)?.let(::add)
            }
        }

        var intentions = base.intentions
        var routines = base.list("routines")
        var ruleRoutines = base.list("routine_rules")
        var deadlines = base.list("deadlines")
        var appointments = base.list("appointments")
        var hurdles = base.list("hurdles")
        var waitingFor = base.list("waiting_for")
        var inbox = base.list("inbox")
        val changed = HashSet<String>()
        val needsAskingItems = HashSet<String>()
        val needsAskingEntries = HashSet<String>()
        val proposedItems = HashSet<String>()
        val proposedEntries = HashSet<String>()
        var unsortedJournal = base.unsortedJournal
        var lastJournal = base.lastJournalMs
        var unsortedInbox = base.unsortedInbox
        val conflicts = HashSet<String>()
        val orphans = HashSet<String>()

        fun mapRoutines(transform: (JsonObject) -> JsonObject) {
            routines = routines.map(transform)
            ruleRoutines = ruleRoutines.map(transform)
        }
        fun without(id: String, upTo: Long? = null) { intentions = intentions.filterNot { it.aboutId == id && (upTo == null || it.dueMs <= upTo) } }
        fun hideItem(id: String) {
            without(id)
            routines = routines.filterNot { it.str("id") == id }
            ruleRoutines = ruleRoutines.filterNot { it.str("id") == id }
            deadlines = deadlines.filterNot { it.str("id") == id }
            appointments = appointments.filterNot { it.str("id") == id }
            hurdles = hurdles.filterNot { it.str("id") == id }
        }
        fun step(c: PhoneChange, id: String, action: String, atMs: Long, reason: String, windowEndMs: Long? = null, fit: String = "", title: String = c.target.title, visibility: String = c.target.visibility) {
            intentions = (intentions.filterNot { it.aboutId == id } + Intention(id, title, atMs, action, reason, "phone:${c.id}", visibility, "phone", c.at, windowEndMs, fit)).sortedBy { it.dueMs }
        }
        fun applyReorgDecision(c: PhoneChange, id: String): Boolean {
            return when (val d = decideReorg(c, id, catState, rawCatById, base, now, resolveId)) {
                ReorgDecision.NoOp -> false
                ReorgDecision.Conflict -> true
                is ReorgDecision.Apply -> {
                    val beforeCat = catState[id]
                    applyCatMutations(catState, d.catMutations)
                    for (hid in d.hideIds) hideItem(hid)
                    for (wid in d.removeWaitingIds) waitingFor = waitingFor.filterNot { it.str("id") == wid }
                    for (did in d.removeDeadlineIds) deadlines = deadlines.filterNot { it.str("id") == did }
                    for (rid in d.removeRoutineIds) {
                        routines = routines.filterNot { it.str("id") == rid }
                        ruleRoutines = ruleRoutines.filterNot { it.str("id") == rid }
                    }
                    for (sid in d.clearStepIds) without(sid)

                    d.updateTitle?.let { newTitle ->
                        deadlines = deadlines.map { o -> if (o.str("id") == id) JsonObject(o + ("title" to JsonPrimitive(newTitle))) else o }
                        mapRoutines { o -> if (o.str("id") == id) JsonObject(o + ("title" to JsonPrimitive(newTitle))) else o }
                        appointments = appointments.map { o -> if (o.str("id") == id) JsonObject(o + ("title" to JsonPrimitive(newTitle))) else o }
                        waitingFor = waitingFor.map { o -> if (o.str("id") == id) JsonObject(o + ("title" to JsonPrimitive(newTitle))) else o }
                        intentions = intentions.map { if (it.aboutId == id) it.copy(about = newTitle) else it }
                    }

                    if (d.clearDue) {
                        deadlines = deadlines.map { o ->
                            if (o.str("id") != id) o
                            else JsonObject(o + mapOf("due_ms" to JsonNull, "hard" to JsonPrimitive(false)))
                        }
                    } else if (d.updateDueMs != null || d.updateEndMs != null) {
                        val isAppt = appointments.any { it.str("id") == id } || beforeCat?.kinds?.contains("Appointment") == true
                        if (isAppt) {
                            appointments = appointments.map { o ->
                                if (o.str("id") != id) o
                                else JsonObject(
                                    o + buildMap {
                                        d.updateDueMs?.let { put("at_ms", JsonPrimitive(it)) }
                                        d.updateEndMs?.let { put("end_ms", JsonPrimitive(it)) }
                                    },
                                )
                            }
                        } else if (d.updateDueMs != null) {
                            val existing = deadlines.firstOrNull { it.str("id") == id }
                            if (existing != null) {
                                deadlines = deadlines.map { o ->
                                    if (o.str("id") != id) o
                                    else JsonObject(
                                        o + buildMap {
                                            put("due_ms", JsonPrimitive(d.updateDueMs))
                                            d.updateDueKind?.let { put("hard", JsonPrimitive(it == "hard")) }
                                        },
                                    )
                                }
                            } else if (d.synthesizeDeadlineFromCatId != null) {
                                val cat = catState[d.synthesizeDeadlineFromCatId]
                                if (cat != null) {
                                    val rowMap = linkedMapOf<String, JsonElement>(
                                        "id" to JsonPrimitive(id),
                                        "title" to JsonPrimitive(cat.title),
                                        "due_ms" to JsonPrimitive(d.updateDueMs),
                                        "hard" to JsonPrimitive(d.updateDueKind == "hard" || cat.dueKind == "hard"),
                                        "crit" to JsonPrimitive(cat.criticality),
                                        "essential" to JsonPrimitive(cat.essential),
                                        "horizon" to JsonPrimitive(cat.horizon ?: "today"),
                                        "vis" to JsonPrimitive(cat.visibility),
                                        "upd_ms" to JsonPrimitive(c.at),
                                    )
                                    cat.code?.let { rowMap["code"] = JsonPrimitive(it) }
                                    cat.fit?.let { rowMap["fit"] = JsonPrimitive(it) }
                                    cat.timeAnchor?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                                    deadlines = deadlines + JsonObject(rowMap)
                                }
                            }
                        }
                    }

                    d.updateFit?.let { fit ->
                        deadlines = deadlines.map { o -> if (o.str("id") != id) o else JsonObject(o + ("fit" to JsonPrimitive(fit))) }
                        intentions = intentions.map { if (it.aboutId == id) it.copy(fit = fit) else it }
                    }

                    d.updateHorizon?.let { toHorizon ->
                        val existing = deadlines.firstOrNull { it.str("id") == id }
                        val cat = catState[id]
                        when (toHorizon) {
                            "week", "month" -> if (existing != null) {
                                if (existing.long("due_ms") == null) {
                                    deadlines = deadlines.filterNot { it.str("id") == id }
                                    without(id)
                                } else {
                                    deadlines = deadlines.map { o -> if (o.str("id") == id) JsonObject(o + ("horizon" to JsonPrimitive(toHorizon))) else o }
                                }
                            }
                            "today" -> if (existing != null) {
                                deadlines = deadlines.map { o ->
                                    if (o.str("id") != id) o
                                    else JsonObject(
                                        o + buildMap {
                                            put("horizon", JsonPrimitive("today"))
                                            d.updateBand?.let { put("time_anchor", JsonPrimitive(it)) }
                                        },
                                    )
                                }
                            } else {
                                val rowMap = linkedMapOf<String, JsonElement>(
                                    "id" to JsonPrimitive(id),
                                    "title" to JsonPrimitive(cat?.title ?: c.values[PhoneChange.TEXT] ?: c.target.title),
                                    "due_ms" to ((cat?.dueMs ?: c.long("due_ms"))?.let { JsonPrimitive(it) } ?: JsonNull),
                                    "hard" to JsonPrimitive(cat?.dueKind == "hard" || c.values["hard"] == "true"),
                                    "crit" to JsonPrimitive(cat?.criticality ?: c.long("crit")?.toInt() ?: 0),
                                    "essential" to JsonPrimitive(cat?.essential ?: false),
                                    "horizon" to JsonPrimitive("today"),
                                    "vis" to JsonPrimitive(cat?.visibility ?: c.target.visibility),
                                    "upd_ms" to JsonPrimitive(c.at),
                                )
                                cat?.leadDays?.let { rowMap["lead_days"] = JsonPrimitive(it) }
                                (cat?.fit ?: c.values["fit"])?.let { rowMap["fit"] = JsonPrimitive(it) }
                                d.updateBand?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                                deadlines = deadlines + JsonObject(rowMap)
                            }
                        }
                    }

                    d.updateSchedule?.let { sched ->
                        mapRoutines { o ->
                            if (o.str("id") != id) o
                            else JsonObject(
                                o + mapOf(
                                    "days" to JsonArray(sched.days.map { JsonPrimitive(it) }),
                                    "win_start" to (sched.winStart?.let { JsonPrimitive(it) } ?: JsonNull),
                                    "win_end" to (sched.winEnd?.let { JsonPrimitive(it) } ?: JsonNull),
                                    "rrule" to JsonNull,
                                ),
                            )
                        }
                    }

                    d.upsertDeadline?.let { row ->
                        val rowId = row.str("id")
                        deadlines = deadlines.filterNot { it.str("id") == rowId } + row
                    }

                    d.upsertWaiting?.let { row ->
                        val rowId = row.str("id")
                        waitingFor = waitingFor.filterNot { it.str("id") == rowId } + row
                    }

                    d.upsertStep?.let { s ->
                        intentions = (
                            intentions.filterNot { it.aboutId == s.aboutId } +
                                Intention(s.aboutId, s.title, s.atMs, s.action, s.reason, s.moveId, s.visibility, "phone", s.createdMs, s.windowEndMs, s.fit)
                            ).sortedBy { it.dueMs }
                    }

                    d.moveStepToMs?.let { t ->
                        intentions = intentions.map {
                            if (it.aboutId == id && (d.moveStepId == null || it.moveId == d.moveStepId)) it.copy(dueMs = t) else it
                        }.sortedBy { it.dueMs }
                    }

                    false
                }
            }
        }

        for (c in entries) {
            val id = resolveId(c.target.id)
            val isProposed = c.status == ChangeStatus.PROPOSED
            val opParsed = if (c.kind == ChangeKind.REORG) ReorgRequest.Op.parse(c.values[PhoneChange.OP]) else null
            // 140/1.1 Proposed entries only apply when additive (new REMIND with no target, or REORG add_task).
            // Non-additive proposals (DONE, drop, move_date, LATER, target-bearing REMIND) only mark changedOnPhone/proposedOnPhone.
            if (isProposed && !isAdditiveProposal(c, opParsed)) {
                proposedEntries += c.id
                if (id != null) {
                    changed += id
                    proposedItems += id
                }
                continue
            }
            val needsItem = c.kind !in setOf(ChangeKind.REMIND, ChangeKind.JOURNAL, ChangeKind.NOTE, ChangeKind.TIMED_REMINDER, ChangeKind.REORG)
            if (needsItem && id != null && id !in known) {
                if (c.transport != Transport.LOCAL) orphans += c.id
                continue
            }
            var isConflict = false
            if (c.kind == ChangeKind.REORG || (c.kind == ChangeKind.NOTE && PhoneChange.OP in c.values)) {
                if (c.kind == ChangeKind.NOTE) {
                    unsortedInbox++
                }
                if (id != null) isConflict = applyReorgDecision(c, id)
                if (isConflict) conflicts += c.id
            } else {
                isConflict = id != null && c.transport != Transport.LOCAL && conflicted(c, base, rawCatById, id, resolveId)
                if (isConflict) conflicts += c.id
                when (c.kind) {
                    ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.PARTIAL, ChangeKind.MISSED -> {
                        val outcome = c.kind.wire
                        if (id != null) {
                            val forDate = c.values[PhoneChange.FOR_DATE]
                            val today = localDate?.invoke(now)
                            val forToday = forDate == null || today == null || forDate == today
                            val day = forDate ?: today
                            mapRoutines { o ->
                                if (o.str("id") != id) o else {
                                    var n = o
                                    if (forToday) n = JsonObject(n + ("reported" to JsonPrimitive(outcome)))
                                    if (day != null) n = JsonObject(n + ("reports" to reportsWith(n, day, outcome, entries.filter { x -> x.kind == c.kind && resolveId(x.target.id) == id && (x.values[PhoneChange.FOR_DATE] ?: today) == day && x.at <= c.at }.let { same -> maxOf(same.size, same.maxOfOrNull { it.long(PhoneChange.COUNT)?.toInt() ?: 1 } ?: 1) })))
                                    n
                                }
                            }
                            if (c.kind == ChangeKind.DONE) {
                                deadlines = deadlines.filterNot { it.str("id") == id }
                                waitingFor = waitingFor.filterNot { it.str("id") == id }
                                val item = catState[id]
                                if (item != null && item.status != "done" && !item.archived) {
                                    catState[id] = item.copy(status = "done", nudgeMs = null, waitingSinceMs = null)
                                    val projectId = item.homeId?.takeIf { item.homeKind == "Project" }
                                    if (projectId != null) applyCatMutations(catState, listOf(decrementProjectTaskCounts(projectId, markDone = true)))
                                }
                            }
                            if (c.kind == ChangeKind.DONE || c.kind == ChangeKind.SKIPPED) without(id)
                        }
                    }
                    ChangeKind.ACK_STEP, ChangeKind.CANCEL_STEP -> if (!isConflict) id?.let {
                        without(it)
                        catState[it]?.let { cur -> catState[it] = cur.copy(nudgeMs = null) }
                    }
                    ChangeKind.LATER -> if (!isConflict && id != null && c.untilMs != null) {
                        val fallbackEnd = deadlines.firstOrNull { it.str("id") == id }?.let { if (it.bool("hard") == true) it.long("due_ms") else it.long("win_ms") }
                        step(c, id, intentions.firstOrNull { it.aboutId == id }?.action ?: c.values[PhoneChange.ACTION] ?: "check-in", c.untilMs!!, c.why, windowEndMs = c.long(PhoneChange.WINDOW_END) ?: fallbackEnd)
                        catState[id]?.let { cur -> catState[id] = cur.copy(nudgeMs = c.untilMs) }
                    }
                    ChangeKind.WORKING_ON_IT -> if (!isConflict && id != null && c.untilMs != null) {
                        val fallbackEnd = deadlines.firstOrNull { it.str("id") == id }?.let { if (it.bool("hard") == true) it.long("due_ms") else it.long("win_ms") }
                        step(c, id, "check-in", c.untilMs!!, c.why, windowEndMs = c.long(PhoneChange.WINDOW_END) ?: fallbackEnd)
                        catState[id]?.let { cur -> catState[id] = cur.copy(nudgeMs = c.untilMs) }
                    }
                    ChangeKind.REMIND, ChangeKind.FOLLOW_UP -> if (!isConflict) {
                        val on = id ?: ChangeTarget.phoneIdFor(c.id)
                        val at = c.long(PhoneChange.AT) ?: c.untilMs
                        val isHard = c.values[PhoneChange.DUE_KIND]?.equals("hard", ignoreCase = true) == true
                        val dueMs = c.long(PhoneChange.DUE) ?: if (isHard) at else null
                        val winEnd = c.long(PhoneChange.WINDOW_END) ?: dueMs
                        if (at != null) step(c, on, "remind", at, c.values[PhoneChange.TEXT] ?: c.why.ifBlank { c.target.title }, windowEndMs = winEnd)
                        if (c.kind == ChangeKind.REMIND) {
                            val existingCat = catState[on]
                            if (existingCat != null) {
                                if (at != null) catState[on] = existingCat.copy(nudgeMs = at)
                            } else {
                                catState[on] = CatalogueEntry(
                                    id = on,
                                    kinds = listOf("Task"),
                                    title = c.values[PhoneChange.TEXT]?.trim()?.ifEmpty { null } ?: c.target.title,
                                    home = null,
                                    status = "active",
                                    visibility = c.target.visibility,
                                    createdMs = c.at,
                                    dueKind = if (isHard && dueMs != null) "hard" else "none",
                                    dueMs = if (isHard) dueMs else null,
                                    nudgeMs = at,
                                    horizon = "today",
                                    fit = "anywhere",
                                )
                            }
                        }
                        if (c.kind == ChangeKind.REMIND && isHard && dueMs != null) {
                            val cat = catState[on]
                            val existing = deadlines.firstOrNull { it.str("id") == on }
                            if (existing != null) {
                                deadlines = deadlines.map { o ->
                                    if (o.str("id") != on) o
                                    else JsonObject(
                                        o + buildMap {
                                            put("due_ms", JsonPrimitive(dueMs))
                                            put("hard", JsonPrimitive(true))
                                            put("due_kind", JsonPrimitive("hard"))
                                            if (at != null) put("nudge_ms", JsonPrimitive(at))
                                            if (winEnd != null) put("win_ms", JsonPrimitive(winEnd))
                                        },
                                    )
                                }
                            } else {
                                val rowMap = linkedMapOf<String, JsonElement>(
                                    "id" to JsonPrimitive(on),
                                    "title" to JsonPrimitive(cat?.title ?: c.values[PhoneChange.TEXT] ?: c.target.title),
                                    "due_ms" to JsonPrimitive(dueMs),
                                    "hard" to JsonPrimitive(true),
                                    "due_kind" to JsonPrimitive("hard"),
                                    "crit" to JsonPrimitive(cat?.criticality ?: 0),
                                    "essential" to JsonPrimitive(cat?.essential ?: false),
                                    "horizon" to JsonPrimitive(cat?.horizon ?: "today"),
                                    "vis" to JsonPrimitive(cat?.visibility ?: c.target.visibility),
                                    "upd_ms" to JsonPrimitive(c.at),
                                )
                                if (at != null) rowMap["nudge_ms"] = JsonPrimitive(at)
                                if (winEnd != null) rowMap["win_ms"] = JsonPrimitive(winEnd)
                                deadlines = deadlines + JsonObject(rowMap)
                            }
                        }
                    }
                    ChangeKind.RAISED -> id?.let { without(it, c.at + RAISED_GRACE_MS) }
                    ChangeKind.JOURNAL -> if (c.target.visibility != "vault") { unsortedJournal++; lastJournal = maxOf(lastJournal ?: 0L, c.at) }
                    ChangeKind.NOTE -> {
                        if (c.target.kind != "future_log") {
                            unsortedInbox++
                            val noteTitle = c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() }
                            if (PhoneChange.OP !in c.values && c.target.id == null && noteTitle != null) {
                                val entryId = ChangeTarget.phoneIdFor(c.id)
                                if (inbox.none { it.str("id") == entryId }) {
                                    inbox = listOf(
                                        JsonObject(
                                            mapOf(
                                                "id" to JsonPrimitive(entryId),
                                                "title" to JsonPrimitive(noteTitle),
                                                "vis" to JsonPrimitive(c.target.visibility),
                                                "created_ms" to JsonPrimitive(c.at),
                                            ),
                                        ),
                                    ) + inbox
                                }
                            }
                        }
                    }
                    ChangeKind.TIMED_REMINDER -> {}
                    ChangeKind.HIDE -> if (!isConflict) id?.let { hideItem(it) }
                    ChangeKind.REORG, ChangeKind.WITHDRAW, ChangeKind.SPOKE, ChangeKind.LAPSED -> {}
                }
            }
            val skippedConflicted = isConflict && c.kind !in OUTCOME_KINDS
            val itemId = id ?: if (c.kind == ChangeKind.REMIND) ChangeTarget.phoneIdFor(c.id) else null
            if (c.status == ChangeStatus.NEEDS_ASKING) {
                needsAskingEntries += c.id
                itemId?.let { needsAskingItems += it }
            }
            if (isProposed) {
                proposedEntries += c.id
                val synthId = if (!isConflict && c.kind == ChangeKind.REORG && opParsed == ReorgRequest.Op.ADD_TASK) ChangeTarget.taskIdFor(c.id) else null
                itemId?.let { proposedItems += it; changed += it }
                synthId?.let { proposedItems += it; changed += it }
            }
            if (c.kind != ChangeKind.HIDE && c.kind != ChangeKind.RAISED && c.transport != Transport.LOCAL && !skippedConflicted) {
                itemId?.let { changed += it }
            }
        }
        val sections = JsonObject(base.sections + mapOf(
            "routines" to JsonArray(routines),
            "routine_rules" to JsonArray(ruleRoutines),
            "deadlines" to JsonArray(deadlines),
            "appointments" to JsonArray(appointments),
            "hurdles" to JsonArray(hurdles),
            "waiting_for" to JsonArray(waitingFor),
            "inbox" to JsonArray(inbox),
        ))
        return Result(
            base.copy(intentions = intentions, sections = sections, unsortedJournal = unsortedJournal, lastJournalMs = lastJournal, unsortedInbox = unsortedInbox, changedOnPhone = changed, needsAsking = needsAskingItems, proposedOnPhone = proposedItems),
            conflicts, orphans, needsAskingEntries, proposedEntries,
        )
    }

    /**
     * The real records changed this entry's item after the entry was made (a step planned later, a deadline updated later), other than by doing exactly what the entry says.
     * 30/2.2 "Exactly what the entry says" is a step at the minute the entry asked for ([ReminderIdentity.minute]): whoever wrote it, stamped or not.
     */
    private fun conflicted(
        c: PhoneChange,
        base: WorkingSet?,
        rawCatById: Map<String, CatalogueEntry>,
        resolvedId: String,
        resolveId: (String?) -> String?,
    ): Boolean {
        val step = base?.intentions?.firstOrNull { it.aboutId == resolvedId }
        if (step?.createdMs != null && step.createdMs!! > c.at && c.kind in STEP_KINDS && !doesWhatTheEntrySays(c, step)) return true
        val deadline = base?.list("deadlines")?.firstOrNull { it.str("id") == resolvedId }
        val baseRoutine = base?.list("routines")?.firstOrNull { it.str("id") == resolvedId } ?: base?.list("routine_rules")?.firstOrNull { it.str("id") == resolvedId }
        if (deadline != null && (deadline.long("upd_ms") ?: 0L) > c.at && c.kind in OUTCOME_KINDS) return true
        if (c.kind == ChangeKind.REORG || (c.kind == ChangeKind.NOTE && PhoneChange.OP in c.values)) {
            val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP]) ?: return false
            val cat = rawCatById[resolvedId]
            val remoteUpd = maxOf(deadline?.long("upd_ms") ?: 0L, baseRoutine?.long("upd_ms") ?: 0L, cat?.updatedMs ?: 0L)
            when (op) {
                ReorgRequest.Op.SET_HORIZON -> {
                    val toHorizon = c.values[PhoneChange.TO]?.trim()?.lowercase()
                    val toBand = c.values["band"]?.trim()?.lowercase()
                    if (deadline != null && (deadline.long("upd_ms") ?: 0L) > c.at) {
                        val horizonMatches = toHorizon == null || deadline.str("horizon")?.lowercase() == toHorizon
                        val bandMatches = toBand == null || deadline.str("time_anchor")?.lowercase() == toBand
                        if (!(horizonMatches && bandMatches)) return true
                    } else if (cat != null && cat.updatedMs > c.at) {
                        val horizonMatches = toHorizon == null || cat.horizon?.lowercase() == toHorizon
                        val bandMatches = toBand == null || cat.timeAnchor?.lowercase() == toBand
                        if (!(horizonMatches && bandMatches)) return true
                    }
                }
                ReorgRequest.Op.SET_FIT -> if (remoteUpd > c.at) {
                    val toFit = c.values[PhoneChange.TO]?.trim()?.lowercase()
                    val baseFit = deadline?.str("fit") ?: cat?.fit
                    if (toFit != null && baseFit?.lowercase() != toFit) return true
                }
                ReorgRequest.Op.WAIT_FOR -> if (remoteUpd > c.at) {
                    val toWait = c.values[PhoneChange.TO]?.trim()
                    if (cat?.status != "waiting" || (toWait != null && cat.waitingOn != toWait)) return true
                }
                ReorgRequest.Op.MOVE_DATE -> if (remoteUpd > c.at) {
                    val toMs = c.long(PhoneChange.TO)
                    val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                    val isAppt = cat?.kinds?.contains("Appointment") == true
                    val baseDue = if (isAppt) cat?.startsMs else (deadline?.long("due_ms") ?: cat?.dueMs)
                    if (dueKind == "none" && toMs == null) {
                        if (baseDue != null) return true
                    } else if (toMs == null || baseDue == null || ReminderIdentity.minute(baseDue) != ReminderIdentity.minute(toMs)) return true
                }
                ReorgRequest.Op.MOVE_STEP -> {
                    val toMs = c.long(PhoneChange.TO)
                    val targetStep = c.values["step"]?.let { s -> base?.intentions?.firstOrNull { it.aboutId == resolvedId && it.moveId == s } } ?: step
                    val stepNewer = targetStep?.createdMs != null && targetStep.createdMs!! > c.at
                    if ((stepNewer || remoteUpd > c.at) && (targetStep == null || toMs == null || ReminderIdentity.minute(targetStep.dueMs) != ReminderIdentity.minute(toMs))) return true
                }
                ReorgRequest.Op.ONLY_REMINDER -> if (remoteUpd > c.at) {
                    if (deadline != null || (cat != null && cat.dueMs != null)) return true
                }
                ReorgRequest.Op.RESCHEDULE -> if (remoteUpd > c.at) {
                    val toDays = (c.values[PhoneChange.TO] ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
                    val toWinStart = c.long("win_start")
                    val toWinEnd = c.long("win_end")
                    val baseDays = ((baseRoutine?.get("days") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() } ?: emptyList()).toSet()
                    val remoteHasRrule = baseRoutine?.str("rrule") != null
                    val daysMatch = if (baseRoutine != null) !remoteHasRrule && baseDays == toDays else true
                    val baseWinStart = baseRoutine?.long("win_start") ?: cat?.winStart
                    val baseWinEnd = baseRoutine?.long("win_end") ?: cat?.winEnd
                    val startMatch = toWinStart == null || baseWinStart == toWinStart
                    val endMatch = toWinEnd == null || baseWinEnd == toWinEnd
                    if (!(daysMatch && startMatch && endMatch)) return true
                }
                ReorgRequest.Op.PAUSE -> if (remoteUpd > c.at) {
                    if (cat?.status != "waiting" && (deadline != null || baseRoutine != null || cat != null)) return true
                }
                ReorgRequest.Op.RESUME -> if (remoteUpd > c.at) {
                    if (cat != null && cat.status != "active") return true
                }
                ReorgRequest.Op.MOVE -> if (remoteUpd > c.at) {
                    val toId = resolveId(c.values[PhoneChange.TO]?.trim())
                    val currentHome = if (cat != null && "Project" in cat.kinds) cat.servesId else cat?.homeId
                    if (cat != null && toId != null && currentHome != toId) return true
                }
                ReorgRequest.Op.RENAME -> if (remoteUpd > c.at) {
                    val toTitle = c.values[PhoneChange.TO]?.trim()
                    if (cat != null && toTitle != null && cat.title != toTitle) return true
                }
                ReorgRequest.Op.CONVERT -> if (remoteUpd > c.at) {
                    val toKind = c.values[PhoneChange.TO]?.trim()?.lowercase()
                    if (cat != null && toKind != null && cat.kinds.none { it.equals(toKind, ignoreCase = true) }) return true
                }
                ReorgRequest.Op.ADD_TASK -> if (remoteUpd > c.at) {
                    if (cat != null && !cat.archived) return true
                }
                ReorgRequest.Op.TERMINATE, ReorgRequest.Op.RETIRE, ReorgRequest.Op.DROP, ReorgRequest.Op.MERGE_AREA -> if (remoteUpd > c.at) {
                    val gone = cat != null && (cat.archived || cat.status == "dropped")
                    if (!gone && (deadline != null || baseRoutine != null || step != null || cat != null)) return true
                }
                ReorgRequest.Op.UNDO -> {}
            }
        }
        return false
    }

    /** The step is at the minute the entry moved it to (`later`, `working on it`) or asked for (`follow up`). Cancelling or acknowledging leaves no step, so a step there is never "the same". */
    internal fun doesWhatTheEntrySays(c: PhoneChange, step: Intention): Boolean {
        if (c.kind !in setOf(ChangeKind.LATER, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP)) return false
        val asked = c.untilMs ?: c.long(PhoneChange.AT) ?: return false
        return ReminderIdentity.minute(step.dueMs) == ReminderIdentity.minute(asked)
    }

    private val STEP_KINDS = setOf(ChangeKind.LATER, ChangeKind.CANCEL_STEP, ChangeKind.ACK_STEP, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP)
    private val OUTCOME_KINDS = setOf(ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.PARTIAL, ChangeKind.MISSED)

    /**
     * 47/3.2 + 141/1.1 Projects unsettled local [PhoneChange] entries onto cached [CatalogueEntry] rows so `Structure`, `Review`, `DayPlan`, and
     * `ItemDetailScreen` match [apply] via [decideReorg] (including conflict checks, cascades, `move`/`rename`/`convert`/`reschedule`, and `merge_area`).
     */
    fun projectCatalogue(base: List<CatalogueEntry>, log: List<PhoneChange>, now: Long, workingSet: WorkingSet? = null): List<CatalogueEntry> {
        val withdrawn = PhoneChangeDeps.withdrawnIds(log)
        val entries = log.filter {
            !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn
        }.sortedBy { it.at }
        if (entries.isEmpty()) return base

        val rawCatById = LinkedHashMap<String, CatalogueEntry>(base.size)
        val catState = LinkedHashMap<String, CatalogueEntry>(base.size)
        for (e in base) {
            rawCatById[e.id] = e
            catState[e.id] = e
        }
        val knownTaskIds = buildSet {
            workingSet?.let { addAll(itemIds(it)) }
            addAll(rawCatById.keys)
            for (e in entries) {
                if (e.kind == ChangeKind.REORG && ReorgRequest.Op.parse(e.values[PhoneChange.OP]) == ReorgRequest.Op.ADD_TASK) {
                    add(ChangeTarget.taskIdFor(e.id))
                }
            }
        }
        val resolveId: (String?) -> String? = { raw -> resolveItemId(raw, knownTaskIds) }

        for (c in entries) {
            val id = resolveId(c.target.id)
            val opParsed = if (c.kind == ChangeKind.REORG) ReorgRequest.Op.parse(c.values[PhoneChange.OP]) else null
            // 140/1.1 In projectCatalogue, only additive PROPOSED entries (new REMIND with no target, or REORG add_task) apply.
            if (c.status == ChangeStatus.PROPOSED && !isAdditiveProposal(c, opParsed)) continue

            if (c.kind == ChangeKind.REORG || (c.kind == ChangeKind.NOTE && PhoneChange.OP in c.values)) {
                if (id != null) {
                    val decision = decideReorg(c, id, catState, rawCatById, workingSet, now, resolveId)
                    if (decision is ReorgDecision.Apply) {
                        applyCatMutations(catState, decision.catMutations)
                    }
                }
                continue
            }

            when (c.kind) {
                ChangeKind.DONE -> if (id != null) {
                    val item = catState[id]
                    if (item != null && item.status != "done" && !item.archived) {
                        catState[id] = item.copy(status = "done", nudgeMs = null, waitingSinceMs = null)
                        val projectId = item.homeId?.takeIf { item.homeKind == "Project" }
                        if (projectId != null) {
                            applyCatMutations(catState, listOf(decrementProjectTaskCounts(projectId, markDone = true)))
                        }
                    }
                }
                ChangeKind.LATER, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP -> if (id != null) {
                    val isConflict = c.transport != Transport.LOCAL && conflicted(c, workingSet, rawCatById, id, resolveId)
                    val at = c.untilMs ?: c.long(PhoneChange.AT)
                    if (!isConflict && at != null) catState[id]?.let { catState[id] = it.copy(nudgeMs = at) }
                }
                ChangeKind.CANCEL_STEP, ChangeKind.ACK_STEP -> if (id != null) {
                    val isConflict = c.transport != Transport.LOCAL && conflicted(c, workingSet, rawCatById, id, resolveId)
                    if (!isConflict) catState[id]?.let { catState[id] = it.copy(nudgeMs = null) }
                }
                ChangeKind.REMIND -> {
                    val synthId = id ?: ChangeTarget.phoneIdFor(c.id)
                    val isConflict = id != null && c.transport != Transport.LOCAL && conflicted(c, workingSet, rawCatById, synthId, resolveId)
                    if (!isConflict) {
                        val at = c.long(PhoneChange.AT) ?: c.untilMs
                        val existing = catState[synthId]
                        if (existing != null) {
                            if (at != null) catState[synthId] = existing.copy(nudgeMs = at)
                        } else {
                            catState[synthId] = CatalogueEntry(
                                id = synthId,
                                kinds = listOf("Task"),
                                title = c.values[PhoneChange.TEXT]?.trim()?.ifEmpty { null } ?: c.target.title,
                                home = null,
                                status = "active",
                                visibility = c.target.visibility,
                                createdMs = c.at,
                                dueKind = "none",
                                nudgeMs = at,
                                horizon = "today",
                                fit = "anywhere",
                            )
                        }
                    }
                }
                ChangeKind.NOTE -> if (c.target.id == null && c.target.kind == "future_log") {
                    val synthId = ChangeTarget.phoneIdFor(c.id)
                    val title = c.target.title.trim().takeIf { it.isNotEmpty() }
                        ?: c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() }
                    if (title != null && synthId !in catState) {
                        catState[synthId] = CatalogueEntry(
                            id = synthId,
                            kinds = listOf("Task"),
                            title = title,
                            home = null,
                            status = "active",
                            visibility = c.target.visibility,
                            createdMs = c.at,
                            dueKind = "none",
                            horizon = "future",
                            fit = "anywhere",
                        )
                    }
                }
                else -> {}
            }
        }
        return catState.values.toList()
    }
}
