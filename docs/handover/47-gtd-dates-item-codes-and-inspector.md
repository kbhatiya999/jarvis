# Plan 47: GTD Date/Time Clarity, `<KIND>-<num>` Item Codes, Complete `:Event` History & `ItemDetailScreen`

Three self-contained implementation phases (`47/1.x`–`47/3.x`) designed in Rounds 1–4. Phase 1 is 100% phone-side **GTD Date/Time Clarity** with zero `Contract` or Skill v20 changes; Phase 2 atomically adds complete `:Event` history, PARA Cypher fixes, `:Counter` `<KIND>-<num>` codes, backfill, and `SKILL_VERSION = "20" -> "21"`; Phase 3 adds the lean nested `"item"` route (`ItemDetailScreen`), merged history timeline, everyday GTD controls, and row navigation across screens.

---

### 47/1.1 GTD Date/Time Model & Candidate Separation (Phase 1)

- Expanded `WorkingSet.Appointment` and `WorkingSetReader.QUERY` in [WorkingSet.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt) to fetch `ends_at` (`endMs: Long? = null`), and added `nudgeWindowMs: Long? = null` (`window_end`) on `WorkingSet.Deadline`.
- Expanded `CatalogueEntry` and `Catalogue.QUERY` in [Catalogue.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt) with `startsMs`, `endsMs`, `winStart`, `winEnd`, `timeAnchor`, `outcome`, `waitingOn`, `wakeAtMs`, and `heavy`.
- Updated [Plain.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Plain.kt) (`Plain.dueRow`) and [NowPicker.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowPicker.kt) (`dueLine`, `nextNudgeMs`) so firm deadlines render as **`Due <date> (firm)`** (`hard = true`), non-firm targets as **`Target <date>`** (`hard = false`), and `Hurdle:` / `DEPENDS_ON` tips never suppress or mask `due_at` / firmness.
- Updated `Candidate` and `EditCandidates` in [EditLane.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/EditLane.kt) and [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) so `dueMs` / `dueKind` and `nudgeMs` are stored separately (preventing planned-step deduplication from discarding `due_at` or conflating nudge time with deadline).

### 47/1.2 Phone Screen Date/Time Clarity (`Now`, `DayPlan`, `Review`, `Structure`) (Phase 1)

- Updated [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt) to display the unmasked `dueLine` alongside hurdle/dependency context and an explicit `Nudge:` hint while preserving the calm 3-block layout (`PlanAheadGuardTest`, `StructureScreenGuardTest`, `LivingDayGuardTest`).
- Updated [DayPlanScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/DayPlanScreen.kt) to show `starts_at–ends_at` on `Appointment`s, label `Nudge: <time>` explicitly apart from `Due <date> (firm)` / `Target <date>` on `bandPicks`, and include project/week firmness + due/nudge dates on candidate pickers.
- Updated [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt) to render `ends_at` in `Upcoming Appointments`, preserve `startMs–endMs`, `firm`/`Target` labels, routine `win_start–win_end`, and explicit `Nudge:` clock times in `formatAgendaItem()`, and show project `due_at`/`due_kind` on `Stalled projects`.
- Updated [ParaScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt) (read-only) and [ParaTree.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaTree.kt) to distinguish `Due (firm)` / `Target` on Projects (plus `Nudge:`), display routine windows/`time_anchor`, and surface calm appointment/task date subtitles via `rowLine`.

### 47/1.3 Phase 1 Spec, Tests & Verification (Phase 1)

- Updated [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md) with the explicit `Due (firm)` / `Target` / `Nudge:` / `Appointment` `starts_at–ends_at` clarity rules and expanded/verified unit & guard suites in [NowPickerTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/NowPickerTest.kt), [EditLaneTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/EditLaneTest.kt), [SuggestTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/SuggestTest.kt), [ParaTreeTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/ParaTreeTest.kt), [WorkingSetTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/WorkingSetTest.kt), and [CatalogueTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/CatalogueTest.kt).

---

### 47/2.1 `:Counter` Schema, `SCHEMA.md` & `<KIND>-<num>` Backfill (Phase 2)

