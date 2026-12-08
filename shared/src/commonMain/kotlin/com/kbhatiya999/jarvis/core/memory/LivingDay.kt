package com.kbhatiya999.jarvis.core.memory

/**
 * 40/6.1 The day worked out backwards from the anchors: the phone is the GTD side, a living calendar and a readiness coach. Pure: nothing is read, written, asked of a model or decided here; the owner's fixed
 * times ([Basics.Anchor], written by the skill: office 10:30, wake 8:30, sleep by 00:30, cooking 20:00 ready by 19:15) and today's other blocks give
 *
 * - the hard times: wake-by (tomorrow's `wake` anchor, else the `ready_by` of its first `start` anchor) and sleep-by (the `sleep` anchor, else wake-by minus the sleep length when one is given);
 * - the prerequisite deadlines: an anchor's prerequisites (what its item `DEPENDS_ON` and the Obstacles that `BLOCK` it, from the catalogue) must be done by its `ready_by`, else by its time;
 * - the free slots left in the day ([free]).
 *
 * [ripple] is the what-if of a delay or a move, today only and local: it says in one sentence what it pushes. It changes nothing and picks no date.
 *
 * All times here are minutes after local midnight of today; a time past 1439 is after midnight (a sleep anchor "00:30" is 1470, tomorrow's wake 08:30 is 1950).
 *
 * Limits, on purpose: an anchor of kind `start`, `fixed` or `meal` has no end in the data, so what follows it is not free time unless the person said when they are usually free ([Input.freeFromMin]); without
 * it the plan says the time after that anchor is not known instead of guessing. A routine slot with a wide window is flexible and never blocks time.
 */
object LivingDay {
    const val DAY_MIN = 1440

    /** A planned step is taken as this long when free time is worked out (the data has no length). */
    const val STEP_BLOCK_MIN = 30

    /** A routine slot with a window of at most this long is a block; a wider one is flexible. */
    const val SLOT_BLOCK_MAX_MIN = 60

    /** 42/2.1 Minimum duration of a resolved approximate time band, strictly wider than [SLOT_BLOCK_MAX_MIN] so band routines stay flexible. */
    const val MIN_BAND_MIN = SLOT_BLOCK_MAX_MIN + 30

    /** A free slot is at least this long. */
    const val MIN_FREE_MIN = 30

    /** A prerequisite that is moved is taken as this long when the what-if asks when it is done. */
    const val PREREQ_WORK_MIN = 30

    enum class BlockKind { APPOINTMENT, SLOT, STEP }

    /** 42/2.1 Canonical approximate time bands of the day. */
    enum class TimeBand(val wire: String, val label: String) {
        MORNING("morning", "Morning"),
        AFTERNOON("afternoon", "Afternoon"),
        EVENING("evening", "Evening"),
        NIGHT("night", "Night");

        companion object {
            fun parse(word: String?): TimeBand? = entries.firstOrNull { it.wire == word?.trim()?.lowercase() }
        }
    }

    /** 42/2.1 Resolved half-open window `[startMin, endMin)` (minutes after local midnight) for a [TimeBand]. */
    data class BandWindow(val band: TimeBand, val startMin: Int, val endMin: Int) {
        val durationMin: Int get() = endMin - startMin
    }

    /** One thing today with a time: [flexible] ones are only shown, they do not take time from the free slots. */
    data class Block(val id: String?, val title: String, val startMin: Int, val endMin: Int, val kind: BlockKind, val flexible: Boolean = false, val prepLeadMin: Int? = null)

    /** What an item needs first and what is in its way, by title (from the catalogue's `needs` and `blocked_by`). */
    data class Needs(val needs: List<String> = emptyList(), val blockedBy: List<String> = emptyList()) {
        val names: List<String> get() = needs + blockedBy
        val isEmpty get() = needs.isEmpty() && blockedBy.isEmpty()
    }

