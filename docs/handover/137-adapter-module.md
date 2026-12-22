# 137 — Neo4j adapter module (`:adapter-neo4j`)

Moves Neo4j database transport and port adapter code out of `:core-coach` into a dedicated KMP module `:adapter-neo4j` so the compiler blocks `:app` and `:core-coach` from importing database adapters directly. Behaviour is unchanged.

### 137/1.1 — Extract `:adapter-neo4j` behind `implementation` in `:shared`

- **New module:** `adapter-neo4j/` (`adapter-neo4j/build.gradle.kts`, namespace `com.kbhatiya999.jarvis.adapter.neo4j`) with the same KMP targets as `:core-coach` (`androidTarget`, `iosArm64`, `iosSimulatorArm64`).
- **Dependency direction:**
  - `:adapter-neo4j` depends on `implementation(project(":core-coach"))` and `implementation(project(":domain"))`.
  - `:core-coach` does **not** depend on `:adapter-neo4j`.
  - `:shared` depends on `implementation(project(":adapter-neo4j"))` (not `api`, not exported from the iOS `JarvisCore` framework).
  - `:app` depends only on `:shared` and `:freellm`, so `:app` can no longer import `Neo4jClient`, `McpGraph`, `McpOAuth`, or `com.kbhatiya999.jarvis.core.memory.neo4j.*`.
- **Moved files (package names unchanged):**
  - `core-coach/.../memory/Neo4jClient.kt` (only `class Neo4jClient`) → `adapter-neo4j/.../memory/Neo4jClient.kt`
  - `core-coach/.../memory/McpGraph.kt` → `adapter-neo4j/.../memory/McpGraph.kt`
  - `core-coach/.../memory/McpOAuth.kt` → `adapter-neo4j/.../memory/McpOAuth.kt`
  - `core-coach/.../memory/neo4j/*.kt` (7 files: `Neo4jItemMutationCommands`, `Neo4jMemoryReads`, `Neo4jMemoryWrites`, `Neo4jPlanningCommands`, `Neo4jSetupReads`, `Neo4jTierACommands`, `Neo4jV2GtdCommands`) → `adapter-neo4j/.../memory/neo4j/*.kt`
- **Kept in `:core-coach`:**
  - `core-coach/.../memory/GraphStore.kt` holds `interface GraphStore`, `data class Neo4jConnection`, `JsonObject.nonZeroCounters()`, and `QueryResult.toToolJson(maxChars)` (split out of `Neo4jClient.kt`) because `core-coach` engines and `MemorySettings` depend on them.
- **Build & guard wiring:**
  - `settings.gradle.kts`: included `:adapter-neo4j`.
  - `Tiltfile`: added `adapter-neo4j/src` to `02-lint`, `03-test`, and `04-ios-kmp-compile` deps.
  - `mise.toml`: added `:adapter-neo4j:testDebugUnitTest` to `tasks.test` and `:adapter-neo4j:compileKotlinIosArm64` to `tasks."ios:kmp"`.
  - `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/CoachSources.kt`: added `"adapter-neo4j"` lookup.
- **Not changed / compile risks to verify on build:**
  - `shared/.../core/memory/Memory.kt` (`val oauth = McpOAuth(...)`, `fun verifyMcpNow(..., oauthClient: McpOAuth = oauth)`) and `SetupUseCase.kt` (`verifyMcpNow(..., oauthClient: McpOAuth = oauth)`) still expose `McpOAuth` in `:shared`'s public API while `:adapter-neo4j` is an `implementation` dependency; Kotlin/Native iOS framework header generation may warn about unexported `McpOAuth`, and `McpTest.kt` calls `verifyMcpNow` directly.
  - `Memory.kt` stays in `:shared`, so `:shared` still instantiates the Neo4j adapters directly.
