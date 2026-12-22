# 134 Screen facade (application layer for A5)

Addresses Flaw A5 (`docs/low-level/8-architecture-flaws.md`): screens in `app/` called `Memory` and `MemorySettings` directly instead of going through an application layer.

### 134/1.1

Introduced a small application facade in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/`, exposed as `Jarvis.app: AppFacade` (`by lazy` with explicit type in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Jarvis.kt`). No existing file under `shared/.../core/memory/` was modified, and no `dev.freellm`, Android, or Java types are imported in `core.app`. Every `by lazy` property has an explicit type.

**New files:**
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/AppChoices.kt` — `AppChoices` interface and `MemoryAppChoices` adapter over `MemorySettings` (excludes `dev.freellm` provider-key APIs).
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/ScreenFacades.kt` — narrow per-screen-area interfaces: `QueueFacade`, `JournalFacade`, `TodayFacade`, `ReviewFacade`, `ItemsFacade`, `TrayFacade`, `HandoverFacade`, `ShellFacade`, `SetupFacade`, `DiagnosticsFacade`.
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/MemoryScreenFacades.kt` — thin internal adapter classes delegating to `Memory`'s public API (including the top-level `createHandoverSession`/`buildHandoverSessionTopic`/`trayContext`/`summariseTray`/`trayDetail`/`summariseItem` extensions).
- `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/app/AppFacade.kt` — `AppFacade` umbrella interface and `MemoryAppFacade` (`by lazy` properties with explicit interface types).
- `app/src/main/java/com/kbhatiya999/jarvis/AppChoicesUi.kt` — `AppChoices.live()` Compose helper observing `AppChoices.changes` (distinct receiver from `MemorySettings.live()`).

**Additive overloads / caller updates (no behaviour change):**
- `app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt` — added `GeminiLink(page, choices: AppChoices, ...)` and `QuietMenu(shell: ShellFacade, choices: AppChoices, ...)` alongside the existing overloads still used by unconverted screens.
- `app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt` — passes `app.choices` to `PersonaPacks.sync`.
- `app/src/main/java/com/kbhatiya999/jarvis/SettingsHubs.kt` — passes `vm.jarvis.app.choices` to `personaSummary`.
- `app/src/main/java/com/kbhatiya999/jarvis/SettingsScreen.kt` — passes `vm.jarvis.app.choices` to `personaSummary` and `limitsLabel`.

**Converted app files (32 whole files; zero `Memory` instance or `MemorySettings` calls left):**
- `living/` screen family (12 files): `OrbPanel.kt`, `ModeOrb.kt`, `CoachHomePane.kt`, `CoachPane.kt`, `JournalFlow.kt`, `ItemFlow.kt`, `DayPlanFlow.kt`, `ReviewFlow.kt`, `ReviewStepper.kt`, `HandoverPane.kt`, `LivingV2.kt`, `LivingShell.kt` (`OrbPanel`, `ModeOrb`, and `HandoverPane` retain `import com.kbhatiya999.jarvis.core.memory.Memory` solely for the `Memory.QuietFor` enum and `Memory.SORT_REQUEST`/`Memory.JOURNAL_SORT_REQUEST` constants).
- Queue, Today, Cards & Diagnostics (5 files): `QueueSheet.kt`, `YourDay.kt`, `SuggestionCards.kt`, `CallsScreen.kt`, `CheckScreen.kt`.
- Setup, Convert, Gemini, Memory-Page, Stage & Settings-adjacent screens (15 files): `AppearanceScreen.kt`, `RoutineScreen.kt`, `GoogleAccountScreen.kt`, `GeminiAutomationScreen.kt`, `GeminiSteps.kt`, `GeminiSetupScreens.kt`, `GeminiSkillState.kt`, `MemoryPageScreen.kt`, `ConvertScreen.kt`, `PersonaPluginsScreen.kt`, `JarvisScreen.kt`, `PreflightUi.kt`, `StageEnvironment.kt`, `StageArt.kt`, `persona/PersonaPacks.kt`.

**Still reaching into `Memory` or `MemorySettings` directly (28 files):**
- `dev.freellm`-coupled settings/setup/key screens (7 files): `SettingsScreen.kt`, `SettingsHubs.kt` (delegates summaries/chips to `SettingsScreen`), `SettingControls.kt` (delegates `keysSummary`/`KeysChip` to `SettingsScreen`), `SetupScreen.kt`, `MemoryScreen.kt` (also calls `McpOAuth`), `ModelsScreen.kt`, `KeyUi.kt`, plus `UiKit.kt` (keeps legacy overloads for `SetupScreen`/`MemoryScreen`).
- Living phone-copy adapter (1 file): `living/LivingPhoneData.kt` (already sits behind `LivingReads`/`LivingActions`; uses low-level `wall`/direct-write helpers).
- Non-screen Android infra / services / workers / activities / ViewModel (19 files): `ActiveModeService.kt`, `AndroidPlatform.kt`, `AndroidProactive.kt`, `AppWatcher.kt`, `Background.kt`, `CalendarAlarms.kt`, `FullScreenPersonaAlertActivity.kt`, `GeminiAccountWatcher.kt`, `GeminiHandOff.kt`, `GoogleHomeRoutineSetupAutomator.kt`, `JarvisViewModel.kt`, `MainActivity.kt`, `OAuthRedirectActivity.kt`, `PaymentSwitch.kt`, `QuietMode.kt`, `ReminderCard.kt`, `Settings.kt`, `ShareReceiverActivity.kt`, `WakeTest.kt`.

**Verification (not compiled — no Gradle/mise/tilt/adb/tests run):**
- Confirmed `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/` has zero diff.
- Confirmed zero Android, Java, or `dev.freellm` imports in `core.app`.
- Confirmed every `by lazy` in `Jarvis.kt` and `AppFacade.kt` has an explicit type.
- Verified all facade signatures against `Memory.kt`, `MemorySettings.kt`, and extension declarations; verified exact type packages (`HandoverTopic` in `domain`, `NowPicker` in `core.memory`, `Catalogue.Saved`, `Horizon`, `List<PhoneChange>`, `WriteQueue`).
- Verified lexer-level delimiter balance on `PreflightUi.kt`, `CoachHomePane.kt`, `LivingV2.kt`, and all four `core.app` files; audited all 32 converted files for leftover `Memory`/`MemorySettings` calls.
