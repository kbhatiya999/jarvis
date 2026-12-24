package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.HardRules

/**
 * Plan 59: Scans local [WorkingSet] (`hard` deadlines) and [CatalogueEntry] items (all active + forming routines)
 * for missing/broken metadata or urgent hard deadlines ready to be pitched one-at-a-time by voice. Pure KMP.
 */
enum class AttentionKind(val weight: Int, val burstLimit: Int, val burstSpacingMs: Long) {
    HARD_DEADLINE_SLIPPING(weight = 100, burstLimit = 3, burstSpacingMs = 30 * 60_000L),
    POST_EVENT(weight = 90, burstLimit = 2, burstSpacingMs = 20 * 60_000L),
    TRANSITION(weight = 85, burstLimit = 1, burstSpacingMs = 30 * 60_000L),
    NUANCE_FOLLOWUP(weight = 85, burstLimit = 3, burstSpacingMs = 2 * 3_600_000L),
    WINDOW_BROKEN(weight = 70, burstLimit = 3, burstSpacingMs = 2 * 3_600_000L),
    ALIGNMENT_DRIFT(weight = 65, burstLimit = 2, burstSpacingMs = 4 * 3_600_000L),
    ESSENTIAL_UNSET(weight = 60, burstLimit = 3, burstSpacingMs = 2 * 3_600_000L),
    WINDOW_MISSING(weight = 45, burstLimit = 3, burstSpacingMs = 2 * 3_600_000L),
    FORMING_STALLED(weight = 25, burstLimit = 3, burstSpacingMs = 2 * 3_600_000L),
}

data class AttentionItem(
    val key: String,
    val itemId: String,
    val code: String?,
    val title: String,
    val kind: AttentionKind,
    val weight: Int,
    val openingLine: String,
    val contextHint: String,
    val visibility: String = "normal",
    val dueMs: Long? = null,
    val nextNudgeMs: Long? = null,
    val rescue: Boolean = false,
)

object AttentionDetector {
    private const val DAY_MS = 24 * 3_600_000L
    const val STALE_CLARIFY_AGE_MS = HardRules.STALE_INBOX_DAYS * DAY_MS
    const val QUEUE_COOLDOWN_MS = 6 * 3_600_000L
    const val QUEUE_ITEM_ID = "__queue_backlog__"
    private val CLOSED_STATUSES = setOf("done", "dropped", "declined", "lapsed", "archived")

    /** Plan 68 (#24): 6h cooldown-gated queue check-in candidate when In-Tray reaches WARM or URGENT. */
    fun queuePromptItem(queueView: QueueView.View, now: Long, lastQueueVoiceNudgeMs: Long): AttentionItem? {
        if (queueView.attentionLevel != QueueView.AttentionLevel.WARM && queueView.attentionLevel != QueueView.AttentionLevel.URGENT) return null
        if (lastQueueVoiceNudgeMs > 0L && now - lastQueueVoiceNudgeMs < QUEUE_COOLDOWN_MS) return null
        val snap = LocalGraphContext.queueSnapshotOf(queueView)
        val agePart = if (snap.oldestQueueAgeHours > 0) " (oldest ${snap.oldestQueueAgeHours} hour${if (snap.oldestQueueAgeHours == 1) "" else "s"})" else ""
        val opening = "You have ${snap.queueCount} item${if (snap.queueCount == 1) "" else "s"} waiting in your In-Tray$agePart—want me to hand them over to Gemini now?"
        val weight = if (queueView.attentionLevel == QueueView.AttentionLevel.URGENT) 80 else 55
        val hint = "ATTENTION COACH (QUEUE_BACKLOG): ${LocalGraphContext.queueSummary(snap)}. " +
            "Ask concisely whether they want to process/hand over their queued In-Tray items to Gemini right now. " +
            "If they confirm or say \"process my queue\" / \"hand over the queue\" / \"file my queued items\", call hand_to_gemini(topic=\"process my queue\", confirmed=\"true\"), confirm aloud, and call end_conversation."
        return AttentionItem(
            key = "$QUEUE_ITEM_ID:${queueView.attentionLevel.name}",
            itemId = QUEUE_ITEM_ID,
            code = null,
            title = "In-Tray Backlog",
            kind = AttentionKind.TRANSITION,
            weight = weight,
            openingLine = opening,
            contextHint = hint,
            visibility = "normal",
        )
    }

