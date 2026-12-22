package com.kbhatiya999.jarvis.core.app

import com.kbhatiya999.jarvis.core.memory.Memory

/**
 * 134/1.1 Application-layer facade over [Memory] (`docs/low-level/8-architecture-flaws.md` A5).
 * Screens depend on the narrow area interface they need instead of reaching into [Memory] or `MemorySettings`.
 */
interface AppFacade {
    val queue: QueueFacade
    val journal: JournalFacade
    val today: TodayFacade
    val review: ReviewFacade
    val items: ItemsFacade
    val tray: TrayFacade
    val handover: HandoverFacade
    val shell: ShellFacade
    val setup: SetupFacade
    val diagnostics: DiagnosticsFacade
    val choices: AppChoices
    val models: ModelsFacade
}

/** Thin default implementation of [AppFacade] backed by [Memory]. */
class MemoryAppFacade(private val memory: Memory) : AppFacade {
    override val queue: QueueFacade by lazy { MemoryQueueFacade(memory) }
    override val journal: JournalFacade by lazy { MemoryJournalFacade(memory) }
    override val today: TodayFacade by lazy { MemoryTodayFacade(memory) }
    override val review: ReviewFacade by lazy { MemoryReviewFacade(memory) }
    override val items: ItemsFacade by lazy { MemoryItemsFacade(memory) }
    override val tray: TrayFacade by lazy { MemoryTrayFacade(memory) }
    override val handover: HandoverFacade by lazy { MemoryHandoverFacade(memory) }
    override val shell: ShellFacade by lazy { MemoryShellFacade(memory) }
    override val setup: SetupFacade by lazy { MemorySetupFacade(memory) }
    override val diagnostics: DiagnosticsFacade by lazy { MemoryDiagnosticsFacade(memory) }
    override val choices: AppChoices by lazy { MemoryAppChoices(memory.settings) }
    override val models: ModelsFacade by lazy { MemoryModelsFacade(memory) }
}
