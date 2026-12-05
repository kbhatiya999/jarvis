# 41. Methodology redo: schema fixes, Android clutter removal, and PARA/GTD/BuJo/CCAR alignment

This page is the handover for Plan 41. Every change has a number **x.y** and a heading below; a change is cited as `41/x.y` in commit messages, tests, and the other handover pages it touches.

Source of truth: [32-management-method-and-voice.md](32-management-method-and-voice.md), [40-view-only-screens-queue-and-ask-windows.md](40-view-only-screens-queue-and-ask-windows.md), and [06-para-schema.md](../v3/06-para-schema.md).

## Step 1: Schema, integrity checks, and skill shapes

### 1.1 Schema DDL, upgrades, and integrity checks for Goal, AskWindow, and Project
Done (`MemorySchema.kt`, `IntegrityChecks.kt`, `Contract.kt`).
- Added `:Goal` to the `content_text` fulltext index in `MemorySchema.ddl` and bumped `MemorySchema` upgrades to version `6` (`goal_id`, `goal_status`, `askwindow_id`, `askwindow_status`, `want_horizon`, `want_waiting`).
- Added five invariants to `IntegrityChecks.all`: `Project is not a Note`, `Goal has horizon and valid status`, `Goal is never a Want`, `no ADVANCES cycles`, and `AskWindow has valid status and is not a Note`.
- Bumped `Contract.SCHEMA_VERSION` to `4` and added `F_PARA_SHAPES` (`"para_shapes"`) and `F_GTD_WAITING` (`"gtd_waiting"`) since skill `16`.

### 1.2 Skill filing rules, Project/Resource shapes, GTD Waiting For, Eisenhower, and WOOP
Done (`SkillParts.kt`, `SkillText.kt`).
- Fixed `GRAPH_PARA` so `:Project` carries `open_ended` and connects via `SERVES` to `:Area` (never `:Note` and never `IN`), fixed `GRAPH_WANT` (`fit` contexts), and aligned `FILING` and `SHAPE_FILE_TASK`.
- Added Gemini-only write shapes `shape.fileProject`, `shape.fileResource`, and `shape.waitFor` (GTD Waiting For: `status = 'waiting'`, `waiting_on`, `wake_at`, optional `INVOLVES {role: 'waiting_on'}`), plus `query.waiting`.
- Updated `CHARTER_KINDS` and `CHARTER_CLEANSE` for GTD Waiting For/Someday-Maybe/Contexts (`@desk`, `@home`, `@calls`, `@anywhere`), Eisenhower importance × urgency Q1–Q4, and WOOP `Obstacle` + `Protocol` if-then planning.
- Bumped `SkillText.SKILL_VERSION` to `"16"`.

### 1.3 Live schema docs and lab model alignment
Done (`docs/v3/06-para-schema.md`, `docs/v3/lab/model.py`, `Catalogue.kt`, `WorkingSet.kt`).
- Updated the live schema documentation and Python lab `model.py` DDL, labels, properties (`Goal`, `AskWindow`, `ADVANCES`, `open_ended`, `horizon`, `fit`, `migration_count`, `heavy`), constraints, and checks.
- Extended `Catalogue.kt` (`fit`, `openEnded`) and `WorkingSet.kt` (`WorkingSet.WaitingFor`, `waiting_for` read + prompt rendering, `Hurdle.ways`, and `Deadline.fit`/`horizon`).

## Step 2: Shared methodology core

### 2.1 Unified Decide stack (`Decide.kt`)
Done (`Decide.kt`, `Memory.kt`).
- Added pure `commonMain` `Decide.build(...)` (`Decide.VISIBLE = 3`) unifying `Needs you`, `Keeps coming back`, `Review`, `Suggestion`, and `Waiting for a good moment` into a single prioritized, deduplicated clarify stack exposed via `Memory.decideCards()`.

### 2.2 GTD Waiting For, Contexts (`fit`), Eisenhower quadrants, Day Close, and Guided Weekly Review
Done (`Methodology.kt`, `ParaOutline.kt`, `Memory.kt`).
- Added `Eisenhower.of` / `badge` (Q1 Do now, Q2 Important), `GtdContext` filter enum (`ALL`, `DESK`, `HOME`, `CALLS`, `ANYWHERE`), `DayClose.build`, and `WeeklyReviewPack.steps` (5-step GTD/CCAR Capture, Clarify, Organise, Reflect, Engage).
- Exposed `Memory.dayClose()`, `Memory.weeklyReviewSteps()`, and `ParaOutline.WAITING` in `ParaOutline.extras(...)`.

