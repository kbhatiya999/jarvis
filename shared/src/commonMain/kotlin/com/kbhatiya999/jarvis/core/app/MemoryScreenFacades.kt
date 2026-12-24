package com.kbhatiya999.jarvis.core.app

import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.AreaHealth
import com.kbhatiya999.jarvis.core.memory.AttentionItem
import com.kbhatiya999.jarvis.core.memory.Memory.BackupResult
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.CallLog
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.ConversionChecks
import com.kbhatiya999.jarvis.core.memory.ConvertPlan
import com.kbhatiya999.jarvis.core.memory.ConvertReadiness
import com.kbhatiya999.jarvis.core.memory.ConvertReport
import com.kbhatiya999.jarvis.core.memory.ConvertStatus
import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.Decide
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.core.memory.ExportResult
import com.kbhatiya999.jarvis.core.memory.GeminiBacklog
import com.kbhatiya999.jarvis.core.memory.GeminiHandoverSession
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.ItemDetail
import com.kbhatiya999.jarvis.core.memory.ItemHistory
import com.kbhatiya999.jarvis.core.memory.Memory.JournalResult
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.LoopHealth
import com.kbhatiya999.jarvis.core.memory.McpOAuth
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.OutboxShadow
import com.kbhatiya999.jarvis.core.memory.MemoryErase
import com.kbhatiya999.jarvis.core.memory.MemorySchema
import com.kbhatiya999.jarvis.core.memory.Neo4jConnection
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.Memory.RantUiState
import com.kbhatiya999.jarvis.core.memory.ReadyChecks
import com.kbhatiya999.jarvis.core.memory.RetireOutcome
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import com.kbhatiya999.jarvis.core.memory.SetupStep
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.Stuck
import com.kbhatiya999.jarvis.core.memory.Suggest
import com.kbhatiya999.jarvis.core.memory.TrayContext
import com.kbhatiya999.jarvis.core.memory.V2Clarify
import com.kbhatiya999.jarvis.core.memory.VoiceChoices
import com.kbhatiya999.jarvis.core.memory.WakePlan
import com.kbhatiya999.jarvis.core.memory.Weekly
import com.kbhatiya999.jarvis.core.memory.WeeklyReviewStages
import com.kbhatiya999.jarvis.core.memory.buildHandoverSessionTopic
import com.kbhatiya999.jarvis.core.memory.createHandoverSession
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.summariseItem
import com.kbhatiya999.jarvis.core.memory.summariseTray
import com.kbhatiya999.jarvis.core.memory.trayContext
import com.kbhatiya999.jarvis.core.memory.trayDetail
import com.kbhatiya999.jarvis.core.setup.ExpiredStep
import com.kbhatiya999.jarvis.domain.HandoverTopic

/**
 * 134/1.1 Thin adapters implementing each narrow screen-area facade over [Memory]'s public API.
 * No existing file under `shared/.../core/memory/` is modified.
 */
internal class MemoryQueueFacade(private val memory: Memory) : QueueFacade {
    override val changes: Watchable<List<PhoneChange>> get() = memory.changes.entries
    override val queue: WriteQueue get() = memory.queue
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override fun queueView(): QueueView.View = memory.queueView()
    override fun backlog(): GeminiBacklog.Backlog = memory.backlog()
    override fun dropWaiting(id: String) = memory.dropWaiting(id)
    override fun undoChange(id: String): Boolean = memory.undoChange(id)
    override suspend fun withdrawChange(id: String) = memory.withdrawChange(id)
    override suspend fun approveReviewChange(id: String): String? = memory.approveReviewChange(id)
    override fun holdReviewReject(id: String, held: Boolean) = memory.holdReviewReject(id, held)
    override fun editReviewChange(id: String, text: String?, atMs: Long?): String? = memory.editReviewChange(id, text, atMs)
    override suspend fun rejectReviewChange(id: String): Boolean = memory.rejectReviewChange(id)
    override suspend fun giveReviewTalkToGemini(captureId: String): Boolean = memory.giveReviewTalkToGemini(captureId)
    override suspend fun retryFailedWrites(): Int = memory.retryFailedWrites()
    override suspend fun dismissFailedWrites(): Int = memory.dismissFailedWrites()
}

