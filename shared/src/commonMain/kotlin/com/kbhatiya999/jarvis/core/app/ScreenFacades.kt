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
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemoryErase
import com.kbhatiya999.jarvis.core.memory.OutboxShadow
import com.kbhatiya999.jarvis.core.memory.MemorySchema
import com.kbhatiya999.jarvis.core.memory.Neo4jConnection
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.Memory.RantUiState
import com.kbhatiya999.jarvis.core.memory.ReadyChecks
import com.kbhatiya999.jarvis.core.memory.RetireOutcome
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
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
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.setup.ExpiredStep
import com.kbhatiya999.jarvis.domain.HandoverTopic

/**
 * 134/1.1 Narrow screen-area interfaces forming the application layer between Compose screens
 * and [Memory] (`docs/low-level/8-architecture-flaws.md` A5).
 */
interface QueueFacade {
    val changes: Watchable<List<PhoneChange>>
    val queue: WriteQueue
    val workingSet: Watchable<WorkingSet?>
    fun queueView(): QueueView.View
    fun backlog(): GeminiBacklog.Backlog
    fun dropWaiting(id: String)
    fun undoChange(id: String): Boolean
    suspend fun withdrawChange(id: String)
    suspend fun approveReviewChange(id: String): String?
    fun holdReviewReject(id: String, held: Boolean)
    fun editReviewChange(id: String, text: String?, atMs: Long?): String?
    suspend fun rejectReviewChange(id: String): Boolean
    suspend fun giveReviewTalkToGemini(captureId: String): Boolean
    suspend fun retryFailedWrites(): Int
    suspend fun dismissFailedWrites(): Int
}