## Step 3: Android app clutter removal and methodology screens

### 3.1 Clean Today housekeeping and move Planning & Brief settings into Settings
Done (TodayScreen.kt, PlanScreen.kt, `SettingControls.kt`, `JarvisScreen.kt`, `GeminiAppScreen.kt`, `MemoryPageScreen.kt`, `RoutineScreen.kt`).
- Removed `"Unsorted"`, `"Journal"`, `"Changes on this phone"`, `"Briefs"`, and `"What it knows"` from TodayScreen.kt; moved the phone copy snapshot viewer to `SettingsScreen.kt` (`AdvancedScreen`).
- Moved `"Planning"` controls (`load-cap-weekday`, `load-cap-weekend`, `suggest-rules`, `review-rituals`) out of PlanScreen.kt and moved `brief-cooldown-*` into `"When Jarvis speaks up"` (`JarvisScreen.kt` / `SettingControls.kt`).
- Renamed `"Setup"` to `"Connection"` / `"Connection (Neo4j Aura)"` and `"Wake from a Home routine"` to `"Google Home wake"`.

### 3.2 Today Now | Ahead segments, unified Decide stack, Day close, Guided Weekly Review, and Waiting for
Done (TodayScreen.kt, PlanScreen.kt, `ParaScreen.kt`).
- Extracted `AheadContent` in PlanScreen.kt (filtering out stuck suggestions) and added the `"Now"` | `"Ahead"` `PrefChoice` switcher on TodayScreen.kt.
- Rendered unified `"Decide"`, Guided Weekly Review 5-step modal dialog, `"Day close"` wrap block, `"Next actions"` with `GtdContext` filter chips and Eisenhower Q1/Q2 badges, `"Waiting for"` list, and WOOP `"If-then:"` lines under `"In the way"`. Added `ParaOutline.WAITING` rendering to `ParaScreen.kt`.

### 3.3 Remove irrelevant peer-relay UI (`ContactsScreen`, `People` tab, `JarvisIdentityBlock`, `RelayPollWorker`), fix screen names and BottomBar parent highlight, and add Waiting For to Structure
Done (`ContactsScreen.kt` deleted, `ChatScreen.kt`, `SettingsScreen.kt`, `AccountsScreen.kt`, `MainActivity.kt`).
- Removed `ContactsScreen.kt`, `PeoplePane`/`TAB_PEOPLE` in `ChatScreen.kt`, `PeopleScreen` in `SettingsScreen.kt` (top-level row renamed to `"Languages"`), `JarvisIdentityBlock` in `AccountsScreen.kt`, and `RelayPollWorker.schedule(this)` plus `"people"`/`"contacts"` routes in `MainActivity.kt` (shared `jarvis.contacts`/`jarvis.relay` left intact for iOS).
- Fixed `BottomBar` parent highlight mapping in `MainActivity.kt` (`"today"`, `"mind"`, `"plan"` highlight Today).

## Step 4: Verification and handover

### 4.1 Update Help words, golden hashes, generated `gemini-skill.md`, and handover pages
Done (`HelpGuide.kt`, `docs/v3/gemini-skill.md`, `PromptGoldenTest.kt`, `MethodologyTest.kt`, guard tests, and `docs/handover/`).
- Updated `HelpGuide.WORDS` and scenarios for Connection, Google Home wake, Now | Ahead, Decide, Day close, Next actions, Eisenhower, Waiting for, and Weekly review.
- Regenerated `docs/v3/gemini-skill.md` at skill `16`, updated golden hashes in `PromptGoldenTest.kt` and guard tests, and added `MethodologyTest.kt` covering the new schema checks and pure methodology logic.

