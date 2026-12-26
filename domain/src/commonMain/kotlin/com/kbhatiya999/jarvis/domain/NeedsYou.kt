package com.kbhatiya999.jarvis.domain

/**
 * 129/1.1 + W65 (Agreed 2026-12-25) + 145/40.124 Pure domain decision for the single "Needs you" card on the coach home screen.
 * Priority order:
 * 1. Reminders ahead (or undated asks needing a time) — soonest first, none vanish
 * 2. Unanswered typed reminders ("Still to do", 145/40.124) — here when recent (within 7 days); last when only older ones exist
 * 3. Save unconfirmed (W59 "Can't tell" / "Not saved")
 * 4. Reminders past their time / did not ring — soonest first, none vanish
 * 5. First missing permission (one step at a time)
 * 6. Model limit reached
 * 7. Question(s) waiting for an answer
 * 8. Text waiting to be pasted / handed over
 * 9. Memory signed out / not set up
 * 10. First unfinished setup step (one step at a time)
 */
object NeedsYou {
    enum class Kind {
        REMINDER_AHEAD,
        STILL_TO_DO,
        SAVE_UNCONFIRMED,
        REMINDER_PASSED,
        CANT_ALERT,
        PERMISSION_OFF,
        MODEL_LIMIT,
        QUESTION_WAITING,
        HANDOVER_WAITING,
        MEMORY_SIGNED_OUT,
        SETUP_UNFINISHED,
    }

    /** A missing permission, reminder ask, verdict state, or unfinished setup step. */
    data class StepRef(
        val key: String,
        val title: String,
        val why: String,
        val actionLabel: String,
        val route: String? = null,
        val secondaryActions: List<String> = emptyList(),
        val canNotNow: Boolean = false,
        val extraNote: String? = null,
    )

    data class Signals(
        val permissionsOff: List<StepRef> = emptyList(),
        val setupUnfinished: List<StepRef> = emptyList(),
        val queueWaitingCount: Int = 0,
        val needsAskingCount: Int = 0,
        val modelLimitReached: Boolean = false,
        val remindersAhead: List<StepRef> = emptyList(),
        val stillToDo: StepRef? = null,
        val stillToDoRecent: Boolean = true,
        val saveUnconfirmed: StepRef? = null,
        val remindersPassed: List<StepRef> = emptyList(),
        val cantAlert: List<StepRef> = emptyList(),
        val memoryNotice: StepRef? = null,
    )

    data class Item(
        val kind: Kind,
        val key: String,
        val title: String,
        val detail: String,
        val actionLabel: String,
        val route: String? = null,
        val secondaryActions: List<String> = emptyList(),
        val canNotNow: Boolean = false,
        val extraNote: String? = null,
    )

    /** W72 agreed: Plain label for the collapsed count on the Needs you card. */
    fun moreLabel(remaining: Int): String = when {
        remaining <= 0 -> ""
        remaining == 1 -> "1 other thing needs you"
        else -> "$remaining other things need you"
    }

    /**
     * Builds the ordered "Needs you" list with zero dependencies on Android, Compose, storage, or HTTP.
     */
    fun decide(signals: Signals): List<Item> = buildList {
        signals.remindersAhead.forEach { r ->
            add(
                Item(
                    kind = Kind.REMINDER_AHEAD,
                    key = r.key,
                    title = r.title,
                    detail = r.why,
                    actionLabel = r.actionLabel,
                    route = r.route,
                    secondaryActions = r.secondaryActions,
                    canNotNow = r.canNotNow,
                    extraNote = r.extraNote,
                ),
            )
        }
        fun addStillToDo(s: StepRef) {
            add(
                Item(
                    kind = Kind.STILL_TO_DO,
                    key = s.key,
                    title = s.title,
                    detail = s.why,
                    actionLabel = s.actionLabel,
                    route = s.route,
                    secondaryActions = s.secondaryActions,
                    canNotNow = false, // 145/40.124 Never hidden without a tap.
                    extraNote = s.extraNote,
                ),
            )
        }
        if (signals.stillToDoRecent) {
            signals.stillToDo?.let(::addStillToDo)
        }
        signals.saveUnconfirmed?.let { s ->
            add(
                Item(
                    kind = Kind.SAVE_UNCONFIRMED,
                    key = s.key,
                    title = s.title,
                    detail = s.why,
                    actionLabel = s.actionLabel,
                    route = s.route,
                    secondaryActions = s.secondaryActions,
                    canNotNow = s.canNotNow,
                    extraNote = s.extraNote,
                ),
            )
        }
        signals.remindersPassed.forEach { r ->
            add(
                Item(
                    kind = Kind.REMINDER_PASSED,
                    key = r.key,
                    title = r.title,
                    detail = r.why,
                    actionLabel = r.actionLabel,
                    route = r.route,
                    secondaryActions = r.secondaryActions,
                    canNotNow = false, // W65 Agreed: "Not now" never hides a reminder past its time.
                    extraNote = r.extraNote,
                ),
            )
        }
        signals.cantAlert.forEach { c ->
            add(
                Item(
                    kind = Kind.CANT_ALERT,
                    key = c.key,
                    title = c.title,
                    detail = c.why,
                    actionLabel = c.actionLabel,
                    route = c.route,
                    canNotNow = c.canNotNow,
                    extraNote = c.extraNote,
                ),
            )
        }
        signals.permissionsOff.firstOrNull()?.let { p ->
            add(
                Item(
                    kind = Kind.PERMISSION_OFF,
                    key = p.key,
                    title = p.title,
                    detail = p.why,
                    actionLabel = p.actionLabel,
                    route = p.route,
                    canNotNow = p.canNotNow,
                ),
            )
        }
        if (signals.modelLimitReached) {
            add(
                Item(
                    kind = Kind.MODEL_LIMIT,
                    key = "model_limit",
                    title = "Free limit reached",
                    detail = "Wait a bit, or check your key in API keys.",
                    actionLabel = "API keys",
                    canNotNow = true,
                ),
            )
        }
        if (signals.needsAskingCount > 0) {
            val n = signals.needsAskingCount
            add(
                Item(
                    kind = Kind.QUESTION_WAITING,
                    key = "question_waiting",
                    title = if (n == 1) "1 question waiting" else "$n questions waiting",
                    detail = "Needs your answer before continuing.",
                    actionLabel = "Answer",
                    canNotNow = true,
                ),
            )
        }
        if (signals.queueWaitingCount > 0) {
            val n = signals.queueWaitingCount
            add(
                Item(
                    kind = Kind.HANDOVER_WAITING,
                    key = "handover_waiting",
                    title = if (n == 1) "1 item to hand over" else "$n items to hand over",
                    detail = "Ready to paste or hand over to Gemini.",
                    actionLabel = "Hand over",
                    canNotNow = true,
                ),
            )
        }
        signals.memoryNotice?.let { m ->
            add(
                Item(
                    kind = Kind.MEMORY_SIGNED_OUT,
                    key = m.key,
                    title = m.title,
                    detail = m.why,
                    actionLabel = m.actionLabel,
                    route = m.route,
                    canNotNow = m.canNotNow,
                ),
            )
        }
        signals.setupUnfinished.firstOrNull()?.let { s ->
            add(
                Item(
                    kind = Kind.SETUP_UNFINISHED,
                    key = s.key,
                    title = s.title,
                    detail = s.why,
                    actionLabel = s.actionLabel,
                    route = s.route,
                    canNotNow = s.canNotNow,
                ),
            )
        }
        if (!signals.stillToDoRecent) {
            signals.stillToDo?.let(::addStillToDo)
        }
    }
}
