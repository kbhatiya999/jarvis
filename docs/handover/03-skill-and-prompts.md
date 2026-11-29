# 3. The skill, the prompts, the lanes and the edit lane

Design and rationale: [docs/v3/09-skill-parts-and-lanes.md](../v3/09-skill-parts-and-lanes.md). This page is the code map and the procedures.

## 1. Files

| File | Holds |
|---|---|
| `memory/SkillParts.kt` | every piece of the skill as a named `SkillPart(id, text, tags, geminiOnly)`, plus the host/tool/clock paragraphs as strings; `body(include)` assembles the instructions |
| `memory/SkillKit.kt` | `Lane` (`EDIT, ANSWER, WAKE, DEEP`), `Spec` per lane (which part ids, host/tools/clock paragraph, size budget), `compose(lane, ...)` |
| `memory/SkillText.kt` | the public composers: `build(...)` (phone, lane chosen by flags), `gemini()`, `convertSection()`, `convertInstructions()`, `digest()`, `PROFILE_QUERY`, `SKILL_VERSION` |
| `memory/Templates.kt` | runs the skill's write shapes as code: `cypher(part)`, `parameters(part)`, `bind(part, tz, by, params, atMs, ids)` |
| `memory/EditLane.kt` | `EditTools`, `EditPlan`, `Candidate`/`EditCandidates`, `EditLane.decide`, `EditWrites` |
| `memory/GeminiSkill.kt` | name, description and instructions for the Gemini app; builds `docs/v3/gemini-skill.md` |
| `memory/PhoneTools.kt`, `memory/GraphTools.kt`, `core/Tools.kt` | tool definitions: the phone's own, the graph's three, the voice model's |
| `memory/CallLog.kt`, `memory/PromptParts.kt` | the Model calls screen: records every call, labels its purpose, splits the system prompt into named sections by their headings |
| `core/Prompts.kt`, `Jarvis.systemPrompt`, `memory/Wake.kt` (`WakeSituation`), `memory/HandOff.kt` | the voice prompts, the wake situation text, the Gemini paste wrapper |

## 2. Parts

- Ids by family: `persona`; `graph.header|para|notes|want|acting|journal|world|edges|active|visibility`; `filing`; `filing.journal`; `shapes.header`; `shape.capture|fileTask|fileInbox|result|planStep|postpone|cancelTalk|logTalk|markSorted|keepPrivate|archive|journal|moodReading|markJournalSorted|deleteJournal`; `charter.header|a1|a1Guard|a2a4|p|ugh`; `ask.header|today|result|later|journal|standing|lookback|recall|beliefs|why|profile|can|stored`; `queries.header`; `query.today1|today2|today3|slipping|missed|checkin|recall|beliefs|why|fresh|inbox|unsortedCount|journal1|journal2`. **The journal ones (`graph.journal`, `filing.journal`, `shape.journal|moodReading|markJournalSorted|deleteJournal`, `ask.journal`, `query.journal1|2`) are Gemini-only** (`SkillPart.geminiOnly`): `SkillKit` leaves them out of every phone lane, so they exist only in `SkillText.gemini()` and the convert text; the phone runs only `shape.journal` and `shape.deleteJournal`, as code through `Templates`. See [09](09-journal-today-screens.md) 1.1 to 1.3.
- Not parts (strings in the same object): `TOOLS_PHONE`, `CLOCK_PHONE`, `TOOLS_GEMINI`, `CLOCK_GEMINI`, `TOOLS_EDIT`, `CLOCK_EDIT`, `KINDS_OF_WORK`, `HOST_PHONE`, `HOST_PHONE_DEEP`, `HOST_PHONE_WAKE`, `HOST_EDIT`, `HOST_GEMINI`, `WAKE` (wake rules), `CONVERT_MODE`, `CONVERT_QUERIES`, `THIRD_PARTY`.
- Kotlin raw strings read `$` as a template, so the text uses `§` for `$` (query parameters); `part()` swaps it. Placeholders filled by the composer: `{{TZ}}` (quoted zone, or `$tz` in the Gemini text), `{{BY}}` (`'phone-skill'`, or `'gemini:<version>'`), `{{CALLS}}`, `{{TOOLS}}`, `{{CLOCK}}`, `{{HOST}}`, `{{PROFILE}}`.
- `SkillParts.body { include }` builds blocks (persona; tools; clock; graph lines; `filing` + shapes; charter; playbook + the `{{HOST}}` line; queries). A group heading is emitted only when something under it is included.
- `SkillPartsTest` guarantees: ids unique, no `§` left, no stray blank space, the Gemini text holds every part word for word, the body reads in list order.