### 4.2 Make Groq optional on onboarding and accept `AQ.` Gemini key prefix
Done (`Provider.kt`, `ProviderLinks.kt`, `MemorySettings.kt`, `MainActivity.kt`, `ModelsScreen.kt`, `SetupScreen.kt`, `ModelChoiceTest.kt`, `GeminiLinksTest.kt`).
- Changed `Provider.GROQ` to `optional = true` so a single working Gemini key unlocks Jarvis without requiring Groq, while keeping Groq available under Settings -> Accounts & free tiers.
- Updated `KeyScreen` (`MainActivity.kt`), `SetupScreen.kt`, `MemorySettings.missingKeys()` doc, `ModelChoiceTest`, and `GeminiLinksTest`.
- Added `ProviderLinks.keyStartHint(p)` and updated `ProviderLinks.looksRight(Provider.GEMINI, ...)` to accept both `AIza` and `AQ.` Gemini key prefixes cleanly without triggering a false warning.

## Step 5: Streamlined setup, compact screens, and 5-tab bar

### 5.1 One-screen key & Neo4j setup, Aura database fallback, and auto-refresh on connect
Done (`KeyUi.kt`, `MainActivity.kt`, `SetupScreen.kt`, `MemoryScreen.kt`, `Memory.kt`).
- Replaced the multi-step `KeyPlaybook` gate with a single immediate paste-and-save card (`Get free Gemini key`, API key input, `Save`) with the `Playbook` instructions collapsed behind `How to get a key ▾`.
- Collapsed `AuraGuide` in `MemoryScreen.kt` (`startOpen = false`) so the Aura/password inputs sit at the top of `Memory login`, exposed `Use database password instead` (`ButtonKind.Open`) on Step 1 of `SetupStepId.SIGN_IN`, made `checkGraph` fall back to `neo4jUser` when default `"neo4j"` returns 404, and triggered background working-set + catalogue refresh right on connect/setup.

### 5.2 Compact Today, Structure, Chat, and 5-tab BottomBar
Done (TodayScreen.kt, `YourDay.kt`, `ParaScreen.kt`, `ChatScreen.kt`, `UiKit.kt`, `GeminiTabScreen.kt`, `JournalScreen.kt`, `HelpScreen.kt`, `MainActivity.kt`, and UI guard tests).
- Consolidated `BottomBar` from 8 slots to 5 (`Chat`, `Today`, `Wake`, `Structure`, `Settings`), moved `Gemini`, `Journal`, and `Help` to `ChatScreen`'s overflow menu and `QueueStrip` with `onBack` headers on those screens, and updated `BottomBarGuardTest`, `StructureScreenGuardTest`, `GeminiTabGuardTest`, `HelpGuideTest`, and `SettingsLayoutGuardTest`.
- Compacted `TodayScreen`'s top `Next look` header, single-lined `LivingDay.NO_ANCHORS`, capped `PrefRow` `chipNote` (`Needs first` / `In the way`) to 1 line with tap-to-expand, placed `ParaLink` and `Later` side-by-side, moved `Memory diagnostics` (`ContractCheck.line`) into a collapsed block at the bottom of `ParaScreen` so PARA buckets sit at the top, shortened `SetupStrip` with an inline `Hide` action, suppressed partial experimental-model warnings from `ChatScreen`, and added Markdown formatting (`###`, `**bold**`, `-`/`*` bullets) in `ChatItem`.

## Step 6: Conversation 1 drift closure (BuJo Migration, Future Log, and live graph cleanup)

### 6.1 Wire BuJo migration (`Decide.Kind.MIGRATE`) with Keep / Future Log / Drop actions
Done (`Decide.kt`, `Memory.kt`, TodayScreen.kt, `MethodologyTest.kt`).
- Added `Decide.Kind.MIGRATE` and `Decide.MigrationChoice` (`KEEP`, `FUTURE`, `DROP`) to `Decide.kt`, merging server `Basics.migrateCheck` and local `Neglect.neglected` counts in `Memory.decideCards()` (deduplicated against `Needs you` and `Keeps coming back`).
- Added `Memory.decideMigration(...)` to settle local neglect and queue Gemini `horizon = 'future'` / drop actions, wired compact action buttons onto TodayScreen.kt, and added unit coverage in `MethodologyTest.kt`.

