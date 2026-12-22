# 139 · Outbox shadow (O2): typed changes without applying

Implements task O2 of [docs/low-level/16-outbox.md](../low-level/16-outbox.md): turn real talks into typed changes using the proposals the mind already produces, validate them with pure rules, keep a bounded read-only shadow record on the phone, and display accepted/rejected counts in Diagnostics. Nothing is applied to memory, and the `:Capture` path is unchanged.

### 139/1.1

- **`domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/TypedChange.kt`** (pure, zero dependencies, iOS-safe):
  - `TypedChangeOp`: fixed list matching all 18 `ReorgRequest.Op` wire values plus `create`, `complete`, and `remind`. `create` does not require a target id; all other operations require one.
  - `ParsedDate`: calendar date (`year`, `month`, `day`) and/or `minuteOfDay`, populated outside `domain/` by code (`DateWords.read`).
  - `TypedChange`, `TypedChangeCandidate`, and `TypedChangeOutcome` (`Accepted` or `Rejected` with `reasons`).
  - `TypedChangeValidator`: checks that the operation is on the fixed list, the target id exists in the given catalogue (required when `op.requiresTarget`, checked if present otherwise), `whenText` produced a parsed date, and the quoted words were actually said (normalized whole-word match, min length 3). Any failure stays a rejected note with all reasons collected.
- **`domain/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/domain/TypedChangeTest.kt`**:
  - Unit tests covering valid `complete`/`create`, unknown operations (`edit`, `note`, `delete_all`, blank), missing target id, unknown target id (including optional target on `create`), unparsed date, missing/unsaid quotes, multi-reason rejection, normalization/min-length rules, and full op-list parity.
- **`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/OutboxShadow.kt`**:
  - Maps `talk.proposals` (no new model calls) into `TypedChangeCandidate` values: `Proposals.Action.ADD` maps to `"create"`, other actions pass `action.word`, `target` splits on `:` for the leading id, and `whenText` is parsed with `DateWords.read(whenText, today)` using `RoutineSchedule.Day`.
  - `OutboxShadowStore` persists `outbox_shadow.json` via `Platform.readFile`/`writeFile`/`deleteFile`, bounded to 100 records, 2,000 chars of user words per record, 14 days max age, and 256,000 chars total file size.
- **`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/CaptureUseCase.kt` and `Memory.kt`**:
  - Optional `shadowRecord` callback invoked right after `followTalkNow`/`sweepTalk` in `captureTalk`. Errors are caught and logged so `:Capture` is never affected.
- **`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/ScreenFacades.kt`, `MemoryScreenFacades.kt`, and `app/src/main/java/com/kbhatiya999/jarvis/SettingsHubs.kt`**:
  - `DiagnosticsFacade.outboxShadowSummary()` exposes the read-only summary.
  - `DiagnosticsScreen` renders a read-only **Shadow typed changes (read-only)** block with `Accepted: N` and `Rejected: M` chips plus the 10 most recent talk records (words snippet, op, target, parsed date, `OK` or `NOTE: <reasons>`).
- **Updated docs**: `docs/ui-design/requirements.md` (Settings → Diagnostics) and `docs/handover/README.md`.

#### What is measured vs not measured

- **Measured:** whether each proposal emitted by the existing `Mind` prompt uses an allowed operation, names an existing id from `catalogue.value.items`, has a date parseable by `DateWords.read`, and carries an exact normalized quote from the owner's words.
- **Not measured:**
  - `Proposals.Action.EDIT` and `Proposals.Action.NOTE` do not map to a specific `ReorgRequest.Op` yet, so they are truthfully rejected as not on the allowed list.
  - Semantic accuracy (whether the chosen id or date is actually the one the owner meant vs what Gemini later files) is not scored automatically; the owner inspects the shadow log alongside Gemini's filing.
  - Talks where `Mind` did not run (e.g. off the wall or empty proposals) produce no typed-change entries.
  - Because `gradle`/tests were not run in this environment, compilation and test results are unverified.
