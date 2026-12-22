package com.kbhatiya999.jarvis.domain

/**
 * 129/1.1 Pure domain decision for the single "Needs you" list by the orb on the coach home screen.
 * Reuses existing signals (permissions, setup gate / expired setup steps, queue waiting count,
 * questions waiting for an answer, and model rate-limit state) and returns actionable items in
 * priority order with zero dependencies on Android, Compose, storage, or HTTP.
 */
object NeedsYou {
    enum class Kind {
        PERMISSION_OFF,
        MODEL_LIMIT,
        QUESTION_WAITING,
        HANDOVER_WAITING,
        SETUP_UNFINISHED,
    }

    /** A missing permission or unfinished setup step mapped from existing gate/auth signals. */
    data class StepRef(
        val key: String,
        val title: String,
        val why: String,
        val actionLabel: String,
        val route: String? = null,
    )

    data class Signals(
        val permissionsOff: List<StepRef> = emptyList(),
        val setupUnfinished: List<StepRef> = emptyList(),
        val queueWaitingCount: Int = 0,
        val needsAskingCount: Int = 0,
        val modelLimitReached: Boolean = false,
    )

    data class Item(
        val kind: Kind,
        val key: String,
        val title: String,
        val detail: String,
        val actionLabel: String,
        val route: String? = null,
    )

    /**
     * Builds the ordered "Needs you" list:
     * 1. First missing permission (one step at a time)
     * 2. Model limit reached
     * 3. Question(s) waiting for an answer
     * 4. Text waiting to be pasted / handed over
     * 5. First unfinished setup step (one step at a time)
     */
    fun decide(signals: Signals): List<Item> = buildList {
        signals.permissionsOff.firstOrNull()?.let { p ->
            add(
                Item(
                    kind = Kind.PERMISSION_OFF,
                    key = p.key,
                    title = p.title,
                    detail = p.why,
                    actionLabel = p.actionLabel,
                    route = p.route,
                ),
            )
        }
        if (signals.modelLimitReached) {
            add(
                Item(
                    kind = Kind.MODEL_LIMIT,
                    key = "model_limit",
                    title = "Model limit reached",
                    detail = "A free limit is active; check keys or wait for reset.",
                    actionLabel = "Models",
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
                ),
            )
        }
    }
}
