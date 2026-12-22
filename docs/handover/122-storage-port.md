# 122 Storage port

Storage ports in domain words with the database behind them.

### 122/1.1

First slice of D5 (`docs/low-level/8-architecture-flaws.md`, A3). Pure Kotlin Multiplatform storage port interfaces and domain value types now live in `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/StoragePorts.kt` with no Cypher, no JSON types, no database names, and no extra dependencies (stdlib only):

- **Journal**: `JournalRecord` and `JournalCachePort` (`loadEntries`, `readAt`, `saveEntries`, `clear`). `JournalStore` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Journal.kt` implements `JournalCachePort`, with `JournalEntry.toDomainRecord()` and `JournalRecord.toJournalEntry()` edge mappers. Existing `entries(String)` / `save(...)` signatures stay unchanged to avoid overload collisions and caller breakage.
- **Catalogue**: `CatalogueSummary`, `CatalogueSnapshot`, and read-only `CatalogueCachePort` (`loadSnapshot`, `summaries`, `readAt`, `sourceKey`). `CatalogueStore` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt` implements it over `Catalogue.load(platform)`, with `CatalogueEntry.toDomainSummary()`. Write port is intentionally deferred so nothing drops the extra optional fields on `CatalogueEntry`.
- **Horizon**: `HorizonRoutineSummary`, `HorizonStepRecord`, `HorizonAppointmentRecord`, `HorizonSnapshot`, and read-only `HorizonCachePort` (`loadSnapshot`). `HorizonStore` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Horizon.kt` implements it over `Horizon.load(platform)`, with `toDomainSummary()` / `toDomain()` / `toDomainSnapshot()` mappers.
- **Working set**: `WorkingSetSummary` and `WorkingSetCachePort` (`loadSummary`, `clear`). `WorkingSetStore` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt` implements it, with `WorkingSet.toDomainSummary()`.
- **Write outbox**: `PendingWriteSummary`, `WriteFlushSummary`, and `WriteOutboxPort` (`pendingCount`, `failedCount`, `pendingWrites`, `failedWrites`, `remove`, `retryFailed`, `dismissFailed`, `dropKind`). `WriteQueue` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WriteQueue.kt` implements it, with `QueuedWrite.toPendingSummary()` and `FlushResult.toDomainSummary()`.
- **Safe caller switches (behaviour identical)**: `retryFailedWritesImpl` and `dismissFailedWritesImpl` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/HandOverBacklogOps.kt` now accept `outbox: WriteOutboxPort = queue` and call `retryFailed()` / `dismissFailed()`. `refreshWorkingSetImpl` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GraphSyncOps.kt` now checks `pendingWrites()` / `failedWrites()` and calls `dropKind("knob")` through `WriteOutboxPort`. `Memory.kt` was not edited.

What remains for later slices:
- Replacing `GraphStore.run(statement, params: JsonObject, write)` in `JournalReader`, `Catalogue.read`, `Horizon.read`, `WorkingSetReader.readRow`, and `WriteQueue.flush` with domain repository/command ports (no Cypher at callers).
- Full lossless domain models for `CatalogueEntry`, `WorkingSet`, and `Horizon.HRoutine` (depends on A2) so cache save ports can also move into `domain`.
- Enqueueing writes through domain commands instead of `QueuedWrite(statement, params)`.
- Switching remaining callers (`JournalOps.kt`, `Memory.kt`, `Templates.kt`, `PhoneSync.kt`, `Wall.kt`, `QueueOps.kt`) to the ports once their types/flows are decoupled from `Watchable`, `JsonObject`, and `GraphStore`.
- Tests and `docs/SCHEMA.md` (no schema change in this slice).
