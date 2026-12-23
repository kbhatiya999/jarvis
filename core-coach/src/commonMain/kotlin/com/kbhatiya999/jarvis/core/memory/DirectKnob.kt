package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * Small Win #7 + Quick Win Patch: Deterministic single-node knob parser & future-due cleanup helper.
 * Normalizes simple updates (`essential`, `win_start`/`win_end`, `prep_lead_min`, `due_at` + future-date
 * `horizon`/`window_end`/`next_nudge_at` cleanup) and routes them safely via `GeminiPromptComposer` + `hand_to_gemini(autoReturn=true)`
 * (respecting `inboxWall` instead of direct Neo4j writes).
 */
object DirectKnob {
    data class Spec(
        val essential: Boolean? = null,
        val winStartMin: Long? = null,
        val winEndMin: Long? = null,
        val prepLeadMin: Int? = null,
        val dueAtMs: Long? = null,
        val nextNudgeAtMs: Long? = null,
        val clearWindowEnd: Boolean = false,
        val newHorizon: String? = null,
        val status: String? = null,
        val summary: String = "",
        val fit: String? = null,
        val waitingOn: String? = null,
        val markDoneAt: Boolean = false,
    ) {
        val hasAny get() = essential != null || winStartMin != null || winEndMin != null || prepLeadMin != null || dueAtMs != null || nextNudgeAtMs != null || clearWindowEnd || newHorizon != null || status != null || fit != null || waitingOn != null || markDoneAt
    }

    private val NUANCE_MARKERS = listOf(
        "parent", "standard", "outcome", "tactic", "unless", "except", "only on", "only when",
        "depends", "depend", "substitute", "alternate", "alternative", "clarify", "project",
        "area", "blocker", "obstacle", "because", "if ", "protocol", "rule", "condition",
        "pause", "drop", "retire", "archive", "flexible tactic", "most days", "usually",
    )

    private val ESS_TRUE = setOf(
        "essential", "true", "yes", "it is essential", "it's essential", "mark essential",
        "mark as essential", "make it essential", "set essential", "set essential true", "essential true",
    )

    private val ESS_FALSE = setOf(
        "flexible", "false", "no", "not essential", "it is flexible", "it's flexible",
        "it is not essential", "optional", "mark flexible", "mark as flexible",
        "make it flexible", "set flexible", "set essential false", "essential false",
    )

    fun isNuanced(text: String): Boolean {
        val low = text.trim().lowercase()
        return NUANCE_MARKERS.any { it in low }
    }

    /** Small Win #9: Parses unambiguous day mode switches (`Office`, `WFH`, `Weekend`). */
    fun parseDayMode(text: String): DayMode? = DayMode.parse(text)

