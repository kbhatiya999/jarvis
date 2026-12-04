# Android thin client: architecture

Status: **designed 2026-11-27; delivery steps 2 to 4 built 2026-11-28** (what exists, what differs from this design and
what is verified: section 14). Sections 1 to 13 are the design as written; where the code differs, section 14 says so.
Parent: [00-spec.md](00-spec.md). The skill it runs: [02-jarvis-skill.md](02-jarvis-skill.md). Constraints from `AGENTS.md`:
Android only; new logic goes in `shared/commonMain` without Android-only APIs so the iOS targets keep compiling; no iOS UI or wiring.

## 1. What "thin" means

The phone holds **no model of the person and no business logic about the person**. The graph holds the model; the
skill holds the behaviour. The app does six jobs:

1. **Capture**: voice (Gemini Live), typed text, alarms, notifications.
2. **Route**: decide where this request runs.
3. **Run** the skill locally when the route says so (LLM provider + Neo4j client).
4. **Hand off** to the Gemini app when the route says so.
5. **Schedule**: wake itself at times the graph names (`next_action_at`, `next_nudge_at`).
6. **Show every decision with its reason** (Charter H1): a line in the chat for each plan, check, hold.

Everything else (what to say, when to speak, what to remember) is the skill's job, in whichever runtime it runs.

## 2. Building blocks and where they live

| Block | New or existing | Module | Notes |
|---|---|---|---|
| Gemini Live voice (`LiveSession`, `VoiceChatService`, wake listeners, active mode) | existing, kept | `shared` + `app` | the always-on basic path; model constant `models/gemini-3.8-live` today |
| `Tools` function declarations | existing, extended | `shared` | add one function, **`ask_jarvis(request)`**, which routes (section 4) |
| `Agent` + `AgentAndroid` (exact alarms, journal, idempotency) | existing, kept | `shared` + `app` | fires wake-ups; gains a source: times read from the graph |
| **`Router`** | new | `shared/commonMain` | pure function, unit-tested |
| **`ModelCatalog`** | new | `shared/commonMain` | build-time list of model options per provider (section 3) |
| **`LlmProvider`** (one OpenAI-compatible chat client with tool calling) | new | `shared/commonMain` (Ktor) | Gemini API, Groq, OpenRouter differ by base URL, key and model id |
| **`SkillRuntime`** | new | `shared/commonMain` | builds the prompt from the skill text and profile, runs the tool loop |
| **`Neo4jClient`** | new | `shared/commonMain` (Ktor) | tools `get-schema`, `read-cypher`, `write-cypher` (section 5) |
| **`HandOff`** | new | `shared` (prompt) + `app` (clipboard, intent) | reuses the existing `copyText` helper |
| Settings screens (providers, toggle, models, Neo4j) | new | `app` | section 7 |
| `Relay` / `Contacts` (ntfy Jarvis-to-Jarvis) | existing, untouched | `shared` | not part of v3 (spec Q9) |

New logic stays in `commonMain` and uses Ktor, which `shared` already depends on for the relay and Live API, so no
Android-only API enters shared.

## 3. Providers and the model catalogue

### 3.1 Providers

| Provider | Used for | Always available? | Needs |
|---|---|---|---|
| **Gemini** | Live voice; text models for light skill work; "other Gemini models" for the router | **yes** (same API key the app already needs) | Gemini API key |
| **Groq** | fast open models for local skill work | only with the toggle ON | Groq key |
| **OpenRouter** | many models behind one key, for heavy local skill work | only with the toggle ON | OpenRouter key |

All three text paths speak the **OpenAI-compatible chat-completions style with tool calling**, so one client serves
them: Groq `https://api.groq.com/openai/v1`, OpenRouter `https://openrouter.ai/api/v1`, and Gemini's OpenAI-compatible
endpoint. (Endpoint paths and Gemini's compatibility layer are from general knowledge; **verify each before building**.)
Voice stays on the Gemini Live WebSocket API and is not part of this client.

### 3.2 The catalogue (build-time dropdowns)

A Kotlin list compiled into the app:

```kotlin
data class ModelOption(
    val provider: Provider,      // GEMINI | GROQ | OPENROUTER
    val id: String,              // the provider's model id, passed through unchanged
    val label: String,           // shown in the dropdown
    val roles: Set<Role>,        // LIGHT, HEAVY, ROUTER (classify), VOICE
    val tier: Tier,              // FREE or PAID, so the UI can warn
)
```

- **Checkboxes, not dropdowns** (Settings, Models): every model is one row with a **Light** and a **Heavy** checkbox, grouped by provider and listed **newest first** within each. The first ticked model
  whose provider is usable (a key, and powerful models on for Groq and OpenRouter) answers; if it fails the next ticked one does; **nothing unticked is ever used**, and with nothing ticked the catalogue's
  first suggestion runs. Until the person ticks or unticks anything, each kind of request has the models *suggested* for it (`ModelOption.roles`), and "Suggested light/heavy" goes back to them. Paid models are
  never suggested. Under each model the screen shows the result of the last key test for it.
- **"Add my own model"**: a text field per provider. The name is stored on the phone, appears in that provider's
  group, and is passed through unchanged. If the provider rejects it, the app says so and moves to the next ticked model.
  User-added names carry no role: they can be ticked for either kind of request.
- The default list is **edited by hand per release** and a build step warns when an id is unknown to the provider
  (spec Q10). **No model ids are fixed in this doc**: ids change often; the one existing constant is the Live voice model.
- Selected models and custom names are plain preferences (not secrets). Keys are secrets.

## 4. The router: light first, the model escalates (rewritten 2026-11-28)

There is **no classifier** any more: no command words, no keyword rules, no small-model guess (kb: "there are no commands";
understanding is the models' job). `Router.route(RouteInput)` in `commonMain` only decides **where** a run can happen, from facts:

| Input | Values |
|---|---|
| `source` | voice, text, wake, notification |
| `taskClass` | light (the quick side) or heavy (the deep side) |
| `toggle` | "Run everything on this phone" on or off |
| `keys`, `chosen` | which provider keys exist; which models are ticked for light and heavy |
| `neo4jConfigured`, `neo4jReachable` | a login exists; the last call did not fail to connect in the last 2 minutes |
| `geminiQuotaHit` | Gemini's free limit was hit in the last 30 minutes |

Outputs: `Local(model)`, `HandOff`, `VoiceOnly` (no memory), `Defer(reason)` (waits, nothing saved). Toggle on never hands off; toggle
off never calls Groq or OpenRouter.

**How a request runs** (`Memory.ask`):

1. **Capture.** The user's own words are written as `Event {type:'said', by:'phone'}` before any model runs (secret-shaped text becomes
   `[secret withheld]`). Offline, the write waits in the outbox (section 15). The Event's id goes to the model as YOUR WORDS.
2. **Quick side.** A ticked light model runs the skill (`RunKind.QUICK`, 8 graph calls) with what the phone already knows. Its first
   decision is whether this needs the deep side; if so it calls `escalate(reason)` before reading widely.
3. **Deep side,** only on escalation (or when the quick run used all its calls without writing): a ticked heavy model on the phone
   (`RunKind.DEEP`, 12 calls) when the toggle is on, else a hand-off to the Gemini app. Either way it carries "already saved: …" from the
   quick run so nothing is written twice.
4. A **spoken** request never waits for the deep side: Jarvis says it will think it through, the deep run (or the hand-off) happens in the
   background, and the answer comes back as a spoken follow-up or a notification. After a hand-off to Gemini, a follow-up wake 30 minutes
   later looks for Gemini's writes (`by` starts with `gemini:`) and says what changed.

The settings screen's "What happens to a request" shows the route for each source from the same function.

## 5. Running the skill locally

```
SkillRuntime.run(request, model):
  system = skillText + profile (cached from the last read; refresh each session)
  loop (max N tool rounds, N from the call budget):
      reply = LlmProvider.chat(model, system, history, tools=[get-schema, read-cypher, write-cypher])
      if reply has tool calls: execute each via Neo4jClient, append results, continue
      else: return reply text
  every autonomous decision is logged to the chat with its reason (H1)
```

- **Same skill text and tool names as Gemini** ([02-jarvis-skill.md](02-jarvis-skill.md) section 7). Source of the text:
  spec Q2 (default: a `:JarvisConfig` node in the graph, read at start and cached).
- **`Neo4jClient`** talks to Aura over HTTPS using the **Query API** (a `POST` of `{statement, parameters}` with basic
  auth; **unverified on Aura Free, verify in delivery step 2**). The alternative is the Aura MCP endpoint, which needs an
  OAuth client with dynamic registration on Android; heavier, so the second choice. Credentials live in the platform
  secrets store, never in logs (the existing log masking covers keys, emails and addresses).
- **Guardrails in the client**, independent of the model: `read-cypher` refuses write clauses; one statement per call;
  results are size-capped; a statement matching a destructive pattern (`DETACH DELETE`, `DROP`, bulk `SET` without a
  `WHERE`) needs an explicit user confirmation (spec Q7); `vault` content is never sent to a third-party provider (Q5).
- **Transparency:** each write shows the model's stated reason as a `decision` line in the chat, as the existing
  `Agent.decision` does for timed reminders.

## 6. Hand-off

Steps when the route is `HandOff`:

1. Build the prompt ([02-jarvis-skill.md](02-jarvis-skill.md) section 6): `@jarvis <request>` plus a one-line context.
2. Put it on the clipboard (existing `copyText`).
3. Open the Gemini app (a launch intent for its package; fall back to `https://gemini.google.com/app`). The package id
   and deep link are **to verify on a device**; an in-app message tells the user to open **Task** mode and paste.
4. Leave a **pending hand-off** record locally (request, time) so the app can ask later "did Gemini finish?".

There is **no return channel**. After the user is back in the app, or at the next alarm, the app **re-reads the graph**
and shows what changed (new Events and Moves, updated `next_action_at`). This is why the graph, not a message, is the
sync point (spec D10, spec Q11).

The toggle ON removes this path entirely.

## 7. Self-wake (rewritten 2026-11-28; replaces "Scheduler")

Nothing external triggers Jarvis: it keeps its own state, wakes itself, thinks, acts, and chooses its next wake. The agent framework's
exact alarms (`AlarmScheduler`, re-armed after reboot, handled once) carry **one** timer, `wake:next`, owned by `WakeFeature`.

**When it wakes** (`WakePlanner.next`, pure and unit-tested):
- the earliest **planned talk**: a pending `Move.due_at`, or a want's `next_nudge_at`, from the working set (overdue up to 12 h is still raised);
- a **follow-up** after a hand-off, or one **retry** 15 minutes after a talk that could not be delivered;
- otherwise a **regular look** every 3 hours; the first one after quiet hours is the **morning** look;
- with the toggle on, a **night sort** at 2:30 when 15 or more things are unsorted or the oldest is more than 2 days old.

Then (all limits are OFF by default since handover page 12; this is what each does when switched on) moved out of **quiet hours** (Active mode, Speaking up: a list of any number of hour ranges, from an hour to an hour, one running through midnight if it ends earlier than it starts; the default is the one range 11 pm to 7 am, the switch turns them all off, and a range whose start equals its end covers nothing), past a "be quiet until" the person asked for, past a used-up free quota, never closer
than 5 minutes to the last wake (a loop guard), after the wait between talks when one is set, and to tomorrow once a daily limit (none by default) is reached.

**On a wake** (an expedited WorkManager job, because a model call outlasts a broadcast): read the working set again; check it may speak
(`mustStayQuiet`: off, quiet-until, quiet hours, daily cap, the gap after the last talk, quota); check a planned talk still stands (Gemini may
have moved or finished it; then no model is even asked); run a **light wake turn** (`RunKind.WAKE`, 6 calls) with the situation in plain
words. It ends in `speak(text)` or `stay_quiet(reason)`; both are logged. A night sort runs on the deep side and only on the charger and Wi-Fi.

**Delivering a talk** (Android 14 will not start the microphone service from the background):
1. Active mode is running and it is a good moment (not Do Not Disturb, not silent, not ringing, not locked unless allowed; a **call** holds it back only if the person turns off "Speak up during calls", which is **on by default**) → a **voice
   conversation** Jarvis starts. It listens 20 s for an answer; each decision goes to `ask_jarvis` and is written by the skill.
2. Otherwise, if Jarvis is the default assistant or the AppWatcher accessibility service is on → the talk screen is started from the
   background (`TalkActivity`), which may start voice (a system exemption; **not verified on the phone**).
3. Otherwise a **notification** with Talk and an inline **Reply**; the reply runs in the background and its answer comes back as a
   notification; a reply that needs the deep side gets "Copy for Gemini".

**Engagement** (charter G1): when a talk ends the phone records the outcome on the talk's Move (`ignored` when nobody answered; the skill's
own outcome when they talked); after two ignored talks in a row the gap after speaking doubles, up to eight times; an answer resets it.

