package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/4.3 and 30/5.1 What Today and the briefs show that is not an interruption, and when the day's rhythm happens. All pure: facts in, words and decisions out, so the phone, Today and the tests share them.
 *
 * - [Digest]: the things the gate kept aside (not urgent enough for a voice, or the budget was spent, or the person was asleep), as the card on Today and a line of the morning brief.
 * - [GeminiBacklog]: "Waiting for Gemini: 10 talks, 7 changes, oldest 11 h", with one tap to hand off.
 * - [Morning]: the morning is an event, the first unlock after the quiet window, once a day; [MorningBrief] is what it says.
 * - [SortTime]: the one time a day the evening wrap runs and the one quiet notification of the Gemini backlog may be posted.
 */
object Digest {
    /** What the digest keeps: an item by its latest kept row, with the words of why it was kept. */
    data class Item(val id: String, val title: String, val reason: String, val at: Long, val urgency: Int, val dueMs: Long?)

    /** Kept items are shown for this long (a night's worth reaches the next morning's brief). */
    const val KEEP_MS = 24 * 3_600_000L
    const val MAX_SHOWN = 8

    /**
     * The items kept for the digest in the last [KEEP_MS] before [now], newest first: an item whose latest row is a digest row (it was raised, answered or acted on since, it is no longer waiting), with
     * a title, that is a thing of the person's life (not a notice or a look). [excluding] are the ids already shown elsewhere (the cards of 30/4.2).
     */
    fun items(ledger: Ledger, now: Long, excluding: Set<String> = emptySet()): List<Item> =
        ledger.rows.filter { it.at >= now - KEEP_MS && it.item !in excluding && it.origin.kind in setOf(SpeakPolicy.Kind.ITEM, SpeakPolicy.Kind.SUGGESTION) }.groupBy { it.item }
            .mapNotNull { (id, rs) ->
                val last = rs.maxByOrNull { it.at } ?: return@mapNotNull null
                if (last.channel != SpeakPolicy.Channel.DIGEST || last.title.isBlank()) return@mapNotNull null
                Item(id, last.title, last.reason, last.at, last.urgency, last.dueMs)
            }.sortedByDescending { it.at }.take(MAX_SHOWN)

    fun title(n: Int) = if (n == 1) "1 thing kept for later" else "$n things kept for later"

    /** 40/2.3 The title of the group on Today: what the gate held back is waiting for a good moment, not lost. */
    fun groupTitle(n: Int) = "Waiting for a good moment ($n)"

    /** 40/2.2 The id of the item a kept row is about, for its chip: a suggestion's ledger key (`suggest:<rule>:<item>`) names its item last; a suggestion about a day (`day:...`) has none. */
    fun itemIdOf(id: String): String? =
        if (!id.startsWith(Suggest.KEY_PREFIX)) id else id.split(":", limit = 3).getOrNull(2)?.takeIf { !it.startsWith("day:") }

    /** 40/2.3 The one line under that title. */
    const val GROUP_NOTE = "Jarvis held these back instead of interrupting you; they are also in the morning brief."

    /** One line for a brief: how many and the first few titles. */
    fun line(items: List<Item>, nameThem: Boolean): String? =
        if (items.isEmpty()) null else title(items.size) + if (nameThem) ": " + items.take(3).joinToString("; ") { "\"${it.title}\"" } + (if (items.size > 3) " and more" else "") else ""
}

object GeminiBacklog {
    /** What waits for Gemini: captured talks, the changes they drafted and the phone made, and requests waiting in the tray; [oldestMs] is the oldest of them. */
    data class Backlog(val talks: Int, val changes: Int, val requests: Int, val oldestMs: Long?) {
        val any: Boolean get() = talks > 0 || changes > 0 || requests > 0

        /** "Waiting for Gemini: 10 talks, 7 changes, oldest 11 h". */
        fun title(now: Long): String =
            "Waiting for Gemini: " + listOfNotNull(
                plural(talks, "talk"), plural(changes, "change"), plural(requests, "request"),
                oldestMs?.let { "oldest ${hours(now - it)}" },
            ).joinToString(", ")

        private fun plural(n: Int, word: String) = if (n <= 0) null else "$n $word${if (n == 1) "" else "s"}"
    }