internal class MemoryJournalFacade(private val memory: Memory) : JournalFacade {
    override val entries: Watchable<List<JournalEntry>> get() = memory.journalEntries
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override fun currentWorkingSet(): WorkingSet? = memory.currentWorkingSet()
    override suspend fun write(text: String, mood: List<String>, visibility: String, source: String): JournalResult =
        memory.journal(text, mood, visibility, source)
    override suspend fun refresh(): Boolean = memory.refreshJournal()
    override suspend fun delete(id: String): JournalResult = memory.deleteJournal(id)
    override fun opened() = memory.journalOpened()
}

internal class MemoryTodayFacade(private val memory: Memory) : TodayFacade {
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override val catalogue: Watchable<Catalogue.Saved> get() = memory.catalogue
    override val horizon: Watchable<Horizon> get() = memory.horizon
    override val changes: Watchable<List<PhoneChange>> get() = memory.changes.entries
    override fun dayInput(): LivingDay.Input? = memory.dayInput()
    override fun dayPlan(): LivingDay.Plan? = memory.dayPlan()
    override fun readyCards(): List<ReadyChecks.Source> = memory.readyCards()
    override fun ackReady(source: ReadyChecks.Source) = memory.ackReady(source)
    override fun itemChip(id: String, fallbackKind: String): String = memory.itemChip(id, fallbackKind)
    override fun itemDepends(id: String): String? = memory.itemDepends(id)
    override fun suggestionNotNow(suggestion: Suggest.Suggestion): String = memory.suggestionNotNow(suggestion)
    override fun effectiveAnchors(): List<Basics.Anchor> = memory.effectiveAnchors()
    override fun resolvedBands(): List<LivingDay.BandWindow> = memory.resolvedBands()
    override fun savePhoneAnchors(anchors: List<Basics.Anchor>): String = memory.savePhoneAnchors(anchors)
    override suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String?, source: Source): EditNowResult =
        memory.setHorizon(itemQueryOrId, horizon, band, source)
    override suspend fun handOffPlan(mode: String, target: GeminiTarget): String = memory.handOffPlan(mode, target)
    override fun lookaheadWarnings(days: Int): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> = memory.lookaheadWarnings(days)
    override fun stalledProjects(): List<CatalogueEntry> = memory.stalledProjects()
    override fun weekPlanCandidates(): List<CatalogueEntry> = memory.weekPlanCandidates()
    override fun projectNextTaskCandidates(): List<CatalogueEntry> = memory.projectNextTaskCandidates()
    override fun nowState(gtdFilter: GtdContext): NowPicker.State = memory.nowState(gtdFilter)
    override fun hhmmOf(ms: Long): String = memory.hhmmOf(ms)
    override suspend fun tick(item: Candidate, outcome: String): EditNowResult = memory.tick(item, outcome)
    override suspend fun refreshCatalogueIfStale(force: Boolean) = memory.refreshCatalogueIfStale(force)
    override suspend fun refreshWorkingSet(): WorkingSet? = memory.refreshWorkingSet()
}

