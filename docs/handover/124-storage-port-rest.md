# 124 Storage port, the rest

Readers and the write outbox go through domain ports.

### 124/1.1

Second slice of D5 (continuing `docs/handover/122-storage-port.md`). Remote repository and outbox flush ports now live in `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/StoragePorts.kt` (stdlib only, no Cypher, no JSON types, no database names, KMP-clean):

- **Ports added to `StoragePorts.kt`**:
  - `JournalRepositoryPort` (`readRecent(): List<JournalRecord>`).
  - `CatalogueRepositoryPort` (`readSummaries(): List<CatalogueSummary>`).
  - `HorizonRepositoryPort` (`readSnapshot(nowMs, sourceKey): HorizonSnapshot`).
  - `WorkingSetRepositoryPort` (`readSummary(timeZone, trackedCaptureIds, sentChangeIds, nowMs, sourceKey): WorkingSetSummary?`).
  - `WriteOutboxFlusherPort` (`flushPending(only: Set<String>? = null): WriteFlushSummary`).
- **Adapters added in `core-coach`** (existing `QUERY`, `read`, `readRow`, `fromRow`, and `WriteQueue.flush` signatures and stored queue format stay unchanged so existing queued writes on phones still load and source-guard/unit tests stay intact):
  - `GraphJournalRepository` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Journal.kt` implements `JournalRepositoryPort` over `JournalReader.read(graph)`.
  - `GraphCatalogueRepository` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt` implements `CatalogueRepositoryPort` over `Catalogue.read(graph)` and exposes `readAll()` for lossless cache saves.
  - `GraphHorizonRepository` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Horizon.kt` implements `HorizonRepositoryPort` over `Horizon.read(graph, nowMs, sourceKey)` and exposes `readFull(...)` for lossless cache saves (`Horizon.kt` keeps `graph.run(QUERY)` for `PlanAheadGuardTest`).
  - `WorkingSetRead` and `GraphWorkingSetRepository` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt` implement `WorkingSetRepositoryPort` over `WorkingSetReader.readRow` / `fromRow` and expose `readCopy(...)` returning both `PhoneCopy` and `WorkingSet` so callers never handle raw JSON row maps.
  - `GraphWriteOutboxFlusher` in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WriteQueue.kt` implements `WriteOutboxFlusherPort` over `WriteQueue.flush(graph, only)`.
- **Callers switched in `shared`** (behaviour identical, default-argument injection matching `122/1.1`):
  - `refreshJournalImpl` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/JournalOps.kt` now takes `journalRepo: JournalRepositoryPort = GraphJournalRepository(graph)`.
  - `refreshWorkingSetImpl`, `refreshCatalogueIfStaleImpl`, and `refreshHorizonIfStaleImpl` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GraphSyncOps.kt` now go through `GraphWorkingSetRepository.readCopy(...)`, `GraphCatalogueRepository.readAll()`, and `GraphHorizonRepository.readFull(...)` (no direct `WorkingSetReader.readRow` / `fromRow`, `Catalogue.read`, `Horizon.read`, or raw JSON row map in `GraphSyncOps.kt`).
  - `flushQueueImpl` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueOps.kt` now takes `flusher: WriteOutboxFlusherPort = GraphWriteOutboxFlusher(queue, graph)`.

What still remains for later slices:
- Full lossless domain models for `CatalogueEntry`, `WorkingSet`, and `Horizon.HRoutine` (depends on A2) so `readAll()`, `readFull(...)`, `readCopy(...)`, and cache save ports can move into `domain` with no `core-coach` types leaking above the adapter.
- Enqueueing writes through domain commands instead of `QueuedWrite(statement, params)`.
- Switching remaining callers (`Memory.kt`, `Templates.kt`, `PhoneSync.kt`, `Wall.kt`, and remaining direct `JournalReader` / `WriteQueue` uses in `JournalOps.kt` / `QueueOps.kt`) once decoupled from `Watchable`, `JsonObject`, and `GraphStore`.
- Adding direct unit tests for the new repository/flusher adapters and verifying compilation on Android and iOS targets (no builds/tests were run in this step).

The working-set adapter is in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSetRepository.kt`, beside `PhoneCopy`.
