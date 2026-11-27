# 06. PARA draft vs D′.1: the primer 09 comparison

Date: 2026-11-27. Compares [the PARA draft (05)](05-para-graph-schema-draft.md) with
[D′.1](../schema/01-model.md) using the six tests from [primer 09](../primer/09-container-vs-connection.md).

**Method and limits.** One reader (Claude) traced ten real messages by hand through both designs. Nothing was run
against a database. "Disagreement risk" is my judgement of how likely two careful people would file the message
differently, not a measured rate. The ten messages come from the real-use scenarios in
[usecases](../usecases/00-index.md). Treat the verdicts as a strong hint, not a result.

## Test 2: file ten real messages in both designs

Choices = decisions the writer must make (label, home, links). Both designs share the capture Event, the split,
and the person-model nodes, so only the *extra* decisions are compared.

| # | Message (shortened) | D′.1 | PARA draft | Verdict |
|---|---|---|---|---|
| 1 | Woke 10:30, no breakfast, no water, three weeks of timesheets undone; "office stuff is stopping me" | Attempts on existing habits; Obstacle `IN_AREA` office; `BLOCKS`. Risk low | Attempts on existing Routines; Obstacle `IN` Area Office; `BLOCKS`. Risk low | Tie |
| 2 | "New critical: PROJ-4410, dev done by Friday, plan tomorrow, approach with Ravi" | Commitment `outcome`, hard `due_at`, `IN_AREA` office, action `SERVES` it. Risk low | `Project` (outcome, due), `SERVES` Office, plan Task `IN` Project. Risk low | **PARA slightly easier**: the label says "this has an end"; one container loads the whole effort |
| 3 | "Releases every Monday, UAT Thu to Fri before. Next release 7 Dec" | world Dynamic + appointments + `DEPENDS_ON`. Risk low | Dynamic (unchanged); the release is a Task with `starts_at`, or is it a `Project` (has a goal and an end)? Risk **medium** | **D′.1**: it has a dedicated `appointment` scale; the draft already admits the awkwardness |
| 4 | "Always keep tickets updated with blockers and time. I always forget" | habit, `IN_AREA` office. Risk low | Routine `IN` Area Office. Risk low | Tie |
| 5 | Lying in bed on a call; "I'll lie here till 2 or 3" | Situation update + Obstacle + hypothesis Dynamic; area self. Risk low | Same nodes (person model unchanged); Obstacle `IN` Area Self. Risk low | Tie |
| 6 | Sink 38 x 40 cm, floor to elbow 104 cm; "do I need a stool?" | Thing `spec_*`; action "buy stool" `IN_AREA` kitchen. Risk low | Thing `spec_*`; Task `IN` Area Kitchen. Risk low | Tie |
| 7 | "Add chilli to the next grocery order. Not a note, the next grocery order." | action `IN_AREA` supplies, `SERVES` the grocery habit or outcome. Risk low-medium | Task `IN` ... Area Supplies, or a Project "Grocery order" (it ends when ordered), or a Resource? Risk **medium-high**: step 4.1 vs 4.2 of the filing procedure | **D′.1**: the grocery order recurs; PARA invites a new Project per order |
| 8 | Arjun's decision method; "these are Arjun's, not mine"; later "save it as my way of thinking" | Principle `INVOLVES{holder}` Arjun, `IN_AREA` friends or self (private default). Risk medium (two areas) | Principle `IN` Area Friends, Area Self, **or** Resource "Decision-making". Risk **high** (three homes, and the Area-vs-Resource test doesn't settle it) | **D′.1**: the exact failure primer 09 predicted |
| 9 | "ICICI Coral needs 1.5 lakh spend by March or it is cancelled" | outcome with `progress`, `progress_target`, `due_at`; Fact `ABOUT` the card. Risk low | A Project (goal + end), but the draft's Project has **no progress fields**. Note `ABOUT` the card. Risk low, **schema gap** | **D′.1**: gap in the draft (see below) |
| 10 | "4151 signed off. Don't keep asking me about it in check-ins, just occasionally" | `waiting`, `probe_every_days`, `snooze_until`, `nudge_rule` on the Commitment. Risk low | Project has no `waiting`, no probe, no nudge fields; only Task does. Risk low, **schema gap** | **D′.1**: gap in the draft (see below) |

