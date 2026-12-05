# The skill in parts, lanes, and the edit lane

Status: **built 2026-11-29**, not yet tried on the phone or with a real model. Source: `SkillParts.kt`, `SkillKit.kt`, `Templates.kt`, `EditLane.kt`, `Memory.editFirst`.

## 1. Why

The phone's prompt was one 18,000-character text (about 4.5k tokens, 22,485 with the host and tool paragraphs) for every typed request, a wake, a digest and a deep run, plus a separate classifier call per typed message under offload-first, plus up to eight tool rounds that each resent the whole thing. A re-time ("move the device purchase to later") needed the model to find the item, read it and write two Cypher statements, and when it failed it fell to the Gemini card. The same facts were also written in three places (the prompt's queries, `WorkingSetReader.QUERY`, the Python lab).

## 2. The design in five lines

1. **A part is written once** (`SkillParts`: `persona`, `graph.*`, `filing`, `shape.*` (the write templates), `charter.*`, `ask.*`, `query.*`, plus the host, tools, clock, wake and convert paragraphs).
2. **A lane is a purpose** (`SkillKit`: `EDIT`, `ANSWER`, `WAKE`, `DEEP`): which parts, which host/tools/clock paragraphs, and a size budget that a test enforces. The phone composes a lane's prompt; it never sends the whole skill unless the lane is `ANSWER` or `DEEP`.
3. **The Gemini skill is the union**: every part, in the order they have always had, with the Gemini host, tools and clock. `SkillText.gemini()` and `convertInstructions()` come from the same parts, so `docs/v3/gemini-skill.md` is generated from them (version 5).
4. **A template is shared by code and text.** `Templates` takes the statement off the very line of the skill text, fills in the zone, who wrote it, the time and the ids, and refuses a missing or left-over parameter. The phone runs the same words Gemini reads. Every `randomUUID()` becomes a parameter the phone chooses, so a write that is sent again carries the same ids and the unique ids refuse the copy (the queue counts that as sent).
5. **Models interpret, code writes** for routine changes. The edit lane's model reads the words into a tool call; the phone writes with the template.

## 3. The lanes (static prompt size, characters; tokens about a quarter of that; measured 2026-11-29)

| Lane | For | Static size | Reads | Tools |
|---|---|---|---|---|
| `EDIT` | every typed or spoken request (the front door) | 4,616 | persona, graph fields, charter rules on asking and on never claiming a result, the edit host paragraph, CANDIDATES | `postpone`, `mark`, `remind`, `cancel_talk`, `quiet_until`, `offload` (and a plain reply) |
| `ANSWER` | a request run on the phone with all keys unlocked, or with offload-first off | 22,485 | everything, as before | the graph's three, escalate, quiet, search |
| `WAKE` | the phone looking around on its own | 13,561 (was 22,485) | no playbook for requests, no filing, three write shapes, six queries | speak, stay quiet, quiet, search, graph |
| `DEEP` | heavy work on the phone (unlocked only) | 22,280 | everything | graph |
| Gemini app | everything, journal parts included | 27,317 (convert variant 40,765) | the union | the connector's three |

`SkillKitTest` prints this table and fails when a lane goes over its budget. `PromptGoldenTest` pins the length and SHA-256 of every text sent to a model (a change on purpose updates its line).

## 4. The edit lane

`Memory.askNow` -> `Offload.applies` -> `Memory.editFirst`. ONE model request (the cheapest usable LIGHT model, up to three tried): the system prompt is `SkillKit.compose(Lane.EDIT, ...)` with CANDIDATES (what is planned, due or routine now, plus the phone's own word search for the request: `EditCandidates`), the last four chat lines, and the request. The reply is one of:

- **a tool call** -> `EditWrites` makes the change with a skill template (`postpone`: the old pending steps become `snoozed` and a new planned step is made; `mark`: the result template; `remind`: a Task in the inbox from the captured words when nothing is planned, then a planned step; `cancel_talk`: the pending steps `dismissed`), patches the cached working set, re-plans the next look around, reads memory again, and answers in the phone's own words (no second request). A memory that cannot be reached keeps the write in the queue and says so; a write that matches nothing or is refused is never reported as done; an id the model made up is not written.
- **`offload`** -> the request goes to the Gemini tray card as before (captured first).
- **plain text** -> small talk, a question, or "which one?".
- every model failing -> the tray (offloading is the safe answer).

Gone with it: the separate classifier request, `Intent`, "You handle it yourself" (menu items, card button, bar button, the phrase, `handleHere`, `askHere`). **"Everything on this phone"** is locked: greyed out and off until the code is typed (`MemorySettings.unlockPower`, `POWER_CODE`; a speed bump kept in the app, not security); turning it off locks it again; an install that had it on goes off once.

## 5. How to add a purpose

Add parts to `SkillParts` (and their ids to a lane's list), a `Lane` and its `Spec` (budget included) in `SkillKit`, its tools where the others are, and its writes as templates in `SkillParts.SHAPES` run through `Templates`. Nothing else changes; the Gemini skill picks the new parts up and `SKILL_VERSION` is raised. A part flagged `geminiOnly` (the journal's sort rule, its mood-reading shape, its queries) goes to the Gemini text and to no phone lane, so the phone's prompts do not change.

## 6. Not done, and not verified

- **Exact-time reminders.** A reminder is a planned step; it is spoken at a wake, which the daily cap, quiet hours and spacing can move. Making asked-for reminders exempt needs a marker the skill defines (the step's origin is `prompted` for every step, so it cannot tell them apart). `Tools` still has the phone's own timed-reminder calls as the fallback.
- **`show_screen`**, the Journal tab and the actions on Today were built on 2026-11-29: see [handover 09](../handover/09-journal-today-screens.md).
- **Real-model behaviour** of the short lane prompts and of the slimmer wake prompt: only fake models ran. `LiveNeo4jTest` ran every template and query on a real Neo4j (including the refused second copy of a write). A trial on the phone is the check.
- **The same fact in two places**: the working-set query and the prompt's TODAY queries are still written twice (different shapes for different readers); a test that compares their answers on a seeded graph is a follow-up. The Python lab (`docs/v3/lab`) is a third copy of the write shapes and is a schema dry run, not a model benchmark.
- Gemini taking the regenerated, longer skill (27,317 characters; convert 40,765).