## 3. Lanes (`SkillKit`)

| Lane | Used by | Parts | Host / tools / clock | Budget (chars) | Measured |
|---|---|---|---|---|---|
| `EDIT` | `Memory.editFirst` | persona, `graph.header|want|acting|active|visibility`, `charter.a2a4|ugh` | `HOST_EDIT`, `TOOLS_EDIT`, `CLOCK_EDIT` | 5,000 | 4,857 |
| `ANSWER` | classic quick run (`SkillText.build` default) | all except Gemini-only | `HOST_PHONE`, `TOOLS_PHONE`, `CLOCK_PHONE` | 23,000 | 22,485 |
| `WAKE` | `runWake` (`build` with `wake != null`) | no playbook, no filing, three shapes (plan step, postpone, log talk), six queries, graph basics, whole charter | `HOST_PHONE_WAKE` | 14,500 | 13,561 |
| `DEEP` | heavy run on the phone (`build(deep = true)`) | all except Gemini-only | `HOST_PHONE_DEEP` | 23,000 | 22,280 |
| Gemini app | `SkillText.gemini()` | all, in the fixed order | `HOST_GEMINI`, `TOOLS_GEMINI`, `CLOCK_GEMINI` | none (27,317 now; convert 40,765) | |

`compose` adds after the body: the third-party notice (when the provider is third-party), the wake rules and `THE SITUATION` (wake), the spoken-answer rule (voice), `THE USER` profile, the local time and zone, `WHAT YOU ALREADY KNOW` (or `CANDIDATES` for the edit lane), `YOUR WORDS` (the captured Event id), `ALREADY SAVED` (deep). `SkillKit.staticChars(lane)` is the size before those. `SkillKitTest` prints the table (`-i` shows it) and fails over budget.

## 4. Templates

`Templates` takes the statement off the very line of a `shape.*` part (from its first `MATCH`/`CALL db`/`CREATE (` up to the `   (` note), so Gemini reads the statement the phone runs.

- `bind(part, tz, by, params, atMs, ids)`: fills `{{TZ}}`, `{{BY}}`; `<the time>` becomes `datetime({epochMillis: $atMs})` (needs `atMs`); every `randomUUID()` becomes `$id0`, `$id1`... (the phone chooses and returns them in `Bound.ids`); then checks that every `$param` the text names is given and none is left over (throws `IllegalArgumentException`).
- Because ids are fixed at bind time, a write sent again carries the same ids; the unique-`id` constraints refuse the copy and `WriteQueue.flush` counts "already exists with label" as sent.
- `TemplatesTest` lists the parameters of every shape (adding a shape means adding it there), and checks the Gemini text holds each exact statement. `LiveNeo4jTest` runs them on a real database.

## 5. The edit lane (`Memory.editFirst`)

