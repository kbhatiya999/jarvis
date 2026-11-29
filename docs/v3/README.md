# docs/v3: what each file is, what is temporary, what is still needed

Status: **written 2026-11-27**, the day v3 was drafted; committed to git the same day (branch `v3-spec-and-bridge-removal`).
The Android client (delivery steps 2 to 4) was built on 2026-11-28; see [03](03-android-thin-client.md) section 14. The conversion of the earlier memory followed the same day. The change
rates below are **expectations**, not history: v3 is days old.
**How the code is put together (a map, so nobody reads it all again): [../handover/README.md](../handover/README.md).**

## 1. Read in this order

| If you want to know | Read |
|---|---|
| what v3 is and what is decided | [00-spec.md](00-spec.md) |
| what kb actually does with Jarvis (the user's side) | [01-usecases/](01-usecases/00-index.md) |
| how the memory is shaped | [06-para-schema.md](06-para-schema.md) |
| [08-gemini-first-and-takeover-plan.md](08-gemini-first-and-takeover-plan.md) | the restructuring: Gemini first with a pinned tray, no default limits and leashes, mood and a journal, taking over the phone | **Draft** (the journal, a first part of M4, is built: see handover 09) | yes | every milestone | the plan for the next work |
| how the skill behaves in Gemini and on the phone | [02-jarvis-skill.md](02-jarvis-skill.md) |
| how the Android app is built | [gemini-skill.md](gemini-skill.md) | the skill to create in the Gemini app: name, description, instructions, connector steps | **Generated** (do not edit; a test fails when it is stale) | regenerated with the code | whenever `SkillText.kt` changes | try it in Gemini Task mode; the text is 16k characters and Gemini's limit is not known |
| [03-android-thin-client.md](03-android-thin-client.md) |
| why the schema looks like this, and what it cost to get there | [05-para-schema-iterations.md](05-para-schema-iterations.md) |
| what was shelved, and how to bring it back | [04-stalled-ideas-details.md](04-stalled-ideas-details.md) |
| proof that the schema works, and how to re-check it | [lab/](lab/) |

## 2. The words used below

| Word | Meaning |
|---|---|
| **Living** | the current truth; edit it when reality changes |
| **Draft** | a design nobody has built yet; expect rewrites |
| **Frozen** | written once; changes only if the decision it records is reversed |
| **Snapshot** | a copy of something that lives elsewhere; it can go stale |
| **History** | a record of how we got here; append, never rewrite |
| **Scratch** | made to get one answer; safe to delete once the answer is used |

## 3. File by file

| File | Does what | Status | Mutates? | Expected change rate | Still needed |
|---|---|---|---|---|---|
| [00-spec.md](00-spec.md) | the entry point: scope, decisions D1 to D11, architecture, execution modes, delivery order, open questions Q1 to Q15 | **Living** | **yes, the most-edited file** | every time a question is answered or scope shifts: expect several edits a week while v3 is built, then monthly | answers to Q2 to Q15; a decision log once decisions start to pile up |
| [01-usecases/](01-usecases/00-index.md) (8 files) | the six scenarios kb's messages came from, each dry-run step by step, plus the list of gaps they found | **Snapshot** of `docs/usecases/` (copied 2026-11-27; links repaired) | the six scenarios: no. New scenarios: yes | existing six: almost never. New ones: when real use shows a shape they do not cover | a rule on **which copy is canonical**; the original is still what the old D′.1 test suite on branch `claude/awesome-lamport-499cc6` reads. Add scenario 07+ (see section 5) |
| [02-jarvis-skill.md](02-jarvis-skill.md) | what "the skill" is, the Charter, commands, hand-off prompt, tool contract, verified status | **Draft**, with a frozen appendix | sections 1 to 9 yes; Appendix A (the verified Gemini skill v5) no | during skill testing, every test cycle (daily); after the v1.0 freeze, only when the schema or the Charter changes | the skill text **rewritten for the PARA-close schema** and re-tested in Gemini Task mode; the command-to-query table filled with ported queries; a decision on where the text lives (spec Q2) |
| [03-android-thin-client.md](03-android-thin-client.md) | the Android app's router, providers, model dropdowns, local skill runtime, hand-off, scheduler, settings | **Draft** | yes | once per delivery step (spec section 9): weekly while building, then when a platform or provider changes | the code (none exists); verification of the Aura Query API from Android, the OpenAI-compatible endpoints, the Gemini app's package id; the model catalogue ids |
| [09-skill-parts-and-lanes.md](09-skill-parts-and-lanes.md) | the skill cut into named parts, the lanes that read only what they need, the edit lane (one cheap request, typed tools, code writes), templates shared by code and text, the locked "Everything on this phone" | **Living** (built 2026-11-29; not yet tried on the phone) | yes | with every lane or part | yes |
| [04-stalled-ideas-details.md](04-stalled-ideas-details.md) | the MCP bridge and SurrealDB: what they were, how they worked, how to restore | **Frozen** | only to add a new "revisit trigger" | almost never | nothing, unless an idea is reopened |
| [05-para-schema-iterations.md](05-para-schema-iterations.md) | the log of the schema loop: yardstick, every run, what it found, decisions, limits | **History** (finished) | append only | only if the schema is re-opened: then one new row per run | nothing |
| [06-para-schema.md](06-para-schema.md) | **the memory schema**: labels, edges, home rule, lifecycle, privacy, checks, the competency-question map, the departure ledger, evidence | **Living** | **yes, and the most consequential file** | rarely and deliberately: a handful of edits in the first month, then only when a use case fails or kb changes the rules. Every edit **must pass `lab/` first** | the parts of D′.1's templates not yet ported (about half remain); a standalone DDL file; a migration plan from the live graph |
| [stalled-ideas/bridge-ngrok-uncommitted.patch](stalled-ideas/bridge-ngrok-uncommitted.patch) | the working-tree changes (ngrok wiring, SurrealDB env vars) that were never committed | **Frozen**, **scratch-like** | no | never | delete once nobody wants the ngrok setup back; it also contains unrelated wiki-task removals |
| [stalled-ideas/cloud-setup/](stalled-ideas/cloud-setup/cloud-setup.md) | the old guide for Cloudflare, SurrealDB Cloud and ngrok, with 13 screenshots | **Frozen** | no | never | delete with the patch if the bridge and SurrealDB stay shelved |
| [lab/model.py](lab/model.py) | the schema as code: labels, constraints, indexes, the write operations, the 25 integrity checks | **Living** (it *is* the schema's DDL) | yes, together with 06 | same as 06 | split into a plain `schema.cypher` that the app and the skill can load |
| [lab/reads.py](lab/reads.py) | the read patterns, one per competency question | **Living** | yes | whenever a question needs a new read; grows with the templates still to port | the remaining templates; turning them into stored `:Query` nodes |
| [lab/scenarios.py](lab/scenarios.py) | the ten scenarios and their assertions | **Living**, **the test suite** | yes, append-mostly | a new scenario per new use case; an existing one only if kb's expected behaviour changes | more real messages (the 466-message export was not re-run); a second reader's assertions |
| [lab/seed.py](lab/seed.py) | the starting graph (18 Areas, 7 seed routines, the bed-trap pattern) | **Living** | rarely | when kb's real Areas or standing routines change | mirror the live graph's real seed |
| [lab/harness.py](lab/harness.py), [lab/suite.py](lab/suite.py), [lab/run.sh](lab/run.sh) | the runner: local Neo4j, a clock, soft assertions, the ablation table | **Living but stable** | rarely | when the test method changes | an option to run against a disposable Aura instance |
| [lab/bench.py](lab/bench.py) | one-off speed check: 40k nodes, 60% archived | **Scratch** | no | re-run only before a scale decision | delete or keep as a smoke test |

## 4. What is intermediate (temporary, safe to remove once used)

| File | Why it is temporary | Remove when |
|---|---|---|
| `lab/bench.py` | it answered one question (does archive-by-move stay fast); the answer is in 06 section 15 | the next scale review has run |
| `stalled-ideas/bridge-ngrok-uncommitted.patch` | it only preserves edits git never saw | the bridge is permanently dropped |
| `stalled-ideas/cloud-setup/` | the old setup guide for shelved services | same |
| the ablation output and the extra tests s07 to s10 in `lab/scenarios.py` | s07 to s10 are **my own tests** (lifecycle, six messages, fresh messages, entity what-if), not kb's scenarios; s08 and s10 only count filing forks | they are not temporary; they are the PARA-specific tests. Keep them, but do not mistake them for kb's use cases |
| `01-usecases/` | a snapshot that duplicates `docs/usecases/` | one copy is chosen as canonical and the other is deleted |

Not in v3 but part of the same trail: `docs/v2/_tmp-strict-para-experiment.md` (scratch, answered its question, explicitly marked
temporary) and `docs/v2/02*-schema-*.md` (superseded by 06).

## 5. What is still needed in the future

In the order the spec's delivery plan will want them:

1. **Review of the schema by kb**, and answers to spec Q2 to Q15. Nothing downstream is safe to build before Q1's result (06) is accepted.
2. **The skill text on the new schema** (02 section 3: the GRAPH block and the command queries are generated from 06), tested in Gemini against a disposable Aura instance; freeze criteria are in 02 section 8.
3. **The rest of the query templates** (about half of D′.1's 81 are ported as `lab/reads.py` and the write operations in `lab/model.py`). Suggested new file: `07-templates.md`, or stored `:Query` nodes.
4. **A standalone `schema.cypher`** extracted from `lab/model.py`, so the skill, the app and Aura can load it without Python.
5. ~~A migration plan from the live graph~~ **Done as a conversion** (2026-11-28, [03](03-android-thin-client.md) "Converting the earlier memory"): the app makes a verified complete backup, empties the database only after it, copies the earlier memory in whole, and Gemini forms it, with programmatic proof that nothing is lost. Still to do: run it on the real Aura database.
6. **The Android code** (03): Neo4j client, skill runtime, router, hand-off, scheduler, model catalogue. Verify the unverified items listed there first.
7. **More use cases** when real use outgrows the six: add them to `01-usecases/` and to `lab/scenarios.py` together.
8. **A second reader** for the assertions and the fork counts (the same person wrote both; see 05 section 4).
9. **A decision on the shared bridge code** left in `shared/` and the iOS files (spec Q8), which waits for the iOS hold to lift.

## 6. What will mutate and what will stay static

```
static    04 stalled ideas        02 Appendix A (skill v5)       01-usecases (the six)       05 log (history)
          stalled-ideas/*

slow      06 schema   <-->   lab/model.py        edited together, only after lab/ passes
          00 spec (decisions)                    edited when a question is answered

fast      02 skill (until the freeze)   03 Android (per delivery step)   lab/scenarios.py + reads.py (per use case)
```

| Change here | Forces a change there | And a re-run of |
|---|---|---|
| a schema edit in 06 | `lab/model.py`, `lab/reads.py`, maybe `lab/scenarios.py`; then 02's GRAPH block and queries; then 03 only if the runtime's tool contract changes | `lab/run.sh`, then `run.sh --ablate` if an element was added or removed |
| a new use case | `01-usecases/`, `lab/scenarios.py`, possibly 06's competency map | `lab/run.sh` |
| a skill edit in 02 | nothing in 06 unless it needs a new read | the Gemini Task-mode tests (02 section 8) |
| a spec decision in 00 | whichever of 02, 03, 06 it touches | none by itself |
| a change in the Android plan | 03; 00 section 9 if the order changes | none |

**Rule of thumb:** the schema is the slow, expensive thing to change because the skill, the templates, the app and the live graph all
depend on it. That is why every schema edit goes through the lab first and is logged in 05.

## 7. Related material outside v3

| Where | What | Status |
|---|---|---|
| `docs/schema/` | D′.1, the earlier schema, and its 81 query templates | **Reference.** Superseded as the proposed schema by 06 but still the source of the templates left to port. Frozen unless ported |
| `docs/usecases/` | the original of 01-usecases | **Snapshot source.** Keep until one copy is chosen |
| `docs/primer/`, `docs/discussions/`, `docs/para/` | background and the research behind the schema | **Frozen** background; `docs/para/` is the web research, `docs/discussions/` explains why D′.1 was chosen |
| `docs/v2/` | the two earlier PARA drafts and the strict-PARA experiment | **Superseded**; keep as history or delete |
| `.scratch/notes.md`, `.scratch/graph-dump.md`, the Google Takeout export | the distilled notes; a snapshot of the live graph (personal, 230 KB); the source of the 466 prompts | personal and **not** to be copied into docs |
| `~/Downloads/jarvis-memory-SKILL.md`, `handoff.md` | the verified Gemini skill and its handover | the source of 02 Appendix A; keep until 02 holds the new text |
| branch `claude/awesome-lamport-499cc6` | the old D′.1 regression suite (`scripts/ontology-regression/`) | **Reference** for the migration gate |

## 8. Rules for editing here

1. **The schema changes only through the lab.** Change `lab/model.py` and `lab/reads.py`, add or adjust a scenario, run `lab/run.sh`,
   then update 06 and log the run in 05.
2. **A new element needs a forcing failure.** Add it only if an assertion fails without it, and put it in 06's departure ledger.
3. **Do not edit the frozen files** (04, the stalled-ideas folder, 02's Appendix A, the six scenarios) to match a new idea; write a new file or a new row.
4. **Say what is verified.** Every claim about Gemini, Aura or Android that was not run is marked unverified; keep it that way until it is run.
5. **The change rates are expectations.** v3 is days old; once real use has produced history, replace "expected" with "observed".
