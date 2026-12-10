# Plan 65: Stale Undated Nudge Decay & `Today` DayMode / AskWindow Visibility

App-layer signal-to-noise improvements (`0` live graph mutations; pure KMP `:shared` + Jetpack Compose `app/` + living docs):
1. Filters active undated (`due_kind = 'none'`) tasks whose `next_nudge_at` is more than `48 hours` in the past out of `NowPicker`, `WakeCandidates`, `DayClose`, `WorkingSetReader.render`, and `planningCandidates`, surfacing them in a compact `"Overdue nudges (N) · Review"` counter on `Today` (`NowScreen`) and an `"Overdue nudges"` triage block on `ReviewScreen`.
2. Reads live `State {slot: 'day_mode'}` from `WorkingSet` alongside local confirmation, shows a 1-tap `Office` / `WFH` / `Weekend` selector at the top of `Today` (`NowScreen`) when unset/expired after morning wake, and renders a subtle `AskWindow` status badge (`Active` / `Quiet` / `None`) linking to `CoachingLimitsScreen`.

---

### 65/1.1 Stale Undated Nudge Decay (`:shared`)
- [NowPicker.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowPicker.kt): Added `STALE_UNDATED_NUDGE_MS = 48 * 3_600_000L`, pure `isStaleUndatedNudge(...)` predicate, `State.overdueNudgesCount`, and `.filterNot { isStaleUndatedNudge(it, nowMs) }` in `pickActions`.
- [WorkingSet.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt): Projected `due_kind` onto `WorkingSet.Deadline` (`WorkingSetReader.QUERY` + `deadlineOf`), excluded stale undated nudges from `WorkingSetReader.render` `"Deadlines close:"` (emitting `"Overdue undated nudges (quiet): N"` when non-empty), and added `WorkingSet.activeDayMode(now)`.
- [WakeCandidates.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WakeCandidates.kt) & [Methodology.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Methodology.kt): Filtered stale `> 48h` undated nudges out of `WakeCandidates.steps` (non-own steps), `WakeCandidates.entries`, and `DayClose.build` `openTodayPicks`.
- [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt): Added `staleUndatedNudges()` across `projectedCatalogue()` + `WorkingSet.deadlines` (excluding `horizon == "future"`, paused, and parked items), excluded stale undated nudges from `planningCandidates`, and propagated `staleUndatedNudges().size` into `nowState(...).overdueNudgesCount`.

---

### 65/1.2 Unset `DayMode` Selector, `AskWindow` Badge & Overdue Nudges UI (`:shared` + `app/`)
- [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) & [AskWindows.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AskWindows.kt): Updated `currentDayMode()` and `isDayModeConfirmedToday()` to check live `WorkingSet.activeDayMode(now)` when local confirmation is absent, added `Memory.afterMorningWake()` (comparing local clock against today's `wake` anchor or `Morning.START_HOUR`), and added `AskWindows.status(...)` + `Memory.askWindowStatus()` (`ACTIVE` / `QUIET` / `NONE`).
- [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt): Added the clickable `AskWindow` status `Chip` (`"AskWindow: Active|Quiet|None"` -> `"coaching-limits"`), the post-wake 1-tap `Office` / `WFH` / `Weekend` `ChoiceChip` selector when `!isDayModeConfirmedToday() && afterMorningWake()`, and the compact `"Overdue nudges (N) · Review"` link in Block 2.
- [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt): Added the `"Overdue nudges (N)"` triage block in `Triage` listing decayed undated tasks with `→ Week` and `→ Future` horizon actions (`Memory.setHorizon`) and row tap to `ItemDetailScreen`.

---

### 65/1.3 Living Docs, Unit Tests & Verification (`docs/` + `tests/`)
- [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md): Documented `Today` (`NowScreen`) Block 1 `DayMode`/`AskWindow` visibility, `48h` undated nudge decay across `NowPicker`/`WakeCandidates`/`DayClose`, and the `ReviewScreen` `"Overdue nudges"` triage block.
- [NudgeDecayAndTodayVisibilityTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/NudgeDecayAndTodayVisibilityTest.kt): Added unit coverage for `> 48h` undated nudge decay in `NowPicker`, `WakeCandidates`, `WorkingSetReader.render`, and `DayClose`, plus `WorkingSet.activeDayMode` and `AskWindows.status`.
- Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`).
