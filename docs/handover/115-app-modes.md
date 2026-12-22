# 115 App-wide modes

Payment mode and Quiet take capabilities away; microphone and notifications go through ports.

### 115/1.1

Added pure KMP `Capability` (`MIC`, `NOTIFY`), `Mode` (`PAYMENT`, `QUIET`) and `AppModes` gate in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/AppModes.kt`.
`Mode.PAYMENT` denies `MIC` and `NOTIFY`; `Mode.QUIET` denies neither because Quiet only holds unasked speech, chimes and coach lines today (reminders still arrive as notifications).

`app/src/main/java/com/kbhatiya999/jarvis/AndroidPlatform.kt` exposes `activeModes()` and `denied(capability)` / `denied(capability, context)` (the context overload loads saved Payment mode on cold start; the no-context overload reads already-loaded state only).
Microphone opening (`app/src/main/java/com/kbhatiya999/jarvis/MicHub.kt`) and notification/alarm paths (`app/src/main/java/com/kbhatiya999/jarvis/AndroidPlatform.kt`, `app/src/main/java/com/kbhatiya999/jarvis/AndroidProactive.kt`, `app/src/main/java/com/kbhatiya999/jarvis/CalendarAlarms.kt`, `app/src/main/java/com/kbhatiya999/jarvis/AgentAndroid.kt`) now ask the gate instead of reading the payment flag directly.
Existing `AndroidPlatform.payment` / `paymentOn` remain for other callers not yet migrated.

Closed three verified Payment-mode gaps:
- `RelayPollWorker.doWork()` in `app/src/main/java/com/kbhatiya999/jarvis/Background.kt` skips the quarter-hour tick (returning `Result.success()` so queued writes stay intact until Payment mode ends).
- `ShareReceiverActivity` in `app/src/main/java/com/kbhatiya999/jarvis/ShareReceiverActivity.kt` refuses shared text with a Toast saying it was not saved.
- `WakeReplyReceiver` in `app/src/main/java/com/kbhatiya999/jarvis/AndroidProactive.kt` refuses inline replies with a Toast saying the reply was not sent, instead of enqueueing `ReplyWorker` (which already dropped replies silently in Payment mode).
