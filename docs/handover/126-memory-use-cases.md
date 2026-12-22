# 126 Memory split into use cases

The first use cases move out of the one Memory object.

### 126/1.1

First three low-dependency slices extracted out of `Memory` extension files into cohesive `internal` use-case classes taking explicit ports and callbacks (no reference to `Memory`). `Memory` keeps its public API, mutable state, and threading unchanged, delegating through lazy properties to each use case. The `*Ops.kt` files keep thin forwarders so callers and source-reading tests remain unchanged.

**Moved:**
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/JournalUseCase.kt` — journal read, write, inbox-wall capture, delete, opened-refresh, and sort-in-Gemini logic extracted from `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/JournalOps.kt` (`journalToInbox`, `journalBlockerImpl`, `journalImpl`, `refreshJournalImpl`, `journalOpenedImpl`, `deleteJournalImpl`, `sortJournalInGeminiImpl`). Wired via `Memory.journalUseCase` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt`.
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TodayCardsUseCase.kt` — Today Climb cards, Stuck cards, and Stuck card exits extracted from `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/CardsOps.kt` (`todayCardsImpl`, `stuckCardsImpl`, `stuckExitImpl`). Wired via `Memory.todayCardsUseCase`.
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueFlushUseCase.kt` — outbox flushing, daily keep-awake heartbeat, and network-back retry orchestration extracted from `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueOps.kt` (`flushQueueImpl`, `heartbeatImpl`, `onNetworkBackImpl`). Wired via `Memory.queueFlushUseCase`.

**Left in place (intentionally, for source-text guard tests or larger dependency graphs):**
- `QueueOps.kt` search (`searchHereImpl` / `searchSource`) stays in `QueueOps.kt` because `ChatsGuardTest` asserts `QueueOps.kt` is the only file outside `Chats.kt` calling `allLines(`.
- `JournalOps.kt` navigation and `reorganiseByVoiceImpl` stay in `JournalOps.kt` because `ReorgByVoiceTest` inspects `MemorySources.code()` for `reorganiseByVoiceImpl`.
- `SetupSignalsOps.kt` stays in place because `SetupRegistryGuardTest` checks `MemorySources.code()` for `ReAuthEvent.ProviderRejected(p.snapshotId)`.
- Remaining `*Ops.kt` files (`AttentionOps.kt`, `CaptureOps.kt`, `GraphSyncOps.kt`, `HandOverBacklogOps.kt`, `HandoverSessionOps.kt`, `LivingDayOps.kt`, `NowActionOps.kt`, `NowBriefOps.kt`, `SetupOps.kt`, `TrayContextOps.kt`, `V2Ops.kt`, `VoiceEditOps.kt`, `VoiceToolsOps.kt`, `WakeLifecycleOps.kt`, `WakePlanOps.kt`), the rest of `CardsOps.kt` and `QueueOps.kt`, and `Memory.kt` itself remain to be split in follow-up slices once their callers/tests are updated.
- App screens still call `Memory` directly (A5 in `docs/low-level/8-architecture-flaws.md`).

**Not run:** Gradle/tests were not executed in this step (per task instruction). Compile-time verification was done by reading every referenced declaration and guard test.
