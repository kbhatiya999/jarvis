package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * Small Win #3: Implements the missing voice coaching modes (Transition, Post-event,
 * Bookend launch/shutdown, and Phone-Side Rescue / WOOP escalation) in pure KMP.
 */
object CoachingModes {
    const val TRANSITION_GAP_MAX_MS = 30 * 60_000L
    const val TRANSITION_EARLY_MS = 5 * 60_000L
    const val TRANSITION_LATE_MS = 5 * 60_000L

    const val POST_EVENT_DELAY_MS = 5 * 60_000L
    const val POST_EVENT_WINDOW_MS = 45 * 60_000L
    const val CHECKPOINT_DELAY_MS = 15 * 60_000L
    const val CHECKPOINT_WINDOW_MS = 35 * 60_000L
    const val BOUNDARY_OVERRUN_WINDOW_MS = 4 * 3_600_000L
    const val RESCUE_IGNORE_THRESHOLD = 2

    private val BOUNDARY_KEYWORDS = listOf(
        "shutdown",
        "end office work",
        "end work",
        "work cutoff",
        "stop working",
    )

    fun isBoundaryShutdown(title: String, code: String? = null): Boolean {
        if (code.equals("ROUTINE-28", ignoreCase = true)) return true
        val low = title.trim().lowercase()
        if (low.isEmpty()) return false
        return BOUNDARY_KEYWORDS.any { it in low }
    }

    private fun spokenName(title: String, visibility: String): String =
        if (visibility == "normal" && title.isNotBlank()) "“$title”" else "a private item"

    private fun ignoreCountFor(
        itemId: String,
        pacerKey: String,
        pacer: AttentionPacer.Store,
        neglect: Neglect.Store,
    ): Int {
        val pacerKeyIgnores = pacer.get(pacerKey)?.consecutiveIgnores ?: 0
        val itemPacerMax = pacer.records.filter { it.key.startsWith("$itemId:") }.maxOfOrNull { it.consecutiveIgnores } ?: 0
        val neglectMax = neglect.get(itemId)?.let { maxOf(it.count, it.postponed) } ?: 0
        return maxOf(pacerKeyIgnores, itemPacerMax, neglectMax)
    }

    private fun matchingHurdle(
        id: String,
        title: String,
        hurdles: List<WorkingSet.Hurdle>,
    ): WorkingSet.Hurdle? =
        hurdles.firstOrNull { it.visibility == "normal" && it.matches(id, title) }

    /**
     * Transition coaching: when an active open routine's `win_end` is within 0–30 min of the
     * next open routine's `win_start`, emit a brief transition cue during `[a.endMs - 5m, b.startMs + 5m]`.
     */
    fun transitions(
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        day: String,
        describe: (Long) -> String,
        dayMode: DayMode = DayMode.OFFICE,
    ): List<AttentionItem> {
        val windowed = slots
            .filter { it.startMs != null && it.endMs != null && !DayMode.shouldSuppress(it.title, dayMode) }
            .sortedBy { it.startMs }
        if (windowed.size < 2) return emptyList()
        val out = ArrayList<AttentionItem>()
        for (i in 0 until windowed.size - 1) {
            val a = windowed[i]
            val b = windowed[i + 1]
            if (a.routineId == b.routineId || !b.open) continue
            val aEnd = a.endMs ?: continue
            val bStart = b.startMs ?: continue
            val gapMs = bStart - aEnd
            if (gapMs !in 0L..TRANSITION_GAP_MAX_MS) continue
            if (now !in (aEnd - TRANSITION_EARLY_MS)..(bStart + TRANSITION_LATE_MS)) continue
            val vis = if (a.visibility == "normal" && b.visibility == "normal") "normal" else "private"
            val nameA = spokenName(a.title, a.visibility)
            val nameB = spokenName(b.title, b.visibility)
            val gapMin = (gapMs / 60_000L).coerceAtLeast(0L)
            val whenNext = if (gapMin == 0L) "starting right now" else "starting in $gapMin min at ${describe(bStart)}"
            val line = "Time to wrap up $nameA and transition to $nameB ($whenNext)—did you finish $nameA or hit a blocker?"
            val key = "${a.routineId}_${b.routineId}_$day:${AttentionKind.TRANSITION.name}"
            out += AttentionItem(
                key = key,
                itemId = b.routineId,
                code = null,
                title = b.title,
                kind = AttentionKind.TRANSITION,
                weight = AttentionKind.TRANSITION.weight,
                openingLine = line,
                contextHint = "ATTENTION COACH (TRANSITION): Bridging from $nameA (id=${a.routineId}) into $nameB (id=${b.routineId}). " +
                    "If they finished $nameA, call mark(item=\"${a.routineId}\", outcome=\"done\"). " +
                    "If they state a schedule shift, overrun, or blocker for either routine, say briefly \"Got it, opening Gemini now to update that.\" " +
                    "and call hand_to_gemini(topic=\"<exact transition update/blocker>\", confirmed=\"true\"), then call end_conversation.",
                visibility = vis,
                dueMs = bStart,
            )
        }
        return out
    }

