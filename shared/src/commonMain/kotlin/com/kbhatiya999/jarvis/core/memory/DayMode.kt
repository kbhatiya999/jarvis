package com.kbhatiya999.jarvis.core.memory

/**
 * Small Win #9: Active Day Mode (`Office` / `WFH` / `Weekend`), automatically suppressing
 * office-commute routines on WFH days and both commute + office-work routines on weekends. Pure KMP.
 */
enum class DayMode(val id: String, val label: String) {
    OFFICE("office", "Office"),
    WFH("wfh", "WFH"),
    WEEKEND("weekend", "Weekend"),
    ;

    companion object {
        private val COMMUTE_KEYWORDS = listOf(
            "office cab",
            "morning cab",
            "evening cab",
            "cab before",
            "leave home",
            "leave for office",
            "reach office",
            "commute",
            "office shuttle",
            "travel to office",
        )

        private val OFFICE_WORK_KEYWORDS = listOf(
            "office work",
            "start office",
            "end office",
            "start/end office",
        )

        fun parse(raw: String?): DayMode? {
            val s = raw?.trim()?.lowercase()?.trimEnd('.', '!') ?: return null
            if (s.isEmpty()) return null
            return when {
                s in setOf("office", "in office", "office day", "work from office", "workday") -> OFFICE
                s in setOf("wfh", "home", "work from home", "working from home", "remote", "wfh day") -> WFH
                s in setOf("weekend", "day off", "off", "holiday") -> WEEKEND
                "work from home" in s || "working from home" in s || s.startsWith("wfh") -> WFH
                "office day" in s || "going to office" in s -> OFFICE
                "weekend" in s -> WEEKEND
                else -> null
            }
        }

        fun defaultForIsoDow(isoDow: Int): DayMode =
            if (isoDow in 6..7) WEEKEND else OFFICE

        fun isCommuteRoutine(title: String): Boolean {
            val low = title.trim().lowercase()
            if (low.isEmpty()) return false
            return COMMUTE_KEYWORDS.any { it in low }
        }

        fun isOfficeWorkRoutine(title: String): Boolean {
            val low = title.trim().lowercase()
            if (low.isEmpty()) return false
            return OFFICE_WORK_KEYWORDS.any { it in low }
        }

        fun shouldSuppress(title: String, mode: DayMode): Boolean = when (mode) {
            OFFICE -> false
            WFH -> isCommuteRoutine(title)
            WEEKEND -> isCommuteRoutine(title) || isOfficeWorkRoutine(title)
        }
    }
}
