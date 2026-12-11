# Plan 69 · `"Copy manually"` & High-Attention `"Memory signed out"` Banner (`69/1.1`–`69/1.2`)

## 69/1.1 · Queue Clipboard Label & Header Declutter (`QueueStrip`, `Memory`, `QueueStripGuardTest`)

- **Clipboard action clarity (`QueueStrip.kt`, `QueueStripGuardTest.kt`):**
  - Renamed the secondary clipboard handover button in [QueueStrip.kt](../../app/src/main/java/com/kbhatiya999/jarvis/QueueStrip.kt) from `"Copy"` to `"Copy manually"` and updated [QueueStripGuardTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/QueueStripGuardTest.kt).
- **Decluttered `QueueStrip` (`QueueStrip.kt`, `Memory.kt`):**
  - Removed inline `view.memoryWarning` rendering from [QueueStrip.kt](../../app/src/main/java/com/kbhatiya999/jarvis/QueueStrip.kt) and cleared `memoryWarning` in `Memory.queueView()` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) so signed-out/disconnected warnings move exclusively to the high-attention sign-in banner.

## 69/1.2 · High-Attention `"Memory signed out"` + `"Sign in"` Banner (`Memory`, `UiKit`, `ChatScreen`, `NowScreen`)

- **Shared signed-out / disconnected check (`Memory.kt`):**
  - Added `Memory.isMemorySignedOut()` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt), returning `true` when Memory is enabled or configured and `memoryState` is `NO_LOGIN` / `NOT_SET_UP` or Neo4j auth/connection is signed out, expired, or disconnected.
- **Pinned high-attention banner (`UiKit.kt`, `ChatScreen.kt`, `NowScreen.kt`):**
  - Added `MemorySignedOutBanner` (`Ui.BadBg` fill, `4.dp` `Ui.Bad` accent bar, copy `"Memory signed out — changes stay local until you sign in"`, and 1-tap `Sign in` `AppButton` launching `Memory.startSignIn` + `GeminiHandOff.launchAuraSignIn` or `"memory"` screen) and `Page(..., banner)` in [UiKit.kt](../../app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt).
  - Pinned `MemorySignedOutBanner` at the top of [ChatScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ChatScreen.kt) whenever `memory.isMemorySignedOut()`, and at the top of [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt) whenever `memory.isMemorySignedOut() && queueView.count >= 1`.
