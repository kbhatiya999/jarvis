# Plan 49: Memory & MCP Connection UX (View, Copy, Edit, Verify, Sign In)

Refactors `MemoryLoginScreen` (`"memory-login"`) and `MemoryScreen` (`"memory"`) so returning users can directly view/copy the saved MCP address, edit & save it without forced browser sign-in, verify an MCP endpoint non-destructively (`Memory.verifyMcp`), and sign in / out independently of first-time database setup.

---

### 49/1.1 `Memory.verifyMcp` & Non-Destructive URL Handling
- Updated `MemorySettings.mcpUrl` in [MemorySettings.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt) to normalize via `McpOAuth.normalize` and clear `oauthSignedIn` / `forgetGraphChecks()` only when the normalized address actually changed.
- Added `Memory.verifyMcpNow` / `Memory.verifyMcp` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) to validate URL format and run non-destructive OAuth discovery (`McpOAuth.discover`)—plus live schema check if already signed in on that exact URL—without altering saved settings or signing out.

### 49/1.2 `MemoryLoginScreen` & `MemoryScreen` UX Overhaul
- Rebuilt OAuth login UI in [MemoryScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/MemoryScreen.kt) (`OAuthFields`, separated `Block("Database check & setup")`, and `AuraGuide` collapsed below when configured / open at top only on first-time blank setup):
  - Status summary + `Chip` (`Signed in` / `Signed out`), `CopyBlock("Saved MCP address", ...)` for immediate viewing & 1-tap copy, editable `OutlinedTextField` with dirty-state hint, explicit **`Save MCP`** (`ButtonKind.Done`), non-destructive **`Verify MCP`** (`ButtonKind.Secondary`), **`Sign in with Aura` / `Sign in again`**, **`Sign out`**, and **`Reset`**.
- Updated [MemoryPageScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/MemoryPageScreen.kt) (`MemoryScreen`) to show `CopyBlock("MCP address", ...)` / `CopyBlock("Database address", ...)` right in `Block("Connection")`, surface **`Sign in with Aura`**, **`Verify MCP`**, and **`Edit MCP & login`** when signed out with a saved MCP URL, and clarify the `Database tools` row copy (`"View, copy, edit MCP & sign-in"`).

### 49/1.3 Unit Tests, Emulator Check & Release
- Extended [MemoryTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/MemoryTest.kt) (`ConnectionModeTest`) for trailing-slash/whitespace normalization in `MemorySettings.mcpUrl` and [McpTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/McpTest.kt) (`McpOAuthTest.verifyMcpProbesNonDestructivelyAndRejectsInvalidUrls`) for `Memory.verifyMcpNow`.
- Verified `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, and `:shared:compileKotlinIosArm64`, inspected `MemoryScreen` and `MemoryLoginScreen` (both `Database password` and `Sign in with Aura` OAuth views) on `emulator-5554`, and released via `mise run tilt:release --yes` (`v1.0.18`).
