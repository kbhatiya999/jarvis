# 6. State and storage

Everything on the phone is in SharedPreferences, app files (`filesDir`), or the Android Keystore. **Updating the app keeps all of it** (the layout of earlier versions is kept: same prefs names, keys and Keystore aliases, `AndroidPlatform` header comment). Nothing here is the memory's truth; the graph is.

## 1. Stores (SharedPreferences namespaces via `Platform.store`)

| Namespace | Owner | Holds |
|---|---|---|
| `jarvis_memory` | `MemorySettings` (`core/memory/MemorySettings.kt`) | the connection to Neo4j (mode, MCP url, Aura user/db/url), the Gemini steps of setup, Google emails, keys (labels and rest times), model choices/pins/stats, free-allowance counters, quiet, wake rules, offload-first, the Gemini tray, pending hand-offs, deferred requests, the power lock |
| `jarvis_active` | `ActiveMode` | active mode rules |
| `jarvis_oauth` | `McpOAuth` | Aura sign-in tokens |
| `jarvis_contacts`, `jarvis_identity`, `jarvis_inbox` | contacts, identity, inbox | friends and the encrypted messaging identity |
| `jarvis_languages`, `jarvis_reminders` (legacy) | | languages; the old standing list |
| `agent`, `agent_timed_reminders`, `agent_profile` | `Agent` | pending alarms; timed reminders; visible facts |
| `gemini_bridge` | `GeminiBridge` | parked |
| `jarvis_essentials` | `EssentialsStore` (app) | which settings show on Essentials |
| `jarvis_theme` | `ThemeStore` (`app/Theme.kt`) | the chosen and custom themes |

`MemorySettings.changes` (`Watchable<Int>`) bumps on every write; composables read it through `settings.live()`.