    /** Parses `HH:MM`, `H:MM AM/PM`, or `H AM/PM` into minutes after midnight (`0..1439`). */
    fun parseTimeMin(raw: String): Long? {
        val s = raw.trim().lowercase().replace(".", "")
        if (s.isEmpty()) return null
        val m12 = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm)$""").matchEntire(s)
        if (m12 != null) {
            var h = m12.groupValues[1].toIntOrNull() ?: return null
            val min = m12.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: return null
            if (h !in 1..12 || min !in 0..59) return null
            val ap = m12.groupValues[3]
            if (ap == "am" && h == 12) h = 0
            else if (ap == "pm" && h < 12) h += 12
            return h * 60L + min
        }
        val m24 = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(s) ?: return null
        val h = m24.groupValues[1].toIntOrNull() ?: return null
        val min = m24.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || min !in 0..59) return null
        return h * 60L + min
    }

    /** Parses local ISO `YYYY-MM-DDTHH:MM` (or `YYYY-MM-DD HH:MM`), or simple `today`/`tomorrow <time>` via [clock]. */
    fun parseDueMs(raw: String, clock: AgentClock, now: Long): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        clock.parseLocal(s.replace(' ', 'T'))?.let { return it }
        val low = s.lowercase()
        val tom = Regex("""^(?:move(?:\s+it)?\s+to\s+)?tomorrow(?:\s+at)?\s+(.+)$""").find(low)?.groupValues?.get(1)
        if (tom != null) {
            val min = parseTimeMin(tom) ?: return null
            val date = clock.localDate(now + 86_400_000L)
            return clock.parseLocal("${date}T${two(min / 60)}:${two(min % 60)}")
        }
        val tod = Regex("""^(?:move(?:\s+it)?\s+to\s+)?today(?:\s+at)?\s+(.+)$""").find(low)?.groupValues?.get(1)
        if (tod != null) {
            val min = parseTimeMin(tod) ?: return null
            val date = clock.localDate(now)
            return clock.parseLocal("${date}T${two(min / 60)}:${two(min % 60)}")
        }
        return null
    }

    /**
     * Quick Win Patch: When `due_at` is moved to a future calendar date (`> today`), compute
     * a morning check-in `next_nudge_at` (09:00 on that due day, or 1h before if due before 09:00),
     * flag stale `window_end = null`, and pick a non-`today` `horizon` (`week` or `month`).
     */
    fun dueMoveCleanup(dueMs: Long, clock: AgentClock, now: Long): Triple<Long?, Boolean, String?> {
        val dueDate = clock.localDate(dueMs)
        val today = clock.localDate(now)
        if (dueDate <= today) return Triple(null, false, null)
        val nineAm = clock.parseLocal("${dueDate}T09:00")
        val nextNudge = nineAm?.let { n -> if (dueMs >= n) n else (dueMs - 3_600_000L).coerceAtLeast(now + 60_000L) }
        val horizon = if (dueMs - now <= 7 * 86_400_000L) "week" else "month"
        return Triple(nextNudge, true, horizon)
    }

    fun tryParseSimpleVoiceDecision(
        attention: AttentionItem,
        text: String,
        catEntry: CatalogueEntry?,
        clock: AgentClock,
        now: Long,
    ): Spec? {
        if (attention.rescue) return null
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 90 || isNuanced(clean)) return null
        val norm = clean.lowercase().trimEnd('.', '!')

        return when (attention.kind) {
            AttentionKind.ESSENTIAL_UNSET -> when (norm) {
                in ESS_TRUE -> Spec(essential = true, summary = "essential=true")
                in ESS_FALSE -> Spec(essential = false, summary = "essential=false")
                else -> null
            }
            AttentionKind.WINDOW_BROKEN -> {
                val timeStr = norm
                    .removePrefix("end it at ").removePrefix("end at ").removePrefix("cut off at ")
                    .removePrefix("start it at ").removePrefix("start at ").removePrefix("starts at ")
                    .removePrefix("ends at ").removePrefix("at ").trim()
                val min = parseTimeMin(timeStr) ?: return null
                val hasStart = catEntry?.winStart != null
                val hasEnd = catEntry?.winEnd != null
                when {
                    hasStart && !hasEnd -> Spec(winEndMin = min, summary = "win_end=${two(min / 60)}:${two(min % 60)}")
                    !hasStart && hasEnd -> Spec(winStartMin = min, summary = "win_start=${two(min / 60)}:${two(min % 60)}")
                    else -> null
                }
            }
            AttentionKind.WINDOW_MISSING -> {
                val range = Regex("""(\d{1,2}(?::\d{2})?\s*(?:am|pm)?)\s*(?:-|to|–|until)\s*(\d{1,2}(?::\d{2})?\s*(?:am|pm)?)""")
                    .find(norm)
                if (range != null) {
                    val sMin = parseTimeMin(range.groupValues[1]) ?: return null
                    val eMin = parseTimeMin(range.groupValues[2]) ?: return null
                    if (eMin <= sMin) return null
                    return Spec(
                        winStartMin = sMin,
                        winEndMin = eMin,
                        summary = "window=${two(sMin / 60)}:${two(sMin % 60)}-${two(eMin / 60)}:${two(eMin % 60)}",
                    )
                }
                val pointStr = norm
                    .removePrefix("checkpoint at ").removePrefix("checkpoint ")
                    .removeSuffix(" checkpoint").removeSuffix(" cutoff").removePrefix("at ").trim()
                val ptMin = parseTimeMin(pointStr) ?: return null
                Spec(
                    winStartMin = ptMin,
                    clearWindowEnd = true,
                    summary = "checkpoint win_start=${two(ptMin / 60)}:${two(ptMin % 60)}, win_end=null",
                )
            }
            AttentionKind.HARD_DEADLINE_SLIPPING -> {
                val due = parseDueMs(clean, clock, now) ?: return null
                val (nextNudge, clearWin, nextHz) = dueMoveCleanup(due, clock, now)
                Spec(
                    dueAtMs = due,
                    nextNudgeAtMs = nextNudge,
                    clearWindowEnd = clearWin,
                    newHorizon = nextHz,
                    summary = "due_at=${clock.describe(due)}",
                )
            }
            else -> null
        }
    }

    private fun two(v: Long): String = v.toString().padStart(2, '0')
}
