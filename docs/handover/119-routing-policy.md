# 119 One routing policy

Dead routing branches go and one policy picks the model.

### 119/1.1

Steps D1d and D1e from [11-decision-gates.md](../low-level/11-decision-gates.md) and [3-models-and-keys.md](../low-level/3-models-and-keys.md).

- **D1d (fixed inbox wall in routing):** Removed the unreachable wall-off routing branches in
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt` (`usableProviders()`),
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/CaptureOps.kt` (`input()`, `askNow()`),
  - `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/QueueOps.kt` (`attempt()`, `fallbackOrder()`).
  Non-routing wall branches and the stored `inboxWall` property in `MemorySettings.kt` were left untouched.
- **D1e (pure routing policy):** Added `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/RoutingPolicy.kt` (`RoutingSnapshot`, `ProviderDecision`, `ModelDecision`, `RoutingPolicy`) with filter-shaped provider rules (free pool membership, key presence, Gemini quota hit), each returning a plain reason. `Memory.routingSnapshot()` is the adapter. `Memory.usableProviders()`, `Memory.editFirst()`, `Memory.briefNow()`, `CaptureOps.kt` (`input()`), `QueueOps.kt` (`routeCaption()`), `WakeLifecycleOps.kt` (`runWake()`), and `WakePlanOps.kt` (`nightSortAt()`) ask `RoutingPolicy`.
- **ModelsScreen fix:** `app/src/main/java/com/kbhatiya999/jarvis/ModelsScreen.kt` (`AllowedModelsScreen`) now asks `RoutingPolicy.providers(vm.jarvis.memory.routingSnapshot())` instead of checking `settings.powerful`, so Groq, OpenRouter, and NVIDIA with keys are no longer hidden as "Used only when everything runs on this phone."
- **Switch preserved:** The "Run everything on this phone" (`powerful`) switch stays; it still governs `briefTaskClass`, `allowsNightSort`, and `runOnPhone` when there is no Groq key.
- **Tests:** Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/RoutingPolicyTest.kt`.