### 6.2 Expose `:Want.horizon` in `Catalogue` and BuJo Future Log in `PlanScreen`
Done (`Catalogue.kt`, PlanScreen.kt, `MethodologyTest.kt`).
- Updated `Catalogue.QUERY` (`CASE WHEN n:Goal OR n:Want THEN n.horizon END AS horizon`, plus `n.target_date IS :: DATE NOT NULL` so undated Goals do not throw `Cannot construct date from: NO_VALUE`) so `:Want` nodes retain their BuJo horizon (`today | week | month | future`) in the phone copy.
- Added the `Future log (Someday / Maybe)` section to `AheadContent` in PlanScreen.kt showing non-dated items parked in `future` or `month` horizons.

### 6.3 Execute Conversation 1 Neo4j graph drift cleanup and verify `IntegrityChecks`
Done (live Neo4j `7bf5e5d4` verified via `IntegrityChecks.all`).
- Removed the duplicate `:Area {id: 'home'}` edge from both multi-home tomato soup nodes, archived `Learn the PARA methodology` (removing invalid `IN -> Area`), moved `kb body measurements` into `Home` and archived `Track clothing/shoe sizes`, created `Goal:Note` (`Find a suitable partner for marriage`, `1y`, linked via `ADVANCES` from active Project), archived 3 dormant `Explore ...` projects + their child `Obstacle`s (`future` horizon / paused), created `Resource`s (`PARA & GTD Productivity Frameworks` and `LLM Proxies, Free APIs & Secret Tools`), filed the split plan + audit `Note`s under `Review Jarvis schema`, and placed the luggage orphan task in `Home`.
- Post-cleanup live counts: `active_projects` `17 -> 12`, `archived_projects` `1 -> 6`, `resources` `0 -> 2`, `goals` `0 -> 1`, `proj_in_area` `1 -> 0`, `orphan_tasks` `1 -> 0`, `at most one home` `2 -> 0`, `containers only live in the Archive` `1 -> 0` (only 3 pre-existing task-under-task nodes remain on `'a home is a container'`).

## Step 7: Path A Break & Rebuild (Official PARA + GTD + BuJo + Minimal AI-Coach Edge)

Aligned with the advisor AI's Path A spec: strict official PARA (`Project`, `Area`, `Resource`, `Archive`, unified `:Note {kind}`), official GTD + BuJo execution (`Task`, `Appointment`, `Capture`), minimal Jarvis AI-Coach edge (`Routine`, `Obstacle`, `Person`, `State`, `Event`), runtime `:Talk` / `:Want` labels, and CQRS sync bus (`Basics`, `PhoneSync`, `PhoneChange`, `Contract`).

### 7.1 Execute Path A Neo4j data & constraint migration on `7bf5e5d4`
Done:
- Executed idempotent Cypher migration against Neo4j Aura `7bf5e5d4` via Aura Query v2:
  - Dropped all 29 `:Step` nodes and `HAS_STEP` edges, plus `step_id` constraint.
  - Migrated 34 pending `:Want` moves ordered by `due_at ASC` onto `:Want` properties (`next_nudge_at`, `window_end`, `nudge_action`, `nudge_reason`), converted 1 non-Want pending move and recent 14-day resolved moves into lightweight `:Event` records (`nudge_*`), deleted all 481 `:Move` nodes, and dropped `move_id` / `move_at`.
  - Collapsed `:Lesson` (1), `:Dynamic` (1), `:Protocol` (26), and `:Principle` (69, keeping `principle_kind`) onto `:Note {kind}`; folded `:Quote` (6 -> `kind: 'price'`) and 14 non-place `:Thing` items (`kind: 'note'`, `visibility`, `created_at`, `updated_at`, `FROM` provenance) under `Home` while deleting 10 place `:Thing` stubs; converted `:Goal` (1 -> `:Note`) and removed `ADVANCES`.
  - Dropped obsolete constraints/indexes (`goal_id`, `principle_id`, `protocol_id`, `thing_id`, `quote_id`, `lesson_id`, `dynamic_id`, `want_next_nudge`, `para_kind`), rebuilt `content_text` fulltext index, and created `note_kind` index.
