# Plan 68 · Progressive Queue Escalation & Voice Handover (`68/1.1`–`68/1.2`)

## 68/1.1 · 3-Tier `QueueStrip` Escalation & 1-Tap Collapsed `Process` (`QueueView`, `QueueStrip`, `Memory`)

- **Shared escalation model (`QueueView.kt`, `Memory.kt`):**
  - Added `QueueView.AttentionLevel` (`HIDDEN`, `CALM`, `WARM`, `URGENT`) plus `oldestAgeMs`, `needsAskingCount`, `hasHardDeadline`, `canClearSynced`, and `QueueView.subtitle` in [QueueView.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueView.kt) and [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt).
  - Escalates from `CALM` (`1–2` items, `<4h`) to `WARM` (`3–5` items, `4h–12h`, or `>=1` `needs-asking`) and `URGENT` (`>=6` items, `>=12h`, or queued hard deadline).
- **UI escalation & 1-tap `Process` (`QueueSheet.kt`):**
  - Updated [QueueSheet.kt](../../app/src/main/java/com/kbhatiya999/jarvis/QueueSheet.kt) to surface a 1-tap `Process` button on the collapsed header whenever `view.any` holds, styling `WARM` (`Ui.WarnBg`) and `URGENT` (`Ui.BadBg` + `Ui.Bad` accent bar) with age/count subtitles.

## 68/1.2 · Voice Coach Queue Awareness & Spoken Handover (`LocalGraphContext`, `AttentionDetector`, `MemorySettings`, `LiveSession`, `Tools`)

- **Queue context & proactive nudge (`LocalGraphContext.kt`, `AttentionDetector.kt`, `MemorySettings.kt`, `Memory.kt`):**
  - Added `QueueSnapshot`, `queueSnapshotOf`, and `queueSummary` in [LocalGraphContext.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/LocalGraphContext.kt).
  - Added 6h cooldown-gated (`MemorySettings.lastQueueVoiceNudgeMs`) `AttentionDetector.queuePromptItem` in [AttentionDetector.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AttentionDetector.kt) and wired it into `Memory.selectAttentionPick` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) when `state.inUse == true` and unlocked.
- **Hands-free spoken handover (`LiveSession.kt`, `Tools.kt`):**
  - Added `QueueHandover` phrase matching in [LiveSession.kt](../../core-voice/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/LiveSession.kt) and explicit `HAND_TO_GEMINI` queue-processing guidance in [Tools.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Tools.kt) for *"process my queue"* / *"hand over the queue"* / *"file my queued items"*.
