# Plan 52: Skill v22 Holistic PARA/Routine Redesign & App Fidelity

Aligns Skill v22 (`SKILL_VERSION = "22"`, `SCHEMA_VERSION = 5`) and the Android/KMP app so Gemini can inspect and holistically redesign PARA + Routines + Resources + Obstacles/Protocols with `0s` sync propagation, midnight-safe `rrule` slots, `Overlay` conflict fidelity, and `prep_lead_min` pre-window readiness coaching.

---

### 52/1.1 Schema, Contract & Docs (`SKILL_VERSION = "22"`, `F_PREP_LEAD`)
- Bumped `SkillText.SKILL_VERSION = "22"` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillText.kt`, kept `Contract.SCHEMA_VERSION = 5`, and added additive feature flag `Contract.F_PREP_LEAD = "prep_lead"` (`FEATURE_SINCE` `22`) in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Contract.kt`.
- Documented optional `prep_lead_min` on `:Routine` and `:Appointment` plus `EXPECTED_SKILL_VERSION = 22` in `docs/SCHEMA.md`.

### 52/1.2 Instant Graph Propagation, Resolved Obstacles & Blocker Labels
- Extended `WorkingSetReader.QUERY`, `WorkingSet.Routine`, `WorkingSet.Appointment`, and `WorkingSet` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt` to project `prep_lead_min` (routines + appointments), `upd_ms` and `by` (routines), and `max_upd_ms` across active non-vault `Want|Note|Area|Resource|Obstacle|Person` nodes.
- Filtered resolved/dropped/done `:Obstacle`s and archived `:Want`s in `WorkingSetReader.QUERY`'s `hurdles` subquery (`AND NOT coalesce(o.status, 'active') IN ['resolved', 'dropped', 'done'] AND NOT (w)-[:IN]->(:Archive)`), matching `Catalogue.QUERY`.
- Persisted `maxUpdatedMs` on `PhoneCopy` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/PhoneCopy.kt`), projected `prep_lead_min` in `Catalogue` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt`), updated `Memory.refreshWorkingSet()` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt`) to force `refreshCatalogueIfStale` and `refreshHorizonIfStale` when `syncBumped || maxUpdChanged`, and updated `Memory.blockItem()` to create `:Obstacle:Note` nodes.

### 52/1.3 Midnight Rollover, `withoutCovered` & `Overlay` Fidelity
- Updated `RoutineSchedule.slots` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/RoutineSchedule.kt`) so cached `ws.routines + ws.ruleRoutines` expand cleanly across midnight (`!sameDay`) while stripping yesterday's `reported` scalar and relying strictly on ISO-dated `r.reports`.
- Updated `RoutineSchedule.withoutCovered` so distinct Gemini-planned pre-`win_end` nudges (`Contract.isGeminiBy(by) && dueMs < slot.endMs`) survive on routine days while keeping `phone-skill` and at-or-after-`win_end` move suppression.
- Updated `Overlay.apply` & `Overlay.conflicted` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`) to transform `routine_rules` alongside `routines`, evaluate `ReorgRequest.Op.RESCHEDULE` conflicts against routine `upd_ms`/`rrule`/`days`/`win_start`/`win_end`, and skip conflicted non-outcome schedule/nudge actions while preserving `forDay` outcome reports (`DONE`/`SKIPPED`/`PARTIAL`/`MISSED`).