- Post-migration live label counts on `7bf5e5d4`: `Event: 564`, `Note: 296`, `Want: 116`, `Task: 73`, `Obstacle: 56`, `Talk: 48`, `Capture: 36`, `PhoneChange: 23`, `Routine: 23`, `Project: 18`, `Person: 14`, `State: 7`, `Area: 7`, `Appointment: 2`, `Resource: 2`, `Contract: 1`, `Basics: 1`, `PhoneSync: 1`, `Archive: 1` (0 `:Move`, `:Step`, `:Goal`, `:Thing`, `:Quote`, `:Lesson`, `:Dynamic`, `:Principle`, `:Protocol`).

### 7.2 Drop `:Step` / `:Move` / `:Goal` / `:Thing` / `:Quote` and collapse Note subtypes into `:Note {kind}` across `shared/`, `SkillParts.kt`, and `06-para-schema.md`
Done:
- Updated `MemorySchema.kt` (`VERSION = 7`), `IntegrityChecks.kt`, `Contract.kt` (`SCHEMA_VERSION = 5`), `ContractCheck.kt`, and `Wake.kt` (`PlanCheck.QUERY`) to remove retired labels and query `:Want.next_nudge_at` / `window_end` / `Event {type STARTS WITH 'nudge_'}` and `:Note {kind}`.
- Updated `WorkingSet.kt`, `Horizon.kt`, `Catalogue.kt`, `ParaTree.kt`, `ParaOutline.kt`, `ParaHealth.kt`, and `EditLane.kt` (replacing `SHAPE_POSTPONE` / `SHAPE_PLAN_STEP` queued target IDs with `"want:${id}"` and checking `sent == TemplateSender.Sent.QUEUED`).
- Updated `SkillParts.kt` and `SkillText.kt` (`SKILL_VERSION = "17"`), removed `GRAPH_GOAL`, `SHAPE_GOAL`, `SHAPE_ADVANCE`, `SHAPE_APPLY_REORG_GOAL`, `CHARTER_GOALS`, `Q_GOALS`, kept `Lane.EDIT` within its character budget, and updated [docs/v3/06-para-schema.md](../v3/06-para-schema.md).

### 7.3 Update Android UI screens (`TodayScreen`, `ParaScreen`, `ConvertScreen`) and regenerate `docs/v3/gemini-skill.md`
Done:
- Removed `AreaGroup.GOALS` rendering from `app/src/main/java/com/kbhatiya999/jarvis/ParaScreen.kt` and `"For a goal"` display mapping from app/src/main/java/com/kbhatiya999/jarvis/TodayScreen.kt.
- Regenerated [docs/v3/gemini-skill.md](../v3/gemini-skill.md) at `SKILL_VERSION = "17"` via `GeminiSkillTest`.

### 7.4 Update unit/guard tests and verify full suite + `emulator-5554`
Done:
- Updated unit and guard tests across `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/` (`MethodologyTest.kt`, `SkillKitTest.kt`, `Skill13GuardTest.kt`, `ParaOutlineTest.kt`, `LoopRefreshTest.kt`, `GoalsTest.kt`, `GoalsLiveTest.kt`, `EditLaneTest.kt`, `TodayActionsTest.kt`, `TemplatesTest.kt`, `HandshakeTest.kt`, `CaptureFilingTest.kt`, `HandOverEverythingTest.kt`, `HorizonTest.kt`, `KindChecksTest.kt`, `McpTest.kt`, `NeglectTest.kt`, `PlanAheadGuardTest.kt`, `PlanVsTruthGuardTest.kt`, `PromptGoldenTest.kt`, `SkillPlanRecordTest.kt`, `TalkRecordTest.kt`, `TuningTest.kt`, `UrgencyTest.kt`).
- Verified `:freellm:testDebugUnitTest`, `:shared:testDebugUnitTest --rerun-tasks`, `:shared:compileKotlinIosArm64`, `assembleDebug`, `lintRelease`, and live `Structure` / `Today` smoke test on `emulator-5554`.

## Step 8: Now, Review, Pure Structure & Unified Voice

### 8.1 Prune dead Goal helpers and stale pre-Path-A copy across `shared/` and `app/`
Done:
- Removed Goal, GoalProgress, GoalDay, Ladder, GoalsTest, LadderTest, and GoalsLiveTest and detached remaining goal-ladder callers in `Reviews.kt`, `ReorgRequest.kt`, `ParaTree.kt`, `Rhythm.kt`, and `Memory.kt`.
- Pruned stale pre-Path-A terminology (`"as a Move"` in `Briefs.kt`, `"Goal"` / `"Season goal"` copy in `HelpGuide.kt` and `JarvisScreen.kt`, `"lessons"` in `JournalScreen.kt`, retired label display names in `ConvertScreen.kt`, and `"Contacts in the app"` in `Prompts.kt`).