    /**
     * Post-event coaching: 5–10 min (up to 45 min active window) after an `essential` routine's
     * `win_end` if still open, ask a 1-line debrief—or escalate to Rescue / WOOP if ignored/missed `>= 2x`.
     */
    fun postEvents(
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        day: String,
        pacer: AttentionPacer.Store,
        neglect: Neglect.Store,
        hurdles: List<WorkingSet.Hurdle>,
        describe: (Long) -> String,
        dayMode: DayMode = DayMode.OFFICE,
        ws: WorkingSet? = null,
        codesById: Map<String, String?> = emptyMap(),
    ): List<AttentionItem> {
        val out = ArrayList<AttentionItem>()
        val openHards = ws?.deadlines.orEmpty()
            .filter { it.hard && it.visibility == "normal" && (it.dueMs == null || it.dueMs <= now + 36 * 3_600_000L) }
            .sortedBy { it.dueMs ?: Long.MAX_VALUE }
        slots.forEach { s ->
            if (!s.essential || !s.open || DayMode.shouldSuppress(s.title, dayMode)) return@forEach
            val endMs = s.endMs
            val startMs = s.startMs
            val isStartOnly = endMs == null && startMs != null
            val anchorMs = endMs ?: startMs ?: return@forEach
            val code = codesById[s.routineId]
            val isBoundary = isBoundaryShutdown(s.title, code)
            val startAt = anchorMs + if (isStartOnly) CHECKPOINT_DELAY_MS else POST_EVENT_DELAY_MS
            val untilAt = anchorMs + when {
                isStartOnly && isBoundary -> BOUNDARY_OVERRUN_WINDOW_MS
                isStartOnly -> CHECKPOINT_WINDOW_MS
                else -> POST_EVENT_WINDOW_MS
            }
            if (now !in startAt..untilAt) return@forEach
            val key = "${s.routineId}|$day:${AttentionKind.POST_EVENT.name}"
            val ignores = ignoreCountFor(s.routineId, key, pacer, neglect)
            val rescue = ignores >= RESCUE_IGNORE_THRESHOLD
            val vis = s.visibility
            val name = spokenName(s.title, vis)
            val hurdle = if (rescue) matchingHurdle(s.routineId, s.title, hurdles) else null
            val eveningImpacts = if (isBoundary && vis == "normal") {
                slots.filter {
                    it.routineId != s.routineId && it.essential && it.open &&
                        it.visibility == "normal" && !DayMode.shouldSuppress(it.title, dayMode)
                }.take(2).map { it.title }
            } else emptyList()
            val topHard = openHards.firstOrNull()
            val hardSummary = topHard?.let { d ->
                d.title + (d.dueMs?.let { " (due ${describe(it)})" } ?: "")
            }
            val impactClause = buildString {
                if (eveningImpacts.isNotEmpty()) append("evening essentials still open: ${eveningImpacts.joinToString(", ")}")
                if (hardSummary != null) {
                    if (isNotEmpty()) append("; ")
                    append("protecting sleep before $hardSummary")
                }
                if (isEmpty()) append("protecting your sleep floor and tomorrow's schedule")
            }
            val line = when {
                isBoundary -> if (hardSummary != null) {
                    "Boundary overrun on $name (${describe(anchorMs)} cutoff passed): finishing critical pre-deadline work ($hardSummary) is valid crunch, with $impactClause. What's your hard stop time tonight, and should we switch tomorrow to WFH or defer a morning block?"
                } else {
                    "Boundary overrun on $name (${describe(anchorMs)} cutoff passed), with $impactClause. What is your hard stop time tonight so work doesn't cut into sleep?"
                }
                rescue && hurdle != null ->
                    "Let's unblock $name—your essential checkpoint at ${describe(anchorMs)} slipped again. Earlier blocker was “${hurdle.title}”. What blocked you now, and what's one 5-minute step?"
                rescue ->
                    "Let's unblock $name—this essential routine slipped multiple times after ${describe(anchorMs)}. What's the concrete blocker, and what's a 5-minute unblocking step or if-then rule?"
                isStartOnly ->
                    "Quick checkpoint follow-up on $name (started ${describe(anchorMs)}): did you complete it, or did something block it?"
                else ->
                    "Quick check on essential routine $name (${describe(anchorMs)} window ended): did you finish it, or what got in the way?"
            }
            val hint = when {
                isBoundary ->
                    "BOUNDARY OVERRUN COACH (POST_EVENT_CHECK) for $name (${code ?: "id=${s.routineId}"}): " +
                        "Never log a passive missed event alone. Validate critical hard-deadline crunch while locking a tonight hard stop time; confirm tonight essential salvage (quick meal fallback, missed cab backup, skip non-essential late chores) and tomorrow protection ($hardSummary, 7-8h sleep floor, optional WFH DayMode). " +
                        "As soon as the user gives a stop time, reason, or recovery plan, immediately say briefly \"Got it, opening Gemini now to run boundary recovery and protect tomorrow.\" " +
                        "and call hand_to_gemini(topic=\"Boundary overrun: <their exact stop time, crunch/reason, tonight salvage, and tomorrow DayMode choice>\", confirmed=\"true\"), then call end_conversation."
                rescue ->
                    rescueContextHint(s.routineId, code, s.title, vis, AttentionKind.POST_EVENT.name, ignores)
                else ->
                    "ATTENTION COACH (POST_EVENT_CHECK): Post-${if (isStartOnly) "checkpoint" else "window"} follow-up for essential routine $name (${code ?: "id=${s.routineId}"}). " +
                        "If they completed or partially did it, call mark(item=\"${s.routineId}\", outcome=\"done|partial|skipped\"). " +
                        "If they report still working past a shutdown cutoff, a miss reason, blocker, reschedule, or routine change, say briefly \"Got it, opening Gemini now to update that.\" " +
                        "and call hand_to_gemini(topic=\"<exact outcome/overrun/blocker/fix>\", confirmed=\"true\"), then call end_conversation."
            }
            out += AttentionItem(
                key = key,
                itemId = s.routineId,
                code = code,
                title = s.title,
                kind = AttentionKind.POST_EVENT,
                weight = AttentionKind.POST_EVENT.weight + if (rescue || isBoundary) 15 else 0,
                openingLine = line,
                contextHint = hint,
                visibility = vis,
                dueMs = anchorMs,
                rescue = rescue,
            )
        }
        return out
    }

