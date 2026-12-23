# Jarvis Data & Sync Contract (`SCHEMA_VERSION = 7`)

**Code-Guarded By:** `SchemaDocGuardTest.kt`, `ContractTest.kt`, `IntegrityChecks.kt`  
**Source Definitions:** `MemorySchema.kt`, `Contract.kt`, `Basics.kt`, `SkillParts.kt`, `ParaHealth.kt`

---

## 1. Active Neo4j Node Labels

### PARA Storage & Notes (`MemorySchema.labels`)
- **`Area`** `{id, slug, title, standard, charter, quiet_ok, default_visibility, reviewed_at, updated_at, audit_mark, audit_reason, audit_at}` — ongoing responsibility with a standard (`PART_OF` Area nesting max 2 levels; `quiet_ok` boolean when the user says quiet is fine).
- **`Project`** (also `:Want`) `{id, title, outcome, status, due_at, due_kind, open_ended, lead_days, criticality, progress, horizon}` — finite effort with an outcome and finish line. Linked via `SERVES` -> `Area`. **Never `:Note`, never `IN` an `Area`.**
- **`Resource`** `{id, title, topic, status, last_used_at, audit_mark, audit_reason, audit_at}` — top-level interest/reference container with no standard. **Never `:Note`, no `IN` edge.**
- **`Archive`** `{id: 'archive', title: 'Archive'}` — singleton holding retired/completed/on-hold items (`IN {at, from}`).
- **`Note`** `{id, title, body, visibility, created_at, updated_at, kind, principle_kind, audit_mark, audit_reason, audit_at}` — single unified note label. Optional `kind`: `'note' | 'principle' | 'protocol' | 'lesson' | 'dynamic' | 'price' | 'checklist'` (principles carry `principle_kind`: `'value' | 'boundary' | 'preference'`; checklists store lines `"- [ ] item"` / `"- [x] item"` in `body`). Optional additive audit markers (`audit_mark`: `'review' | 'revise' | 'collapse' | 'expand' | 'rehome' | 'drop'`, `audit_reason`, `audit_at`) apply cleanly across `:Want`, `:Note`, `:Area`, and `:Resource` without changing `SCHEMA_VERSION`.

### Execution & Jarvis Coach Edge (`MemorySchema.labels`)
- **`Task`** (also `:Want:Note`) — single actionable next step (`fit`, `repeat` on must-confirm day actions with `due_at` as next occurrence, `waiting_on`, `waiting_since`, `wake_at`, `horizon`, `migration_count`, `last_migrated_at`).
- **`Routine`** (also `:Want:Note`) — legacy recurring essential (`essential`, `time_anchor`, `win_start`, `win_end`, `prep_lead_min`, `days [1..7]`, `rrule`, `next_due_at`, `target_per_period`, `period`, `days_allowed`, `every_days`, `every_from`, `on_miss`, `pause_until`, `ends_on`). Schema 7 stops creating new `:Routine` nodes; existing ones stay and keep working until the new app installs.
- **`Appointment`** (also `:Want:Note`) — time-anchored fixed event (`starts_at` as first occurrence, `ends_at`, `prep_lead_min`, optional `repeat`, optional bill fields `is_bill`, `amount`, `amount_overrides` JSON map `{"YYYY-MM-DD": amount}`).
- **`Obstacle`** (also `:Note`) — recurring blocker or friction (`BLOCKS` -> `:Want`; solved by `Note {kind: 'protocol'}` or `:Resolution` `RESOLVES` `Obstacle`).
- **`Experience`** `{id, kind, title, at, feeling, intensity, store, price, unit_price, context, visibility, created_at, updated_at, by}` — Schema v6 passive observation (`kind`: `'health_dip' | 'purchase_obs' | 'life_event'`; linked via `SUPPORTS` -> `:Conclusion` and `FROM` -> `:Event`).
- **`Conclusion`** `{id, title, body, confidence, visibility, created_at, updated_at, by}` — Schema v6 synthesized pattern backed by `(:Experience)-[:SUPPORTS]->(:Conclusion)`.
- **`Resolution`** `{id, title, status, tried_at, outcome_note, visibility, created_at, updated_at, by}` — Schema v6 stateful WOOP experiment (`status`: `'trying' | 'worked' | 'failed' | 'superseded'`; linked via `RESOLVES` -> `:Obstacle`).
- **`Person`** `{id, title, visibility, anchors}` — world entity (`id: 'me'` is the user profile singleton; `anchors` holds durable JSON of daily `Basics.Anchor` constraints synced with `Basics.payload.anchors`).
- **`Event`** `{id, at, type, action, origin, reason, title, key, visibility, sorted_at, mood, source, count}` — immutable log (`key = '<want>|<YYYY-MM-DD>'` for daily results; `said` written only as `FROM` provenance of a filed item/note; no `nudge_*` telemetry in schema 7).
- **`State`** `{id, slot, value, expires_at}` — **exactly 7 singletons** (`activity`, `location`, `energy`, `day_mode`, `window`, `focus`, `company`). Any non-null `value` must have `expires_at`.

