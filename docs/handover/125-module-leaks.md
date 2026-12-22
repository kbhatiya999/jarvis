# 125 Module leaks

Modules stop re-exporting their adapters.

### 125/1.1

Step D7.1 (`docs/low-level/8-architecture-flaws.md` A9). Audited every `api(project(...))` in `shared/build.gradle.kts` and `core-coach/build.gradle.kts` by grepping public signatures and consumer imports (not built in this session).

**Changes made:**

- `shared/build.gradle.kts`: changed `api(project(":freellm"))` to `implementation(project(":freellm"))`. `:freellm` is not exported in the `JarvisCore` iOS framework block.
- `app/build.gradle.kts`: added explicit `implementation(project(":freellm"))` because 11 files under `app/src/main/java/com/kbhatiya999/jarvis/` import `dev.freellm.*` directly (`JarvisViewModel.kt`, `UiKit.kt`, `MainActivity.kt`, `KeyUi.kt`, `FreeTiersScreen.kt`, `SettingsScreen.kt`, `ModelsScreen.kt`, `SetupScreen.kt`, `CallsScreen.kt`, `SearchPane.kt`, `MemoryScreen.kt`).

**Kept `api(project(...))` (public API or iOS framework export):**

- `shared/build.gradle.kts`: `:domain`, `:core-persona`, `:core-memory`, `:core-coach` and `:core-voice` are all listed in `export(project(...))` for the `JarvisCore` iOS framework; Kotlin Multiplatform requires exported project dependencies to be declared with `api`.
- `core-coach/build.gradle.kts`:
  - `:domain` — five public classes in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/` implement `:domain` interfaces (`WriteQueue` → `WriteOutboxPort`, `CatalogueStore` → `CatalogueCachePort`, `JournalStore` → `JournalCachePort`, `WorkingSetStore` → `WorkingSetCachePort`, `HorizonStore` → `HorizonCachePort`).
  - `:freellm` — public signatures in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/` expose `dev.freellm` types (`CallLog.kt`, `ProviderLinks.kt`, `ModelRanker.kt`, `ModelCatalog.kt`, `Router.kt`, `FastReads.kt`, `ModelPool.kt`, `PhoneTools.kt`, `GraphTools.kt`, `LlmProvider.kt`).
  - `:core-memory` — `ItemSheetState.detail` (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/ItemSheetPresenter.kt`) and `CoachReads.itemDetail` (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/Ports.kt`) expose `ItemDetail`.
  - `:core-persona` — `CoachReads.personas()` (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/Ports.kt`) returns `List<PersonaPlugin>`.

**Remaining leak and compile risks:**

- Because `shared` keeps `api(project(":core-coach"))` and `core-coach` keeps `api(project(":freellm"))`, `:freellm` is still transitively visible to `app` and other consumers until `:freellm` types are moved behind ports out of `core-coach`'s public API.
- Not compiled or tested (builds and tests were not run in this session). Low risk on Android, `androidUnitTest` and iOS targets because `shared/src/commonMain` still has `implementation(project(":freellm"))`, `app` has explicit `implementation(project(":freellm"))`, and no iOS `export(...)` entry changed.
