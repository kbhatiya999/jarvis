# PARA-close schema: iteration log

Status: **finished 2026-11-27: accepted.** Goal set by the user: *as close to PARA as possible, and still handle all
of kb's use cases; iterate (schema, dry run, rewrite, dry run) until happy.* This file is the log; the result is
[06-para-schema.md](06-para-schema.md). The executable dry run is in [lab/](lab/).

## 0. The yardstick (fixed before the first run, so "happy" can be tested)

A design is **accepted** only when all six hold, on two clean runs in a row:

| # | Criterion | How it is checked |
|---|---|---|
| C1 | **Executes.** Every step of the six scenarios runs on a real Neo4j 5, and every expected read result passes | `lab/run.sh`, zero failures |
| C2 | **Gaps stay fixed.** G1 to G25 each have a passing assertion (G8 accepted, G15 phase 2 as before) | assertions tagged with the gap id |
| C3 | **Integrity.** The check script returns zero violations after each scenario | `lab/model.py` CHECKS |
| C4 | **Minimal departures.** Every departure from strict PARA is listed with the failing assertion that forced it; a departure nothing forces is removed | the departure ledger below |
| C5 | **Filing burden.** Forks (items with more than one defensible home or type) per message are no worse than D′.1's on the same six messages (D′.1: 11 forks; the old PARA-first design: 19) | the fork counts the scenarios record, plus the six-message table |
| C6 | **Competency questions.** Each of CQ1 to CQ25 and J1 to J6 has a read that returns the right answer on the scenario data | the read-to-question map in the final doc |

**Strict PARA, as the baseline**: two node types (`Folder` of four kinds, `Note`), one `IN` edge, one place per note, move to
archive. [The earlier experiment](../v2/_tmp-strict-para-experiment.md) found it meets 2 of 12 needs of use case 1 fully
and 6 not at all. Everything added since is a **departure**, and each needs a forcing failure.

**Forte's principles to keep literally** (the PARA-fidelity checklist): F1 four categories (Projects, Areas, Resources,
Archives); F2 ordered by actionability, not by topic; F3 one home per item; F4 a Project has a goal and an end; F5 an Area is
a responsibility with a standard and no end; F6 a Resource is an interest (the "would a standard slip?" test); F7 Archive is where
inactive things go, and moving is the lifecycle; F8 just-in-time organising (capture first, sort later, an inbox); F9
shallow (few levels); F10 Projects serve Areas.

---

## 1. The iterations

Each row is one run of the dry run against the real Neo4j. "Fail" counts assertion failures plus integrity-check violations.

| # | Design | Run | Found | Change |
|---|---|---|---|---|
| 0 | strict PARA (`Folder`, `Note`, `IN`) | traced by hand in [the v2 experiment](../v2/_tmp-strict-para-experiment.md) | meets 2 of 12 needs of use case 1; 6 not at all | add what the failures force |
| 1a | v1: containers + typed Notes + acting layer + world layer, shared `:Want`, Archive as a move | s01: 22 pass, 0 fail | nothing; but five of its own choices were made before the run (see 2) | go on to s02, s03 |
| 1b | v1 | s01-s03: 67 pass, 1 fail, 2 integrity violations | **writer bug:** the home lookup matched any node with that id, so a Thing and an Area with the same id both became a home (the integrity check "only a container is a home" caught it). **Read bug:** `missed` returned a lapsed critical twice, once as "recorded" and once as "lapsed", so the first row hid what it breaks | typed home lookup `(c:Area|Project|Resource|Archive)`; one row per want in `missed` |
| 1c | v1 | all eight scenarios: 141 pass, 2 fail | both were **my test mistakes**: a recall assertion forgot that Areas and People match by title; an "Area view is empty" assertion forgot the seed content in Area Self | fixed the assertions (the schema did not change) |
| 2a | v2: `Note` becomes the base label of everything homed, so the PARA unit is literal; invariant checks move onto it | all scenarios: 142 pass, 8 integrity violations | **a regression the checks caught:** the provenance check meant "derived knowledge" but now matched every Routine and Task (they are Notes too) | the check now means kinds that are derived (Obstacle, Protocol, Principle, Dynamic, Lesson, plain Note) |
| 2b | v2 | + ablation harness: each non-PARA element switched off in turn | after fixing the harness (it first ignored FROM, Resource and the privacy tiers, so those rows were wrongly zero) every element breaks something. `FROM` showed 0 failed assertions but 16 integrity violations: **it was enforced by the checks, not the scenarios**; Resource is needed by **none of the six kb scenarios** | the ablation now counts integrity violations; Resource is kept for PARA fidelity and the ledger says so |
| 2c | v2 | + the missing competency questions (CQ9, CQ24, J6), scenario 09 (eleven fresh messages) and 10 (the what-if), gap tags G9, G14, G16 | 157 pass, 2 fail: both test mistakes again (an expected list that left out a project's own Obstacle; a missing `now` parameter in my test helper) | fixed the tests |
| 2d | v2 | all ten scenarios: **170 pass, 0 fail, 0 integrity violations**, three runs in a row | none | accepted |

What the loop did **not** find: any case where the filing rule cannot place an item. It found six forks on the six messages of
discussion 1 and none that blocked a write. That is a result of the rules being written by the same reader as the tests; see the limits.

## 2. Decisions taken along the way

| Decision | Why |
|---|---|
| Archive is a **move to an Archive node**, not a flag | F7 literally; it removes a whole class of checks ("nothing active in an archived container" holds by construction when a container's contents move with it). Cost measured at 8% on a 30k-task filter |
| **Note is the PARA unit**; Task, Routine, Appointment, Obstacle, Protocol, Principle, Dynamic, Lesson are kinds of it | the single invariant "a Note has one home" is then one check on one label |
| Entities (Person, Thing, Quote) have **no home** | the what-if (s10) shows homing them adds 14 forks to the 10 the filing scenarios have |
| `:Want` is a **second label** on Project, Task, Routine, Appointment | one place for deadline, nudge, waiting and progress behaviour; without it the same fields repeat on four labels |
| `SERVES` stays **optional** | Forte; scenario 09 files a Project that serves no Area and the read reports it without error |
| An Obstacle goes **in the Project only if it would end with the Project**; a recurring pattern about kb goes in an Area | the earlier rule "in the Project it blocks" gave two answers for the reels urge |
| A planned future step does not count as "Jarvis asked" and does not hide a hard item from "slipping" | otherwise a critical with a step set for tomorrow looks silent (decided before the run, then asserted in s03) |
| "Skip the scroll urge" is **an Obstacle and a Principle in Area Self, with no Project** | F4: a Project has an end; the earlier D′.1 outcome had none |
| "I want to be healthier" is a **forming Routine** in Area Health | it is a want with no plan yet; it is the one type fork that remains (Principle and Area standard are the other readings) |

## 3. Things considered and not done

- **Collapse Task, Routine and Appointment into one `Task`** with optional recurrence and a start time. It would remove two labels and
  the Task-versus-Appointment type fork. Not done: it touches about fifteen reads and does not change how anything is filed; left as a question for kb.
- **`kind` as a property instead of kind labels.** Equivalent in what it can say; labels keep the per-kind indexes and make the reads shorter.
- **Re-running the 466-message export.** It is personal data and was already distilled into the scenarios.

## 4. Limits of this evidence

One reader wrote the schema, the filing rules, the scenarios and the assertions, so the assertions are as good as my reading of
the documents' expected results. The fork counts are my judgement. Only about half of D′.1's templates are ported. Local Neo4j, not Aura.