### Mixin Label `:Want`
Carried by `Project`, `Task`, `Routine`, `Appointment`. Shared fields:
`code` (`PROJECT-N` / `TASK-N` / `ROUTINE-N` / `APPOINTMENT-N`), `alt_codes` (prior codes preserved across conversions), `status`, `criticality` (`0..3`), `due_at`, `due_kind`, `lead_days`, `repeat` (`daily|weekdays|weekly|monthly` in `HardRules.REPEAT_VALUES` / skill text; T27 adds `yearly` and `every:<N>:<days|weeks|months>` in `CalendarSchedule` and `TieredWall`, only on `Appointment` and must-confirm day `Task`), `count_from_done` (optional boolean on `Appointment` / repeating `Task`, default `false`: counts the next occurrence forward from `done_at`), `next_nudge_at`, `window_end`, `nudge_action`, `nudge_reason`, `waiting_on`, `waiting_since`, `wake_at`, `parked_until`, `fit` (`desk|home|calls|errands|anywhere`), `horizon` (`today|week|month|future`), `time_anchor` (`'morning' | 'afternoon' | 'evening' | 'night'`), `migration_count`, `last_migrated_at`, `repeat_every_min`, `repeat_left`, `heavy`, `declined_reason`, `declined_at`, `done_at`, `updated_at`, `audit_mark`, `audit_reason`, `audit_at`.

### Runtime & Sync Bus Labels (`MemorySchema.upgrades`)
- **`Basics`** `{id: 'basics', as_of, by, scope, payload, visibility}` — compacted JSON snapshot (`max 8000` chars).
- **`Talk`** `{id, started_at, ended_at, source, summary, lines, request, visibility, by}` — conversation transcript (`(Talk)-[:ABOUT]->(item)`).
- **`Capture`** `{id, transcript, started_at, ended_at, where, notes, proposals, status, asking, settled_at, by, visibility}` — unclarified phone inbox item (`status = 'review'` holds a talk exclusively for on-phone proposal review, `140/1.1`; Gemini reads only `'new'` and `'needs-asking'`).
- **`Remark`** `{id, said_at, words, items_mentioned, visibility, source_talk, forgotten, is_chatter, superseded_by, supersedes, by}` — replaceable database copy of the append-only phone talk log (`remarks.jsonl`, T62). `visibility` defaults to `'private'` (or `'vault'`); secret-shaped lines are withheld as `'[secret withheld]'`; when unsure `is_chatter` is `false`. `superseded_by` / `supersedes` link newer statements to replaced ones (T61). Nothing is deleted or pruned automatically until after T66.
- **`PhoneChange`** `{id, status, by: 'phone', kind, target, target_title, target_kind, values, why, source, capture, at, visibility, note, settled_at, settled_by}` — phone outbox mutation (`raised` stays local on the phone for 14 days and is never sent; `spoke` is no longer queued). Apply scripts never delete settled `:PhoneChange` nodes; `WorkingSetReader.QUERY` matches `p.id IN $sent` for `applied`/`rejected`/`needs-asking` so the phone settles entries only with per-id evidence (`138/1.1`).
- **`PhoneSync`** `{id: 'phone', version, at, by, heartbeat_at}` — monotonic sync counter bumped by Gemini when applying a batch; `heartbeat_at` is the phone's daily keep-awake write and moves nothing else.
- **`AskWindow`** `{id, title, days, ranges, per_go, per_day, topic, status, visibility}` — proactive voice schedule constraints (`(AskWindow)-[:GOVERNS]->(want)`).
- **`Counter`** `{id: 'codes', project, task, routine, appointment}` — atomic monotonic `:Want` execution code counters (`PROJECT-`, `TASK-`, `ROUTINE-`, `APPOINTMENT-`).
- **`Contract`** `{id: 'contract', skill_version, schema_version, features, as_of, by}` — handshake node checked on phone sync (`EXPECTED_SKILL_VERSION = 27`, `SCHEMA_VERSION = 7`, including `audit_toolkit`, `schema_v6_redesign`, and `schema_v7`).

---

## 2. Allowed Relationships (`SkillParts.GRAPH_EDGES`)