    /**
     * Everything the day is made of. [anchors] are the working set's (all days: [isoDay] and the next day pick the ones that apply); [nowMin] is the clock; [sleepHours] the person's sleep length when given;
     * [freeFromMin] when they are usually free after the day's open-ended anchor; [needsOf] gives what an item needs (id when the anchor or block has one, else its label).
     */
    data class Input(
        val anchors: List<Basics.Anchor>, val isoDay: Int, val blocks: List<Block>, val nowMin: Int,
        val sleepHours: Int? = null, val freeFromMin: Int? = null, val needsOf: (id: String?, label: String) -> Needs = { _, _ -> Needs() },
    )

    /** A point of the timeline: [kind] is the anchor's kind or `wake-by` / `sleep-by`. */
    data class Mark(val atMin: Int, val label: String, val kind: String)

    /** What must be done by [byMin] for [ownerLabel] (at [atMin]): [names] are its prerequisites and blockers, empty when only a ready-by time is known. */
    data class Need(val ownerLabel: String, val atMin: Int, val byMin: Int, val names: List<String>, val blocked: List<String> = emptyList())

    data class Free(val fromMin: Int, val toMin: Int)

    data class Plan(
        /** The anchors still ahead today, in order (past ones are left out), with the hard times of the night after. */
        val marks: List<Mark>, val wakeByMin: Int?, val sleepByMin: Int?, val sleepMinutes: Int?, val needs: List<Need>, val free: List<Free>, val freeNote: String?,
        /** The anchors of today, wake and sleep too, as the what-if needs them. */
        val anchors: List<Mark>,
    ) {
        val hasAnchors get() = anchors.isNotEmpty() || wakeByMin != null || sleepByMin != null

        /** The next prerequisite still to do (its time not past), or null. */
        fun nextNeed(nowMin: Int): Need? = needs.filter { it.byMin >= nowMin }.minByOrNull { it.byMin }
    }

    private fun hasWord(label: String, w: String) = label.contains(w, ignoreCase = true)

    /** The minutes of an anchor on the day it belongs to: a `sleep` anchor before the day's wake (or before noon with none) is after midnight. */
    private fun place(a: Basics.Anchor, wakeMin: Int?): Int = if (a.kind == "sleep" && a.atMin < (wakeMin ?: (12 * 60))) a.atMin + DAY_MIN else a.atMin

    private fun label(a: Basics.Anchor) = a.label.ifBlank { a.kind }

    private data class DayFrame(
        val today: List<Basics.Anchor>,
        val wakeToday: Int?,
        val placed: List<Pair<Basics.Anchor, Int>>,
        val wakeBy: Int?,
        val explicitSleep: Int?,
        val sleepBy: Int?,
    )

    private fun frame(anchors: List<Basics.Anchor>, isoDay: Int, sleepHours: Int?): DayFrame {
        val today = anchors.filter { it.on(isoDay) }
        val nextIso = if (isoDay == 7) 1 else isoDay + 1
        val tomorrow = anchors.filter { it.on(nextIso) }
        val wakeToday = today.filter { it.kind == "wake" }.minOfOrNull { it.atMin }
        val placed = today.map { it to place(it, wakeToday) }.sortedBy { it.second }
        val nextWake = tomorrow.filter { it.kind == "wake" }.minOfOrNull { it.atMin } ?: tomorrow.filter { it.kind == "start" }.sortedBy { it.atMin }.firstOrNull()?.readyByMin
        val wakeBy = nextWake?.plus(DAY_MIN)
        val explicitSleep = placed.filter { it.first.kind == "sleep" }.map { it.second }.maxOrNull()
        val derivedSleep = if (wakeBy != null && sleepHours != null && sleepHours > 0) wakeBy - sleepHours * 60 else null
        return DayFrame(today, wakeToday, placed, wakeBy, explicitSleep, explicitSleep ?: derivedSleep)
    }

