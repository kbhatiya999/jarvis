# Jarvis v3: spec

Status: **draft, 2026-11-27.** Written from the decisions of that day; nothing here is built yet. Open questions are
in section 10; each has a recommended default so work can start.

## 1. What Jarvis is

Jarvis holds a living model of one person and, moment by moment, does the single most valuable thing it can to help
that person's life go the way they want, or stays silent. It is **not a to-do app** (delete tasks and reminders and the
design must survive) and it is **active, not passive** (sense, estimate, smallest effective push). The drift detector
is the Charter (lines A1 to H2) in [02-jarvis-skill.md](02-jarvis-skill.md); the user stories are the six scenarios
in [01-usecases/](01-usecases/00-index.md).

## 2. The v3 shape in one paragraph

**One skill, one database, two places to run it.** The **Jarvis skill** is a set of instructions plus a graph schema.
The **memory** is a Neo4j AuraDB graph. The skill can run in the **Gemini app** (the user pastes a prompt; Gemini's
own powerful models reach the graph through the Neo4j "Jarvis Memory" connector) or **inside the Android app** (the
app calls an LLM provider and talks to the graph itself). A small **router** in the app decides which. There is
**no bridge** and no second database.

## 3. Scope

**In v3**
- The Jarvis skill and its memory schema, runnable in Gemini and in the Android client from the same text.
- A thin Android client: voice, router, local skill runtime, Gemini hand-off, scheduler, transparency UI.
- A "powerful models" toggle that moves everything into the client and adds Groq and OpenRouter models.
- A build-time model catalogue shown as dropdowns, plus user-added model names per provider.

**Out of v3** (parked, see [04-stalled-ideas-details.md](04-stalled-ideas-details.md))
- The MCP bridge (Gemini speaking through the phone) and its Cloudflare/ngrok setup.
- SurrealDB as the person-model store, and server-side embeddings.
- iOS work. `AGENTS.md`: Android only; `shared/` stays Kotlin Multiplatform with the iOS targets compiling.
- Ledger/EMI rows (phase 2), voice cloning, group channels.

## 4. Decisions

| # | Decision | Source |
|---|---|---|
| D1 | Memory = **Neo4j AuraDB** through the **skill**; no other store in v3 | user, 2026-11-27 |
| D2 | **No bridge.** For a powerful model, ask the skill in Gemini (clipboard prompt, open Gemini, user pastes), unless the toggle is on | user |
| D3 | **Router in the Android app** picks: run the skill locally, or hand off to Gemini | user |
| D4 | **Gemini voice** (Live API) is always there for basic things | user |
| D5 | **Other Gemini models** are always available to the router (same key) | user |
| D6 | **Toggle "powerful models"** ON: no hand-off, everything runs in the client, with **Groq** and **OpenRouter** models added to the pool | user |
| D7 | **Model choices are dropdowns compiled into the build**; the user may add their own model name per provider | user |
| D8 | The bridge and SurrealDB are **removed from code**, their details kept in the stalled-ideas doc | user |
| D9 | **One skill text for both runtimes**: the same instructions and the same three tool names (`get-schema`, `read-cypher`, `write-cypher`) | proposed |
| D10 | **Neo4j is the sync point.** Whatever the skill writes (in Gemini or on the phone) the app reads back; no return channel is needed | proposed |
| D11 | **The memory schema is as close to PARA as the use cases allow**: [06-para-schema.md](06-para-schema.md). It replaces D′.1 and the `docs/v2/` experiments as the proposed schema | user, 2026-11-27 |

## 5. Architecture

```
            +-----------------------------  Android app (thin client)  -----------------------------+
 voice ---> | Gemini Live voice (always)                                                            |
 text  ---> | Router  --- rules + toggle + keys + connectivity --->  Route                          |
 alarm ---> |   |                                                                                    |
            |   +--> LOCAL: SkillRuntime = skill text + LLM provider + Neo4j client (tools)          |
            |   |            providers: Gemini API (always), Groq + OpenRouter (toggle on)           |
            |   +--> HAND-OFF: copy "@jarvis ..." prompt to clipboard, open Gemini app               |
            |   Scheduler (exact alarms) <--- next_action_at / next_nudge_at read from the graph     |
            +-------------------------------------+-----------------------------+--------------------+
                                                  |                             |
                                   Neo4j AuraDB (the graph)  <---  Gemini app: skill "jarvis" +
                                   Jarvis Memory connector         "Jarvis Memory" connector (Task mode)
```

| Part | Does | Does not |
|---|---|---|
| Gemini app + skill | runs heavy work with Gemini's own models; writes the graph through the connector (asks before writes) | reach the phone: no push back |
| Neo4j Aura | holds the memory; is the only shared state | run logic |
| Android client | captures, routes, runs the skill locally, schedules, shows every decision | hold the model of the person (the graph does) |

