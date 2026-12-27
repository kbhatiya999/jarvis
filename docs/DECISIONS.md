# Architecture Decision Records (ADR Log)

*Append-only log of settled architectural decisions and retired concepts. Check here before re-proposing retired ideas.*

---

### ADR-001 · Zero-Server AuraDB CQRS Bus
- **Date:** 2026-11
- **Decision:** Run no custom application backend. Android + KMP `shared/` read Neo4j AuraDB directly, enqueue offline mutations as `PhoneChange` and `Capture` nodes, and let the Gemini Web skill settle batches and bump `PhoneSync` / rebuild `Basics`.
- **Why:** Zero server hosting/maintenance, full inspectable graph truth in AuraDB, and clean separation between mobile capture/action and LLM clarification/structuring.
- **Retired:** Any assumption of a custom REST middleware or server-owned sync queue.

---

### ADR-002 · KMP Shared Core (`shared/`) with Android-First UI (`app/`)
- **Date:** 2026-11-18
- **Decision:** Keep all business logic, graph queries, Cypher templates, and behavioral rules in pure Kotlin Multiplatform (`shared/commonMain`) while putting `ios/` Swift UI work on hold until the Android app stabilizes.
- **Why:** Prevents platform logic duplication while avoiding double UI churn during rapid iteration. `:shared:compileKotlinIosArm64` must stay green.
- **Retired:** Routine iOS UI/Xcode changes until Android hold is lifted.

---

### ADR-003 · Path A Schema Consolidation (Official PARA + GTD + BuJo + Coach Edge)
- **Date:** 2026-12-05
- **Decision:** Align the Neo4j graph to **19 active labels**: strict PARA containers (`Area`, `Project`, `Resource`, `Archive`, single `Note` with `kind`), GTD+BuJo execution (`Task` with `waiting_on`/`fit`/`horizon`/`migration_count`/`last_migrated_at`, `Appointment`, `Capture`), minimal AI Coach (`Routine`, `Obstacle`, `Person`, `State`, `Event`, `Talk`, `AskWindow`), and CQRS bus (`Basics`, `PhoneChange`, `PhoneSync`, `Contract`).
- **Why:** 24+ overlapping custom labels (`Move`, `Step`, `Goal`, 6 `Note` subtypes) bloated the graph and forced fragile custom skill rules instead of well-established methodology semantics.
- **Retired:** `:Step` / `HAS_STEP`, `:Move` (migrated to `:Want.next_nudge_at` + outcome `Event`s), `:Goal` / Goal Ladder (replaced by `Project`s + `Area` notes), `:Thing`, `:Quote`, and separate `:Lesson` / `:Dynamic` / `:Protocol` / `:Principle` node labels.

---

### ADR-004 · Replace `Today`/`Plan` Overload with `Now`, `Review`, Pure `Structure`, and Unified Voice
- **Date:** 2026-12-05
- **Decision:** Replace the 12-section `TodayScreen` + `PlanScreen` (and `TAB_ACTIVITY` / `SetupStrip` / `MemoryChip` in `ChatScreen`) with a 5-slot bottom bar (`Chat · Now · Wake · Review · Structure`), top-bar `Settings` gear, pure 4-bucket `ParaScreen`, and unified Voice/Text `Memory.kt` actions (removing standalone `set_timed_reminder` split-brain and "British butler" persona copy).
- **Why:** Daily execution (`Now`) needed 1 clear primary action with anchor readiness and zero management clutter; triage/migration/future log belong in `Review`; PARA belongs in read-only `Structure`; Voice and Text must mutate the same graph truth.
- **Retired:** `TodayScreen.kt`, `PlanScreen.kt`, `Goals.kt`, `GoalProgress.kt`, `GoalDay.kt`, `Ladder.kt`, arbitrary point-load day bars, Season Goal reviews, `TAB_ACTIVITY`, `SetupStrip`, and standalone voice timed-reminder split-brain tools.

---

### ADR-005 · Four Living Docs + Dated Archive
- **Date:** 2026-12-05
- **Decision:** Move 40+ historical `handover/`, `v2/`, `v3/`, and research docs to `docs/archive/2026-12-05/` and maintain **4 concise living documents** in `docs/`: `ARCHITECTURE.md`, `SCHEMA.md` (guard-tested against `MemorySchema.kt` & `Contract.kt`), `BEHAVIOR_SPEC.md`, and `DECISIONS.md`.
- **Why:** Eliminates doc sprawl and prevents stale pre-Path-A docs from misleading future coding/adviser sessions. Future doc cleanups archive into `docs/archive/<YYYY-MM-DD>/`.
- **Retired:** Top-level sprawl of stale design/handover pages in `docs/`.

---

### ADR-006 · Voice-Confirmed Automatic Gemini Handover
- **Date:** 2026-12-06
- **Decision:** Evolve `36/4.1` so that **voice-confirmed** `Tools.HAND_TO_GEMINI(confirmed = "true")` flushes pending `PhoneChange`s and `Capture`s, releases Jarvis's mic/wake listener/audio focus, and automatically opens Gemini (`interactive = true`) with **zero notification** when `HandOffHost.canAutoLaunch()` is true (`!locked && !dnd && !inCall && (MainActivity.inForeground || AppWatcher/GeminiAccountWatcher/JarvisAssistant BAL exemption)`). When `canAutoLaunch()` is false or `startActivity` throws, it falls back silently to `offerTab()` notification. Passive/unconfirmed paths (`offload`, `handOffTalk`, `startReview`, `dailyNotice`, `changesReady`) remain queue-and-notification only.
- **Why:** Asking aloud, hearing an explicit yes, and landing directly in Gemini (~80% unlocked case) eliminates friction while preserving strict user consent, fresh Neo4j state, mic handoff safety, and a clean lockscreen/DND fallback (~20%).
- **Retired:** Unconfirmed automatic Gemini launches and notification-only dead-ends after explicit voice confirmation on an unlocked phone.

---

### ADR-007 · Phone Day Planner, Anytime Week Plan, Band-End & Evening Cadence
- **Date:** 2026-12-06
- **Decision:** Keep the 5-slot `BottomBar` and read-only ParaScreen (removed in 84/9.1) intact while adding a nested `"day-plan"` route (DayPlanScreen (removed in 84/9.1), opened from `NowScreen` Block 1 and Morning Check-in notification taps), upgrading ReviewScreen (removed in 84/9.1) (`Plan week`, `Agenda` steps/routines/warnings/Stalled Projects, `Future` `+ Today`/`→ Week`), adding `WakeReason.BAND_END` (`BandEnd`) and `DayClose` Evening Wrap deterministic fallbacks, and carving out explicit 1-tap `Memory.handOffPlan(...)` (`ButtonKind.Open`) strictly for DayPlanScreen (removed in 84/9.1) and ReviewScreen (removed in 84/9.1) in `HandOffOnlyInGeminiTabGuardTest.kt`.
- **Why:** Users need an explicit phone-native surface to set daily anchors and 1–3 focus picks across dynamic `Morning`/`Afternoon`/`Evening` bands, anytime weekly rebalancing, low-nag batch band wrap-ups, and zero-friction deep-planning escalation to Gemini without re-introducing legacy `TodayScreen`/`PlanScreen` bloat or point-load bars.
- **Retired:** Silent unplanned evenings without `DayClose` picks, Sunday-only review lockouts, and forcing planning taps through settings submenus.

