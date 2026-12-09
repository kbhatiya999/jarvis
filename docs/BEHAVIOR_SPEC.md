# Jarvis Behavior Spec (`Now`, `Review`, & Voice)

**Sources:** `NowPicker.kt`, `LivingDay.kt`, `ReadyChecks.kt`, `Decide.kt`, `Methodology.kt`, `SpeakPolicy.kt`, `Tools.kt`, `Prompts.kt`

---

## 1. `Now` Screen (`NowPicker` + `LivingDay` + `NowScreen`)

`Now` shows only what fits the user's **current moment** across 3 fixed blocks:

### Block 1: Time & Anchor Strip (`LivingDay` + `NowPicker.anchorStrip`)
- **Backward anchor math:**
  - `wakeBy`: tomorrow's earliest `wake` anchor, or the `ready_by` of tomorrow's earliest `start` anchor (`+1440` min).
  - `sleepBy`: today's latest `sleep` anchor (if earlier than `wake` / noon, treated as past midnight `+1440` min), else `wakeBy - sleepHours * 60`.
  - Free slots: calculated around blocking anchors and fixed blocks (`MIN_FREE_MIN = 30`, `STEP_BLOCK_MIN = 30`). Flexible routine slots (`window > SLOT_BLOCK_MAX_MIN = 60`) do not consume free time.
- **Anchor display:** Shows `"Free <duration> until <nextAnchor> · Sleep <hh:mm>"`, `"Next <hh:mm> <nextAnchor>"`, or `"No fixed anchors set yet."` Includes a compact `Plan day` / `Revise day` (`ButtonKind.Open`) entry point to the nested `day-plan` screen.
- **Day Plan (`DayPlanScreen` at nested `"day-plan"` route):** Edits daily anchors locally (`Memory.savePhoneAnchors` -> `Person {id: 'me'}.anchors`), shows resolved `LivingDay` free windows & `Morning`/`Afternoon`/`Evening` approximate bands, renders full `Appointment` `starts_at–ends_at` ranges, separates explicit `Nudge:` timestamps from `Due ... (firm)` / `Target ...` focus picks, shows plain `Lookahead` warnings (no numeric point bars), adds `week` & Project candidates (with due/firmness) via `setHorizon`, starts `"Talk it through"` (`Prompts.DAY_PLAN_COACHING`), and offers 1-tap `handOffPlan("day")` (`"Plan in Gemini"`).
- **Inline Prerequisite Pill (0–1 item):** If an active `ReadyChecks.Source` (including a `:Routine` or `:Appointment` with `prep_lead_min > 0` inside its prep window) or `plan.nextNeed(nowMin)` exists before the next anchor, renders `"Before <title>: <first prereq/blocker>"` or `"Prep: <title>"` with one `[Done]` action (`Memory.ackReady`).
- **Expanded Routine Subtitle:** Collapsed routines pill and 3-block layout stay unchanged; when expanded, each routine row shows its window (`HH:MM–HH:MM` or `time_anchor`) alongside `Essential`.

### Block 2: `"Do This Next"` (`NowPicker.pickActions`)
- **Inputs & Filters:** Reads live `WorkingSet.deadlines`, excludes `horizon == "future"` and `hiddenIds` (items marked `Done`/`Later`/`Blocked` this session), and filters by selected `@context` chip (`All`, `@desk`, `@home`, `@calls`, `@anywhere`; `fit == null` or `"anywhere"` matches all contexts).
- **Deterministic Ranking Order:**
  1. `slipping(nowMs)` descending
  2. `urgency(nowMs) >= 3` descending
  3. `horizon == "today"` descending (explicit focus picks)
  4. remaining `urgency(nowMs)` descending
  5. `hard` deadline descending
  6. `criticality` descending
  7. `dueMs` ascending (`null` treated as `Long.MAX_VALUE`)
  8. `title.lowercase()` ascending
