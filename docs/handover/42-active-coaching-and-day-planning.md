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
   - Keep the 5-slot `BottomBar` (`Chat · Now · Wake · Review · Structure`) and keep ParaScreen (removed in 84/9.1) pure read-only.
   - Add Day Planner on a nested `"day-plan"` route (new `DayPlanScreen` using `UiKit.kt` blocks/buttons only) reached from NowScreen (removed in 84/9.1) header / anchor strip (`Plan day` / `Revise day`) and Morning notification tap.
   - Upgrade ReviewScreen (removed in 84/9.1) (`Agenda` showing `STEP`, key `SLOT`, `Lookahead` flags, Stalled Projects; `Future` with `+ Today` / `-> Week`; anytime `"Plan week"`).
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
Done (`Basics.kt`, `MemorySettings.kt`, `WorkingSet.kt`, `LivingDay.kt`, `RoutineSchedule.kt`, `Memory.kt`, `BasicsTest.kt`, `LivingDayTest.kt`, `RoutineScheduleTest.kt`).
- Added phone-first anchor persistence (`MemorySettings.phoneAnchorsJson`, `Basics.anchorsToJson` / `parseAnchorsJson` / `mergeAnchors`), `p.anchors AS person_anchors` in `WorkingSetReader.QUERY`, and `Memory.effectiveAnchors()` / `Memory.savePhoneAnchors(...)` (wall/offline safe sync).
- Added dynamic anchor-relative band windows (`LivingDay.TimeBand`, `LivingDay.bands`, `RoutineSchedule.anchorRange`, `Memory.resolvedBands()`) strictly wider than `LivingDay.SLOT_BLOCK_MAX_MIN` (`MIN_BAND_MIN = 90`).

### 2.2 `WorkingSet` `today` filter, `SET_HORIZON` `ReorgRequest` & instant `Overlay` (`memory/`, `local/`)
Done (`WorkingSet.kt`, `ReorgRequest.kt`, `Overlay.kt`, `NowPicker.kt`, `Memory.kt`, `WorkingSetTest.kt`, `ReorgOverlayTest.kt`, `ReorgRequestTest.kt`).
- Updated `WorkingSetReader.QUERY` (`deadlines`) to include `OR coalesce(n.horizon, '') = 'today'` and `time_anchor: n.time_anchor`.
- Added `ReorgRequest.Op.SET_HORIZON` + `horizonPreview(...)`, updated `Overlay.apply` to synthesize `deadlines` + `Intention` rows for undated `Catalogue` promotions and hide `future` items immediately, and extended `Overlay.conflicted` to check `ChangeKind.REORG` against remote `upd_ms`/`createdMs`/`catalogue.updatedMs` so newer Gemini writes win cleanly on return.
- Updated `NowPicker.pickActions` ranking to boost explicit `horizon == "today"` focus picks right behind `slipping` / `urgency >= 3`.

### 2.3 Interactive Coaching Voice Prompt, Tools & `SKILL_VERSION = 19` (`core/`, `memory/`, `docs/`)
Done (`Tools.kt`, `Prompts.kt`, `Memory.kt`, `Contract.kt`, `SkillParts.kt`, `SkillText.kt`, `SCHEMA.md`, `BEHAVIOR_SPEC.md`, `ContractTest.kt`, `SchemaDocGuardTest.kt`, `SkillKitTest.kt`, `SkillPartsTest.kt`, `PromptGoldenTest.kt`, `PlanAheadGuardTest.kt`, `HandshakeTest.kt`, `MethodologyTest.kt`, `Skill13GuardTest.kt`, `CaptureFilingTest.kt`, `DayPlanningPhase2Test.kt`).
- Added `Tools.PLANNING_CANDIDATES`, `Tools.SET_HORIZON`, and `Prompts.DAY_PLAN_COACHING`, wired `Memory.planningCandidates(...)` and `Memory.setHorizon(...)` with v18 `ChangeKind.NOTE` + `Capture` graceful downgrade when `Contract.F_DAY_PLAN` is absent.
- Bumped `SkillText.SKILL_VERSION` to `"19"` (keeping `SCHEMA_VERSION = 5`), added `Contract.F_DAY_PLAN`, `SHAPE_APPLY_REORG_HORIZON`, `was.props` `.horizon` in `SHAPE_REORG_SNAPSHOT`, and `Person.anchors` preservation in `SHAPE_BASICS` / `ASK_BASICS`.

---

## Step 3: Phase 3 — `DayPlanScreen`, Upgraded `ReviewScreen`, Cadence & 1-Tap Gemini Plan Bridge

