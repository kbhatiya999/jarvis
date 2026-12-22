# Plan 143: Outbox defect fixes (O6)

Fixes the verified defects across plans 138–142 (`OutboxRecoveryTest` clock mismatch, double-application after approval/prune/reinstall, `SHAPE_APPLY_WITHDRAW`, review hold ordering, `Transport.CAPTURE` exclusion, partially approved `cleanPhoneCopy`, `WriteQueue.flush` snapshot merge, sending children of `PROPOSED` parents, `approve` rechecks, and rotating `sentIds` polling).

---

### 143/1.1

- **Test clock isolation (`OutboxRecoveryTest.kt`, `OutboxReviewTest.kt`, `OutboxTreeTest.kt`)**
  - Replaced `Jarvis.setUp(platform)` with `Jarvis.fresh(platform)` so tests never inherit an earlier test's singleton `Jarvis` instance and stale `FakePlatform.now` clock (fixing `OutboxRecoveryTest.releasesOnlyOrphanedAgedReviewCaptures`).
- **Prevent double application after approval, settle, prune, or reinstall (`PhoneChanges.kt`, `Inbox.kt`, `OutboxReview.kt`)**
  - `PhoneChangeLog.prune(now)` now never prunes a settled entry whose `capture` still has a `PROPOSED` sibling, preserving first-approval state locally while any sibling awaits review.
  - `Inbox.SET_STATUS_STATEMENT` is now idempotent when `c.status` already equals `$status` (using `WITH c, c.status = 'review' AS wasReview` so `settled_at` stays intact), while still refusing to reopen or downgrade a decided Capture.
  - `OutboxReviewUseCase.approve` immediately transitions the held Capture from `'review'` to `'filed'` on the first approval (so recovery after reinstall/clear never sees it, and subsequent sibling approvals skip redundant writes). Added `OutboxReviewUseCase.markCaptureFiled`.
- **Withdrawal apply script (`SkillParts.kt`, `docs/archive/2026-12-05/v3/gemini-skill.md`)**
  - Fixed `SHAPE_APPLY_WITHDRAW` to split comma-separated `v.ids` via `split(coalesce(v.ids, ''), ',')` (matching `SHAPE_APPLY_REORG_END`) and also accept `x.status IN ['new', 'needs-asking']`.
  - Updated `docs/archive/2026-12-05/v3/gemini-skill.md` and its two character counts (`166645` and `180284`). `SKILL_VERSION` stays `26` (no schema/contract bump), so the owner must re-paste the `jarvis` skill manually; the app will not auto-prompt.
- **Hold ordering and `Transport.CAPTURE` exclusion (`CaptureUseCase.kt`, `OutboxReview.kt`)**
  - `CaptureUseCase.captureTalk` now calls `commitReviewHold` before `captures.add(c, Inbox.REVIEW)` so a killed process cannot write a `'review'` Capture without its local `PROPOSED` entries.
  - `OutboxReview.planHold` returns `null` when any `Transport.CAPTURE` change belongs to the talk (matching `captureId`, `talk.captureId`, `"capture:$captureId"`, or `it.at in talk.startedAt..endedAt`), so journal entries and shared text are never held.
- **Partially approved `cleanPhoneCopy` (`GraphSyncUseCase.kt`, `Memory.kt`)**
  - Wired `fileReviewCapture` to `OutboxReviewUseCase.markCaptureFiled`; `cleanPhoneCopy` now moves partially approved held talks to `'filed'` instead of leaving them in `'review'`, while unapproved held talks still release as `'new'`.
- **Flush snapshot merge (`WriteQueue.kt`)**
  - `WriteQueue.flush` now records `snapshotById`, `sentIds`, and `updatedById` and re-reads `FILE` in `mergeAndSaveFlush` (both on normal completion and `CancellationException`), preserving concurrent adds, newer same-id replacements, and removals without moving removed/replaced entries to `FAILED`.
  - Limitation: synchronous `add`/`remove` are non-`suspend` (matching `WriteOutboxPort.remove`) and cannot acquire the `suspend` `Mutex` in pure `commonMain` without adding `expect/actual` or a dependency; a narrow cross-thread RMW window remains around the synchronous file save.
- **Proposed-parent send gating (`PhoneChanges.kt`, `GraphSyncUseCase.kt`)**
  - Added `PhoneChangeDeps.blockedByProposed(log)` (transitive across `ChangeTarget.createdIds`, including `task:`/`phone:` aliases); `GraphSyncUseCase.sendPhoneChanges` withholds blocked entries until the `PROPOSED` parent is approved.
- **Approve-time rechecks (`OutboxReview.kt`)**
  - Added `OutboxReview.requiredFeature(change)` and rechecked `Contract.supports(baseSet()?.handshake, neededFeature)` in `OutboxReviewUseCase.approve`.
  - `OutboxReview.verifyTargetUnchanged` now requires `REORG op=add_task` targets to still carry `"Project"` and falls through to `BASE_UPDATED` and `BASE_STATUS` checks instead of returning early.
- **Rotating `sentIds` polling (`GraphSyncUseCase.kt`)**
  - Replaced `.takeLast(100)` with rotating `nextSentPollChunk(changes.all())` (`SENT_POLL_CHUNK = 100`, `sentPollOffset`) so older `SENT`/`NEEDS_ASKING` entries are polled across cycles and never starve.
- **Regression tests added (not run in this environment)**:
  - Updated `OutboxRecoveryTest.kt`, `OutboxReviewTest.kt`, `OutboxTreeTest.kt`, `LoopRefreshTest.kt`, and `InboxWallTest.kt`.
- **Docs updated**: `docs/handover/README.md`, `docs/BEHAVIOR_SPEC.md`, `docs/archive/2026-12-05/v3/gemini-skill.md`.