Details: [03-android-thin-client.md](03-android-thin-client.md).

## 6. Execution modes

| | Toggle OFF (default) | Toggle ON ("powerful models") |
|---|---|---|
| Voice, basic chat | Gemini Live | Gemini Live |
| Light skill work (capture, today, check-in, done/skipped, profile) | local, Gemini API model | local, best light model in the pool |
| Heavy skill work (plan with backward planning, brief over a lot of history, recall across the graph, reflection, schema changes) | **hand off to Gemini app** | **local**, Groq / OpenRouter / Gemini powerful model |
| Hand-off to the Gemini app | allowed | never |
| Needs | Gemini key (voice, light), Neo4j credentials | Gemini key (voice), Neo4j credentials, Groq and/or OpenRouter key |

The router's rule table is in [03-android-thin-client.md](03-android-thin-client.md) section 4.

## 7. Memory schema

**PARA-close schema** ([06-para-schema.md](06-para-schema.md)): every item is a Note with one home (Project, Area, Resource or the
inbox) and inactive things move to the Archive; around that backbone sit the acting layer and world layer the use cases force. Built by the
iteration loop in [05-para-schema-iterations.md](05-para-schema-iterations.md) and checked on a real Neo4j: 10 scenarios, 170
assertions, 0 failures ([lab/](lab/)). D′.1 ([../schema/01-model.md](../schema/01-model.md)) stays as the earlier reference and as the
source of the query templates still to be ported. The skill keeps the schema as a swappable section
([02-jarvis-skill.md](02-jarvis-skill.md) section 3).

## 8. Build and dev changes made with this spec (2026-11-27)

The bridge and SurrealDB were removed from the Android build and dev tooling; see
[04-stalled-ideas-details.md](04-stalled-ideas-details.md) for what existed and how to restore it.

- Deleted: `bridge/`, `scripts/bridge-*.sh`, `scripts/cloudflare.sh`, `.github/workflows/bridge-deploy.yml`,
  `app/.../GeminiScreen.kt`, the "Connect Gemini" menu item, `BuildConfig.BRIDGE_URL`, the `BRIDGE_URL` step in
  `scripts/build.sh`.
- Trimmed: `mise.toml` (bridge tools and tasks), `Tiltfile` (bridge resources and button), `fnox.toml` (Cloudflare,
  bridge, ngrok and SurrealDB variables).
- **Left on purpose** (iOS hold): `shared/.../GeminiBridge.kt` and its test and fixture, the `isBridge` branches in
  `Relay.kt` / `Tools.kt`, and the iOS app and iOS build scripts. See Q8.

## 9. Delivery order (smallest useful steps)

1. **Skill v3 on Gemini.** Apply the PARA-close schema ([06](06-para-schema.md), DDL in `lab/model.py`) to a disposable Aura instance, write the skill text, pass the freeze
   criteria in Task mode. No app work.
2. **Neo4j client + SkillRuntime in the Android app**, local only, Gemini API model, one command (`today`).
3. **Router and hand-off** (clipboard prompt, open Gemini).
4. **Toggle, model catalogue, Groq and OpenRouter providers.**
5. **Scheduler reads the graph** (`next_action_at`), so proactive nudges work without Gemini.
6. Migrate the live graph to the v3 schema (the regression suite is the gate).

**Status 2026-11-28:** steps 2 to 4 are built in the Android app ([03](03-android-thin-client.md) section 14). Step 1 was not done as
written: the app carries its own new skill text for the PARA-close schema, run on the phone but not yet tried in Gemini. Step 6 became
a **conversion** (the earlier memory copied whole into the database, drafted by rules, formed by Gemini, and proved lossless by a program; replacing the
existing database in place only after a verified backup; [03](03-android-thin-client.md) "Converting the earlier memory"); it passed on a real Neo4j with kb's real
export and has not yet run on the real Aura. Step 5 is not built.

## 10. Open questions

Each has a recommended default; none blocks step 1.

