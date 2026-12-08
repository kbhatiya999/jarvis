# Plan 51: Reliable Voice Note Capture & Chat Past-Recall Routing

Fixes the voice hallucinated-note gap (observed on the Pixel `08:55` session where Live said *"I am making a note of this for you to discuss with Gemini"* without calling `quick_capture` or `consult_mind`), and tightens text-chat `EditLane` routing so past-memory misses and *"make a note / ask Gemini"* turns route reliably to `truth` or `note`.

---

### 51/1.1 Live Voice `quick_capture` & Anti-Hallucination Prompt Rule
- Broadened `Tools.QUICK_CAPTURE` description in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Tools.kt` so it is no longer restricted to *"without discussing it"* and explicitly covers mid-conversation notes, follow-ups, and questions to ask Gemini (*"make a note"*, *"note this"*, *"save this for Gemini"*, *"I'll ask Gemini about this"*).
- Added the `NOTE TAKING & GEMINI FOLLOW-UPS` hard rule in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Prompts.kt` (`Prompts.context`) and reinforced it in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Jarvis.kt` (`Jarvis.systemPrompt`): Live must call `quick_capture` (or `consult_mind(kind="note")`) in that turn and is forbidden from claiming it is making a note or saving for Gemini without invoking a capture/note tool.

### 51/1.2 Text Chat `EditLane` Past-Recall & Note-for-Gemini Guidance
- Updated `EditTools.truth` and `EditTools.note` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/EditLane.kt` plus `SkillParts.HOST_EDIT` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt` so past-memory misses after `search_here` route to `truth` (`Lane.READ` / `FastReads.SAID`) instead of answering from missing context, and explicit *"make a note / save for Gemini"* requests route to `note` (queuing a `Request:` `TrayItem`).

### 51/1.3 Tests, Spec Update & 4-Gate Verification
- Updated `docs/BEHAVIOR_SPEC.md` (`§4 Unified Voice & Text`).
- Added prompt and tool assertions in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/QuietJarvisTest.kt` and `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/EditLaneTest.kt`.
- Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`) and confirmed zero `> IN PROGRESS` markers remain in `docs/handover/`.