    /**
     * The backlog from the talks waiting ([ready]), the times of the phone's changes waiting ([phoneChangeTimes]) and of the requests waiting in the tray ([trayTimes]). 33/4.3 [graphWaiting] is the
     * graph's count of Captures still new or needs-asking (oldest [graphOldestMs]): the talks are the larger of the two, since the phone's list is cleared when a hand-off is copied, not when Gemini files.
     */
    fun of(ready: List<ChangesReady.Ready>, phoneChangeTimes: List<Long>, trayTimes: List<Long>, graphWaiting: Int = 0, graphOldestMs: Long? = null): Backlog {
        val times = ready.map { it.at } + phoneChangeTimes + trayTimes + listOfNotNull(graphOldestMs.takeIf { graphWaiting > 0 })
        return Backlog(maxOf(ready.size, graphWaiting), ready.sumOf { it.changes } + phoneChangeTimes.size, trayTimes.size, times.minOrNull())
    }

    /** "40 min", "11 h", "3 d": how long, in the short form the card uses. */
    fun hours(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 60 -> "$minutes min"
            minutes < 48 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} d"
        }
    }

    /** The one daily notification's text: the backlog and, when something was kept for the digest, how many. */
    fun noticeText(b: Backlog, digest: Int): String =
        "Tap to hand it to Gemini in one go." + if (digest > 0) " ${Digest.title(digest).replaceFirstChar { it.uppercase() }} on Today." else ""
}

object Morning {
    /** 42/1.1 Approximate morning band: 06:00 to 12:00. */
    const val START_HOUR = 6
    const val END_HOUR = 12
    /** 42/1.1 Fallback checkpoint (10:30) if no unlock happened earlier in the morning band. */
    const val FALLBACK_HOUR = 10
    const val FALLBACK_MINUTE = 30
    /** 42/1.1 Periodic window check cadence while waiting for an unlock inside the morning band. */
    const val WINDOW_STEP_MS = 20 * 60_000L

    /** Whether [hour] falls inside the morning band [[START_HOUR], [END_HOUR]). */
    fun inBand(hour: Int): Boolean = hour in START_HOUR until END_HOUR

    /** Whether local [hour]:[minute] is at or after the fallback checkpoint (10:30). */
    fun pastFallback(hour: Int, minute: Int): Boolean =
        hour > FALLBACK_HOUR || (hour == FALLBACK_HOUR && minute >= FALLBACK_MINUTE)

    /**
     * An unlock inside the morning band ([inBand]), outside quiet hours, once a day: not while quiet hours hold ([quietNow]), not outside [START_HOUR]..[END_HOUR), not when the morning brief is off ([on])
     * and not when [lastDay] is already [today].
     */
    fun due(hour: Int, quietNow: Boolean, today: String, lastDay: String?, on: Boolean): Boolean =
        on && !quietNow && inBand(hour) && lastDay != today
}

object MorningBrief {
    private val CANDIDATE_EXCLUDED_KINDS = setOf("Goal", "Area", "Resource", "Person", "Routine")

    /** The routine slots still open today, as one line (private routines are left out: a brief is spoken). Null when none. */
    fun slotsLine(slots: List<RoutineSchedule.Slot>, describe: (Long) -> String): String? {
        val open = openNormalSlots(slots)
        if (open.isEmpty()) return null
        return "Today's routines: " + open.take(5).joinToString("; ") { s -> s.title + (s.endMs?.let { " by ${describe(it)}" } ?: "") + if (s.essential) " (essential)" else "" } + if (open.size > 5) " and ${open.size - 5} more" else ""
    }

    private fun openNormalSlots(slots: List<RoutineSchedule.Slot>): List<RoutineSchedule.Slot> =
        slots.filter { it.open && it.visibility == "normal" }.sortedWith(compareByDescending<RoutineSchedule.Slot> { it.essential }.thenBy { it.endMs ?: Long.MAX_VALUE }.thenBy { it.title })