**Tally:** tie on 4 (messages 1, 4, 5, 6); PARA ahead on 1 (message 2, slightly); D′.1 ahead on 5
(messages 3, 7, 8, 9, 10). Messages 3, 7 and 8 are filing ambiguity inherent to the container design. Messages 9
and 10 are omissions in the draft that could be fixed by adding fields.

## Gaps this exposed in the PARA draft

These are real omissions in [05](05-para-graph-schema-draft.md), not a matter of taste:

1. **Wants lose their behaviour when split across three labels.** D′.1's `Commitment` carries `criticality`,
   `nudge_rule`, `next_nudge_at`, `probe_every_days`, `waiting_on`, `wake_at`, `snooze_until`, `declined_*`,
   `progress*`, `lapsed`. The draft puts some on Task and none on Project. To work, **Project, Task and Routine
   would each need the same field set**, duplicated in the schema, the templates and the check script.
2. **Project lacks `progress`, `progress_target`, `progress_unit`, `waiting_on`, `wake_at`, `probe_every_days`,
   `criticality`, and the statuses `waiting`, `lapsed`, `declined`.**
3. **The release / appointment case is unresolved** (message 3).
4. **No home for Thing and Person**, and no rule for a Principle held by someone else (message 8).

## The six primer 09 tests

| Test | Result |
|---|---|
| 1. Competency questions | The *system-asked* questions (today, missed, slipping, speak-or-hold, check-in) read Commitment fields and the person model, not containers. The draft would need those fields duplicated per label (gap 1), then the same templates, run per label or over a union. User-asked questions ("what's in Kitchen", "what's in this ticket") are the draft's strength: one container, one hop. **Split decision.** |
| 2. Agent-writing test | Section above: **D′.1 wins**, mainly on messages 3, 7 and 8. PARA's extra home decision is the cost. |
| 3. Vision test | PARA organises information; the person model (Situation, Dynamic, Move, Lesson) has to be brought in from D′.1 unchanged. So PARA cannot be the backbone of the *vision*, only a layer over it. |
| 4. Remove-the-obvious | Delete Task and Routine. The draft is left with containers plus Obstacle, Protocol, Principle, Note: an organised store. D′.1 is left with Situation, Dynamic, Principle, Lesson, Move. D′.1 survives better. |
| 5. Drift risk | The draft is exposed to **store-of-stuff drift** (message 8: Principles filed by topic) and a **Project-per-errand** drift (message 7). D′.1's risk is tag soup, which its closed vocabularies and check script already target. |
| 6. Migration cost | Not assessed: D′.1 is marked "not yet applied to the live graph", and I did not look at the live graph. |

## Recommendation (my judgement, your call)

**Keep D′.1 as the backbone. Do not adopt the PARA containers.** Borrow four ideas from PARA into D′.1, which
cost almost nothing:

1. **Forte's tie-breaker for standard vs curiosity:** "if ignored for a month, would a standard slip?" Add it
   to the `standard` and `curiosity` rows of D′.1 §3.2 and the Schema nodes.
2. **Weekly-review cascade for finished outcomes:** when an outcome is done, offer to archive its serving actions
   together, after asking whether any note should be re-homed to a standard first. D′.1 §7.1 only covers
   archiving a standard.
3. **Soft cap of 10 to 15 active outcomes**, as a check-script report line (like check 8 in the draft).
4. **Dormancy for curiosities:** a `last_used_at` and a 90-day "still interested?" ask.

PARA's one clear win is browsing a single project or area. D′.1 already gets area bounding from `IN_AREA`; a
project view is a query over `SERVES` (`(a)-[:SERVES*]->(outcome)`), not a new label.

## What would change this

- If you want a **browsable second-brain** (notes you read and revisit) more than an acting assistant, containers
  matter more and the draft is closer to right.
- If messages like 3 and 8 turn out to be rare in real use, the filing penalty shrinks.
- A blind second rater on the ten messages would replace my disagreement-risk guesses with data.