1. Models: `fallbackOrder(LIGHT)` filtered to usable providers, up to 3 tried; a model failure goes to `noteKeyFailed` and the next one; **all failing -> offload to the tray** (with `capture`).
2. Candidates (free, on the phone): `EditCandidates.build(workingSet, searchHere(text), privateAllowed)`: planned talks (kind `planned`, id = the want's id), deadlines, routines, then word-search hits with an id (kinds as in the catalogue, `said` for raw words); deduped by id, capped at 12, private ones withheld from third parties. Rendered `id | kind | title | when`. Appointments have no id and are not candidates.
3. Prompt: `SkillKit.compose(Lane.EDIT, ...)`, plus the last 4 chat lines and the request. **One request** (`EditLane.decide`, 30 s), tools `EditTools.all` = `postpone`, `mark`, `remind`, `cancel_talk`, `quiet_until`, `journal`, `show_screen`, `note`, `offload`.
4. The reply: no tool calls -> `EditPlan.Reply(text)` (small talk, an answer, or a question such as "which one?"); an `offload` call -> `EditPlan.Offload`; a `note` call -> `EditPlan.Note` (`Memory.note`: save the words as `said`, queue them in the tray for Gemini, [10/1.1](10-gemini-account-hyper-wake.md)); otherwise `EditPlan.Act(calls)`.
5. `Memory.applyCalls` (called by `act` for a model's calls, and by `editNow` for a tap on Today) runs each call: `quiet_until` -> `quietUntilLocal` (no graph); `show_screen` -> `showScreen` (asks the app); `journal` -> `Memory.journal` (no `EditWrites`, no raw `said` copy); the rest -> `EditWrites.apply(call, byId, intentions, capture)`:
   - `postpone(id, until, reason)`: id must be a candidate; `until` must parse and be in the future; binds `shape.postpone` (the want's pending steps become `snoozed`, a new planned step is made, `next_nudge_at` moves; the old step's action is kept, default `check-in`).
   - `mark(id, outcome, note)`: outcome in done/partial/missed/skipped; `shape.result` (an `Event` keyed `<want>|<date>`; done sets the want's status). Done or skipped on an item with a planned step also runs `shape.cancelTalk`, so the reminder ends (a refusal of only that second write leaves the result standing).
   - `remind(text, at, about?)`: if `about` is an existing item, `shape.planStep` (action `remind`); otherwise the words are captured first (`capture(..., idWhenQueued = true)`), then `shape.fileInbox` (a Task with no home, `FROM` the Event) and `shape.planStep` on it.
   - `cancel_talk(id)`: `shape.cancelTalk` (pending steps `dismissed`, `next_nudge_at` cleared; the want stays).
   - Each statement is sent now; an unreachable graph queues it (the answer says so and the cache is still patched); no rows -> "I could not find ... nothing was changed"; a refusal -> "memory refused that change"; a made-up id is never written.
6. Then: `patchPlanned`/`dropPlanned`/`patchReported` the cached working set, `planNextWake()`, `refreshWorkingSet()` (skipped when something was queued), and the answer is composed by the phone (`Answer.Replied(text, wrote)`; a caption "ran here on ... · quick edit · 1 request" goes in the chat). No second model request.
7. Not captured: small talk and questions. Captured: anything offloaded or changed.

## 6. The Gemini skill

`GeminiSkill.NAME = "jarvis"`, `CONNECTOR_NAME = "Jarvis Memory"`; `instructions()` = `SkillText.gemini()`; `convertInstructions()` = plain + the convert section (a one-off mode for moving an earlier memory; the user pastes it over the whole skill and pastes the plain text back after). `docs/v3/gemini-skill.md` is **generated** by `GeminiSkillTest`; regenerate with

```bash
JARVIS_WRITE_GEMINI_SKILL=1 mise exec -- ./gradlew :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*GeminiSkillTest'
```

Every Gemini write carries `by: 'gemini:<SKILL_VERSION>'`; the working set reads the newest `gemini:` Event (`geminiBy`), and the app (Today, Gemini app page) tells the user to paste the new text when Gemini's copy is older. **Raise `SKILL_VERSION` whenever the Gemini text changes in a way Gemini should have.**

## 7. Voice, wake and other prompts

Not parts; plain strings: `core/Prompts.kt` (persona, context, language rules, `addressedRules`, `proactive`, `wakeTalk`, `followUp`, `relay`, `timedContext`), `Jarvis.systemPrompt()` (persona + contacts + languages + the time + the working-set summary + chat memory), `WakeSituation.describe` (why now, what was planned, how the person answered lately, can it speak), `HandOff.prompt/bundle` (`@jarvis ... (context: now=..., source=..., captured=..., why handed off: ..., already saved on the phone: ...)`), `SkillText.digest`.

## 8. Safety nets (tests)

| Test | Fails when |
|---|---|
| `PromptGoldenTest` | any text sent to a model changes (length + SHA-256) or `SKILL_VERSION` differs from the pin; update on purpose, `JARVIS_PRINT_GOLDEN=1 ... --tests '*PromptGoldenTest' -i` prints the new table |
| `SkillPartsTest`, `SkillKitTest`, `TemplatesTest` | parts, lanes or templates break their rules (see above) |
| `GeminiSkillTest` | `docs/v3/gemini-skill.md` is stale |
| `LiveNeo4jTest` (opt-in) | a query or template does not run on a real Neo4j; includes the refused duplicate write |
| `EditLaneTest`, `OffloadTest` | the front door misbehaves (one request, no card for a re-time, queue, idempotency, deep -> tray) |
| `CallLogTest` | the prompt's sections are no longer recognised by `PromptParts` (it finds them by their headings) |

## 9. Procedures

- **Change a prompt:** edit the part in `SkillParts`; run `SkillKitTest` (size), `PromptGoldenTest` (update the line on purpose), `GeminiSkillTest` (regenerate the doc), `LiveNeo4jTest` if a query/template changed; if Gemini should see it, bump `SKILL_VERSION` and the pin in `PromptGoldenTest`.
- **Add a write template:** add `shape.*` (one line: `- label: STATEMENT   (note)`), put it in `SkillParts.SHAPES`, add its parameters to `TemplatesTest`, run it in `LiveNeo4jTest`, bump the version. Use `randomUUID()` for new ids and `<the time>` for a moment.
- **Add an edit tool:** `EditTools` (definition), a branch in `EditWrites.apply` (use a template), the name in `EditLaneTest`'s tool list, a line in `HOST_EDIT` only if the model needs a rule.
- **Add a lane:** a `Lane` value and a `Spec` in `SkillKit.specs` (parts, host, budget); nothing else changes. The `CallPurpose` label for the Model calls screen is in `CallLog.kt`.
- Adding a heading-level section to the prompt means `PromptParts` (and `CallLogTest`) must learn it.

## 10. Known duplicates and limits

- The working-set query and the prompt's TODAY queries describe the same facts in two shapes; `Capture.STATEMENT` is a hand-written variant of `shape.capture` (it is a `MERGE` with a channel). A test comparing them on a seeded graph is not written.
- `docs/v3/lab/model.py` holds a third copy of the write shapes (Python); the lab is a schema dry run, not a model benchmark.
- No real model has read the edit-lane or wake prompts yet (only fake models); see [08](08-decisions-gaps-gotchas.md).

## Changed by page 09 (journal, Today actions, Wake)

- **09/1.1** done: the Gemini-only flag, section 2 above.
- **09/1.2** done: the journal parts, section 2 above and [09](09-journal-today-screens.md).
- **09/1.3** done: four write shapes (`TemplatesTest` lists their parameters), [09](09-journal-today-screens.md).
- **09/1.4** done: version 6; only the Gemini hashes moved, [09](09-journal-today-screens.md).
- **09/2.4** done: the edit lane's `journal` and `show_screen` tools (section 5 above), `HOST_EDIT` one bullet longer; see [09](09-journal-today-screens.md).
- **09/2.6** done: done/skipped ends the planned step (section 5 above).

## Added by page [10](10-gemini-account-hyper-wake.md)
- The edit lane's `journal` call no longer writes: it asks (Private, Normal, Not a journal) first ([10](10-gemini-account-hyper-wake.md) 6.1, 6.2); `note` saves and queues something new ([10](10-gemini-account-hyper-wake.md) 1.1).
- The Gemini skill is version 7: it asks before reading the journal, each conversation, and asks private or normal before writing an entry ([10](10-gemini-account-hyper-wake.md) 6.3). Raise the version again whenever the Gemini text changes.
