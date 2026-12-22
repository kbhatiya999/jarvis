# Plan 142: Outbox recovery for stranded review captures (O5)

Implements the recovery half of task O5 in [docs/low-level/16-outbox.md](../low-level/16-outbox.md): if a phone is lost, reinstalled, or its files cleared while a talk is held as `:Capture {status: 'review', by: 'phone'}` (`140/1.1`), its `PhoneChange` entries (`PROPOSED`, `talk:<captureId>:<n>`) are gone and the Capture would otherwise sit unfiled forever.

---

### 142/1.1

- **Read port and Neo4j adapter (`MemoryReadPort`, `Neo4jMemoryReads`)**
  - `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/ReadPorts.kt`: added `readReviewCaptureIds(olderThanMs: Long): List<String>` to `MemoryReadPort`.
  - `adapter-neo4j/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/neo4j/Neo4jMemoryReads.kt`: implemented `readReviewCaptureIds` with `REVIEW_CAPTURE_IDS_QUERY` (`MATCH (c:Capture) WHERE c.status = 'review' AND c.by = 'phone' AND coalesce(c.ended_at, c.started_at) <= datetime({epochMillis: $olderThanMs}) RETURN c.id AS id ORDER BY coalesce(c.ended_at, c.started_at) ASC LIMIT 100`). Runs as a read through the walled `GraphStore`.
- **Sync-time recovery and race guards (`GraphSyncUseCase.kt`, `Memory.kt`)**
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GraphSyncUseCase.kt`: added optional `readReviewCaptureIds` lambda (wired in `Memory.kt` to `memoryReads.readReviewCaptureIds(olderThanMs)`), `REVIEW_RECOVERY_MIN_AGE_MS = 10 * 60_000L`, `captureIdFromTalkChangeId`, and `recoverOrphanedReviewCaptures()` invoked during `refreshWorkingSet()` (only when `wall()` and `isGraphReady()` hold; read failures are logged and swallowed, `CancellationException` rethrows).
  - For each returned Capture id not known on this phone, calls the existing `releaseReviewCapture` path (`OutboxReviewUseCase.releaseCaptureAsNew` → `Inbox.setStatusWrite(capId, Inbox.NEW, atMs)`), moving it back to `'new'` so Gemini files it (`WHERE c.status = 'review'` keeps the write safe against concurrent transitions).
  - **Race guards**:
    - Never releases a Capture ended less than 10 minutes ago (`olderThanMs = now() - REVIEW_RECOVERY_MIN_AGE_MS`).
    - Never releases a Capture that has any `PhoneChange` entry in `changes.all()` (matched by `c.capture` or by parsing `talk:<captureId>:<n>`).
    - Never releases a Capture that has a pending or set-aside (`queue.items() + queue.setAside()`) `Inbox.STATUS_KIND` write (`capture-status:<id>`, phone already decided), `Inbox.KIND` write (Capture still being committed), or `PhoneSync.KIND` write referencing that capture.
- **`:Capture` path kept**: removing `:Capture` from the phone and skill waits for O2 accuracy evidence.
- **Tests written (not run in this environment)**:
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OutboxRecoveryTest.kt`.
- **Docs updated**: `docs/handover/README.md`, `docs/BEHAVIOR_SPEC.md`, and `docs/low-level/16-outbox.md`.
