# Plan 72 · Accessibility Status Indicator & Corner Overlay (`72/1.1`–`72/1.2`)

## 72/1.1 · Silent Default-Importance Status-Bar Channel & Icons (`GeminiAccountWatcher`, `ic_a11y_status`)

- **Standing notification ([GeminiAccountWatcher.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt), [ic_a11y_status.xml](../../app/src/main/res/drawable/ic_a11y_status.xml), [ic_a11y_status_off.xml](../../app/src/main/res/drawable/ic_a11y_status_off.xml)):**
  - Upgraded `A11Y_CHANNEL` from `a11y-status` (`IMPORTANCE_LOW`) to `a11y-status-v2` (`IMPORTANCE_DEFAULT`, `setSound(null, null)`, `enableVibration(false)`) and updated `ic_a11y_status.xml` (plus `ic_a11y_status_off.xml` diagonal slash variant) so `"Jarvis accessibility is on"` stays visible in crowded status bars without sound or vibration.

## 72/1.2 · Pass-Through Corner Overlay Indicator (`A11yFloatingDot`, `AndroidManifest`)

- **Top-right status overlay ([A11yFloatingDot.kt](../../app/src/main/java/com/kbhatiya999/jarvis/A11yFloatingDot.kt), [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml)):**
  - Added `SYSTEM_ALERT_WINDOW` permission and `A11yFloatingDot` (`TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`) positioned at the top-right corner (`x = 22dp`, centered in `status_bar_height + 6dp`), rendering the full-color `ic_launcher` when Accessibility is ON and grayscale + red diagonal slash (`#EF4444`) when OFF, synced from `GeminiAccountWatcher`.
