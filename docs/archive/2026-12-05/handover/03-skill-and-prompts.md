# 3. The skill, the prompts, the lanes and the edit lane

Design and rationale: [docs/v3/09-skill-parts-and-lanes.md](../v3/09-skill-parts-and-lanes.md). This page is the code map and the procedures.

## 1. Files

| File | Holds |
|---|---|
| `memory/SkillParts.kt` | every piece of the skill as a named `SkillPart(id, text, tags, geminiOnly)`, plus the host/tool/clock paragraphs as strings; `body(include)` assembles the instructions |
| `memory/SkillKit.kt` | `Lane` (`EDIT, ANSWER, READ, WAKE, DEEP, BRIEF`), `Spec` per lane (which part ids, host/tools/clock paragraph, size budget), `compose(lane, ...)` |
| `memory/SkillText.kt` | the public composers: `build(...)` (phone, lane chosen by flags), `gemini()`, `convertSection()`, `convertInstructions()`, `digest()`, `PROFILE_QUERY`, `SKILL_VERSION` |
| `memory/Templates.kt` | runs the skill's write shapes as code: `cypher(part)`, `parameters(part)`, `bind(part, tz, by, params, atMs, ids)` |
| `memory/EditLane.kt` | `EditTools`, `EditPlan`, `Candidate`/`EditCandidates`, `EditLane.decide`, `EditWrites` |
| `memory/GeminiSkill.kt` | name, description and instructions for the Gemini app; builds `docs/v3/gemini-skill.md` |
| `memory/PhoneTools.kt`, `memory/GraphTools.kt`, `core/Tools.kt` | tool definitions: the phone's own, the graph's three, the voice model's |
| `memory/CallLog.kt`, `memory/PromptParts.kt` | the Model calls screen: records every call, labels its purpose, splits the system prompt into named sections by their headings |
| `core/Prompts.kt`, `Jarvis.systemPrompt`, `memory/Wake.kt` (`WakeSituation`), `memory/HandOff.kt` | the voice prompts, the wake situation text, the Gemini paste wrapper |

## 2. Parts

- Ids by family: `persona`; `graph.header|para|notes|want|acting|journal|basics|talk|capture|world|edges|active|visibility`; `filing`; `filing.journal`; `filing.captures`; `shapes.header`; `shape.capture|fileTask|fileInbox|result|planStep|postpone|cancelTalk|ackTalk|setRepeat|talk|geminiSession|logTalk|basics|markSorted|keepPrivate|archive|journal|moodReading|markJournalSorted|deleteJournal|linkCapture|settleCapture|endWant|moveTime|editItem`; `charter.header|a1|a1Guard|a2a4|p|ugh|truth`; `ask.header|today|planned|basics|session|result|later|journal|standing|lookback|inbox|recall|beliefs|why|profile|can|stored`; `queries.header`; `query.today1|today2|today3|slipping|missed|checkin|planned|basicsAge|recentTalks|talksAbout|recall|beliefs|why|fresh|inbox|unsortedCount|journal1|journal2|capturesCount|captures|same`. **The journal ones (`graph.journal`, `filing.journal`, `shape.journal|moodReading|markJournalSorted|deleteJournal`, `ask.journal`, `query.journal1|2`) are Gemini-only** (`SkillPart.geminiOnly`): `SkillKit` leaves them out of every phone lane, so they exist only in `SkillText.gemini()` and the convert text; the phone runs only `shape.journal` and `shape.deleteJournal`, as code through `Templates`. See [09](09-journal-today-screens.md) 1.1 to 1.3. **The Basics ones (`graph.basics`, `shape.basics`, `ask.basics`, `query.basicsAge`, 14/3.1) and the session record (`shape.geminiSession`, `ask.session`, 14/8.4) are Gemini-only too** for now (the phone only reads the record; its own writer comes with the briefs, 14/7); `shape.basics` is still a `Templates` shape (`Templates` now also starts a statement at `MERGE (`).
- Not parts (strings in the same object): `TOOLS_PHONE`, `CLOCK_PHONE`, `TOOLS_GEMINI`, `CLOCK_GEMINI`, `TOOLS_EDIT`, `CLOCK_EDIT`, `KINDS_OF_WORK`, `HOST_PHONE`, `HOST_PHONE_DEEP`, `HOST_PHONE_WAKE`, `HOST_EDIT`, `HOST_GEMINI`, `WAKE` (wake rules), `CONVERT_MODE`, `CONVERT_QUERIES`, `THIRD_PARTY`.
- Kotlin raw strings read `$` as a template, so the text uses `§` for `$` (query parameters); `part()` swaps it. Placeholders filled by the composer: `{{TZ}}` (quoted zone, or `$tz` in the Gemini text), `{{BY}}` (`'phone-skill'`, or `'gemini:<version>'`), `{{CALLS}}`, `{{TOOLS}}`, `{{CLOCK}}`, `{{HOST}}`, `{{PROFILE}}`.
- `SkillParts.body { include }` builds blocks (persona; tools; clock; graph lines; `filing` + shapes; charter; playbook + the `{{HOST}}` line; queries). A group heading is emitted only when something under it is included.
- `SkillPartsTest` guarantees: ids unique, no `§` left, no stray blank space, the Gemini text holds every part word for word, the body reads in list order.