    /**
     * 42/2.1 Resolves the 4 approximate time bands (`morning`, `afternoon`, `evening`, `night`) from today's anchors, [sleepHours], and [freeFromHour].
     * Every returned window is guaranteed wider than [SLOT_BLOCK_MAX_MIN] (`>= MIN_BAND_MIN`) so band-placed items stay flexible and do not consume free slots.
     */
    fun bands(
        anchors: List<Basics.Anchor>,
        isoDay: Int,
        sleepHours: Int? = null,
        freeFromHour: Int? = null,
    ): List<BandWindow> {
        val f = frame(anchors, isoDay, sleepHours?.takeIf { it > 0 })
        val lunchMin = f.today
            .filter { it.kind == "meal" && (hasWord(it.label, "lunch") || it.atMin in (11 * 60)..(15 * 60)) }
            .minByOrNull { it.atMin }?.atMin
        val rawMorningEnd = lunchMin ?: (12 * 60 + 30)
        val morningStart = minOf(maxOf(f.wakeToday ?: (7 * 60), 6 * 60), rawMorningEnd - MIN_BAND_MIN).coerceAtLeast(6 * 60)
        val morningEnd = maxOf(rawMorningEnd, morningStart + MIN_BAND_MIN)

        val workEndAnchorMin = f.today.firstOrNull {
            (hasWord(it.label, "office") || hasWord(it.label, "work")) &&
                (hasWord(it.label, "end") || hasWord(it.label, "off") || hasWord(it.label, "leave")) &&
                it.atMin in (15 * 60)..(21 * 60)
        }?.atMin
        val rawAfternoonEnd = workEndAnchorMin
            ?: freeFromHour?.takeIf { it in 16..20 }?.let { it * 60 }
            ?: (17 * 60 + 30)
        val afternoonStart = morningEnd
        val afternoonEnd = maxOf(rawAfternoonEnd, afternoonStart + MIN_BAND_MIN)

        val nightEndTarget = f.sleepBy ?: (23 * 60)
        val rawEveningEnd = f.sleepBy?.let { minOf(it - 60, 22 * 60) } ?: (21 * 60 + 30)
        val eveningStart = afternoonEnd
        val eveningEnd = maxOf(eveningStart + MIN_BAND_MIN, minOf(rawEveningEnd, nightEndTarget - MIN_BAND_MIN))
        val nightStart = eveningEnd
        val nightEnd = maxOf(nightEndTarget, nightStart + MIN_BAND_MIN)

        return listOf(
            BandWindow(TimeBand.MORNING, morningStart, morningEnd),
            BandWindow(TimeBand.AFTERNOON, afternoonStart, afternoonEnd),
            BandWindow(TimeBand.EVENING, eveningStart, eveningEnd),
            BandWindow(TimeBand.NIGHT, nightStart, nightEnd),
        )
    }

    /** 42/2.1 Resolves a single [TimeBand] window for [isoDay]. */
    fun band(
        band: TimeBand,
        anchors: List<Basics.Anchor>,
        isoDay: Int,
        sleepHours: Int? = null,
        freeFromHour: Int? = null,
    ): BandWindow = bands(anchors, isoDay, sleepHours, freeFromHour).first { it.band == band }

    /** 42/2.1 Returns the [TimeBand] containing [minute], or null if outside all resolved bands. */
    fun bandForMinute(minute: Int, windows: List<BandWindow>): TimeBand? =
        windows.firstOrNull { minute in it.startMin until it.endMin }?.band

    /** The plan of today for [i]. */
    fun build(i: Input): Plan {
        val f = frame(i.anchors, i.isoDay, i.sleepHours)
        val wakeToday = f.wakeToday
        val placed = f.placed
        val wakeBy = f.wakeBy
        val explicitSleep = f.explicitSleep
        val sleepBy = f.sleepBy
        val anchors = placed.map { (a, m) -> Mark(m, label(a), a.kind) }
        val marks = buildList {
            placed.filter { it.second >= i.nowMin && it.first.kind != "sleep" }.forEach { (a, m) -> add(Mark(m, label(a), a.kind)) }
            sleepBy?.let { add(Mark(it, if (explicitSleep != null) "Sleep by" else "Sleep by (${i.sleepHours} hours before waking)", "sleep-by")) }
            wakeBy?.let { add(Mark(it, "Wake by", "wake-by")) }
        }.sortedBy { it.atMin }
        // prerequisites: an anchor's (ready-by, else its own time), and the items with a time that need something first
        val needs = ArrayList<Need>()
        placed.filter { it.first.kind != "wake" && it.first.kind != "sleep" }.forEach { (a, m) ->
            val n = i.needsOf(null, label(a))
            val by = a.readyByMin?.takeIf { it < a.atMin } ?: m
            if (a.readyByMin != null || !n.isEmpty) needs += Need(label(a), m, by, n.needs, n.blockedBy)
        }
        i.blocks.forEach { b ->
            val n = i.needsOf(b.id, b.title)
            if (!n.isEmpty) needs += Need(b.title, b.startMin, b.startMin, n.needs, n.blockedBy)
        }
        val sortedNeeds = needs.sortedWith(compareBy({ it.byMin }, { it.ownerLabel }))
        val (free, note) = free(i, placed, sleepBy, wakeToday)
        return Plan(marks, wakeBy, sleepBy, if (wakeBy != null && sleepBy != null) wakeBy - sleepBy else null, sortedNeeds, free, note, anchors)
    }

