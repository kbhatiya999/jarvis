# The code, rethought (2026-12-24)

A proposal. No code changed, nothing built or run. The screens are the designer's ([14](14-revolution.md)); this must carry that design or any other.

**Verdict:** the last day changed the look and tidied the inside. It did not change who is in charge of your things. Today that is a
remote database, plus Gemini in Chrome doing the filing. The revolution is: **the phone is in charge; the database and Gemini are helpers.**

## 1. What the last day changed, and did not

Since 2026-12-23 00:00: 225 commits, 263 Kotlin files (tests excluded), about 27,000 lines added and 13,000 removed.

| Changed | Not changed |
|---|---|
| `:domain` went from 5 files to 27 and still depends on nothing | It still has no item, project, area or "waiting for" of its own |
| Neo4j client moved toward `:adapter-neo4j`; write ports in plain words (`CommandPorts.kt`) | The port under it still takes database queries (`core-coach/.../GraphStore.kt`) |
| A redrawing day, a talk bar, step plans, persona extras | They sit behind a switch over the old shell (`REDRAW`, `living/RedrawDay.kt`, `LivingShell.kt`) |
| Changes proposed by a talk can wait on the phone for review (ADR-026) | Gemini in Chrome is still how most talk becomes filed things |
| Old settings and pages removed | `Memory.kt` grew from 2,398 to 3,921 lines |

The register [says](../low-level/8-architecture-flaws.md) no flaw is fully open; nine of fourteen are only "partly" done.
Not verified: that the latest commit builds, is on the phone, or works there.

## 2. The code as it should be

```text
 adapters   phone log | free models | Neo4j copy | Gemini | screen, lock screen, voice (renderers)
                                   |
 application   one door:  act(action, who asked) -> receipt (what, where, take back, state)
                                   |
 :domain    typed things | one list of actions | GTD, PARA, privacy, speaking rules | the skills | a "scene"
```

1. **One log of changes on the phone is the truth.** Everything you keep is read from it. The database is a copy you may delete.
2. **One door for every action**, whether tapped, spoken or proposed by a model. So everything can be taken back, and waits visibly until done.
3. **A model only proposes.** Domain rules check it. Sending, paying, deleting and changing a plan wait for your yes.
4. **A scene, not screens.** The domain says what matters now as facts and allowed actions, each with a privacy level. A rule, or a
   model on request, picks pieces from a catalogue the app registers. Bad or missing model output falls back to the rule's scene.
   Compose, the lock screen and voice each draw the same scene. A2UI can be one renderer later (its Android one was alpha; recheck).

### What blocks it

| # | Block | Evidence |
|---|---|---|
| B1 | The database and Gemini are the write path | ADR-001; `GraphStore.run(statement, ...)`; `SkillParts.kt` (789 lines) holds GTD and PARA rules as database queries |
| B2 | No domain things, only storage shapes | `domain/` has no item or project type; 42 files in `core-coach` and 23 in `shared` use `JsonObject` |
| B3 | One object does everything | `Memory.kt` 3,921 lines; about 400 `fun Memory.` extensions in `shared` |
| B4 | Many doors to the same action | `LivingActions`, `V2Actions`, `AppFacade`, `Tools.kt` (voice), `FreeWords` with `VoiceQuickCommands` |
| B5 | Screens are hand-drawn; the scene is a stub | `components()` exists twice (`MorningScreen.kt`, `StepPlan.kt`) and nothing draws it |
| B6 | Modules do not hold the line | `core-coach` depends on `freellm` and 11 files import a model library or Ktor; `shared` re-exports everything as `api` |

B1 comes first: freeing B2 to B6 while the database leads only moves code around.

## 3. Past decisions I would reverse

| Decision | Instead | Why | Owner |
|---|---|---|---|
| ADR-001: database is the truth, Gemini settles changes | Phone log is the truth; database is a backup copy | Offline, instant, take-back, and the store really is replaceable | **needs the owner's yes** |
| ADR-011, ADR-020 (with ADR-028 (1)): a write wall with a few allowed queries | One door with risk levels: at once with Undo, or ask first | Which changes are safe is a domain rule, not a list of queries | **needs the owner's yes** |
| ADR-006, ADR-008: drive the Gemini app to get filing done | Filing on the phone with free models; Gemini only when you ask to think something through | A busy person should not run errands for the app | **needs the owner's yes** |
| ADR-012: skills shipped as query text in five parts | Skills written once in `:domain`; the Gemini text is made from them | They are core knowledge and today cannot be read or tested without a database | **needs the owner's yes** |
| ADR-014, ADR-015: `core-*` cuts behind an `api` umbrella | `domain`, `application`, adapters; the compiler enforces it | The cut followed what would compile, not the hexagon | **needs the owner's yes** |
| "One shell" (84/9.1) and ADR-029 (7) "hide rather than delete" | A renderer of scenes; old screens removed once the new way covers them | Two apps in one tree slow every change | **needs the owner's yes** |

Keep: Android first with `shared/` compiling for iOS (ADR-002), Payment mode and Quiet (ADR-023, ADR-024), review before risky change (ADR-026, widened).

**Costs, said plainly**
- A lost or wiped phone loses everything unless the backup copy is on and a restore is proven.
- The Gemini app reading and writing your memory directly would stop, or become read-only plus proposals.
- Free models may file worse than the Gemini skill, and have tight per-minute limits. Unmeasured; trial before switching.
- ADR-027 (a full copy kept in the database) still holds, as the backup.

**Draft for `docs/DECISIONS.md`, only after a yes:** "The phone's change log is the truth. Every change goes through one domain action
and gives a receipt. Models propose, rules decide. The database is a replaceable copy. Replaces ADR-001, 006, 008, 011, 012, 020."

## 4. First three steps

Old and new run side by side; nothing is removed in these steps.

| Id | What you notice | Modules | Done when | After | Size |
|---|---|---|---|---|---|
| R1 | Say or type something, tick it, move its date, with no signal: it says where it went and takes it back | domain, application, app | Airplane mode, database deleted: capture, done, date and undo all work; nothing waiting disappears | owner's yes on ADR-001 | L |
| R2 | What you blurt out is filed in seconds, marked as a guess, and Chrome never opens | domain, application, freellm | 30 invented remarks, compared with Gemini's filing; unsure ones ask one question; quota out means "kept, not read yet" | R1 | L |
| R3 | The opening page, the lock screen and the spoken answer tell the same day, changed at once by what you just said | domain, app, voice | No model call needed; lock screen says only "Important reminder" for money, health, family; a bad model reply shows the rule's page | R1 | M |

All three need the owner's yes, since R1 changes what is in charge. R3 is where the design in [14](14-revolution.md) plugs in.

**Also stale:** `docs/product/STATE.md` is dated 2026-12-16 and `docs/ARCHITECTURE.md` 2026-12-10.
