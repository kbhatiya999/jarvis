# 42. Active Coaching, Morning Check-in, Day/Week Planning, and Voice-Confirmed Gemini Handover

This page is the handover and master plan for **Plan 42**, captured from the 6-round architecture design on `2026-12-06`. Every change has a number **`42/x.y`** (`x` = Phase 1..3, `y` = change within it) marked `> IN PROGRESS` until implemented, guard-tested, and verified.

Living sources of truth: [ARCHITECTURE.md](../ARCHITECTURE.md), [SCHEMA.md](../SCHEMA.md), [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md), [DECISIONS.md](../DECISIONS.md), plus archived context in [36-gemini-handoff-only-in-gemini-tab.md](../archive/2026-12-05/handover/36-gemini-handoff-only-in-gemini-tab.md), [40-view-only-screens-queue-and-ask-windows.md](../archive/2026-12-05/handover/40-view-only-screens-queue-and-ask-windows.md), and [41-methodology-redo.md](../archive/2026-12-05/handover/41-methodology-redo.md).

---

## Core Architectural Decisions (Rounds 1–6)

1. **Phone-vs-Gemini Split (Round 2):**
   - **Phone-side Coaching** owns fast daily execution and course-correction (seconds, works behind inbox wall & offline via `PhoneChangeLog` + `Overlay`): Morning Check-in, Plan Today (`1–3` focus picks + essentials), Revise Today (shift Morning/Afternoon/Evening band, postpone, block, park to `Future`), and Evening Wrap.
   - **Gemini-side Coaching** owns deep multi-project & structural work: Weekly Review, stalled Project breakdown, PARA re-parenting, Eisenhower reprioritization, and cleanups. Returning to Jarvis after Gemini triggers `Memory.onAppOpened()` -> immediate `refreshWorkingSet()` -> `settleFromSync()`.
2. **Reliable Approximate Morning Trigger (Round 1):**
   - Stop relying solely on `ActiveModeService`'s dynamic `ACTION_USER_PRESENT` broadcast receiver. Combine unlock/active signals across `ActiveModeService`, `AppWatcher`, `MainActivity.onResume`, and a process-independent `AlarmManager` window (`morningStart`–`morningEnd`, default `06:00`–`12:00`, plus `10:30` fallback notification) checked via `PowerManager.isInteractive && !KeyguardManager.isKeyguardLocked`.
   - Split `morningDay` (**marked only when actually delivered** via voice, `offerTalk` notification, or `routineOpening`) from a short pending/retry debounce so neither rapid unlocks nor an empty/offline day burns `morningDay` prematurely.
   - Treat an unplanned morning as valid content (protect Area essentials + WOOP `hurdles`/`ways`, then offer `1–3` picks from active `week`/Projects or voice-confirmed Gemini planning), with deterministic local/offline copy when offline or at LLM `429` quota.
3. **Voice-Confirmed Automatic Gemini Handover (Bonus Round 6):**
   - Replace the default notification-only `offerTab()` flow with **ask aloud first -> explicit voice yes -> auto-flush `PhoneChange`s/`Capture` -> release Jarvis mic & audio focus -> auto-open Gemini (`interactive = true`, ~80% path)**.
   - Gate `Tools.HAND_TO_GEMINI` (`Tools.kt`) with required `confirmed` (`"true"`/`"false"`); reject unconfirmed calls. Launch automatically only when `!locked && !dnd && (MainActivity in foreground || AppWatcher/GeminiAccountWatcher/JarvisAssistant BAL exemption)`, falling back silently to `offerTab()` notification (~20% path) when locked, DND, or OS BAL refuses.
4. **Approximate Time Bands, `horizon`, Anchors & Stalled Projects (Round 3):**
   - Represent approximate bands symbolically with `time_anchor` (`morning | afternoon | evening | night`) on `:Want` and resolve them dynamically against `Basics.anchors` + `sleepHours` / `freeFromHour`, using wide windows (`> LivingDay.SLOT_BLOCK_MAX_MIN`) so `LivingDay` treats them as flexible and `PlanReducer` does not lapse them prematurely.
   - Store phone-first editable `Basics.Anchor` rows locally (merged over `Basics.payload.anchors`) and sync durably on `Person {id: 'me'}` (`anchors` JSON) so Gemini basics refreshes never wipe them.
   - Include `OR n.horizon = 'today'` in `WorkingSetReader.QUERY` (`deadlines`) and add `ReorgRequest.Op.SET_HORIZON` (`ChangeKind.REORG`) with instant `Overlay.apply` synthesis/removal, `Overlay.conflicted` `REORG` safety, `NowPicker` boost for `horizon == 'today'`, and `SKILL_VERSION = "19"` (`F_DAY_PLAN`, `SHAPE_APPLY_REORG_HORIZON`, graceful downgrade to `NOTE`/`Capture` on v18). Keep `SCHEMA_VERSION = 5`.
   - Detect Stalled Projects (`openTasks == 0`) & Drifting Projects locally from `Catalogue`.
