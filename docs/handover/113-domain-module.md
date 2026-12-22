# 113 A domain module

NowPicker and the hard rules move into a module that depends on nothing.

### 113/1.1

Created the pure Kotlin Multiplatform Gradle module `:domain` (`domain/build.gradle.kts`, wired into `settings.gradle.kts`, `core-coach/build.gradle.kts`, and `shared/build.gradle.kts` including iOS framework export) with the same targets as `core-persona` (`androidTarget`, `iosArm64`, `iosSimulatorArm64`) and no dependencies on other project modules, JSON, databases, HTTP, models, or Android APIs.

Moved `NowPicker` logic into `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/NowPicker.kt` using its own small input/output types (`DayPlanInput`, `ReadyPrereqInput`, `DeadlineInput`, `HurdleInput`, `AppointmentInput`, `RoutineInput`, `Selection`, etc.), with `gtdMatches`, `dueRowLine`, and `MAX_URGENCY` inlined so it does not import `WorkingSet`, `LivingDay`, `ReadyChecks`, `GtdContext`, `Contract`, `Urgency`, `Slipping`, or `Plain`.

Kept `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowPicker.kt` as a thin adapter that maps read-model types into `domain.NowPicker` and back, preserving all existing public types, signatures, callers, and tests (`NowPickerTest`, `ReorgOverlayTest`, `PlanAheadGuardTest`).

Traps:
- Kotlin does not allow nested `typealias` inside an `object`, so the adapter declares its own `ActionPick` and `HardItem` data classes and converts between them.
- `Slipping` references `SkillParts`, so `urgency` and `slipping` are computed by the adapter and passed as values in `DeadlineInput` instead of moving `Urgency`/`Slipping` into `:domain`.
- `PlanAheadGuardTest` reads `NowPicker.kt` in `core-coach` as text and checks for forbidden tokens (`FreeLlm`, `Router`, `GraphStore`, etc.); the adapter file must stay clean of them.
