# Plan 55: Aura Memory Login with Saved Google Email

Pre-fills Aura MCP OAuth with the user's saved Google email (`login_hint`), surfaces the linked Google account on Memory sign-in screens, and adds opt-in Chrome Accessibility automation in `GeminiAccountWatcher` for Neo4j Aura's `"Continue with Neo4j Aura"` → `"Continue with Google"` → account/consent flow.

---

### 55/1.1 OAuth `login_hint` & Shared Aura Sign-In Plan (`:shared`)
- Updated `McpOAuth.beginSignIn(mcpUrl, loginHint)` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/McpOAuth.kt` and `Memory.startSignIn` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt` to append `login_hint` from `settings.webEmail()` when a valid email is saved.
- Extended `GeminiDrive` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDrive.kt` with `Step.WAIT_AURA_PAGE`, `Step.AURA_SIGN_IN`, `planAuraLoginWeb()`, `isAuraLoginPage(urlBarText, hasAuraUi)` (strictly allowing only `*.auth0.com`, `login.neo4j.com` / `auth.neo4j.com`, and `accounts.google.com`), and `summary(...)` lines.

### 55/1.2 Chrome Accessibility Aura Google Sign-In & UI (`:app`)
- Added `GeminiAccountWatcher.startAuraSignIn` and `auraLogin` host-guarded steps (`waitAuraPageStep`, `auraSignInStep`) in `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt` to tap `"Continue with Neo4j Aura"`, tap `"Continue with Google"` on Neo4j login, select `settings.webEmail()` / tap `"Continue"` on Google OAuth chooser (stopping cleanly if password/2FA/CAPTCHA appears), and tap `"Accept"` on Aura's consent screen before silently finishing on redirect back to Jarvis (`OAuthRedirectActivity`).
- Added `GeminiHandOff.launchAuraSignIn` in `app/src/main/java/com/kbhatiya999/jarvis/GeminiHandOff.kt` and wired it across `app/src/main/java/com/kbhatiya999/jarvis/MemoryScreen.kt`, `app/src/main/java/com/kbhatiya999/jarvis/MemoryPageScreen.kt`, and `app/src/main/java/com/kbhatiya999/jarvis/SetupScreen.kt` alongside inline saved Google email status and `"Google account"` links.
- Updated `app/src/main/res/values/strings.xml` (`gemini_watcher_description`) to reflect Chrome Aura sign-in scope accurately.

### 55/1.3 Tests & Verification
- Added `login_hint` assertions in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/McpTest.kt` and host-guard / plan assertions in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDriveTest.kt`.
- Ran `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, and `:shared:compileKotlinIosArm64`, and verified live on `emulator-5554`.
