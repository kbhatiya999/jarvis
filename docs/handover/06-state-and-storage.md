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

## 2. Secrets (Android Keystore, one key each)

`secrets` keys: `api_key` (the voice model's Gemini key; prefs `jarvis_secure`), `identity_private` (`jarvis_identity`), and every v3 secret (`neo4j_password`, provider keys, each as `secretKey(provider, keyId)`) in prefs `jarvis_secure_v3` as `<key>.iv` / `<key>.ct`, Keystore alias `jarvis_secret_<key>`. A restore on another device reads null (a key must be typed again).

## 3. Files (`filesDir`)

| File | Owner | Holds |
|---|---|---|
| `conversation.json` | `Conversation` | the chat lines (thread, uid, digested flag) |
| `working_set.json` | `WorkingSetStore` | the last working-set row with its read time, connection and zone |
| `catalogue.json` | `Catalogue` | titles of every filed item (max 1 MB) |
| `write_queue.json`, `write_queue_failed.json` | `WriteQueue` | writes waiting; writes set aside after too many refusals |
| `journal.json` | `JournalStore` | the last read of the journal (up to 200 entries, `readAt`, the connection they came from); the outbox's entries are not in it |
| `calls.json` | `CallLog` | the last model calls with their prompts (for the Model calls screen) |
| the rolling log (~1 MB) | `AppLog` | Settings > Logs; shared by hand |
| Vosk model | `WakeListener.Models` | the offline phrase model (one-time download) |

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