## 8. Settings (new screens)

| Screen | Controls |
|---|---|
| **Providers** | Gemini key (existing), Groq key, OpenRouter key; each with a "test" button |
| **Models** | dropdown per role (voice, light, heavy); per provider an "add my own model name" field; shows FREE or PAID |
| **Powerful models** | the toggle; one sentence on what it does ("everything runs on this phone; Groq and OpenRouter are used; nothing is handed to the Gemini app") and the privacy note (spec Q5) |
| **Memory (Neo4j)** | Aura URL, user, password; "test connection"; the skill source |
| **Gemini hand-off** | what is copied (preview), how to open the Gemini app in Task mode |
| existing | active mode, languages, contacts, logs, self-check |

Removed: **Connect Gemini** (the bridge link screen).

## 9. Data on the phone (rewritten 2026-11-28)

Neo4j stays the **one long-term memory**, shared with Gemini's Jarvis. The phone keeps only small, fast memories it can rebuild, plus
what only a phone can have.

| Data | File / store | Lifetime | Notes |
|---|---|---|---|
| API keys, Neo4j password, OAuth tokens | secrets store (Keystore) | until changed | never logged |
| settings, ticked models, key health, wake log, sense marks | preferences | local | |
| **outbox** of the phone's own writes | `write_queue.json`, `write_queue_failed.json` | until the graph returns the id | captured words, outcomes, sensed State, digests; MERGE by id, so sending twice is harmless; set aside after 8 refusals |
| **working set** | `working_set.json` | read again at app open, on a wake, after writes, every 30 min | one read: profile, planned talks, today and tomorrow, deadlines, hurdles, outcomes and talks of 48 h, words said lately, unsorted count, State, Gemini's skill version; ignored when read from another database |
| **catalogue** (word search) | `catalogue.json` | read again every 6 h with the working set | every filed item, Area, person and thing by title (no long text, never the vault) |
| **chats** | `conversation.json` | 30 days, and only once digested | one thread for Jarvis, one per friend; persisted ids |
| the memory of the person | **not on the phone** | | in Neo4j |

## 10. Failure and degraded modes

| Failure | Behaviour |
|---|---|
| offline | voice only if Live can connect; otherwise queue captures locally and send when back; never claim saved |
| Neo4j unreachable | `VoiceOnly`; say memory is unavailable (rule 2) |
| Gemini free-tier limit | router tries the next allowed provider; with toggle OFF, hand-off or defer |
| a provider rejects a user-added model name | tell the user, fall back to the last working model |
| provider key missing | that provider is hidden from the dropdowns |
| model returns a tool error | return it to the model once; then stop and show the error (no silent retry loops) |

## 11. Tests

- **Router**: table-driven unit tests over the rule table (toggle ON never hands off, OFF never calls Groq or
  OpenRouter, rule order, offline and quota cases). `shared/src/androidUnitTest`.
- **SkillRuntime** with a fake provider and fake Neo4j: tool loop, call budget, destructive-statement confirmation.
- **Neo4jClient** against a disposable Neo4j (the regression suite already runs there for the templates).
- **Scenarios**: the six use cases in [01-usecases/](01-usecases/00-index.md) replayed through `SkillRuntime` with a
  scripted model, then once with a real model before release.
- No iOS checks in routine work (`AGENTS.md`); `shared` must still compile for iOS.

## 12. What is removed from the app

The bridge link screen, its menu item and the `BuildConfig.BRIDGE_URL` field are gone
([04-stalled-ideas-details.md](04-stalled-ideas-details.md)). Unchanged and reused: voice stack, `Agent`, `Tools`
(plus `ask_jarvis`), `copyText`, secrets store, logs.

## 13. Open points specific to the client

- Which Gemini text models go in the catalogue as "light" versus "other Gemini models for the router" (ids to confirm).
- Whether the router's classifier call counts against the Gemini free tier that voice also uses.
- Android 14+ limits on starting an activity (opening Gemini) from a background alarm: the notification action is the
  safe path; verify on a device.
- The British-butler persona in `Prompts.PERSONA` ("Sir"/"Madam") conflicts with the skill's rule to use the profile's
  name and pronouns. Decide whether the persona survives for voice.

## 14. What was built (2026-11-28: delivery steps 2 to 4)

Branch `v3-spec-and-bridge-removal`. Everything below is in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/` unless
a path is given; tests are in `shared/src/androidUnitTest/.../core/memory/`.

| Block (section 2) | File | What it does |
|---|---|---|
| `Router` and the classifier | `Router.kt` | the rule table of 4.3 as a pure function; `Classifier` = command word, then phrases, else "heavy, not confident" |
| `ModelCatalog` | `ModelCatalog.kt` | the dropdown lists per role, plus the user's own model names; **Gemini is free-tier only** (the paid-only 4 Carbon, Neon and Argon are left out; checked against Google's pricing page on 2026-11-28) |
| `LlmProvider` | `LlmProvider.kt` | one OpenAI-style client with tool calling for Gemini, Groq and OpenRouter; `listModels` for the Test buttons |
| `Neo4jClient` | `Neo4jClient.kt` | the Query API (`POST /db/{db}/query/v2`, basic auth); accepts `neo4j+s://` addresses. The **password route** |
| `McpOAuth`, `McpGraph` | `McpOAuth.kt`, `McpGraph.kt`, `app/.../OAuthRedirectActivity.kt` | the **OAuth route** (default, kb 2026-11-28): sign in to Aura's hosted MCP in the browser, then call its `read-cypher` and `write-cypher` tools. Both routes are a `GraphStore`, so nothing above them changed |
| tool guardrails | `GraphTools.kt` | `get-schema`, `read-cypher`, `write-cypher`; read-only, one statement, size cap, destructive-statement confirmation, third-party rules |
| `SkillRuntime` | `SkillRuntime.kt` | profile read, system prompt, tool loop with a call budget, one retry on a tool error |
| the skill text | `SkillText.kt` | the first skill text written for the PARA-close schema, with the queries of [06](06-para-schema.md) |
| memory setup | `MemorySchema.kt` | creates the constraints, indexes, Archive, seven State slots and profile node; idempotent |
| orchestration | `Memory.kt` | route, run, hand off, wait, retry, check what Gemini wrote; `ask_jarvis` for the voice model |
| settings | `MemorySettings.kt` | toggle, picks, custom names, keys (secrets), queues |
| `HandOff` | `HandOff.kt` and `app/.../GeminiHandOff.kt` | the prompt; the clipboard, the Gemini launch intent, the "Open Gemini" notification |
| screens | `app/.../ChatScreen.kt`, `SettingsScreen.kt`, `MemoryScreen.kt`, `JarvisViewModel.kt` | the chat-first UX (below); typed text goes through the router; a confirm dialog |
| the Gemini skill | `GeminiSkill.kt`, [gemini-skill.md](gemini-skill.md) | the same skill text for the Gemini app, generated (a test fails when the file is stale); "Copy the Gemini skill" in the app |
| export | `MemoryExport.kt`, `app/.../ExportFiles.kt`, `MemoryScreen.kt` | Settings, Export memory: the whole graph, read-only, as one JSON file in Downloads; private items left out unless asked; the skill's own `JarvisConfig` and `Migration` nodes never included |
| `Tools` | `core/Tools.kt` | `ask_jarvis(request)`, offered only once the feature is on |
| secrets | `app/.../AndroidPlatform.kt` | Keystore-encrypted `neo4j_password`, `groq_key`, `openrouter_key` |

### Where the code differs from sections 1 to 13

1. **Rule 2 applies to a local run only.** A hand-off is allowed when the phone has no Neo4j login, because the Gemini app reaches the
   graph through its own connector, and a hand-off never claims a write. With the toggle on, no login means voice only. A setting,
   "Use the Jarvis skill in the Gemini app", switches the feature on for someone who has no phone login.
2. **Tool arguments.** `params` is JSON text (an object is accepted too), because Gemini's OpenAI layer rejects an object schema with no
   properties. `write-cypher` has a required `reason`; the app shows it as the decision line (H1).
3. **The skill text is bundled** in the app (spec Q2 is still open), and the same text is generated for the Gemini app as
   [gemini-skill.md](gemini-skill.md). It is new text for the new schema and has **not** been run on any model. `nuke` and migrations are not offered on the phone.
4. **Privacy toward third parties (Q5) is a best-effort guard**: a Groq or OpenRouter statement must filter on `visibility`; the
   word `vault` is refused; rows holding a private or vault node are withheld; `private` has a per-provider opt-in. It guards against a
   careless model, not a hostile one.
5. **Write confirmation (Q7):** a `DETACH DELETE`, a `DROP`, a delete or set that nothing narrows, or anything naming the vault asks in
   the app. A spoken or alarm request cannot confirm, so it is refused.
6. **A refused model id** triggers a fallback: the last model that worked, else the next one in the catalogue.
7. **Two ways in, OAuth first.** The design chose the Query API (spec Q4); kb chose the OAuth route on 2026-11-28, so signing in to Aura is the
   default and the password route stays as the fallback.
8. **"Set up memory"** (not in the design) applies the schema to an empty database. The settings screens differ from section 8: see "The UX as built".
9. **A hand-off leaves a pending record**; on the next app open the phone reads the graph for Events since then and says what changed,
   or asks whether the paste happened.

### The UX as built (2026-11-28, redrawn after kb's review)

- **Chat first.** The home screen is the conversation. Under the title, two chips say where memory stands (ready, not tested, not set up,
  through the Gemini app, off) and where requests run (all here, or Gemini free models only). Until setup is finished, the **current step** is pinned above the conversation ("Setup: 2 of 6 done, Prepare the database" and one Continue button) and can be hidden.