- Added singleton `:Counter {id: 'codes', project: 0, task: 0, routine: 0, appointment: 0}` constraint (`counter_id`), unique constraint `want_code` (`(n:Want) REQUIRE n.code IS UNIQUE`), and `SEED_ONE` seeding in [MemorySchema.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySchema.kt) while keeping `Contract.SCHEMA_VERSION = 5`.
- Documented `:Counter`, `Want.code`, `Want.alt_codes`, `'nudge_planned'`, and `Contract.F_ITEM_CODES` in [SCHEMA.md](../SCHEMA.md), regenerated [init.cypher](../init.cypher), and verified `SchemaDocGuardTest`.
- Added idempotent `WantCode.backfillQueries` + `Memory.backfillWantCodes()` assigning sequential `<KIND>-<num>` codes across **all** `:Want` nodes (`PROJECT-`, `TASK-`, `ROUTINE-`, `APPOINTMENT-`, including archived/done, ordered by `created_at, id`), leaving `Area`, `Resource`, plain `Note`, and `Obstacle` uncoded.
- Preserved old codes in `Want.alt_codes` and allocated new `<NEW_KIND>-<num>` codes when converting between `Task`, `Project`, and `Routine` (`t2p`/`p2t`/`r2t`); surfaced `"Pending sync"` for pre-sync `phone:<id>` reminders rather than generating conflicting offline numbers.

### 47/2.2 Complete `:Event` History & Strict PARA Cypher Fixes (Phase 2)

- Added `'nudge_planned'` to `Contract.EVENT_TYPES` in [Contract.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Contract.kt) and `SkillParts.GRAPH_ACTING` in [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt).
- Added `:Event` creation (`type: 'nudge_planned'` / `type: 'transition'`) to all state/time mutations across [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt) and direct `!wall` writes in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt): `setHorizon` + `SHAPE_APPLY_REORG_HORIZON`, `SHAPE_PLAN_STEP` / `SHAPE_PLAN_PHONE_STEP`, `SHAPE_WAIT_FOR` / `SHAPE_APPLY_REORG_WAIT_FOR`, `SHAPE_ARCHIVE`, `SHAPE_APPLY_REORG_PAUSE`, `SHAPE_APPLY_REORG_END`, `SHAPE_APPLY_REORG_CONVERT`, `SHAPE_APPLY_REORG_TIME`, `SHAPE_APPLY_REORG_FIT`, `SHAPE_APPLY_REORG_ADD_TASK`, and `blockItem`.
- Fixed both PARA bugs in [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt): in `SHAPE_APPLY_REORG_CONVERT`, added `REMOVE w:Task:Note` on `t2p` (`Project` is never `:Note`) and `SET w:Task:Note` on `p2t`/`r2t`; in `SHAPE_APPLY_REORG_MOVE`, captured `SERVES` Area `from_id` when relocating a `Project`.

### 47/2.3 `WantCode` ASR Normalizer & Candidate Resolution (Phase 2)

- Added [WantCode.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WantCode.kt) in shared `memory/` normalizing spoken ASR forms (`"task 12"`, `"task dash 12"`, `"task number 12"`, `"task twelve"`, `"project 3"`) -> `TASK-12` / `PROJECT-3`.
- Projected `code` and `alt_codes` into [WorkingSet.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt), [Catalogue.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt), [FastReads.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/FastReads.kt), [ParaTree.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaTree.kt), and `Candidate` ([EditLane.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/EditLane.kt)).
- Placed exact `WantCode.parse` lookup (`code` and `altCodes`) first in `resolveVoiceCandidate`, `resolvePlanningCandidate` ([Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt)), and `EditCandidates` before fuzzy title matching.

### 47/2.4 Atomic Skill v21 & Code Badges (Phase 2)

- Bumped `SkillText.SKILL_VERSION` (`"20"` -> `"21"`) in [SkillText.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillText.kt) and added `Contract.F_ITEM_CODES` (`SKILL_21 = 21`) in [Contract.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Contract.kt).
- Updated [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt) creation shapes (`SHAPE_FILE_TASK`, `SHAPE_FILE_PROJECT`, `SHAPE_FILE_INBOX`, `SHAPE_BATCH_TASKS`) to allocate `:Counter` codes atomically, extended `Op.MOVE_DATE` (`values.due_kind`, `values.end`), added `Op.SET_FIT`, `Op.WAIT_FOR`, and `Op.ADD_TASK` in [ReorgRequest.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ReorgRequest.kt) + apply shapes (`SHAPE_APPLY_REORG_FIT`, `SHAPE_APPLY_REORG_WAIT_FOR`, `SHAPE_APPLY_REORG_ADD_TASK`), updated `SkillKit` lane budgets, and regenerated [gemini-skill.md](../archive/2026-12-05/v3/gemini-skill.md) + `PromptGoldenTest`.
- Surfaced compact `[KIND-N]` / `"Pending sync"` tags across [DayPlanScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/DayPlanScreen.kt), [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt), and [ParaScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt) while keeping [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt) calm.

