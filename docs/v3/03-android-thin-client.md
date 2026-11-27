# Android thin client: architecture

Status: **draft, 2026-11-27.** Design only; no code written for it yet. Parent: [00-spec.md](00-spec.md). The skill it
runs: [02-jarvis-skill.md](02-jarvis-skill.md). Constraints from `AGENTS.md`: Android only; new logic goes in
`shared/commonMain` without Android-only APIs so the iOS targets keep compiling; no iOS UI or wiring.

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

- One dropdown **per role** (voice, light, heavy), filtered to models whose `roles` include it and whose provider has a
  key and is allowed by the toggle.
- **"Add my own model"**: a text field per provider. The name is stored on the phone, appears in that provider's
  dropdowns, and is passed through unchanged. If the provider rejects it, the app says so and falls back to the last
  working choice. User-added names carry no role: they are offered in every role dropdown for that provider.
- The default list is **edited by hand per release** and a build step warns when an id is unknown to the provider
  (spec Q10). **No model ids are fixed in this doc**: ids change often; the one existing constant is the Live voice model.
- Selected models and custom names are plain preferences (not secrets). Keys are secrets.

## 4. The router

A pure function `route(request, state) -> Route`, in `commonMain`, with unit tests.

### 4.1 Inputs

| Input | Values |
|---|---|
| `source` | voice, text, alarm, notification |
| `taskClass` | light or heavy (4.3) |
| `toggle` | powerful models ON or OFF |
| `keys` | which provider keys exist |
| `network` | online or offline |
| `neo4j` | reachable or not (last health check) |
| `quota` | Gemini free-tier limit recently hit |

### 4.2 Outputs (a `Route`)

- `Local(model)`: run `SkillRuntime` with that model.
- `HandOff(prompt)`: copy and open the Gemini app.
- `VoiceOnly`: answer from the live voice model; no memory (offline, or the request needs none).
- `Defer(reason)`: queue it and say why (offline, no key).

### 4.3 Rules (first match wins)

| # | Condition | Route |
|---|---|---|
| 1 | request needs no memory (chit-chat, "what time is it", end conversation) | `VoiceOnly` |
| 2 | Neo4j unreachable or no credentials | `VoiceOnly`, and say memory is unavailable; never pretend a write happened (H2) |
| 3 | toggle ON | `Local(best model in the pool for this class)` |
| 4 | toggle OFF and class is **light** | `Local(Gemini light model)`; if the Gemini quota is hit, `Defer` or `HandOff` |
| 5 | toggle OFF and class is **heavy**, `source` is voice or text | `HandOff` |
| 6 | toggle OFF and class is heavy, `source` is alarm | `Local(Gemini model)` with a reduced plan; the user cannot paste at 3 a.m. (spec Q6 to tune) |
| 7 | no usable provider | `Defer` |

Toggle ON never produces `HandOff`. Toggle OFF never calls Groq or OpenRouter.

Task classes (starting point, tune with real use; spec Q6):

| Class | Examples (commands from the skill) |
|---|---|
| **light** | capture ("tell me things"), done/skipped, `today`, `check`, `profile`, `set`, `help`, `status`, `why` |
| **heavy** | a new deadline intention (backward planning, A1), `brief` over many items, `recall` across history, `beliefs` review, reflection and consolidation, anything that rewrites many nodes, `nuke` and migrations |

Classification: **command word first** (cheap, deterministic); otherwise a small Gemini call that returns `light` or
`heavy`; if that fails, default to `heavy`'s safe side (no write is made on the guess).

### 4.4 From voice

Gemini Live handles ordinary talk. When a spoken request needs memory, the voice model calls the function
`ask_jarvis(request)`, which runs the router:

- `Local`: the result is returned to the voice model, which speaks it.
- `HandOff`: the function returns a short instruction ("I've copied it; open Gemini and paste"), and the app also
  shows a notification with an "Open Gemini" action.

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

## 7. Scheduler

`AgentAndroid` already provides exact alarms, re-arming after reboot, idempotency and a journal. v3 adds a source of
wake-up times:

- After any write (local or discovered by re-reading), the app asks the graph for `min(next_action_at, next_nudge_at)`
  of active wants and schedules one alarm (replacing the previous).
- When the alarm fires: `route(source = alarm)`, run the check (`check` / A1 guard), speak or notify only if the
  skill decides to speak; "stay silent" is a judged outcome and is logged (P2).
- Alarms work with the toggle OFF using the Gemini model (rule 6); the full A1 guard runs locally so the Gemini
  runtime's limit (acts only when messaged) does not apply to the phone.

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

## 9. Data on the phone

| Data | Where | Notes |
|---|---|---|
| API keys, Neo4j password | secrets store (Android Keystore-backed) | never logged |
| toggle, model picks, custom model names | plain preferences | |
| profile cache, last `min(next_*)`, pending hand-offs | key-value store | rebuildable from the graph |
| conversation memory and decisions | existing `Conversation` store | |
| the memory of the person | **not on the phone** | in Neo4j |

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