    /** The free slots left today and, when time had to be left out because it is not known, why (the note is only said when no slot is found). */
    private fun free(i: Input, placed: List<Pair<Basics.Anchor, Int>>, sleepBy: Int?, wakeToday: Int?): Pair<List<Free>, String?> {
        val end = sleepBy ?: DAY_MIN
        val freeFrom = i.freeFromMin
        val out = ArrayList<Free>()
        var cursor = maxOf(i.nowMin, wakeToday ?: 0)
        for ((a, m) in placed.filter { it.first.kind == "start" || it.first.kind == "fixed" || it.first.kind == "meal" }) {
            if (m > i.nowMin) {
                val wall = a.readyByMin?.takeIf { it < a.atMin } ?: m
                if (wall > cursor) out += stretch(cursor, wall, i.blocks)
            }
            // what follows an open-ended anchor is free only when the person said when they are usually free, and that is after it starts
            if (freeFrom != null && freeFrom >= m) cursor = maxOf(cursor, freeFrom)
            else return out.filter { it.toMin - it.fromMin >= MIN_FREE_MIN }.let { it to if (it.isEmpty()) "Free time after ${label(a)} is not known." else null }
        }
        if (end > cursor) out += stretch(cursor, end, i.blocks)
        return out.filter { it.toMin - it.fromMin >= MIN_FREE_MIN } to null
    }

    /** [from] to [to] minus the blocks that take time. */
    private fun stretch(from: Int, to: Int, blocks: List<Block>): List<Free> {
        var pieces = listOf(Free(from, to))
        blocks.filter { !it.flexible }.sortedBy { it.startMin }.forEach { b ->
            pieces = pieces.flatMap { p ->
                if (b.endMin <= p.fromMin || b.startMin >= p.toMin) listOf(p)
                else listOfNotNull(Free(p.fromMin, b.startMin).takeIf { b.startMin > p.fromMin }, Free(b.endMin, p.toMin).takeIf { b.endMin < p.toMin })
            }
        }
        return pieces
    }

    // ---- words

    /** "08:30", "00:30" for a time of the day (after midnight too). */
    fun hhmm(min: Int): String = (min.mod(DAY_MIN)).let { "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}" } // pure Kotlin: String.format is JVM-only and broke the iOS targets

    private fun joinNames(names: List<String>): String = when (names.size) { 0 -> ""; 1 -> names[0]; else -> names.dropLast(1).joinToString(", ") + " and " + names.last() }

    /** The next prerequisite in one plain line: "Next to do: dishes and cloths by 19:15, for Cooking at 20:00." */
    fun nextNeedLine(n: Need): String =
        (if (n.names.isNotEmpty()) "Next to do: ${joinNames(n.names)} by ${hhmm(n.byMin)}, for ${n.ownerLabel} at ${hhmm(n.atMin)}." else "Next to do: be ready by ${hhmm(n.byMin)} for ${n.ownerLabel} at ${hhmm(n.atMin)}.") +
            if (n.blocked.isNotEmpty()) " In the way: ${joinNames(n.blocked)}." else ""

    fun freeLine(f: Free) = "${hhmm(f.fromMin)}–${hhmm(f.toMin)}"

    // ---- the what-if

    /** What is asked: [what] is an item's words; the item runs [lateBy] minutes late, or is moved to [toMin] (24-hour minutes after midnight). */
    data class Change(val what: String, val lateBy: Int? = null, val toMin: Int? = null)

