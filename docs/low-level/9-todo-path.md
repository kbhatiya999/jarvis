# 9 · To-do path

Back to [the overview](README.md). Written 2026-12-22. The changes found so far, in the order proposed. Nothing here is started unless it
says so. Checked by build only; nothing is removed without your yes. Flaw numbers are in [the register](8-architecture-flaws.md).

## Next, decided 2026-12-27 (ADR-043 to ADR-049)

Each is something a person notices. Done means merged, `tilt:build` passed and the check seen. Nothing started.

| Step | Do | Done when |
|---|---|---|
| V1 | One abilities list; "Listening" only when it can hear; speech model fetched with spoken progress (ADR-046) | Code built (`145/40.136`, not built/tested/checked on a phone in this run): with the model missing it says aloud it cannot hear yet and why; on unmetered Wi-Fi it downloads once and says it can hear only once recording starts; a killed listener or failed load is announced once per cause |
| V2 | Trials T1 and T1b on the owner's phone (ADR-044) | Outcomes written down at once, after an hour and after two hours locked |
| V3 | One gate and one way out (ADR-045), with Stop and Quiet | Quiet, a call and Do Not Disturb hold it; a private line is asked about first |
| V4 | Action catalogue and offline commands (ADR-043) | In flight mode, hands-free: "done", "undo", "what's on today", "note this", "remind me" |
| V5 | The coach's real question with read-back, yes and undo ([design T4](../design-v2/26-voice-coach.md)) | A real item changes only on yes |
| V6 | The app writes every everyday change itself; Gemini's changes are spoken with undo (ADR-048) | Add, move, finish and drop by voice with no Gemini |
| V7 | Phone store first, with an off-phone copy (ADR-049) | Everything above works with no database login, and a copy restores on a clean phone |

**Removals to ask the owner, one by one, in everyday words:** listening mode choices; the separate payment mode; the Gemini copy and skill
paste path; Gemini writing to memory directly; browse screens beyond the one home screen; the floating fan and "Show all"; persona media in
the everyday path; the 8-project number; the online database once V7 is proven; dead flag branches; the old speak policies after V3.

The "role of the inbox" is decided: captured and not yet decided, nothing else (ADR-048). The tables below keep the earlier record; where
they say "discussion", ADR-045 to ADR-049 have answered it. Their removals still need a yes.

## Status on 2026-12-23

Everything below builds, its tests pass and the shared code compiles for iOS. **Nothing was installed or tried on a phone.**

| Step | State |
|---|---|
| D1a–D1e | Done (`116/1.1`, `119/1.1`) |
| D2–D4 | Done (`113/1.1`, `123/1.1`) |
| D5 | Done for use cases (`130/1.1`, `135/1.1`); setup, schema and export files still hold statements, and one fast-read path reads directly |
| D6 | Done for the split (`126`, `131`, `133`) and for screens (`134/1.1`, `136/1.1`); services, the view model and `LivingPhoneData` still call `Memory`, and `Memory.kt` is still large |
| D7 | The database adapter is its own module the app cannot import (`137/1.1`); `core-coach` still depends on the model library, and `shared` still re-exports it |
| D8 | Done (`127/1.1`, `132/1.1`) |
| H1–H3, M1, S1–S3 | Done (`114/1.1`–`118/1.1`, `121/1.1`); M1 covers microphone and notifications |
| G1–G4 | Done (`120/1.1`, `128/1.1`) |
| P2 | Done (`129/1.1`) |
| P4 | Dead code and the extra settings screens removed (`128/1.1`); Google Home wake and the two on-device voices stay |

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
| P2 | One "Needs you" list by the orb | Done (`129/1.1`) |
| P3 | Settings down to the daily five and a Setup checklist | Not started |
| P4 | Removals, one commit each | Waiting for your yes, item by item |

## Smaller things noticed

- Persona coach sounds never play (`stageSound` is always off).
- `InboxWallTest` failed once, then passed, twice today.
- The emulator start task ends and takes the emulator with it.