    /**
     * 42/1.2 Picks top 1–3 active normal-visibility candidate tasks/projects from [catalogue] for an unplanned morning, preferring `today`, `week`, higher criticality/essentiality, and nearer due dates.
     */
    fun candidates(catalogue: List<CatalogueEntry>, excludingIds: Set<String> = emptySet(), limit: Int = 3): List<CatalogueEntry> =
        catalogue.asSequence()
            .filter { !it.archived && it.visibility == "normal" && it.id !in excludingIds }
            .filter { it.status == null || it.status == "active" }
            .filter { it.horizon != "future" }
            .filter { it.kinds.none { k -> k in CANDIDATE_EXCLUDED_KINDS } && ("Task" in it.kinds || "Project" in it.kinds || it.kinds.isEmpty()) }
            .sortedWith(
                compareByDescending<CatalogueEntry> { it.horizon == "today" }
                    .thenByDescending { it.horizon == "week" }
                    .thenByDescending { it.criticality }
                    .thenByDescending { it.essential }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenByDescending { "Project" in it.kinds }
                    .thenBy { it.title.lowercase() },
            )
            .take(limit)
            .toList()

    /**
     * 42/1.2 Matches WOOP [hurdles] onto open normal-visibility routines, [passed] deadline, and [urgent] items via [WorkingSet.Hurdle.matches]. Returns null when none match.
     */
    fun hurdlesLine(
        slots: List<RoutineSchedule.Slot>,
        passed: WorkingSet.Deadline?,
        hurdles: List<WorkingSet.Hurdle>,
        urgent: List<SpeakPolicy.Candidate> = emptyList(),
    ): String? {
        val visible = hurdles.filter { it.visibility == "normal" }
        if (visible.isEmpty()) return null
        val targets = buildList {
            openNormalSlots(slots).forEach { add(it.routineId to it.title) }
            passed?.takeIf { it.visibility == "normal" }?.let { add(it.id to it.title) }
            urgent.forEach { add(it.id to it.title) }
        }
        val notes = ArrayList<String>()
        val seen = HashSet<String>()
        for ((id, title) in targets) {
            val h = visible.firstOrNull { it.matches(id, title) } ?: continue
            val key = "${h.id ?: h.title}|$title"
            if (!seen.add(key)) continue
            val way = h.ways.firstOrNull()?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
            notes += "Watch out for ${h.title} blocking $title$way"
            if (notes.size >= 3) break
        }
        return if (notes.isEmpty()) null else notes.joinToString(". ") + "."
    }

    /** The one question about a hard deadline that passed with no answer. */
    fun passedLine(d: WorkingSet.Deadline, describe: (Long) -> String): String =
        "A hard deadline passed and you never heard how it went: \"${d.title}\" (id ${d.id}), it was due ${d.dueMs?.let(describe) ?: "earlier"}. Ask once whether it got done; this is the only time it is asked."

    /**
     * 42/1.2 What a morning brief adds to a wake's situation, in plain words: the day's routines (plus matching WOOP hurdles/ways), the deadline that passed, what was kept for the digest, or — when today has no
     * pre-scheduled items — an unplanned-morning prompt picking 1–3 candidates from [candidates] or offering to plan the day. Never returns null.
     */
    fun describe(
        slots: List<RoutineSchedule.Slot>,
        passed: WorkingSet.Deadline?,
        digest: List<Digest.Item>,
        describe: (Long) -> String,
        maxItems: Int,
        hurdles: List<WorkingSet.Hurdle> = emptyList(),
        candidates: List<CatalogueEntry> = emptyList(),
    ): String {
        val tail = Digest.line(digest, nameThem = digest.size <= 3)?.let { "Kept aside, not urgent: $it. Say it in one sentence and that Now shows them." }
        val parts = listOfNotNull(
            slotsLine(slots, describe),
            hurdlesLine(slots, passed, hurdles),
            passed?.let { passedLine(it, describe) },
            tail,
        ).toMutableList()
        if (parts.isEmpty()) {
            parts += if (candidates.isNotEmpty()) {
                val picks = candidates.take(3).joinToString("; ") { "\"${it.title}\"" }
                "Nothing is scheduled for today yet. Top candidates from your week and active projects: $picks. Offer to pick 1–3 focus items for today or plan the day together (or in Gemini)."
            } else {
                "Nothing is scheduled for today yet. Ask warmly what 1–3 things matter most today, and offer to plan the day together or in Gemini."
            }
        }
        return "This is the morning brief: one short talk of at most $maxItems things, the most urgent first. " + parts.joinToString(" ")
    }