---

### ADR-008 · Direct `QueueStrip` Handover Actions (`Open App` / `Open Web` / `Copy`), Web `Task` Toggle & Reconciled Skill Warnings
- **Date:** 2026-12-07
- **Decision:** Evolve `36/4.1` (`HandOffOnlyInGeminiTabGuardTest`) to allow explicit user-tapped **Open App**, **Open Web**, and **Copy** (`HandOffHost.copyOnly`) buttons inside the expanded `QueueStrip.kt` alongside GeminiTabScreen (removed in 84/9.1) (still blocking passive/unconfirmed background handoffs outside `Sync`), add `Step.SWITCH_TASK` to `GeminiDrive.planWeb`, switch derived sync prompts from `Source.NOTIFICATION` to `Source.SYNC` naming Jarvis Memory (Neo4j), reconcile `SkillUpdate.describe` + Aura signed-out warnings across `Sync`/`Settings`/`Skill`/`QueueStrip`, and add `unsettledChanges` to `PhoneSyncInfo` so returning to Jarvis cleanly settles local `SENT` entries to `0`.
- **Why:** Triage of live Pixel sync failures showed Gemini Web landing in plain `Chat` (`Gemini Hydrogen`) with `src=notification` phrasing and zero visible Skill-v20/Aura warnings on `Sync`, plus friction opening `Sync` for manual Copy/App/Web switching and stale `SENT` counts keeping the strip non-zero.
- **Retired:** Hiding Skill mismatch behind `Settings -> Skill`, `Source.NOTIFICATION` tags on internal backlog sync prompts, and the outdated `"Web has no Task to switch to"` assumption in `GeminiDrive.planWeb`.

---

### ADR-009 · GTD Date Clarity, `<KIND>-<num>` `:Counter` Codes & Dedicated `"item"` Inspector Route
- **Date:** 2026-12-07
- **Decision:** Keep `Contract.SCHEMA_VERSION = 5` while:
  1. Separating hard landscape (`Appointment` `starts_at–ends_at`, `hard` `Due ... (firm)`) from `soft` `Target`s, dateless horizon work, and `Nudge:` planned steps (`NowPicker`, `DayPlan`, `Review` Agenda, `EditCandidates`, plus `nudge_planned` / `transition` `:Event` logging).
  2. Assigning permanent `<KIND>-<num>` execution codes (`PROJECT-`, `TASK-`, `ROUTINE-`, `APPOINTMENT-`) via a singleton Neo4j `:Counter {id: 'codes', ...}` (`alt_codes` preserved across conversions, `Pending sync` before sync, `Area`/`Resource` left uncoded).
  3. Placing item history inspection and everyday GTD controls (`Horizon`, `Band`, `@fit`, `Due`/`Target`/`Appointment` times, `Nudge`, `Wait for`, `Pause`, `Done`, Project `outcome` + `+ Add Next Action`) inside a lean nested `"item"` route (`ItemDetailScreen`, outside `Screens.ALL`), while keeping rare structural PARA surgery (`Move home`, `Convert`, `Archive`) in Gemini and leaving `NowScreen`, `DayPlanScreen`, `ReviewScreen`, and `ParaScreen` calm and guard-test clean.
- **Why:** Prevents nudge timestamps from masquerading as due dates, eliminates voice/UI ambiguity on similarly named items without race-prone client counters, and gives full GTD/PARA inspection and editing without regressing main-screen minimalism.
- **Retired:** Single generic `Candidate.whenMs` mixing due and nudge times, masking `due_at` behind hurdle tips in `NowPicker`, and forcing item metadata/history edits exclusively through Gemini chat.

---

### ADR-010 · Local Attention Pacing, `inboxWall`-Safe Dispatch & Start-Only Checkpoints (`Plan 59`)
- **Date:** 2026-12-09
- **Decision:**
  1. Persist `AttentionPacer` impressions, `6h`/`24h` ignore cooldowns, `15m` short retries, action-gated conversions, and deadline/`next_nudge_at` fingerprints locally in `MemorySettings` (`"attention_pacer"`) rather than emitting Neo4j writes per voice pitch.
  2. Respect `inboxWall` strictly by routing deterministic single-field `DirectKnob` / `Tools.SET_ITEM_FIELD` updates through `GeminiPromptComposer` → `hand_to_gemini` (purging legacy direct `"knob"` writes via `WriteQueue.dropKind`) rather than attempting disallowed direct client Cypher mutations.
  3. Gate `GeminiAccountWatcher` `PhoneSync` auto-return (`autoReturn = true`, `120s` poll) strictly to autonomous voice-coach / Readiness / Graph Audit handoffs, leaving manual **Verify in Gemini**, `jarvis` / `jarvis-usage` (`USAGE_VERSION = 2`) skill screens, and web opens undisturbed in Chrome.
  4. Treat start-only checkpoints (`win_start != null && win_end == null`) as valid in `AttentionDetector`, recover accountability via `CoachingModes` `POST_EVENT` follow-ups (`win_start + 15–35 min`) on `essential = true` checkpoints, and split bundled start/end work routines into separate Morning Launch / Evening Shutdown checkpoints.
  5. Make `consult_mind` read-only Neo4j (`write = false`) + `LocalGraphContext` first so factual/sibling lookups survive Gemini API HTTP 429 rate limits.
- **Why:** Avoids Neo4j audit noise, eliminates Chrome stalls on manual verification, respects single-writer Neo4j boundaries, and avoids forcing artificial bounded windows onto point-in-time triggers.
- **Retired:** Flagging `win_end == null` as `WINDOW_BROKEN`, direct client `knob` Cypher mutations against `inboxWall`, unconditional Chrome auto-return, and marking unactioned timeouts as converted.

---

### ADR-011 · Tiered `inboxWall` (`Tier A` Bounded Direct Writes + `:PhoneChange` Audit) (`Plan 61`)
- **Date:** 2026-12-09
- **Decision:** Keep arbitrary Neo4j writes blocked by `WalledGraph` while allowing two exact, parameter-bound `TieredWall` statements (`DIRECT_NODE_STATEMENT` and `DIRECT_DAY_MODE_STATEMENT`) to execute directly from Kotlin (`Tier A`): mutating only allowlisted scalar properties (`essential`, `win_start`, `win_end`, `prep_lead_min`, `due_at`, `next_nudge_at`, `horizon`, `status` in `done|active|waiting`, `DayMode` `State`), atomically creating `:PhoneChange {status: 'applied', settled_by: 'phone'}` audit nodes, and bumping `PhoneSync.version` (`~300–566 ms`, queued under `TieredWall.KIND` when offline). Keep multi-node edits, node creation, WOOP pairs, `SUPERSEDES` merges, and `NUANCE_FOLLOWUP` reasoning routed through Gemini Web (`Tier B`).
- **Why:** Eliminates 25–45s Chrome round-trips for unambiguous single-field adjustments while preserving strict `WalledGraph` enforcement against arbitrary client Cypher and keeping Gemini aware of every mutation via `:PhoneChange` audit history (`status = 'applied'` excluded from pending `Q_PHONE_CHANGES`).
- **Retired:** Sending simple `Essential`/`Flexible` or `DayMode` toggles through Chrome Web automation when Neo4j is reachable.