`IN` (item -> **one** `Project`, `Area`, `Resource`, or `Archive`; none = Inbox) · `SERVES` (`Project` -> `Area`) · `PART_OF` (`Area` -> `Area`) · `BLOCKS` (`Obstacle` -> `:Want`) · `RESOLVES` (`Resolution` / `Note {kind: 'protocol'}` -> `Obstacle`) · `SUPPORTS` (`Experience` -> `Conclusion`) · `GUIDES` · `DEPENDS_ON` (`:Want` -> `:Want`) · `GOVERNS` (`Note {kind: 'principle'}` / `AskWindow` -> `:Want`) · `INVOLVES {role}` · `ABOUT` (`Event` / `Talk` -> node) · `FROM` (derived `Note` / `Experience` -> `Event`/`Capture`) · `SUPERSEDES`.

---

## 3. Contract Vocabularies (`Contract.kt`)

| Field | Exact Values |
| --- | --- |
| `Want.status` | `forming`, `active`, `waiting`, `done`, `dropped`, `declined`, `lapsed` |
| `Want.due_kind` | `hard`, `soft`, `none` |
| `Event.type` | `said`, `happened`, `transition`, `done`, `partial`, `missed`, `skipped`, `unsure`, `observation`, `decline`, `refiled`, `review` |
| `Note.kind` | `note`, `principle`, `protocol`, `lesson`, `dynamic`, `price`, `checklist` |
| `Want.repeat` | `daily`, `weekdays`, `weekly`, `monthly` (`HardRules.REPEAT_VALUES`); extended in `CalendarSchedule`/`TieredWall` (T27) with `yearly` and `every:<N>:<days|weeks|months>` (`Appointment` & must-confirm day `Task` only) |
| `CLOSING_RESULTS` | `done`, `skipped`, `missed` (`partial`/`unsure` leave routine slots open) |
| `MOVE_ACTIONS` | `remind`, `coach-toward`, `check-in`, `encourage`, `seek-context`, `rescue`, `connect-people`, `just-talk`, `hold` |
| `MOVE_ORIGINS` | `prompted`, `noticed` |
| `MOVE_OUTCOMES` | `pending`, `acted`, `snoozed`, `ignored`, `dismissed`, `unknown` |
| `Capture.status` | `new`, `filed`, `discarded`, `needs-asking`, `review` |
| `Capture.forgotten` | true: nothing was filed from it; kept and searchable, ranked after other talks |
| `PhoneChange.status` | `new`, `applied`, `rejected`, `needs-asking` |
| `PhoneChange.kind` | `done`, `skipped`, `partial`, `missed`, `ack_step`, `later`, `cancel_step`, `working_on_it`, `remind`, `raised`, `follow_up`, `journal`, `note`, `timed_reminder`, `withdraw`, `spoke`, `lapsed`, `reorg` |
| `Experience.kind` | `health_dip`, `purchase_obs`, `life_event` |
| `Resolution.status` | `trying`, `worked`, `failed`, `superseded` |

*(86/0.3 & 86/0.4: Nudge outcomes and raised talks live on the phone for 14 days and roll off locally; schema 7 writes no `nudge_*` or talk/raise telemetry Events (`raised` and `spoke` settle `PhoneChange` nodes without creating Events) and writes `said` Events only as `FROM` provenance of filed items/notes; legacy `spoke` and historical `nudge_*` nodes remain readable for compatibility.)*

---

## 4. `Basics.payload` JSON Contract (`Basics.kt`)

```json
{
  "essentials": ["<normal title>"],
  "hard_deadlines": [{"id": "...", "title": "...", "due": "...", "next_step": true}],
  "overdue": [{"id": "...", "title": "...", "due": "...", "next_step": false}],
  "top": [{"id": "...", "title": "...", "why": "..."}],
  "private": 0,
  "unsorted": 0,
  "anchors": [{"label": "Office", "at": "10:30", "kind": "wake|start|meal|fixed|sleep", "ready_by": "10:00", "days": [1,2,3,4,5]}],
  "migrate_check": [{"id": "...", "title": "...", "migration_count": 3, "last_migrated_at": "YYYY-MM-DD"}]
}
```
*(Private items are counted in `"private"`, never named; `vault` items are never included in `Basics`.)*

---

## 5. Hard Graph Invariants (`IntegrityChecks` & `ParaHealth`)

