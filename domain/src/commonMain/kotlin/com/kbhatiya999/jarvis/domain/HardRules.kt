package com.kbhatiya999.jarvis.domain

/**
 * 123/1.1 Hard GTD/PARA rules, caps, vocabularies, buckets and privacy levels shared between Kotlin code and the Gemini skill text.
 * Pure Kotlin Multiplatform `commonMain`: zero dependencies outside the Kotlin stdlib.
 *
 * The skill text (`core-coach/.../SkillParts.kt`) is hashed and pasted into Gemini, so it is NOT modified here;
 * `HardRulesSkillAgreementTest` checks that the skill text agrees with every value and rule in this object.
 */
object HardRules {
    // ---- PARA & GTD caps and thresholds

    /** PARA suggests at most this many active projects at once. */
    const val ACTIVE_PROJECT_CAP = 8

    /** Default number of push-backs / postponements before neglect triage (`migrate_check`). */
    const val NEGLECT_THRESHOLD = 3

    /** Hours after `next_nudge_at` before a planned step without `window_end` is considered past its window. */
    const val DEFAULT_STEP_WINDOW_HOURS = 2

    /** Days after a hard deadline passes before it is flagged stuck / zombie. */
    const val STUCK_PASSED_DAYS = 7

    /** Unanswered raises threshold before a hard deadline is considered stuck. */
    const val STUCK_RAISES = 3

    /** Maximum criticality considered eligible for the stuck-hard check. */
    const val STUCK_MAX_CRITICALITY = 1

    /** Days an unfiled inbox note sits before `Q_AUDIT` flags it as stale. */
    const val STALE_INBOX_DAYS = 7

    /** Days a Waiting For item without `wake_at` sits unchanged before `Q_AUDIT` flags it stale. */
    const val STALE_WAITING_DAYS = 14

    /** Days without activity before a normal routine is flagged dead by `Q_AUDIT`. */
    const val DEAD_ROUTINE_DAYS = 21

    /** Days without activity before a monthly / >21-day routine is flagged dead by `Q_AUDIT`. */
    const val DEAD_ROUTINE_MONTH_DAYS = 40

    /** Days covered by the `FRESH` query. */
    const val FRESH_DAYS = 3

    /** Planned steps allowed in a single hour before `STEP LOAD` flags it full. */
    const val STEP_LOAD_PER_HOUR = 3

    /** Days a reorg undo remains offered. */
    const val UNDO_WINDOW_DAYS = 30

    /** Maximum times a repeating reminder may repeat. */
    const val MAX_REPEAT_TIMES = 8

    /** Maximum ids per reorg batch / audit bucket. */
    const val REORG_MAX_IDS = 25

    /** Hours before Gemini automatically refreshes the Basics node when a phone is connected. */
    const val GEMINI_BASICS_REFRESH_HOURS = 6

    /** Maximum character length of `Basics.payload` JSON. */
    const val BASICS_MAX_PAYLOAD_CHARS = 8_000

    /** Maximum Captures read/filed per turn. */
    const val MAX_CAPTURES_PER_BATCH = 50

    /** Maximum PhoneChanges read/applied per turn. */
    const val MAX_PHONE_CHANGES_PER_BATCH = 100

    // ---- Stalled project rule

    /** Child labels whose open presence keeps an active Project from being stalled. */
    val STALLED_PROJECT_TASK_KINDS = listOf("Task", "Routine")

    /** Child statuses that count as open for the stalled-project rule. */
    val STALLED_PROJECT_OPEN_STATUSES = listOf("active", "waiting")

    /** Plain user-facing reason shown when a Project is stalled (requirements §7, T31). */
    const val STALLED_REASON = "No next action, waiting, or date"

    /**
     * Pure stalled-project rule (T31 / Settled): an active Project is stalled only when it has
     * no open next action (active/waiting Task or Routine), no waiting-for, and no upcoming calendar entry.
     */
    fun isProjectStalled(
        hasOpenChildTaskOrRoutine: Boolean,
        hasWaitingFor: Boolean = false,
        hasUpcomingCalendarEntry: Boolean = false,
    ): Boolean = !hasOpenChildTaskOrRoutine && !hasWaitingFor && !hasUpcomingCalendarEntry

    // ---- Buckets, contexts & day bands

    /** BuJo / GTD horizon buckets (`Want.horizon`). */
    val HORIZONS = listOf("today", "week", "month", "future")