| # | Question | Recommended default |
|---|---|---|
| Q1 | ~~Which schema is v3's backbone?~~ **Answered 2026-11-27:** as close to PARA as the use cases allow, built and dry-run in [06-para-schema.md](06-para-schema.md). Awaiting kb's review of it | done |
| Q2 | **Where does the skill text live as the source of truth?** This repo, the public repo `kbhatiya999/jarvis-memory` (builds `instructions.txt` into releases), or a `:JarvisConfig` node in the graph that both runtimes read | `:JarvisConfig` in the graph (D′.1 already has the node); this repo keeps the spec, the other repo keeps the build |
| Q3 | **Which graph version is live today?** The skill doc says v1 (6 spheres, Intention/Event/Fact); the handover says release v9, "schema 3", 7 spheres; the notes call it v3 | Check with a `jarvis status` before step 1; treat the live graph as disposable for migration |
| Q4 | **How does the Android client reach Neo4j?** Aura Query API (HTTPS, user and password stored in the phone's secrets) is the simplest; the MCP endpoint needs an OAuth client on Android. The Query API on Aura Free is **unverified** | Query API; verify on Aura Free in step 2 |
| Q5 | **Privacy toward third-party providers.** `private` and `vault` nodes sent to Groq or OpenRouter leave Google's and Neo4j's trust boundary | Send `normal` only; `private` with a per-provider opt-in; `vault` never |
| Q6 | **Who classifies a request as light or heavy?** Fixed rules by command, or a cheap model call for free text | Rules first; a Flash-Lite-class call only for unmatched free text |
| Q7 | **Write confirmation on the phone.** Gemini Task mode asks before every write. Local runs: ask always, or only for destructive statements (delete, nuke, bulk change) | Auto for normal writes, always ask for destructive ones and for `vault` |
| Q8 | **Remove the shared bridge code too?** It needs iOS Swift edited, which `AGENTS.md` forbids until the hold is lifted | Leave until the hold is lifted or you approve a minimal iOS edit |
| Q9 | **The Jarvis-to-Jarvis contact relay (ntfy) and `Contacts`.** Not part of v3; the bridge used it as a transport. Keep, park, or drop | Keep untouched; revisit with use case 5 |
| Q10 | **Model catalogue ownership.** Who updates the list of model ids per release, and is it checked against each provider's model list at build time | A hand-edited Kotlin list, with a build step that warns when an id is unknown |
| Q11 | **Hand-off return signal.** With no bridge, the phone learns a Gemini task finished only by re-reading the graph. Is that enough, or does the skill write a "speak this" node | Re-read on app open and on the next alarm; add a `pending speech` node only if users miss the push |
| Q13 | **Keep `Resource`?** No scenario of kb's six needs one (only the lifecycle test and the fresh messages use it); it stays for PARA fidelity | Keep |
| Q14 | **Collapse Task, Routine and Appointment into one `Task`** with optional recurrence and start time? Fewer labels, one fewer type fork; touches about fifteen reads and changes nothing about filing | No, keep three |
| Q15 | **Which of D′.1's remaining templates to port** to the PARA-close schema (about half are done: the ones the scenarios use) | Port on demand, from the competency questions |
| Q12 | **Voice into the skill.** Gemini Live handles basic talk; when a spoken request needs memory, does the voice model call `ask_jarvis` (a function tool) and wait for the local runtime | Yes, as a function tool; hand-off cases answer "copied, open Gemini" |

**Defaults the code took on 2026-11-28** (the recommended ones; kb has not reviewed them): Q2 the skill text is bundled in the app.
Q4 both ways in, OAuth through Aura's hosted MCP first (kb's choice, 2026-11-28) and the Query API with the database password as the fallback; neither has reached a real Aura yet. Q5 and Q7 as recommended. Q6 rules, then a small Gemini
call, then heavy. Q10 a hand-edited Kotlin list, with a Test button in the app instead of a build step. Q11 the graph is re-read when
the app opens. Q12 `ask_jarvis` is a function tool of the voice model. Q8 the shared bridge code is untouched.

## 11. Document map

| Doc | Content |
|---|---|
| [00-spec.md](00-spec.md) | this file |
| [01-usecases/](01-usecases/00-index.md) | copy of the six user scenarios and the gap list (originals in `docs/usecases/`) |
| [02-jarvis-skill.md](02-jarvis-skill.md) | the skill: structure, Charter, commands, hand-off prompt, tool contract, verified baseline |
| [03-android-thin-client.md](03-android-thin-client.md) | router, providers, model catalogue, local runtime, hand-off, scheduler, settings |
| [04-stalled-ideas-details.md](04-stalled-ideas-details.md) | the bridge and SurrealDB, with restore instructions |
| [05-para-schema-iterations.md](05-para-schema-iterations.md) | the schema loop: yardstick, every run, what it found, decisions |
| [06-para-schema.md](06-para-schema.md) | **the memory schema**, its departure ledger, competency-question map and evidence |
| [lab/](lab/) | the executable dry run (Python, Cypher, throwaway Neo4j in Docker) |

Older design material stays where it is: [../schema/](../schema/00-index.md), [../primer/](../primer/00-index.md),
[../discussions/](../discussions/discussion-1.md), [../para/](../para/00-index.md), [../v2/](../v2/00-index.md).
