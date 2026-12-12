# Plan 71 · External Active-Mode & Routine Activation (`71/1.1`–`71/1.4`)

## 71/1.1 · Exported Deep Link & Intent Action (`MainActivity`, `AndroidManifest`)

- **Problem diagnosed via Pixel ADB (`dumpsys package`, `cmd shortcut`, `logcat`):**
  - `ActiveModeService` is `exported="false"`, `MainActivity` previously only exposed `MAIN`/`LAUNCHER`, and no static App Shortcuts or App Actions existed—so Gemini's Google Home / Utilities extensions had no direct entry point to launch Jarvis into Active Mode.
- **Exported launch entry points ([AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), [MainActivity.kt](../../app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt)):**
  - Added `android:launchMode="singleTop"` plus two exported `<intent-filter>` entries on `MainActivity`:
    - `android.intent.action.VIEW` (`DEFAULT`, `BROWSABLE`) for `jarvis://active-mode`, and
    - `com.kbhatiya999.jarvis.ACTION_START_ACTIVE_MODE` (`DEFAULT`).
  - Unified `MainActivity.onCreate` / `onNewIntent` intent parsing via `absorbIntent` + `isStartActiveModeIntent`, setting `startActiveModeOnResume = true`: when `RECORD_AUDIO` is granted, `onResume()` persists `Settings.activeEnabled = true` and starts `ActiveModeService` (or calls `ActiveModeService.refreshWake` if already running); when mic permission is missing, it routes to `"permissions"`.

## 71/1.2 · Static App Shortcut & `OPEN_APP_FEATURE` App Action (`shortcuts.xml`, `strings.xml`)

- **App Actions capability binding ([shortcuts.xml](../../app/src/main/res/xml/shortcuts.xml), [strings.xml](../../app/src/main/res/values/strings.xml), [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml)):**
  - Created `res/xml/shortcuts.xml` declaring capability `actions.intent.OPEN_APP_FEATURE` (`feature` parameter) and static shortcut `start_active_mode` (`"Active Mode"` / `"Start Active Mode"`, bound via `@array/active_mode_feature_synonyms`) targeting `MainActivity` with `com.kbhatiya999.jarvis.ACTION_START_ACTIVE_MODE`.
  - Registered `<meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts" />` on `MainActivity`.

## 71/1.3 · Quick Settings Tile (`ActiveModeTileService`)

- **1-swipe QS toggle ([ActiveModeTileService.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ActiveModeTileService.kt), [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml)):**
  - Added exported `ActiveModeTileService` (`BIND_QUICK_SETTINGS_TILE`, label `@string/active_mode_tile_label`) showing `Tile.STATE_ACTIVE` (`"On · Tap to turn off"`) while `ActiveModeService.running` is true and `Tile.STATE_INACTIVE` (`"Off · Tap to turn on"`) otherwise.
  - Tapping turns `ActiveModeService` off when running, routes to `"permissions"` when `RECORD_AUDIO` is missing, or enables `Settings.activeEnabled = true` and starts `ActiveModeService` directly (falling back via `startActivityAndCollapse` to `ACTION_START_ACTIVE_MODE` on `MainActivity` if Android blocks background/QS microphone FGS startup).


## 71/1.4 · Hyper Mode Triggers, Setup/Settings/Permissions UI & Google Home Auto-Setup (`HyperModeTileService`, `GoogleHomeRoutineSetupAutomator`, `SettingsScreen`, `SetupScreen`, `PermissionsScreen`, `MemorySettings`)

- **Hyper Mode triggers ([AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), [MainActivity.kt](../../app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt), [HyperModeTileService.kt](../../app/src/main/java/com/kbhatiya999/jarvis/HyperModeTileService.kt), [shortcuts.xml](../../app/src/main/res/xml/shortcuts.xml), [strings.xml](../../app/src/main/res/values/strings.xml)):**
  - Exported `jarvis://hyper-mode` and `com.kbhatiya999.jarvis.ACTION_START_HYPER_MODE` on `MainActivity`, added `start_hyper_mode` (`@array/hyper_mode_feature_synonyms`) plus expanded `@array/active_mode_feature_synonyms` in `shortcuts.xml`, and added `HyperModeTileService` (`"Jarvis Hyper Mode"`).
  - Added `MemorySettings.wakeActiveOnOpen` ([MemorySettings.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt), [Settings.kt](../../app/src/main/java/com/kbhatiya999/jarvis/Settings.kt)) so `ACTION_MAIN` can auto-start Active Mode with confirmation Toast banners.
- **Setup, top-level Settings & `Optional` Assistant ([SetupScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/SetupScreen.kt), [SettingsScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/SettingsScreen.kt), [PermissionsScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/PermissionsScreen.kt), [SettingsLayoutGuardTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/SettingsLayoutGuardTest.kt)):**
  - Added non-blocking **Voice & Routine Triggers (optional)** card in `SetupScreen`, top-level `VoiceRoutineTriggersCard` + `Google Home Automation` row below `Skill` + `Search settings…` (`SettingsSearchResults`) in `SettingsScreen`, and moved `"Default Digital Assistant"` into `Group("Optional")` in `PermissionsScreen` (`RoleManager.ROLE_ASSISTANT` + `ACTION_VOICE_INPUT_SETTINGS` / `ACTION_MANAGE_DEFAULT_APPS_SETTINGS`).
- **Accessibility Google Home Routine Automator ([GoogleHomeRoutineSetupAutomator.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GoogleHomeRoutineSetupAutomator.kt), [GeminiAccountWatcher.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt)):**
  - Added `GoogleHomeRoutineSetupAutomator` (`pendingGoogleHomeWakeSetup`, `90s` timeout, notification `Cancel` action via `GoogleHomeSetupCancelReceiver`, `700ms` state-driven poller + `onAccessibilityEvent`), verified live on Pixel creating `"Activate listener"` → `'Hey Google'` `"Activate listener"` → `Notify` `"Hey Jarvis"` → `Save` in `com.google.android.apps.chromecast.app`.
