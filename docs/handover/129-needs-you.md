# 129 "Needs you" list by the orb and all quiet ranges

Grew the single "Needs you" item on the coach home screen into one compact list by the orb (`P2` in `docs/low-level/9-todo-path.md`), and fixed quiet-range derivation so all configured quiet ranges count rather than only the first.

### 129/1.1

**What changed:**

- **Pure domain decision (`domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/NeedsYou.kt`):** added `NeedsYou.decide(Signals)` with zero external dependencies. Returns actionable items in priority order: (1) first missing permission, (2) model limit reached, (3) question(s) waiting for an answer, (4) text waiting to be pasted / handed over, (5) first unfinished setup step. Shows one step at a time for permissions and setup steps.
- **Coach home screen (`app/src/main/java/com/kbhatiya999/jarvis/living/CoachHomePane.kt`):** kept thin; feeds existing signals into `NeedsYou.decide` (`setupGateMissing` split into permissions vs setup steps, `queueView().authIssues`, `queueView().count`, `queueView().needsAskingCount`, and `System.currentTimeMillis() < settings.geminiQuotaUntil`). Renders one compact `"Needs you"` card by the orb with content-sized action buttons; no new settings added.
- **All quiet ranges count (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/SettingsMerged.kt`, `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/MergedChoices.kt`):** added `SettingsMerged.mergeRanges` and `SettingsMerged.primaryQuiet`, and `MergedChoices.quietRanges`. `MergedChoices.quiet(store)` now computes the primary stretch from all active quiet ranges (merging overlapping/adjacent ranges across midnight, preferring an overnight stretch, then the longest). This is the one place used by `ActiveMode.eveningHour`, `MemorySettings.askFromHour`, `MemorySettings.askToHour`, and `MemorySettings.sleepHours`.
- **Left as ambiguous (noted):**
  - `AskWindows.fallback` takes a single `HourRange(from, to)`, so multiple disjoint quiet ranges (e.g. a daytime nap plus night sleep) cannot be represented as two separate ask windows there; only the primary merged stretch is used. Runtime speaking checks already consult `ActiveMode.isQuietHour`, which checks every range via `HourRange.anyContains`.
  - Summing a daytime quiet block into `sleepHours` would distort bedtime calculation, so `sleepHours` also uses the primary (overnight-preferring, longest merged) stretch.
- **Tests:**
  - `domain/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/domain/NeedsYouTest.kt` (table-driven core behaviour test for `NeedsYou.decide`).
  - Regression test `primaryQuietMergesAndPrefersOvernightOverEarlierDayRange` in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/SettingsMergedTest.kt`.

**Not verified by build/tests:** gradle, tests and installs were not run in this session; symbols were checked by `git grep`.
