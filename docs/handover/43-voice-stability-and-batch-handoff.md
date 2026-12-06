# Plan 43: Active Voice Turn Stability & 100-Item Batch Handover (`SKILL_VERSION = "20"`)

Two production fixes delivered on top of [Plan 42](42-active-coaching-and-day-planning.md): preventing mid-conversation cutoffs when Jarvis opens a proactive voice session, and scaling phone-to-Gemini handovers + Neo4j filing to 100-item batches via `ACTION_PASTE` and Cypher `UNWIND`.

---

### 43/1.1 Active Voice Turn Hold & `stay_silent` Timeout Guard
Fixed premature mid-conversation cutoffs in [ActiveModeService.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt) backed by pure testable timing rules in [SpeechHold.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/SpeechHold.kt):
- **Arm `openedTalkLimit` at mic open:** Added `micOpenedInTalkAt` and moved `openedTalkLimit` arming from `sessionStartedAt` into `startListening` so Jarvis's own opening speech never consumes the 45 s reply budget.
- **Disarm once user speaks:** Guarded `openedTalkLimit` with `SpeechHold.openedTalkExpired(...)` and cancelled it as soon as `onUserText` or live microphone voice activity (`lastVoiceAt >= micOpenedInTalkAt` / `voiceChunks`) arrives (`SpeechHold.hasUserSpeech(...)`).
- **Continuous multi-turn extension & `stay_silent` guard:** Removed the one-shot `replyWaitUsed` boolean so every `onUserText` refreshes `listenTimeout` via `SpeechHold.extendedReplyWaitMs(...)`, and updated the `heardUser && !addressed` (`stay_silent`) path in `onTurnComplete()` to use `SpeechHold.staySilentExtendMs(...)`.
- **Verification:** Covered in [ActiveVoiceHoldTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/ActiveVoiceHoldTest.kt) (opening hold, active speech past 45 s, multi-turn `listenTimeout` refresh, `stay_silent` hold, and source guards on `ActiveModeService.kt`).

---

### 43/2.1 100-Item Handover Bundling & Native `ACTION_PASTE` Composer Fill
Scaled outgoing phone-to-Gemini bundles and large-prompt filling across [Offload.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Offload.kt), [HandOff.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/HandOff.kt), [TalkHandOff.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TalkHandOff.kt), [ChangesReady.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ChangesReady.kt), [MemorySettings.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt), [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt), and [GeminiAccountWatcher.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt):
- **100-item / 80 KB bundle limits:** Raised `Offload.BUNDLE_MAX_ITEMS = 100`, `Offload.BUNDLE_MAX_CHARS = 80_000`, `ChangesReady.MAX_KEPT = 100`, and `MemorySettings.writeWaiting` retention to `120`.
- **Compact bundle pointers & split notice:** Compacted `TalkHandOff` (`MAX_NOTES_CHARS = 240`, `capture=<id>` pointers instead of duplicating long transcripts per tray entry), added `HandOff.compactMeta(...)` + aligned `HandOff.bundled(...)` byte accounting, and updated `Memory.copyWaiting` to report `"Sent ${items.size} of $totalBefore — $left still queued (...)."` when split.
- **Native Gemini `ACTION_PASTE` first:** Added `Run.nativePastedAt` and `MAX_SET_TEXT_CHARS = 4_000` in [GeminiAccountWatcher.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt) so native Gemini `fill(root, r, now)` focuses, pastes via `ACTION_PASTE` first, and only falls back to `ACTION_SET_TEXT` when `text.length <= 4_000`.
- **Tests:** Updated [OffloadTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OffloadTest.kt) and [HandOverEverythingTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/HandOverEverythingTest.kt).

---

### 43/2.2 Skill v20 Cypher `UNWIND` Batching & Larger Queue Reads
Bumped the Gemini Web skill contract to **v20** in [Contract.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Contract.kt), [SkillText.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillText.kt), [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt), and [Templates.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Templates.kt), plus regenerated [gemini-skill.md](../archive/2026-12-05/v3/gemini-skill.md):
- **Contract & read limits:** Added `Contract.F_BATCH_UNWIND = "batch_unwind"` (`SKILL_VERSION = "20"`, `SCHEMA_VERSION = 5`), raised `Q_CAPTURES` to `LIMIT 50` with 1,200-char transcript previews, raised `PhoneChange` scripts to `LIMIT 100` (50 for heavy `reorg`), and updated `TOOLS_GEMINI` (`at most 15 tool calls`).
- **Four Cypher `UNWIND` shapes:** Added `"UNWIND "` to `Templates.STARTS` and four read-once -> think-once -> batch-write shapes (`SHAPE_BATCH_SAID`, `SHAPE_BATCH_TASKS`, `SHAPE_BATCH_NOTES`, `SHAPE_SETTLE_CAPTURES`) to `SkillParts.SHAPES` and `FILING_CAPTURES`.
- **Verification:** Updated [PromptGoldenTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/PromptGoldenTest.kt) (`geminiVersion = "20"`), [ContractTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/ContractTest.kt), [SkillPartsTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/SkillPartsTest.kt), [TemplatesTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/TemplatesTest.kt), and updated [docs/SCHEMA.md](../SCHEMA.md), [docs/ARCHITECTURE.md](../ARCHITECTURE.md), and [docs/BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md).