## 3. Lanes (`SkillKit`)

| Lane | Used by | Parts | Host / tools / clock | Budget (chars) | Measured |
|---|---|---|---|---|---|
| `EDIT` | `Memory.editFirst` | persona, `graph.header|want|acting|active|visibility`, `charter.a2a4|ugh` (not `charter.truth`: its host paragraph carries the routing, 14/2.5) | `HOST_EDIT`, `TOOLS_EDIT`, `CLOCK_EDIT` | 7,000 (6,900 until skill 15, 40/4.4) | 6,544 |
| `ANSWER` | classic quick run (`SkillText.build` default) | all except Gemini-only | `HOST_PHONE`, `TOOLS_PHONE`, `CLOCK_PHONE` | 27,300 | 26,597 |
| `READ` | a quick run that may only read (19/5.1): `SkillRuntime.run(readOnly = true)` with `RunKind.QUICK` and `fastReads` set, which behind the inbox wall is every typed or spoken request, `consult_mind` and the whisper (`build(read = true)`) | persona, the whole graph vocabulary, `charter.a2a4|ugh|truth`, the playbook's reading answers (`ask.today|planned|standing|lookback|beliefs|why|profile|can|stored`), and the queries the fast reads do not stand in for (`query.today1|today2|today3|slipping|missed|checkin|planned|beliefs|why`); no filing, no write shape, no `charter.a1|a1Guard|p`, no `ask.result|later|recall`, no talk, recall or fresh query (`what_was_said`, `find` and `timeline` answer those) | `HOST_PHONE_READ`, `TOOLS_PHONE_READ` (no write tool), `CLOCK_PHONE` | 14,500 | 13,950 |
| `WAKE` | `runWake` (`build` with `wake != null`) | no playbook, no filing, three shapes (plan step, postpone, log talk), six queries, graph basics, whole charter (now with `charter.truth`) | `HOST_PHONE_WAKE` | 14,500 | 14,277 |
| `DEEP` | heavy run on the phone (`build(deep = true)`) | all except Gemini-only | `HOST_PHONE_DEEP` | 27,300 | 26,089 |
| `BRIEF` | `Memory.briefNow` (`build(brief = true)`, `RunKind.BRIEF`, 14/7.2) | all except Gemini-only, **plus** `graph.basics` and `shape.basics` (`Spec.extra`: the only phone lane that carries Gemini-only parts, it writes the Basics for the full brief) | `HOST_PHONE_BRIEF`, `TOOLS_PHONE`, `CLOCK_PHONE` | 28,400 | 26,751 |
| Gemini app | `SkillText.gemini()` | all, in the fixed order | `HOST_GEMINI`, `TOOLS_GEMINI`, `CLOCK_GEMINI` | none (27,317 now; convert 40,765) | |

`compose` adds after the body: the third-party notice (when the provider is third-party), the wake rules and `THE SITUATION` (wake), the spoken-answer rule (voice), `THE USER` profile, the local time and zone, `PLANNED (a filtered window, not the truth)` (or `CANDIDATES (only to find an id, not the truth ...)` for the edit lane; 14/2.1), `YOUR WORDS` (the captured Event id), `ALREADY SAVED` (deep). `SkillKit.staticChars(lane)` is the size before those. `SkillKitTest` prints the table (`-i` shows it) and fails over budget.

