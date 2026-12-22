# 121 Two-way Gemini session

A temporary conversation held by Jarvis over the Gemini API, deleted once settled.

### 121/1.1

Implemented `HandoverSession` over the existing free Gemini API path (step H3) with local-only turn history, in-place back-and-forth UI, Payment mode blocking, secret/private filtering, and the inbox wall preserved.

- **Domain session adapter (KMP `commonMain`):**
  - Added `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiHandoverSession.kt`: implements `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HandoverSession.kt` over `freellm/src/commonMain/kotlin/dev/freellm/FreeLlm.kt` (`providers = setOf(Provider.GEMINI)`), reusing the owner's existing free Gemini API key store in `MemorySettings` and stateless OpenAI-compatible chat completions (`chat/completions`). Sends nothing to any server-side stored-interaction feature.
  - Turn history and replies live strictly in local memory (`sessions` map guarded by a `Mutex`) and are cleared/removed on `delete()`.
  - **Inbox wall preserved:** no new memory-write path is added. Only two tools are exposed: read-only `search_memory` (`privateAllowed = false`) and `capture_to_inbox` (delegates to existing `Memory.capture(...)` behind the inbox wall).
  - **Payment mode guard:** `open()` and `send()` refuse with `PAYMENT_MODE_BLOCK` (`"Payment mode is on: nothing was sent."`) when `settings.paymentMode` is true.
  - **Secret/private filtering:** `GeminiHandoverSession.filterForHandover(...)` runs on topic title/context, every outgoing turn, `search_memory` results, and `capture_to_inbox` text before sending or saving. Lines matching `visibility=private` / `visibility:vault` / `[private]` / `[vault]` are dropped; lines matching `MemoryConvert.secretShaped` (`password` case-insensitively or 12+ consecutive digits) are replaced with `MemoryConvert.REDACTED` (`[secret withheld]`). `filterSummary(sessionId)` reports counts to the UI.
- **Memory wiring:**
  - Added `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/HandoverSessionOps.kt`: `Memory.createHandoverSession()` and `Memory.buildHandoverSessionTopic()`. Leaves `Memory.kt` untouched.
- **Hand-over screen:**
  - Updated `app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt`: keeps the existing open-Gemini hand-over as a clearly labelled second button (`"Open Gemini app/web"` calling `memory.handOffBacklog(GeminiTarget.DEFAULT)`), and adds the primary in-place temporary conversation (`"Start session"` / `"Restart session"`): states clearly that the conversation cannot change memory (read-only search and capture-to-inbox only), blocks and warns when Payment mode is on, displays the turns and filtering summary in place, supports typed replies (`LivingField`) and voice dictation (`RecognizerIntent.ACTION_RECOGNIZE_SPEECH`), and `"Settled"` calls `settle()` then `delete()` to drop local history.
  - Preserves all `HandOffOnlyInGeminiTabGuardTest` tokens (`memory.handOffBacklog(`, `memory.reconnectJarvisMemory()`, `memory.startGeminiTest()`, `memory.dropWaiting(`, `GeminiLink(GeminiPage.CHAT`).
- **Compile risks (builds/tests were not run per task rules):**
  - `app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt`: imports `com.kbhatiya999.jarvis.domain.HandoverSessionRef`, `HandoverState`, `HandoverTurn` (available via `api(project(":domain"))` in `shared/build.gradle.kts`) and uses `LivingTone.NEUTRAL` on the `Speak` button (matches `LivingDateWords.kt`).
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiHandoverSession.kt`: relies on `FreeLlm.chat(LlmRequest(...))` returning `LlmAnswer` with `.reply`; double-check `ToolDef.parameters` and `Provider.GEMINI` import if `freellm` API shifts.
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/HandoverSessionOps.kt`: calls `settings.paymentMode`, `settings.waiting()`, `backlog()`, `searchText(query, privateAllowed = false)`, and `capture(text, Source.TEXT, idWhenQueued = true)` — verify if the concurrent `MemorySettings.kt` refactor renames `paymentMode`.
  - No unit test run was executed; `FreeLlmGuardTest`, `WallTest`, `HandoverGuardTest`, and `HandOffOnlyInGeminiTabGuardTest` should be run after concurrent refactors land.