    /** GTD contexts (`Want.fit`). */
    val GTD_CONTEXTS = listOf("desk", "home", "calls", "errands", "anywhere")

    /** Approximate day bands (`Want.time_anchor`). */
    val TIME_ANCHORS = listOf("morning", "afternoon", "evening", "night")

    // ---- Visibility & privacy handling

    const val VISIBILITY_NORMAL = "normal"
    const val VISIBILITY_PRIVATE = "private"
    const val VISIBILITY_VAULT = "vault"

    /** Every valid `visibility` value, from least to most private. */
    val VISIBILITIES = listOf(VISIBILITY_NORMAL, VISIBILITY_PRIVATE, VISIBILITY_VAULT)

    /** Visibilities read during autonomous looks (day, check-in, review, audit). */
    val AUTONOMOUS_READ_VISIBILITIES = listOf(VISIBILITY_NORMAL, VISIBILITY_PRIVATE)

    /** Visibilities permitted on third-party model providers. */
    val THIRD_PARTY_VISIBILITIES = listOf(VISIBILITY_NORMAL)

    /** Ordering of visibility levels so nothing private ever becomes less private. */
    val VISIBILITY_RANK: Map<String, Int> = mapOf(
        VISIBILITY_NORMAL to 0,
        VISIBILITY_PRIVATE to 1,
        VISIBILITY_VAULT to 2,
    )

    /** Placeholder stored when a secret (password, PIN, OTP, card/account number) is withheld. */
    const val SECRET_REDACTED = "[secret withheld]"

    // ---- Contract vocabularies (shared between the skill writer and the app reader)

    /** `Want.status`. */
    val WANT_STATUSES = listOf("forming", "active", "waiting", "done", "dropped", "declined", "lapsed")

    /** `Want.due_kind`. */
    val DUE_KINDS = listOf("hard", "soft", "none")

    /** `Want.criticality`, 0 to 3. */
    val CRITICALITY = 0..3

    /** `Event.type` the skill writes (plus `journal`). */
    val EVENT_TYPES = listOf("said", "happened", "transition", "done", "partial", "missed", "skipped", "unsure", "observation", "decline", "refiled", "review")

    /** Valid `repeat` values on `:Appointment` and must-confirm day `:Task`. */
    val REPEAT_VALUES = listOf("daily", "weekdays", "weekly", "monthly")

    /** `Note.kind` values. */
    val NOTE_KINDS = listOf("note", "principle", "protocol", "lesson", "dynamic", "price", "checklist")

    /** Result events that close a routine day slot (`partial` and `unsure` leave it open). */
    val CLOSING_RESULTS = setOf("done", "skipped", "missed")

    /** Nudge action kinds (`Want.nudge_action` / `Event.action`). */
    val MOVE_ACTIONS = listOf("remind", "coach-toward", "check-in", "encourage", "seek-context", "rescue", "connect-people", "just-talk", "hold")

    /** Nudge origins (`Event.origin`). */
    val MOVE_ORIGINS = listOf("prompted", "noticed")

    /** Nudge outcome states. */
    val MOVE_OUTCOMES = listOf("pending", "acted", "snoozed", "ignored", "dismissed", "unknown")

    /** `Capture.status`: the phone writes `new` (or `review` for held talks, `140/1.1`), only the skill settles `new`/`needs-asking`. */
    val CAPTURE_STATUSES = listOf("new", "filed", "discarded", "needs-asking", "review")

    /** `PhoneChange.status`: `new` is the phone's, the other three are the skill's settle. */
    val PHONE_CHANGE_STATUSES = listOf("new", "applied", "rejected", "needs-asking")

    /** `PhoneChange.kind`, as written to the graph. */
    val PHONE_CHANGE_KINDS = listOf(
        "done", "skipped", "partial", "missed", "ack_step", "later", "cancel_step",
        "working_on_it", "remind", "raised", "follow_up", "journal", "note",
        "timed_reminder", "withdraw", "spoke", "lapsed", "reorg",
    )

    /** `Experience.kind` passive log kinds. */
    val EXPERIENCE_KINDS = listOf("health_dip", "purchase_obs", "life_event")

    /** Stateful `Resolution.status` experiment lifecycle values. */
    val RESOLUTION_STATUSES = listOf("trying", "worked", "failed", "superseded")
}