5. **Minimal Calm UI & Upgrade Guard Safety (Rounds 4–5):**
   - Keep the 5-slot `BottomBar` (`Chat · Now · Wake · Review · Structure`) and keep `ParaScreen.kt` pure read-only.
   - Add Day Planner on a nested `"day-plan"` route (new `DayPlanScreen` using `UiKit.kt` blocks/buttons only) reached from `NowScreen.kt` header / anchor strip (`Plan day` / `Revise day`) and Morning notification tap.
   - Upgrade `ReviewScreen.kt` (`Agenda` showing `STEP`, key `SLOT`, `Lookahead` flags, Stalled Projects; `Future` with `+ Today` / `-> Week`; anytime `"Plan week"`).
   - Cap daily cadence at Morning Check-in + optional Band-End essential/focus check + `DayClose` Evening Wrap, enforcing 1/day `morningDay` stop on dismiss and `Climb` cooldowns.

---

## Step 1: Phase 1 — Guaranteed Morning Check-in & Voice-Confirmed Gemini Handover

### 1.1 Reliable morning unlock & interactive window (`app/` & `memory/`)
Done (`Wake.kt`, `Rhythm.kt`, `SpeakPolicy.kt`, `Memory.kt`, `MemorySettings.kt`, `Agent.kt`, `AppWatcher.kt`, `MainActivity.kt`, `AndroidProactive.kt`, `AgentAndroid.kt`, `ActiveModeService.kt`).
- Decoupled `WakeReason.MORNING` from `FLOOR` rollover in `WakePlanner.next`: added morning band (`Morning.START_HOUR = 6`, `Morning.END_HOUR = 12`, `Morning.FALLBACK_HOUR = 10`, `Morning.FALLBACK_MINUTE = 30`, `Morning.WINDOW_STEP_MS = 20 * 60_000L`) and periodic window scheduling (`nextMorning`) when earlier window checks saw the phone locked.
- Triggered `onUnlocked()` from `ActiveModeService` (`ACTION_USER_PRESENT`), `AppWatcher` (rate-limited interactive window check), and `MainActivity.onResume`, plus added `AgentAndroid.onWakeAlarm` so cold-start `WakeWorker` execution completes before `agent.rearm()`. Gated `screenOffSince` in `AndroidProactive.kt` behind `ActiveModeService.running`.
- Split `MemorySettings.morningDay` (written *only* on actual delivery via `Agent.onProactiveDelivered` -> `Memory.markMorningDelivered()`, `Memory.undelivered()`, or `Memory.routineOpening()`) from `MemorySettings.morningPendingUntil` (`MORNING_PENDING_MS`) so rapid unlocks and pre-fallback locked checks never burn the day.

### 1.2 Offline / 429-safe Morning Brief, WOOP Hurdles, & `SpeakPolicy` exemptions (`memory/`, `local/`)
Done (`WorkingSet.kt`, `Rhythm.kt`, `SpeakPolicy.kt`, `Prompts.kt`, `Memory.kt`).
- Added `want_id: w.id` to `WorkingSetReader.QUERY` `hurdles` and `wantId` + `matches(...)` on `WorkingSet.Hurdle`; wired WOOP obstacles and resolving protocols (`ways`) into `MorningBrief`.
- Ensured `MorningBrief.describe(...)` handles unplanned mornings with `MorningBrief.candidates(...)` / planning prompts instead of returning null, and added deterministic `MorningBrief.fallbackText(...)`.
- Exempted `Kind.RHYTHM` from `gapMs` cooldown, `quotaUntilMs` pause, and `budget.perDay` spend in `SpeakPolicy`, and added deterministic offline/`429` fallback in `Memory.wakeNow` plus `Prompts.MORNING_TALK_RULE`.