## 4. Templates

`Templates` takes the statement off the very line of a `shape.*` part (from its first `MATCH`/`CALL db`/`CREATE (` up to the `   (` note), so Gemini reads the statement the phone runs.

- `bind(part, tz, by, params, atMs, ids)`: fills `{{TZ}}`, `{{BY}}`; `<the time>` becomes `datetime({epochMillis: $atMs})` (needs `atMs`); every `randomUUID()` becomes `$id0`, `$id1`... (the phone chooses and returns them in `Bound.ids`); then checks that every `$param` the text names is given and none is left over (throws `IllegalArgumentException`).
- Because ids are fixed at bind time, a write sent again carries the same ids; the unique-`id` constraints refuse the copy and `WriteQueue.flush` counts "already exists with label" as sent.
- `TemplatesTest` lists the parameters of every shape (adding a shape means adding it there), and checks the Gemini text holds each exact statement. `LiveNeo4jTest` runs them on a real database.

## 5. The edit lane (`Memory.editFirst`)

1. Models: `fallbackOrder(LIGHT)` filtered to usable providers, up to 3 tried; a model failure goes to `noteKeyFailed` and the next one; **all failing -> offload to the tray** (with `capture`).
2. Candidates (free, on the phone): `EditCandidates.build(workingSet, searchHere(text), privateAllowed)`: planned talks (kind `planned`, id = the want's id), deadlines, routines, then word-search hits with an id (kinds as in the catalogue, `said` for raw words); deduped by id, capped at 12, private ones withheld from third parties. Rendered `id | kind | title | when`. Appointments have no id and are not candidates.
3. Prompt: `SkillKit.compose(Lane.EDIT, ...)`, plus the last 10 chat lines (`EDIT_HISTORY`) and the request. **One request** (`EditLane.decide`, 30 s; 14/6.2: the model may call `search_here` once, the phone runs its word search and the model is asked once more without that tool; a second look is not run), tools `EditTools.all` = `postpone`, `mark`, `remind`, `working_on_it`, `cancel_talk`, `quiet_until`, `journal`, `show_screen`, `brief`, `truth`, `plan`, `note`, `offload`.
4. The reply: no tool calls -> `EditPlan.Reply(text)` (small talk, an answer, or a question such as "which one?"); an `offload` call -> `EditPlan.Offload`; a `brief` call -> `EditPlan.Brief(kind, force)` (14/7: `Memory.briefNow`, the model chooses the kind by meaning: `today`, `checkin` or `brief`); a `truth` call -> `EditPlan.Truth` (14/2.2: how things stand is read from the graph, `Memory.askOnPhone` runs the quick side, which escalates when big); a `plan` call -> `EditPlan.Plan` (the phone lists the planned talks itself, `PlanAnswer.render`, labelled a filtered list, no model words); a `note` call -> `EditPlan.Note` (`Memory.note`: save the words as `said`, queue them in the tray for Gemini, [10/1.1](10-gemini-account-hyper-wake.md)); otherwise `EditPlan.Act(calls)`.
5. `Memory.applyCalls` (called by `act` for a model's calls, and by `editNow` for a tap on Today) runs each call: `quiet_until` -> `quietUntilLocal` (no graph); `show_screen` -> `showScreen` (asks the app); `journal` -> `Memory.journal` (no `EditWrites`, no raw `said` copy); the rest -> `EditWrites.apply(call, byId, intentions, capture)`:
   - `postpone(id, until, reason)`: id must be a candidate; `until` must parse and be in the future; binds `shape.postpone` (the want's pending steps become `snoozed`, a new planned step is made, `next_nudge_at` moves; the old step's action is kept, default `check-in`).
   - `mark(id, outcome, note, what)`: `what=reminder` (14/4.2: the person is only done with the reminder or talk Jarvis just raised) runs `shape.ackTalk` (the planned step becomes `acted`, `next_nudge_at` cleared, **no result is recorded and the item stays open**; the reply names the item and asks about the task itself) and `what=task` (the default) is the old path: outcome in done/partial/missed/skipped; `shape.result` (an `Event` keyed `<want>|<date>`; done sets the want's status). Done or skipped on an item with a planned step also runs `shape.cancelTalk`, so the reminder ends (a refusal of only that second write leaves the result standing).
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

Every Gemini write carries `by: 'gemini:<SKILL_VERSION>'`; the working set reads the newest `gemini:` Event (`geminiBy`), and the app (Today, Gemini app page) tells the user to paste the new text when Gemini's copy is older. **Raise `SKILL_VERSION` whenever the Gemini text changes in a way Gemini should have.** Current version is `16` (`41/1.2`, schema `4`, adding `shape.fileProject`, `shape.fileResource`, `shape.waitFor`, `query.waiting`, GTD Waiting For/Contexts, Eisenhower Q1–Q4, and WOOP Obstacles/Protocols; see [41](41-methodology-redo.md)).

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

- The working-set query and the prompt's TODAY queries describe the same facts in two shapes; `SaidWords.STATEMENT` is a hand-written variant of `shape.capture` (it is a `MERGE` with a channel). A test comparing them on a seeded graph is not written.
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
- The Gemini skill is version 8 (14/2.5: the `charter.truth` part, the `ask.planned` line and the `PLANNED` query: the planned steps are a filtered nudge list, not the truth; the owner must paste the new skill into the Gemini app). Version 7: it asks before reading the journal, each conversation, and asks private or normal before writing an entry ([10](10-gemini-account-hyper-wake.md) 6.3). Raise the version again whenever the Gemini text changes.

## Added by page [16](16-inbox-wall-and-voice-router.md)
- **16/6.1:** the Gemini skill is version 9. It adds the inbox of talks, all Gemini-only parts:
  - `graph.capture`, `filing.captures` (in `FILING_MORE`, after `filing.journal`) and `ask.inbox`
  - the shapes `shape.linkCapture`, `shape.settleCapture`, `shape.endWant`, `shape.moveTime` and `shape.editItem` (parameters listed in `TemplatesTest`)
  - the queries `query.capturesCount`, `query.captures` and `query.same`

  The phone lanes did not change. The owner must paste the new skill into the Gemini app and refresh the Claude jarvis skill. `CaptureFilingTest` holds the skill's picture of a Capture to `Inbox.STATEMENT`.

## Added by page [21](21-phone-copy-and-change-log.md)
- Gemini-only parts `graph.phoneChange`, `filing.phoneChanges`, `shape.settlePhoneChange`, `shape.phoneSynced`, `shape.talkOutcome`, `ask.phone`, `query.phoneChangesCount`, `query.phoneChanges` (21/4.4); `SkillText.SKILL_VERSION` "11". No phone lane carries them (`SkillKitTest`). `PhoneChangeFilingTest` holds that the query returns the fields the statement writes.
- `SkillRuntime.WAKE_READ_ONLY` is appended to a wake run behind the wall (skip "log a talk" and "plan a step"); the wake text and every phone prompt hash are unchanged (21/3.5).
- The edit lane runs behind the wall again with `PhoneEdits` as its sink (21/3.4).

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 3
- 30/3.5: `Prompts.wakeTalk` and `SkillParts.WAKE` changed (a reminder is one sentence and a question, a brief at most three items, 45 s, "not now" ends the talk with `end_conversation` reason `not_now`); `WakeSituation.describe` adds the batch wording and the "Already raised today" line (30/3.2, 3.3). `PromptGoldenTest`: `phone wake` 17,383 characters (`e7df5205...`), `wake rules` 2,679 (`44a1b449...`), new `wake talk` 950 (`0dd086a5...`). The Gemini skill, its sections and `SKILL_VERSION` are untouched. **The wake lane's grades are stale; an eval run is needed before it ships** ([20](20-free-tier-framework.md)).

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 6 and 7

- **The skill is version 12** (`SkillText.SKILL_VERSION`, pinned in `PromptGoldenTest.geminiVersion`, `CaptureFilingTest`, `HandshakeTest`). **Gemini runs version 8: the owner must paste `docs/v3/gemini-skill.md` again** and the eval grades from version 9 on are stale (30/7).
- New Gemini-only parts: `graph.contract`, `shape.contract`, `ask.contract`, `query.contractAge`, `query.stepLoad`, `charter.plan`, `charter.routines`, `shape.routine`, and the apply scripts `shape.applyWithdraw`, `applyResult`, `applyPostpone`, `applyAck`, `applyRaised`, `applySpoke`, `applyLapsed` (30/7.1 to 7.4). Changed shared parts (every phone lane reads them): `graph.want`, `graph.acting`, `shape.planStep` (+`§fit`, `window_end`, `urgency`), `shape.postpone` (same), `shape.result` (done closes the pending Moves), `shape.logTalk` (a hold is written closed), `query.today2` (`time_anchor`), `query.checkin` (the outcome rule, built from `OutcomeRule`). `graph.phoneChange` lists `spoke` and `lapsed`; `filing.phoneChanges` says to run the scripts first.
- **Lane budgets went up** (the shared shapes carry the urgency Cypher): ANSWER 27,300 to 28,800, DEEP 27,300 to 28,300, BRIEF 28,400 to 29,000, READ 14,500 to 14,700, WAKE 14,500 to 16,100 (about +470 tokens a wake), EDIT unchanged. The wake lane is the one to watch against the token budget ([19](19-token-budget.md)).
- Golden hashes regenerated: phone quick 29,223, third party 29,593, voice 29,240, deep 28,792, wake 19,201, brief 29,316, read 15,302, gemini skill 70,604, convert 84,052 characters (`JARVIS_PRINT_GOLDEN=1`). `docs/v3/gemini-skill.md` regenerated.
- **Cypher validation**: read statements were EXPLAINed on the live graph. The write statements cannot be (the connector's read tool refuses writes, and no write was run); their syntax and plan were checked through the connector's EXPLAIN of the read tool, which parses and plans before it refuses, but **none has run against data**. A first run of each apply script is the real test.

## Added by page [31](31-routines-para-and-goal-horizons.md) (skill 13: 31/1.3, 4.1 to 4.3, 5.1 to 5.5, 6.2 to 6.5)

- **The skill is version 13** (`SkillText.SKILL_VERSION`; pinned in `PromptGoldenTest.geminiVersion`, `CaptureFilingTest`, `HandshakeTest`, `SkillPlanRecordTest`). **Gemini runs version 8: the owner must paste `docs/v3/gemini-skill.md`** and an eval is needed (31, "Skill 13").
- New Gemini-only parts: `graph.rhythm`, `charter.kinds` (R1 to R5), `charter.reorg`, `shape.resultOn`, `shape.reorgSnapshot`, `shape.applyReorgEnd`, `applyReorgPause`, `applyReorgConvert`, `applyReorgMove`, `applyReorgArea`, `applyReorgTime`, `applyReorgRoutine`, `applyReorgUndo`, `query.flexRoutines`, `query.reorgPreview`. Extended: `graph.phoneChange` (the `reorg` kind), `charter.routines` (five rhythms), `shape.routine`, `shape.applyResult` (`v.for_date`, `e.count`), `filing.phoneChanges` (script order), `shape.fileTask` (a reminder is a trigger), `charter.a2a4`, and a pause clause in TODAY 2, TODAY 3, SLIPPING and CHECKIN.
- Lane budgets (`SkillKit`): ANSWER 29,200, READ 15,000, DEEP 28,700, WAKE 16,500, BRIEF 29,400, EDIT 6,900.
- Golden hashes: phone quick 29,774, third party 30,144, voice 29,791, deep 29,343, wake 19,627, brief 29,867, read 15,740, **gemini skill 94,976** (70,604 at 12), convert 108,424 characters; `docs/v3/gemini-skill.md` regenerated.
- 31/5.5: the edit lane has a `reorganise` tool (propose, tap to confirm; never writes). Cypher: reads EXPLAINed on the live graph, writes rejected by the read tool and run only on a disposable local Neo4j (`ReorgLiveTest`).

- **31/6.2 to 6.5 (same version 13).** Gemini-only parts `graph.goal`, `shape.goal` (set a goal), `shape.advance` (link to a goal), `shape.review` (record a review), `shape.applyReorgGoal` (runs first among the apply reorg statements), `charter.goals` (G1 to G5, the caps, REVIEWS) and `query.goals`; `graph.acting`'s Event types end `|review`, `graph.phoneChange` ends `achieve|reparent`. **Golden hashes now:** phone quick 29,781, third party 30,151, voice 29,798, deep 29,350, wake 19,634, brief 29,874, read 15,747 (+7 each for `review`), **gemini skill 104,143**, convert 117,591 characters. Features `goals` and `reviews` are `FEATURE_SINCE` 13, off until the node lists them ([31](31-routines-para-and-goal-horizons.md) 6.2 and the section "Skill 13 gained the goal ladder").
- **33/5.1 to 5.3 (same version 13, still unpasted).** Every apply statement raises `PhoneSync.version` itself and writes `phone_applied_at` next to `updated_at`, so a later entry of the same batch still applies. The `PHONE CHANGES` read and count take needs-asking too. The new Gemini-only shape `shape.planPhoneStep` (plan a step for a phone entry) merges on `from_change` and settles in the same statement. `graph.acting`'s Move gains `from_change` (+13 characters in every phone lane). **Golden hashes now:** phone quick 29,794, third party 30,164, voice 29,811, deep 29,363, wake 19,647, brief 29,887, read 15,760, **gemini skill 109,893**, convert 123,341 characters. See [33](33-inbox-and-cache-refresh-audit.md).

## Added by page [38](38-hand-over-everything-and-queue.md) (skill 14: 38/3.1)

- **The skill is version 14** (`SkillText.SKILL_VERSION`; pinned in `PromptGoldenTest.geminiVersion`, `CaptureFilingTest`, `HandshakeTest`, `SkillPlanRecordTest`, `PlanAheadGuardTest`). One request files **several talks**: `filing.captures` (named `capture=<id>` ids first in the order given, then the oldest; up to 5, fewer when the 7 tool calls run out; ends "filed N, M left" with an offer to go on; the phone's changes first when asked too), `ask.inbox` (several in one turn; every item of a bundle in turn) and `query.captures` (`LIMIT 5`, ordered by the position in `$ids`). Gemini-only parts, so no phone lane moved. **Golden hashes now:** gemini skill **110,760** characters (109,893 at 13, sha `6eaa4ecf...`), convert 124,208; the phone lanes are as at 33. `docs/v3/gemini-skill.md` regenerated. **The owner must paste it again**; features still start at 13, so nothing on the phone waits for it. Not run in Gemini.

## Added by page 40 (skill 15: 40/4.1 to 4.5)

- **The skill is version 15** (`SkillText.SKILL_VERSION`; pinned in `PromptGoldenTest.geminiVersion`, `CaptureFilingTest`, `HandshakeTest`, `SkillPlanRecordTest`, `PlanAheadGuardTest`, `HandOverEverythingTest`). New Gemini-only parts (`geminiPart`, in no phone lane): `graph.ask` (the `AskWindow` node, `Want.heavy`, `horizon`, `migration_count`, `last_migrated_at`, and the Basics keys `anchors` and `migrate_check`; kept out of `graph.basics` because the BRIEF lane carries that), `shape.askWindow`, `shape.retireAskWindow`, `shape.setHeavy`, `shape.migrate`, and `charter.cleanse` (CLEANSE at every Hand over, ASKS, NEGLECT, REVIEWS: the CCAR loop with the PARA tests, at most 8 active Projects, nothing changed without a yes, nothing deleted). 40/4.4.
- **Golden hashes now:** gemini skill **115,957** characters (110,760 at 14; sha `33a68e03...`), convert instructions **129,405** (sha `d126fd31...`). The phone lanes did not move (quick 29,794, third party 30,164, voice 29,811, deep 29,363, wake 19,647, brief 29,887, read 15,760). `HOST_EDIT` gained one sentence (a rule about when or how much it may speak up is Gemini's to write), so the **EDIT lane budget is 7,000** (was 6,900). `docs/v3/gemini-skill.md` is regenerated. **The owner must paste it again**; features `ask_windows`, `neglect`, `heavy` and `bujo_fields` start at 15, so only the Hand over neglect request waits for it.
- The phone's own words that the skill listens for: a request starting "Neglected on my phone" (40/4.2). Not run in Gemini: the new shapes are checked by `Templates` binding only (`TemplatesTest`).
