# 104 Setup gate

Owner, 2026-12-19: on a new phone (Moto G54) the "Hey Jarvis" routine did nothing because Notification access was never granted, and nothing in the app forced it.

### 104/1.1 Finish setup gate

A "Finish setup" page now stands in front of the app (after the key screen) while a required permission is off: Microphone, Notifications, Notification access, Accessibility, Battery unrestricted. Each row has a "Turn on" button to the page that grants it (`SetupGateScreen.kt`); the rule is `core/SetupGate.kt` (`SetupGateTest`). It goes away by itself when all are on. "Skip for now" hides it until the app is closed (so a phone that cannot grant one is never locked out). Flag `MemorySettings.setupGate`, on by default.

See 104/1.2 for the Google side.

Checked on the Moto G54 (2026-12-19): with only Notification access off, the page showed exactly that one row. It does not confirm a grant by itself: after turning it on, the page must disappear.

### 104/1.2 The Google side of "Hey Google, hey Jarvis" is part of setup

Owner, 2026-12-19: setup must include the Google Home integration, the assistant and Hey Google. The gate (`core/SetupGate.kt`, now a `Facts` rule) also asks for, after the permissions:

- **Gemini or Google Assistant** installed (`SelfCheck.assistantAppInstalled`): "Turn on" opens its Play Store page.
- **Google Home app** installed (`SelfCheck.homeAppInstalled`): same.
- **Jarvis as the phone's assistant** (Android 12+ only; was "Optional" on the Permissions screen, which still lists it): opens the assistant settings.
- **The "Hey Google, hey Jarvis" routine seen working**: ticked only once the routine has actually woken Jarvis (`RoutineWakeStore.everWoke`, kept even when the attempts list is cleared). "Set up" opens the Google Home wake screen (the playbook for making the routine); that also skips the page for this run so the screen can be used.

What the app cannot read, so it does not claim: whether "Hey Google" is on in the Google app, whether Gemini's Google Home connection is on, and whether the routine exists in Google Home. The only proof is a real wake.

Tests: `SetupGateTest`.

### 104/1.3 Gemini connected to Google Home

Owner, 2026-12-19: on the Moto, Gemini could not call Google Home, so "Hey Google" never reached the routine. The gate has a row "Gemini connected to Google Home" (after the Google Home app): "Open Gemini" opens the Gemini app, where the owner turns on the Google Home connection, and "Done" records it (`MemorySettings.geminiHomeConfirmed`). Jarvis cannot read this setting, so the tick is the owner's word, not a check; the real proof stays the routine row (a wake seen).

Found on the Moto the same day: with notification access on, Jarvis logged `Notification from com.google.android.apps.chromecast.app: no match` after the routine ran: the routine's notification text does not contain the words Jarvis listens for (`RoutineTrigger`). Fix is in Google Home (the routine's "send notification" text), shown on the Google Home wake screen.

Tests: `SetupGateTest`.

### 104/1.4 Jarvis as the phone's assistant app removed

Owner, 2026-12-19: "we will not be using it". Gone: the `JarvisAssistant` file (the voice-interaction service, its session service and the `isDefault` check), `res/xml/assistant.xml`, `bools.xml` (`assistant_app`), the two manifest services, `SelfCheck.assistantCheck`, the "Default Digital Assistant" rows on Permissions and Talking & voice, `Preflight.Fix.ASSISTANT` and `assistantDefault`, the setup step "assistant" and `IntentKind.ASSISTANT_SETTINGS`, and the gate row. Background talks and hand-offs now need Accessibility (`AppWatcher`) alone, where they accepted "Accessibility or the assistant role" before. Not touched: the Gemini / Google Assistant *app* check (a "Hey Google" needs one of them) and `USAGE_ASSISTANT` audio tags. ADR-021. Older pages that describe the assistant role (42, 71) are history.

