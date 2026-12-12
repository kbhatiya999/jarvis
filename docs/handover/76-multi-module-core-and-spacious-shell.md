# Plan 76: Multi-module core and spacious swappable shell

Plan source: `.scratch/round1-architecture-audit.md`, `.scratch/round2-blueprint.md`, `.scratch/round3-final-plan.md` (local, git-ignored). Order: A2.0 guards first, then A2.1 to A2.4, then A5. Nothing here changes what the app does until A2.2.

## 76/1.1 A2.0 Guard tests read app sources through one helper

Tests only; the app behaves exactly as before.

- **`tests/AppSources.kt` (`AppSources`):** the one place guards learn where the app's sources are: `main`, `javaRoot`, `kotlinDir`, `manifest`, `res`, `assets`, `kotlinFiles()` (recursive scan of every app `.kt` file) and `file(name)` (finds `NowScreen.kt` anywhere under `kotlinDir`; a missing name returns the direct path so a guard can assert a file is gone; two files of one name in different packages fail loudly).
- **Re-pointed:** every guard and test that read `../app/...` (39 test files: `QueueStripGuardTest`, `SettingsLayoutGuardTest`, `ThemeGuardTest`, `BlockGuardTest`, `GeminiTabGuardTest`, `PlanAheadGuardTest`, `HandOffOnlyInGeminiTabGuardTest` and the rest) now goes through `AppSources`; no test hard-codes `../app` any more except the helper itself.
- **Flat listings made recursive:** `HandOffOnlyInGeminiTabGuardTest.screens()` and `SpeakGateGuardTest` use `AppSources.kotlinFiles()`; `ChatsGuardTest`, `FreeLlmGuardTest`, `BackupRulesGuardTest`, `GeminiLinksTest` take their app roots from `AppSources`.
- **`HandoverGuardTest`:** a code path written `app/<File>.kt` in a page now resolves to the file anywhere under the app's Kotlin sources.
- **Verification:** 1,487 tests, 0 failures, before and after (`:shared:testDebugUnitTest --rerun`; Gradle does not track the app sources or the handover pages as inputs, so a plain run says UP-TO-DATE). With `NowScreen.kt` and `QueueStrip.kt` temporarily moved into `app/.../ui/screens/`, every code guard still passed; only handover pages that hand-write the old full path or a `../../app/src/main/java/...` link failed (45, 46, 47, 52), which is the guard doing its job: a move must fix those pages in the same commit.
- **Trap:** `kotlinFiles()` includes files in sub-packages, so a new sub-package file is scanned by guards that scan everything (`ThemeGuardTest`, `AppButtonGuardTest`, `BlockGuardTest`). Name pins still need the file name to be unique across packages.

The queue guards (`QueueStripGuardTest`, `HandOffOnlyInGeminiTabGuardTest`) were only re-pointed here. Their rewrite for the pill and sheet is part of `76/4.1`, because a guard that asserts a pill and sheet that do not exist yet would fail the build.

## 76/2.1 A2.1 Extract `:core-persona` with persona unit tests

> IN PROGRESS

## 76/3.1 A2.2 Presenters, `XState` and `XIntent` per screen

> IN PROGRESS

## 76/4.1 A2.3 `UiShellContract`, spacious default shell, new queue urgency levels

> IN PROGRESS

Carries: rewrite `QueueStripGuardTest` and `HandOffOnlyInGeminiTabGuardTest` in their own reviewed commit for the top-bar "N queued" pill and `QueueSheet` (pill shows the level; explicit hand-over buttons, Process, Drop/Undo and the split/failed/skill warnings live only in the sheet; Process is one tap from the pill when urgent; the sheet never opens itself and never opens Gemini unconfirmed; the old "no Popup/Dialog/zIndex" rule is replaced by "sheet only from the pill"), and update `docs/BEHAVIOR_SPEC.md` for the new urgency levels (red for overdue or hard-cutoff items, sync or auth failures, or 10 or more queued; gold for 5 to 9; neutral for 1 to 4).

## 76/5.1 A2.4 Split `Memory.kt` into delegates and modules

> IN PROGRESS

## 76/6.1 A5 `CoachStageEvent` bus, stage motion and sound, full-bleed MJ shell

> IN PROGRESS