    private fun matches(title: String, what: String): Boolean {
        val a = title.trim().lowercase(); val b = what.trim().lowercase()
        return a.length >= 3 && b.length >= 3 && (a.contains(b) || b.contains(a))
    }

    private fun ownerWords(n: Need) = "${n.ownerLabel} at ${hhmm(n.atMin)}"

    /**
     * One plain sentence for [c] against [plan] and [input]: what it pushes, today only. A block (an appointment, a slot, a step) that ends later is checked against the prerequisite deadlines it now misses,
     * what it overlaps, and the night; a prerequisite that is done later pushes its anchor by the same time. Null when the item is not on today's day. Nothing is changed and no date is chosen.
     */
    fun ripple(plan: Plan, input: Input, c: Change): String? {
        if (c.lateBy == null && c.toMin == null) return null
        val block = input.blocks.firstOrNull { matches(it.title, c.what) }
        val need = plan.needs.firstOrNull { n -> matches(n.ownerLabel, c.what) || n.names.any { matches(it, c.what) } }
        val finish: Int; val from: Int; val head: String; val missing: List<Need>
        when {
            block != null -> {
                val len = maxOf(block.endMin - block.startMin, 15)
                val newEnd = c.toMin?.let { it + len } ?: (block.endMin + c.lateBy!!)
                if (newEnd <= block.endMin) return "Moving ${block.title} earlier pushes nothing later."
                finish = newEnd; from = block.endMin
                head = if (c.toMin != null) "If ${block.title} moves to ${hhmm(c.toMin)}, it ends about ${hhmm(newEnd)}" else "If ${block.title} runs to ${hhmm(newEnd)}"
                missing = plan.needs.filter { it.byMin >= from && it.byMin < finish && !matches(it.ownerLabel, block.title) }
            }
            need != null -> {
                val named = need.names.firstOrNull { matches(it, c.what) } ?: need.ownerLabel
                val done = c.toMin?.let { it + PREREQ_WORK_MIN } ?: (need.byMin + c.lateBy!!)
                finish = done; from = need.byMin
                head = if (c.toMin != null) "If $named starts at ${hhmm(c.toMin)}, it is done about ${hhmm(done)}" else "If $named is done ${c.lateBy} minutes late, at ${hhmm(done)}"
                missing = if (done > need.byMin) listOf(need) else emptyList()
            }
            else -> return null
        }
        if (missing.isEmpty()) return "$head: nothing else today is pushed" + (plan.sleepByMin?.let { "; sleep by ${hhmm(it)} still holds" } ?: "") + "."
        val parts = missing.map { n ->
            val slip = finish - n.byMin
            val what = if (n.names.isNotEmpty()) "${joinNames(n.names)} ${if (n.names.size == 1) "is" else "are"} not done by ${hhmm(n.byMin)}, so " else "being ready by ${hhmm(n.byMin)} is missed, so "
            what + "${ownerWords(n)} starts about $slip min late"
        }
        val overlaps = input.blocks.filter { b -> b.startMin in from until finish && b !== block && !b.flexible }
            .map { "it overlaps ${it.title} at ${hhmm(it.startMin)}" }
        val lastStart = missing.maxOf { it.atMin + (finish - it.byMin) }
        val sleep = plan.sleepByMin?.let { s -> if (lastStart > s) "sleep by ${hhmm(s)} slips by ${lastStart - s} min" else "sleep by ${hhmm(s)} still holds" }
        return "$head: " + (parts + overlaps).joinToString("; ") + (sleep?.let { "; $it" } ?: "") + "."
    }

    /** The answer to a spoken or typed what-if: the sentence, or a plain "I do not see X today". The tool of the edit lane calls this. */
    fun answer(plan: Plan, input: Input, c: Change): String =
        if (!plan.hasAnchors && input.blocks.isEmpty()) NO_ANCHORS
        else if (c.lateBy == null && c.toMin == null) "Say how late it runs, or when it would start."
        else ripple(plan, input, c) ?: "I do not see ${c.what.trim().ifEmpty { "that" }} on today's day, so I cannot say what it pushes."

    const val NO_ANCHORS = "Tell Jarvis your fixed times (office, sleep, cooking) and they will show here after Hand over."
}
