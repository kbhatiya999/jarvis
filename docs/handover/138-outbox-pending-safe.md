# Plan 138: Keep pending phone changes until settled or withdrawn

Implements task O1 of [docs/low-level/16-outbox.md](../low-level/16-outbox.md) (items 1–3). Item 4 (`Overlay.kt` `hideItem` keeping reminders alive) is out of scope for this change.

---

### 138/1.1 Pending phone changes never expire, settle only with per-id evidence, and stay visible when `needs-asking`

- **Never prune `SENT`/`NEEDS_ASKING` phone changes by age** (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/PhoneChanges.kt`):
  - Removed the `UNSETTLED_MAX_AGE_MS` branch from `PhoneChangeLog.prune(now)` so `Transport.PHONE_CHANGE` entries in `SENT` or `NEEDS_ASKING` stay until settled or withdrawn.
  - Bookkeeping entries (`SPOKE`, `LAPSED`) still expire at `BOOKKEEPING_MAX_AGE_MS` / `BOOKKEEPING_UNSENT_MAX_AGE_MS`, `RAISED` still expires at `RAISED_MAX_AGE_MS`, and `LOCAL` entries still expire at `LOCAL_MAX_AGE_MS`.
  - Kept `UNSETTLED_MAX_AGE_MS` as an unused constant for reference and updated KDoc on `PhoneChange.stale(now)` and `prune(now)`.
- **Withdraw action for sent/needs-asking entries in the queue** (`QueueView.kt`, `ScreenFacades.kt`, `MemoryScreenFacades.kt`, `QueueSheet.kt`, `HandoverPane.kt`):
  - Added `QueueView.Action.WITHDRAW` and `QueueView.withdrawable(c)` for `Transport.PHONE_CHANGE` entries in `SENT` or `NEEDS_ASKING` whose kind is not `WITHDRAW`.
  - Filtered out entries named by a `ChangeKind.WITHDRAW` entry from `QueueView.of`'s phone list so withdrawn changes leave the list right away while the `WITHDRAW` entry remains queued for Gemini.
  - Added `suspend fun withdrawChange(id: String)` to `QueueFacade` and `HandoverFacade` (implemented in `MemoryQueueFacade` and `MemoryHandoverFacade`) and wired `"Withdraw"` buttons in `QueueSheet.kt` and `HandoverPane.kt` using `rememberCoroutineScope().launch`.
- **Settle `SENT` entries only with per-id evidence** (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GraphSyncUseCase.kt`):
  - Removed the `if (info.unsettledChanges == 0)` sweep that marked every local `SENT` change (and sent-era `UNSENT` `LAPSED`) `APPLIED` without evidence for that entry's id.
  - `WorkingSetReader.QUERY` (`core-coach/.../local/WorkingSet.kt`) already queries `MATCH (p:PhoneChange) WHERE p.status IN ['applied', 'rejected', 'needs-asking'] AND (p.id IN $sent OR ...)` and `GraphSyncUseCase.refreshWorkingSet()` already passes `sentIds` (up to the 100 latest `SENT`/`NEEDS_ASKING` phone-change ids). The apply scripts in `SkillParts.kt` never delete settled `:PhoneChange` nodes — they update `p.status`, `p.settled_at`, and `p.settled_by` and bump `PhoneSync.version`.
  - An id the database does not report in `info.settled` (for example, a recreated database or a missed write) stays `SENT`.
  - Why the old rule existed: `46/1.3` added it to drain local `SENT` entries when returning from Gemini Web handover, and `67/2` extended it to sent-era `UNSENT` `LAPSED` entries. Bookkeeping `LAPSED` entries already expire via `prune()`.
- **Keep `NEEDS_ASKING` entries in the overlay view** (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`, `core-coach/.../local/WorkingSet.kt`):
  - Removed `it.status != ChangeStatus.NEEDS_ASKING` from `Overlay.apply` and `Overlay.projectCatalogue` (reversing `33/4.2`'s silent drop).
  - Added `val needsAsking: Set<String> = emptySet()` to `Overlay.Result` (entry ids) and to `WorkingSet` (item ids, alongside `changedOnPhone`).
- **Tests updated (not run in this environment)**:
  - `LoopRefreshTest.anUnsettledEntryIsStaleAfterThreeDaysAndNeverLeavesByAge` (checks 15-day `SENT` and `NEEDS_ASKING` stay; 15-day `SPOKE`, `LAPSED`, and `RAISED` expire).
  - `QueueViewTest`: expects `Action.WITHDRAW` for `SENT`, plus `withdrawnSentChangeLeavesQueueAndWithdrawEntryIsNotWithdrawable`.
  - `HandOverEverythingTest.copyOnlyCopiesWithoutLaunchingAndSyncDrainClearsSentQueue`: verifies `ch1` stays `SENT` when `unsettled_changes == 0` without `settled` evidence, then settles to `APPLIED` once `settled` reports `ch1 -> applied`.
  - `OverlayTest.needsAskingStaysInTheViewMarkedAsNeedingThePerson`: verifies `Overlay.apply` and `Overlay.projectCatalogue` keep `NEEDS_ASKING` entries and mark `Result.needsAsking` and `WorkingSet.needsAsking`.
- **Docs updated**: `docs/BEHAVIOR_SPEC.md`, `docs/SCHEMA.md`, `docs/handover/README.md`.