internal class MemoryReviewFacade(private val memory: Memory) : ReviewFacade {
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override val catalogue: Watchable<Catalogue.Saved> get() = memory.catalogue
    override val horizon: Watchable<Horizon> get() = memory.horizon
    override val changes: Watchable<List<PhoneChange>> get() = memory.changes.entries
    override fun areaHealth(): AreaHealth.Report = memory.areaHealth()
    override suspend fun markAreaReviewed(areaId: String, source: String): EditNowResult = memory.markAreaReviewed(areaId, source)
    override fun startPlanWeek(done: (String) -> Unit) = memory.startPlanWeek(done)
    override fun startReview(due: Reviews.Due, done: (String) -> Unit) = memory.startReview(due, done)
    override fun decideCards(privateAllowed: Boolean): List<Decide.Card> = memory.decideCards(privateAllowed)
    override fun decideMigration(migrating: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit): String =
        memory.decideMigration(migrating, choice, done)
    override fun cardLater(id: String) = memory.cardLater(id)
    override fun reviewNotNow(due: Reviews.Due): String = memory.reviewNotNow(due)
    override suspend fun stuckExit(card: Stuck.Card, exit: Stuck.Exit): String = memory.stuckExit(card, exit)
    override fun suggestionNotNow(suggestion: Suggest.Suggestion): String = memory.suggestionNotNow(suggestion)
    override fun lookaheadPlan(days: Int, privateAllowed: Boolean): Lookahead.Plan? = memory.lookaheadPlan(days, privateAllowed)
    override fun lookaheadWarnings(days: Int): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> = memory.lookaheadWarnings(days)
    override fun archiveStaleItems(items: List<CatalogueEntry>): String = memory.archiveStaleItems(items)
    override fun auditMarkedItems(privateAllowed: Boolean): List<CatalogueEntry> = memory.auditMarkedItems(privateAllowed)
    override fun dispatchAttentionFix(item: AttentionItem, decision: String): String = memory.dispatchAttentionFix(item, decision)
    override suspend fun dispatchDirectEssential(item: AttentionItem, essential: Boolean): String =
        memory.dispatchDirectEssential(item, essential)
    override fun pitchAttentionByVoice(item: AttentionItem): String = memory.pitchAttentionByVoice(item)
    override fun currentDayMode(): DayMode = memory.currentDayMode()
    override fun setDayMode(mode: DayMode): String = memory.setDayMode(mode)
    override fun dayName(day: RoutineSchedule.Day): String = memory.dayName(day)
    override fun staleClarifyItems(): List<CatalogueEntry> = memory.staleClarifyItems()
    override fun staleUndatedNudges(): List<CatalogueEntry> = memory.staleUndatedNudges()
    override fun stalledProjects(): List<CatalogueEntry> = memory.stalledProjects()
    override fun weeklyReviewStages(): WeeklyReviewStages.Report = memory.weeklyReviewStages()
    override fun readinessItems(): List<AttentionItem> = memory.readinessItems()
    override fun futureLog(): List<CatalogueEntry> = memory.futureLog()
    override suspend fun handOffPlan(mode: String, target: GeminiTarget): String = memory.handOffPlan(mode, target)
    override suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String?, source: Source): EditNowResult =
        memory.setHorizon(itemQueryOrId, horizon, band, source)
    override fun hhmmOf(ms: Long): String = memory.hhmmOf(ms)
    override suspend fun tick(item: Candidate, outcome: String): EditNowResult = memory.tick(item, outcome)
    override suspend fun refreshCatalogueIfStale(force: Boolean) = memory.refreshCatalogueIfStale(force)
    override suspend fun refreshHorizonIfStale(force: Boolean) = memory.refreshHorizonIfStale(force)
    override suspend fun refreshWorkingSet(): WorkingSet? = memory.refreshWorkingSet()
}

internal class MemoryItemsFacade(private val memory: Memory) : ItemsFacade {
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override val catalogue: Watchable<Catalogue.Saved> get() = memory.catalogue
    override val changes: Watchable<List<PhoneChange>> get() = memory.changes.entries
    override fun itemDetail(id: String): ItemDetail? = memory.itemDetail(id)
    override suspend fun loadItemHistory(id: String): List<ItemHistory.Entry> = memory.loadItemHistory(id)
    override suspend fun setItemHorizon(id: String, horizon: String, band: String?): EditNowResult =
        memory.setItemHorizon(id, horizon, band)
    override suspend fun setItemNudge(id: String, atMs: Long?): EditNowResult = memory.setItemNudge(id, atMs)
    override suspend fun setItemFit(id: String, fit: String): EditNowResult = memory.setItemFit(id, fit)
    override suspend fun setItemDue(id: String, dueMs: Long?, dueKind: String, endMs: Long?): EditNowResult =
        memory.setItemDue(id, dueMs, dueKind, endMs)
    override suspend fun waitForItem(id: String, waitingOn: String, wakeMs: Long?): EditNowResult =
        memory.waitForItem(id, waitingOn, wakeMs)
    override suspend fun pauseItem(id: String, wakeMs: Long): EditNowResult = memory.pauseItem(id, wakeMs)
    override suspend fun resumeItem(id: String): EditNowResult = memory.resumeItem(id)
    override suspend fun addProjectNextAction(projectId: String, title: String, band: String?, fit: String?): EditNowResult =
        memory.addProjectNextAction(projectId, title, band, fit)
    override fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit) =
        memory.blockItem(id, title, blocker, done)
    override suspend fun tick(item: Candidate, outcome: String): EditNowResult = memory.tick(item, outcome)
    override fun hhmmOf(ms: Long): String = memory.hhmmOf(ms)
}

