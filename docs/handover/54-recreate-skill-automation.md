# Plan 54: Recreate Skill Option & In-App Web Automation

Adds a `"Recreate skill"` action on the Skill screen and Chrome Accessibility automation in `GeminiAccountWatcher` to delete the existing `jarvis` skill (when present) and recreate it from `GeminiSkill` Name, Description, and Instructions.

---

### 54/1.1 Shared Skill Recreate Plan & Memory API (`:shared`)
- Extended `GeminiDrive.Step` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDrive.kt` with `WAIT_SKILLS_PAGE`, `DELETE_SKILL`, `OPEN_CREATE_SKILL`, `FILL_SKILL`, and `SAVE_SKILL`, added `planRecreateSkillWeb(checkAccount)` and honest `summary(...)` branches.
- Added `HandOffHost.recreateSkillOnWeb(name, description, instructions)` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/HandOff.kt` and `Memory.recreateGeminiSkill()` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt` (respecting active convert mode instructions when `convertStage` is `FORMING` or `CHECKING`).

### 54/1.2 Chrome Web Skill Automation & `GeminiSkillScreen` Option (`:app`)
- Implemented `GeminiHandOff.recreateSkillOnWeb` in `app/src/main/java/com/kbhatiya999/jarvis/GeminiHandOff.kt` to copy instructions, open `GeminiLinks.skills(email())` in Chrome, and arm `GeminiAccountWatcher.startSkillRecreate`.
- Added Chrome Skills WebView step handlers in `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`: wait for `/skills` list hydration (`Installed (` / `All (`), delete installed `jarvis` via `More options` → `Delete` → confirm `Delete` (or continue cleanly if not installed), open `Create` → `Create manually` (supporting both labelled `"Create"` and unlabelled `+` next to `"Search"`, plus `contentDescription` fallback when `text` is empty), focus and paste `Name`, `Description`, and ~139k-char `Instructions` into the 3 form fields (`SHOW_MODE_HIDDEN`), and scroll above the sticky header to click `Save skill` before marking `settings.skillAdded = true`.
- Added the `"Recreate skill"` button (with fallback Accessibility prompt + `"Turn on accessibility"` shortcut when Accessibility is off) inside `Block("Gemini skill")` in `app/src/main/java/com/kbhatiya999/jarvis/GeminiSetupScreens.kt`, and updated `GeminiAccountWatcher.isEnabled` to accept both `flattenToString()` and Android OS short-form `flattenToShortString()` (`com.kbhatiya999.jarvis/.GeminiAccountWatcher`) entries in `ENABLED_ACCESSIBILITY_SERVICES`.

### 54/1.3 Tests & Verification
- Added `theSkillRecreatePlanWaitsChecksDeletesOpensFillsAndSaves` in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDriveTest.kt` and Skill screen assertions in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiTabGuardTest.kt`.
- Verified `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, and `:shared:compileKotlinIosArm64`, and verified live `"Recreate skill"` automation on both `emulator-5554` and Pixel 10 Pro Fold (`5A281FDCG0005P`).