1. **Single `IN` Home:** A `Note` has at most one `IN` edge; containers (`Area`, `Project`, `Resource`) never have `IN` except `IN` -> `Archive`.
2. **Strict PARA Separation:** `Project` links via `SERVES Area` (`has outcome`, never `:Note`); active `Project` soft WIP cap = **8** (`ParaHealth.ACTIVE_PROJECT_CAP = 8`).
3. **Active Means Unarchived:** Archival deletes old `IN` and creates `-[:IN {at, from}]->(:Archive)`. Nothing active may live `IN` an archived container.
4. **Acyclic Dependencies & Provenance:** Zero `DEPENDS_ON` cycles; derived `Note`s / `Obstacle`s carry `-[:FROM]->(Event)` and never loosen visibility (`normal < private < vault`).
5. **No Secrets:** Never persist passwords, PINs, OTPs, or 12+ digit card/account numbers (record `Event {title: '[secret withheld]'}`).
6. **Retired Labels (Do Not Recreate):** `Move`, `Step`, `Goal`, `Thing`, `Quote`, `Lesson`, `Dynamic`, `Protocol`, `Principle`.

---

## 6. Phone Read & Direct Write Contract (`86/1.2`, `86/1.4`, `86/1.5`)

- **Reads:** `WorkingSetReader.QUERY` (`P90D` + active repeating appointments including `yearly` and `every:*`, cap `100`), `Horizon.QUERY` (`P120D` + active repeating appointments including `yearly` and `every:*`, cap `120`), and `Catalogue.QUERY` all fetch `repeat`, `lead_days`, `count_from_done`, `done_at`, `is_bill`, `amount`, and `amount_overrides` alongside `starts_at`, `ends_at`, `prep_lead_min`, and `due_at`; `Catalogue.QUERY` also fetches `quiet_ok` on `:Area`. Checklist `:Note {kind: 'checklist'}` bodies are fetched on demand via read-only `MemoryReader` (`livingFetchChecklistBodies`, excluding `vault` and archived notes) rather than stored in the phone copy.
- **Direct Appointment Writes (`TieredWall.kt`):**
  - `DIRECT_CREATE_APPOINTMENT_STATEMENT`: allocates next `APPOINTMENT-N` code from `:Counter {id: 'codes'}`, creates `:Appointment:Want:Note` with `id`, `title`, `starts_at`, optional `ends_at`, `repeat`, `prep_lead_min`, `lead_days`, `count_from_done`, `is_bill`, `amount`, `amount_overrides`, `status: 'active'`, `visibility` (defaults to `'private'` when `is_bill` is true), `created_at`, `updated_at`, `by: 'phone'`, logs `:PhoneChange {status: 'applied'}`, and bumps `PhoneSync.version`.
  - `DIRECT_MOVE_APPOINTMENT_STATEMENT`: updates `starts_at`, `ends_at`, `repeat`, `prep_lead_min`, `lead_days`, `count_from_done`, `is_bill`, `amount`, `amount_overrides`, `updated_at`, `by: 'phone'` on `:Appointment:Want` (applying to the whole series when repeating), logs `:PhoneChange`, and bumps `PhoneSync.version`.
  - `DIRECT_CANCEL_APPOINTMENT_STATEMENT`: sets `status = 'dropped'`, `updated_at`, `by: 'phone'` on `:Appointment:Want` (applying to the whole series when repeating), logs `:PhoneChange`, and bumps `PhoneSync.version`.
- **Direct Checklist Write (`TieredWall.kt`):**
  - `DIRECT_CHECKLIST_BODY_STATEMENT`: updates `body`, `updated_at`, `phone_applied_at`, and `by: 'phone'` on `:Note {id, kind: 'checklist'}` (non-legacy, unarchived), logs `:PhoneChange {status: 'applied'}`, and bumps `PhoneSync.version`.
  - All direct `TieredWall` writes queue in `WriteQueue` (`TieredWall.KIND`) when offline and project immediately onto the phone's cached copy.

## v2 optional fields (plan 87, 2026-12-14)

All optional; none is required at capture. No new label.

- `tickler_date` (`YYYY-MM-DD`) on a Task or capture: in no list until that local morning, then back in the In-Tray.
- `minutes` (int) and `energy` (`low`, `high`) on a Task; priority is the existing `criticality`.
- `focus` (bool) on a Project: the coach's at-most-8 guideline, never a cap.
- `:Note {kind: 'day_info', on_date}`: day-specific information; never an appointment or action, never overdue.
- `:Note {kind: 'horizon', level}`: H5 purpose (5), H4 vision (4), H3 goals (3); text in `body`.
- A `:Note` with `url` is a link. Support material is notes and links `IN` a Project, Area or Resource; no files.
- `clarified_at` (datetime) on a Note or Task the phone clarified: it is out of the inbox. `file_to` (`projects`, `areas`, `resources`, `archive`) marks reference waiting for Gemini to file.
