# 123 Hard rules written once

Each hard rule lives once in the domain and the skill text is checked against it.

### 123/1.1

Moved the hard GTD/PARA rules, caps, buckets, privacy levels and contract vocabularies shared between Kotlin and the Gemini skill text into one pure KMP `commonMain` object in the `domain` module: `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HardRules.kt`. Zero bytes of `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt` were changed (the skill text is hashed and pasted into Gemini).

Kotlin copies updated to delegate to `HardRules`:
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Contract.kt`: all contract vocabularies (`WANT_STATUSES`, `DUE_KINDS`, `CRITICALITY`, `EVENT_TYPES`, `REPEAT_VALUES`, `NOTE_KINDS`, `CLOSING_RESULTS`, `MOVE_ACTIONS`, `MOVE_ORIGINS`, `MOVE_OUTCOMES`, `CAPTURE_STATUSES`, `PHONE_CHANGE_STATUSES`, `PHONE_CHANGE_KINDS`, `EXPERIENCE_KINDS`, `RESOLUTION_STATUSES`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaHealth.kt`: `ACTIVE_PROJECT_CAP` (`8`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ContractCheck.kt`: `STUCK_PASSED_DAYS` (`7`), `STUCK_RAISES` (`3`), `STUCK_MAX_CRITICALITY` (`1`), `DEFAULT_WINDOW_HOURS` (`2`), and `PROJECT_NO_TASK` uses `HardRules.STALLED_PROJECT_OPEN_STATUSES`.
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TieredWall.kt`: `ALLOWED_HORIZONS` (`today`, `week`, `month`, `future`) and `ALLOWED_FITS` (`desk`, `home`, `calls`, `anywhere`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ReorgRequest.kt`: `MAX_IDS` (`25`), `HardRules.HORIZONS`, `HardRules.GTD_CONTEXTS` and `HardRules.TIME_ANCHORS` (`morning`, `afternoon`, `evening`, `night`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Basics.kt`: `GEMINI_REFRESH_HOURS` (`6`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Neglect.kt`: `DEFAULT_THRESHOLD` (`3`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ReminderFollowUp.kt`: `MAX_REPEATS` (`8`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ConvertPlan.kt`: `RANK` (`HardRules.VISIBILITY_RANK`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemoryConvert.kt`: `REDACTED` (`[secret withheld]`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Offload.kt`: `BATCH_50` (`50`) and `BATCH_100` (`100`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AttentionDetector.kt`: `STALE_CLARIFY_AGE_MS` (`HardRules.STALE_INBOX_DAYS * DAY_MS`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/FractalAlignment.kt`: `WEEK_STALE_MS` (`HardRules.STALE_INBOX_DAYS * DAY_MS`) and `LONG_STALE_MS` (`HardRules.STALE_WAITING_DAYS * DAY_MS`).
- `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Stuck.kt`: `KEEP_MS` (`HardRules.STUCK_PASSED_DAYS * DAY_MS`).

Left untouched because another session is editing `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/`: `PhoneChanges.kt` still uses the inline `30 * 86_400_000L` undo window (matching `HardRules.UNDO_WINDOW_DAYS = 30`).

Added `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/HardRulesSkillAgreementTest.kt`, asserting that `SkillParts` agrees with every cap, threshold, stalled-project rule, bucket, context, day band, visibility rule, secret redaction placeholder and vocabulary in `HardRules`.

Disagreements found: none between Kotlin and the skill text (note: `Q_AUDIT.stalled_projects` filters `coalesce(p.visibility, 'normal') IN ['normal', 'private']` for read privacy while `ContractCheck.PROJECT_NO_TASK` counts all active projects regardless of visibility because it only returns counts).

Not run here (per task rules): Gradle, tests, and iOS compilation were not executed.