- **Visible Slice:** Returns up to **3** items:
  - **#1 (Primary Card):** Displayed with title, 1-line tip (`Hurdle: <obstacle> — <protocol>` if matched, else `dependLine`, else `Plain.dueRow`), unmasked due line (`Due <date> (firm)` / `Target <date>` whenever `dueMs != null`, never hidden behind a hurdle/dependency), optional `Nudge: <time>` hint, and `[Done]`, `[Later]`, `[Blocked]`.
  - **`[Blocked]` Behavior:** Opens a 1-line `"What's blocking it?"` dialog; submitting calls `Memory.blockItem(...)` (records `Obstacle` + `BLOCKS` edge in queue) and hides the item so `#2` swaps in immediately.
  - **#2–#3 (Alternates):** Collapsed behind `"N more fit right now"`.
  - **Routines:** Open routines today (`reported` not in `CLOSING_RESULTS`) collapsed behind `"N routines left today"`.
- **Empty State:** When no action fits right now, renders `"Clear until <nextAnchor>."` (or `"All clear for now."`). Never pulls Future Log or low-priority clutter into `Now`.

### Block 3: Rapid Capture
- Single capture input + `Talk` mic button queueing straight to `Capture` / `quickCaptureAsync`.

---

## 2. `Review` Screen (`ReviewScreen` + `Decide` + `Reviews`)

`Review` separates triage and reflection out of daily execution across **4 tabs** (no arbitrary point-load math):

1. **`Triage` (`Decide.build`):** Shows `Decide.VISIBLE = 3` cards at a time (`"N more"` expandable), ordered strictly by `Kind.priority`:
   - `0 — NEEDS_YOU` (queued/pending clarification or phone sync questions)
   - `1 — STUCK` (`Stuck.Card` items that keep slipping without completion)
   - `2 — MIGRATE` (`Basics.migrate_check` items with `migration_count >= 3`: Keep / Move to Future log / Drop)
   - `3 — REVIEW` (`Reviews.Due`: Daily, Weekly, or Monthly review prompts — no Season Goal)
   - `4 — SUGGESTION` (non-stuck `Suggest` rules)
   - `5 — KEPT` (`Digest` items waiting for a good moment)
2. **`Waiting`:** Active GTD Waiting For (`status == 'waiting'`, `waiting_on != 'paused'`), follow-up status, and `wake_at`.
3. **`Agenda`:** Upcoming `Appointment`s (`starts_at–ends_at`), `STEP`s (`Nudge:` with clock time), `Due (firm)` / `Target` deadlines with dates, routine `SLOT`s (`win_start–win_end`), plain `Lookahead` warnings (`OVERLOAD`, `CONFLICT`, `SQUEEZE`, `IDLE` without numeric point bars), and local Stalled Projects (`(nextActions ?: openTasks) == 0`, with due date/firmness when set).
4. **`Future`:** Non-dated `horizon in ["future", "month"]` items (BuJo Future Log / GTD Someday-Maybe) with 1-tap `+ Today` and `→ Week` actions (`Memory.setHorizon`).
5. **Anytime `"Plan week"` & `"Audit graph"`:** Top-level `"Plan week"` action combining `WeeklyReviewPack` steps, plain `Lookahead` warnings, local Stalled Projects, `"Start review"` queueing (`Memory.startPlanWeek`), and 1-tap `handOffPlan("week")` (`"Plan week in Gemini"`), alongside 1-tap `handOffPlan("audit")` (`"Audit graph"`). In `Triage`, items carrying `audit_mark` render calmly in `"Marked for audit (N)"` and `ItemDetailScreen` displays an `Audit:` chip/note.

---

## 3. Proactive Readiness & Gate Rules (`ReadyChecks` + `SpeakPolicy`)

- **Readiness lead:** Raised `DEFAULT_LEAD_MIN = 45` minutes before `deadlineMs` (`readyByMs ?: atMs`, configurable `15..120` min), or `prep_lead_min` minutes ahead when set on a `:Routine` / `:Appointment` (activating standalone prep nudges even without `DEPENDS_ON` or `:Obstacle` edges). Private items use neutral wording (`"Something private at <time>: is it ready?"`).
- **Deadline Sentinels:**
  - Before due (`!planned || squeezed`): warns at `7, 3, 1` days for `Project` and `3, 1` days for `Task`/`Routine`.
  - After due: waits `AFTER_DELAY_MS = 60` min before a single guilt-free renegotiation, up to `AFTER_DAYS = 3` days.
