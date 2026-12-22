# Plan 140: Outbox review on the phone (O3)

Implements task O3 of [docs/low-level/16-outbox.md](../low-level/16-outbox.md): hold talks whose proposals all validate and map cleanly to supported phone changes so the person reviews, approves, rejects, or gives the whole talk back to Gemini before anything is sent or applied.

---

### 140/1.1

- **One owner per talk (`Capture.status = 'review'`)**
  - `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HardRules.kt`: added `"review"` to `CAPTURE_STATUSES` (mirrored in `Contract.CAPTURE_STATUSES`, `ContractCheck.UNKNOWN_CAPTURE_STATUS`, and `docs/SCHEMA.md`).
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt`: updated only the vocabulary token in `GRAPH_CAPTURE` (`new|filed|discarded|needs-asking|review`) so `ContractTest` and `HardRulesSkillAgreementTest` stay aligned; Gemini queries still read only `new|needs-asking` with no skill logic change.
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Inbox.kt`: added `REVIEW = "review"`, parameterized `STATEMENT` with `c.status = $status` (`Inbox.write(c, status = NEW)`), and added `STATUS_KIND = "capture-status"`, `SET_STATUS_STATEMENT` (`MATCH (c:Capture {id: $id}) WHERE c.status = 'review' AND $status IN ['new', 'filed', 'discarded'] SET c.status = $status, c.settled_at = CASE WHEN $status = 'new' THEN null ELSE datetime({epochMillis: $at}) END RETURN c.id AS id`), and `setStatusWrite(...)`.
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Wall.kt`: allowed `Inbox.SET_STATUS_STATEMENT` in `WalledGraph.allowed`; added optional `status: String = Inbox.NEW` to `CaptureWriter.add` / `InboxWriter.add`.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueFlushUseCase.kt`: included `Inbox.STATUS_KIND` in the wall flush filter.
- **Mapping and hold logic (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/OutboxReview.kt`, `OutboxShadow.kt`, `CaptureUseCase.kt`)**
  - Extracted `OutboxShadow.candidateOf(proposal, today)` so O2 shadow and O3 review share one proposal-to-`TypedChangeCandidate` translation.
  - A talk is held only when: `wall()` is on, `talk.proposals` is non-empty, `talk.forGemini` is empty, it is not a typed thread (`isTypedThread || talk.where == "chat (typed)"`), no non-proposed/non-local/non-bookkeeping/non-`RAISED` `PhoneChange` occurred during `talk.startedAt..endedAt`, every proposal passes `TypedChangeValidator`, and every proposal maps cleanly with handshake feature support (`Contract.supports`). Otherwise the talk goes to Gemini unchanged (`status = 'new'`, `changesReady`, zero `PROPOSED` entries).
  - Mapping by target type (never using `ReorgRequest.Op.RESCHEDULE` rhythm op):
    - `complete` → `DONE` (`for_date` if a day was said; checks `F_RESULT_FOR_DATE` when `for_date` is present)
    - `drop` (Task only) → `REORG op=drop` via `ReorgRequest.preview`/`change`
    - `reschedule` dated task/appointment → `REORG op=move_date to=<ms>` via `ReorgRequest.preview`/`change`
    - `reschedule` planned step only → `LATER until=<ms>`
    - `create` with a time and no target → `REMIND text, at` (new items only, `target.id = null`)
    - `create` under a Project → `REORG op=add_task text, to=title` via `ReorgRequest.preview`/`change`
  - Ids follow `talk:<captureId>:<n>`. Snapshot keys (`old_value`, `quote`, `base_updated`, `base_status`, `base_due`, `base_step`) live in `PhoneChange.values`.
  - Held talks skip `changesReady` and write `Capture` with `status = 'review'` before committing `PROPOSED` entries.
- **`ChangeStatus.PROPOSED`, overlay, and lifecycle guards**
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/PhoneChanges.kt`: added `ChangeStatus.PROPOSED`, `PhoneChange.APPROVED_AT` (and `QUOTE`/`OLD_VALUE`/`BASE_*`), and `PhoneChange.ageAt` (`long(APPROVED_AT) ?: at`). `stale()` and `prune()` count from `ageAt`, `add()` may replace `PROPOSED`, and `PROPOSED` is never pruned, queued, or sent.
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt`: added `proposedOnPhone: Set<String> = emptySet()`.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`: added `Result.proposed`. In both `apply` and `projectCatalogue`, only additive `PROPOSED` entries apply (new `REMIND` with `target.id == null`, or `REORG op=add_task`). Non-additive proposals (`DONE`, `drop`, `move_date`, `LATER`, target-bearing `REMIND`) only mark `changedOnPhone`/`proposedOnPhone` and leave reminders, alarms, deadlines, and catalogue rows untouched.
  - `HandOverBacklogUseCase.kt` (`clearSyncedQueue`), `GraphSyncUseCase.kt` (`settleFromSync`, `cleanPhoneCopy` releasing unapproved held Captures as `'new'` before deleting proposals, `withdrawChange` rejecting `PROPOSED` locally without emitting `WITHDRAW`, `sayPlanChanges`), `Memory.kt` (`followUpUnanswered`), `ItemHistory.kt`, `ReorgUndo.kt`, `WakeLifecycleUseCase.kt`, and `LivingPhoneData.kt` all ignore `PROPOSED` entries so proposals never look sent, done, or acted on.
- **Approve, Reject, and Give to Gemini (`OutboxReviewUseCase`, `Memory.kt`, `ScreenFacades.kt`, `MemoryScreenFacades.kt`)**
  - Approve rechecks that the target exists and is unchanged (idempotent if already decided), sets `UNSENT` + `approved_at` while keeping `at` = talk time, transitions the Capture to `'filed'` when all sibling entries are decided, then runs `recomputeView`, `schedulePhoneSend`, and `planNextWake`.
  - Reject deletes the entry, cancels any alarm created by a proposed new `REMIND`, transitions the Capture to `'filed'` (if any sibling was approved) or `'discarded'`, and runs `recomputeView` and `planNextWake`.
  - Give to Gemini is offered only before the first approval: releases the Capture as `'new'`, cancels proposed alarms, deletes the talk's `PROPOSED` entries, and recomputes/replans.
  - Never calls `patchWs` or `patchCatalogue`.
- **Queue UI (`QueueView.kt`, `UiShellContract.kt`, `QueueSheet.kt`, `HandoverPane.kt`)**
  - Added `ReviewEntry` / `ReviewTalk` / `reviewTalks` / `reviewCount` / `totalCount` / `hasAny` to `QueueView.View`, updated `title()` and `UiShellContract.pill()`, and exposed `approveReviewChange`, `rejectReviewChange`, and `giveReviewTalkToGemini` on `QueueFacade` and `HandoverFacade`.
  - Rendered a `"For your review (N)"` group in `QueueSheet` and `HandoverPane` showing each change in words, old value beside new, the quoted sentence, compact content-sized purpose-coloured **Approve** (green) and **Reject** (red/warn) buttons, and **Give to Gemini** (blue) per talk while unapproved.
- **Tests written (not run in this environment)**:
  - Updated `InboxTest.kt` and `WallTest.kt`.
  - Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OutboxReviewTest.kt`.
- **Docs updated**: `docs/handover/README.md`, `docs/SCHEMA.md`, `docs/BEHAVIOR_SPEC.md`, `docs/DECISIONS.md` (ADR-026), and `docs/ui-design/requirements.md`.
