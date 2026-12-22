# 9 · To-do path

Back to [the overview](README.md). Written 2026-12-22. The changes found so far, in the order proposed. Nothing here is started unless it
says so. Checked by build only; nothing is removed without your yes. Flaw numbers are in [the register](8-architecture-flaws.md).

## Rules every step follows

- The domain depends on nothing: no HTTP, JSON, database, model or Android code.
- The memory store is replaceable and holds nothing core.
- One step, one commit, and the app still builds.

## Domain track

| Step | Do | Closes | Done when | Needs |
|---|---|---|---|---|
| D1a | Remove the voice checks "ask first" made dead ([page 10](10-speaking-gates.md)) | A6 | No unreachable check is left | **discussion, then your yes** |
| D1b | Close the holes: background talk, private items aloud, headphones for messages | A6 | None of them can speak | discussion |
| D1c | One speak policy in domain code and one way out for every sound | A6 | No path checks sound by itself | discussion |
| D1d | Remove the branches that cannot run behind the wall ([page 11](11-decision-gates.md)) | A10 | No branch for a flag nobody can change | **discussion, then your yes** |
| D1e | One routing policy: callers ask, only it reads the settings | A10 | No caller reads `powerful` or the wall to decide | discussion |
| D2 | Give `NowPicker` its own small input types, with a mapper beside the store | A2 starts | It imports no store, JSON or `SpeakPolicy` | D1c |
| D3 | A `domain` module with no dependencies; move the speak rule and `NowPicker` into it | A1 starts | The compiler rejects an outward import | D2 |
| D4 | Write the hard rules once in the domain (vocabulary, allowed writes, limits, privacy); build the skill text from them | A8, A2 | A rule is changed in one place | open: how much of the skill is generated |
| D5 | Storage port in domain words ("file this task"), not queries; Neo4j becomes one adapter | A3 | No Cypher outside the adapter | D3, D4 |
| D6 | Split `Memory` into use cases; screens call those | A4, A5 | No screen touches `Memory` or its settings | D5 |
| D7 | Stop re-exporting every module; rename or split `core-coach` | A9, A1 | A screen cannot import an adapter | D6 |
| D8 | Replace text-reading tests with behaviour tests, as each step above meets them | A7 | No test reads source as text | your yes to remove any test |

## Hand-over and switches track

| Step | Do | Closes | Done when | Needs |
|---|---|---|---|---|
| H1 | Remove the delivery choices and fixed flags ([page 12](12-handover.md)) | A11 | One way to hand over | discussion, then your yes |
| H2 | A session port in domain words, with message states | A11 | Screens know nothing about tabs or clipboard | discussion |
| H3 | Two-way session held by Jarvis, deleted once settled | A11 | A reply arrives in the same conversation | your answer on the paid or free key |
| M1 | Microphone and notifications behind ports; Payment mode and Quiet as modes ([page 13](13-app-wide-modes.md)) | A12 | Those two need no flag checks | discussion |

## Coach and settings track

| Step | Do | Closes | Done when | Needs |
|---|---|---|---|---|
| S1 | One conversation feed for every voice ([page 14](14-coach-screen.md)) | A14 | Every spoken line reaches it | discussion |
| S2 | Subtitle line above the orb | A14 | A talk is readable on any screen | discussion |
| S3 | Coach home screen | A14 | It is the screen you agreed | your answer on the first screen |
| G1 | Fixed values become constants ([page 15](15-settings-diet.md)) | A13 | No fixed value is stored | discussion, then your yes |
| G2 | State moves out of the settings classes | A13 | Settings hold choices only | discussion |
| G3 | One preferences object with a field limit | A13 | A new lever trips the limit | discussion |
| G4 | Drop or derive choices | A13 | About a dozen in front of you | your yes, item by item |

**Next discussion:** the role of the inbox.

## Product track (from [page 7](7-keep-simplify-remove.md))

| Step | Do | State |
|---|---|---|
| P1 | "Show all" panel | Built (92/3.35); not installed or seen on a screen |
| P2 | One "Needs you" list by the orb | Not started |
| P3 | Settings down to the daily five and a Setup checklist | Not started |
| P4 | Removals, one commit each | Waiting for your yes, item by item |

## Smaller things noticed

- Persona coach sounds never play (`stageSound` is always off).
- Only the first quiet range counts for evening time, ask hours and sleep length.
- `InboxWallTest` failed once, then passed, twice today.
- The emulator start task ends and takes the emulator with it.
