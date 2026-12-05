# Jarvis Architecture (System Map & Boundaries)

**Last verified:** 2026-12-05 (`SCHEMA_VERSION = 5`, `SKILL_VERSION = "18"`)  
**Historical specs & handover pages:** [docs/archive/2026-12-05/](archive/2026-12-05/)

Jarvis is a **zero-server**, offline-first personal assistant built on **Kotlin Multiplatform** (`shared/commonMain`) + **Android Jetpack Compose** (`app/`), backed directly by **Neo4j AuraDB** and **Gemini** (Gemini Live voice + Gemini Web skill).

---

## 1. The 4-Layer Domain & Sync Split

| Layer | Methodology | Core Primitives | Primary Owner |
| --- | --- | --- | --- |
| **1. Storage & Memory** | Official **PARA** | `Area`, `Project`, `Resource`, `Archive`, unified `Note` (`kind`) | **Gemini Skill + Neo4j** |
| **2. Execution & Review** | Official **GTD + BuJo** | `Capture` (Inbox), `Task` (`waiting_on`, `fit`, `horizon`, `migration_count`, `last_migrated_at`), `Appointment` | **Hybrid** (App acts/captures; Skill clarifies/files) |
| **3. AI Coach Edge** | Readiness & Hurdles | `Routine`, `Obstacle` (`BLOCKS`), `Note {kind: 'protocol'}` (`RESOLVES`), `Person`, `State` (7 slots), `Event`, `AskWindow`, `Talk` | **Skill writes**; **App** computes pure day/readiness math |
| **4. Sync Bus (CQRS)** | Offline-first Outbox | `Basics`, `PhoneChange`, `PhoneSync`, `Contract` | **App writes `PhoneChange`**; **Gemini settles & bumps `PhoneSync`** |

---

## 2. Read / Write Ownership Boundaries

1. **Android + `shared/` Core (Local Copy + Outbox):**
   - Reads Neo4j into a cached local snapshot (`WorkingSet` + `Catalogue`), overlaid with unsettled local mutations (`Overlay`, `WriteQueue`).
   - Writes **only**:
     - `Capture` nodes (voice/chat transcripts and quick inbox captures).
     - `PhoneChange` nodes (`done`, `skipped`, `partial`, `missed`, `later`, `ack_step`, `cancel_step`, `working_on_it`, `remind`, `follow_up`, `journal`, `note`, `withdraw`, `spoke`, `lapsed`, `reorg`).
     - `Talk` logs and `Event {type: 'journal'}` entries (`visibility = 'private'` by default).
   - Computes **pure client-side logic** without inventing graph structure (`NowPicker`, `LivingDay`, `ReadyChecks`, `Decide`, `ParaHealth`, `SpeakPolicy`).
   - **Never** directly edits PARA containers (`Area`, `Project`, `Resource`, `Archive`). `Structure` is strictly view-only on mobile.
   - `TimedReminders` handles OS alarm scheduling only for synced `:Want.next_nudge_at` reminders (no separate client reminder database).

2. **Gemini Web Skill (`SKILL_VERSION = "18"`):**
   - Clarifies `Capture` inbox items into PARA / GTD / BuJo nodes via strict Cypher templates (`SkillParts.kt`).
   - Settles `PhoneChange` rows (`applied` / `rejected` / `needs-asking`) and bumps `PhoneSync.version` so the phone refreshes cleanly.
   - Rebuilds the `Basics` summary payload (`anchors`, `migrate_check`, deadlines, overdue/top items).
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
| **Now** | `now` (`NowScreen.kt`) | GTD **Engage** + BuJo Daily Log in **3 blocks**: (1) Anchor & Readiness Strip, (2) 1 `"Do This Next"` card (`@context` chips, 1-line hurdle tip, `Done`/`Later`/`Blocked`, collapsed alternates & routines), (3) Rapid Capture bar. |
| **Wake** | Voice Live button | Starts/stops a Gemini Live voice session with unified memory tools (`Tools.kt`). |
| **Review** | `review` (`ReviewScreen.kt`) | Dedicated **4-tab** GTD + BuJo review: `Triage` (`Decide` stack) \| `Waiting` (`waiting_on`) \| `Agenda` (fixed events/horizon) \| `Future` (`Someday / Maybe`, non-dated). |
| **Structure** | `para` (`ParaScreen.kt`) | Strictly view-only **4 PARA buckets**: `Projects`, `Areas`, `Resources`, `Archive`. |
| **Settings** | `settings` (`SettingsScreen.kt`) | Reached via top-bar `⚙` on any tab. Organized into single-purpose screens across `Memory & Gemini` (`Sync & hand-off` `gemini`, `Gemini setup` `gemini-app`, `Gemini automation` `gemini-automation`, `Memory database` `memory`), `Voice & behavior` (`Voice & wake` `talking`, `Proactive & quiet hours` `jarvis` + `Coaching limits` `coaching-limits`), `Accounts & models` (`Accounts & API keys` `accounts`, `Models & usage` `models`), and `This phone & help` (`Permissions & device access` `permissions`, `Privacy & data` `privacy`, `Languages` `languages`, `Appearance` `appearance`, `Help & glossary` `help`, `Diagnostics` `advanced`), plus `Journal` (`journal`). |

*(Legacy route aliases `"today" -> "now"` and `"plan" -> "review"` remain mapped in `Screens.kt` and `MainActivity.kt` for deep-link/voice resilience.)*

---

## 4. Platform Rules

- **Android (`app/`)** is the active client.
- **Shared (`shared/commonMain`)** stays pure Kotlin Multiplatform (`:shared:compileKotlinIosArm64` must keep passing; no Android APIs inside `commonMain`).
- **iOS (`ios/`)** is on hold until Android stabilization is complete.