    /**
     * 42/1.2 Deterministic phone-side Morning Check-in copy used when offline, at LLM 429 quota, or for quiet fallback notifications. Never blank.
     */
    fun fallbackText(
        slots: List<RoutineSchedule.Slot>,
        passed: WorkingSet.Deadline?,
        urgent: List<SpeakPolicy.Candidate> = emptyList(),
        digest: List<Digest.Item> = emptyList(),
        describe: (Long) -> String = { it.toString() },
        hurdles: List<WorkingSet.Hurdle> = emptyList(),
        candidates: List<CatalogueEntry> = emptyList(),
    ): String {
        val parts = ArrayList<String>()
        passed?.takeIf { it.visibility == "normal" }?.let {
            parts += "\"${it.title}\" was due ${it.dueMs?.let(describe) ?: "earlier"} — did it get done?"
        }
        if (urgent.isNotEmpty()) {
            parts += "Urgent today: ${urgent.take(3).joinToString(", ") { it.title }}."
        }
        val open = openNormalSlots(slots)
        if (open.isNotEmpty()) {
            parts += "Today's routines: ${open.take(3).joinToString(", ") { s -> s.title + (s.endMs?.let { " by ${describe(it)}" } ?: "") }}."
        }
        hurdlesLine(slots, passed, hurdles, urgent)?.let { parts += it }
        if (digest.isNotEmpty()) {
            parts += "${Digest.title(digest.size)} on Today."
        }
        if (parts.isEmpty()) {
            return if (candidates.isNotEmpty()) {
                val picks = candidates.take(3).joinToString(", ") { "\"${it.title}\"" }
                "Good morning. Today is open — want to pick 1–3 focus items like $picks, or plan your day?"
            } else {
                "Good morning. Nothing is scheduled for today yet — what 1–3 things would make today a win?"
            }
        }
        return parts.joinToString(" ")
    }
}

/**
 * 42/3.3 End-of-band check-in for [LivingDay.TimeBand.MORNING] and [LivingDay.TimeBand.AFTERNOON]:
 * collapses open essential routines and unclosed `today` focus picks for the band into one gentle batch check-in
 * in the last [LEAD_MIN] minutes of that band, and stays silent when everything is closed.
 */
object BandEnd {
    const val LEAD_MIN = 30

    data class CheckIn(
        val band: LivingDay.TimeBand,
        val windowEndMs: Long,
        val openEssentials: List<RoutineSchedule.Slot>,
        val openFocusPicks: List<WorkingSet.Deadline>,
    )

    private fun isCheckedBand(band: LivingDay.TimeBand): Boolean =
        band == LivingDay.TimeBand.MORNING || band == LivingDay.TimeBand.AFTERNOON

    private fun slotMatchesBand(slot: RoutineSchedule.Slot, band: LivingDay.BandWindow, startOfDayMs: Long): Boolean {
        if (!slot.open || !slot.essential || slot.visibility != "normal") return false
        val endMin = slot.endMs?.let { ((it - startOfDayMs) / 60_000L).toInt() }
        val startMin = slot.startMs?.let { ((it - startOfDayMs) / 60_000L).toInt() }
        return when {
            endMin != null -> endMin <= band.endMin
            startMin != null -> startMin < band.endMin
            else -> false
        }
    }

    private fun deadlineMatchesBand(d: WorkingSet.Deadline, band: LivingDay.BandWindow): Boolean {
        if (d.visibility != "normal" || d.horizon != "today") return false
        val parsed = LivingDay.TimeBand.parse(d.timeAnchor)
        if (parsed != null) return parsed == band.band
        if (d.timeAnchor.isNullOrBlank()) return band.band == LivingDay.TimeBand.MORNING
        return RoutineSchedule.anchorMinute(d.timeAnchor)?.let { it in band.startMin until band.endMin } == true
    }