interface JournalFacade {
    val entries: Watchable<List<JournalEntry>>
    val workingSet: Watchable<WorkingSet?>
    fun currentWorkingSet(): WorkingSet?
    suspend fun write(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult
    suspend fun refresh(): Boolean
    suspend fun delete(id: String): JournalResult
    fun opened()
}

interface TodayFacade {
    val workingSet: Watchable<WorkingSet?>
    val catalogue: Watchable<Catalogue.Saved>
    val horizon: Watchable<Horizon>
    val changes: Watchable<List<PhoneChange>>
    fun dayInput(): LivingDay.Input?
    fun dayPlan(): LivingDay.Plan?
    fun readyCards(): List<ReadyChecks.Source>
    fun ackReady(source: ReadyChecks.Source)
    fun itemChip(id: String, fallbackKind: String = "Item"): String
    fun itemDepends(id: String): String?
    fun suggestionNotNow(suggestion: Suggest.Suggestion): String
    fun effectiveAnchors(): List<Basics.Anchor>
    fun resolvedBands(): List<LivingDay.BandWindow>
    fun savePhoneAnchors(anchors: List<Basics.Anchor>): String
    suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult
    suspend fun handOffPlan(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String
    fun lookaheadWarnings(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>>
    fun stalledProjects(): List<CatalogueEntry>
    fun weekPlanCandidates(): List<CatalogueEntry>
    fun projectNextTaskCandidates(): List<CatalogueEntry>
    fun nowState(gtdFilter: GtdContext = GtdContext.ALL): NowPicker.State
    fun hhmmOf(ms: Long): String
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult
    suspend fun refreshCatalogueIfStale(force: Boolean = false)
    suspend fun refreshWorkingSet(): WorkingSet?
}

interface ReviewFacade {
    val workingSet: Watchable<WorkingSet?>
    val catalogue: Watchable<Catalogue.Saved>
    val horizon: Watchable<Horizon>
    val changes: Watchable<List<PhoneChange>>
    fun areaHealth(): AreaHealth.Report
    suspend fun markAreaReviewed(areaId: String, source: String = "review"): EditNowResult
    fun startPlanWeek(done: (String) -> Unit = {})
    fun startReview(due: Reviews.Due, done: (String) -> Unit = {})
    fun decideCards(privateAllowed: Boolean = true): List<Decide.Card>
    fun decideMigration(migrating: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit = {}): String
    fun cardLater(id: String)
    fun reviewNotNow(due: Reviews.Due): String
    suspend fun stuckExit(card: Stuck.Card, exit: Stuck.Exit): String
    fun suggestionNotNow(suggestion: Suggest.Suggestion): String
    fun lookaheadPlan(days: Int, privateAllowed: Boolean = true): Lookahead.Plan?
    fun lookaheadWarnings(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>>
    fun archiveStaleItems(items: List<CatalogueEntry>): String
    fun auditMarkedItems(privateAllowed: Boolean = true): List<CatalogueEntry>
    fun dispatchAttentionFix(item: AttentionItem, decision: String): String
    suspend fun dispatchDirectEssential(item: AttentionItem, essential: Boolean): String
    fun pitchAttentionByVoice(item: AttentionItem): String
    fun currentDayMode(): DayMode
    fun setDayMode(mode: DayMode): String
    fun dayName(day: RoutineSchedule.Day): String
    fun staleClarifyItems(): List<CatalogueEntry>
    fun staleUndatedNudges(): List<CatalogueEntry>
    fun stalledProjects(): List<CatalogueEntry>
    fun weeklyReviewStages(): WeeklyReviewStages.Report
    fun readinessItems(): List<AttentionItem>
    fun futureLog(): List<CatalogueEntry>
    suspend fun handOffPlan(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String
    suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult
    fun hhmmOf(ms: Long): String
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult
    suspend fun refreshCatalogueIfStale(force: Boolean = false)
    suspend fun refreshHorizonIfStale(force: Boolean = false)
    suspend fun refreshWorkingSet(): WorkingSet?
}

interface ItemsFacade {
    val workingSet: Watchable<WorkingSet?>
    val catalogue: Watchable<Catalogue.Saved>
    val changes: Watchable<List<PhoneChange>>
    fun itemDetail(id: String): ItemDetail?
    suspend fun loadItemHistory(id: String): List<ItemHistory.Entry>
    suspend fun setItemHorizon(id: String, horizon: String, band: String? = null): EditNowResult
    suspend fun setItemNudge(id: String, atMs: Long?): EditNowResult
    suspend fun setItemFit(id: String, fit: String): EditNowResult
    suspend fun setItemDue(id: String, dueMs: Long?, dueKind: String, endMs: Long? = null): EditNowResult
    suspend fun waitForItem(id: String, waitingOn: String, wakeMs: Long? = null): EditNowResult
    suspend fun pauseItem(id: String, wakeMs: Long): EditNowResult
    suspend fun resumeItem(id: String): EditNowResult
    suspend fun addProjectNextAction(projectId: String, title: String, band: String? = null, fit: String? = null): EditNowResult
    fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit = {})
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult
    fun hhmmOf(ms: Long): String
}

interface TrayFacade {
    fun currentWorkingSet(): WorkingSet?
    fun livingCatalogue(): List<CatalogueEntry>
    fun livingCanWriteDirect(): Boolean
    fun trayContext(text: String): TrayContext.Result
    suspend fun summariseTray(text: String): Result<String>
    fun trayDetail(id: String): TrayContext.Detail?
    suspend fun summariseItem(id: String): Result<String>
    fun clarify(itemId: String, title: String, how: V2Clarify, said: Boolean): Boolean
    fun setTickler(id: String, title: String, dateIso: String?)
    fun setFocus(id: String, title: String, on: Boolean)
    fun unschedule(id: String, title: String)
    fun addNote(folderId: String, title: String, body: String?, url: String?)
    fun setHorizon(level: Int, text: String)
    fun para(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String)
    fun pending(id: String): String?
}

interface HandoverFacade {
    val queue: WriteQueue
    val workingSet: Watchable<WorkingSet?>
    fun currentWorkingSet(): WorkingSet?
    fun queueView(): QueueView.View
    fun backlog(): GeminiBacklog.Backlog
    fun loopHealth(): LoopHealth.Report
    fun dropWaiting(id: String)
    fun undoChange(id: String): Boolean
    suspend fun withdrawChange(id: String)
    suspend fun approveReviewChange(id: String): String?
    fun holdReviewReject(id: String, held: Boolean)
    fun editReviewChange(id: String, text: String?, atMs: Long?): String?
    suspend fun rejectReviewChange(id: String): Boolean
    suspend fun giveReviewTalkToGemini(captureId: String): Boolean
    suspend fun retryFailedWrites(): Int
    suspend fun dismissFailedWrites(): Int
    suspend fun handOffBacklog(target: GeminiTarget = GeminiTarget.DEFAULT, interactive: Boolean = true, copyOnly: Boolean = false, autoReturn: Boolean = false): String
    fun isQueued(text: String): Boolean
    fun reconnectJarvisMemory(): String
    fun answerInGemini(): String
    fun refreshBasicsFromGemini(target: GeminiTarget = GeminiTarget.DEFAULT, open: Boolean = true): String
    suspend fun refreshWorkingSet(): WorkingSet?
    fun sortInGemini(open: Boolean = true): String
    fun sortJournalInGemini(open: Boolean = true): String
    fun startGeminiTest(): Boolean
    fun checkGeminiTestAsync(done: (Boolean?, String?) -> Unit)
    fun createHandoverSession(): GeminiHandoverSession
    fun buildHandoverSessionTopic(): HandoverTopic
}

interface ShellFacade {
    val workingSet: Watchable<WorkingSet?>
    val catalogue: Watchable<Catalogue.Saved>
    val horizon: Watchable<Horizon>
    val changes: Watchable<List<PhoneChange>>
    val pointAt: Watchable<String?>
    val choices: Watchable<VoiceChoices?>
    fun clearChoiceTray(choice: VoiceChoices)
    val rantState: Watchable<RantUiState>
    val working: Watchable<String?>
    val nextWake: Watchable<WakePlan?>
    var screenNow: String
    fun currentWorkingSet(): WorkingSet?
    fun queueView(): QueueView.View
    fun undoChange(id: String): Boolean
    fun quietFor(duration: Memory.QuietFor): Long
    fun clearQuiet()
    fun planNextWake()
    fun adherenceLines(): List<String>
    fun weeklyReport(): Weekly.Report
}

interface SetupFacade {
    val workingSet: Watchable<WorkingSet?>
    fun currentWorkingSet(): WorkingSet?
    fun checkGraph(done: (MemorySchema.State?, String?) -> Unit)
    fun testPasswordConnection(connection: Neo4jConnection, done: (MemorySchema.State?, String?, String?) -> Unit)
    fun setUpGraph(done: (String) -> Unit)
    fun startSignIn(done: (url: String?, error: String?) -> Unit)
    fun verifyMcp(rawUrl: String, done: (ok: String?, error: String?) -> Unit)
    fun normalizeMcpUrl(raw: String): String
    fun signOut()
    fun setupExpired(): List<ExpiredStep>
    fun setupSteps(hasKey: Boolean): List<SetupStep>
    fun exportAsync(includePrivate: Boolean, progress: (String) -> Unit, done: (ExportResult?, String?) -> Unit)
    suspend fun cleanPhoneCopy(): String
    fun checkSkillsInGemini(): String
    fun recreateAllSkills(): String
    fun recreateGeminiSkill(): String
    fun recreateSkill(nameOrId: String): String
    fun planConvert(text: String): Pair<ConvertPlan?, String?>
    fun backupAsync(progress: (String) -> Unit, done: (BackupResult?, String?) -> Unit)
    fun recordBackup(result: BackupResult, fileName: String)
    fun eraseAsync(typed: String, progress: (String) -> Unit, done: (MemoryErase.Outcome) -> Unit)
    fun conversionChecksAsync(done: (List<ConversionChecks.Result>?, String?) -> Unit)
    fun restoreCarriedAsync(done: (Int?, String?) -> Unit)
    fun retireStagingAsync(done: (RetireOutcome) -> Unit)
    fun convertReadinessAsync(done: (ConvertReadiness?, String?) -> Unit)
    fun convertStatusAsync(done: (ConvertStatus?, String?) -> Unit)
    fun runConvertAsync(plan: ConvertPlan, progress: (String) -> Unit, done: (ConvertReport?, String?) -> Unit)
}

interface DiagnosticsFacade {
    val callLog: CallLog
    val turnLog: com.kbhatiya999.jarvis.domain.TurnLog
    fun loopHealth(): LoopHealth.Report
    fun outboxShadowSummary(): OutboxShadow.Summary
}
