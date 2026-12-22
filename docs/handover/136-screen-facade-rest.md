# 136 Screen facade — remaining screens (A5)

Finishes what `docs/handover/134-screen-facade.md` left: the remaining screen files in `app/` that still called `Memory`, `MemorySettings`, or `McpOAuth` directly.

### 136/1.1

Extended the application facade in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/` and converted the 8 remaining screen/UI files (`SettingsScreen.kt`, `SettingsHubs.kt`, `SettingControls.kt`, `SetupScreen.kt`, `MemoryScreen.kt`, `ModelsScreen.kt`, `KeyUi.kt`, `UiKit.kt`). No file under `shared/.../core/memory/` was modified, and `by lazy` on `AppFacade.models` has an explicit interface type.

**Facade extensions (`shared/.../core/app/`):**
- `ModelsFacade.kt` (new) — `ModelsFacade` interface and `MemoryModelsFacade` adapter covering model ranking/choices, free-tier counters, custom models, routing snapshot, provider API-key management, and key/model tests. Exposes `dev.freellm` value types (`Provider`, `ModelRef`, `ModelStats`) while keeping `ScreenFacades.kt` and `AppChoices.kt` free of `dev.freellm` imports.
- `AppChoices.kt` — added `wakeActiveOnOpen`, `neo4jPassword`, and `wakeLog()`.
- `ScreenFacades.kt` / `MemoryScreenFacades.kt` — added `normalizeMcpUrl`, `signOut`, `setupExpired`, `setupSteps`, `exportAsync`, and `cleanPhoneCopy` to `SetupFacade` / `MemorySetupFacade`.
- `AppFacade.kt` — added `val models: ModelsFacade` (`by lazy { MemoryModelsFacade(memory) }`).
- `app/src/main/java/com/kbhatiya999/jarvis/AppChoicesUi.kt` — added `ModelsFacade.live()`.

**Converted app files (8 whole files):**
- `app/src/main/java/com/kbhatiya999/jarvis/KeyUi.kt` — `KeyPageButton`, `StudioProjectsButton`, and `GoogleUserPicker` now take `ModelsFacade` (and `AppChoices` for `GoogleUserPicker`) instead of `MemorySettings`.
- `app/src/main/java/com/kbhatiya999/jarvis/SettingControls.kt` — uses `app.shell.planNextWake()`, `app.choices.live()`, and `app.models.live()`.
- `app/src/main/java/com/kbhatiya999/jarvis/SettingsHubs.kt` — `geminiHubSummary` takes `AppChoices`; hub screens use `app.choices`, `app.shell`, and `app.models`.
- `app/src/main/java/com/kbhatiya999/jarvis/SettingsScreen.kt` — summary/chip helpers take `AppChoices` or `ModelsFacade`; `SettingsScreen`, `PhoneCopyRows`, `jarvisSummary`, and `AdvancedScreen` use `app.choices`, `app.shell`, `app.models`, and `app.setup`.
- `app/src/main/java/com/kbhatiya999/jarvis/ModelsScreen.kt` — uses `app.models.live()` and `app.choices.live()` throughout (`ModelsScreen`, `ModelsTab`, `ModelSheet`, `KeysTab`, `KeyPanel`, `KeyForm`, `FreeAllowanceCard`, `AllowedModelsScreen`).
- `app/src/main/java/com/kbhatiya999/jarvis/MemoryScreen.kt` — uses `app.setup` (including `normalizeMcpUrl`, `signOut`, `exportAsync`) and `app.choices.live()`. Retains the `MemorySettings.live()` and `LiveSwitch` helper declarations solely because `MainActivity.kt` still calls `vm.jarvis.memory.settings.live()`.
- `app/src/main/java/com/kbhatiya999/jarvis/SetupScreen.kt` — uses `app.setup`, `app.handover.checkGeminiTestAsync`, `app.models.live()`, and `app.choices.live()`.
- `app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt` — `MemorySignedOutBanner` and `MessageBar` use `app.setup` / `app.choices` / `app.shell`; removed unused `MemorySettings` / `Memory` legacy overloads of `GeminiLink` and `QuietMenu`; converted unused `QuietIconButton` to `(ShellFacade, AppChoices, describe)` (retains `Memory.QuietFor` enum constants only).

**One-line caller update:**
- `app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt` — `OtherKeyBlock` passes `vm.jarvis.app.models` to `KeyPageButton` (composition root otherwise left untouched).

**Left on `Memory` / `MemorySettings` (composition roots / infra / adapter):**
- Composition roots, background services, workers, activities, ViewModel, infra (19 files): `ActiveModeService.kt`, `AndroidPlatform.kt`, `AndroidProactive.kt`, `AppWatcher.kt`, `Background.kt`, `CalendarAlarms.kt`, `FullScreenPersonaAlertActivity.kt`, `GeminiAccountWatcher.kt`, `GeminiHandOff.kt`, `GoogleHomeRoutineSetupAutomator.kt`, `JarvisViewModel.kt`, `MainActivity.kt`, `OAuthRedirectActivity.kt`, `PaymentSwitch.kt`, `QuietMode.kt`, `ReminderCard.kt`, `Settings.kt`, `ShareReceiverActivity.kt`, `WakeTest.kt`.
- Living phone-copy adapter (1 file): `living/LivingPhoneData.kt`.
- Also noted: `SetupGateScreen.kt` (not in the 134 list) still references `Memory` / `MemorySettings`.

**Verification (not compiled — no Gradle/mise/tilt/adb/tests run):**
- Confirmed `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/` is untouched.
- Audited all 8 converted files for leftover `Memory`, `MemorySettings`, `McpOAuth`, and `vm.jarvis.memory` calls.
- Verified exact packages/signatures for `ExportResult`, `WakeLog`, `PageTweak`, `McpOAuth.normalize`, `ExpiredStep`, and `dev.freellm.ModelStats`.
- Checked lexer-level delimiter balance (`()`, `[]`, `{}`) on all 14 touched Kotlin files (`ALL_BALANCED`).