- **Voice Gate (`SpeakPolicy.decide`):** Enforces active `AskWindow` ranges/per-day caps, quiet hours, neglect backoff, and digest cooldowns before waking the user aloud. User-enabled `Origin.RHYTHM` beats (Morning/Evening) are exempt from `gapMs` cooldown, free-tier `quotaUntilMs` pause, and `budget.perDay` spend.
- **Morning Check-in (`Morning` + `MorningBrief` + `WakePlanner`):** Decoupled from overnight `FLOOR` rollover. Triggers once per day after actual delivery (`speak` start, notification `offerTalk`, or `routineOpening`) inside the approximate morning band (`Morning.START_HOUR = 6` to `Morning.END_HOUR = 12`), via unlock/interactive hooks (`ActiveModeService`, `AppWatcher`, `MainActivity.onResume`, and `WakeWorker` window alarms) with a `10:30` fallback notification if no unlock occurred. Surfaces open essentials + linked WOOP `hurdles`/`ways` (matched by `want_id` / title), offers 1–3 candidate picks on unplanned mornings, and falls back to deterministic offline text if unreachable or quota-limited. Notification tap opens nested `"day-plan"` (`Screens.DAY_PLAN`) while the `"Talk"` notification action launches Live Voice (`TalkActivity`).
- **Band-End & Evening Wrap (`BandEnd` + `DayClose`):**
  - `BandEnd` triggers at most once per `(day, band)` within `BandEnd.LEAD_MIN = 30` min of Morning/Afternoon end **only** when open essential routines or unclosed band focus picks remain (staying silent when closed), collapsing them into 1 gentle batch check-in (`WakeReason.BAND_END`, deterministic fallback on offline/429).
  - `WakeReason.EVENING` feeds `DayClose.build` (`routinesDone/Total`, `doneToday`, `openTodayPicks`, `slipped`, `dueFollowUps`) + `reviewWrapLine` into evening coaching (`DayClose.promptLine`) with guilt-free Tomorrow/Week/Future closure and deterministic `DayClose.fallbackText` when offline/quota-paused.

---

## 4. Unified Voice & Text (`Tools.kt` + `Prompts.kt` + `EditLane.kt`)

- **Persona (`Prompts.PERSONA`):** Calm executive assistant; never announces systems are up, never invents status filler.
- **Unified Memory Tools (`Tools.kt` when `memory.enabled`):**
  - **Read & Coach:** `next_actions` (optional `@context`), `planning_candidates` (`today|week|stalled|all`), `day_ripple` (local anchor what-if), `readiness_check`, `consult_mind` (`NON_BLOCKING`), `read_back` (`NON_BLOCKING`).
  - **Capture & Mutate:** `quick_capture` (explicitly covers mid-conversation notes and questions saved for Gemini such as *"make a note"* / *"save this for Gemini"*; `Prompts` & `Jarvis.systemPrompt` forbid saying a note was made or saved for Gemini without actually invoking `quick_capture` or `consult_mind`), `mark` (`done|skipped|partial|missed|working_on_it`, optional `what: reminder|task`), `remind`, `postpone`, `cancel_reminder`, `set_horizon` (`today|week|month|future`, optional `band: morning|afternoon|evening|night`), `block_item`, `waiting_for`, `future_log`. Voice/planning resolution (`resolveVoiceCandidate`, `resolvePlanningCandidate`, `EditCandidates`) normalizes spoken item codes via `WantCode.parse` (`"task twelve"` / `"task #12"` -> `TASK-12`, checking `code` + `alt_codes`) before fuzzy title matching; `DayPlan`, `Review`, and `Structure` display compact `[KIND-N]` / `"Pending sync"` badges while `Now` stays calm.
  - **Text Chat Recall & Notes (`EditLane` / `HOST_EDIT`):** When a user asks about something told earlier and `search_here` returns a miss, `EditLane` routes to `truth` (reading Neo4j via `Lane.READ` / `FastReads.SAID`) rather than answering from missing context; explicit requests to make a note or save a question for Gemini route to `note` (queuing a `Request:` `TrayItem`).
  - **Session / App:** `hand_to_gemini` (requires `confirmed = "true"` after asking aloud; flushes `PhoneChange`s + `Capture`, releases mic/audio focus, and opens Gemini directly when unlocked/non-DND/launch-exempt, falling back to notification only when locked/DND/blocked), `go_quiet`, `save_journal` (**defaults `visibility` to `"private"` without blocking to ask**; supports `private|normal|vault`), `show_screen` (`chat|now|review|structure|journal|settings|item`, with optional `item` title/code such as `"open TASK-12"` opening nested `ItemDetailScreen` at route `"item"`), `send_message`, `set_listen_mode`, `set_gemini_target`, `stay_silent`, `end_conversation`.
