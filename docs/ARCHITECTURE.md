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
   - Reads Neo4j into a cached local snapshot (`WorkingSet` + `Catalogue`), overlaid with unsettled local mutations (`Overlay`, `WriteQueue`) and the 14-day phone log (`PhoneLog`).
   - Writes **only**:
     - `Capture` nodes (voice/chat transcripts and quick inbox captures).
     - `Remark` nodes (replaceable DB copy of the append-only phone talk log `remarks.jsonl` behind the `domain/RemarkLog` port, T62).
     - `PhoneChange` nodes (`done`, `skipped`, `partial`, `missed`, `later`, `ack_step`, `cancel_step`, `working_on_it`, `remind`, `follow_up`, `journal`, `note`, `withdraw`, `lapsed`, `reorg`, plus `status: 'applied'` Tier A audit entries; `raised` stays local on the phone for 14 days and `spoke` is no longer sent).
     - **Tiered `inboxWall` (`TieredWall.kt`):** Six exact allowlisted statements for sub-second `Tier A` writes behind the wall: single-node scalar updates (`essential`, `win_start`, `win_end`, `prep_lead_min`, `due_at`, `next_nudge_at`, `horizon`, `fit`, `status`) on existing `:Want` nodes, singleton `State {slot: 'day_mode'}` (`DayMode`), `:Area.reviewed_at` (`mark_area_reviewed`), and direct Appointment create (`:Appointment:Want:Note` with `APPOINTMENT-N` from `:Counter`), move (`starts_at`/`ends_at`/`repeat`/`prep_lead_min`), and cancel (`status = 'dropped'`), atomically logging `:PhoneChange {status: 'applied'}` and bumping `PhoneSync.version` (all queued via `WriteQueue` when offline; `WalledGraph` refuses all arbitrary writes).
     - `Talk` logs and `Event {type: 'journal'}` entries (`visibility = 'private'` by default).
   - Computes **pure client-side logic** without inventing graph structure (`NowPicker`, `LivingDay`, `ReadyChecks`, `Decide`, `ParaHealth`, `SpeakPolicy`).
   - **Never** structurally edits PARA hierarchy (`Project`/`Area`/`Resource`/`Archive` creation, moves, or archiving). `Structure` allows only 1-tap Tier A `Area.reviewed_at` stamping (`mark_area_reviewed`) and remains structurally view-only on mobile.
   - `TimedReminders` handles OS alarm scheduling only for synced `:Want.next_nudge_at` reminders (no separate client reminder database).

   - **Book of turns (`148/3.1`, ADR-053/055; repeating things are read from it too, `148/5.1`, ADR-056):** a phone-only file (`turn-book.json`) behind `domain/TurnBookPort` (`TurnBookStore`; `TurnBookBox` on Android is its only writer). It holds what a sentence put off or asked for, every "done" and "going to bed" (`148/4.1`); screens, reminder cards, the coach's context and the wake planner read it over the synced items. Nothing of it goes to Neo4j. Looking back (`148/8.2`, ADR-057) reads the reminders and deadlines through `domain/LookBack.kt`; a let-go thing is a book entry, never a write to those stores.

2. **Gemini Web Modular Skills (`jarvis` Core Kernel `v24`, ~34k chars + `jarvis-coach` `v2` + `jarvis-audit` `v1` + `jarvis-ledger` `v2` + `jarvis-usage` `v5`):**
   - Clarifies `Capture` inbox items into PARA / GTD / BuJo nodes via strict Cypher templates (`SkillParts.kt`), including `UNWIND` batch shapes (`shape.batchSaid`, `shape.batchTasks`, `shape.batchNotes`, `shape.settleCaptures`) across up to 50 `Capture`s / 100 `PhoneChange`s per turn, and allocates monotonic `<KIND>-<num>` execution codes via `:Counter {id: 'codes'}`.
   - Settles `PhoneChange` rows (`applied` / `rejected` / `needs-asking`, including `set_horizon`, `set_fit`, `wait_for`, `add_task`, and extended `move_date`) and bumps `PhoneSync.version` so the phone refreshes cleanly.
   - Records `transition` and `nudge_planned` `:Event` history on state/time/step mutations (`was IS NULL` filters out rollback snapshots in timeline reads).
   - Rebuilds the `Basics` summary payload (`anchors` preserving `Person {id: 'me'}.anchors`, `migrate_check`, deadlines, overdue/top items).
   - Writes `Contract`, `AskWindow`, `Project` containers, `Obstacle` / `Protocol` / `Lesson` / `Dynamic` derivations, and `Event {type: 'observation'}` mood readings.

---

## 3. Navigation Map (Android UI)

```text
Orb:        tap talk · double-tap search · hold capture · slide up: verbs, then places · down back · sideways along
Show all:   switch under the orb: the same places and the daily settings as one list (OrbPanel)
Second orb: quiet and listening
```