### 52/2.1 Per-Item `prep_lead_min` Readiness Coaching (`ReadyChecks`, `Memory`)
- Added optional `prepLeadMin: Int?` to `ReadyChecks.Source` and `LivingDay.Block` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ReadyChecks.kt`, `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/LivingDay.kt`), treating `prepLeadMin > 0` as open readiness even with zero `DEPENDS_ON`/`BLOCKS` edges and firing at `deadlineMs - prepLeadMin * 60_000L` via `ReadyChecks.readiness` and `ReadyChecks.dueCards`.
- Wired `prepLeadMin` from `WorkingSet.Appointment` and `RoutineSchedule.Slot` through `Memory.dayInput()`, `Memory.readySources()`, and `Memory.readyCards()`.

### 52/2.2 `NowScreen`, `Memory.nowState` & `ItemDetailScreen` Fidelity
- Updated `NowPicker.anchorStrip` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowPicker.kt`) to label standalone prep pills `"Prep: <title>"` (and `"Before <title>: <hurdle/need>"` when blockers/needs exist), surfaced in `NowScreen` Block 1 with `Memory.ackReady`.
- Updated `Memory.nowState` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt`) to filter `(it.routines + it.ruleRoutines)` through midnight-safe `RoutineSchedule.slots` and sanitize stale `reported` values on prior-day caches.
- Updated `app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt` expanded routine rows to display formatted `winStart–winEnd` (or `timeAnchor`) alongside `"Essential"` while leaving collapsed state and 3-block layout untouched.
- Added read-only `"Prep lead: ${lead}m before"` display on `ItemDetail` / `app/src/main/java/com/kbhatiya999/jarvis/ItemDetailScreen.kt`.

### 52/3.1 Skill v22 Read & Audit Queries (`Q_PARA_ALL`, `Q_AUDIT`, `Q_TODAY_2`)
- Added `geminiPart` queries `Q_PARA_ALL` (`query.paraAll`) and `Q_AUDIT` (`query.audit`) to `SkillParts.QUERIES` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt`).
- Updated `Q_TODAY_2` (`query.today2`) to include `rrule` / `target_per_period` / `every_days` routines and project `prep_lead_min`, `rrule`, `per_period`, `period`, and `every_days` while staying within all `SkillKit` phone-lane budgets.

### 52/3.2 Skill v22 Write & Redesign Shapes (`SHAPES`, `PhoneSync`)
- Added `geminiPart` shapes `SHAPE_FILE_ROUTINE` (`shape.fileRoutine`), `SHAPE_FILE_APPOINTMENT` (`shape.fileAppointment`), `SHAPE_FILE_OBSTACLE` (`shape.fileObstacle`), `SHAPE_CONVERT_NOTE_TO_ROUTINE` (`shape.convertNoteToRoutine`), and `SHAPE_MOVE_HOME` (`shape.moveHome`) in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt`.
- Added `prep_lead_min` to `SHAPE_ROUTINE` and broadened `SHAPE_PHONE_SYNCED` to bump `PhoneSync.version` at the end of every Gemini Neo4j write session.

### 52/3.3 Skill v22 Charter Rules (`CHARTER_KINDS`, `CHARTER_ROUTINES`, `CHARTER_CLEANSE`)
- Updated `CHARTER_ROUTINES` and `CHARTER_KINDS` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt`) to require actionable recurring cutoffs to be filed as `:Routine:Want:Note` with `prep_lead_min` instead of passive `:Note` boundaries (reserving `Note {kind:'principle'}` + `GOVERNS` for compound policies).
- Updated `CHARTER_CLEANSE` with the 4-step holistic redesign workflow (`Q_PARA_ALL` -> 1-list user confirmation -> batched writes preserving `:Note`, `IN`, `SERVES`, `updated_at` -> `Q_AUDIT` + `PhoneSync.version` bump + `Contract` handshake).

### 52/3.4 Tests, Living Docs, Skill Export & 4-Gate Verification
- Updated `docs/BEHAVIOR_SPEC.md`, `ContractTest.kt`, `MethodologyTest.kt`, `PlanAheadGuardTest.kt`, `SkillKitTest.kt`, `PromptGoldenTest.kt`, `RoutineScheduleTest.kt`, `LivingDayTest.kt`, `NowPickerTest.kt`, and `OverlayTest.kt`, and regenerated `docs/archive/2026-12-05/v3/gemini-skill.md` (`JARVIS_WRITE_GEMINI_SKILL=1`) for Skill v22.
- Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`) and confirmed zero `> IN PROGRESS` markers remain in `docs/handover/`.