- **Active Voice Turn & Opening Hold (`ActiveModeService` + `SpeechHold` + `AudioFocus`):** `openedTalkLimit` arms only when opening speech finishes and the mic opens (`startListening`), and is disarmed as soon as live mic activity or `onUserText` arrives (`SpeechHold.openedTalkExpired`); every `onUserText` / speech extension refreshes `listenTimeout` via `SpeechHold.extendedReplyWaitMs`, and `stay_silent` (`heardUser && !addressed`) preserves at least `listenMs` via `SpeechHold.staySilentExtendMs`. `AudioFocus` unifies focus across `ActiveModeService` and `AndroidAudio`: brief `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK` does not interrupt playback, while `AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT` during an unaddressed `WAKE_SOURCE` or `TimedReminders` opening speech stops playback cleanly and routes through `Memory.talkInterrupted` (`undelivered()` / `offerTalk()` fallback without `Reaction.IGNORED` or burned `morningDay` / `bandEndKey` / `WakeLog` / `RAISED_NOW` / `Status.SAID`).
- **Batch Handover, Web Task Switch & Reliable Drain (`Offload`, `HandOff`, `GeminiDrive`, `GeminiAccountWatcher`):** Bundles pack up to `MemorySettings.handoverBatchSize` (`50` / `100` [default] / `All`, configured on `GeminiAutomationScreen` via `handover-batch-size`) and `Offload.BUNDLE_MAX_CHARS = 80_000` characters using compact `capture=<id>` pointers (`TalkHandOff.MAX_ASKS = 20`, `TalkHandOff.MAX_NOTES_CHARS = 240`), framing multi-item bundles around **Jarvis Memory (Neo4j)** (`:Capture`, `:PhoneChange`, `:Event`, `:Note`) with `Source.SYNC` (`src=sync`) for derived backlog sync items rather than `Source.NOTIFICATION`. `GeminiDrive.planWeb` includes `Step.SWITCH_TASK` before `FILL`/`SEND`, and `GeminiAccountWatcher.webSwitchToTask` taps Chrome WebView's `"Task"` `ToggleButton` once (`taskTappedAt`, `4_000 ms` timeout, never toggling off if already checked/selected, falling through cleanly on miss). Both `GeminiTabScreen` (`Sync`) and the expanded `QueueStrip` expose explicit user-tap **Open App**, **Open Web**, and **Copy** (`HandOffHost.copyOnly`) actions; `QueueStrip` stays hidden at `0` queued items (unless failed writes or split notice remain) and surfaces Neo4j Aura signed-out and reconciled `SkillUpdate.describe` warnings inline (with the skill warning tapping straight to `"gemini-skill"`), while `ChatScreen`, `NowScreen`, `ReviewScreen`, `ParaScreen`, and `DayPlanScreen` show a compact single-line `SkillWarnPill` next to `SettingsGearButton` whenever `SkillUpdate.describe(...).pillLabel` is non-null (keeping the gear dot for non-skill sync/auth warnings and removing the leftover `Review` bottom-tab dot). `GeminiTabScreen` renders top `Block("Memory connection")` and `Block("Gemini skill")` warnings (`Sign in to memory` / `Update skill`), and `LoopHealth.of` flags both missing and outdated (`skillVersion < EXPECTED_SKILL_VERSION`) skill handshakes. When `onAppOpened` -> `refreshWorkingSet` -> `settleFromSync` observes `capturesWaiting == 0` and `unsettledChanges == 0` and `waiting().isEmpty()`, remaining local `SENT` changes settle cleanly and `handedOverReady`, `lastSplitNotice`, and `pendingHandOffs` clear so `QueueStrip` and `Sync` drop immediately to `0`. `MemorySettings.writeWaiting` retains all queued items with zero silent eviction, `addPendingHandOff` records 1–2 batch markers per handover (`takeLast(20)`), `ChangesReady.MAX_KEPT = 200` + `handedOverReady` keep talk labels across partial Neo4j runs until `settleFromSync` confirms settlement (`WorkingSetReader` `captures [..200]`), `WriteQueue.failed` (`MAX_ATTEMPTS = 8`) surfaces `Retry`/`Dismiss` on `GeminiTabScreen`, and `lastSplitNotice` persists until drained; native/web Gemini fill pastes via `ACTION_PASTE` first and restricts `ACTION_SET_TEXT` fallback to `<= 4_000` characters.
- **Single Reminder Pipeline:** Both Voice (`remind`/`postpone`/`cancel_reminder`) and UI act on unified `:Want.next_nudge_at` via `Memory.kt` -> `PhoneChange`; `TimedReminders.armForStep` only schedules local OS alarms for already-planned reminders. Standalone split-brain voice reminder tools (`set_timed_reminder`, `move_timed_reminder`, `cancel_timed_reminder`, `list_timed_reminders`) are removed.

