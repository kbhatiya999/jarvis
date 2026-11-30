# 2. Memory and routing

`memory/Memory.kt` (about 1,750 lines) is the hub. It is large; this is its map. Names, not line numbers, because lines drift.

## 1. `Memory.kt` map

| Section (function names) | Does |
|---|---|
| fields: `settings`, `queue`, `workingSet`, `catalogue`, `oauth`, `callLog`, `handOffHost`, `proactiveHost`, `confirmer`, `runLock` | construction; `settings.lockPowerOnce()` runs here; `graph` is chosen per call from `settings.connectionMode` (Query API or MCP) |
| `routeFor`, `input(source, taskClass)`, `usableProviders`, `fallbackOrder` | builds `RouteInput` and the ordered model list |
| `ask`, `askAsync`, `askNow`, `capture` | the front door (see [01](01-architecture.md) flow); `capture(text, source, idWhenQueued)` writes the user's words as a raw `Event` first |
| `editFirst`, `act`, `applyCalls`, `editNow`, `tick`, `later`, `cancelReminder`, `patchPlanned`, `dropPlanned`, `patchReported`, `replied` | the **edit lane** driver and the same writes for a tap (see [03](03-skill-and-prompts.md), [09](09-journal-today-screens.md)) |
| `journal`, `journalBlocker`, `refreshJournal`, `journalOpened`, `deleteJournal`, `sortJournalInGemini`, `journalEntries`; `showScreen`, `screenRequest`, `screenRequestHandled` | the journal and the screen request (no model; see [09](09-journal-today-screens.md)) |
| `attempt`, `runLocal`, `escalate`, `answered`, `routeCaption` | the classic skill run on the phone: route, run, move to the next model on failure, escalate quick -> deep |
| `offload`, `handOff`, `defer`, `copyWaiting`, `openGemini`, `askGeminiNowAsync`, `remindTray`, `dropWaiting`, `sortInGemini` | the Gemini tray (section 8) |
| `refreshWorkingSet`, `refreshIfStale`, `refreshCatalogueIfStale`, `searchHere`, `knownFor`, `voiceContext`, `flushQueue`, `onNetworkBack`, `onAppOpened` | caches (section 6) |
| `planNextWake`, `wake`, `runWake`, `talkEnded`, `undelivered`, `replyFromNotification`, `senseChanged`, `lookAroundNow` | speaking up unasked (section 9) |
| `quietFor`, `clearQuiet`, `quietUntilLocal`, `setQuietUntil` | "quiet" (a time before which Jarvis does not speak up on its own) |
| `conversationEnded`, `digest` | keeping what a voice conversation said (section 10) |
| `askFromVoice` | the voice model's `ask_jarvis` |
| `startSignIn/finishSignIn/signOut`, `checkGraph`, `setUpGraph`, `upgradeSchema` | Aura login and database setup |
| `exportAsync`, `backupAsync`, `eraseAsync`, `planConvert`, `runConvertAsync`, `conversionChecksAsync`, ... | moving an earlier-layout memory into the PARA layout (one-off tools) |
| `testKey`, `testAllKeys`, `retestResting`, `testModel`, `noteKeyWorked`, `noteKeyFailed` | key tests and health |

Result type `Answer` (top of the file): `Replied(text, wrote)`, `HandedOff(note)`, `HandOffCard(prompt)`, `UseVoice(reason)`, `Deferred(reason)`, `Failed(message)`. `Source` is `VOICE | TEXT | WAKE | NOTIFICATION`; `RunKind` is `QUICK | DEEP | WAKE`; `TaskClass` is `LIGHT | HEAVY`.

## 2. The router (`memory/Router.kt`, a pure function; first match wins)

`RouteInput`: source, needsMemory, taskClass, `toggle` (= `settings.powerful`, "Everything on this phone"), keys, Neo4j configured/reachable, Gemini quota hit, the ticked model lists.

1. no memory needed -> `VoiceOnly`; phone offline -> `Defer`.
2. **toggle off (the default, locked)**: only **Gemini keys** may be used; LIGHT -> `Local` on Gemini (`HandOff` if no Gemini model is usable); **HEAVY -> `HandOff`** unless the source is a wake (a wake runs deep work locally on Gemini).
3. **toggle on**: every provider with a key may be used; never hands off; nothing usable -> `Defer`.
4. Neo4j not configured or unreachable: a `Local` pick becomes `HandOff` (toggle off) or `VoiceOnly` (toggle on, or a wake).