    private fun openForBand(
        band: LivingDay.BandWindow,
        slots: List<RoutineSchedule.Slot>,
        deadlines: List<WorkingSet.Deadline>,
        startOfDayMs: Long,
    ): Pair<List<RoutineSchedule.Slot>, List<WorkingSet.Deadline>> {
        val openEssentials = slots.filter { slotMatchesBand(it, band, startOfDayMs) }
        val openFocusPicks = deadlines.filter { deadlineMatchesBand(it, band) }
        return openEssentials to openFocusPicks
    }

    /** Returns a [CheckIn] if [nowMin] is within the last [LEAD_MIN] minutes of Morning or Afternoon with open essentials or focus picks. */
    fun detect(
        bands: List<LivingDay.BandWindow>,
        slots: List<RoutineSchedule.Slot>,
        deadlines: List<WorkingSet.Deadline>,
        startOfDayMs: Long,
        nowMin: Int,
        completedKey: String?,
        day: String,
    ): CheckIn? {
        for (band in bands.filter { isCheckedBand(it.band) }.sortedBy { it.endMin }) {
            if (completedKey == "$day:${band.band.wire}") continue
            if (nowMin !in (band.endMin - LEAD_MIN)..band.endMin) continue
            val (openEssentials, openFocusPicks) = openForBand(band, slots, deadlines, startOfDayMs)
            if (openEssentials.isEmpty() && openFocusPicks.isEmpty()) continue
            return CheckIn(
                band = band.band,
                windowEndMs = startOfDayMs + band.endMin * 60_000L,
                openEssentials = openEssentials,
                openFocusPicks = openFocusPicks,
            )
        }
        return null
    }

    /** Finds the next upcoming Morning/Afternoon band-end check time (`endMin - LEAD_MIN`, clamped to `>= nowMin` inside the active window). */
    fun scheduledAt(
        bands: List<LivingDay.BandWindow>,
        slots: List<RoutineSchedule.Slot>,
        deadlines: List<WorkingSet.Deadline>,
        startOfDayMs: Long,
        nowMin: Int,
        completedKey: String?,
        day: String,
    ): Pair<LivingDay.TimeBand, Long>? {
        for (band in bands.filter { isCheckedBand(it.band) }.sortedBy { it.endMin }) {
            if (completedKey == "$day:${band.band.wire}") continue
            if (nowMin > band.endMin) continue
            val (openEssentials, openFocusPicks) = openForBand(band, slots, deadlines, startOfDayMs)
            if (openEssentials.isEmpty() && openFocusPicks.isEmpty()) continue
            val atMin = maxOf(band.endMin - LEAD_MIN, nowMin)
            return band.band to (startOfDayMs + atMin * 60_000L)
        }
        return null
    }

    /** Model prompt line collapsing all open essentials and focus picks for [check] into one gentle batch check-in. */
    fun promptLine(check: CheckIn, describe: (Long) -> String): String = buildString {
        append("The ").append(check.band.label.lowercase()).append(" band wraps up around ").append(describe(check.windowEndMs)).append(". ")
        val parts = ArrayList<String>()
        if (check.openEssentials.isNotEmpty()) {
            parts += "Open essential routines: ${check.openEssentials.joinToString("; ") { "\"${it.title}\" (id ${it.routineId})" }}"
        }
        if (check.openFocusPicks.isNotEmpty()) {
            parts += "Unclosed focus picks: ${check.openFocusPicks.joinToString("; ") { "\"${it.title}\" (id ${it.id})" }}"
        }
        append(parts.joinToString(". ")).append(". ")
        append("Ask in ONE gentle batch check-in what got done and offer to shift anything unfinished to later today, tomorrow, or the week.")
    }

    /** Deterministic offline/429 copy collapsing all open essentials and focus picks for [check] into one gentle check-in. */
    fun fallbackText(check: CheckIn, describe: (Long) -> String): String {
        val titles = check.openEssentials.map { it.title } + check.openFocusPicks.map { it.title }
        val listed = titles.take(4).joinToString(", ") { "\"$it\"" } + if (titles.size > 4) " (+${titles.size - 4} more)" else ""
        return "Before ${check.band.label.lowercase()} wraps up (${describe(check.windowEndMs)}), quick check-in on $listed — want to mark any done or shift them?"
    }
}
