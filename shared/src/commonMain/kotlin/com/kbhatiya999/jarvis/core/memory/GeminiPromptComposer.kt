package com.kbhatiya999.jarvis.core.memory

/**
 * Small Win #2 + #3 + #4 + #6: Composes a crisp, invariant-safe `@jarvis` prompt from a voice-coaching
 * decision (autonomous-first execution + progressive `nudge_reason` nuance write-back when unclear).
 */
object GeminiPromptComposer {
    data class Intent(
        val itemId: String,
        val code: String? = null,
        val title: String = "",
        val kind: String = "",
        val userDecision: String,
        val rescue: Boolean = false,
    )

    fun compose(intent: Intent, nowLocal: String, talkId: String? = null): String {
        val target = buildString {
            if (!intent.code.isNullOrBlank()) append(intent.code.trim()).append(' ')
            append("id=").append(intent.itemId.trim())
            if (intent.title.isNotBlank()) append(" (“").append(intent.title.trim()).append("”)")
        }
        val decision = intent.userDecision.trim()
        val actionHint = when {
            intent.rescue ->
                "RESCUE / WOOP update: File or link a recurring blocker as `(:Obstacle:Note)-[:BLOCKS]->(w)` + concrete if-then `(:Note {kind: 'protocol'})-[:RESOLVES]->(o)` via `file an Obstacle`, and apply any realistic deadline/window/next-step update via SHAPE_EDIT_ITEM or SHAPE_ROUTINE (never casually drop an essential routine or hard deadline)."
            intent.kind.trim().uppercase() == AttentionKind.NUANCE_FOLLOWUP.name ->
                "NUANCE FOLLOW-UP resolution: Apply the user's answer to the previous clarifying question via SHAPE_ROUTINE / SHAPE_EDIT_ITEM (updating `essential`, `days`, `time_anchor`, `win_start`/`win_end`, parent links, or `body`). Clear `nudge_action = null, nudge_reason = null` once resolved (or refine `nudge_reason` strictly to the next remaining concrete detail if still ambiguous)."
            intent.kind.trim().uppercase() == AttentionKind.HARD_DEADLINE_SLIPPING.name ->
                "Update this hard-deadline item via SHAPE_EDIT_ITEM (`due_at` / `next_nudge_at` / `status` / next concrete action). Whenever shifting `due_at` to a future date (> today), also set `next_nudge_at` to the new check-in time (e.g., 09:00 on that due day), clear stale `window_end = null`, and move `horizon` off `'today'` (`'week'` or `'month'`). If the user named a blocker, file an :Obstacle:Note via `file an Obstacle`."
            intent.kind.trim().uppercase() == AttentionKind.TRANSITION.name ->
                "Update transition timing (`win_start` / `win_end` HH:MM) or log completion/overrun blocker on this routine via SHAPE_ROUTINE / SHAPE_EDIT_ITEM (and `file an Obstacle` if recurring)."
            intent.kind.trim().uppercase() == AttentionKind.POST_EVENT.name ->
                "Record this essential routine's post-window outcome or miss reason (`done`/`partial`/`missed` Event `ABOUT` it via `record outcome`, or schedule/blocker adjustment via SHAPE_ROUTINE / `file an Obstacle`)."
            intent.kind.trim().uppercase() in setOf(AttentionKind.WINDOW_BROKEN.name, AttentionKind.WINDOW_MISSING.name) ->
                "Update this routine's schedule via SHAPE_ROUTINE / SHAPE_EDIT_ITEM: bounded blocks take `win_start` + `win_end` (24h HH:MM), whereas <=5 min triggers/cutoffs (`ROUTINE-24`, `ROUTINE-25`, `ROUTINE-26`) use `win_start` + `prep_lead_min` with `win_end = null` (or quota `target_per_period` / `every_days`). If the routine bundles 'start/end X' (like `ROUTINE-11`), split it into two separate Area checkpoints (Morning Launch + Evening Shutdown)."
            intent.kind.trim().uppercase() == AttentionKind.ESSENTIAL_UNSET.name ->
                "Set `essential` explicitly (`true` or `false`) via SHAPE_ROUTINE / SHAPE_EDIT_ITEM. " +
                    "If the user gave a nuanced or parent-level rule (e.g., this child tactic is interchangeable/flexible while the parent outcome/standard is essential), set this child `essential = false` with a substitution note in `body` AND promote/ensure the owning parent routine or Area standard has `essential = true` + substitution rule in the same turn. " +
                    "If conditional (e.g., only on certain days/states), encode explicit `days`, `time_anchor`, or `body` condition rather than leaving `essential` null."
            intent.kind.trim().uppercase() == AttentionKind.FORMING_STALLED.name ->
                "Update this forming routine's scheduled days and window (or pause/drop status if declined) via SHAPE_ROUTINE / SHAPE_EDIT_ITEM."
            intent.kind.trim().uppercase() == AttentionKind.ALIGNMENT_DRIFT.name ->
                "FRACTAL ALIGNMENT update: Fix vertical alignment cleanly via canonical SHAPE_* writes—link `[:IN]` (single home) or `[:SERVES]` to the named Project/Area (`move` / `SHAPE_EDIT_ITEM`), create or schedule a concrete next-action `:Task` (`horizon = 'today'|'week'`, `next_nudge_at` / `due_at`) advancing the stalled Project/goal, or pause/re-scope (`status = 'waiting'`, `waiting_on = 'paused'`, `wake_at`, or updated `horizon`) via SHAPE_EDIT_ITEM."
            else ->
                "Apply the requested graph update on this node (and any owning parent standard or explicit day/state conditions if nuanced) via the appropriate SHAPE_* write statement (SHAPE_ROUTINE / SHAPE_EDIT_ITEM / SHAPE_APPEND_NOTE)."
        }
        return buildString {
            append("@jarvis update ").append(target).append(".\n")
            append("User decision from voice/app: ").append(decision).append('\n')
            append("Action: ").append(actionHint).append('\n')
            append("Handover policy (Autonomous-First + Evolved Nuance Loop): ")
            append("NEVER ask clarifying questions in the Chrome reply (the user does not reply in Chrome). ")
            append("Autonomous-first: if parent Area/Project/Want links or existing schedule patterns make a reasonable choice clear, commit the write now, append a concise 1-line assumption note in `body` so it is auditable and easy to override later, and clear `nudge_action = null, nudge_reason = null`. ")
            append("Only if genuinely conflicting or too nuanced to guess safely, write ONE refined, progressive detail-level question (targeting the specific missing condition, parent container, or fallback rule—never repeating the broad opener) onto the node's `nudge_reason` with `nudge_action = 'clarify'` (and `next_nudge_at` near now) so the phone coach asks that evolved question next.\n")
            append("Invariants: use canonical SHAPE_* Cypher writes only; keep a single owning `[:IN]` home; never mint 1-line micro-inventory :Note nodes or 1-note ad-hoc :Resource nodes (append to any owning living :Note via SHAPE_APPEND_NOTE instead). Whenever moving any item's `due_at` to a future date (> today), set `next_nudge_at` to the new check-in time, clear stale `window_end = null`, and move `horizon` off `'today'` so the phone does not re-remind early.\n")
            append("Finish by bumping PhoneSync via SHAPE_PHONE_SYNCED so the phone auto-returns in 0s.\n")
            append("(context: now=").append(nowLocal)
            append(", source=").append(if (intent.rescue) "voice_rescue" else "voice_attention")
            append(", target_id=").append(intent.itemId.trim())
            if (intent.kind.isNotBlank()) append(", kind=").append(intent.kind.trim())
            if (intent.rescue) append(", rescue=true")
            if (!talkId.isNullOrBlank()) append(", talk=").append(talkId)
            append(')')
        }
    }

