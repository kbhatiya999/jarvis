# Plan 53: In-App Coaching & PARA Glossary Screen

Adds a read-only Coaching & PARA glossary in Settings → Help backed by shared `:shared` definitions and 1-tap copy, without modifying `NowScreen`, `ReviewScreen`, or `ParaScreen`.

---

### 53/1.1 Shared `CoachingGlossary` Model (`:shared`)
- Added `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/CoachingGlossary.kt` containing the 3 sections (`Coaching Modes`, `PARA + GTD + WOOP Modeling`, `Skill <-> App Contract`), all 12 terms/definitions, and `asCopyText()` markdown formatter.

### 53/1.2 `GlossaryScreen`, `HelpScreen` Link & Route Wiring (`:app`)
- Added read-only `app/src/main/java/com/kbhatiya999/jarvis/GlossaryScreen.kt` using strictly `UiKit` primitives (`Page`, `Hint`, `Block`, `PrefRow`, `AppButton`, `copyText`) with a top-bar `"Copy all"` / `"Copied ✓"` button.
- Added the `"Coaching & PARA glossary"` row under `Group("Reference")` in `app/src/main/java/com/kbhatiya999/jarvis/HelpScreen.kt` (`vm.open("glossary", "help")`) and routed `vm.screen == "glossary" -> GlossaryScreen(vm)` in `app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt`.

### 53/1.3 Tests & 4-Gate Verification
- Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/CoachingGlossaryTest.kt`.
- Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`) and confirmed zero `> IN PROGRESS` markers remain in `docs/handover/`.
- Updated `scripts/emu-boot.sh` to pass `-dns-server "${EMU_DNS:-8.8.8.8,1.1.1.1}"` so `00-run-android-emu` boots avoid stale QEMU DNS after macOS sleep/Wi-Fi changes.