### 3.1 `DayPlanScreen` & `NowScreen` Entry Point (`app/`, `core/`)
Done (`Screens.kt`, `JarvisViewModel.kt`, `MainActivity.kt`, `AndroidProactive.kt`, NowScreen (removed in 84/9.1), DayPlanScreen (removed in 84/9.1)).
- Added nested `"day-plan"` route (`Screens.DAY_PLAN`) in `MainActivity.kt` and created DayPlanScreen (removed in 84/9.1) strictly using `UiKit.kt` primitives (`Page`, `Block`, `AppButton`, `ChoiceChip`, `TickBox`, `Hint`, `BlockDivider`), with editable daily anchors (`Memory.savePhoneAnchors`), live `LivingDay` free windows & `resolvedBands`, `Morning`/`Afternoon`/`Evening` band items with inline WOOP hurdles and plain warnings (zero point bars), `week` & Project candidates (`+ Morning`/`+ Afternoon`/`+ Evening`), `"Talk it through"` (`JarvisViewModel.startDayPlanTalk`), and 1-tap `handOffPlan("day")` `"Plan in Gemini"` (`ButtonKind.Open`).
- Added compact `Plan day` / `Revise day` entry in NowScreen (removed in 84/9.1) Block 1 (keeping `NowScreen`'s 3-block GTD Engage layout and `BottomBar` intact) and deep-linked Morning Check-in notification taps to `"day-plan"` while keeping `"Talk"` for `TalkActivity`.

### 3.2 Upgrade `ReviewScreen` for Week Planning & Revision (`app/`, `memory/`)
Done (ReviewScreen (removed in 84/9.1), `Memory.kt`).
- Added anytime `"Plan week"` button & sheet combining `Memory.weeklyReviewSteps()`, plain `Memory.lookaheadWarnings(14)`, local `Memory.stalledProjects()` (`openTasks == 0`), `"Start review"` (`Memory.startPlanWeek`), and 1-tap `Memory.handOffPlan("week")` `"Plan week in Gemini"`.
- Upgraded ReviewScreen (removed in 84/9.1) `Agenda` tab to include `STEP`, key `SLOT`, plain Lookahead warnings, and `Stalled projects` (`In Structure` / `+ Today`), and upgraded `Future` tab with 1-tap `+ Today` and `→ Week` actions (`Memory.setHorizon`).

### 3.3 Band-End Check-in & `DayClose` Evening Wrap (`memory/`, `Wake.kt`, `Rhythm.kt`)
Done (`Rhythm.kt`, `Methodology.kt`, `Wake.kt`, `WakeCandidates.kt`, `MemorySettings.kt`, `Memory.kt`, `Phase3CadenceTest.kt`).
- Added `BandEnd` (`LEAD_MIN = 30`), `WakeReason.BAND_END`, and `MemorySettings.bandEndKey` to collapse open essential routines and unclosed band focus picks into 1 gentle batch check-in at Morning/Afternoon band-end (staying silent when already closed, with deterministic offline/429 fallback).
- Extended `DayClose.Summary` with `openTodayPicks`, added `DayClose.promptLine` / `DayClose.fallbackText`, and wired `WakeReason.EVENING` so evening wraps summarize wins, open picks, slipped deadlines, and guilt-free `Tomorrow` / `Week` / `Future` closure even offline or quota-paused.

### 3.4 1-Tap `handOffPlan` Helper, Guard Tests & Living Docs (`memory/`, `app/`, `tests/`, `docs/`)
Done (`Memory.kt`, `HelpGuide.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `PlanAheadGuardTest.kt`, `BlockGuardTest.kt`, StructureScreenGuardTest (removed in 84/9.1), `AsleepWakeTest.kt`, `ARCHITECTURE.md`, `BEHAVIOR_SPEC.md`, `DECISIONS.md`).
- Implemented `Memory.handOffPlan(mode, target)` flushing `PhoneChange`s + `Capture`s, queueing a focused day/week planning prompt via `queueOnce`, and calling `handOffBacklog(..., interactive = true)` strictly from DayPlanScreen (removed in 84/9.1) and ReviewScreen (removed in 84/9.1) `ButtonKind.Open` buttons.
- Updated `HandOffOnlyInGeminiTabGuardTest.kt` (`planBridgeScreens` carve-out for `handOffPlan`), `PlanAheadGuardTest.kt`, `BlockGuardTest.kt`, StructureScreenGuardTest (removed in 84/9.1) (verifying ParaScreen (removed in 84/9.1) remains pure read-only), `AsleepWakeTest.kt`, `HelpGuide.kt`, `ARCHITECTURE.md`, `BEHAVIOR_SPEC.md`, and `DECISIONS.md`.
