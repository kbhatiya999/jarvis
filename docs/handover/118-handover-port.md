# 118 Hand-over port

The delivery choices go and a session port in domain words replaces them.

### 118/1.1

Delivery choices and fixed-value Gemini automation flags removed (H1), and the pure domain hand-over session port added (H2). No Gemini API adapter is built yet.

- **H1 — One hand-over action, always type and send, app when installed else web:**
  - `app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt`: replaced `Open App`, `Open Web`, and `Copy` with one `Hand over` button calling `memory.handOffBacklog(GeminiTarget.DEFAULT)`.
  - `app/src/main/java/com/kbhatiya999/jarvis/GeminiHandOff.kt`: removed `inBrowser`, `fillMode`, `readReply`, `speakForMe`, and `sendUnreadable` parameters. Default target opens the Gemini app when installed, else Chrome web. Always plans type and send with `checkAccount = true`; clipboard copy remains as the failure fallback (`copyText(...)` runs before launching and stays copied if launching throws).
  - `app/src/main/java/com/kbhatiya999/jarvis/SettingControls.kt` and `app/src/main/java/com/kbhatiya999/jarvis/GeminiAutomationScreen.kt`: removed `gemini-fill` and `gemini-in-browser` settings and rows. Kept the read-only rules `"Only Gemini writes your memory."` and `"Jarvis never sends when it cannot read which account Gemini is on."`.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt`: removed `handOffInBrowser`, `geminiFillMode`, `geminiReadReply`, `geminiSendUnreadable`, and `geminiSpeakForMe`.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Tools.kt`: removed the `set_gemini_target` voice tool.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt`: removed `geminiAnswered(...)` (only reachable through `geminiReadReply`).
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDrive.kt`: removed `Mode`, `WAIT_REPLY`, `READ_REPLY`, `SPEAK`, `readReply`, `speak`, `spokenText`, `SPOKEN_MAX_CHARS`, `replyLine`, `REPLY_MAX_CHARS`, `ReplyWatch`, and `sendUnreadable`. `plan(...)` and `planWeb(...)` always type and send when a prompt is present while preserving `CHECK_ACCOUNT`, `LIVE`, `MIC`, and `Next.TypeOnly` for unreadable accounts in the app.
  - `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`: removed `sendUnreadable`, `WAIT_REPLY`, `READ_REPLY`, `Step.SPEAK`, `ReplyWatch`, `waitReply`, `readReply`, `speakStep`, `answerText`, `r.reply`, `r.spoke`, `r.speaking`, and the speak-for-me call; deleted the SpeakForMe helper file (dead code only reachable through `geminiSpeakForMe`).
  - `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Preflight.kt` and `app/src/main/java/com/kbhatiya999/jarvis/PreflightUi.kt`: removed `GEMINI_IN_APP`, `GEMINI_READ_REPLY`, `GEMINI_SPEAK_FOR_ME`, `GEMINI_SEND_UNREADABLE`, `ENABLE_TYPING`, `ENABLE_SEND_OR_SPEAK`, `DISABLE_SPEAK_FOR_ME`, `USE_GEMINI_APP`, `handOffInBrowser`, `fillMode`, and `speakForMe`.
  - `app/src/main/java/com/kbhatiya999/jarvis/AndroidPlatform.kt`: updated `GeminiHandOff` construction to match the trimmed constructor.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AttentionOps.kt`, `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/VoiceEditOps.kt`, and `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/VoiceToolsOps.kt`: dispatch directly via `host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)`.
- **H2 — Domain session port:**
  - Added `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HandoverSession.kt` (pure Kotlin stdlib, no dependencies) defining `HandoverState` (`QUEUED`, `SENT`, `ANSWERED`, `SETTLED`, `DELETED`, `FAILED` with `canTransitionTo`), `HandoverTopic`, `HandoverTurn`, `HandoverReply`, `HandoverSessionRef`, and `HandoverSession` (`open`, `send`, `replies`, `settle`, `delete`).
- **Tests updated:**
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDriveTest.kt`
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/PreflightTest.kt`
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/AccountsGuardTest.kt`
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/SettingsLayoutGuardTest.kt`
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/SpeakFreelyTest.kt`
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiLinksTest.kt`
