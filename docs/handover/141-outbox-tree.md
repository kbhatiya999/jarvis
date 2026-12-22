# Plan 141: Outbox tree projection, stable ids, and dependencies (O4)

Implements task O4 of [docs/low-level/16-outbox.md](../low-level/16-outbox.md) for the operations Gemini already has apply scripts for: one pure function decides what every `REORG` change does to both the working set and the catalogue tree, created `add_task` items use the `task:<changeId>` id the apply script mints (aliasing `phone:<changeId>`), and rejecting or withdrawing a change also lists and handles pending changes that depend on it. `SkillParts.kt` is unchanged.

---

### 141/1.1

- **One pure reorg decision (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`)**
  - Added `Overlay.decideReorg(...)` returning `ReorgDecision` (`NoOp`, `Conflict`, `Apply`) shared by both `Overlay.apply` and `Overlay.projectCatalogue` (which now accepts an optional `workingSet: WorkingSet? = null` so staleness checks cover both `CatalogueEntry.updatedMs` and `WorkingSet` timestamps).
  - Mirrors `SkillParts.SHAPE_APPLY_REORG_*` guards and cascades across `TERMINATE`/`RETIRE`/`DROP` (`cascade = "close"` closes/archives non-archived `IN` children and checks `values.ids`; `keep` leaves children alone; dropping a single task updates its live `Project` counts), `PAUSE`/`RESUME` (cascades to active/paused `IN` Wants), `MOVE` (updates `servesId` for `Project` or `homeId`/`homeKind`/`home` + old/new `Project` counts, enforcing `Area`/`Project`/`Resource` destination rules), `RENAME` (updates `title` in catalogue and working set plus children's `home`), `CONVERT` (`r2t`/`p2t`/`t2p` with empty-project / non-project-parent guards, clears schedule fields for `r2t`, rotates `code` into `altCodes`, removes `r2t` from working-set `routines`/`routine_rules`), `MERGE_AREA` (re-homes `IN` items and `SERVES` projects into the destination `Area`, enforces `values.count`, archives only the source `Area`), `ONLY_REMINDER`, `MOVE_DATE`, `MOVE_STEP`, `RESCHEDULE`, `SET_HORIZON`, `SET_FIT`, `WAIT_FOR`, and `ADD_TASK`.
  - Both `apply` and `projectCatalogue` now handle `ChangeKind.NOTE` carrying `PhoneChange.OP`, share `isAdditiveProposal` (preserving the `140/1.1` rule that non-additive `PROPOSED` entries never remove anything, reminders included), and maintain `catState` across chained entries.
  - Extended `conflicted(...)` to check `MOVE`, `RENAME`, `CONVERT`, `MERGE_AREA`, `RESUME`, and `ADD_TASK` when `remoteUpd > c.at`.
- **Stable created item ids and non-`today` horizon (`core-coach/.../local/PhoneChanges.kt`, `Overlay.kt`)**
  - Added `ChangeTarget.TASK_PREFIX = "task:"`, `ChangeTarget.phoneIdFor`, `ChangeTarget.taskIdFor`, and `ChangeTarget.createdIds(c)`.
  - `ADD_TASK` now creates `task:<changeId>` (matching `SkillParts.SHAPE_APPLY_REORG_ADD_TASK` `id: 'task:' + p.id`); `Overlay.resolveItemId` aliases `phone:<changeId>` to `task:<changeId>` whenever that task id is pending or already synced in `base`/`catalogue`.
  - Targetless `REMIND` continues to use `phone:<changeId>` (no deterministic Gemini apply script exists for `REMIND`).
  - `Overlay.apply` now adds all `ChangeTarget.createdIds` (and resolved `REMIND` targets) to `known` so `DONE` or other edits on a pending child are never orphaned, and emits `ADD_TASK` into `deadlines` for every horizon except `"future"` (keeping `"future"` in the catalogue/tree and `known`).
- **Dependent rejection and withdrawal (`PhoneChanges.kt`, `QueueView.kt`, `OutboxReview.kt`, `GraphSyncUseCase.kt`, `QueueSheet.kt`, `HandoverPane.kt`)**
  - Added `PhoneChangeDeps.withdrawnIds` and `PhoneChangeDeps.dependentsOf(rootId, log)` (transitive lookup over pending entries targeting any id created by `rootId`, including `task:`/`phone:` aliases).
  - `QueueView.Entry` and `QueueView.ReviewEntry` expose `dependentIds` and `dependentLabels`; `QueueSheet` and `HandoverPane` display `"Also rejects: ..."` / `"Also removes: ..."` when non-empty.
  - `OutboxReviewUseCase.reject` and `giveToGemini` remove `PROPOSED`/undoable `UNSENT` dependents together, emit `WITHDRAW` for any already-sent/`NEEDS_ASKING`/queued dependents (never silently dropping), cancel alarms, and finish all touched held Captures.
  - `GraphSyncUseCase.withdrawChange` withdraws/rejects dependents together (calling `rejectReviewChange` for `PROPOSED` dependents, removing local `UNSENT` dependents, emitting `WITHDRAW` for root + sent dependents). `GraphSyncUseCase.undoChange` refuses if any dependent is `PROPOSED`, `SENT`, `NEEDS_ASKING`, queued, or `CAPTURE`, otherwise undoes local `UNSENT` dependents together.
- **Tests written (not run in this environment)**:
  - Updated `OverlayPhase3Test.kt` and `OutboxReviewTest.kt` for `task:<changeId>` on `ADD_TASK`.
  - Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OutboxTreeTest.kt`.
- **Docs updated**: `docs/handover/README.md`, `docs/BEHAVIOR_SPEC.md`.