    /**
     * Switches slipping `HARD_DEADLINE_SLIPPING` items with `>= 2` ignores/postpones into
     * Rescue / WOOP coaching mode (concrete blocker + 5-min step -> :Obstacle + :Protocol).
     */
    fun escalateHardDeadlines(
        items: List<AttentionItem>,
        pacer: AttentionPacer.Store,
        neglect: Neglect.Store,
        hurdles: List<WorkingSet.Hurdle>,
    ): List<AttentionItem> = items.map { item ->
        if (item.kind != AttentionKind.HARD_DEADLINE_SLIPPING) return@map item
        val ignores = ignoreCountFor(item.itemId, item.key, pacer, neglect)
        if (ignores < RESCUE_IGNORE_THRESHOLD) return@map item
        val name = spokenName(item.title, item.visibility)
        val hurdle = matchingHurdle(item.itemId, item.title, hurdles)
        val line = if (hurdle != null) {
            "Rescue check on $name (slipped $ignores times). Noted blocker: “${hurdle.title}”. What is the real obstacle right now, and what's one 5-minute step to unblock it?"
        } else {
            "Rescue check on $name—it has been pushed/ignored $ignores times. Name the blocker stopping it right now, and one 5-minute unblocking step (or realistic new deadline)."
        }
        item.copy(
            weight = item.weight + 15,
            openingLine = line,
            contextHint = rescueContextHint(item.itemId, item.code, item.title, item.visibility, item.kind.name, ignores),
            rescue = true,
        )
    }