`Memory.input` fills it: `toggle = settings.powerful`. **"Everything on this phone" is locked** (greyed out, off, unlocked with the code in `POWER_CODE`, see `MemorySettings.unlockPower`). With offload-first on, the router is only reached for non-edit paths (wake, unlocked power, offload-first off); typed requests go through the edit lane first.

## 3. Models, providers, keys

- `LlmProvider.kt`: `Provider` = GEMINI, GROQ, OPENROUTER, NVIDIA (all OpenAI-style chat completions with tool calls through `OpenAiCompatClient`); `thirdParty` marks Groq/OpenRouter/NVIDIA (privacy rules); `perModelLimit` false for OpenRouter and NVIDIA (one shared allowance).
- `ModelCatalog.kt`: `ModelOption(provider, id, label, roles, tier, date, curated, preview, capable)`; roles `LIGHT | HEAVY | ROUTER | VOICE`. The **curated** flag marks the default list (models that tend to answer); `suggested()`/`first()` put curated first. Model ids are data and change often: do not copy them elsewhere.
- Ranking: `ModelRanker.kt` and `ModelStats.kt` score each model from what the phone has seen (real requests and key tests); `settings.autoRanking` (default on), `pinned(c)`, `chosen(c)` (the ticked lists), `ranked(c, now, background)`. `Memory.fallbackOrder(c, background)` is the order tried; a wake uses `background = true`, which leaves the free allowance's reserve alone.
- Keys: up to `MAX_KEYS = 5` per provider, each named; the secret is in the Keystore (`secretKey(p, id)`), the entry in prefs. One key is in use; when one is out of limit (`noteKeyFailed` -> `restKey` until the daily reset, 60 s for a per-minute limit, 24 h when refused) `rotateKey` moves to the next. `keyHealth`, `pingResults`, `KeyPing.kt` back the key cards.
- Free limits: OpenRouter's free models share `FREE_DAILY_REQUESTS = 50` per account a day (`freeCap`, `freeUsed`, `freeReserve = cap/2` kept for the person's own requests); `providerGreyedOut` greys it while the cap is that small. Gemini quota hit pauses Gemini for 30 min (`geminiQuotaUntil`, `QUOTA_PAUSE_MS`).
- Privacy: `settings.allowPrivate(provider)`; third-party providers never see `vault`, and `private` only when allowed (`GraphPolicy`, `EditCandidates`, the third-party notice in the prompt).

## 4. Graph access

- `GraphStore` (`Neo4jClient.kt`): `run(statement, params, write)` -> `QueryResult(fields, rows, counters)`. Two implementations, chosen by `settings.connectionMode`: `Neo4jClient` (Aura **Query API**, database user + password) and `McpGraph` (Aura's hosted **MCP server**, signed in with `McpOAuth`; no counters, datetimes must be `toString`'d, so a write is proven only by the rows it returns).
- Failures are `GraphException(message, unreachable, signedOut)`; `unreachable` drives queueing and `graphDownAt` (retry after 2 min).
- `connectionKey()` names the database (`mcp:<url>` or `api:<url>/<db>`); the working set and catalogue are only trusted when read from the same key.
- Schema: `MemorySchema` sets a database up (constraints incl. unique `id` per label, indexes, the full-text index `content_text`, the Archive, seven State slots, the profile node), idempotent; `IntegrityChecks` are the 25 checks of [06-para-schema](../v3/06-para-schema.md). **Aura Free has one instance**: "a new empty database" means deleting the only one; back up first (`MemoryErase` has the gates).
- `GraphTools.kt` gives a model three tools (`get-schema`, `read-cypher`, `write-cypher`) over a `GraphStore`: one statement per call; a read that writes is refused (a text-level `Cypher` check, and the server refuses a write sent as a read); bulk deletes are confirmed through `Memory.confirmer` (typed requests only); results are cut at 12,000 characters; `lastReason` is what the person is shown for a write. These are guards against a careless model, not a security boundary.

