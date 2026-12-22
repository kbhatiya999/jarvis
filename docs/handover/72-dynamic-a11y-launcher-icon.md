# Plan 72 · Accessibility Status Indicator & Corner Overlay (`72/1.1`–`72/1.10`)

## 72/1.1 · Silent Default-Importance Status-Bar Channel & Icons (`GeminiAccountWatcher`, `ic_a11y_status`)

- **Standing notification ([GeminiAccountWatcher.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt), [ic_a11y_status.xml](../../app/src/main/res/drawable/ic_a11y_status.xml), [ic_a11y_status_off.xml](../../app/src/main/res/drawable/ic_a11y_status_off.xml)):**
  - Upgraded `A11Y_CHANNEL` from `a11y-status` (`IMPORTANCE_LOW`) to `a11y-status-v2` (`IMPORTANCE_DEFAULT`, `setSound(null, null)`, `enableVibration(false)`) and updated `ic_a11y_status.xml` (plus `ic_a11y_status_off.xml` diagonal slash variant) so `"Jarvis accessibility is on"` stays visible in crowded status bars without sound or vibration.

> **Removed by [106/1.1](106-no-overlay.md) (2026-12-21):** the corner dot (72/1.2, 72/1.5, 72/1.10) and the "Status dot" row (72/1.7) no longer exist; the notification, reminders and tile below stay.

## 72/1.2 · Pass-Through Corner Overlay Indicator (`A11yFloatingDot`, `AndroidManifest`)

- **Status-bar overlay (`A11yFloatingDot` (removed), [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml)):**
  - Added `SYSTEM_ALERT_WINDOW` permission and `A11yFloatingDot` (`TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`), initially placed at the top-right corner and moved in `72/1.10` to sit right of the top display cutout centred in `status_bar_height`, rendering the full-color `ic_launcher` when Accessibility is ON and grayscale + diagonal slash when OFF, synced from `GeminiAccountWatcher`.

## 72/1.3 · One observed accessibility state (On, Off since, Pending, Stuck On)

- **Observed state holder (`app/src/main/java/com/kbhatiya999/jarvis/A11yState.kt`, `app/src/main/java/com/kbhatiya999/jarvis/JarvisApp.kt`):**
  - Added `A11yState` (`StateFlow<A11yUi>` + Compose `mutableStateOf<A11yUi>` for `A11yUi.On`, `A11yUi.Off`, `A11yUi.Pending`, `A11yUi.StuckOn`) backed by a `ContentObserver` on `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` registered in `JarvisApp.onCreate`, calling `GeminiAccountWatcher.isEnabled`.
  - Replaced resume-only reads in `app/src/main/java/com/kbhatiya999/jarvis/PermissionsScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/GeminiAutomationScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/JarvisScreen.kt`, and `app/src/main/java/com/kbhatiya999/jarvis/GeminiSetupScreens.kt` with `rememberA11yUi()` / `rememberA11yOn()`. Trap: the app can never enable the Accessibility service itself; only Android Accessibility settings, the OS shortcut, or the Quick Settings tile can.

## 72/1.4 · Off-since stamp and the standing Turn-on notification

- **Persisted stamp & silent OFF notification (`app/src/main/java/com/kbhatiya999/jarvis/A11yState.kt`, `app/src/main/java/com/kbhatiya999/jarvis/A11yReminders.kt`, `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`, `app/src/main/AndroidManifest.xml`):**
  - Persists `a11y_off_since` (`SharedPreferences.apply()`) on `onUnbind`/`onDestroy` (or falls back to boot time marked `"Off since boot."` if first seen OFF without a stamp) and clears it when ON.
  - While OFF, posts a dismissible `IMPORTANCE_LOW` notification on `a11y-off-v1` (no sound/vibration; `"Accessibility off since HH:mm"`) with `"Turn on"` (`ACTION_ACCESSIBILITY_SETTINGS`) and `"Still paying"` (`A11yOffReceiver`, snoozes reminders 30 min without resetting `a11y_off_since` or the dot ladder); keeps the ON notification (`a11y-status-v2`) untouched.

## 72/1.5 · The dot's time ladder (grey, amber, red) while off

- **Time-escalating overlay (`A11yFloatingDot` (removed)):**
  - Renders ON as full-color `ic_launcher` with no ring; OFF 0–10 min as grey icon + white slash; 10–60 min as grey icon + amber slash (`#F59E0B`) + 14 dp amber dot; >60 min as grey icon + red slash (`#EF4444`) + 18 dp red dot; `Pending` as dimmed ON icon + hollow ring; `StuckOn` as ON icon + amber-to-red ring. No gold anywhere; stays `FLAG_NOT_TOUCHABLE`; Stealth does not hide it; gated by `Settings.canDrawOverlays`.
  - Schedules handler ticks at +10 min and +60 min (alongside the alarm in `72/1.6`). Trap: ON dot is guaranteed (the service starts the process), while the OFF dot after reboot is best-effort until the app process runs or `BOOT_COMPLETED` / alarm wakes it.

