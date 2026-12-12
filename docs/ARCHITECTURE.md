# Jarvis Architecture (System Map & Boundaries)

**Last verified:** 2026-12-10 (`SCHEMA_VERSION = 6`, `SKILL_VERSION = "24"`, `MemorySchema.VERSION = 9`)  
**Historical specs & handover pages:** [docs/archive/2026-12-05/](archive/2026-12-05/)

Jarvis is a **zero-server**, offline-first personal assistant built on **Kotlin Multiplatform** (`shared/commonMain`) + **Android Jetpack Compose** (`app/`), backed directly by **Neo4j AuraDB** and **Gemini** (Gemini Live voice + Gemini Web skill).

---

## 1. The 4-Layer Domain & Sync Split

| Layer | Methodology | Core Primitives | Primary Owner |
| --- | --- | --- | --- |
| **1. Storage & Memory** | Official **PARA** | `Area`, `Project`, `Resource`, `Archive`, unified `Note` (`kind`) | **Gemini Skill + Neo4j** |
| **2. Execution & Review** | Official **GTD + BuJo** | `Capture` (Inbox), `Task` (`waiting_on`, `fit`, `horizon`, `migration_count`, `last_migrated_at`), `Appointment` | **Hybrid** (App acts/captures; Skill clarifies/files) |
| **3. AI Coach Edge** | Readiness & Hurdles | `Routine`, `Obstacle` (`BLOCKS`), `Resolution` (`RESOLVES`), `Note {kind: 'protocol'}` (`RESOLVES`), `Experience` (`SUPPORTS` -> `Conclusion`), `Person`, `State` (7 slots), `Event`, `AskWindow`, `Talk` | **Skill writes**; **App** computes pure day/readiness & `CheckInScore` math |
| **4. Sync Bus (CQRS)** | Offline-first Outbox | `Basics`, `PhoneChange`, `PhoneSync`, `Contract` | **App writes `PhoneChange`**; **Gemini settles & bumps `PhoneSync`** |

---

## 2. Read / Write Ownership Boundaries

1. **Android + `shared/` Core (Local Copy + Outbox):**
   - Reads Neo4j into a cached local snapshot (`WorkingSet` + `Catalogue`), overlaid with unsettled local mutations (`Overlay`, `WriteQueue`).
   - Writes **only**:
     - `Capture` nodes (voice/chat transcripts and quick inbox captures).
     - `PhoneChange` nodes (`done`, `skipped`, `partial`, `missed`, `later`, `ack_step`, `cancel_step`, `working_on_it`, `remind`, `follow_up`, `journal`, `note`, `withdraw`, `spoke`, `lapsed`, `reorg`, plus `status: 'applied'` Tier A audit entries).
     - **Tiered `inboxWall` (`TieredWall.kt`):** Three exact allowlisted statements for sub-second `Tier A` single-node scalar updates (`essential`, `win_start`, `win_end`, `prep_lead_min`, `due_at`, `next_nudge_at`, `horizon`, `fit` in `desk|home|calls|anywhere`, `status` in `done|active|waiting`) on existing `:Want` nodes, singleton `State {slot: 'day_mode'}` (`DayMode`), and `:Area.reviewed_at` (`mark_area_reviewed`), atomically logging `:PhoneChange {status: 'applied'}` and bumping `PhoneSync.version` (`WalledGraph` continues to refuse all arbitrary writes and routes multi-node reasoning through `Tier B` Gemini Web).
     - `Talk` logs and `Event {type: 'journal'}` entries (`visibility = 'private'` by default).
   - Computes **pure client-side logic** without inventing graph structure (`NowPicker`, `LivingDay`, `ReadyChecks`, `Decide`, `ParaHealth`, `SpeakPolicy`).
   - **Never** structurally edits PARA hierarchy (`Project`/`Area`/`Resource`/`Archive` creation, moves, or archiving). `Structure` allows only 1-tap Tier A `Area.reviewed_at` stamping (`mark_area_reviewed`) and remains structurally view-only on mobile.
   - `TimedReminders` handles OS alarm scheduling only for synced `:Want.next_nudge_at` reminders (no separate client reminder database).