### 8.2 Unify Voice (`Tools.kt` / `Prompts.kt`) and Text (`EditLane.kt` / `TimedReminders.kt`) actions
Done:
- Replaced split-brain voice reminder/note tools in `Tools.kt` with unified GTD/BuJo/Coach voice tools (`quick_capture`, `mark`, `remind`, `postpone`, `cancel_reminder`, `block_item`, `next_actions`, `waiting_for`, `future_log`, `day_ripple`, `readiness_check`) backed by `Memory.kt` (`quickCaptureAsync`, `blockItem`, `voiceMark`, `voiceRemind`, `voicePostpone`, `voiceCancelReminder`, `nextActionsText`, `voiceWaitingFor`, `voiceFutureLog`, `voiceReadiness`), keeping `TimedReminders.kt` purely for OS alarm delivery.
- Updated `Prompts.PERSONA` in `Prompts.kt` to calm executive-assistant framing, updated `EditLane.kt` / `Screens.kt` navigation targets (`now`, `review`, `para`, `chat`, `journal`, `settings`, keeping `today`/`plan` route aliases), and defaulted `save_journal` visibility to `"private"` without blocking to ask.

### 8.3 Replace Today & Plan with `NowScreen.kt` (3 blocks + `Blocked` prompt + Clear empty state) and `ReviewScreen.kt`
Done:
- Added pure daily action & anchor math in `NowPicker.kt` (`NowPicker.build`, `anchorStrip`, `pickActions`, `clearLine`) and `NowScreen.kt` with 3 blocks: (1) time & next-anchor strip + optional inline `DEPENDS_ON` prerequisite pill, (2) primary `"Do This Next"` card with `@context` filter, 1-line `Obstacle`/`Protocol` tip, `[Done]`, `[Later]`, `[Blocked]` (opening `"What's blocking it?"` dialog that creates an `Obstacle` + `BLOCKS` edge and advances immediately), up to 2 collapsed alternates, collapsed remaining routines pill, and calm `"Clear until ..."` empty state, plus (3) Rapid Capture bar.
- Added `ReviewScreen.kt` (`Review` tab) with 4 tabs (`Triage | Waiting | Agenda | Future`), replacing the deleted TodayScreen and PlanScreen and removing arbitrary point-load bars.

### 8.4 Declutter `ParaScreen.kt` (pure 4 PARA buckets), `ChatScreen.kt`, `BottomBar`, and Settings access
Done:
- Simplified `UiKit.kt` `BottomBar` to `Chat · Now · Wake · Review · Structure` and added `SettingsGearButton` across top bars.
- Simplified `ParaScreen.kt` to strictly the 4 PARA buckets (`Projects`, `Areas`, `Resources`, `Archive`) with plain `projectLine` rows (removing Health/Diagnostics/Queued/Waiting/Coming-up clutter), and simplified `ChatScreen.kt` to `Jarvis | Chats` (removing `TAB_ACTIVITY`, `SetupStrip`, `MemoryChip`, `JournalAskCard`).

### 8.5 Update guard/unit/handover docs and verify full suite + `emulator-5554`
Done (`NowPickerTest.kt`, `ParaTreeTest.kt`, `ParaOutlineTest.kt`, `ScreensTest.kt`, `ReviewsTest.kt`, `QuietJarvisTest.kt`, `VoiceJournalTest.kt`, `StructureScreenGuardTest.kt`, `BottomBarGuardTest.kt`, `ChatBarGuardTest.kt`, `GeminiTabGuardTest.kt`, `LivingDayGuardTest.kt`, `PlanAheadGuardTest.kt`, `HelpGuideTest.kt`, `BlockGuardTest.kt`, `HandOffOnlyInGeminiTabGuardTest.kt`, `QueueStripGuardTest.kt`, `ReorgRequestTest.kt`, `SettingsLayoutGuardTest.kt`).