---

### ADR-012 · Modular Gemini Skill Decomposition & Uninterrupted Rant Mode (`Plans 62–63`)
- **Date:** 2026-12-10
- **Decision:** Keep canonical `SkillParts` single-sourced (preserving `SkillText.gemini()` for `@jarvis convert` and phone-lane guard tests) while decomposing the `GeminiSkill.registry()` deployed to Chrome into 5 focused skills (`jarvis` Core Kernel ~`33–34k` chars, `jarvis-coach`, `jarvis-audit`, `jarvis-ledger`, and `jarvis-usage` `v5`), alongside an explicit silent `RantMode` capture state (`[+MM:SS]` stitched verbatim `:Capture` + multi-node extraction).
- **Why:** Eliminates 164k-char Chrome Web turn latency and cross-rule drift while preserving repo single-source invariants, and prevents short VAD turn-taking from interrupting multi-minute brain dumps.
- **Retired:** Pushing a single 164k monolith to everyday Chrome skills and cutting off long voice brain-dumps on 2–8s pauses.

---

### ADR-013 · Schema `v6` (`PROJECT-10`: Parked Milestones, `CheckInScore`, `:Experience`→`:Conclusion`, `:Resolution`) (`Plan 64`)
- **Date:** 2026-12-10
- **Decision:** Bump `Contract.SCHEMA_VERSION = 6` and `MemorySchema.VERSION = 9` to add `parked_until` on `:Want`, deterministic `CheckInScore` ranking and milestone silencing, first-class `:Experience` → `:Conclusion` observation nodes, and stateful `:Resolution` (`trying|worked|failed|superseded`) experiment lifecycles (keeping all Schema v6 Gemini Cypher shapes/descriptions in `geminiPart`s for `+0` phone-lane byte delta).
- **Why:** Silences open-until-release tickets without inventing fake dates, prevents nagging against already-failed fixes (`LocalGraphContext` + `jarvis-coach`), and captures health/purchase observations passively without requiring a manual diary.
- **Retired:** Flat ad-hoc weights for check-in ordering and stateless hurdle tips repeated after prior failures.

---

### ADR-014 · Extract core modules from `:shared` as pure KMP Gradle modules, `:shared` stays the umbrella (`Plan 76`)
- **Date:** 2026-12-12
- **Decision:** Split the headless core into `core-*` Gradle modules (first `:core-persona`: persona contract + `ThemeSpec`), each pure Kotlin Multiplatform with unchanged package names, no Compose, no Android API and no other project module. `:shared` keeps depending on them with `api` and exports them from the iOS framework (`export(project(":core-persona"))`), so callers and iOS keep one framework and no import changes.
- **Why:** Enforces the boundary the UI shells will rely on (a shell can depend on the persona contract without the whole core) and gives each part its own tests, while `Memory.kt` (one 7,000-line class) is split later by internal delegates behind the same public facade.
- **Retired:** Treating `:shared` as one undivided module for new core code. Costs: each module repeats the KMP/Android build block, and a private helper (`parseJson`) is duplicated where a module cannot reach `:shared`'s internal one.

---