2. **Gemini Web Modular Skills (`jarvis` Core Kernel `v24`, ~34k chars + `jarvis-coach` `v2` + `jarvis-audit` `v1` + `jarvis-ledger` `v2` + `jarvis-usage` `v5`):**
   - Clarifies `Capture` inbox items into PARA / GTD / BuJo nodes via strict Cypher templates (`SkillParts.kt`), including `UNWIND` batch shapes (`shape.batchSaid`, `shape.batchTasks`, `shape.batchNotes`, `shape.settleCaptures`) across up to 50 `Capture`s / 100 `PhoneChange`s per turn, and allocates monotonic `<KIND>-<num>` execution codes via `:Counter {id: 'codes'}`.
   - Settles `PhoneChange` rows (`applied` / `rejected` / `needs-asking`, including `set_horizon`, `set_fit`, `wait_for`, `add_task`, and extended `move_date`) and bumps `PhoneSync.version` so the phone refreshes cleanly.
   - Records `transition` and `nudge_planned` `:Event` history on state/time/step mutations (`was IS NULL` filters out rollback snapshots in timeline reads).
   - Rebuilds the `Basics` summary payload (`anchors` preserving `Person {id: 'me'}.anchors`, `migrate_check`, deadlines, overdue/top items).
   - Writes `Contract`, `AskWindow`, `Project` containers, `Obstacle` / `Protocol` / `Lesson` / `Dynamic` derivations, and `Event {type: 'observation'}` mood readings.

---

## 3. Navigation Map (Android UI)

```
BottomBar:  Chat  ·  Now  ·  [Wake]  ·  Review  ·  Structure
TopBar:     [Action controls]  +  [Settings Gear ⚙]
```

| Surface | Route (`Screens.kt`) | Purpose & Scope |
| --- | --- | --- |
| **Chat** | `chat` (`ChatScreen.kt`) | Two tabs only: `Jarvis` (active conversation + quick capture) and `Chats` (thread history). No telemetry banners or activity feeds. |
| **Now** | `now` (`NowScreen.kt`) | Official GTD **Engage** in **3 blocks**: (1) **Hard Landscape (Calendar)** (anchors, free window, fixed `Appointment`s & hard cutoffs, `AskWindow` chip, post-wake `DayMode` selector, `Calendar` entry to nested `day-plan`), (2) **Next Actions** (`@context` chips + 1-tap `@desk`/`@home`/`@calls`/`@anywhere` Tier A assignment on untagged actions, 1-line hurdle tip, `Done`/`Later`/`Blocked`, collapsed **Checklists**, **Waiting For**, & **Overdue nudges**), (3) Rapid Capture bar. |
| **Day plan** *(nested)* | `day-plan` (`DayPlanScreen.kt`) | Nested daily planning surface (no 5th bottom tab): editable daily anchors (`Person.anchors`), resolved approximate bands (`Morning`/`Afternoon`/`Evening`) & live `LivingDay` free windows, grouped band focus items with inline WOOP hurdles & plain warnings, `week`/Project candidates (`+ Morning`/`+ Afternoon`/`+ Evening`), `"Talk it through"` voice session, and 1-tap `handOffPlan` (`"Plan in Gemini"`). |
| **Item** *(nested)* | `item` (`ItemDetailScreen.kt`) | Nested GTD item inspector (reached by row taps from `Now`, `Day plan`, `Review`, `Structure`, or voice `show_screen` / `TASK-N`): displays `<KIND>-<num>` badge, parent home, due/target/appointment bounds, hurdles, merged Neo4j `:Event` + local pending `ItemHistory` timeline, Project `outcome` / child Next Actions / `+ Add Next Action`, and everyday GTD edits (`Horizon`, `Band`, `@fit`, `Deadline`, `Nudge`, `Wait for`, `Pause`/`Resume`, `Done`), keeping rare PARA surgery (`Move home`, `Convert`, `Archive`) in Gemini. |
| **Wake** | Voice Live button | Starts/stops a Gemini Live voice session with unified memory tools (`Tools.kt`). |
| **Review** | `review` (`ReviewScreen.kt`) | Dedicated **4-tab** GTD review + **3-Stage GTD Weekly Review** (`1. Get Clear`, `2. Get Current`, `3. Get Creative` via `WeeklyReviewStages` & `AreaHealth`, 1-tap `handOffPlan("week")` `"Weekly Review in Gemini"`, `Run Graph Audit`): `Triage` (`Decide` stack + Horizon 2 Areas) \| `Waiting` (`waiting_on`) \| `Calendar` (`agenda` route) \| `Someday` (`future` route with `+ Active` / `→ Week`). |
| **Structure** | `para` (`ParaScreen.kt`) | View-only PARA tree (`Projects`, `Areas`, `Resources`, `Archive`) + **Horizon 2 · Areas of Focus** factual summary (`AreaHealth`: `Standard`, Active Projects, Checklists, Next Actions, Stalled Projects, 14d Checklist misses, Last reviewed, plus 1-tap Tier A `Mark reviewed`). |
| **Settings** | `settings` (`SettingsScreen.kt`) | Reached via top-bar `⚙` on any tab. Organized into single-job screens across `Gemini` (`Sync` `gemini`, `Connector` `gemini-connector`, `Skill` `gemini-skill`, `Automation` `gemini-automation`, `Memory` `memory`), `Coaching` (`Voice` `talking`, `Proactive` `jarvis`, `Limits` `coaching-limits`), `Accounts` (`Google accounts` `google-account`, `API keys` `accounts`, `Models` `models`, `Usage` `calls`), and `Phone` (`Permissions` `permissions`, `Privacy` `privacy`, `Languages` `languages`, `Appearance` `appearance`, `Diagnostics` `advanced`, `Help` `help`), plus `Journal` (`journal`). |