    private fun rescueContextHint(
        itemId: String,
        code: String?,
        title: String,
        visibility: String,
        kindName: String,
        ignores: Int,
    ): String {
        val ref = buildString {
            if (!code.isNullOrBlank()) append("$code ")
            append("id=$itemId")
            if (visibility == "normal" && title.isNotBlank()) append(" (“$title”)")
        }
        return "RESCUE / WOOP COACH ($kindName, slipped ${ignores}x) for $ref: " +
            "Do NOT casually suggest dropping an essential routine or hard deadline. Ask for the concrete obstacle + smallest 5-minute next step (and an if-then rule if recurring). " +
            "As soon as the user gives the blocker, next step, or reschedule decision, immediately say briefly \"Got it, opening Gemini now to log that obstacle and update it.\" " +
            "and call hand_to_gemini(topic=\"Rescue obstacle & step: <their exact blocker, 5-min step, and if-then/date>\", confirmed=\"true\"), then call end_conversation."
    }

    /**
     * Earliest future Transition or Post-event wake timestamp (`>= now`), or null if none pending today.
     */
    fun nextWakeAt(
        slots: List<RoutineSchedule.Slot>,
        day: String,
        now: Long,
        pacer: AttentionPacer.Store,
        dayMode: DayMode = DayMode.OFFICE,
    ): Long? {
        var best: Long? = null
        fun consider(at: Long, key: String, itemId: String, kind: AttentionKind) {
            val rec = pacer.get(key)
            if (rec != null && rec.convertedAtMs > 0L) return
            if (kind == AttentionKind.TRANSITION && rec != null && rec.impressions >= 1) return
            if (rec != null && rec.lastShownAtMs > 0L && now - rec.lastShownAtMs < kind.burstSpacingMs) return
            val clamped = maxOf(at, now)
            if (best == null || clamped < best!!) best = clamped
        }
        val activeSlots = if (dayMode == DayMode.OFFICE) slots else slots.filterNot { DayMode.shouldSuppress(it.title, dayMode) }
        val windowed = activeSlots.filter { it.startMs != null && it.endMs != null }.sortedBy { it.startMs }
        for (i in 0 until (windowed.size - 1).coerceAtLeast(0)) {
            val a = windowed[i]
            val b = windowed[i + 1]
            val aEnd = a.endMs ?: continue
            val bStart = b.startMs ?: continue
            if (a.routineId != b.routineId && b.open && (bStart - aEnd) in 0L..TRANSITION_GAP_MAX_MS && now <= bStart + TRANSITION_LATE_MS) {
                consider(aEnd, "${a.routineId}_${b.routineId}_$day:${AttentionKind.TRANSITION.name}", b.routineId, AttentionKind.TRANSITION)
            }
        }
        activeSlots.forEach { s ->
            if (!s.essential || !s.open) return@forEach
            val endMs = s.endMs
            val startMs = s.startMs
            val isStartOnly = endMs == null && startMs != null
            val anchorMs = endMs ?: startMs ?: return@forEach
            val postAt = anchorMs + if (isStartOnly) CHECKPOINT_DELAY_MS else POST_EVENT_DELAY_MS
            val untilAt = anchorMs + when {
                isStartOnly && isBoundaryShutdown(s.title) -> BOUNDARY_OVERRUN_WINDOW_MS
                isStartOnly -> CHECKPOINT_WINDOW_MS
                else -> POST_EVENT_WINDOW_MS
            }
            if (now <= untilAt) {
                consider(postAt, "${s.routineId}|$day:${AttentionKind.POST_EVENT.name}", s.routineId, AttentionKind.POST_EVENT)
            }
        }
        return best
    }