    fun isStaleClarify(c: CatalogueEntry, ws: WorkingSet?, now: Long): Boolean {
        if (c.archived || c.visibility == "vault" || c.status in CLOSED_STATUSES) return false
        if (!c.nudgeAction.equals("clarify", ignoreCase = true)) return false
        if (!c.auditMark.equals("review", ignoreCase = true) && !c.auditMark.equals("ungrounded", ignoreCase = true)) return false
        val created = c.createdMs ?: return false
        if (now - created <= STALE_CLARIFY_AGE_MS) return false
        if (c.homeKind == "Project" || c.servesId != null) return false
        if (c.blockedBy.isNotEmpty() || c.needs.isNotEmpty()) return false
        if (ws?.hurdles.orEmpty().any { it.matches(c.id, c.title) }) return false
        return true
    }

    fun staleClarifyItems(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        now: Long,
    ): List<CatalogueEntry> = catalogue
        .filter { isStaleClarify(it, ws, now) }
        .sortedBy { it.createdMs ?: Long.MAX_VALUE }

    fun scan(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        now: Long,
        describe: (Long) -> String,
        slots: List<RoutineSchedule.Slot> = emptyList(),
        day: String = "",
        pacer: AttentionPacer.Store = AttentionPacer.Store(),
        neglect: Neglect.Store = Neglect.Store(),
        startOfDayMs: Long = 0L,
        dayMode: DayMode = DayMode.OFFICE,
    ): List<AttentionItem> {
        val out = ArrayList<AttentionItem>()

        // 0. Small Win #6: Evolved Gemini nuance follow-ups (`nudge_action == "clarify"` with non-blank `nudge_reason`),
        // suppressing >7d unlinked `audit_mark: 'review'|'ungrounded'` items (e.g. old test reminders) out of voice wakes.
        val suppressedClarifyIds = catalogue.filter { isStaleClarify(it, ws, now) }.map { it.id }.toSet()
        data class ClarifySpec(val id: String, val code: String?, val title: String, val reason: String, val visibility: String, val dueMs: Long?)
        val clarifyById = LinkedHashMap<String, ClarifySpec>()
        fun addClarify(id: String, code: String?, title: String, action: String?, reason: String?, vis: String, dueMs: Long?) {
            if (id in suppressedClarifyIds) return
            if (!action.equals("clarify", ignoreCase = true)) return
            val q = reason?.trim()?.takeIf { it.isNotEmpty() } ?: return
            clarifyById[id] = ClarifySpec(id, code, title, q, vis, dueMs)
        }
        val catById = catalogue.associateBy { it.id }
        catalogue.forEach { c ->
            if (!c.archived && c.visibility != "vault" && c.status !in CLOSED_STATUSES && !Pause.paused(c.status, c.wakeAtMs, now)) {
                val parked = CheckInScore.isParkedMilestone(
                    status = c.status,
                    waitingOn = c.waitingOn,
                    parkedUntilMs = c.parkedUntilMs,
                    wakeAtMs = c.wakeAtMs,
                    dueMs = c.dueMs,
                    blockerCount = c.blockedBy.size,
                    actionableCount = c.nextActions,
                    now = now,
                )
                if (!parked) addClarify(c.id, c.code, c.title, c.nudgeAction, c.nudgeReason, c.visibility, c.nudgeMs ?: c.dueMs)
            }
        }
        ws?.routines.orEmpty().forEach { r -> addClarify(r.id, r.code, r.title, r.nudgeAction, r.nudgeReason, r.visibility, r.nextDueMs) }
        ws?.ruleRoutines.orEmpty().forEach { r -> addClarify(r.id, r.code, r.title, r.nudgeAction, r.nudgeReason, r.visibility, r.nextDueMs) }
        ws?.deadlines.orEmpty().forEach { d -> addClarify(d.id, d.code, d.title, d.nudgeAction, d.nudgeReason, d.visibility, d.nextNudgeMs ?: d.dueMs) }
        clarifyById.values.forEach { sp ->
            val ref = buildString {
                if (!sp.code.isNullOrBlank()) append("${sp.code} ")
                append("id=${sp.id}")
                if (sp.visibility == "normal" && sp.title.isNotBlank()) append(" (“${sp.title}”)")
            }
            val line = if (sp.visibility == "normal") sp.reason else "A private item needs one detail clarified from earlier—would you like to settle it now?"
            val key = "${sp.id}:${AttentionKind.NUANCE_FOLLOWUP.name}:${sp.reason.hashCode()}"
            out += AttentionItem(
                key = key,
                itemId = sp.id,
                code = sp.code,
                title = sp.title,
                kind = AttentionKind.NUANCE_FOLLOWUP,
                weight = AttentionKind.NUANCE_FOLLOWUP.weight,
                openingLine = line,
                contextHint = "ATTENTION COACH (NUANCE_FOLLOWUP) for $ref: Ask ONLY Gemini's evolved follow-up question verbatim (\"${sp.reason}\"). " +
                    "ANSWER-FIRST & NO-STALL RULE: NEVER say \"I'm checking details\" or \"details will be ready soon\" without calling a tool. " +
                    "If the user asks a meta-question (\"what is this about?\", \"what should happen to it?\", \"can you explain first?\"), " +
                    "answer directly first using LOCAL CONTEXT (`created`, `IN`, `FROM` origin quote, `audit`, `Siblings`) or `consult_mind(kind=\"question\")` in that turn—do NOT call `hand_to_gemini` until they state an explicit decision or confirm (offer to archive/drop if an old one-off reminder). " +
                    "Once they give a concrete answer or decision, say briefly \"Got it, opening Gemini now to update that.\" " +
                    "and call hand_to_gemini(topic=\"[NUANCE_FOLLOWUP answer to: ${sp.reason}] -> <exact user decision/values>\", confirmed=\"true\"), then call end_conversation.",
                visibility = sp.visibility,
                dueMs = sp.dueMs,
                nextNudgeMs = sp.dueMs,
            )
        }

        // 1. HARD_DEADLINE_SLIPPING: hard deadlines overdue or due within 24h (respecting future next_nudge_at and Schema v6 parked_until).
        ws?.deadlines.orEmpty().forEach { d ->
            val due = d.dueMs ?: return@forEach
            if (!d.hard || due > now + DAY_MS) return@forEach
            val nextNudge = d.nextNudgeMs
            if (nextNudge != null && nextNudge > now && due > now) return@forEach
            val catEntry = catById[d.id]
            val blockerCount = hurdlesCount(ws, d.id, d.title, catEntry)
            if (CheckInScore.isParkedMilestone(catEntry?.status, d.waitingOn ?: catEntry?.waitingOn, d.parkedUntilMs ?: catEntry?.parkedUntilMs, d.nextNudgeMs, due, blockerCount, catEntry?.nextActions ?: 1, now)) {
                return@forEach
            }
            val vis = d.visibility
            val shownName = spokenName(d.title, vis)
            val line = if (due < now) {
                "$shownName had a hard deadline ${describe(due)}. Are you still finishing it, or should we move it?"
            } else {
                "$shownName has a hard deadline ${describe(due)}. What is your next step to finish it on time?"
            }
            out += item(
                itemId = d.id,
                code = d.code,
                title = d.title,
                kind = AttentionKind.HARD_DEADLINE_SLIPPING,
                openingLine = line,
                goal = "confirm whether to finish on time, unblock a hurdle, or reschedule/drop with reason",
                visibility = vis,
                dueMs = due,
                nextNudgeMs = nextNudge,
            )
        }

        // 2. Routine & forming-routine metadata gaps from full projected catalogue.
        catalogue.forEach { c ->
            if ("Routine" !in c.kinds) return@forEach
            if (c.archived || c.visibility == "vault" || c.status in CLOSED_STATUSES) return@forEach
            if (Pause.paused(c.status, c.wakeAtMs, now)) return@forEach
            if (c.id in clarifyById) return@forEach
            if (DayMode.shouldSuppress(c.title, dayMode)) return@forEach
            val vis = c.visibility
            val shownName = spokenName(c.title, vis)

            if (c.status == "active") {
                val start = c.winStart
                val end = c.winEnd
                val hasStart = start != null
                val hasEnd = end != null
                val broken = (hasStart && hasEnd && end!! <= start!!) || (!hasStart && hasEnd)
                if (broken) {
                    val line = if (!hasStart) {
                        "Your routine $shownName ends at ${hhmm(end!!)} but has no start time—when does it usually start?"
                    } else {
                        "Your routine $shownName has end time ${hhmm(end!!)} not after start ${hhmm(start!!)}—should we fix the end time or make it start-only?"
                    }
                    out += item(
                        itemId = c.id,
                        code = c.code,
                        title = c.title,
                        kind = AttentionKind.WINDOW_BROKEN,
                        openingLine = line,
                        goal = "capture win_start / win_end (HH:MM) or clear win_end for a start-only checkpoint",
                        visibility = vis,
                    )
                }
                if (!c.essentialSet) {
                    out += item(
                        itemId = c.id,
                        code = c.code,
                        title = c.title,
                        kind = AttentionKind.ESSENTIAL_UNSET,
                        openingLine = "Quick check on $shownName: is it essential every scheduled day, or flexible?",
                        goal = "capture essential true vs false",
                        visibility = vis,
                    )
                }
                if (!hasStart && !hasEnd && !c.hasQuota) {
                    out += item(
                        itemId = c.id,
                        code = c.code,
                        title = c.title,
                        kind = AttentionKind.WINDOW_MISSING,
                        openingLine = "$shownName has no time yet—would you like a single checkpoint time (like '9:30 AM checkpoint'), a bounded block (like '7 PM to 8 PM'), or a quota?",
                        goal = "capture either a single checkpoint time (win_start only with win_end=null), a bounded block (win_start + win_end HH:MM-HH:MM), or a quota",
                        visibility = vis,
                    )
                }
            } else if (c.status == "forming" && c.hasSchedule == false) {
                out += item(
                    itemId = c.id,
                    code = c.code,
                    title = c.title,
                    kind = AttentionKind.FORMING_STALLED,
                    openingLine = "You started forming $shownName with no schedule yet—want to pick days and a window, or pause it?",
                    goal = "capture days and window or whether to pause/drop this forming routine",
                    visibility = vis,
                )
            }
        }

        // 3. Small Win #3 coaching modes (Transition, Post-event, and Rescue / WOOP escalation).
        val hurdles = ws?.hurdles.orEmpty()
        val escalated = CoachingModes.escalateHardDeadlines(out, pacer, neglect, hurdles)
        val merged = ArrayList<AttentionItem>(escalated.size + 4)
        merged += escalated
        val codesById = catalogue.associate { it.id to it.code }
        if (slots.isNotEmpty() && day.isNotBlank()) {
            merged += CoachingModes.transitions(slots, now, day, describe, dayMode)
            merged += CoachingModes.postEvents(slots, now, day, pacer, neglect, hurdles, describe, dayMode, ws = ws, codesById = codesById)
        }
        // 4. Small Win #4: Fractal Alignment vertical drift candidates.
        FractalAlignment.scan(catalogue, ws, slots, now, startOfDayMs).items.forEach { d ->
            merged += AttentionItem(
                key = d.key,
                itemId = d.itemId,
                code = d.code,
                title = d.title,
                kind = AttentionKind.ALIGNMENT_DRIFT,
                weight = d.weight,
                openingLine = d.openingLine,
                contextHint = d.contextHint,
                visibility = d.visibility,
            )
        }
        return merged
            .filter { ContainmentGate.checkById(it.itemId, catById, now, it.title).show }
            .filterNot { item ->
                val cat = catById[item.itemId]
                val dl = ws?.deadlines?.firstOrNull { it.id == item.itemId }
                CheckInScore.isParkedMilestone(
                    status = cat?.status,
                    waitingOn = dl?.waitingOn ?: cat?.waitingOn,
                    parkedUntilMs = dl?.parkedUntilMs ?: cat?.parkedUntilMs,
                    wakeAtMs = cat?.wakeAtMs,
                    dueMs = item.dueMs ?: cat?.dueMs,
                    blockerCount = hurdlesCount(ws, item.itemId, item.title, cat),
                    actionableCount = cat?.nextActions ?: if (item.kind == AttentionKind.HARD_DEADLINE_SLIPPING) 1 else 0,
                    now = now,
                )
            }
            .map { item ->
                val cat = catById[item.itemId]
                val dl = ws?.deadlines?.firstOrNull { it.id == item.itemId }
                val pacerEntry = pacer.get(item.key)
                val negEntry = neglect.get(item.itemId)
                val scoredWeight = CheckInScore.score(
                    CheckInScore.Factors(
                        basePriority = item.weight,
                        criticality = cat?.criticality ?: dl?.criticality ?: 0,
                        deadlineProximity = CheckInScore.deadlineProximity(item.dueMs ?: dl?.dueMs ?: cat?.dueMs, now),
                        openBlockers = hurdlesCount(ws, item.itemId, item.title, cat),
                        actionableRemaining = cat?.nextActions ?: if (dl != null) 1 else 0,
                        cooldownPenalty = ((pacerEntry?.consecutiveIgnores ?: 0) * 12) + ((negEntry?.count ?: 0) * 10),
                    ),
                )
                val ctx = LocalGraphContext.forItem(
                    itemId = item.itemId,
                    title = item.title,
                    catalogue = catalogue,
                    ws = ws,
                    describe = describe,
                    includePrivate = item.visibility == "normal",
                )
                val enriched = item.copy(weight = scoredWeight)
                if (ctx != null) enriched.copy(contextHint = "${enriched.contextHint} $ctx") else enriched
            }
    }

