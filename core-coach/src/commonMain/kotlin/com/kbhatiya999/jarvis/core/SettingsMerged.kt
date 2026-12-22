package com.kbhatiya999.jarvis.core

/**
 * 110/1.2 The settings that replace several numbers. Each is one plain choice; the numbers it stands for live here and nowhere else, so the code that paces Jarvis reads them from one place. Pure, so it is tested.
 */
object SettingsMerged {
    /**
     * How much Jarvis may start on its own: replaces wait-between-talks, daily-limit, interruption-budget, ask-per-day and ask-per-go. There is no "none" and no "no limit": more than [OFTEN] is not offered.
     * Before this a value of 0 meant no limit; an install that had set none of them is read as [OFTEN] so nothing changes for it, and a new install starts at [RARELY] (D-108, to be confirmed by the owner).
     */
    enum class Pace(val key: String, val label: String, val caption: String, val cooldownSeconds: Int, val dailyCap: Int, val speakBudget: Int, val askPerDay: Int, val askPerGo: Int) {
        RARELY("rarely", "Rarely", "A short check-in now and then. Never more than a few times a day.", 3600, 3, 3, 2, 1),
        SOMETIMES("sometimes", "Sometimes", "A few times a day, spaced out.", 1200, 8, 8, 5, 2),
        OFTEN("often", "Often", "Whenever it helps, within reason.", 300, 20, 20, 10, 3);

        companion object {
            fun of(key: String?): Pace? = entries.firstOrNull { it.key == key }

            /** The level nearest to the old numbers (0 meant no limit, so it is the highest level). */
            fun nearest(dailyCap: Int): Pace = when {
                dailyCap <= 0 -> OFTEN
                dailyCap <= 4 -> RARELY
                dailyCap <= 12 -> SOMETIMES
                else -> OFTEN
            }
        }
    }

    /**
     * Where Jarvis may speak aloud: replaces speak-calls, speak-locked, speak-no-headphones and voice-for. A call always waits until it ends. Notifications only: nothing aloud; Headphones only: aloud
     * only when headphones are on (locked or not); Anywhere: on the speaker too.
     */
    enum class SpeakAloud(val key: String, val label: String, val caption: String, val speaker: Boolean, val whenLocked: Boolean, val aloudAtAll: Boolean) {
        NOTIFICATIONS("notifications", "Notifications only", "Jarvis never speaks aloud; it posts a notification.", false, false, false),
        HEADPHONES("headphones", "Headphones only", "Jarvis speaks aloud only when headphones are on.", false, true, true),
        ANYWHERE("anywhere", "Anywhere", "Jarvis may speak on the phone's speaker, even when it is locked.", true, true, true);

        /** A call always waits until it ends, whatever is chosen. */
        val onCalls: Boolean get() = false

        companion object {
            fun of(key: String?): SpeakAloud? = entries.firstOrNull { it.key == key }

            /** The choice nearest to the old three switches. */
            fun nearest(speaker: Boolean, locked: Boolean): SpeakAloud = when {
                speaker && locked -> ANYWHERE
                !speaker && !locked -> NOTIFICATIONS
                else -> HEADPHONES
            }
        }
    }

    /**
     * "My day": one quiet stretch and one free-from hour replace sleep-hours, free-from, quiet-hours and the evening sort time; the hours Jarvis may ask in are derived from them (awake and free).
     * [quietFrom]/[quietTo] are hours 0..23; the evening wrap is [EVENING_BEFORE_QUIET] hours before the quiet stretch starts.
     */
    const val EVENING_BEFORE_QUIET = 3

    /** Default sleep length used when quiet hours are off, so [com.kbhatiya999.jarvis.core.memory.LivingDay] still derives a sleep time. */
    const val DEFAULT_SLEEP_HOURS = 8

    fun sleepHours(quiet: HourRange): Int = if (quiet.isEmpty) DEFAULT_SLEEP_HOURS else ((quiet.to - quiet.from) + 24) % 24
    fun eveningHour(quiet: HourRange): Int = ((quiet.from - EVENING_BEFORE_QUIET) + 24) % 24

    /** The hours Jarvis may ask in: from the end of the quiet stretch (or [freeFrom] if later in the same day) to its start. */
    fun askRange(quiet: HourRange, freeFrom: Int): HourRange =
        if (quiet.isEmpty) HourRange(freeFrom.coerceIn(0, 22), 23) else HourRange(maxOf(quiet.to, freeFrom.coerceIn(0, 23)), quiet.from)

    /** 129/1.1 Merges overlapping or adjacent hour ranges on the 24-hour clock. */
    fun mergeRanges(ranges: List<HourRange>): List<HourRange> {
        val active = BooleanArray(24)
        for (r in ranges) {
            if (r.isEmpty) continue
            for (h in 0 until 24) {
                if (h in r) active[h] = true
            }
        }
        val firstFree = (0 until 24).firstOrNull { !active[it] }
            ?: return if (active[0]) listOf(HourRange(0, 0)) else emptyList()
        val out = mutableListOf<HourRange>()
        var i = 0
        while (i < 24) {
            val h = (firstFree + i) % 24
            if (active[h]) {
                val start = h
                while (i < 24 && active[(firstFree + i) % 24]) i++
                val end = (firstFree + i) % 24
                out.add(HourRange(start, end))
            } else {
                i++
            }
        }
        return out
    }

    /**
     * 129/1.1 Picks the primary quiet stretch from all [ranges] after merging adjacent/overlapping ones:
     * prefers an overnight stretch (spanning midnight, `from > to`), then the longest stretch.
     * Returns `HourRange(0, 0)` when there are no active quiet hours (or all 24 hours are quiet).
     */
    fun primaryQuiet(ranges: List<HourRange>): HourRange {
        val merged = mergeRanges(ranges).filterNot { it.isEmpty }
        if (merged.isEmpty()) return HourRange(0, 0)
        return merged.maxWithOrNull(
            compareBy<HourRange> { it.from > it.to }
                .thenBy { ((it.to - it.from) + 24) % 24 },
        ) ?: HourRange(0, 0)
    }
}