## 5. The classic skill run (`SkillRuntime.kt`)

`runtime.run(request, model, nowLocal, history, maxCalls, kind, known, ...)`: builds the system prompt with `SkillText.build` (lane by kind), offers graph tools plus the phone's own (`PhoneTools`: `escalate` for QUICK; `speak`/`stay_quiet` for WAKE; `quiet_until` and `search_here` for all), loops tool calls. Budgets: QUICK 8, DEEP 12, WAKE 6 graph calls (`Memory.QUICK_CALLS` etc.). A tool error goes back once; a second in a row ends the run. `RunResult` carries text, calls, wrote, escalation, spoken/quiet (wake), saved reasons, quietUntil, outOfCalls. Timeouts: LIGHT 45 s, HEAVY 90 s. Used by: `runLocal` (typed), `runWake`, `digest`.

## 6. Caches and when they refresh

| Cache | Built by | Refreshed when |
|---|---|---|
| **Working set** (`local/WorkingSet.kt`, `working_set.json`): one read-only Cypher (`WorkingSetReader.QUERY`) giving profile, planned talks (`Move`s and `next_nudge_at`, from -1 day to +2), appointments, today's routines with whether reported, deadlines (3 days), hurdles, outcomes and talks (2 days), what was said lately, unsorted counts, State slots, which skill version Gemini last wrote with | `refreshWorkingSet()` (one graph read, **no model request**) | app open if older than 5 min (`onAppOpened`); `refreshIfStale(30 min)` from the background tick (`RelayPollWorker`, every 15 min) and elsewhere; after any phone run that wrote; after an edit-lane write; on every wake; after a Gemini hand-off check; "Read again" on Today |
| **Catalogue** (`local/Catalogue.kt`, `catalogue.json`): titles of every filed item and Area (never `vault`) | `refreshCatalogueIfStale` after a working-set read | when older than 6 h or the database changed |
| **Word index** (`local/WordIndex.kt`, memory only): typo-tolerant search over catalogue + working set + chat + waiting words | rebuilt lazily when any source changed | `Memory.searchHere(words)`; the model's `search_here`; the chat search box |
| **Write queue** (`local/WriteQueue.kt`, `write_queue.json`): writes that could not be sent | `QueuedWrite(id, kind, statement, params, at, attempts)` | `flush` on app open, on every wake, when the network is back, on the background tick; a write refused too often is set aside in `write_queue_failed.json`; a copy that "already exists with label" (same ids) counts as sent |

`workingSet.value` can be patched in memory (`patchPlanned`, `dropPlanned`) so Today shows an edit at once; the persisted row is only replaced by the next real read. Nothing pushes Gemini's changes to the phone: they appear at the next read.

Direct writes with no model: `Capture.said` (raw words, `MERGE` by id), `ProfileWrites.timezone`, `SenseWriter` (State slots and observations), and the edit lane's `Templates` ([03](03-skill-and-prompts.md)).

## 7. Capturing the user's words

`capture` writes an `Event {type:'said', by:'phone', channel}` before a model runs on a typed or voice request (a secret-shaped text is replaced by a withheld marker, `MemoryConvert.secretShaped`). It returns the id (or null when the write had to wait in the queue, unless `idWhenQueued`). The skill files what it derives `FROM` that Event. Small talk answered by the edit lane is not captured; a request that changes something or is offloaded is.

## 8. The Gemini tray (offload)

- `offload(text, source, why, saved, captured)` -> `settings.addWaiting(TrayItem(...))` and, for typed, an `Answer.HandOffCard(bundle)` plus a card in the chat; for voice, `copyWaiting(false)` and an "Open Gemini" notification.
- One tap sends everything waiting as one bundle (`HandOff.bundle`: one item is exactly the old single prompt, several are a numbered list under one `@jarvis`; at most 8 items / 12,000 characters, the rest wait). `copyWaiting` copies, opens Gemini (`HandOffHost.openGemini` / `handOff`), records `PendingHandOff`s and plans a follow-up wake. There is **no documented way to open Gemini with text already in the chat**: the user pastes and sends in a Task chat.
- Staying on top of it: `checkHandOffs` (app open) reads the graph for `Event`s not written by the phone since the paste and says what appeared, or after 20 min asks whether the paste happened; `remindTray` puts the waiting bundle in front of the user again on each app open; `sortInGemini` adds the standing "sort what was captured" request; `dropWaiting` removes one.
- `settings.offloadFirst` (default on; Essentials "Offload to Gemini first"): off means the classic path (phone models answer, Gemini offered for deep ones).