*(Legacy route aliases `"today" -> "now"` and `"plan" -> "review"` remain mapped in `Screens.kt` and `MainActivity.kt` for deep-link/voice resilience.)*

---

### Presenters (not wired to screens yet)

`:core-coach` holds one pure-Kotlin presenter per surface (`core/presenter/`): `World` (root router, sheets, fold and process-death snapshot), `Stage`, `Broadsheet` (Today | Talk), `Landscape` (PARA: areas, projects, resources, archive, mark reviewed), `Pensieve` (review and triage: triage, waiting, calendar, someday, three-stage weekly review), `Journal` (a full page reached from the Atlas), `ItemSheet`, `QueueSheet`, `PersonaSheet`, `Atlas`, `Settings` (7 groups: Gemini and Memory, Coaching and Voice, Models and Keys, Permissions and Phone, Look and Language, Privacy and Data, Help and Advanced; the Advanced fold holds Usage, Logs, Phone copy snapshot, Run setup again, Custom model entry). Each exposes `StateFlow<XState>` and `onIntent(XIntent)`, and reaches the app only through `CoachReads` (reads) and `CoachActions` (blockItem, `handOverBacklog` for the queue sheet only, selectPersona). `MemoryCoachReads` / `MemoryCoachActions` in `:shared` back them with existing `Memory` calls. Setup is one registry in `core/setup/` (`SetupRegistry`, `SetupEngine`; see handover 78): its re-auth signals reach the queue pill (`QueueView.View.authIssues`, urgent) and the Settings badges (`CoachReads.settingsBadges()`). The `QueueSheet` keeps Process / Drop / Undo and a link to Gemini and Memory; the actual hand-over to Gemini stays in the Gemini tab (`HandOffOnlyInGeminiTabGuardTest`), to be wired that way in `76/4.1`. The persona stage is `StageKit` (pure rules from a `CoachStageEvent` to a motion and sound cue, in `:core-coach`), `StageLevels` (mic and voice level from audio the app owns) and `StageScreen` (no buttons: gestures and TalkBack actions); see handover 76/6.x. The shell is `UiShellContract` (`76/4.1`): pure functions in `:core-coach` that turn a `ShellState` and the window width into a `ShellLayout` (one pane under 600 dp, two from 600 dp; a sheet goes over the page when narrow and beside it when wide) and `ShellIntent`s into the next state. `MainActivity` is the only place that reads it: it draws the bottom row on a narrow window, the `NavRail` on a wide one, the `QueuePill` above the page, and the `QueueSheet` only when the pill opened it. `MainActivity` handles `screenSize`, `smallestScreenSize`, `screenLayout` and `orientation` itself, so unfolding keeps the page. `SpatialShellGuardTest` fails if another screen compares `vm.screen`. The current screens still call `Memory` directly until the shell step (`76/4.1`) binds to the presenters.

## 4. Platform Rules

- **Android (`app/`)** is the active client.
- **Shared (`shared/commonMain`)** stays pure Kotlin Multiplatform (`:shared:compileKotlinIosArm64` must keep passing; no Android APIs inside `commonMain`).
- **Core modules (`core-*`, plan 76)** are extracted from `shared/` one at a time as pure KMP modules with the same package names. `:core-persona` (persona plugin contract + `ThemeSpec`) is the first; `:shared` depends on it with `api` and exports it from the iOS framework, so `:shared` stays the one umbrella the apps link. A core module depends on no other project module and has no Compose or Android API.
- **iOS (`ios/`)** is on hold until Android stabilization is complete.