    /**
     * Small Win #9: Composes a live PARA + GTD graph hygiene prompt (`@jarvis audit`) that brings
     * active Projects under the cap, seeds missing WOOP `:Obstacle` + `:Protocol` pairs, and bumps `PhoneSync`.
     */
    fun composeGraphAudit(
        markedCount: Int,
        activeProjects: Int,
        projectCap: Int,
        stalledCount: Int,
        unhomedCount: Int,
        twoHomesCount: Int,
        slippedItems: List<String>,
        nowLocal: String,
    ): String = buildString {
        append("@jarvis Run a full PARA + GTD audit (audit) on my graph ($nowLocal).\n")
        append("Snapshot: $activeProjects/$projectCap active Projects, $stalledCount stalled projects (0 open next steps), $markedCount marked for audit, $unhomedCount unhomed, $twoHomesCount multi-home.\n")
        append("Required hygiene actions:\n")
        append("1. Run Q_AUDIT and execute ASK_AUDIT cleanly: keep active :Project nodes <= $projectCap by merging overlapping projects, converting ongoing maintenance back into :Routine under an :Area, or moving paused/excess projects to waiting/future.\n")
        append("2. Repair any single-home `[:IN]` violations (0 homes or >1 homes) and consolidate any 1-line micro-inventory :Note or 1-link ad-hoc :Resource sprawl into canonical living reference :Note nodes via SHAPE_APPEND_NOTE.\n")
        if (slippedItems.isNotEmpty()) {
            append("3. Seed missing WOOP `(:Obstacle:Note)-[:BLOCKS]->(w)` + concrete if-then `(:Note {kind:'protocol'})-[:RESOLVES]->(o)` pairs on repeatedly slipped/stalled items: ${slippedItems.take(8).joinToString("; ")}.\n")
        } else {
            append("3. Seed missing WOOP `(:Obstacle:Note)-[:BLOCKS]->(w)` + concrete if-then `(:Note {kind:'protocol'})-[:RESOLVES]->(o)` pairs on any repeatedly pushed/stalled active items.\n")
        }
        append("4. Normalize checkpoints & split bookend routines: keep `win_end = null` (with `prep_lead_min` 20-30m) on <=5 min point-in-time triggers/cutoffs (`ROUTINE-24`, `ROUTINE-25`, `ROUTINE-26`), and split bundled 'start/end X' routines (like `ROUTINE-11`: Start/end office work) into two separate Area checkpoints (**Morning Work Launch** `9:30 AM` `win_start=570, win_end=null` and **Evening Work Shutdown** `7:00 PM` `win_start=1140, win_end=null`).\n")
        append("5. Never ask clarifying questions in Chrome; commit safe cleanup autonomously in this turn (log assumptions in `body` or write `nudge_action='clarify'` + `nudge_reason` if genuinely ambiguous) and finish with ONE trailing SHAPE_PHONE_SYNCED bump so Jarvis auto-returns atomically in 0s.")
    }

    /** Small Win #9 / Quick Win: Dispatches a voice-switched `DayMode` note cleanly through `@jarvis`. */
    fun composeDayMode(mode: DayMode, reason: String, nowLocal: String): String = buildString {
        append("@jarvis note today's Day Mode is **${mode.label}** (${reason.trim().ifEmpty { mode.id }}, $nowLocal).\n")
        append("Action: Log or update today's State / Day Mode note cleanly (note any office-commute suppression for WFH/Weekend today; never ask clarifying questions in Chrome) and finish with SHAPE_PHONE_SYNCED so the phone auto-returns in 0s.")
    }
}
