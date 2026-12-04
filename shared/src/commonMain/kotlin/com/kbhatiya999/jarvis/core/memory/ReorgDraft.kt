package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 31/3.3 A what-if draft turned into requests. Each [Lookahead.Change] becomes one [ReorgRequest.Preview] (exact words, the ids, the proposal), sent one by one through [Memory.askGeminiToReorganise]. Until
 * the `reorg` change kind of 31/5.1 exists this is the only way a draft leaves the phone; 5.1 replaces the sending, not this mapping. Pure: nothing is sent here.
 */
object ReorgDraft {
    fun previews(changes: List<Lookahead.Change>, catalogue: List<CatalogueEntry>, input: Lookahead.Input, describe: (Long) -> String): List<ReorgRequest.Preview> = changes.mapNotNull { c ->
        when (c) {
            is Lookahead.Change.Rhythm -> routine(input, c.routineId)?.let { ReorgRequest.preview(ReorgRequest.Op.RESCHEDULE, it, catalogue, ReorgRequest.Arg(days = c.days, winStart = c.winStart, winEnd = c.winEnd), describe) }
            is Lookahead.Change.RoutineOff -> routine(input, c.routineId)?.let { ReorgRequest.preview(ReorgRequest.Op.RETIRE, it, catalogue, describe = describe) }
            is Lookahead.Change.MoveDeadline -> input.dues.firstOrNull { it.id == c.id }?.let { ReorgRequest.preview(ReorgRequest.Op.MOVE_DATE, ReorgRequest.Target(it.id, it.title, it.kind), catalogue, ReorgRequest.Arg(atMs = c.toMs), describe) }
            is Lookahead.Change.MoveStep -> input.steps.firstOrNull { it.id == c.stepId }?.let { ReorgRequest.preview(ReorgRequest.Op.MOVE_STEP, ReorgRequest.Target(it.aboutId, it.about, "Task"), catalogue, ReorgRequest.Arg(atMs = c.toMs, stepId = it.id, stepTitle = it.about), describe) }
            is Lookahead.Change.PauseProject -> input.dues.firstOrNull { it.id == c.id }?.let { ReorgRequest.preview(ReorgRequest.Op.PAUSE, ReorgRequest.Target(it.id, it.title, it.kind), catalogue, ReorgRequest.Arg(atMs = c.untilMs), describe) }
        }
    }

    private fun routine(input: Lookahead.Input, id: String) = input.routines.firstOrNull { it.routine.id == id }?.let { ReorgRequest.Target(id, it.routine.title, "Routine") }

    /**
     * 31/5.1 What the lookahead should show as already changed: the reorganisations sent and not yet applied (a rhythm, a routine stopped, a deadline or step moved, a project paused), as the engine's own changes,
     * so Plan ahead shows a sent request as done instead of going back to the phone's copy until Gemini applies it (the gap 3.3 left open).
     */
    fun pending(log: List<com.kbhatiya999.jarvis.core.memory.local.PhoneChange>): List<Lookahead.Change> = log
        .filter { (it.kind == com.kbhatiya999.jarvis.core.memory.local.ChangeKind.REORG || it.kind == com.kbhatiya999.jarvis.core.memory.local.ChangeKind.NOTE) && it.waiting && it.target.id != null }
        .sortedBy { it.at }.mapNotNull { c ->
            val id = c.target.id!!
            val to = c.long(com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO)
            when (ReorgRequest.Op.parse(c.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.OP])) {
                ReorgRequest.Op.RESCHEDULE -> (c.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO] ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet().takeIf { it.isNotEmpty() }
                    ?.let { Lookahead.Change.Rhythm(id, it, c.long("win_start"), c.long("win_end")) }
                ReorgRequest.Op.RETIRE, ReorgRequest.Op.TERMINATE, ReorgRequest.Op.DROP -> Lookahead.Change.RoutineOff(id)
                ReorgRequest.Op.MOVE_DATE -> to?.let { Lookahead.Change.MoveDeadline(id, it) }
                ReorgRequest.Op.MOVE_STEP -> c.values["step"]?.let { s -> to?.let { Lookahead.Change.MoveStep(s, it) } }
                ReorgRequest.Op.PAUSE -> to?.let { Lookahead.Change.PauseProject(id, it) }
                else -> null
            }
        }
}