---

### 47/3.1 Nested `"item"` Route & Merged Offline/Online History Timeline (Phase 3)

- Added `Screens.ITEM = "item"` (outside `Screens.ALL`) and `ScreenRequest.itemId` in [Screens.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Screens.kt), wired nested `inspectedItemId` / `backItems` stack in [JarvisViewModel.kt](../../app/src/main/java/com/kbhatiya999/jarvis/JarvisViewModel.kt) + [MainActivity.kt](../../app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt), and extended `Tools.SHOW_SCREEN` ([Tools.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Tools.kt)) + `Memory.showItem` ([Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt)) to open `"item"` for a named or `<KIND>-<num>` item by voice/chat.
- Added [ItemHistory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ItemHistory.kt) + `x.was IS NULL` filtering in [FastReads.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/FastReads.kt) and `Memory.loadItemHistory`, merging cached Neo4j `:Event` rows with unsettled local `PhoneChange` / `QueuedWrite` entries (`pending` / `"Pending sync"` badge).

### 47/3.2 Lean `ItemDetailScreen` (History + Everyday GTD Controls) (Phase 3)

- Created nested [ItemDetailScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ItemDetailScreen.kt) built strictly from [UiKit.kt](../../app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt) `Block`/`Group`/`PrefRow`/`ChoiceChip`/`Chip`/`AppButton` components (`BlockGuardTest`, `ButtonPurposeGuardTest`, `ItemDetailGuardTest`):
  - **Readout + History:** Code (`[TASK-12]` or `"Pending sync"`), parent home, read-only `Heavy` chip, hurdles/protocols/`depends_on`, Project `outcome` + tappable child Next Actions (`"Stalled: needs a Next Action"` + inline `Add Next Action`), and merged Event History timeline.
  - **Everyday GTD controls:** `Done`, `Horizon` (`today`/`week`/`month`/`future`) + `Band`, Context `fit` (`desk`/`home`/`calls`/`anywhere`), `Due (firm)` / `Target (soft)` / `None` (`due_kind`) or `Appointment` `starts_at`/`ends_at`, `Nudge` presets + clear, `Wait for` (`waiting_on` + `wake_at`), and `Pause`/`Resume`.
  - Kept rare structural PARA surgery (`Move home`, `Convert`, `Archive`) in Gemini rather than crowding mobile.
- Extended [Overlay.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt) (`Overlay.apply` + `Overlay.projectCatalogue`) and `Memory` projection (`projectedCatalogue`, `runItemMutation`) so `SET_FIT`, `WAIT_FOR`, `MOVE_DATE` (`due_kind`/`end`), `PAUSE`/`RESUME`, and `ADD_TASK` update `NowScreen`, `DayPlanScreen`, `ParaScreen`, `ReviewScreen`, and `ItemDetailScreen` immediately pre-sync.

### 47/3.3 Navigation Wiring & Final Guard Verification (Phase 3)

- Wired row/card taps on [ParaScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt), [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt), [DayPlanScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/DayPlanScreen.kt), and [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt) to `vm.openItem(id, returnRoute)` (`StructureScreenGuardTest` and `PlanAheadGuardTest` green).
- Added unit and guard coverage in [WantCodeTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/WantCodeTest.kt), [Phase2IntegrationTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/Phase2IntegrationTest.kt), [ItemHistoryTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/ItemHistoryTest.kt), [OverlayPhase3Test.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OverlayPhase3Test.kt), [Phase3ItemInspectorTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/Phase3ItemInspectorTest.kt), and [ItemDetailGuardTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/ItemDetailGuardTest.kt), updated [ARCHITECTURE.md](../ARCHITECTURE.md) + [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md), and cleared all `> IN PROGRESS` markers.
