# Plan 66: Official PARA & GTD Holistic Views

Refactors Jarvis's daily execution, Horizon 2 Area diagnostics, and Weekly Review around official GTD & PARA views (`PROJECT-10` boundary principle), keeping internal `:Basics` Neo4j caching and `Screens.NOW` / `"today"` route aliases intact under the hood:

---

### 66/1.1 GTD Daily Execution View (`NowPicker` + `NowScreen`)
- [NowPicker.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowPicker.kt): Added `HardItem`, `State.hardLandscape` (fixed `Appointment`s + active `due_kind == "hard"` cutoffs sorted chronologically), and `State.waitingForCount`.
- [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt): Separated **Block 1: `Hard Landscape (Calendar)`** (backward anchors, `Calendar` / `Set anchors` entry, `AskWindow` chip, post-wake `DayMode` selector, up to 3 fixed commitments, inline prerequisite pill) from **Block 2: `Next Actions`** (`@context` chips, primary/alternates, collapsed `Checklists (N open)`, `Waiting For (N) · Review`, and `Overdue nudges (N) · Review`).

---

### 66/1.2 Horizon 2 Area Health Diagnostic (`AreaHealth` + `ParaScreen`)
- [Catalogue.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt): Projected `:Area` `standard` / `charter` onto `CatalogueEntry.standard` (`Catalogue.QUERY` + `save`/`load`).
- [AreaHealth.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AreaHealth.kt) & [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt): Added pure `AreaHealth.scan(...)` & `Memory.areaHealth()` reporting strictly official PARA/GTD facts per active `Area` (`standard`, `activeProjects`, `stalledProjects`, `activeChecklists`, `activeNextActions`, `checklistMisses14d`, `overdueHardDeadlines`, `reviewedMs`, quiet `reviewDue`) with zero synthetic `"Starving"` or `"Slipping"` labels.
- [ParaScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt): Added read-only `Block("Horizon 2 · Areas of Focus")` above `ParaOutline.top(tree)` showing per-Area official PARA/GTD facts and `0 Projects · 0 Checklists` / `N Stalled` / `Review due` chips.

---

### 66/1.3 3-Stage GTD Weekly Review (`WeeklyReviewStages` + `ReviewScreen`)
- [WeeklyReviewStages.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WeeklyReviewStages.kt) & [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt): Added pure `WeeklyReviewStages.build(...)` & `Memory.weeklyReviewStages()` organizing review telemetry into **1. Get Clear**, **2. Get Current**, and **3. Get Creative (Horizon 2 · Areas of Focus)**.
- [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt): Replaced `"Plan week"` with `"Weekly Review"` (3-stage modal + `"Weekly Review in Gemini"`), added `"GTD Weekly Review"` stage summary & `"3. Get Creative · Horizon 2 Areas of Focus"` blocks inside `Triage`, renamed `"Agenda"`/`"Future"` tabs to `"Calendar"`/`"Someday"`, and updated `"+ Today"` to `"+ Active"`.

---

### 66/1.4 Terminology Alignment, Living Docs, Tests & Pixel Ship (`:shared` + `app/` + `docs/` + `tests/`)
- [SettingsScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/SettingsScreen.kt), [SettingControls.kt](../../app/src/main/java/com/kbhatiya999/jarvis/SettingControls.kt), [GeminiTabScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiTabScreen.kt), [JarvisScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/JarvisScreen.kt), & [DayPlanScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/DayPlanScreen.kt): Aligned user-facing labels to **Horizon Snapshot**, **Calendar & Next Actions**, and **Add active Next Actions** while preserving internal `:Basics` Neo4j caching and `Screens.NOW` / `"today"` route aliases.
- [OfficialParaGtdViewsTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/OfficialParaGtdViewsTest.kt) & [StructureScreenGuardTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/StructureScreenGuardTest.kt): Added unit coverage for `Hard Landscape` / `Waiting For`, factual `AreaHealth.scan`, and `WeeklyReviewStages.build`, and updated `NowScreen` block assertions.
- [ARCHITECTURE.md](../ARCHITECTURE.md) & [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md): Synced navigation and behavior specs for GTD Daily Execution, Horizon 2 Areas of Focus, and 3-Stage GTD Weekly Review.
- Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`), committed on `main`, built clean signed release APK, and installed onto Pixel.