### 1.3 Voice-confirmed automatic Gemini handover & `36/4.1` ADR (`core/`, `memory/`, `app/`, `tests/`)
Done (`Tools.kt`, `Prompts.kt`, `HandOff.kt`, `Memory.kt`, `GeminiHandOff.kt`, `ActiveModeService.kt`, `MainActivity.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `TalkHandOffTest.kt`, `DECISIONS.md`).
- Added required `confirmed` parameter and refusal guard to `Tools.HAND_TO_GEMINI`, plus ask-aloud-first guidance in `Prompts.context` and `Prompts.MORNING_TALK_RULE`.
- Added `canAutoLaunch()` and `prepareForLaunch()` on `HandOffHost` / `GeminiHandOff.kt` (checking unlocked, non-DND, non-call, and `MainActivity.inForeground` or `AppWatcher` / `GeminiAccountWatcher` / `JarvisAssistant`), plus `ActiveModeService.releaseAudioForHandoff()` so Jarvis releases the mic cleanly before opening Gemini.
- Updated `Memory.handToGeminiFromVoice` to flush `sendPhoneChanges()` + `flushQueue()` and launch Gemini directly (`interactive = true`, no notification) when `canAutoLaunch()`, falling back to `offerTab()` only when locked/DND/BAL-blocked. Updated `HandOffOnlyInGeminiTabGuardTest.kt` and appended `ADR-006` in `DECISIONS.md`.

### 1.4 Phase 1 Integrator Verification & Tests
Done (`WakeTest.kt`, `RhythmTest.kt`, `SpeakPolicyTest.kt`, `AsleepWakeTest.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `TalkHandOffTest.kt`, `BEHAVIOR_SPEC.md`, `42-active-coaching-and-day-planning.md`).
- Verified `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, and `:shared:compileKotlinIosArm64`.

---

## Step 2: Phase 2 — Time Bands, Durable Anchors, Instant `SET_HORIZON` Overlay & Skill v19

### 2.1 Approximate time bands & phone-first durable `Basics.Anchor` storage (`memory/`)
> IN PROGRESS
- Extend `Basics.kt` / `MemorySettings.kt` / `WorkingSetReader.QUERY` (`Person.anchors`) so editable phone-side `Basics.Anchor` entries persist locally, merge cleanly over `Basics.payload`, sync to Neo4j `Person {id: 'me'}`, and survive Gemini `Basics` refreshes.
- Resolve `time_anchor` (`morning | afternoon | evening | night`) dynamically from `Basics.anchors`, `sleepHours`, and `freeFromHour` in `RoutineSchedule.kt` / `LivingDay.kt` with wide flexible windows (`> LivingDay.SLOT_BLOCK_MAX_MIN`).

### 2.2 `WorkingSet` `today` filter, `SET_HORIZON` `ReorgRequest` & instant `Overlay` (`memory/`, `local/`)
> IN PROGRESS
- Update `WorkingSetReader.QUERY` (`deadlines`) to add `OR n.horizon = 'today'`.
- Add `ReorgRequest.Op.SET_HORIZON` (`to` = `today | week | month | future`, optional `band` / resolved window) under `ChangeKind.REORG`.
- Update `Overlay.apply` to synthesize `deadlines` + `Intention` rows immediately for undated `Catalogue` items promoted to `today`, hide items moved to `future`, and extend `Overlay.conflicted(c, base)` + `SHAPE_APPLY_REORG_*` timestamp guards to include `REORG` ops safely against concurrent Gemini edits.
- Boost `horizon == "today"` focus picks in `NowPicker.pickActions`.

### 2.3 Interactive Coaching Voice Prompt, Tools & `SKILL_VERSION = 19` (`core/`, `memory/`, `docs/`)
> IN PROGRESS
- Replace the 45-second single-question `Prompts.wakeTalk` straitjacket during explicit `PLAN_DAY` / Morning / Evening sessions; add `planning_candidates` reader and `plan_today` / `set_horizon` tools to `Tools.kt` & `Memory.kt`.
- Bump `SkillText.SKILL_VERSION` to `"19"`, add `Contract.F_DAY_PLAN` (`"day_plan"`), `SHAPE_APPLY_REORG_HORIZON`, and `Person.anchors` preservation in `SHAPE_BASICS` (`SkillParts.kt`), keeping graceful fallback to `ChangeKind.NOTE` / `Capture` on Skill v18.
- Update `SCHEMA.md` (purely additive `:Want.time_anchor` & `Person.anchors` while keeping `SCHEMA_VERSION = 5`), `ContractTest.kt`, `SchemaDocGuardTest.kt`, `ReorgOverlayTest.kt`, `NowPickerTest` (`TodayActionsTest.kt`), `WorkingSetTest.kt`, `PlanAheadGuardTest.kt`.
- **Phase 2 Subagent File Ownership Matrix (non-overlapping):**
  - **Subagent 2A (Data/Overlay):** `Basics.kt`, `LivingDay.kt`, `RoutineSchedule.kt`, `WorkingSet.kt`, `ReorgRequest.kt`, `Overlay.kt`, `NowPicker.kt`, `MemorySettings.kt`, plus `ReorgOverlayTest.kt`, `LivingDayTest.kt`, `WorkingSetTest.kt`.
  - **Subagent 2B (Tools/Prompts/Wiring):** `Tools.kt`, `Prompts.kt`, `Memory.kt`, `ToolResultsTest.kt`, `TodayActionsTest.kt`.
  - **Subagent 2C (Contract & Skill v19):** `Contract.kt`, `SkillParts.kt`, `SkillText.kt`, `SCHEMA.md`, `ContractTest.kt`, `SchemaDocGuardTest.kt`, `SkillPartsTest.kt`.

---

## Step 3: Phase 3 — `DayPlanScreen`, Upgraded `ReviewScreen`, Cadence & 1-Tap Gemini Plan Bridge

### 3.1 `DayPlanScreen` & `NowScreen` Entry Point (`app/`, `core/`)
> IN PROGRESS
- Create nested `"day-plan"` route (new DayPlanScreen file in `app/` + `MainActivity.kt` route) strictly composed with `UiKit.kt` (`Page`, `Block`, `Group`, `AppButton`, `PrefRow`, `ChoiceChip`) showing:
  1. Editable daily anchors (Wake, Work/Office, Meals, Sleep) & live `LivingDay` free windows;
  2. Today by approximate band (`Morning` / `Afternoon` / `Evening`) with routines, fixed appointments, `1–3` focus picks, plain Lookahead warnings (zero numeric point-load bars), and inline WOOP `hurdles`/`ways`;
  3. Selectable candidates from `week` horizon & active/stalled `Projects`;
  4. Coaching footer (`"Talk it through"` voice session + 1-tap `handOffPlan` `"Plan in Gemini"` `ButtonKind.Open`).
- Add `Plan day` / `Revise day` entry point on `NowScreen.kt` header / anchor strip without altering `NowScreen`'s 3-block GTD Engage layout or `BottomBar`.

### 3.2 Upgrade `ReviewScreen` for Week Planning & Revision (`app/`)
> IN PROGRESS
- Add `"Plan week"` flow (accessible anytime) combining guided triage, Lookahead flags (`OVERLOAD`, `CONFLICT`, `SQUEEZE`, `IDLE`), Stalled Projects (`openTasks == 0` locally from `Catalogue`), and 1-tap `handOffPlan` (`"Plan week in Gemini"`).
- Upgrade `ReviewScreen.kt` `Agenda` tab to display `STEP` (`next_nudge_at`), essential `SLOT`s, and Lookahead warnings (no point bars), and upgrade `Future` tab with `+ Today` / `-> Week` (`SET_HORIZON`) actions.

### 3.3 Band-End Check-in & `DayClose` Evening Wrap (`memory/`, `Wake.kt`)
> IN PROGRESS
- Collapse open essential routines and unclosed morning/afternoon focus items into 1 gentle Band-End batch check-in (zero interruption if already closed).
- Feed `DayClose.build` (`routinesDone`, `doneToday`, `slipped`, `dueFollowUps`) + unclosed `today` picks into `WakeReason.EVENING` with deterministic offline/429 fallback and guilt-free `-> Tomorrow` / `-> Week` / `-> Future` triage.

### 3.4 1-Tap `handOffPlan` Helper, Guard Tests & Living Docs (`memory/`, `app/`, `tests/`, `docs/`)
> IN PROGRESS
- Implement `Memory.handOffPlan(...)` flushing `PhoneChange`s + bundling planning context before launching Gemini directly from foreground `"day-plan"` / `"review"` taps (`ButtonKind.Open`).
- Update `PlanAheadGuardTest.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `StructureScreenGuardTest.kt`, `HelpGuide.kt`, `BEHAVIOR_SPEC.md`, `ARCHITECTURE.md`, and `DECISIONS.md`; keep `ParaScreen.kt` untouched read-only.
- **Phase 3 Subagent File Ownership Matrix (non-overlapping):**
  - **Subagent 3A (DayPlan UI):** new DayPlanScreen in `app/`, `NowScreen.kt`, `MainActivity.kt` route wiring, `Screens` (`core/`).
  - **Subagent 3B (Review & Cadence):** `ReviewScreen.kt`, Band-End / `DayClose` Evening Wrap updates in `Wake.kt` / `Memory.kt` / `Methodology.kt`.
  - **Subagent 3C (Bridge, Guards & Docs):** `Memory.handOffPlan`, `GeminiHandOff.kt`, `PlanAheadGuardTest.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `StructureScreenGuardTest.kt`, `ARCHITECTURE.md`, `BEHAVIOR_SPEC.md`, `DECISIONS.md`.