## 72/1.6 · Alarm-driven turn-back-on reminders with caps and quiet hours

- **Inexact reminder chain (`app/src/main/java/com/kbhatiya999/jarvis/A11yReminders.kt`, `app/src/main/java/com/kbhatiya999/jarvis/A11yState.kt`, `app/src/main/AndroidManifest.xml`):**
  - Uses `AlarmManager.setAndAllowWhileIdle` (no exact-alarm permission) at `a11y_off_since` +10 min, +60 min, then every 30 min while awake, capped at 4 heads-ups per OFF episode (reset on ON).
  - `A11yReminderReceiver` resyncs the dot first, then posts a silent `IMPORTANCE_HIGH` heads-up on `a11y-remind-v1` (no sound/vibration; `"Turn on"` + `"Still paying"`) only if interactive, unlocked, outside 22:30–07:00 local quiet hours, and `currentInterruptionFilter == INTERRUPTION_FILTER_ALL` (deferring quiet-hours firings to 07:00). Dynamic `ACTION_USER_PRESENT` in `JarvisApp` may post at most once per 30 min past 10 min OFF. Copy never claims a payment app closed.

## 72/1.7 · Overlay permission prompt and its Settings row

- **One-time prompt & Settings row (`app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt`, `app/src/main/java/com/kbhatiya999/jarvis/PermissionsScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/A11yState.kt`):**
  - On the first observed `Off -> On` transition after install (`a11y_overlay_asked`), shows a one-time dialog on `MainActivity.onResume` with compact green `"Allow"` (`ACTION_MANAGE_OVERLAY_PERMISSION`) and `"Not now"` (never asked again).
  - Adds a permanent `"Status dot"` row in `PermissionsScreen.kt` under Optional with an On/Off chip, `"No dot. Using the notification instead."`, and compact green `"Allow"` when missing.

## 72/1.8 · Boot and package-replaced receiver re-arms the dot and the alarm

- **Boot/replace & tile sync (`app/src/main/java/com/kbhatiya999/jarvis/A11yReminders.kt`, `app/src/main/java/com/kbhatiya999/jarvis/AccessibilityTileService.kt`, `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`, `app/src/main/java/com/kbhatiya999/jarvis/JarvisApp.kt`, `app/src/main/AndroidManifest.xml`):**
  - Registered unexported `A11yRearmReceiver` for `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` (`RECEIVE_BOOT_COMPLETED`) to re-read state, restore `a11y_off_since` (or boot time), re-arm the alarm chain, and re-sync the dot and standing notification; also resyncs from `JarvisApp.onCreate`, `AccessibilityTileService.onStartListening` (tile subtitle shows `"Off N min"` when off), and `GeminiAccountWatcher.onDestroy`.

## 72/1.9 · Pending turn-off confirmed only by the system

- **Pending & StuckOn confirmation (`app/src/main/java/com/kbhatiya999/jarvis/A11yState.kt`, `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`, `app/src/main/java/com/kbhatiya999/jarvis/PermissionsScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/GeminiAutomationScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/AccessibilityTileService.kt`):**
  - Tapping `"Turn off now"` / `"Turn off"` (UI rows, `AccessibilityDisableReceiver`, or Quick Settings tile) sets `A11yUi.Pending` (`"Turning off…"`), never showing `Off` before `ContentObserver` confirms it off. If still enabled after 3 s, transitions to `A11yUi.StuckOn` (`"Still on · Try again"`).

## 72/1.10 · The dot sits right of the camera cutout

- **Cutout-adjacent status-bar placement & stacked badge (`A11yFloatingDot` (removed)):**
  - Moved the overlay from top-right (`Gravity.END`, `x = 22dp`) so it never covers battery or status-bar text on narrow outer screens: now uses `Gravity.TOP or Gravity.START`, `x = topCutoutRect.right + 10dp` (or `55%` of display width when there is no top cutout), clamped so its right edge stays at least `8dp` left of `70%` of display width, and `y = (status_bar_height - dotSizePx) / 2`.
  - Recomputes display width, `displayCutout` (`WindowManager.currentWindowMetrics` on API 30+ with `rootWindowInsets` fallback), and `status_bar_height` on every `sync()` via `updateViewLayout` so ladder size changes and fold or unfold transitions reposition it.
  - Replaced the horizontal `LinearLayout` with a `24dp` square `FrameLayout` (`22dp` `SlashedIconView` with bottom-right `14dp` or `18dp` `WarningDotView` badge) so the total overlay width stays `<= 24dp`.