### ADR-015 · `:core-coach` holds the Jarvis/Memory-free code; no `:core-voice`; `Memory` stays the facade in `:shared` (`Plan 76`, `76/5.19`)
- **Date:** 2026-12-12
- **Decision:** Move every file that does not need `Jarvis`, `Memory`, `MemorySettings` or the `Memory` ops files into `:core-coach` (about 19,000 lines: the pure engines, the phone's `WorkingSet` copy, `Wake`/`WakePlanner`, `Talk`, `Rhythm`, `Prompts`, `Watchable`), found by letting the compiler list what was missing. `Memory.kt` and its 15 extension files, `Jarvis`, `MemorySettings`, voice (`LiveSession`, `Tools`) and the relay stay in `:shared`. No `:core-voice` module.
- **Why:** `Jarvis` and `Memory` depend on each other and 67 of `Memory`'s 79 state members are used by the ops files, so a full three-module cut would have meant about 15 commits to untangle a cycle. The engines and presenters are what the new shells need, and they now build and test without `Memory`. Voice is bound to the session and platform lifecycle, so a module would only be a rename.
- **Retired:** The plan of `:core-coach` plus `:core-voice` behind `:shared`. Costs: `internal` in `core-coach/` is public (callers in `:shared` cross the module line), `Watchable.value` has a public setter, and tests stay in `:shared`. Tighten them when the callers move; `rawGraph` is already private again behind `Memory.settingsActionGraph()`.

---

### ADR-016 · One declarative setup registry; the runner starts system screens and leaves accessibility drives to their screens (`Plan 78`)
- **Date:** 2026-12-12
- **Decision:** Describe setup as `SetupRecipe`/`SetupStep` data in `:core-coach` (mode, ready probe, re-auth triggers, hosting screen) and let the queue pill and the Settings badges read it. The Android `AutomationRunner` starts only the single-system-screen intent steps and only after a tap on that step; accessibility steps and the sign-in stay on their screens. `gemini.key` and the connector stay manual.
- **Why:** The same list now drives the setup screens, the "needs doing again" signals and the guard, so a refused token or a switched Gemini account shows up in one place. Running every accessibility drive from one runner would rebuild the drives; that waits until the shell step needs it.
- **Retired:** Per-screen setup checklists with no shared definition of "ready" or "expired". Costs: re-auth is noticed from three signals (graph sign-in refused, key test rejected, Gemini account mismatch), not from every request.

---

### ADR-017 · One adaptive shell; the queue sheet processes, the Gemini and Memory group hands over (`76/4.1` to `76/4.6`)
- **Date:** 2026-12-12
- **Decision:** The layout (one pane under 600 dp, two from 600 dp) is a pure contract in `:core-coach` and `MainActivity` is its only reader. The queue pill (red, gold or neutral by Rule 26) opens a queue sheet that only lists, drops, undoes and sends Process to the Gemini tab; the hand-over call lives in the Gemini and Memory group (`GeminiMemoryPresenter`). Settings has seven groups with a collapsed Advanced fold. The 20 setup pictures are gone: setup is text steps from the registry.
- **Why:** One place decides the layout, so a fold or a tablet needs no screen to know about width. Handing over only from Gemini and Memory keeps the rule the earlier guard enforced, now by wiring.
- **Deviation:** The phone keeps the bottom row (Chat, Now, Wake, Review, Structure) because Wake lives in it; only a wide window gets the rail. Moving Wake elsewhere on the phone is the owner's call. The window-size-class library is not added: `WidthClass.of` does the same split without a dependency.
- **Retired:** The queue strip above the bottom bar with its Open App, Open Web and Copy manually buttons (they are on the Gemini tab).

### ADR-018 · The stage is the front door only when a persona is on it (`76/7.1`)
With a non-default persona, opening the app from its icon starts on the zero-button stage; a swipe up goes to Now. With the default persona the app starts as before, so someone who never picks a persona
never meets a screen without controls. An installed pack with a built-in persona's id lays over that persona instead of adding a second entry; only installed packs may do that.

### ADR · The living UI replaces the classic screens; the bottom bar goes (`84/9.1`)
- **Date:** 2026-12-13
- **Decision:** One shell with a dock (Today, Coach, Explore, Wake, Capture). The classic screens and the temporary switch are removed in one commit.
- **Why:** Two interfaces meant every change was made twice. `4258615` is the rollback point.
- **Retired:** The Chat, Now, Review, Structure bottom bar and rail (ADR-017), the zero-button stage as the front door (ADR-018), Structure as a separate tree screen.

---

### ADR-019 · Schema 7 & Skill 25: retire new Routines and graph nudge telemetry; add `repeat`, checklists, `Area.quiet_ok`, and filed-only `said` (`86/0.3`, `86/0.5`)
- **Date:** 2026-12-14
- **Decision:** Bump `SCHEMA_VERSION` to 7 and `SKILL_VERSION` to 25 (`F_SCHEMA_7 = "schema_v7"`), keeping every existing feature flag (including `spoke`) so already-installed Skill 24 apps keep syncing cleanly. Stop creating new `:Routine` nodes (replacing new recurring needs with `repeat` on `:Appointment` or must-confirm day `:Task`, or `Note {kind: 'checklist'}`), add `Area.quiet_ok`, enforce `updated_at` on every entity write, restrict `said` Events strictly to `FROM` provenance of filed items/notes, and eliminate all `nudge_*` and raised/spoken graph telemetry while keeping `apply raised talks` / `apply spoke` able to settle queued `PhoneChange` nodes from the installed app.
- **Why:** Removes habit-engine complexity and noisy Neo4j nudge/raw-speech event churn while preserving backwards compatibility with the installed APK until Stage 1+ app releases install.
- **Retired:** Creating new `:Routine` nodes (`file a Routine`, `convert a passive Note to a Routine`), `nudge_*` graph Event writes (`log a talk`, `talk outcome`, `WHY`), and standalone `said` Events for unfiled speech.

---

### ADR-020 · The phone writes appointments directly through `TieredWall` (`86/1.2`)
- **Date:** 2026-12-14
- **Decision:** Allowlist direct Appointment create, move, and cancel statements in `TieredWall.kt` (`DIRECT_CREATE_APPOINTMENT_STATEMENT`, `DIRECT_MOVE_APPOINTMENT_STATEMENT`, `DIRECT_CANCEL_APPOINTMENT_STATEMENT`), allocating `APPOINTMENT-N` codes from `:Counter {id: 'codes'}`, logging `:PhoneChange {status: 'applied'}`, bumping `PhoneSync.version`, and queuing through `WriteQueue` when offline while updating the local copy at once.
- **Why:** Calendar management requires immediate add, move, and cancel responses without waiting for a Gemini hand-off, while keeping all graph mutations behind the inbox wall's exact allowlisted statements and phone-sync audit trail.
- **Retired:** Treating calendar appointments on the phone as read-only until Gemini updates them.

### ADR-021 · Jarvis is no longer the phone's digital assistant app (`104/1.4`)
- **Date:** 2026-12-19
- **Decision:** Remove Jarvis as a selectable Digital assistant app: the voice-interaction service and its session service (`JarvisAssistant.kt`), their manifest entries, `assistant.xml` and the `assistant_app` flag, the self-check line, the Permissions and Talking & voice rows, the Preflight "Default Digital Assistant" fix, and the setup step "Make Jarvis the phone's assistant". Wake is by the word "Jarvis" (Active mode) and by the Google Home routine.
- **Why:** The owner will not use it; "Hey Google, hey Jarvis" and the wake word cover the same need, and the assistant role replaced Gemini on the power-button hold.
- **Retired:** Power-button hold and corner swipe waking Jarvis; the optional "Default Digital Assistant" setting. The rule that background talks need Accessibility *or* the assistant role is now Accessibility alone.

### ADR-022 · No overlay: the corner accessibility dot is removed (`106/1.1`)
- **Date:** 2026-12-21
- **Decision:** Remove the corner status dot (`A11yFloatingDot`, the time ladder grey, amber, red) and with it the `SYSTEM_ALERT_WINDOW` permission, the one-time "Accessibility status dot" prompt and the "Status dot" row on Permissions. Jarvis draws nothing over other apps.
- **Why:** Payment apps refuse to work, or warn, while another app draws over the screen. The owner reports exactly that.
- **Retired:** D-031's dot and D-032's placement. Kept: the standing notification, the capped quiet-hour reminders, the Quick Settings tile, the launcher icon that follows the state, and the rule that the app never turns Accessibility on itself (D-030).

### ADR-023 · Payment mode: one switch, Jarvis steps back completely (`107/1.1`)
- **Date:** 2026-12-21
- **Decision:** Add Payment mode: one switch (arc, top bar, tile, notice). While on, Jarvis listens to nothing, posts nothing (except its own quiet notice), reads nothing from other apps, and draws nothing. Entering offers a 15 or 30 minute timer, default none. Listening comes back only through `SetupGate.gate` and only on a tap or a "yes"; other features resume by themselves when it ends.
- **Why:** Payment and banking apps misbehave while Jarvis listens, reads windows or draws. The owner wants one clear way to make it harmless, and one gate for turning things back on.
- **Retired:** Nothing yet. Stealth mode is to be unmade after this (`107/2.1F`). The Google routine is not an exit from Payment mode.


### ADR-024 · Quiet means no sound of Jarvis's own (`92/3.34`)
- **Date:** 2026-12-22
- **Decision:** A requested quiet also holds chimes, coach lines and spoken reminders the person set (they arrive as notifications). A talk the person starts is still answered aloud. It has its own orb, separate from the navigation orb.
- **Why:** The owner needs one tap that is safe in an office or a public place; before, quiet only held unprompted talks.
- **Retired:** Reminders speaking aloud during a requested quiet.

**Correction to ADR-024 (2026-12-22):** timed reminders were already never spoken before it: since 86/2.1 `ActiveModeService.speak` refuses
them and they arrive as notifications. A requested quiet did not retire anything there.

### ADR-025 · An overlay again, only while a reminder shows (`112/1.1`)

Owner, 2026-12-22: reminders show over other apps with the persona. This partly reverses ADR-022, which removed all drawing over other
apps because payment apps object to it. The window exists only while a reminder is on screen and never in Payment mode. The risk that
remains: some payment apps object to the permission being granted at all, and it is the person's choice to grant it.

### ADR-026 · One owner per talk for on-phone outbox review (`140/1.1`, O3)
- **Date:** 2026-12-23
- **Decision:** Introduce `Capture.status = 'review'` with a single walled, queueable transition (`WHERE c.status = 'review' SET c.status = $status` for `new|filed|discarded`) and `ChangeStatus.PROPOSED` entries (`talk:<captureId>:<n>`). Hold a talk for the person only when all proposals validate, map by target type to supported changes with handshake support, no `forGemini` questions exist, it is not a typed thread, and no `PhoneChange` was created during the talk. Keep non-additive proposals strictly non-destructive in `Overlay` so alarms and deadlines remain live until approved.
- **Why:** Prevents double-application between the phone and Gemini without changing Gemini's skill queries (Gemini reads only `new|needs-asking`), and protects reminders/deadlines from unreviewed model guesses while keeping additive new reminders and tasks immediately visible.
- **Tradeoff:** Mixed talks containing even one unmappable or uncertain proposal fall back whole to Gemini unchanged until O4 expands the operation set.

### ADR-027 · The talk log: what is kept, read, suggested and copied (design only, T57-T67)
- **Date:** 2026-12-23 (owner)
- **Decision:** Facts and where papers are stay until the owner says; chatter is let go after 6 to 12 months. Gemini reads health and money when asked for a plan, and quarrels or venting only if the owner raises them. Suggestions from talk stay off until a hand trial shows they are useful. A full copy is kept in the database without asking, with export on demand.
- **Why:** Recall weeks later is the point, but old chatter should not bury facts, and private talk is read only when it serves the request.
- **Tradeoff:** Expired chatter cannot be recalled. Nothing is built yet.

### ADR-028 · Open decisions answered by the `human` agent as the owner's proxy (T3)
- **Date:** 2026-12-24 (owner: "human agent is my proxy"). Any line here can be overturned by the owner.
- **Decision:** (1) A spoken date change waits for review, reversing ADR-020 (T45). (2) A tap is enough; no spoken "yes". (3) Five daily settings. (4) Speaks and starts talks only when asked. (5) After Payment mode, silently show what was held back. (6) Plain words, no overdue counts. (7) Lock screen: only "Important reminder". (8) One "Not now", no Snooze. (9) No project created without asking. (10) Private names never said in public. (11) Coach picture filling the screen: remove. (12) Remove tag item, order projects, replicate structure, write team guide; keep share folder and timed pause. (13) Plain words instead of "PARA" and "GTD". (14) A hand-over chat does not search earlier talk. (15) Do not shorten the wait after speaking. (16) No hobby nudge.
- **Held for the owner:** (11) is built as off unless turned on, not removed, because the owner had asked for these pictures.
- **Not covered by the proxy:** tests, installs, pushes, releases, deleting data, phone and account steps, the crisis helper and number.
- **Why:** Open questions should not stall the work.
- **Tradeoff:** The proxy is a persona, not the owner, and answered from a short description.

## ADR-029 · Screen redesign choices, decided by proxy (2026-12-24)

The owner said "human is my proxy" when asked to approve the redesign (T74-T100). The `human` agent chose:

1. Build now: T74 and T75 first (they look broken), then the one box, then today and the next thing, then the hand over.
2. The first screen's "Full talk" and "Calendar" buttons go, only once the box and today's lines work. Today's lines open the whole day.
3. The second round button folds into the first. Listening is always visible and stops in one tap.
4. "Show all" is six rows (Add, Today, To do, Search, Quiet, Settings); the rest sits under "More" at the bottom.
5. Settings shows Quiet, Listening, Speak aloud, My day, Stop everything. "Stop everything" stands apart; "Speak aloud" and "Quiet" get names that cannot be mixed up.
6. No set-up wall: straight in, one question at a time when needed, with why and "Later".
7. Tag item, order projects, copy a project's layout and write a team guide leave the screens. If in doubt, hide rather than delete; no data is deleted.

All reversible. Not covered: tests, installs, pushes, releases, deleting data, phone or account steps.

## ADR-030 · The round button stays high, decided by proxy (2026-12-24)

T76a asked for a bottom strip; the owner had asked for the circle higher up, clear of the thumb. The owner said "human is my proxy"; the `human` agent chose: keep it high, and every screen leaves room so it never sits on text or a button, scrolled lists included. This replaces T76a's bottom strip. Covering words again counts as broken.

## ADR-031 · Build the redrawing screen, decided by proxy (2026-12-24)

One main screen that redraws itself (docs/design-v2/9-redraw.md, mockups 9-redraw-mockups.html, T101-T111). The `human` agent, as the owner's proxy, said build it. It replaces the card-stack first screen; ADR-029's second-circle and ADR-030's floating-circle placement give way to the bottom talk box and the "Listening" word at the top.

Conditions:
1. A question is answered right there, by saying or tapping; no unexplained "Take it back".
2. "Update Gemini" says what it will ask of the person and how long, then "Done". No loop.
3. "The rest can wait" never hides anything due or promised today.
4. Hold-and-slide on the talk button stays as a hidden shortcut; it must not fire on a plain press and is never the only way to anything.
5. Small grey text is checked on the phone.

Reversible. Installing still needs the owner.

## ADR-032 · The persona leaves the app's look (2026-12-24)

Owner: "we can remove persona theme as well and use some other way to have persona do things instead of interfering with the app's UI. Basically persona becomes a superficial fan service."

The app's screens get one neutral look of their own: no persona picture behind text, no persona colours or styling. The persona is an optional extra that shows up in moments, not in the interface. Nothing the person needs depends on it, and turning it off loses no function. This replaces "coach pictures stay" as a condition on screens (ADR-028 (11), ADR-031 mockups). Where the persona appears instead is being designed; persona assets and code are not deleted meanwhile.

## ADR-033 · Fan extras and the persona removals, decided by proxy (2026-12-24)

For ADR-032 the `human` agent, as the owner's proxy, chose (T112-T117):

1. The plain look in light, dark and follow-the-phone; the other colour themes and pasted themes go.
2. One "Fan extras" switch, off at first: a small picture on a reminder (sound only on a tap), one silent line when something is done, and the Fan corner. Never cheer after something sad.
3. The full-screen persona alert goes; a normal reminder card with "Done" beside "Open" takes its place. An urgent reminder still rings or buzzes enough not to be missed.
4. One Fan corner replaces the persona stage screens. Persona assets, sources, pack store and import stay.

Reversible from git. Installing still needs the owner.

## ADR-034 · The persona keeps full-screen views over other apps (2026-12-24)

Owner: "persona could be used in full screen draw over screen/apps views that we design."

The persona stays out of the app's own screens (ADR-032) and gets full-screen views of its own that appear over other apps and screens, designed by us. This overrides ADR-033 (3): the full-screen persona alert is not removed; it is redesigned. Fan extras being off still leaves reminders working in plain form.

## ADR-035 · How the full-screen persona views behave, decided by proxy (2026-12-24)

For ADR-034 (T114, T118-T120) the `human` agent, as the owner's proxy, chose:

1. Due reminder on the locked phone: full screen; "Not now" says when it returns.
2. Urgent over another app: a small card at the top first, with a buzz; full screen only after the person finishes. If time is nearly up it rings like an alarm. Never over a call, driving or paying.
3. Finished: full screen only for big things, small for an ordinary tick; it leaves by itself.
4. Asked for, and private while locked: as drawn.
5. At most two take-overs a day (three at the very most), not counting ones asked for; after that, plain reminders.

Reversible. These override the drawings where they differ.

## ADR-036 · Surprise clips, songs and step plans, decided by proxy (2026-12-24)

The owner asked for persona video clips that pleasantly surprise, motivate or say wise words, and for songs that relax and motivate. The `human` agent, as proxy, chose the details (T110, T121-T126):

1. At most one surprise clip a day, about two or three a week. "Not today" stops them for the day.
2. A morning clip is short, skippable and never ahead of something urgent. Music is offered when swamped, never started.
3. Starting with sound is the person's own switch, off at first; even on, silent when the phone is silent, in calls and at night.
4. Songs can also be asked for by mood. "Stop this plan" asks first or offers Undo.

Media that is not original or openly licensed stays on the person's phone and is never committed or shipped.

## ADR-037 · Step plans, apps to stay off, and what is urgent, decided by proxy (2026-12-24)

1. A "how do I" question is answered briefly, then offered: "Shall I keep these as steps?" No list is made unasked.
2. No hand-ticked app list. Payment and banking apps are avoided automatically; a picture screen over an app offers "Never over this app".
3. Urgent means a real deadline or someone waiting: bills due today, medicine, picking up children, an appointment to leave for, and anything marked "don't let me miss this".

## ADR-038 · The rest of the app, judged by proxy (2026-12-24)

For `docs/design-v2/10-rest-of-app.md` (T127-T136) the `human` agent, as the owner's proxy, chose:

1. Keep "Coming up", "Working on", "Settings" and "Reminders not coming" (say "Done" on return) as drawn.
2. "Today" and "My day" must be one name. "To do" lets a thing be ticked from the list and keeps a long list short.
3. It would not miss the eight proposed removals, with conditions: what the app may hear and use stays findable; memory conversion goes only once done; quick adding survives if the round-button fan goes. It asked that nothing be deleted until the owner says yes.

**Approved by owner (2026-12-24):** Owner approved deleting the eight "Remove?" items (`set-phone`, `ConvertScreen`/`memory-convert`, `set-look`, `set-more` More hub keeping Advanced as `set-advanced`, `set-models` hub only, `CodeDialog`, `ThumbOrbLayer`, and `LivingSettingsSheet`). Built in `145/40.47`–`40.49`: Fan extras/Fan corner moved to `AppearanceScreen`, `RedrawBar` owns the plain **Talk** button (tap = talk, hold = quick add/capture, pulsing ring while listening), and `shared/` conversion logic (`SetupStepId.CONVERT`, `MemoryConvert`) stays for existing tests and registry references.


## ADR-039 · Inherited put-off and closed state (`Containment`, D-127, 2026-12-24)

Replaces copy-down pause on direct children in `Overlay.kt`, `ReorgRequest.kt`, and `SkillParts.kt` (`SKILL_VERSION = 28`) with a pure `:domain` ancestor rule (`Containment`) evaluated through one gate (`ContainmentGate`) on phone lists, proactive wakes/briefs, and at ring time.

1. Pausing a parent patches only the parent (no `v.ids` required). Resuming (`Overlay.kt`, `Neo4jItemMutationCommands.RESUME_STATEMENT`, `SkillParts.kt`) wakes the parent and legacy cascade-paused children sharing its `wake_at`/`wakeAtMs`; children paused on their own stay paused.
2. Cycle-safe and fail-open: unknown ancestors treat the item as `LIVE`; forms, renewals, family/pet, cost/legal terms, and unconfirmed/unclassified dates still show/ring, while a person's own soft day goes quiet.
3. Exceptions still show and ring for `HELD`, `CLOSED`, and legacy cascade-paused items sharing a paused ancestor's `wakeAtMs`. Private/vault parent titles never leak (`(inside something put off)` / `finished` / `dropped`). Urgency matching runs on the unsuffixed body; full-screen alerts and cards receive the same suffixed text.
4. Quieted timed reminders re-arm at parent wake time (`heldUntil`), or move to `QUIET` (kept outside both the 30 `PENDING` cap and the 20 `done` cap) until `wakeQuiet()` restores them on `planNextWake()` (any local change including offline resume, or working-set refresh).

## ADR-040 · Offline-first typing and reminders without a key or email (D-129, 2026-12-24)

**Decided by proxy (newcomer walkthrough, `docs/design-v2/20-walkthrough-todos.md`, W1–W6):**

1. **Typing and reminders work with no key, email, network, or model.** The key/email screen is skippable (`key_screen_skipped`), and the app asks for a key only when something needs AI (such as live voice).
2. **The phone holds a reminder first, syncs later.** Typed words are saved locally before anything else; `"remind me ... <day/time>"` creates a `TimedReminders` alarm locally (re-armed on reboot), shows in **My day** and **Coming up**, confirms what/day/time with **Change**, **Undo**, `"On this phone only."`, and a notifications-off warning. Nothing leaves the phone without the person's action, and sync never silently overwrites or deletes local reminders (deduped via `ReminderIdentity`).
3. **Plain failures and honest status.** Model failures emit one plain line with no close codes or URLs and never hide the person's words; the talk card never says `"Kept what you said."` unless saved and findable; the `"not saved to Gemini"` banner stays hidden when the skill was never added and nothing is queued.

## ADR-041 · Non-blocking Gemini hand-off, honest bump verification, and single-shot coaching (`145/40.76`–`40.79`, W30–W33, 2026-12-24)

1. **Do not block "Talk it over with Gemini" on missing memory sign-in or skill.** Keep words and `DateWords`-parsed dates on the phone immediately (`PhoneFaint` with `source = "gemini"` and `syncAlarms = false`) and show one plain line naming what needs sign-in/setup plus the expected Google account.
2. **Verify saves against the hand-off's own `baselineVersion`.** Extend `awaitSyncBumpAndRefresh` with `baselineOverride: Long? = null` so `GeminiAccountWatcher`'s auto-return watcher cannot hide a bump from the home standby check, and use token overlap against arrived catalogue items so unrelated bumps are worded honestly instead of falsely claimed as saved.
3. **Separate coaching alarms from `FaintAlarms` for `source = "gemini"` items.** `FaintAlarms.sync` skips `source == "gemini"` so `GeminiCoachAlarms` owns the exact pre-nudge + post-ask pair with explicit UI disclosure, **Undo reminders**, quiet-hour/silence/Payment-mode/containment gating, lock-screen masking, and one-shot limits.
4. **Tradeoff:** Token-overlap matching is heuristic and cannot prove semantic equivalence when Gemini heavily rewords an item; in that case the UI stays honest (`"Not confirmed saved"` / `"Memory updated"`) rather than making an unsupported claim. Zero model calls are added.

## ADR-042 · Jarvis may speak first and listen on a locked phone (T1, `145/40.134`, 2026-12-27)

- **Decision (owner, 2026-12-27):** Jarvis may speak first and listen for a short offline answer on a locked phone, starting with Trial T1 (`LockedVoiceTrial`, **Settings → Voice → "Trial: speak first when locked"**). Reverses `86/2.1` (ask-first rule) for this capability.
- **Guardrails:** Payment mode, phone/VoIP calls, and Do Not Disturb still hold it and record why. Silence is never yes. No audio or heard words beyond `yes`, `no`, or `later` are logged or stored.

---

ADR-043 to ADR-049 settle the open architecture questions. The owner asked the agents to decide them (2026-12-27); "agents" below means
lead with reviewer, AI expert and the `human` proxy. Earlier methods and wellbeing reviews of docs/design-v2/25 and 26 stand; they were
not re-asked about what is new here. Nothing here is built. Code, tests and features are removed only with the owner's yes.

## ADR-043 · Voice is how the app is operated and coached (2026-12-27)

- **Requirement (owner):** the app is voice operated and voice coached. The coach speaks first, hands-free, on a locked phone. Screens are the fallback.
- **One action catalogue in `:domain`.** Voice, the screen, typing, notifications and Gemini are adapters onto the same use cases. A Must is not done until it can be done by voice. No screen holds a rule.
- **Online:** one live-model call picks the door and action (docs/design-v2/5-voice.md, decided 2026-12-23). **Offline or out of free allowance:** yes, no, later, done, undo, repeat, stop, quiet, "what's on today", "remind me ...", "note this ..." work on the phone. Anything else is kept, said aloud as not done, and its result told later, with retry or drop by voice.
- **Delete, send and pay need an unlock,** because anyone in the room can answer. This replaces "destructive needs a tap" for the locked phone.
- **One home screen** (what is now, what was heard, what is broken) is the target. Other screens get nothing new and each is offered for removal. The typing box stays as a quiet fallback.
- **Unverified:** offline free dictation (accents, names, noise). Score invented phrases on a phone before promising it.

## ADR-044 · How it speaks first: a microphone service kept alive (2026-12-27)

- A microphone foreground service is started while the app is visible and kept running; an exact alarm wakes it. Android does not let it be created from the background.
- To be commanded at any time it also listens for "Jarvis" with the mic open. The price is battery, the mic dot and false wakes. Trial T1b measures it: two hours locked, then "Jarvis, note this".
- Ports: `Wake`, `Command` (fixed words), `Dictation`, `Say`, `Converse` (live model), `PhoneFacts`, `Unlock`, `Heartbeat`. Engines are replaceable: the offline recogniser already in the app and Android speech first; Android's on-device recogniser is an optional extra, never required.
- **Not the default assistant.** It would take the person's Gemini button. Trial it only if T1 shows the mic refused or silenced, and ask the owner before taking the role.
- After a restart or update one tap is needed. It rings and says so.

## ADR-045 · One gate, one shape of decision, modes as capabilities (2026-12-27; flaws A6, A10, A12, A14)

- One pure `:domain` gate takes (what wants out, phone facts, choices, history) and returns voice, ring, notify or hold, with its reason. `Say` and chimes accept only that result. It absorbs `VoicePolicy`, `SpeakPolicy`, the quiet-hours and nudge rules, the trial's own hold check and direct speech calls.
- Safety wording outranks every hold. A private thing on a loudspeaker is asked about first; on headphones it is not. Own reminders ring during quiet, calls aside, and afterwards it says what it held back.
- Every decision is this shape: callers ask a typed policy and get a reason; they never read flags. No rule engine.
- Modes take away capabilities (mic, speak, notify, read screen, background network, model call, write). Features reach each only through its port. Quiet becomes a real mode; today it takes away nothing. The payment pause stays as a safety behaviour reached by saying "stop", not a mode to learn.
- Every spoken line goes to the one conversation feed.
- Speak-aloud default for this coach: anywhere, private asked first. This supersedes the Leaning defaults in D-108.

## ADR-046 · One honest list of what this phone can do now (2026-12-27)

- A pure `:domain` function turns a facts snapshot into abilities: works, needs one fix, can't on this phone, or broke; each with why, the fix and what is off without it. One Android adapter builds the snapshot.
- Every claim of state reads it: setup, the home line, spoken warnings and the speak gate. "Listening" shows only when the listener is alive and can hear, not because a setting says so.
- It does not live in the memory setup guide, a screen or the setup-recipe registry. `Preflight.Snapshot` is the nearest start.
- Setup is spoken. On Wi-Fi the speech model downloads and it says "Getting my hearing", then "I can hear you now"; on mobile data it asks aloud, one tap. Android permissions: say which and why, one tap, carry on. A screen notice alone never counts; at zero volume it buzzes and shows the message.

## ADR-047 · One rulebook, partly (2026-12-27; flaws A2, A8, A15, A16; docs/design-v2/25-one-rulebook.md)

- Yes/no rules, numbers, word lists and the action catalogue are written once in `:domain`; prompts, voice tools and skill text are built from them. Judgement stays prose. Database queries stay hand-written, held to shared cases.
- Everything proposed in the flaw register as domain is domain: vocabulary, now-ranking, anchor math, readiness, review triage, when to speak, privacy, coaching rules.
- **No project number.** The coach says something only when things are slipping, once. This drops "at most 8" (part of D-066). Removing it from code and skill text needs the owner's yes.
- D-061 is Decided: persona never changes the coach's pick. From D-066 the domain rules stand (capture apart from clarify, no mandatory area).

## ADR-048 · The app writes for itself; Gemini is optional (2026-12-27; flaws A11)

- **Reverses the direction "phone queues, Gemini decides".** Every Must is done by the app itself through typed, checked, undoable changes after a read-back and yes. A capture is kept at once. The storage wall stays as the guard and widens action by action.
- Copying words or pasting a skill into Gemini is never needed for anything. The Gemini path is offered for removal.
- Gemini should stop writing to memory directly. Until the owner approves removing that, the app says aloud what Gemini changed, all of it, with undo. It never changes or deletes on its own.
- Inbox means one thing: captured and not yet decided. It is not a queue for another model.
- One session port; free keys only; privacy rules for other providers are unchanged.

## ADR-049 · The phone is the home of the memory (2026-12-27; flaws A1, A3, A4, A9)

- The store behind the domain's storage port that everything reads and writes first is on the phone. The online database becomes an optional sync and copy adapter, so no login or password is needed to use the app.
- Why: offline "done", "undo" and "what's on today", and no website account for the person.
- Keep the online database until a move is proven with nothing lost. Removing it needs the owner's yes.
- **Unverified:** the size of the move, and how the off-phone copy is made for free. No switch without that copy: losing what was told breaks a Must.

## ADR-050 · Repeating things are made by voice again, kept on the phone (2026-12-27; docs/design-v2/28-para-gtd-answers.md)

- **Decided by lead and proxy on the owner's instruction.** The owner can overturn it. Not built.
- A person can make a repeating thing by saying it, with chosen days or so many a week, an optional order of sessions and one line saying what it is for. It lives on the phone (ADR-049), with one record per day's turn.
- **Reverses** the part of ADR-019 that left no way to make a new repeating habit. The online schema does not change: no new `:Routine` nodes are written.
- **Privacy:** one spoken yes at setup lets Jarvis say that thing's name and session aloud from then on. Pain and body matters it raises itself still ask each time.
- **Not here:** goals as their own kind (their retirement stands until a separate decision).

## ADR-051 · Constant in-app memory sign-in bar, no dismissal (owner, 2026-12-27; `145/40.141`)

- **Owner decision.** Reverses the silent/dismissible signed-out memory banner (W38/`memory_signed_out` snooze) and `"use only this phone"` wording that presented local-only mode as permanent.
- Whenever memory is not signed in (`!neo4jConfigured`), `"Not signed in to your memory."` with a `"Sign in"` button stays visible at the top of every app screen. It cannot be dismissed or snoozed and disappears once signed in.
- **Explicitly not built:** no trial period, no countdown, no lock-out, no notification, and nothing drawn over other apps. In-app display only.

## ADR-052 · Single read-time rule for passed moments (`ItemMoment`, `145/40.145`, 2026-12-28)

- **Decision:** Put the moment-passing rule in one pure `commonMain` function (`domain/ItemMoment.kt`, adapted via `core-coach/.../ItemMomentGate.kt`) returning `LIVE`, `OWED`, `QUIET`, or `PASSED`. Screens (`RedrawDay`, `TodayNext`), unanswered reminder cards (`TimedReminders.unanswered` / `unansweredTyped`), reminder filtering (`LocalReminderFilter`), alarms (`CalendarAlarms`, `TimedReminders.handle`), voice retries and summaries (`CoachVoice`), and `NowBriefUseCase` all ask it.
- **Read-time only:** Stored items and reminders are never rewritten, closed, or deleted automatically when a moment passes.
- **Boundaries:** Day ends at 3 am (`DEFAULT_DAY_END_HOUR = 3`) or when `Now.bedEndedDayIso` is set; pending alarms ahead of `now` (or firing within 15 min on time) before 3 am still ring. Meals end with their mealtime (and always after midnight). No `"Morning."` greeting before 5 am (`"Late one."` 00:00–02:59, `"Late night."` 03:00–04:59).
- **Safety:** Money, bills, forms, renewals, legal obligations, firm dates, appointments, and medicine/health items are never let go by guesswork (reusing `Containment`'s internal word rules and `BillFollowUp.isBillWords`); unsure soft-dated items leave the card quietly after their day ends and stay listed on **To do** without `"Overdue"`.
- **Not yet built (slices 3 & 4):** Persisted capture-time moment marks, act-specific card buttons (`Made it / Another day / Not making it`), `"going to bed"` persistence writing `bedEndedDayIso`, and weekly look-back offers.

## ADR-053 · One place records what happened: a book of turns above the old stores (2026-12-28; `145/40.147`; by the owner's proxy, on the owner's "resolve them")

**Question:** should one book of turns replace the reminder, routine and appointment stores, or sit above them?

**Decision: above first, then absorb.**
- A turn is one chance to do something: what it was, when, what was asked and what happened.
- The book is the only writer of what happened and the only thing that decides whether to ask. No answer is "unknown", never "missed".
- The existing alarm code stays underneath and keeps ringing as now. Nothing rings twice or is both rung and asked.
- Habits and appointments feed turns into the book. An old store is retired only when nothing depends on it, and only with the owner's yes.
- Doing something unasked or at another time counts. History is kept from the start; asking about past weeks is built later.
- Old items move a few at a time, each with a yes; ignored items stay where they are and keep working.
- A repeating goal whose days are not fixed counts as any N days of the week until the person says otherwise.

**Why:** what you notice is not where lists live but whether two places can disagree. Above first is easy to undo while the old stores are untouched.

**Before:** nothing records an outcome per day (ADR-050 repeats, weekly goal counts and urgency, "sometime this week") except through this book. ADR-052 and keeping the person's words do not wait for it.

**Not built.**

## ADR-054 · Audio of what was said to the coach may be kept on the phone (2026-12-28; `148/1.1`)

- The offline recogniser often cannot read a free sentence, and its reading can be wrong. The window's audio is then saved beside the words, in the app's private files.
- Only speech said to the coach during a reminder talk, at most one recording per turn, and never noise alone.
- It is never uploaded, logged or backed up. It is deleted only when the person bins the item, which asks first. It outlives "Add to inbox".
- Words that open help are not recorded.

**Why:** losing a sentence is worse than keeping it privately, and the app must never pretend it understood.

**Cost:** private speech sits on the phone until the person decides. There is no automatic expiry; adding one needs the owner's word.

## ADR-055 · A put-off is read from the book, never written into the item (`148/3.1`, 2026-12-28)

- The first entries in the book of turns (ADR-053) are "this week", a named day, waiting-for and a new task. A hold is applied when reading (`ItemMoment.Hold`), so one Undo reverses it and no old store changes.
- The person's own reminders keep ringing. Money, medicine, firm dates and appointments ignore holds.
- Understanding is on-phone keyword rules for now: whole-sentence patterns act, anything less asks or only keeps the words. Moving a reminder is always asked. The live model may only pass the person's words to them.

**Cost:** surfaces that do not ask the book (the "what's now" brief, the Waiting for list) do not show it yet; 4.1 makes the book the one record.

## ADR-056 · A repeating thing is read from the book of turns (`148/5.1`, 2026-12-28)

- A rhythm (ADR-050) has no store of its own. Each change is one book entry holding the whole rhythm; the current one is the newest applied entry, and undoing the first removes it.
- Days done are book entries too, so a done on an old reminder of the same name counts without rewriting anything.
- Its area is a label on the phone only; the online schema does not change.

**Cost:** the rhythm is packed in one text field, and only the home card, the home box, card words and the reminder talk know about it.

## ADR-057 · "Moving" an old item is a let-go entry in the book (`148/8.2`, 2026-12-28)

- ADR-053 says old items move a few at a time, each with a yes. A one-off thing has no other home in the book yet, so a yes writes `LETGO` there: it is applied when reading (off cards, Still to do and voice until the item gets a later date). The reminder and memory stores are not rewritten and no old store is retired.

**Cost:** other devices and Gemini still see the item as before. Absorbing the old stores into the book is still not built.