- **One Setup screen, six steps, in order** (`SetupGuide`, `SetupScreen`): Gemini key; sign in to memory; prepare the database; add the connector in Gemini;
  create the skill in Gemini; test it in Gemini. Done steps fold up, the current one is open, the rest say "Later"; each step waits for the one before.
  The database step looks at what the database holds (`MemorySchema.Layout`): **empty** offers "Set up the database"; **old layout** or other data offers
  no set-up at all, only "Export this memory" and "Use another database" (a new address starts the sign-in again); **already Jarvis** is done. The Gemini
  steps show each value with its own Copy button (connector name and MCP address; skill name, description, instructions), and open the Gemini **web**
  pages in the browser rather than the Gemini app: `gemini.google.com/apps` (Connected apps; Google's help links to `/apps`) and `/skills`
  (sidebar, Customize, Skills), opened as the Google user's email (`authuser=<email>`, `GeminiLinks`; with no email the browser's own account).
  Custom connectors are only added in the web app (Google's help and a third-party guide), and the app opens the browser through the browser-selector
  intent so the Gemini app does not take the link. Checked: the paths exist and a made-up path is a 404. **Not** checked: that a signed-in account lands on
  the connector and skill screens from these addresses (`/skills` is undocumented), or that a skill uploaded as `skill.md` (Settings, Skills, Upload, per
  Google's help) works with this text. The last step sends Gemini
  a message carrying its own word (`setup-NNNN`); when the skill and connector work, Gemini files it in the database, the app finds it (on "Check now"
  and when the app opens) and marks all three Gemini steps done. "Use only this phone" skips the Gemini steps; "It worked: mark it done" covers a phone
  that cannot see the database. Verified on the phone against the real database: it recognised the old layout and offered no set-up.
- **The hand-off is a card in the chat.** A request the router sends to Gemini shows the prompt, why, and two buttons: **Copy and open
  Gemini** and **Run here instead** (when the phone has a login). Nothing is copied or opened until a button is tapped. A spoken request
  or an alarm has nobody to tap, so it copies the prompt, offers an "Open Gemini" notification and also leaves the card in the chat.
- **Every reply carries a caption** (one muted line): `ran here on Gemini gemini-3.8-flash · free · light request · 2 memory calls · saved`.
  A request that skipped memory says why (`voice only · memory is not set up on this phone; with Run everything on this phone on, nothing
  goes to the Gemini app. Nothing was saved.`); only small talk stays silent.
- **Settings is one page** with four groups (Memory, Models, Gemini app, Voice, then App). A row shows its state; one that
  needs more opens its page (Memory connection, Export memory, Models, Gemini app), and Back returns to Settings. The Gemini app group is one row and one page of three steps (copy the skill, add it in Gemini, say it is there); the one switch on that page also makes hand-off available when the phone is not connected to memory. The old drop-down menu is gone.
- Captions and cards are conversation messages of their own kind, kept out of what the voice model remembers.

### The two ways to reach the database

| | Sign in with Aura (OAuth, default) | Database password |
|---|---|---|
| What the phone keeps | an access token and a refresh token, encrypted; Aura can revoke them | the database user and password, encrypted |
| Talks to | `https://<id>.mcp-instances.neo4j.io` (MCP, JSON-RPC over Streamable HTTP) | `https://<id>.databases.neo4j.io/db/neo4j/query/v2` |
| Steps | discovery (RFC 9728, then RFC 8414 or OpenID), dynamic client registration, browser sign-in with PKCE, token refresh | none |
| Result shape | records only, **no counters**, **datetimes unreadable** | rows, counters, datetimes as text |

What the Aura MCP does, seen by calling the user's own connector with two harmless statements on 2026-11-28: tools `get-schema`,
`read-cypher(query, params)`, `write-cypher(query, params)`; schema statements go through `write-cypher`; a result is a JSON array of records
with the keys sorted alphabetically (column order is lost); a write returns the same array, with no counters, so only the rows it returns
prove it did something; a datetime comes back as `{"Message":"utcDateTimeNamedZone","Err":{}}`, so every query in the skill returns
`toString(datetime)` and every write template ends with a `RETURN`. The Gemini skill had the same problem and gets the same fix.

### The export file

`jarvis-memory-<date>.json`: `format`, `version`, `exported_at`, an `about` line for a model reading it, `private_items_included`, `left_out`, `counts`,
then `nodes` grouped by label (`{ref: "Label:N", props}`, one per line) and `relationships` as `[type, from ref, to ref, props?]`. Datetimes are text.
It works on any layout and through either way in. First real run, 2026-11-28, on kb's live graph (old Sphere/Intention/Fact layout, private items
left out): 741 nodes, 2,260 relationships, 345 KB, no dangling references; 33 nodes left out (the 22 `Migration` and 4 `JarvisConfig` nodes, and 7 private
ones). The copy on the Mac is `.scratch/jarvis-memory-export.json` (git-ignored).

### Converting the earlier memory (2026-11-28)

"Import" is the wrong word: nothing is poured in. The earlier memory (Sphere, Intention, Fact, Event, ...) is **converted** into the PARA-close layout by a
model, with a program proving that not one piece of information is lost. The earlier plan (a script drafts everything, a model reviews 121 marks) kept too much
in the script and could drop information without saying so; this replaces it.

**The pipeline** (`ConvertPlan.kt`, `MemoryConvert.kt`, `ConversionChecks.kt`, `BackupCheck.kt`, `MemoryErase.kt`; Settings, Convert earlier memory):

1. **Backup** (only for a database that holds the earlier memory): a complete export, with private items and the skill's own `JarvisConfig` and `Migration` nodes,
   saved to Downloads and **read back from the phone**. `BackupCheck` compares it with the live database node by node: counts per label, how many nodes carry
   each property key, relationship counts per type and per property, dangling links, any value the exporter could not write as text, and that the converter can read
   the file. Only a file that passes is recorded, with its counts. An **Aura snapshot** is recommended and optional (the app cannot see one, and a Free instance may not offer it): with one, Restore returns the earlier layout exactly; without one the backup file is the only copy, nothing in it is lost, and it can be converted again, but the earlier layout cannot be restored from it.
2. **Erase** (`MemoryErase`, the only deletion in the app): refused unless a complete backup passed, the database is the earlier layout and
   still holds exactly the backup's node and relationship counts (anything written since, say by Gemini, means a new backup), and the person typed the node count.
   It deletes by Cypher, **not** by deleting the instance, so a snapshot that exists survives; then it drops the earlier layout's constraints
   and indexes (those on labels the new layout does not use). Then **set up** the new layout (an empty, set-up database is also where a second database starts).
3. **Stage**: the whole file is copied verbatim as `Legacy` nodes and `LEGACY_LINK` relationships, every property under an `old_` prefix (so nothing collides with
   the new layout), counted against the file. From here the database holds the old memory in full.
4. **Draft** (a program, only what needs no judgement): the new-layout nodes, each linked back to its original by `BECAME`, with the old id kept and `converted_from`.
   Every property the draft does not know is carried as `old_<name>`; both a deadline and an anchor are kept; privacy is kept (`private` becomes `visibility: private`,
   and a source Event is raised to match, schema check 17). Whatever takes judgement is marked `convert_review` (`secret`, `define`, `type`, `home`, `link`,
   `lesson`, and `form` for every live draft of an interpreted kind).
5. **Form** (a model, in the Gemini app, with its full judgement): the `convert` instructions, a whole replacement for the Gemini skill's instructions ([gemini-skill.md](gemini-skill.md): the plain instructions plus a convert section, pasted over **all** of the old text, and the plain ones pasted over them again when done; never an edit at the end) reads the copied
   original and its links for each marked draft, 15 at a time, and keeps, edits, retypes, rehomes, splits, folds duplicates, builds the Areas, and derives Dynamics,
   Lessons and Protocols, under rules that keep it whole: the original wording stays in the body, every date, number and link appears on what it writes, nothing
   is deleted, a folded item is accounted to where it went.
6. **Check and remove the copy**: `ConversionChecks` (also the skill's `CONVERT CHECK`): every old item accounted for; every free text, name and key found in what it
   became; every date and number carried; every other property carried as itself; every Topic a tag; every sphere a home or a `spheres` entry; every link between
   two things a link between what they became. The staged copy is removed only when these and the 25 integrity checks pass; text withheld as a possible secret is
   advisory (the person is told it then lives only in the backup).

**What the work found, and fixed** (each by running the whole flow on a real Neo4j with kb's real export):

- **The Query API reports a statement that fails while it runs as HTTP 202 with an `errors` array**, and the client treated any 2xx as success: a failed write or a
  failed `CREATE CONSTRAINT` was accepted silently. `Neo4jClient` now throws. (Affected every write on the password route, setup included.)
- **The exporter lost every `DATE` value** (`valueType` is `DATE NOT NULL`, never `DATE`; it wrote `{}`): kb's real export has two, on one Event. Fixed, and the backup
  check now compares property counts, so a type the exporter cannot write is found instead of trusted.
- **Two of the loss checks could not fire** (three-valued logic: `any(... WHERE null)` is null, so the row was dropped). Fixed with `coalesce`, and a test now breaks each
  check on purpose and requires it to say so. The first working run then found a real loss: an Intention with both a deadline and a time anchor kept only one.
- The draft dropped `site` and `do_not_surface` (properties of the earlier layout it had never seen, found by a census of every property type in the live database).

**A run that is cut short** (found on kb's real database, 2026-11-28; I installed a new build while the conversion was running, which killed the app mid-run). The copy (792 items,
2,314 links) and the draft nodes had been written; the links that account for each copied item and the finish mark had not. The app then refused to go on, because the person had
written three new notes since (a chat message) and it treated any other node as foreign data, and the screen hid every next step. Now: only nodes of the **earlier layout** stop a
conversion (notes in the new layout never do); draft nodes are written `ON CREATE` only, so a note, an Area the person made, or something Gemini formed is never overwritten
(the `old_` properties are still added, which overwrites nothing); the stage is read from the database (`MemoryConvert.status`: not started, cut short, forming, checking, done),
so it is right after any restart; and the convert screen opens with a checklist of what is done and the one next step, with Settings and Setup showing the same stage. Tested by
cutting a run off after 14 writes, writing notes, and resuming.

**Verified**: the whole flow on a real Neo4j 5.26 in Docker with kb's real export (741 nodes, 2,260 links) plus a private Event and the skill's own nodes: complete backup
and read-back; every refusal of the erase (no complete backup, wrong number, stale backup, a write after the backup) leaving the database untouched; the erase;
set-up; stage 744 of 744 nodes and 2,260 of 2,260 links; 574 drafted, 744 accounted for; no integrity violation and no loss; the Gemini commands (status, batch, keep, edit,
rehome, retype, project, create, fold, area, check) run on it and walked to the end, 234 marks in 16 batches of 15; each loss check made to fire; the copy removed. All 235
tests pass. **Not verified**: any of it on the real Aura (the Aura MCP route has run no write of this flow; the Query API route has), the convert screen on the phone (it
compiles, lints and is installed; nobody has tapped it), the convert instructions in a real Gemini, and whether Gemini accepts a text of this length (the plain skill is 16.9k characters
and the convert version about 28k; a plain skill with a 10k add-on appended was accepted and answered, so about 27k works).

### One Google user for every Gemini address (2026-11-28; the account number was replaced by an email on 2026-11-29)

Which Google user Gemini opens as is the person's **email** (`MemorySettings.googleEmail`, the default, shown at the top of Setup, Convert and the Gemini app page, and wherever a Gemini link is opened; before
2026-11-29 it was the number after `/u/`, see below). Every Gemini and AI Studio address is built in `GeminiLinks` (`https://gemini.google.com/app?authuser=<email>`, `https://aistudio.google.com/api-keys?authuser=<email>`;
no email: the plain address, which opens as the browser's own account), and a test fails if any other file writes a `gemini.google.com` or `aistudio.google.com` address. Found without it: the hand-off's fallback when the
Gemini app is not installed, the first-run API key screen, and the AI Studio projects link. The Gemini **app** is not a link: it follows the account signed in inside it, so a switch on the Gemini app page ("Open Gemini in the
browser, not the Gemini app", on by default) sends hand-offs to the browser as the default Google user. Every button that opens a Gemini or AI Studio page is one `GeminiLink`/`WebButton`: its label says which user
("A new chat, as you@gmail.com"), and the address is built when the button is pressed. Using or pasting into the skill needs the chat address (`/app`), not the skills page, so the chat button sits at every
step that says "send this in a Task chat". The convert text (version 3, a whole replacement, no longer an add-on): it starts at once (no menu of queues), shows 15 proposals with one line saying what to reply, and may use 12
tool calls a turn.

### Gemini's own memory is not Jarvis's memory (2026-11-28)

Seen on kb's first convert run: Gemini's progress list mixed steps called "Memory" ("I've reviewed 'Jarvis Android App' from memory") with the Jarvis connector's steps ("Reading your
profile data", "Examining your database schema", "Querying your graph database"). The "Memory" steps are Gemini's own **Personal Intelligence** (past chats, saved info), not the
graph; the graph reads did go through the connector. The risk is a fact about the user coming from Gemini's memory instead of the graph, and Jarvis content being kept in Gemini's memory.
Both skill texts now say the memory is the graph and nothing else (never look in, take from or save to Gemini's own), and the convert text says everything written comes from the Legacy
originals. A skill instruction is a request, not a guarantee, so the Skill and Convert screens also tell the person how to tell the two kinds of step apart and how to switch Gemini's
memory off (menu, profile picture, Personal Intelligence, called Personal context in older versions; Saved info is a separate switch; names and availability vary by region;
[Google's help](https://support.google.com/gemini/answer/16598469)). Switching it off is the person's choice and applies to all of Gemini.

### The first loss the check found on the real database, and text you can copy (2026-11-28)

"Check that nothing was lost" on kb's real database reported two lost dates (an Intention's `next_action_at`, a Resolution's `updated_at`). Not a crash: the check working. Cause: the
skill's edit templates overwrote `updated_at` with the time of the edit, and the retype template removed `due_at` and `next_nudge_at`, so the original dates were no longer on what the
items became (the copy still had them). Now the templates keep the original as `was_updated_at`, `was_due_at`, `was_next_nudge_at` before they change a node; `CONVERT CHECK` (the model's
own query) also lists missing dates and numbers; `CONVERT RESTORE` puts one back; and the convert screen has a button that puts every lost date and number back by itself
(`ConversionChecks.restoreCarried`: adds a `was_` property, changes nothing else). Anything else lost comes with a message to copy for Gemini. Tested on a real Neo4j (retype and edit
keep the dates; a lost date is found by both checks and restored). All text in the app can now be selected and copied (one `SelectionContainer` around every screen; in the chat each
message is its own selection, because a selection across a list whose rows scroll away is fragile).

### Google accounts and keys are two separate things (2026-11-28, redone after kb's review: "key management got confusing with key, u1 u2 etc")

The first version gave each Gemini account a `/u/N` number *and* a key, so a key looked like it belonged to a number. Now (Settings, Accounts and keys, `AccountsScreen`; `MemorySettings`):

- **Google users** (`googleEmails`, `webEmail`; before 2026-11-29 these were accounts with a `/u/N` number): the emails the person gave, one the default. An email is used for one thing, to open a Google website (connector,
  skill, chat, hand-off, AI Studio) as that user, and carries no key: choosing one never changes a key. See "Emails replace the `/u/` numbers" below.
- **Keys** (`keyEntries`, `activeKey`, `addKey`, `useKey`, `setKeySecret`), the same list for Gemini, Groq and OpenRouter: a name chosen by the person, a secret kept apart from the names, one in use per provider.
  The Gemini key in use is also the app's own Gemini key (voice and the local models), and switching to another lifts the quota pause (free quota is per key). No number shows on a key.
- **The page that opens** (`PageTweak`): for every provider an address to open instead (only `http(s)://` is ever opened; a half-typed one is not saved), and for a Gemini key the Google user its website button opens as, chosen
  from a dropdown of the Google users on the key's own card ("Opens Google as"; or the default one). Empty is the default, so most keys never need it.
  The first-run key screen asks for the email once.
- **Migration** (`migrateKeys`, tested with the exact store layout the previous build wrote): each old Gemini account that held a key became a named key (the default name "My Google account" became "Gemini key");
  the browser number it carried is dropped (a Google user is an email now, and the email that was given still opens the page); Groq and OpenRouter accounts became keys with the same secrets; the single legacy slots
  became "Key 1". Nothing is lost and reading twice changes nothing.
- Where a key is made: every place that asks for one has a button to the page of that key (or of the key in use): Google AI Studio, `console.groq.com/keys`, `openrouter.ai/settings/keys`, unless tweaked. The AI Studio
  projects page (billing tier) opens as the Gemini key's own Google user, else the default one. A pasted key that does not start as that provider's do (`AIza`, `gsk_`, `sk-or-v1-`) gets a warning and is still saved.
- **Failing keys are named.** Every key has a status (`KeyHealth`: works, some models fail, failing, or not tested, with when and why), set by real requests (a refused key or a used-up quota is held against the key;
  a model that is gone or slow is not) and by the test below. It shows on the key's card, in the Settings summary ("Groq key Work ✗"), and as a red chip on the chat screen, and every failure line in the chat
  carries the key's name (`✗ Groq key "Work" · openai/gpt-oss-120b: the key was rejected (HTTP 401)`). A new secret clears what was known about the old one.
- **The key test** (`Memory.testKey`, `KeyPing`, a button on each key card and in Providers): for each model Jarvis uses with that provider (the free models in the catalogue, the person's own model names and their picks;
  paid ones only when picked, so a test never spends money unasked) a tiny real request that makes the model call a function and then sends the result back, the shape of every run of the skill. First the key's list of
  models is read: a rejected key says so once and no request is spent on the rest. The result per model (works, how long, or why not: key refused, quota, model gone for this key, busy) is kept with the key and shown as lines
  under it. The test uses the key under test, not the key in use, and does not switch to it.
- **Several accounts of one provider are used in turn** (2026-11-29; this used to say the app never switches keys for the person): up to five keys per provider, and when one is out of limit the next is used. See "Five keys per provider" below.

### Removed: standing reminders and the canned spoken lines (2026-11-28, kb: "remove reminder, the hardcoded repetitive annoying messages, very amateurish")

- **Standing reminders** (the list "staying hydrated, avoiding junk food, staying warm, not falling", its Settings screen, its two voice tools `add_reminder` and `remove_reminder`, and its paragraph in every session prompt) are gone from
  Android. `core/Reminders.kt` stays only because the on-hold iPhone app still reads it (`ios/` must not be touched); it says so and is to be deleted when that app is revisited. Reminders that matter now live in the memory graph.
- **The canned lines** ("Jarvis online. I'm listening, Sir.", "Systems up, Sir. Go ahead.", "Already awake, Sir.", "Powering down, Sir.", "Standing by.", "As you wish."): the settings that held them, the screen that edited and recorded them in
  Gemini's voice (and spent Live sessions recording them each time the service started), their player, and the shared code that recorded them are deleted. Waking, being already awake and powering down are the existing word-free chimes
  (Settings, Active mode, "Wake and sleep sounds"), nothing spoken.
- **The persona** no longer asks the model to talk like a status panel ("confirming that you are importing preferences, checking the home interface, declaring that systems are fully operational": the source of the model's own "systems up"
  chatter); it now says never to announce that systems are up, online or ready, never to open with a greeting or status line, and to vary acknowledgements. The chat header no longer shows "Standing by" when idle, and the first-run key
  screen says "Add your Gemini API key.".
- **Opening an app** no longer makes Jarvis say a "brief useful remark": it speaks only when messages from other Jarvises are waiting (`Inbox.hasPending`), and the prompt tells the model to call `stay_silent` otherwise (the iPhone check-in
  uses the same prompt). The ongoing "Jarvis active" notification stays, because Android requires one while the service runs.
- **Kept on purpose**: timed reminders by voice (`set_timed_reminder`, an exact alarm per reminder, re-armed after a reboot, said by active mode or notified). They are the only working alarm path today, and the scheduler below reuses them.

### The alarm scheduler is not built (state as of 2026-11-28; **superseded the same day by section 7 and section 15**)

What exists and works: exact alarms (`AlarmScheduler`: `setExactAndAllowWhileIdle`, `USE_EXACT_ALARM`, re-armed on boot, a journal) for reminders set **by voice on this phone** (`TimedReminders`), and `Memory.ask(..., Source.ALARM)`, which runs the skill with 4 tool calls,
stays out of the chat and notifies the result. What the Gemini side does: the skill writes the next step of a want as `next_nudge_at` (rule A1: a want with a deadline gets a first step, usually earlier that day or the evening before).

What is missing, checked in the code: **nothing on the phone reads `next_nudge_at` or `next_action_at`** (only the schema, the skill text and the conversion mention them), and **nothing calls `ask(..., Source.ALARM)`** outside tests. So a reminder or
a step that Gemini plans in the graph produces **no alarm on the phone**. Section 7's design needs, in order: (1) a read-only query for the earliest `min(next_action_at, next_nudge_at)` of active wants and one exact alarm for it, replacing the last;
(2) when to run that query, and the part that decides reliability: **Gemini writes from the Gemini app and cannot tell the phone**, so the phone only learns of a new plan when it reads (at app open, after its own writes, and, to be dependable while the
app is closed, a periodic background read); (3) on the alarm, `ask("check", ALARM)` and a notification only when the skill decides to speak (staying silent is logged); (4) quiet hours and Do Not Disturb; (5) a visible list of what is scheduled, so the
state of the alarms can be seen. None of the five exists yet.

### The free-tier model lists, newest first (2026-11-28)

`ModelCatalog.defaults` now holds every model that offers a free tier and takes tool calls, newest to oldest within each provider (a test checks the order, that every free model has a release date, and that known-retired
ids are absent). What was checked and how, as of 2026-11-28:

| Provider | Listed (newest first) | Source | Left out |
|---|---|---|---|
| Gemini | 4 Hydrogen, 3.8 Flash, 3.6 Flash, 3.5 Flash-Lite, 3.1 Flash-Lite, 3 Flash (preview), 2.5 Flash-Lite | Google's pricing page (Free Tier "Free of charge") and deprecations page (release and shutdown dates) | 4 Carbon, Neon, Argon and 3.1 Pro (no free tier); 2.5 Pro and 2.5 Flash (deprecated, refused to new keys); 3.7 Flash and 3.5 Flash (forward to a newer model); TTS, image, live, transcribe, embedding, robotics (not chat) |
| OpenRouter | ERNIE 5.5 Flash Preview, LFM3 1.7B, Particle-1, Flint, Nemotron 3.5 Super VL, Nemotron 3.5 Lightning, Nemotron 3 Ultra, Nemotron 3 Nano Omni, Gemma 4 26B A4B, Gemma 4 31B, the Free Models Router | its public model list, price 0 and `tools` supported, created dates from the list | models that are free but take no tool calls |
| Groq | Qwen 3.8 27B (preview), GPT-OSS 120B, GPT-OSS 20B | **not from Groq's own pages**: its site refused scripted fetches here. From a November 2026 article quoting Groq's Free Plan Limits table and deprecations page | Llama 3.3 70B and Llama 3.1 8B (shut down for free accounts 2026-08-16), Qwen 3.6 27B, Qwen 3 32B, Llama 4 Scout, Compound (all shut down), safeguard, prompt-guard, speech models |

The Groq row is the weak one: the key test is how to confirm it. The few OpenRouter models that are paid stay at the end of its group, never ticked. Which of these a particular key can use is what the key test
says (the Gemini 2.5 Pro lesson: a price page is not proof). A key test now covers the ticked models (and "Every free model" on request, since OpenRouter's free models have a daily limit), and a failing model that
the provider does not list at all says so.

### What the person sees while a request runs (2026-11-28)

Found on kb's phone: "list my dishwashing hurdles" sat on "Working on it…" for two minutes with nothing in the chat and nothing in the log; the log's only line, at the end, was the classifier call to a
small Gemini model timing out after 120 s. Now: the header names the step and how long it has taken ("Asking Gemini gemini-3.8-flash… · 14 s"); every model failure and every tool call is a line in the chat
(`Tool read-cypher ✓ 12 rows · 0.8 s — MATCH …`, `✗ Gemini gemini-3.8-flash: …`, grey, amber when it failed), with only sizes, counts and times in the log; the classifier call (one word wanted) waits
15 s, not 120, and a model call waits 45 s for a light request and 90 s for a heavy one; a model that did not answer (a timeout, or a 5xx such as "high demand") is replaced by the next one with a line saying so; and a Stop button gives up on the request (a tool call that already
wrote stays written, and shows as saved). On screen the query is shown, since it is the person's own phone; the log never holds it.

**The errors found in the chat on kb's phone afterwards** (a request to `gemini-4-hydrogen`, then `gemini-2.5-pro`, then nothing saved):

1. *"Function call is missing a thought_signature in functionCall parts"* (HTTP 400): Gemini 3 and 4 attach a signature to each tool call (`tool_calls[].extra_content.google.thought_signature` in the OpenAI-compatible reply)
   and refuse the next request if the call comes back without it. The client dropped it. Now `ToolCall.extra` keeps `extra_content` and `buildBody` sends it back unchanged; a Gemini call that has none (it came from another
   model after a fallback) gets Gemini's documented stand-in `skip_thought_signature_validator` on its first call. Checked against the shape in Google's developer forum and docs and by unit tests; **not yet against a
   real Gemini key** (none is available to the agent), so the key test below is how to confirm it on the phone.
2. That 400 was reported as "model refused" because Google's text contains the words *tools* and *model performance*: the old rule was "400 and the text says *model*". Failures are now classified by one function
   (`OpenAiCompatClient.failure`): key refused (401, or 400/403 saying the API key is wrong or revoked), quota (429), model gone (404, or any status whose text says *no longer available*, *not found*, *deprecated*…), provider
   busy (5xx, a timeout), anything else (the provider's own words, shortened, with the HTTP status).
3. `gemini-2.5-pro` was in the catalogue as free: the pricing page still lists a free tier for it, but it is deprecated and the API says "no longer available to new users" (from 2026-12-01 it is routed to Gemini 3.8
   Flash and billed). Removed; Gemini 3.6 Flash (free on the pricing page) was added as another fallback. A price page is not proof a key can use a model, which is why there is now a test.
4. After that refusal the run gave up with one raw error although other models were left. Now any model-side failure (gone, busy, refused this request) moves on to the next model, up to four tries, saying
   "trying X instead"; a refused key skips every model of that provider; and when nothing answers the chat says which key and model failed and why, and that nothing was saved.


### Billing and privacy of the Gemini key

Google bills by the key's project, not by the model: a project with no billing account is on the free tier and a call to a paid-only model
fails; a project with a billing account is billed for **every** call, including to the models that are free on the free tier. The app
cannot see which tier a key is on (AI Studio, Projects, Billing Tier shows it). On the free tier Google says it may use what is sent "to
improve our products". Jarvis sends notes and results to Gemini when it runs a request on the phone, so private notes go through that.
Treating the Gemini API like a third party (private notes withheld unless allowed) is an open choice.

### What is verified, and what is not

| | |
|---|---|
| **Verified** | the OAuth flow (discovery, registration, PKCE, code exchange, refresh, a refused refresh) and the MCP client (handshake, session, JSON and event-stream answers, errors, a lost session, a revoked token) against a **simulated** Aura; on the phone, a fake redirect reaches the app, opens Memory login and is refused by the state check; against the **real** Aura sign-in server, with no login: the probe's 401 and the discovery documents, dynamic registration with the custom-scheme redirect `com.kbhatiya999.jarvis://oauth`, the authorize endpoint accepting `resource` (and refusing `audience`: "Service not found", which was the first real failure, 2026-11-28), and the token endpoint accepting `resource`; the Aura MCP's tool names and output shape (above); the rule table, the classifier, both clients against mock HTTP, the guards, the tool loop and the orchestration (unit tests, run on the JVM); the Neo4j client, the schema setup (twice) and **every query and write template in the skill text** on a real Neo4j 5.26 in Docker (`LiveNeo4jTest`, opt-in, see its header); the shared module compiles for both iOS targets; the app builds, installs on a Pixel 10 Pro Fold and starts without a crash; the sign-in completed on the phone and "Test connection" read the live graph over MCP (774 nodes, read-only); the conversion (above) on a real Neo4j with the invented export and with kb's real one |
| **Not verified** | a token refresh on a real Aura, DDL ("Set up memory") and the conversion's `UNWIND` writes and the erase **through the Aura MCP's `write-cypher`** (only the Query API route ran them); the convert screen on the phone (it compiles, lints and installs; nobody has tapped it); the convert add-on in a real Gemini, and whether Gemini accepts the longer instructions; the Query API on **Aura Free** (same API, never called); the Accounts and keys screen, the key cards, the page-tweak card and the key test on the phone (they compile, lint and unit-test; nobody has tapped them); the thought-signature fix and the key test against a real Gemini key (unit tests and the documented shape only); the three providers with real keys (the endpoint paths exist; OpenRouter ids were checked against its public list on 2026-11-28, Gemini and Groq ids were not); the skill text with any real model; the Gemini app in Task mode taking the pasted prompt; the "Open Gemini" notification from the background on Android 14; the voice path (`ask_jarvis`) end to end |
| **Not built** | ~~step 5 (the scheduler reads `next_nudge_at`)~~ built, see section 15; step 6 is replaced by the conversion above, which has not yet run on the real Aura; the router's offline rule never fires (the app does not check connectivity); a request that fails for lack of network ends as "Memory: … Nothing was saved" instead of waiting |

## 15. The proactive coach, as built (2026-11-28)

kb's direction, in short: Jarvis on the phone is a **proactive, conversational coach**, not an alarm and not a command system. It brings
things up (prepare now, it is time, did it happen, this hurdle blocks a deadline), listens, has the reply understood and decided by a
model, writes the decision and follows up. Nothing external triggers it. The phone adds what the Gemini app cannot: initiative, a voice,
senses, immediacy, follow-through, people. Light models do real work from what is already known; heavy models, or the Gemini app when the
toggle is off, do the wide and deep work. Sections 4, 7 and 9 describe the shape; this section lists what was built and where.

| Piece | Code | What it does |
|---|---|---|
| Light first | `Memory.ask`, `SkillRuntime` (`RunKind` QUICK, DEEP, WAKE), `PhoneTools` | no classifier; the quick model escalates itself (section 4) |
| Phone tools | `PhoneTools.kt` | `escalate(reason)`; `speak(text)` and `stay_quiet(reason)` on a wake; `quiet_until(time, reason)` sets the local quiet at once; `search_here(words)` |
| Capture | `local/Capture.kt` | the user's words written as a raw Event before any model runs; secrets withheld |
| Outbox | `local/WriteQueue.kt` | the phone's own writes wait here when the graph cannot be reached; flushed on the next write, at app open, on a wake, when the network comes back (`NetworkCallback`) and by the background job |
| Working set | `local/WorkingSet.kt` | one read of what Jarvis already knows, kept in a file, given to every run as PLANNED (a filtered window, not the truth, 14/2.1) and, as the planned talks only, to the voice model; it also supplies the profile, so a run no longer starts by reading it |
| Self-wake | `Wake.kt` (`WakePlanner`, `WakeFeature`, `WakeSituation`), `AndroidProactive.kt` (`WakeWorker`) | section 7 |
| Voice talks Jarvis starts | `Prompts.wakeTalk`, `ActiveModeService` | says the thing naturally, talks it through, sends each decision to `ask_jarvis`, never decides or records on its own; 20 s to answer; when it ends: the outcome, a digest, a fresh read, the next wake |
| Delivery tiers | `AgentAndroid.startTalkFromBackground`, `AndroidProactive` (`offerTalk`, `WakeReplyReceiver`, `ReplyWorker`, `GeminiCopyActivity`) | section 7 |
| Chats | `Conversation`, `Message` (`uid`, `thread`, `digested`), `ChatScreen` | tabs **Jarvis** and **People** (one chat per friend, sent through the relay); route, tool and decision lines fold under the reply they belong to; old friend lines moved to their thread |
| Digest | `Memory.conversationEnded`, `digest`, `SkillText.digest` | a minute after a voice conversation, a light run files what was decided and not yet saved; lines that went through a request are already digested; if it cannot run, the lines stay undigested and the next digest takes them; only digested lines are ever trimmed (30 days) |
| Senses | `local/SenseWriter.kt`, `AndroidProactive.snapshot`, `ActiveModeService` (screen and Do Not Disturb receivers) | coarse State slots: `activity` "on a call", `focus` "do not disturb", `day_mode` "asleep" (screen off 90 min at night), each with an expiry; written only on a real change and at most every 15 min per slot; the old value is kept as an observation Event; raw signals stay on the phone |
| Night sort | `Memory.nightSortAt`, `WakeReason.NIGHT_SORT` | toggle on only; 2:30 at night, on the charger and Wi-Fi, a heavy run sorts what is unsorted |
| Word search | `local/WordIndex.kt` (`Words`, `WordIndex`, `LocalSearch`), `local/Catalogue.kt`, `Memory.searchHere`, the chat's **Search** | below |
| Schema upgrade | `MemorySchema.upgrade` | full-text `event_text` and an index on `Event.sorted_at`, `IF NOT EXISTS`, once per database |
| Screens | `MindScreen` ("What Jarvis has in mind", from Settings, Active mode and the chat's "What's next"), `ActiveScreen` (Speaking up) | the next wake and why, planned talks, today, hurdles, unsorted with "Hand them to Gemini to sort", the last read, waiting writes, "Look around now", "Speak up again"; speaking up on or off, talks a day, time between talks, regular look interval |

**Keys and Hydrogen (2026-11-28).** Jarvis asks for a key from **every** provider before it opens: Gemini, Groq and OpenRouter (`MemorySettings.missingKeys`).
The first screen shows one block for each missing key, with a button that opens the provider's key page and the address in words (Groq
`https://console.groq.com/keys`, OpenRouter `https://openrouter.ai/settings/keys`, Gemini Google AI Studio), a paste field and a hint when the key does not
start as that provider's keys do. There is no way past it until all three are saved; removing one later asks again. Groq and OpenRouter models still run only
while "Run everything on this phone" is on: having the keys does not turn it on. **Gemini 4 Hydrogen** is still listed (newest first) but ticked for nothing
by default; a phone that already held its own ticks has it unticked once, and ticking it again sticks.

**Date, time and timezone.** The app's own clock (wakes, quiet hours, "6 pm") is the phone's, which is Asia/Kolkata with automatic time and zone on
(checked 2026-11-28). The memory runs use the **profile's** timezone (`Person {id:'me'}.timezone`), and used to fall back to UTC when the profile had
none, while the prompt showed the phone's local time: a mismatch that would write dates hours off. Now the fallback is the phone's zone
(`AgentClock.zoneName`, `SkillRuntime.defaultZone`), and when a profile has a name but no timezone the app writes the phone's once, through the outbox,
only into the gap (`ProfileWrites`), and says so in the chat. It never overwrites a value that is there (live-tested). A phone whose zone is plain UTC
writes nothing.

**Word search.** A small inverted index in plain Kotlin, rebuilt only when one of its sources changes, over: the **catalogue** (every filed item,
Area, person and thing by title, with its kind, home and status; never the vault; read whole every 6 hours, since a personal graph is a few thousand
items), the **working set**, the **chats**, and raw words still **waiting in the outbox**. Words are compared without case, accents or simple
endings ("preparing" meets "prepare"); a word matches exactly, by its start (a half-said word), or with a slip (one edit for 4 to 7 letters, two for
longer, a swap of two letters counts as one). What matches more of the words comes first, then titles over text, then newer. The model calls it as
`search_here` (free, outside the call budget) to find an id before writing; private items are left out for a third-party provider. The chat's
Search button opens the same search for the person. The plan said "incremental by `updated_at`"; it reads the whole catalogue instead, which is
simpler and small enough.

**Tests.** 348 unit tests on the JVM, among them: the routing matrix and escalation (`QuickFirstTest`), capture and the outbox
(`CaptureQueueTest`), the working set (`WorkingSetTest`), the planner, wake, delivery, back-off, hand-off follow-up and night sort (`WakeTest`), the
sense mapping (`SenseWriterTest`), threads and the migration (`ConversationThreadsTest`), the word search (`WordSearchTest`), and a guard that every
screen showing a setting redraws when it changes (`LiveSettingsGuardTest`). The live suite (`LiveNeo4jTest`, a real Neo4j 5.26 in Docker) runs every
new query and template, the phone's own writes (capture twice, State with its observation), the working set read, the catalogue read (vault left
out, archived marked), the schema upgrade twice, and the integrity checks after all of it.

**Verified:** the unit tests and the live suite above; the shared module compiles for both iOS targets; lint passes; the APK builds.

**Not verified** (needs the phone, a real model or the real Aura):
- a wake firing from its alarm on the phone, the voice talk it starts, and the notification with Reply;
- tier 2 (starting the talk from the background as default assistant or with AppWatcher) on kb's Android version;
- speaking while a call holds the audio (the default now): whether the voice session starts and can be heard over a VoIP call;
- how a real light model judges "quick or deep" and "speak or stay quiet" with kb's key;
- the thought-signature fix against a real Gemini key;
- whether the Aura MCP accepts the schema upgrade's index statements (nothing depends on `event_text` if it does not);
- the v4 skill text in the real Gemini app (it must be pasted there).

**Not in this build:** motion and place senses (they need new permissions), an on-device model, embedding or vector recall, topic pages per want,
Hindi or Hinglish spellings in the search, anything on iOS (the shared code keeps compiling; the Swift app is untouched).


## 16. The UX redesign, as built (2026-11-28)

The design is on a canvas (https://claude.ai/artifact/N8TAegCd5FFKHEuUgkanSS, private). What was built from it:

**Structure.** A bottom bar of five: Chat, Today, **Wake** (a round button in the middle, not a tab: it wakes Jarvis from any screen), **Journal** and Settings. Settings is six pages, one owner per setting: **Jarvis** (`JarvisScreen`: replaces Active mode; how it reaches you, quiet hours as ranges,
calls, locked, headphones, private things, if it cannot speak, the Limits section (quiet hours, wait between talks, daily limit), morning plan and evening look-back, the wait for your answer, cutting off, sounds, the "Jarvis" hot
word and its battery rule, Google Home routine under Advanced), **Models & keys** (`ModelsScreen`: Models and Keys tabs; Allowed models and the model sheet), **Memory** (`MemoryScreen`),
**Gemini app** (`GeminiAppScreen`), **People & language** and **Help** (`SettingsScreen.kt`). Today (`TodayScreen`) replaces "What Jarvis has in mind". The Google account is asked as an **email**
(`GoogleAccountScreen`, the Google users page): no `u/N` appears anywhere; Gemini and AI Studio links carry `authuser=<email>` (**not verified for gemini.google.com**). Back goes through a stack
(`JarvisViewModel.open`, `closeScreen`, `go`).

**Kit** (`UiKit.kt`): the one button, `AppButton`, in five kinds, every one a SOLID, bright block that stands out from the page and the cards, so it reads as something to press and not as a read-only row: Primary (the accent, one per screen), Secondary, Danger (red, always confirmed), Done (green, for "Copied ✓ Now paste it") and Text (a quiet block, for cancel and skip); the colours are the theme's (see Themes below). Never an outline and never a dim tint of the page colour (a tonal fill looked like a card, and an outline like a hole); a button that cannot be pressed is a dull block with muted text. `ChoiceChip` is the pill for a pick or a quick "add this" suggestion. `AppCard` is the one card (`InfoCard` is one with a title over a muted paragraph): a solid fill with rounded corners, never an outline with the page showing through and things floating in it, which was hard to read; `CardTone.Highlight` (a solid tint of the accent) is for the one card on a page that asks you to do something. `WebButton` is the same solid as a Secondary button. No screen draws a Material `Button`, `OutlinedButton`, `TextButton` or chip of its own (they used to, and looked different everywhere): `AppButtonGuardTest` fails for one outside `UiKit.kt`, and for a border or a hand-made card in a screen. Two or three choices side by side (the chat's Jarvis and People tabs, how you sign in to Aura) are a `PrefChoice`, not a row of buttons. Also `WebButton` (a button that opens a website: a solid block and no outline, the site's letter tile, what you do there, "Opens <site> · <host>" and an arrow button; it replaced `LinkRow`, which read as a row of text, not a button; favicons are still to be added to `res/drawable`), `CopyBlock` (numbered, long values show a size, one wide Copy that turns into "Copied ✓ Now paste it"), `PrefRow`, `PrefSwitch`, `PrefChoice`, `TopBarFrame` (a top band in its own solid surface, with a strip of it behind the status icons, so it is clear where a screen's controls end and its content begins), `Page` (that band with a back arrow, a title and an action, then the scrolling content), `OverflowMenu` and `MenuItem` (the three dots: what is rarely needed goes in them, what is needed now stays on the screen), `BottomBar`.

**Setup wizard** (`SetupScreen`): an overview of the setup steps, then one screen per click with the real screenshot (19 images from the jarvis-memory repo in `res/drawable-nodpi`), copy blocks where
something is pasted, an address detected in the clipboard, progress remembered per part. The order is the README's. Tool authentication is before sign-in (no screenshot of that page exists yet).

**Models rank themselves** (`ModelStats`, `ModelRanker`, `RecordingChat`): every call to a model leaves a record (time, answered or why not); tests add to it. Allowed models are ranked: free first and
quickest for quick requests, most capable (the catalogue's idea) then fewest failures for deep ones, a pin first, a failure rests the model 5 minutes, 15, an hour, 6 hours, a refused key is the key's
problem. Tests run when a key is saved, nightly on Wi-Fi while charging (`ModelTestWorker`), when a rest ends (`retestResting`), and on "Test now". Automatic ranking can be turned off (the lists' order).

**Rules in the shared module:** (`Talkativeness` was replaced by the Limits settings, page 12), `ActiveMode.speakWithoutHeadphones`, `privateAloud`, `ifCannotSpeak`, `morningPlan`, `eveningLookBack` and
`eveningHour` (`WakeReason.EVENING`, once a day), `Memory.quietFor`. One wait for your answer (default 20 s) replaces two. The hot-word grammar is the one word "Jarvis" (it wakes Jarvis when idle in
Always mode, and cuts it off while it speaks); "stop" and "that's enough" were already understood by the voice model through `end_conversation`.

**Not verified** (needs the phone): how the new screens look and fit; the bottom bar and its insets; `authuser=<email>` on Gemini's pages; the one-word hot word (false wakes from a voice on a TV: it waits
10 s between idle wakes); the wizard's clipboard detection; the nightly worker; whether Hydrogen-free ranking picks sensibly with real timings. **Not done:** the sites' favicons (letters stand in), a
screenshot of Aura's Security page, per-weekday quiet hours.

## 17. Model calls: seeing what filled a prompt (2026-11-28)

Triage of "the chat is too long" found one request that grew past a provider's per-minute limit (Groq answered 413) and no way to see what it was made of. Every call to a model is now kept with its
whole prompt, so the question "what took so much of the context" has an answer on the phone.

**What is kept** (`CallLog`, `CallRecord`, written by `RecordingChat`, so every call is covered with no extra request): the newest 20 calls (within 1.5 million characters of text, in the private file
`calls.json`), each with the model, what it was for (quick, deep, look around, digest, test: worked out from the prompt), the round of the run, how long it took, whether it answered or why not, the
**request body in bytes** (the JSON as sent), every message and tool definition with its **size in characters**, the **tokens the provider counted** (`usage.prompt_tokens` and `completion_tokens` of its
answer) and, when a provider refuses a request as too large, the limit and size it quoted ("Limit 12000, Requested 18432": `OpenAiCompatClient.tokenLimits`). The answer or the error text is kept too, without the organisation id.
A text over 80,000 characters is kept clipped, with its true size.

**The system prompt is cut into its sections** (`PromptParts`): who Jarvis is, the graph's rules, filing and write shapes, the charter, what people ask, the quick/deep rules, the queries, the tool and clock
paragraphs, privacy on a third-party model, the wake rules and situation, the profile, the plan (`PLANNED (a filtered window, not the truth)`), and so on. The slices add up to the whole prompt, so nothing is left out of a count.

**The screen** (Settings, Help, Model calls: `CallsScreen`): a list (purpose, model, time, characters and tokens, how it went), and for one call: the numbers, "What took the room" (every part as a bar, biggest
first, colour by where it comes from: skill, earlier conversation, the request, the model's own calls, tool results, tool definitions), the whole text of each message to read and select, and Copy / Share of
the whole prompt. Tokens per part are the provider's exact total shared out by size (they add up, each is an estimate); without a count the screen says "about N tokens (characters ÷ 4, an estimate)".

**Privacy:** a prompt holds what the model was given, private memory included. It stays in the app's private storage; only Copy and Share (the person's own taps) take it off. "Clear the list" deletes the file.

**Not verified:** the screen's look on the phone; whether Gemini, Groq and OpenRouter all send `usage` on tool-call rounds (Groq and OpenAI-style answers do; where one does not the screen falls back to the estimate).

## 18. OpenRouter's free allowance, optional OpenRouter, provider tabs (2026-11-28)

**What happened.** OpenRouter answered 429 `free-models-per-day` at 22:07: a free account (no credit) gets **50 free-model requests a day for the whole account** (1000 once it has $10 of
credit), counted from 00:00 UTC. The phone log showed 45 answered free requests between 20:05 and 21:46. Two things spent them: key tests (2 requests per model, ten free models), and a bug in
the retry of a talk that could not be spoken: each retry asked the model again, and a retry that could not speak either asked for another (the count of tries was reset on every wake), so it
repeated every 10 minutes.

**What changed.**
- **The limit is the account's** (`DailyLimit`, `LlmException.daily`, read from `error.metadata.headers`: reset time and cap). `MemorySettings.noteFreeLimit` holds **every** free OpenRouter
  model (`ModelCatalog.isFreeLimited`: ids ending `:free` and `openrouter/free`) until the reset (`ModelState.LIMIT`, "Free limit" chip, "back at …"); paid models and the other providers are
  not touched. A new key forgets the hold (`forgetWhatWasSeen`).
- **Counted and reserved.** The phone counts its free requests per UTC day (`freeUsed`; a passing test is 2, a refused request 0). **Background work** (look-arounds, digests, retests) stops
  using free models when half the day's are left (`freeReserve`), so the person's own requests keep them.
- **Fewer tests.** A test the person asks for checks the first two free models (in ranking order), the others are found out by use; the nightly test and `retestResting` leave free OpenRouter
  models alone.
- **A talk that could not be spoken** is stored (`WakeLog.pendingTalk`) and tried again with the same words, within two hours, **without asking a model**; the retry count now persists across
  a retry (one more try after a notification, up to eight when waiting), and ends when the talk is had (`talkEnded`).
- **OpenRouter is optional** (`Provider.optional`): first run asks for Gemini and Groq only; `missingKeys()` no longer lists it; the keys chip and summary count it only once it has a key.
- **Provider tabs** (`ProviderTabs`): Models (All, Gemini, Groq, OpenRouter: All is the real order, a tab filters it), Keys and Allowed models show one provider at a time; OpenRouter's tab has
  the free-allowance card (used of cap, reset time, credits page).

**Not verified:** the new tabs and card on the phone; whether OpenRouter counts a timed-out request; that "used" matches OpenRouter's own count when another app shares the key.

**Keys screen and website buttons (2026-11-28, later).** The Keys tab is one panel per provider tab (a coloured dot on the tab says how its key is doing): a status card with the single thing to do next
("Add a key", or "Test key" with Replace, Add another and Remove under "More"), OpenRouter's free-allowance card, the website button (or, while adding, the numbered steps, the button and a
paste field whose button reads Paste, then Show or Hide), "Models tested" as rows with a Passed or Failed chip, "Keys saved" with which one is in use, and the provider's settings. An optional
provider's only key can be removed. **Other audio is turned down while Jarvis speaks:** `AndroidAudio` asks for audio focus "may duck" when the first sound is queued and gives it back 0.7 s after
the last one has been heard; every voice path plays through it (before, only active mode asked for focus, and for the whole session). Not verified on the phone: how the new screen and button look, and
that the apps you use give way to the focus request.

**Jarvis cutting itself off on the loudspeaker (2026-11-29).** The mic was recorded for voice communication with the echo canceller switched on, but the phone was never put on the call audio path, so on the loudspeaker the canceller had nothing to subtract and Gemini heard Jarvis's own voice as the user talking over it (the chat's session is always interruptible). `CallPath` now puts the phone in the communication audio mode and on the loudspeaker while the mic listens (before the recorder is made), and `AndroidAudio` plays Jarvis's voice as voice-communication audio while it is on (a new track between speeches, never in the middle of a sentence); both are put back when the mic stops and the last word has been heard. It does nothing with headphones or a Bluetooth headset (no echo, and call mode would drop Bluetooth to phone-call quality), nor while a call or another app's voice chat has the audio mode. The mode reads as a call to everything else, so the "is a call going?" checks ask `CallPath.otherCall` and `CallPathGuardTest` fails for a file that names the communication mode. Side effect: while Jarvis listens on the speaker, the volume keys set the call volume, which is also what Jarvis is played at. Not verified on the phone (an echo that is gone cannot be heard from here): if Jarvis still hears itself, the next step is to hold the mic while it speaks in the chat, as the "Cutting it off" setting already does for active mode.

**"Hey Google, hey Jarvis" (2026-11-29).** The Google Home routine now starts from the phrase "Hey Jarvis" (it was "Jarvis wake up"): Google hears "Hey Google, hey Jarvis" and runs the routine, whose Notify action posts "Hey Jarvis"; `RoutineListener` sees it (only from Google's apps), hides it and wakes active mode. `RoutineTrigger.matches` (shared, tested) accepts "hey Jarvis" in any case or with punctuation, and still the earlier "Jarvis wake up", so a routine made before keeps working. The routine screen shows the new phrase and steps, and warns when Active mode is off (nothing is running to wake). Not verified: whether Google's routine accepts a starter phrase that begins with "hey" (the phrase to paste is on the screen; if Google refuses it, any phrase with "Jarvis" and "wake up" still works), and the wake itself on the phone.

**Themes (2026-11-29).** The app is white by default and can wear another skin. Every colour a screen draws is a role of the theme in use: `Ui.Background`, `Ui.Surface`, `Ui.Surface2`, `Ui.Line`, `Ui.Text`, `Ui.Muted`, `Ui.Accent`, `Ui.Secondary`, `Ui.Quiet`, `Ui.Highlight`, `Ui.Ok`/`Warn`/`Bad` (and their chip backgrounds `OkBg`/`WarnBg`/`BadBg`) and six chart colours (`Ui.Chart(i)`), with the words that read on a solid fill (`Ui.OnAccent`, `OnSecondary`, `OnQuiet`, `OnOk`, `OnBad`). The model is in the shared module (`core/theme/ThemeSpec.kt`: `ThemeSpec`, `ThemeParser`, `Themes`, `Contrast`), so it is tested and iOS can use it later; the app side is `Theme.kt` (`Palette`: the numbers as Compose colours and Material's colour scheme, which dialogs, menus, text fields and switches follow; `ThemeStore`: the choice, kept in the `jarvis_theme` preferences, and the list of themes). `Ui` reads the palette from one Compose state, so choosing a theme redraws every screen at once, and `MainActivity` chooses the theme before the first screen is drawn, sets the window colour and makes the status and navigation bar icons follow the theme (not the phone's own light or dark).

*The themes on offer:* Light (white, the default) and Dark (the earlier look) are built in; "Match the phone" (`system`) is Light by day and Dark at night, decided when the app starts. Settings, Appearance (`AppearanceScreen`) lists them as cards with their colours; one tap uses one. *A theme is a little text* (the same for a skin a fork ships and one a person pastes in):

```json
{
  "name": "Sunset",
  "base": "light",
  "colors": { "accent": "#E4572E", "background": "#FFF8F0", "secondary": "#3B2A24" }
}
```

`name` is required (the id is made from it, or given as `id`; `light`, `dark` and `system` are taken); `base` is `light` or `dark` and supplies every colour the theme does not name (`dark: true` with no base starts from Dark, and says the icons in the system bars should be light); `colors` takes any of the roles above as `#RRGGBB`, `#AARRGGBB` or `#RGB`. An unknown role or a bad colour is refused with a message that names it. The words on a solid fill are worked out (near-black or white, whichever reads better) unless the theme names `onAccent` and the others. In the app, "Copy the current theme as text" puts a complete, named-"My ..." copy on the clipboard to edit, and "Paste a theme from the clipboard" reads one, keeps it and uses it ("Remove" forgets it). *For a port or fork:* drop a `.json` file like the one above in `app/src/main/assets/themes/` and it is listed as "shipped with this app" (`forest.json` is the sample); one that cannot be read is skipped and logged.

*Kept honest by tests:* `ThemeTest` checks that each built-in theme names every colour and that its text reads on its backgrounds (7:1 for text, 4.5:1 for muted text, status colours, the words on every button and the chips; 3:1 for chart colours and for a button against the page and a card), and that a theme is read from text, inherits from its base, refuses what it should and survives a copy. `ThemeGuardTest` fails for a colour number or a named colour (grey, black, red...) written into a screen. Not verified on the phone: how the white theme looks screen by screen (the colours come from the code), the sample skin, and the system-bar icons on a phone set to the other mode.

**Gemini opens in the browser by default (2026-11-29).** A hand-off to Gemini (copy the request, open Gemini) now opens gemini.google.com as the chosen Google account unless the person turned "Open Gemini in the browser" off (the stored value `handoff_in_browser` is read as on unless it says `false`, so nobody who chose the app is moved). The Gemini app is used only when it was asked for and is installed. The words say "Gemini", not "the Gemini app".

**Essentials: a focused page of the settings that matter most (2026-11-29).** Settings has grown into a long list, so the person picks the few that matter and they also show on one page, Settings, Essentials (and Chat, the three dots, Essential settings). A setting on Essentials is not a copy: the control is drawn once, by `SettingCatalog` in `SettingControls.kt`, and both its own page and Essentials call it (`SettingRow("<id>", vm)`), writing the same stored value, so the two cannot disagree. The catalog holds 14 settings (active mode, how Jarvis reaches you, how talkative, quiet hours, speaking during calls / when locked / without headphones, how long it waits, cutting it off, the wake and sleep sounds, the phone listening for "Jarvis", run everything on this phone, automatic ranking, Gemini in the browser). Which are on Essentials is the person's choice ("Choose what is here": every setting with a switch and where it is in Settings), kept in its own file `jarvis_essentials`; a new install starts with a suggestion (`EssentialsStore.DEFAULT`: active mode, how Jarvis reaches you, quiet hours, cutting it off, run everything on this phone, Gemini in the browser). To add a setting to the catalog: add a `SettingEntry`, draw it from its own page with `SettingRow`. `EssentialsGuardTest` fails for an inconsistent catalog, a `SettingRow` that names a setting that does not exist, or a page that draws its own copy of a catalog setting (quiet hours, active mode and talkativeness are the three that hang more controls off the same switch, so their pages keep their own as well). Not verified on the phone.

**Offload first (2026-11-29).** Requests go to Gemini first (the first increment of [08](08-gemini-first-and-takeover-plan.md)). `Offload.applies(offloadFirst, handlingHere, source, canHandOff)` decides: not for a wake, not while "you handle it yourself" holds, not when nothing can open Gemini. `Memory.askNow` then reads the message with one cheap model call (`classify`, `SkillText.CLASSIFY_PROMPT`, one word): NONE answers on the phone (the voice session, no memory), SELF runs it here and keeps everything here for `Offload.HANDLE_HERE_MS` (an hour; a plain English "you handle it yourself" is also recognised with no model), WORK is offloaded; no usable model or a failed call counts as WORK. Offloading writes the raw Event as always, adds a `TrayItem` to the tray (`MemorySettings.waiting()`, one store that replaces the fixed sort request and the scattered cards) and returns the card: for a typed request a hand-off card whose prompt is the whole bundle (`HandOff.bundle`: one item is exactly the old prompt, several are a numbered list under one `@jarvis` tag, at most 8 items or 12,000 characters, the rest wait); for a spoken one the bundle is copied at once with an "Open Gemini" notification. `Memory.copyWaiting` is the one place a bundle leaves: it opens Gemini, moves the items to `pendingHandOffs` (so `checkHandOffs` reads memory afterwards and says what changed, and a follow-up look is scheduled) and clears the tray. A card whose request already left copies its own prompt again. The chat band has an always-visible Gemini bar (count, "Copy and open Gemini", or "Open Gemini" with nothing waiting, a list with Drop, and a "Gemini first" button while the one-hour exception holds); the composer has a Gemini button beside Send (the primary one while offload-first is on); the card's second button is "You handle it"; `Memory.remindTray` puts what still waits in front of the person as one card each time the app opens. The switch is "Offload to Gemini first" (Essentials, and the Gemini app page); off, the old routing is back. The older tests that run requests on the phone turn it off in their helper. Not built yet: the proactive notification for what waited too long, zero-model answers from the working set, and the skill's `handoff_done` markers. Not verified on the phone; whether Gemini works through a long bundle in one go is unverified (a smaller bundle size is one constant, `Offload.BUNDLE_MAX_ITEMS`).

**Emails replace the `/u/` numbers (2026-11-29).** The `/u/0`, `/u/1` of a browser depend on the order its Google accounts were signed in, which changes, so the number is gone from the code, the data and the screens. A Google user is an **email**, used for one thing: opening a Google website (AI Studio, Gemini's connector, skill and chat pages) as that user, so the right account opens by default and nobody switches on the page (`GeminiLinks`: `?authuser=<urlencoded email>`; no email gives the plain address). It is never a key, and never sent to a model. Settings, Models & keys, Keys, Google users (`GoogleAccountScreen`) lists the emails the person gave: add one, make one the default (it opens Gemini's connector, skill and chat pages and the hand-off), remove one (a key that used it follows the default again). A Gemini key picks its user on its own card, from a dropdown of those emails ("Opens Google as", `GoogleUserPicker`), and the website button on that card opens AI Studio as that user (`PageTweak(email, url)`, stored on the key as `email`, never a number). An email typed on the first-run key screen or in Setup joins the list. Old data: the stored account numbers are ignored and the email that was given still opens the page. `GeminiLinksTest.noAccountNumberIsLeftInTheCode` fails if `/u/`, a number-valued account or `Who` comes back. **Not verified: that gemini.google.com honours `authuser=<email>`** (Google's other sites do take it): if it ignores it, the page opens as the browser's own account and the person switches there once; and not seen on the phone.

**Five keys per provider, used in turn (2026-11-29).** A free limit is per account, so a provider's keys from up to five accounts (`MAX_KEYS`; `canAddKey`, and `addKey` refuses a sixth) add up. When a request hits a key's limit or the key is refused, `Memory.noteKeyFailed` puts that key aside (`restKey`) until its limit lifts (the reset time the provider gave for a daily limit, 60 seconds for a rate limit with none, 24 hours for a refused key), switches the provider to its next key that is not resting (`rotateKey`: the order they were added, skipping resting ones, the first comes back when its time is up), and the **same model is asked again at once** with the new key (a decision line in the chat: `Groq key "A" is out of limit for now; using "B"`). What the old key's account had held is lifted, because it belongs to that account: the models that rested after its limit (`clearProviderRests`), OpenRouter's daily hold and count, and Gemini's quota pause. With every key resting nothing is switched and the usual route follows (another model, another provider, or wait; the waiting line says every saved key is out of limit). The Keys tab shows "Keys saved (n of 5)" with a Resting chip and when the key is back, a tap on a key uses it at once, and "Add a key from another account" is off at five. Exercised only against fakes (`AccountsTest`, including a full `Memory.ask` where the first key hits its limit and the second answers); never against a real provider's second account.

**Curated default models, and the grey-out rule (2026-11-29).** Free limits are small, so the models ticked by default are a short curated list (`ModelOption.curated`; `ModelCatalog.suggested` and `first` use only these): Gemini 3.8 Flash, 3.6 Flash, 3.5 Flash-Lite, 3.1 Flash-Lite and 2.5 Flash-Lite, and Groq's GPT-OSS 120B and 20B. The criteria: free, not a preview (a preview can change or go; so Qwen 3.8 27B and Gemini 3 Flash preview are listed but unticked), tool calling, and a provider whose free limit is **per model** (`Provider.perModelLimit`), so one used-up model leaves the others. It is a **judgement from how each free plan works, not a measurement** of what answers on a given key: the key test and the ranking say that. A phone that already has its own ticks keeps them; "Suggested quick/deep" returns to the curated list. A curated model shows a "Recommended" chip in the model lists and its sheet ("recommended" in Allowed models). A provider whose limit is **not per model and is small** is greyed out (`MemorySettings.providerGreyedOut`: OpenRouter while its allowance is the 50 requests a day for the whole account; with credit it is 1000 and it is no longer greyed): its tab is dimmed, its key card says "Small shared limit" and says why, and none of its models is ticked by default (they stay listed). NVIDIA's limit is shared too but about 40 requests a minute, so it is not greyed, and is not curated either (tool calling on its endpoint is unchecked). Its tests: `CuratedModelsTest`.


**The chat's top, the Memory hub and no docs links (2026-11-29).** The top of the chat was about 300 dp on the same background as the conversation (title, chips, a next-look row, two switch rows with a line of explanation each, a setup card, the tabs), so it was hard to tell where the controls ended and the chat began. It is now a `TopBarFrame` band: the title and what is happening, a Stop button while it works, the three dots, and the Jarvis and People tabs. The three dots hold what is not needed all the time: Search messages, Active mode on or off, Everything on this phone on or off, Quiet for an hour, the evening or until tomorrow (or Speak up again), the next look around, and Hide setup reminder. A row of chips appears only when something needs attention (memory is not ready, a key is failing), and setup is one slim row with the step and a Continue button. The search button on the screen is gone. **Memory** (`MemoryPageScreen.kt`) shows only what is needed now: one card with how the connection stands and the single action that state asks for (Sign in, Set up the database, Convert, Use another database, Check connection, or open an unfinished conversion), and one card, **Organise with Gemini**, that is always there: how many things you said and notes with no home are waiting, and a button that copies the request and opens Gemini (it was only a "Sort in Gemini" button on Today, and only when something was unsorted; Today keeps it too). Check connection, sign in again, another database, a password login, Export, Convert earlier memory (with its stage), Aura's console and the setup steps are in the three dots. Memory login, Export and Convert sit on `Page` too, and the Aura steps fold away once an address is saved or you are signed in. The app links to no documentation page (the Neo4j MCP guide link is gone, with `WebSite.NEO4J_DOCS`); `AppLinksGuardTest` fails for a docs site or a `/docs` path, while the pages where a person acts (key pages, Aura's console, credits and billing) stay. Not seen on the phone.

**NVIDIA NIM as a fourth provider (2026-11-28, later).** `Provider.NVIDIA` (optional, like OpenRouter): the same OpenAI-style client at `https://integrate.api.nvidia.com/v1`, keys that start with
`nvapi-`, the keys page `https://build.nvidia.com/settings/api-keys` (an "NVIDIA Build" website button), steps from NVIDIA's quickstart (sign in with an email, Generate API Key, copy), and ten
free models from its public model list (`/v1/models`, no key needed). Its free API is about 40 requests a minute for the account, with no published daily cap (reports, not NVIDIA's pages), so the
OpenRouter daily-allowance rules do not apply to it; a 429 is an ordinary quota. The provider tabs now scroll sideways (five tabs do not fit a narrow phone). **Not verified:** that the models call
tools on NVIDIA's endpoint (no key was available: OpenRouter lists the same models with tools, and the key test is the proof), the real limit of an account, the keys page behind the sign-in, and how
the scrolling tabs look.

**The chat bar's icons, and quiet in words (2026-11-29).** What is used often left the three dots for round icon buttons of their own beside them (`IconAction` in `UiKit.kt`, drawn as vectors like the bottom bar's icons, 40 dp, no icon library): **search** (a magnifier, on the Jarvis tab, lit while the search is open), **active mode** (a person with arms up, blue while Jarvis listens for its name, grey when it does not) and **quiet** (zzz: a tap offers an hour, this evening or tomorrow morning; while Jarvis is quiet the icon is amber, from the theme's warning colour, and one tap speaks up again). The three dots keep Essential settings, You handle it yourself, Everything on this phone, Next look around and Hide setup reminder. `ChatBarGuardTest` fails if search, active mode or a quiet item returns to the menu. **Quiet by typing or talking:** with Gemini first, a typed "leave me alone till 5" was read as work and offloaded (Gemini cannot set the phone's quiet), and the voice model had no quiet tool. The classifier now has a fourth word, QUIET, and a quiet request runs on the phone for that one request (where the model calls `quiet_until`; it is not "you handle it yourself" and does not start the hour), and the voice model has a free `go_quiet(until, reason)` call that sets the quiet at once (no memory request, no model behind it; the voice prompt now always carries the local time so "for an hour" becomes a time). `Memory.quietUntilLocal` reads the time, ignores one that cannot be read or has passed, and plans the next look around again. Not seen on the phone; the classifier's QUIET word and the voice call against a real model are not verified.

**The journal, Today's actions, `show_screen` and the Wake button (2026-11-29).** The bottom bar is now Chat, Today, **Wake**, Journal, Settings. The **Journal** tab writes the person's own words to the graph with no model (text or Talk), shows them by day, and hands unsorted ones to Gemini, whose skill alone sorts them. **Today** lists what is on today (appointments read-only, routines, what is due soon) and the planned talks; each row has a tick, Skipped, Later (an hour, this evening, tomorrow morning) and Cancel reminder, which make the same writes as a typed request without a model; marking done or skipped also ends the item's reminder; a message bar at the bottom changes anything in words. **`show_screen`** (voice, and typed through the edit lane) opens a screen by name. **Wake** is "Jarvis wake up" as a button, and "Sleep" while a conversation is going. How it is built is in [handover 09](../handover/09-journal-today-screens.md). Not seen on the phone yet.

**The edit lane, the skill in parts, and the lock (2026-11-29).** A typed or spoken "move the device purchase to later" used to be classified (one request), offloaded to the Gemini card as work, and, when insisted on, run through the whole 22k-character skill with model-written Cypher and sent to Gemini again when the quick side escalated (the router's older "Everything on this phone" rule). It is now ONE request in the **edit lane**: a small prompt (4,616 characters) with CANDIDATES from the phone's cache and word search, a few typed tools (`postpone`, `mark`, `remind`, `cancel_talk`, `quiet_until`, `offload`), and the phone writes with the skill's own write shapes (`Templates`) through the offline queue, patches the cache, re-plans the next look and answers in its own words; only deep work leaves through `offload` to the Gemini tray. The skill is split into named parts (`SkillParts`), composed per lane (`SkillKit`), and the Gemini skill (version 5, 23,595 characters) is all of them; the wake lane reads 13,561 characters instead of 22,485. "You handle it yourself" is gone (menu items, card button, bar button, the phrase, the classifier); "Everything on this phone" is greyed out and off until the code is typed. Full design, sizes and the list of what is not done or not verified: [09](09-skill-parts-and-lanes.md). Not seen on the phone; no real model has read the new prompts.

