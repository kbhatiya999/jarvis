# 116 One speaking policy

Dead voice checks go, the holes close, and one policy decides what is said aloud.

### 116/1.1

One pure speaking policy now lives in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/VoicePolicy.kt` (`VoiceKind`, `VoiceRequest`, `VoiceContext`, `VoiceDecision`, `VoicePolicy.decide`, `VoicePolicy.privateVoiceOk`, `VoicePolicy.isAskFirst`), with an ordered list of small rules and no DSL, registry, Android APIs, or `Ledger`/`Memory` dependency. On Android, `app/src/main/java/com/kbhatiya999/jarvis/VoiceSnapshot.kt` is the single adapter that reads phone signals and speaking settings into `VoiceContext` (and exposes `isQuietHourAt` / `nextQuietEndMs` over `ActiveMode.isQuietHour`).

Changes:
- **Removed dead checks (D1a):** Removed the two unreachable `if (o.proactive && ...)` branches in `ActiveModeService.speakForAgent` (`app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt`), which `ActiveModeService.speak` already rejected under "ask first".
- **Closed holes (D1b):**
  - `startTalkFromBackground` (`app/src/main/java/com/kbhatiya999/jarvis/AgentAndroid.kt`) now asks `VoicePolicy.decide` with `o.voiceOk`, so it respects "ask first" (no proactive background talk when active mode is stopped) and private-item privacy rules.
  - `VoiceEditOps` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/VoiceEditOps.kt`) and `WakeLifecycleOps` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WakeLifecycleOps.kt`) now share `VoicePolicy.privateVoiceOk`, so "private never aloud" blocks private items even with headphones on.
  - `APP_OPENED` and `INCOMING_MESSAGE` in `VoicePolicy` now enforce "Headphones only" (`!ctx.headphones && !ctx.speakerOk`).
  - `A11yReminders` (`app/src/main/java/com/kbhatiya999/jarvis/A11yReminders.kt`) dropped its fixed `22:30`–`07:00` quiet window and now checks the user's configured quiet hours via `VoiceSnapshot.isQuietHourAt`, `VoiceSnapshot.nextQuietEndMs`, and `VoiceKind.A11Y_HEADS_UP`.
  - Checked in code: the daily "changes ready" notice (`Memory.dailyNoticeImpl`) already calls `admit(SpeakPolicy.Origin.DAILY_NOTICE, ...)` before posting, and `Memory.changesReadyImpl` posts no notification.
- **Routed callers through `VoicePolicy` (D1c):** `ActiveModeService.kt` (`speak`, `speakForAgent`, `cantSpeak`, `allowedNow`, `chime`), `AgentAndroid.kt` (`startTalkFromBackground`), `AndroidProactive.kt` (`read` for `senses()` and `sensesForCard()`), `ReminderCard.kt` (`heldBack` via `VoiceKind.CARD_SOUND` and `"Hear it"` tap via `VoiceKind.TAPPED`), and `A11yReminders.kt` (`canPostHeadsUpNow` via `VoiceKind.A11Y_HEADS_UP`). Direct taps (`VoiceKind.TAPPED`) still play unless Payment mode is on.
- **Tests:** Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/VoicePolicyTest.kt` and updated `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/NotificationsOnlyGuardTest.kt` and `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/QuietModeGuardTest.kt`. Kept `private fun allowedNow(` in `ActiveModeService.kt` because `ActiveVoiceHoldTest.kt` slices around its header.
