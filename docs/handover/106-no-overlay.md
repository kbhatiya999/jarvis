# 106 No overlay

Owner, 2026-12-21: remove the time overlay; it causes trouble with payment apps (they refuse to work, or warn, while another app draws over the screen).

### 106/1.1 The corner status dot is removed

Owner reported payment apps misbehaving while Jarvis's corner dot was drawn. The dot was the only thing Jarvis drew over other apps (`TYPE_APPLICATION_OVERLAY`), so removing it removes the cause.

Removed: the `A11yFloatingDot` file and every `sync` call to it (`A11yState`, `GeminiAccountWatcher.onDestroy`); the `SYSTEM_ALERT_WINDOW` permission in the manifest; the one-time "Accessibility status dot" prompt (`A11yState.showOverlayPrompt`, its keys, `MainActivity` dialog); the "Status dot" row and the `overlay` field on Permissions (`openOverlaySettings`).

Kept (not overlays): the silent standing notification, the capped quiet-hour reminders, the Quick Settings tile, the launcher icon that follows the state, and "the app never switches Accessibility on itself". ADR-022 records the reversal of D-031 and D-032 (`docs/product/DECISIONS-LOG.md` marks them superseded). `docs/ui-design/requirements.md` line for the indicator is updated, and plan 72's page carries a "removed" note.

Trap: an older install that already granted "Display over other apps" keeps that grant in Android settings, now unused; the owner can revoke it there. Other things on screen are Jarvis's own windows, not overlays: the lock-screen persona alert is an activity (`FullScreenPersonaAlertActivity`). Not yet checked with a payment app on the phone.