---

## 5. Standalone Gemini Web Skill Mode (`SkillParts.kt` / `SKILL_VERSION = "24"`)

When a user runs `user:jarvis` in Gemini Web with Neo4j AuraDB **without** the Android app (`PhoneSync {id: 'phone'}` does not exist):
- **Fresh DB Bootstrap (`SETUP` or `docs/init.cypher`):** Empty DBs can be initialized in one paste via `docs/init.cypher` (generated from `MemorySchema.ddl` + `SEED_ONE`, guarded by `SchemaDocGuardTest`) or across turns via `SETUP`.
- **Starter Areas (`shape.fileArea`):** When `0` active `Area`s exist, Gemini offers starter PARA Areas (`Work`, `Health`, `Home`, `Money`, `Relationships`, `Self`, or custom) and creates chosen ones via `SHAPE_FILE_AREA`.
- **Holistic Redesign & Direct Filing (`SKILL_VERSION = "22"`+):** `Q_PARA_ALL` reads the active non-vault graph once without truncation; `SHAPE_FILE_ROUTINE` (`prep_lead_min`), `SHAPE_FILE_APPOINTMENT` (`prep_lead_min`), `SHAPE_FILE_OBSTACLE` (with optional `Note {kind:'protocol'}`), `SHAPE_CONVERT_NOTE_TO_ROUTINE`, and `SHAPE_MOVE_HOME` keep `:Note`, `:Want`, `Counter` codes, and single-home `IN`/`SERVES` invariants intact, verified by `Q_AUDIT` and `PhoneSync.version` bump (`0s` phone sync propagation). Actionable recurring cutoffs use `:Routine:Want:Note`, reserving `Note {kind:'principle'}` + `GOVERNS` for compound policies.
- **`@jarvis audit` Hygiene Loop (`SKILL_VERSION = "23"`+):** `ASK_AUDIT` triggers on `"audit"` / `"audit my graph"` / `"scan PARA/GTD"` / `"review marked items"` or the phone's `Audit graph` handoff. It runs `Q_AUDIT` (multi-`CALL` PARA + GTD checks: cap 8, `multi_home`, `wrong_home`, `orphan_items` exempting `Appointment`, `stale_inbox_notes > 7d`, `project_no_serves`, `project_is_note`, missing labels/codes, `archived_still_active`, `stalled_projects`, `project_no_date`, `zombie_deadlines > 7d`, `dead_routines > 21d/40d`, `stale_waiting`, `obstacles_without_protocol`, `marked_for_audit`) + enriched `Q_PARA_ALL` (`created_at`, `updated_at`, `waiting_on`, `wake_at`, `migration_count`, `last_event_at`, `audit_*`), spots semantic duplicates, Knowledge–Execution Cliffs, sibling micro-inventory `:Note` clusters, and trivial 1-note ad-hoc `:Resource` sprawl over `Q_PARA_ALL`, presents one grouped **Revise / Collapse / Expand / Mark** confirmation list, applies direct shapes (`SHAPE_MERGE_NODES`, `SHAPE_CONVERT_WANT` `p2t`/`t2p`/`r2t`, `SHAPE_PAUSE_RESUME`, `SHAPE_END_AND_ARCHIVE`, `SHAPE_MARK_AUDIT`, `SHAPE_CLEAR_AUDIT`), bumps `PhoneSync.version`, and re-verifies `Q_AUDIT`.
- **Reference Consolidation, Cross-Container Preference Lookup & Hard-Deadline Rescue (`SKILL_VERSION = "24"`, Gemini-only / `0` phone-lane chars):**
  - `FILING_CONSOLIDATION` + `SHAPE_APPEND_NOTE`: Micro-facts (inventory/storage locations) and enduring personal baselines (health, digestion, dietary preferences) consolidate into canonical living reference `:Note`s under owning `:Area`s via `SHAPE_APPEND_NOTE` (`updated_at` bumps `WorkingSet.max_upd_ms`). Ad-hoc URLs file as child `:Note`s under a matching topic `:Resource` or a single catch-all `:Resource` (`Saved Links & Watchlist`, never 1-note `:Resource` sprawl); bare URLs allow public metadata lookup, or append `URL — [context pending]` with the `Capture` settled `filed` and 1 follow-up question whose reply replaces that line via `SHAPE_EDIT_ITEM`.
  - **Cross-Container Preference Recall:** Domain/advice queries inspect both topic `:Resource` `:Note`s and owning `:Area` living reference/principle `:Note`s (`Q_PARA_ALL` + full `n.body` read by id for `'normal'`/`'private'` notes, overcoming `Q_RECALL` `'normal'`-only filtering and `Q_PARA_ALL`'s 200-char preview truncation).
  - **Hard-Deadline Neglect Split & Bundled Q&A:** `CHARTER_CLEANSE` (`NEGLECT`) preserves keep/defer/drop for soft/optional wants while routing `due_kind = 'hard'` items pushed `>= 2x` into Rescue coaching / WOOP (`SHAPE_FILE_OBSTACLE` + next step, never casual drop). `HOST_GEMINI` / `FILING_CAPTURES` / `ASK_INBOX` treat bundled read-only lookup/advice requests (`why=no model is usable on this phone`) as answer-only (`discarded` if a question-only `Capture`).
- **`PhoneSync`-Gated Behavior (`Q_BASICS_AGE` -> `has_phone`):**
  - `ASK_BASICS`: Skips the automatic 10-call `Basics` refresh when `has_phone` is false (runs only on explicit user request).
  - `HOST_GEMINI`: Keeps `"never schedule in Gemini"` when `PhoneSync` exists (Android handles alarms); in Standalone Mode, skips phone-change chatter and notes that `next_nudge_at` reminders are passive check-in targets unless Gemini's own scheduled actions are used.
- **Journal Default (`ASK_JOURNAL`):** Defaults `visibility` to `"private"` without blocking to ask (`"normal"` / `"vault"` only when explicitly requested), matching Android Voice.