    /** Morning Bookend launch check-in: recites today's open essentials, open/overdue hard deadlines, and top vertical needle-mover. */
    fun morningBookend(
        ws: WorkingSet?,
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        describe: (Long) -> String,
        catalogue: List<CatalogueEntry> = emptyList(),
        startOfDayMs: Long = 0L,
        dayMode: DayMode = DayMode.OFFICE,
        dayModeConfirmed: Boolean = true,
    ): String? {
        val visibleSlots = if (dayMode == DayMode.OFFICE) slots else slots.filterNot { DayMode.shouldSuppress(it.title, dayMode) }
        val essentials = visibleSlots.filter { it.essential && it.open && it.visibility == "normal" }
        val hards = ws?.deadlines.orEmpty()
            .filter { it.hard && it.visibility == "normal" && (it.dueMs == null || it.dueMs <= now + 36 * 3_600_000L) }
            .sortedBy { it.dueMs ?: Long.MAX_VALUE }
        val fractal = FractalAlignment.morningSummary(catalogue, ws, visibleSlots, now, startOfDayMs)
        if (essentials.isEmpty() && hards.isEmpty() && fractal == null && dayModeConfirmed) return null
        return buildString {
            append("BOOKEND MORNING LAUNCH (Day Mode: ${dayMode.label}): ")
            if (!dayModeConfirmed) {
                append("Check in briefly on today's Day Mode first (Office, WFH, or Weekend?) and call set_item_field(day_mode=\"office|wfh|weekend\") if they switch. ")
            }
            if (essentials.isNotEmpty()) {
                append("Essential routines today: ")
                append(essentials.take(5).joinToString("; ") { s ->
                    s.title + (s.startMs?.let { st -> s.endMs?.let { en -> " (${describe(st)}–${describe(en)})" } } ?: s.endMs?.let { " (by ${describe(it)})" } ?: "")
                })
                append(". ")
            }
            if (hards.isNotEmpty()) {
                append("Hard deadlines to protect: ")
                append(hards.take(4).joinToString("; ") { d -> d.title + (d.dueMs?.let { " (due ${describe(it)})" } ?: "") })
                append(". ")
            }
            if (fractal != null) append(fractal).append(' ')
            append("Confirm the hard landscape aloud and lock the first step.")
        }
    }

    /** Evening Bookend shutdown audit: reviews open essentials & hard deadlines, checks daily drift vs goal alignment, and locks tomorrow's first step. */
    fun eveningBookend(
        ws: WorkingSet?,
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        describe: (Long) -> String,
        catalogue: List<CatalogueEntry> = emptyList(),
        startOfDayMs: Long = 0L,
        dayMode: DayMode = DayMode.OFFICE,
    ): String? {
        val visibleSlots = if (dayMode == DayMode.OFFICE) slots else slots.filterNot { DayMode.shouldSuppress(it.title, dayMode) }
        val missedEssentials = visibleSlots.filter { it.essential && it.open && it.visibility == "normal" }
        val openHards = ws?.deadlines.orEmpty()
            .filter { it.hard && it.visibility == "normal" && (it.dueMs == null || it.dueMs <= now + 36 * 3_600_000L) }
            .sortedBy { it.dueMs ?: Long.MAX_VALUE }
        val fractal = FractalAlignment.eveningSummary(catalogue, ws, visibleSlots, now, startOfDayMs)
        if (missedEssentials.isEmpty() && openHards.isEmpty() && fractal == null) {
            return "BOOKEND EVENING SHUTDOWN: Essentials and hard deadlines are clear. Ask them to name and lock tomorrow's single first step."
        }
        return buildString {
            append("BOOKEND EVENING SHUTDOWN: ")
            if (missedEssentials.isNotEmpty()) {
                append("Uncompleted essential routines: ")
                append(missedEssentials.take(5).joinToString("; ") { it.title })
                append(". ")
            }
            if (openHards.isNotEmpty()) {
                append("Open/slipped hard deadlines: ")
                append(openHards.take(4).joinToString("; ") { d -> d.title + (d.dueMs?.let { " (due ${describe(it)})" } ?: "") })
                append(". ")
            }
            if (fractal != null) append(fractal).append(' ')
            append("Audit these cleanly without guilt (mark done/skipped or capture obstacle), then ask and lock tomorrow's single first step (via set_horizon or hand_to_gemini).")
        }
    }
}