## 9. Speaking up unasked (`memory/Wake.kt`)

- `WakePlanner.next(...)` is pure: candidates are planned talks (`Intention`s, due from `OVERDUE_GRACE` 12 h ago), follow-up, retry, the regular look (floor, default every 3 h), evening look-back (if set) and the morning look (first look after quiet hours); pushed later by the limits that are ON (all off by default, [12](12-speaking-limits.md)): quiet hours (`HourRange`s), the wait between talks (`WakeRules.minGapMs`, from `ActiveMode.cooldownSeconds`; it grows after ignored talks, `ignoredInARow`) and tomorrow when a daily limit is spent; always past `quietUntil`, Gemini quota and `WAKE_LOOP_GUARD_MS` (5 min, a loop guard between wakes, not a speaking limit). Steps whose reminder is on an exact timer are skipped (`exactMoveIds`). `planNextWake()` arms ONE exact alarm (`wake:next`, `WakeFeature.TIMER`).
- `Memory.wake(plan)` (under `runLock`): update the wake log, flush the queue, re-read the working set, night sort (only with powerful models on, on the charger and Wi-Fi), `mustStayQuiet` checks, drop a planned talk that moved or was cleared, then `runWake` (a model on the **WAKE lane**, tools `speak`/`stay_quiet`); a talk that cannot be spoken is retried with the same words (`pendingTalk`, `RETRY`), not by asking a model again. The result is an `Outcome.Speak` handed to the platform `Output`.
- Planned talks are created by model runs (the phone's or Gemini's) as `Move`s plus `Want.next_nudge_at`; the edit lane writes them directly with templates. **A reminder from the edit lane is also an exact phone timer** (`TimedReminders.armForStep`, [12](12-speaking-limits.md) 4.1): the timer speaks it at its time whatever the limits are; the planned step stays in memory for Today and Gemini and the planner leaves it alone.

## 10. Digest

When a voice conversation ends (`conversationEnded`), a background `digest()` runs the quick side over the undigested transcript (last 6,000 characters) to keep what memory should hold; the lines are marked digested and old ones trimmed after 30 days.

## 11. Constants worth knowing

LIGHT 45 s, HEAVY 90 s, edit lane 30 s; `QUICK_CALLS` 8, `DEEP_CALLS` 12, `WAKE_CALLS` 6; `EDIT_HISTORY` 4 chat lines; `GRAPH_RETRY_MS` 2 min; `QUOTA_PAUSE_MS` 30 min; `DEFER_MAX_AGE_MS` 24 h; `HANDOFF_WAIT_MS` 20 min; `KEY_LIMIT_REST_MS` 60 s, `KEY_REFUSED_REST_MS` 24 h; `MAX_KEYS` 5; `FREE_DAILY_REQUESTS` 50; `BUNDLE_MAX_ITEMS` 8, `BUNDLE_MAX_CHARS` 12,000; `Catalogue.MAX_AGE_MS` 6 h.

## Changed by page 09 (journal, Today actions, Wake)

- **09/1.5** done: the working set also carries `unsortedJournal` and `lastJournalMs` (counts only; the phone's night sort ignores them), see [09](09-journal-today-screens.md).
- **09/2.2** done: `journal`, `journalBlocker`, `refreshJournal`, `journalOpened`, `deleteJournal`, `sortJournalInGemini` and the `journalEntries` watchable; the one sender `TemplateSender`; see [09](09-journal-today-screens.md).
- **09/2.3** done: `screenRequest`, `showScreen`, `screenRequestHandled`; names in `core/Screens.kt`.
- **09/2.6** done: `applyCalls` is the one place changes are made; `act` is the model path, `editNow` (with `tick`, `later`, `cancelReminder`) the tap path; `patchReported`; see [09](09-journal-today-screens.md).