One shell, `app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt`; **Calendar** opens first, **Lists** holds the Explore list hub, and **Areas** holds the areas list. **Coach** (`Chat`), **Search**, **Weekly review**, **Journal**, **Day plan**, **Project**, **Item**, and **Hand-over** open as pages with Back navigation. Behind the **First piece** switch (`jarvis_first_piece`, off by default in **Advanced**), **Note** (`LivingRoute.Note`, `"note"`, breadcrumb `Today › Note`) opens the rule-written letter and **See all** page with zero model calls. Unfolded (`600 dp` and wider) shows Calendar on the left and Lists (or Areas with one tap, or the active page) on the right. Settings and setup are separate form pages reached from the living settings sheet. Old and voice route names (`now`, `today`, `plan` -> Calendar; `para` -> Areas; `review` -> Review; `chat` -> Coach; plus `lists`, `journal`, `day-plan`, `item`, `gemini`, `note`) are mapped by `Screens.kt`, `Tools.kt`, `JarvisViewModel.kt`, and `LivingShell.kt`. Planning with Gemini is allowed from the day plan and weekly review; every other hand-over is in the hand-over pane.

## 4. Platform Rules

- **Android (`app/`)** is the active client. Speech output goes through one seam, `Speaker` (`SystemVoice` for Android `TextToSpeech`, `MartinVoice` for the on-device voice converter, and `SpeakerAudio` wrapping `AndroidAudio` for `LiveSession`).
- **Shared (`shared/commonMain`)** stays pure Kotlin Multiplatform (`:shared:compileKotlinIosArm64` must keep passing; no Android APIs inside `commonMain`).
- **Core modules (`core-*`, plan 76)** are extracted from `shared/` one at a time as pure KMP modules with the same package names. `:core-persona` (persona plugin contract + `ThemeSpec`) is the first; `:shared` depends on it with `api` and exports it from the iOS framework, so `:shared` stays the one umbrella the apps link. A core module depends on no other project module and has no Compose or Android API.
- **iOS (`ios/`)** is on hold until Android stabilization is complete.

## Modules

`:app` (Android) and the iOS app use `:shared`, the umbrella: memory, tools and `Jarvis`. Behind it: `:core-coach` (pure engines),
`:adapter-neo4j` (Neo4j Query API, Aura MCP OAuth/transport, and `memory.neo4j` port adapters; `implementation`-only in `:shared` and not exported, `137/1.1`),
`:core-voice` (the Gemini Live session, `LiveSession`, which reaches the app only through `VoiceHost` and `VoiceTools`), `:core-memory`,
`:core-persona`, `:freellm`. The voice tool handlers stay in `:shared` with the memory they write to.

**Reminder card (`112/1.1`).** A window over other apps (`app/ReminderCard.kt`), shown with a reminder notice. What it can show is decided
in `core-persona` (`PersonaCombos`); it reads the stored persona assets and writes nothing to memory.

**Wave 1 boundaries (`113/1.1`–`115/1.1`).** `domain` is a module that depends on nothing and holds `NowPicker`. Every voice publishes to
one conversation feed in `core-coach`; screens only observe it. App-wide modes (Payment, Quiet) take capabilities away through one gate.

**Screen facade (`134/1.1`).** `shared/src/commonMain/.../core/app/` (`AppFacade` on `Jarvis.app`) exposes narrow per-screen-area interfaces
(`QueueFacade`, `JournalFacade`, `TodayFacade`, `ReviewFacade`, `ItemsFacade`, `TrayFacade`, `HandoverFacade`, `ShellFacade`, `SetupFacade`,
`DiagnosticsFacade`, `AppChoices`) implemented by thin adapters over `Memory` and `MemorySettings`, keeping `dev.freellm` out of `core.app`.
Converted screen families receive those interfaces instead of `Memory` or `MemorySettings`; `dev.freellm`-coupled key/setup screens,
`LivingPhoneData`, and Android background/service wiring remain on `Memory` pending a vendor-free keys/auth port.

**Turn log port (`T4`).** `domain/TurnLog` (`PhoneTurnLog` adapter in `:core-coach`, exposed on `Memory.turnLog` and `DiagnosticsFacade.turnLog`)
keeps one clearable NDJSON line per turn strictly on the phone (`turns.jsonl` + exported `turn_replay.jsonl`), with secret-shaped text withheld
and zero provider or Neo4j writes.

**Abilities list (`145/40.136`, V1, ADR-046).** The pure abilities evaluator lives in `:domain` (`domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/PhoneAbilities.kt`, zero dependencies, Android + iOS). The single Android facts adapter, model-download owner, spoken feedback helper, and listener-death alert live in `app/src/main/java/com/kbhatiya999/jarvis/PhoneAbilitiesAndroid.kt` (`PhoneAbilitiesController` + `rememberPhoneAbilities`). It does not live in the memory setup guide, a screen, or the setup-recipe registry. `ListeningWord`, `CoachHomePane`, `SettingCatalog` (`active-mode`), `TalkingScreen` (speech model row + trial card), `LockedVoiceTrialRunner`, and `ModeOrb` all read it.