    private fun hurdlesCount(ws: WorkingSet?, itemId: String, title: String, cat: CatalogueEntry?): Int =
        maxOf(cat?.blockedBy?.size ?: 0, ws?.hurdles.orEmpty().count { it.matches(itemId, title) })

    private fun item(
        itemId: String,
        code: String?,
        title: String,
        kind: AttentionKind,
        openingLine: String,
        goal: String,
        visibility: String,
        dueMs: Long? = null,
        nextNudgeMs: Long? = null,
    ): AttentionItem {
        val ref = buildString {
            if (!code.isNullOrBlank()) append("$code ")
            append("id=$itemId")
            if (visibility == "normal" && title.isNotBlank()) append(" (“$title”)")
        }
        val hint = "ATTENTION COACH (${kind.name}): Ask only about $ref to $goal. " +
            "ANSWER-FIRST & NO-STALL RULE: NEVER claim \"details will be ready soon\" without calling a tool. If the user asks a meta-question (\"what is this about?\", \"what should happen?\") before deciding, answer directly first using LOCAL CONTEXT (`created`, `IN`, `FROM`, `Siblings`) or `consult_mind(kind=\"question\")`, and wait for their explicit confirmation before calling `hand_to_gemini`. " +
            "SINGLE-FIELD PATH: If the user gives a clean single-field value (`essential` true/false, `win_start`/`win_end` HH:MM, `prep_lead_min`, clean `due_at` YYYY-MM-DDTHH:MM, or `day_mode`), call `set_item_field` (dispatches cleanly via Gemini auto-return). " +
            "HEAVY/NUANCED PATH (Chrome): If they state a nuanced, conditional, or parent-level rule (e.g., \"this tactic is flexible, but the parent outcome/standard is essential\" or \"only on certain days/conditions\"), " +
            "do NOT stall calling consult_mind—immediately say briefly \"Got it, opening Gemini now to update that.\" " +
            "and call hand_to_gemini(topic=\"<their exact nuance, condition, parent link, or values>\", confirmed=\"true\"), then call end_conversation. " +
            "Use quick_capture only if they give an offhand thought with zero change or explicitly ask not to open Gemini."
        return AttentionItem(
            key = "$itemId:${kind.name}",
            itemId = itemId,
            code = code,
            title = title,
            kind = kind,
            weight = kind.weight,
            openingLine = openingLine,
            contextHint = hint,
            visibility = visibility,
            dueMs = dueMs,
            nextNudgeMs = nextNudgeMs,
        )
    }

    private fun spokenName(title: String, visibility: String): String =
        if (visibility == "normal" && title.isNotBlank()) title.trim() else "a private item"

    private fun hhmm(minAfterMidnight: Long): String {
        val h24 = (minAfterMidnight / 60).toInt().coerceIn(0, 23)
        val m = (minAfterMidnight % 60).toInt().coerceIn(0, 59)
        val ampm = if (h24 < 12) "AM" else "PM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return if (m == 0) "$h12 $ampm" else "$h12:${m.toString().padStart(2, '0')} $ampm"
    }
}