internal class MemoryTrayFacade(private val memory: Memory) : TrayFacade {
    override fun currentWorkingSet(): WorkingSet? = memory.currentWorkingSet()
    override fun livingCatalogue(): List<CatalogueEntry> = memory.livingCatalogue()
    override fun livingCanWriteDirect(): Boolean = memory.livingCanWriteDirect()
    override fun trayContext(text: String): TrayContext.Result = memory.trayContext(text)
    override suspend fun summariseTray(text: String): Result<String> = memory.summariseTray(text)
    override fun trayDetail(id: String): TrayContext.Detail? = memory.trayDetail(id)
    override suspend fun summariseItem(id: String): Result<String> = memory.summariseItem(id)
    override fun clarify(itemId: String, title: String, how: V2Clarify, said: Boolean): Boolean =
        memory.v2Clarify(itemId, title, how, said)
    override fun setTickler(id: String, title: String, dateIso: String?) = memory.v2SetTickler(id, title, dateIso)
    override fun setFocus(id: String, title: String, on: Boolean) = memory.v2SetFocus(id, title, on)
    override fun unschedule(id: String, title: String) = memory.v2Unschedule(id, title)
    override fun addNote(folderId: String, title: String, body: String?, url: String?) = memory.v2AddNote(folderId, title, body, url)
    override fun setHorizon(level: Int, text: String) = memory.v2SetHorizon(level, text)
    override fun para(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String) =
        memory.v2Para(id, title, kind, op, values, why)
    override fun pending(id: String): String? = memory.v2Pending(id)
}

internal class MemoryHandoverFacade(private val memory: Memory) : HandoverFacade {
    override val queue: WriteQueue get() = memory.queue
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override fun currentWorkingSet(): WorkingSet? = memory.currentWorkingSet()
    override fun queueView(): QueueView.View = memory.queueView()
    override fun backlog(): GeminiBacklog.Backlog = memory.backlog()
    override fun loopHealth(): LoopHealth.Report = memory.loopHealth()
    override fun dropWaiting(id: String) = memory.dropWaiting(id)
    override fun undoChange(id: String): Boolean = memory.undoChange(id)
    override suspend fun withdrawChange(id: String) = memory.withdrawChange(id)
    override suspend fun approveReviewChange(id: String): String? = memory.approveReviewChange(id)
    override fun holdReviewReject(id: String, held: Boolean) = memory.holdReviewReject(id, held)
    override fun editReviewChange(id: String, text: String?, atMs: Long?): String? = memory.editReviewChange(id, text, atMs)
    override suspend fun rejectReviewChange(id: String): Boolean = memory.rejectReviewChange(id)
    override suspend fun giveReviewTalkToGemini(captureId: String): Boolean = memory.giveReviewTalkToGemini(captureId)
    override suspend fun retryFailedWrites(): Int = memory.retryFailedWrites()
    override suspend fun dismissFailedWrites(): Int = memory.dismissFailedWrites()
    override suspend fun handOffBacklog(target: GeminiTarget, interactive: Boolean, copyOnly: Boolean, autoReturn: Boolean): String =
        memory.handOffBacklog(target, interactive, copyOnly, autoReturn)
    override fun isQueued(text: String): Boolean = memory.isQueued(text)
    override fun reconnectJarvisMemory(): String = memory.reconnectJarvisMemory()
    override fun answerInGemini(): String = memory.answerInGemini()
    override fun refreshBasicsFromGemini(target: GeminiTarget, open: Boolean): String = memory.refreshBasicsFromGemini(target, open)
    override suspend fun refreshWorkingSet(): WorkingSet? = memory.refreshWorkingSet()
    override fun sortInGemini(open: Boolean): String = memory.sortInGemini(open)
    override fun sortJournalInGemini(open: Boolean): String = memory.sortJournalInGemini(open)
    override fun startGeminiTest(): Boolean = memory.startGeminiTest()
    override fun checkGeminiTestAsync(done: (Boolean?, String?) -> Unit) = memory.checkGeminiTestAsync(done)
    override fun createHandoverSession(): GeminiHandoverSession = memory.createHandoverSession()
    override fun buildHandoverSessionTopic(): HandoverTopic = memory.buildHandoverSessionTopic()
}

