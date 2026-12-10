# Plan 67 · Lock-Screen Media Capture Guard & Tier A GTD Actions (`67/1.1`–`67/1.3`)

## 67/1.1 · Lock-Screen Media Capture Guard (`Talk`, `LockMediaGuard`, `Inbox`, `LiveSession`, `Memory`, `ActiveModeService`)

- **Core guard (`Talk.kt`, `LiveSession.kt`, `Inbox.kt`, `Memory.kt`):**
  - Added `passiveLockScreenMedia: Boolean` and `toolCommandUsed: Boolean` on [Talk.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Talk.kt), set in [LiveSession.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/LiveSession.kt) whenever a non-passive voice tool executes.
  - Added `LockMediaGuard.hasUserCommandIntent(talk)` and `LockMediaGuard.shouldSuppressCapture(talk)` in [Talk.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Talk.kt): suppresses `:Capture` creation when `passiveLockScreenMedia` is true unless explicit command intent exists (tool invocation, Rant Mode, mind proposals/asks, or direct `"Jarvis"` / GTD command phrasing).
  - Enforced `LockMediaGuard.shouldSuppressCapture(talk)` inside `Inbox.of` in [Inbox.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Inbox.kt) and at the entry of `Memory.captureTalk` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) so background audio transcripts never write `:Capture` or trigger `"N changes ready"` tray entries.
- **Android lock-screen + playback check (`ActiveModeService.kt`):**
  - Added `externalMediaPlaying()` (`AudioManager.isMusicActive`) paired with `locked()` (`KeyguardManager.isKeyguardLocked`) in [ActiveModeService.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt): skips passive `!wakeForced` offline wake-word triggers (`"locked while external media is playing"`) and flags `Talk.passiveLockScreenMedia = true` across `startSession` / `end` for passive wake sources running while external media plays on the lock screen.

## 67/1.2 · Tier A `mark_area_reviewed` & `set_fit` (`DirectKnob`, `TieredWall`, `Memory`, `NowScreen`, `ParaScreen`, `ReviewScreen`)

- **Tier A `TieredWall` & `DirectKnob` extensions (`DirectKnob.kt`, `TieredWall.kt`, `Memory.kt`):**
  - Added `fit: String? = null` on `DirectKnob.Spec` in [DirectKnob.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/DirectKnob.kt) and `ALLOWED_FITS = setOf("desk", "home", "calls", "anywhere")` + `n.fit` conditional update on `DIRECT_NODE_STATEMENT` in [TieredWall.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TieredWall.kt).
  - Updated `Memory.setItemFit` (and shared `patchLocalNodeFit` helper) in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) to execute atomic Tier A `DIRECT_NODE_STATEMENT` writes when eligible behind `inboxWall` (falling back to Tier B only when ineligible or absent from Neo4j).
  - Added `TieredWall.DIRECT_AREA_REVIEWED_STATEMENT`, `canApplyDirectAreaReviewed`, `buildDirectAreaReviewedWrite`, and `TieredWall.allowed` allowlist entry in [TieredWall.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TieredWall.kt), plus `Memory.markAreaReviewed(areaId, source)` in [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) atomically stamping `:Area.reviewed_at`, logging `:PhoneChange {status: 'applied'}`, bumping `PhoneSync.version`, and refreshing local `catalogue`/`AreaHealth` state.
- **1-tap UI chips (`NowScreen.kt`, `ParaScreen.kt`, `ReviewScreen.kt`):**
  - Wired compact `@desk`, `@home`, `@calls`, and `@anywhere` quick-assign `Chip`s onto untagged (`fit.isNullOrBlank()`) Next Actions in [NowScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/NowScreen.kt) (`NowActionCard`).
  - Wired 1-tap `Mark reviewed` `Chip`s on each Horizon 2 Area card in [ParaScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt) and Stage 3 (`3. Get Creative`) in [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt) while preserving `StructureScreenGuardTest` constraints.

## 67/1.3 · Verification, Docs & Signed Release Rollout

- **Tests & living docs:** Added [LockScreenMediaAndTierAActionsTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/LockScreenMediaAndTierAActionsTest.kt) covering `LockMediaGuard` suppression vs. command-intent bypass, `TieredWall` allowlist & `WalledGraph`, `Memory.markAreaReviewed`, and `Memory.setItemFit`; updated [ARCHITECTURE.md](../ARCHITECTURE.md) and [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md).
- **Gradle gates:** Verified `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, and `:shared:compileKotlinIosArm64` pass cleanly with zero `> IN PROGRESS` / `> FUTURE DRAFT` handover markers.