`jarvis_memory` also holds, since [20](20-free-tier-framework.md): `ledger_<provider>|<group>|<model or *>` (the usage ledger's day count and learned limits, compact: `d=<day>,<requests>,<tokens>;l=<rpm>,<rpd>,<tpm>,<itpm>,<tpd>;a=<learned at>`; the minute is in memory only), `kgrp_same_<provider>_<keyId>` (the owner's "same account as"), `kgrp_org_<provider>_<keyId>` (the organisation a refusal named, as a hash) and `kgrp_epoch_<provider>_<keyId>` (bumped when a key's secret is replaced, so its own group starts afresh), and `mgrade_<model>_<role>` (a grade from the eval: `GRADE|prompt hash|date`).

## 2. Secrets (Android Keystore, one key each)

`secrets` keys: `api_key` (the voice model's Gemini key; prefs `jarvis_secure`), `identity_private` (`jarvis_identity`), and every v3 secret (`neo4j_password`, provider keys, each as `secretKey(provider, keyId)`) in prefs `jarvis_secure_v3` as `<key>.iv` / `<key>.ct`, Keystore alias `jarvis_secret_<key>`. A restore on another device reads null (a key must be typed again).

## 3. Files (`filesDir`)

| File | Owner | Holds |
|---|---|---|
| `chats.json` | `Chats` | the index: one `ChatThread` per chat (id, kind, title, times, origin, talk and capture ids, recordedUntil, digestedUntil, unread) (22/2.2) |
| `chat-<id>.json`, `chat-activity.json` | `Chats` | one thread: its details and its lines (role, text, time, uid, digested); only the thread that changed is rewritten. Retention (22/2.4, `Chats.prune`, at start and daily, not tied to the inbox wall): talks and typed chats go 30 days after their last line when memory has what the user said in them; a friend's and the Gemini thread keep 500 lines; activity 14 days and 1,000 lines. `captureId` is set when a thread's talk or typed chat was captured (22/3.6) and `digestedUntil` is the newest line memory has had |
| `conversation.legacy.json` | `Chats` (migration, 22/2.3) | the old single chat, kept after it was split into threads; `conversation.json` is no longer written |
| `working_set.json` | `WorkingSetStore` | the last working-set row with its read time, connection and zone |
| `catalogue.json` | `Catalogue` | titles of every filed item (max 1 MB); since 31/2.1 also each item's home id and kind, a Project's Area (`SERVES`), dates, urgency inputs, a Project's task counts and first open task, a Routine's schedule flag: the skeleton `ParaTree` is built from (319 rows on 2 Dec 2026, cap 5,000) |
| `write_queue.json`, `write_queue_failed.json` | `WriteQueue` | writes waiting; writes set aside after too many refusals; behind the inbox wall only `capture` writes are sent, the rest wait (16/3.3) |
| `journal.json` | `JournalStore` | the last read of the journal (up to 200 entries, `readAt`, the connection they came from); the outbox's entries are not in it |
| `calls.json` | `CallLog` | the last model calls with their prompts (for the Model calls screen) |
| the rolling log (~1 MB) | `AppLog` | Settings > Logs; shared by hand; a line holds at most 80 characters of what was said at DEBUG and only its length at INFO (`JarvisLog.said`, 23/4.1) |
| `talks/talk-<start>.wav` | `AndroidTalkAudio` (`TalkAudio`) | each talk's microphone audio (16 kHz mono WAV), up to 30 days / 1 GB; not written when Settings > Privacy & data > Keep talk recordings is off (24/4.3; also under Every day by default); "Delete recordings now" deletes all (23/3.1) |
| Vosk model | `WakeListener.Models` | the offline phrase model (one-time download) |

**Backup (23/2.1).** None of this goes to Google cloud backup or to another phone: `allowBackup` stays true so the rules apply, and `res/xml/data_extraction_rules.xml` (Android 12+) and `res/xml/backup_rules.xml` (older) exclude every file and preference, `talks/` and `logs/` by name. Nothing relied on backup: the owner's data is in Neo4j and the keys are bound to this phone's Keystore, so a restored copy could not read them anyway (`BackupRulesGuardTest`).

## 4. `MemorySettings` families (key names are internal; use the accessors)

Connection: `connectionMode`, `mcpUrl`, `oauthSignedIn`, `neo4jUrl/User/Database/Password`, `graphConnected/Ready/Layout`, `schemaVersion`, `memoryState`. Gemini setup: `googleEmail(s)` (an email is used only to open Google websites, never sent to a model), `handOffInBrowser`, `connectorAdded`, `geminiTested`, `skillAdded`, backup/convert flags. Keys: `keyEntries`, `activeKey`, `addKey`, `rotateKey`, `restKey`, `keyHealth`, `pingResults`. Models: `chosen`, `pinned`, `autoRanking`, `modelStats`, `custom`, `allowPrivate`, `lastWorking`. Free allowance: `freeCap/Used/HeldUntil/Reserve`. Power: `powerful`, `powerUnlocked`, `unlockPower`, `lockPowerOnce`. Speaking up: `proactive`, `dailyCap`, `minGapMinutes`, `floorHours`, `talkativeness`, `wakeLog`, `senseMarks`, `quietUntil`, `geminiQuotaUntil`. Offload: `offloadFirst`, `waiting` (the tray), `pendingHandOffs`, `deferred`.

## 5. What refreshes when (summary)

| Data | Refreshed | By |
|---|---|---|
| working set | app open (if >5 min), every 15 min if >30 min, after a write, on a wake, after a hand-off check, "Read again" | `refreshWorkingSet` (one graph read, no model) |
| catalogue | with a working-set read when >6 h old | `refreshCatalogueIfStale` |
| word index | when a source changed | `searchHere` |
| write queue | app open, wake, network back, 15-min tick | `flushQueue` |
| key tests and resting keys | app open (`retestResting`), Models screen | `testKey`, `testAllKeys` |
| next wake alarm | any change that affects it (settings, working set, quiet, edit) | `planNextWake` |
| Gemini's changes | only the next working-set read (nothing is pushed) | |

## 6. The graph's vocabulary the code relies on

- Graph (page 14, schema version 3 -> 4 / local DDL version 6 in `41/1.1`): constraints `basics_id`, `talk_id`, `step_id`, `goal_id`, `askwindow_id`, indexes `goal_status`, `askwindow_status`, `want_horizon`, `want_waiting`, `talk_ended`. See [41](41-methodology-redo.md) for `Goal`, `AskWindow`, `WaitingFor`, and updated `WorkingSet` fields (`waiting_for`, `hurdles.ways`, `deadlines.fit`/`horizon`).
- Graph (page 14, 5.4): a `Want` may carry `repeat_every_min` and `repeat_left` (written by `shape.setRepeat`): a reminder nobody answers is planned again until none is left. The wake log keeps `raised_about`/`raised_at` (4.1).
Full layout: [docs/v3/06-para-schema.md](../v3/06-para-schema.md). In one paragraph: containers `Area`, `Project`, `Resource`, and `Archive` (archiving = moving the `IN` edge to the Archive, never deleting); every filed item is a `Note` with one kind (`Task`, `Routine`, `Appointment` also `Want`; `Obstacle`, `Protocol`, `Principle`, `Dynamic`, `Lesson`, `Transaction`, or plain `Note`); the acting layer is `Event` (never edited; `said`, `done`, `partial`, `missed`, `skipped`, ...; a result's key is `<want id>|<date>`), including `journal` (the owner's own entry, private by default, sorted only by Gemini) and `observation` with `kind 'mood'`, `State` (seven slots) and `Move` (`action` remind|coach-toward|check-in|...; `outcome` pending|acted|snoozed|ignored|dismissed|unknown; `due_at`); `Person {id:'me'}` holds the profile; edges `IN`, `ABOUT`, `FROM`, `BLOCKS`, ...; `visibility` normal|private|vault on every node; writers stamp `by` (`phone`, `phone-skill`, `gemini:<version>`).

## Changed by page 09 (journal, Today actions, Wake)

- **09/1.3** done: `Event {type:'journal'}` (title = their words, `mood` list, `source`, `visibility` private|vault, `sorted_at`) and `Event {type:'observation', kind:'mood'}` ABOUT it; see the graph paragraph in section 6 and [09](09-journal-today-screens.md).
- **09/1.5** done: `WorkingSet.unsortedJournal` and `lastJournalMs` (counts and a time only), see [09](09-journal-today-screens.md).
- **09/2.1** done: `journal.json` (above); queue kinds `journal` (an entry; id = the entry's id) and `journal-delete` (a deletion waiting).

## Added by page [10](10-gemini-account-hyper-wake.md)
- `jarvis_active`: `hyper` (true or false). `jarvis_memory`: `journal_ask` (the words and mood of a message waiting for "journal entry?", JSON, or empty). Nothing is stored for Gemini's journal consent: Gemini asks again each conversation. A journal entry's `visibility` is now `private`, `normal` or `vault` ([10](10-gemini-account-hyper-wake.md) 5.1, 6.1, 6.3).

## Added by page [11](11-accounts-and-hyper-fix.md)
- The Accounts area moved screens, not storage: keys, the Google emails, the Aura login and your Jarvis identity are stored where they were ([11](11-accounts-and-hyper-fix.md) 2.3).

- `jarvis_memory`: `gemini_fill` (`off`, `type` or `send`) ([11](11-accounts-and-hyper-fix.md) 3.1).
- `jarvis_memory` (page 14): `gemini_basics_morning` (default on: the first look of the day asks Gemini to refresh the Basics once a day) and `talks_written_until` (the last chat line already written as a Talk; since 22/4.4 only advanced, the per-thread `recordedUntil` in `chats.json` is what is read) and `talk_about` (ids of items a conversation touched, with times, last 100) (14/8), `brief_cooldown_<kind>` (minutes, 0 = never blocks; defaults 60, 180, 360), `brief_last_<kind>` (the last result with its time), `brief_runs` (the last 30 runs, 14/7.5) and `working_gap_minutes` (default 45: how long after "I'm working on it" the check-in comes, 14/5.3) and `basics_requested_at` (epoch ms of the last request; the chat says "Basics refreshed ..." when the record turns out newer, then it is reset). The working set's row now also holds `basics_ms`, `basics_by`, `basics_payload` ([14](14-conversation-and-context.md) 3.1).

## Added by page [21](21-phone-copy-and-change-log.md)
- Files: `phone_copy.json` (the base: row, readAt, connection, tz, sync version; replaces `working_set.json`, which is read once and deleted) and `phone_changes.json` (the change log). Queue kind `phone-change` leaves the queue behind the wall. Neo4j: `:PhoneChange` nodes and one `:PhoneSync {id:'phone'}`; schema version 5.

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 2
- The saved working-set row (`phone_copy.json`) now holds more columns (deadline schedule fields, routine rules, `c_*` contract counts, a Move's `window_ms`); a copy saved before them reads as before (no contract line until the next read). Nothing new is stored on the phone.

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 3
- `jarvis_memory`: `speak_ledger` (the ledger of what was raised, JSON rows with one-letter keys, 14 days, at most 400, 30/3.2), `idle_look` (`fingerprint|time` of the last silent regular look, 30/3.4), `speak_budget` (default 6, 0 none), `voice_from_urgency` (default 2), `batch_window_min` (default 20) and `batch_max_items` (default 3). Nothing here is written to the graph; clearing the app's data starts the ledger over. Step 4 and 5 add (30/4 and 30/5): `morning_day` and `daily_notice_day` (the local day of the last morning brief and of the one daily notice), `overdue_asked` (hard deadlines a brief already asked about), `climb_later` (a card's "later": item to the time it returns), `hand_off_started_at`, `gemini_card_notes`, `lapsed_seen` (steps already counted lapsed), `meeting_signal` (default off) and, in the active-mode store, `quiet_hours` and `evening_look_back` (now on by default), `evening_minute` (30) and `rhythm_reset` (the one-time version flag).

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 6 and 7

- `jarvis_memory` gains `wake_tally` (`day=woke,silent,requests`, 14 days, 30/6.2), `lapsed_sent` and `spoke_sent` (the keys already told to Gemini, 30/7.3). The change log holds `spoke` and `lapsed` entries (bookkeeping, pruned after 14 days, never counted as waiting).

## 31 additions (structure)

- Setting `stuck_kept` (`MemorySettings.stuckKept`/`setStuckKept`, 31/1.2): the items whose Stuck card was kept, with the time the silence ends (7 days); past ones are forgotten. Local only, never written to the graph.
- `phone_changes.json` can hold `note` entries with `values.op` (`terminate`, `retire`, `pause`, `convert`, `move`, `rename`, `drop`, `only_reminder`, `move_date`), `values.to` and `values.ids` (31/2.3): a reorganise request whose exact words are in the Capture it names (transport Capture, settled when Gemini files the Capture). `Overlay` shows the op at once; `ParaTree.waitingOps` reads them.
- The first build of the structure per catalogue read logs its row counts (`JarvisLog` tag `Para`).
- Settings (31/6.4): `reviews_off` (the review kinds switched off), `review_weekly_at` (the minute of Sunday the weekly review opens, default 18:00), `review_handled` (the review occurrences handed to Gemini, `key=time`, the last 60) and `review_not_now` (per occurrence the count of Not now and the day of the last, the last 60). Local only. The catalogue copy (`catalogue.json`) gained the goal fields `horizon`, `target_ms`, `measure`, `unit`, `target_value`, `current_value`, `advances_ids`, `reviewed_ms` and `review_every_days` (31/6.2); a copy without them reads as no goals. The ledger can hold digest rows of origin `REVIEW` (31/6.4): one a day per open review, never a strike, never in the day's budget.
- `horizon.json` (`local/Horizon.kt`, 31/3.1): the one read of the plan-ahead engine, kept like the catalogue: every active routine with its schedule fields and its done count and last day over 60 days, the pending steps and reminders of 14 days, the appointments of 14 days (ids, titles and times; never the vault; a private item is left out of a third party's view). Read again when older than an hour or from another database (`Memory.refreshHorizonIfStale`), after every working-set read. The catalogue's entries gained `principle_kind` (31/6.1).
- Settings (31/3): `load_cap_weekday` (8) and `load_cap_weekend` (6), the daily load cap in points; `suggest_off` (the suggestion rules switched off, by key), `suggest_not_now` (how often each suggestion was answered Not now) and `suggest_muted` (the suggestions muted for 30 days, with the time the mute ends; past ones are forgotten). All local, never written to the graph.
- The ledger (30/3.2) can hold digest rows of origin `SUGGESTION` (31/3.4): one a day per suggestion, kept for the digest, never a strike and never in the day's budget.
- `phone_changes.json` `note` entries also carry the ops `reschedule` (`values.to` the ISO weekdays, `win_start`, `win_end`) and `move_step` (`values.step` the Move id) from the what-if (31/3.3).

## Added by page [31](31-routines-para-and-goal-horizons.md) (skill 13)

Graph fields (written by Gemini only): routine `target_per_period`, `period`, `days_allowed`, `every_days`, `every_from`, `on_miss`, `pause_until`, `ends_on`; result Event key `<want id>|<day>` with `count`; `waiting_on 'paused'` with `wake_at` for a pause; Event `transition` with `group` (the reorg entry id) and `was` (JSON) as the undo snapshot. Phone: `PhoneChange` kind `reorg` with values `op`, `to`, `cascade`, `ids`, `count`, `why`, `group`; result entries gain `for_date` and `count`.

## Added by page 40 (40/4.1 and 4.2)
- `jarvis_memory`: `ask_from`, `ask_to`, `ask_per_day`, `ask_per_go` (the local ask-window fallback, used only while the graph holds no `AskWindow`), `neglect` (the neglect store, JSON, entries untouched for 120 days dropped, 100 at most), `neglect_threshold` (default 3, 2 to 10), `neglect_start` (the day counting began), `postponed_seen` (`later` changes already counted as push backs), `neglect_sent` and `neglect_sent_at` (the signature and time of the last Hand over neglect request). Nothing here is written to the graph.