internal class MemoryShellFacade(private val memory: Memory) : ShellFacade {
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override val catalogue: Watchable<Catalogue.Saved> get() = memory.catalogue
    override val horizon: Watchable<Horizon> get() = memory.horizon
    override val changes: Watchable<List<PhoneChange>> get() = memory.changes.entries
    override val pointAt: Watchable<String?> get() = memory.pointAt
    override val choices: Watchable<VoiceChoices?> get() = memory.choices
    override fun clearChoiceTray(choice: VoiceChoices) = memory.clearChoiceTray(choice)
    override val rantState: Watchable<RantUiState> get() = memory.rantState
    override val working: Watchable<String?> get() = memory.working
    override val nextWake: Watchable<WakePlan?> get() = memory.nextWake
    override var screenNow: String
        get() = memory.screenNow
        set(value) { memory.screenNow = value }
    override fun currentWorkingSet(): WorkingSet? = memory.currentWorkingSet()
    override fun queueView(): QueueView.View = memory.queueView()
    override fun undoChange(id: String): Boolean = memory.undoChange(id)
    override fun quietFor(duration: Memory.QuietFor): Long = memory.quietFor(duration)
    override fun clearQuiet() = memory.clearQuiet()
    override fun planNextWake() = memory.planNextWake()
    override fun adherenceLines(): List<String> = memory.adherenceLines()
    override fun weeklyReport(): Weekly.Report = memory.weeklyReport()
}

internal class MemorySetupFacade(private val memory: Memory) : SetupFacade {
    override val workingSet: Watchable<WorkingSet?> get() = memory.workingSet
    override fun currentWorkingSet(): WorkingSet? = memory.currentWorkingSet()
    override fun checkGraph(done: (MemorySchema.State?, String?) -> Unit) = memory.checkGraph(done)
    override fun testPasswordConnection(connection: Neo4jConnection, done: (MemorySchema.State?, String?, String?) -> Unit) =
        memory.testPasswordConnection(connection, done)
    override fun setUpGraph(done: (String) -> Unit) = memory.setUpGraph(done)
    override fun startSignIn(done: (url: String?, error: String?) -> Unit) = memory.startSignIn(done)
    override fun verifyMcp(rawUrl: String, done: (ok: String?, error: String?) -> Unit) = memory.verifyMcp(rawUrl, done)
    override fun normalizeMcpUrl(raw: String): String = McpOAuth.normalize(raw)
    override fun signOut() = memory.signOut()
    override fun setupExpired(): List<ExpiredStep> = memory.setupExpired()
    override fun setupSteps(hasKey: Boolean): List<SetupStep> = SetupGuide.steps(memory.settings, hasKey)
    override fun exportAsync(includePrivate: Boolean, progress: (String) -> Unit, done: (ExportResult?, String?) -> Unit) =
        memory.exportAsync(includePrivate, progress, done)
    override suspend fun cleanPhoneCopy(): String = memory.cleanPhoneCopy()
    override fun checkSkillsInGemini(): String = memory.checkSkillsInGemini()
    override fun recreateAllSkills(): String = memory.recreateAllSkills()
    override fun recreateGeminiSkill(): String = memory.recreateGeminiSkill()
    override fun recreateSkill(nameOrId: String): String = memory.recreateSkill(nameOrId)
    override fun planConvert(text: String): Pair<ConvertPlan?, String?> = memory.planConvert(text)
    override fun backupAsync(progress: (String) -> Unit, done: (BackupResult?, String?) -> Unit) = memory.backupAsync(progress, done)
    override fun recordBackup(result: BackupResult, fileName: String) = memory.recordBackup(result, fileName)
    override fun eraseAsync(typed: String, progress: (String) -> Unit, done: (MemoryErase.Outcome) -> Unit) = memory.eraseAsync(typed, progress, done)
    override fun conversionChecksAsync(done: (List<ConversionChecks.Result>?, String?) -> Unit) = memory.conversionChecksAsync(done)
    override fun restoreCarriedAsync(done: (Int?, String?) -> Unit) = memory.restoreCarriedAsync(done)
    override fun retireStagingAsync(done: (RetireOutcome) -> Unit) = memory.retireStagingAsync(done)
    override fun convertReadinessAsync(done: (ConvertReadiness?, String?) -> Unit) = memory.convertReadinessAsync(done)
    override fun convertStatusAsync(done: (ConvertStatus?, String?) -> Unit) = memory.convertStatusAsync(done)
    override fun runConvertAsync(plan: ConvertPlan, progress: (String) -> Unit, done: (ConvertReport?, String?) -> Unit) =
        memory.runConvertAsync(plan, progress, done)
}

internal class MemoryDiagnosticsFacade(private val memory: Memory) : DiagnosticsFacade {
    override val callLog: CallLog get() = memory.callLog
    override val turnLog: com.kbhatiya999.jarvis.domain.TurnLog get() = memory.turnLog
    override fun loopHealth(): LoopHealth.Report = memory.loopHealth()
    override fun outboxShadowSummary(): OutboxShadow.Summary = memory.outboxShadow.summary()
}
