# 8 · Architecture flaws (open register)

Back to [the overview](README.md). Opened 2026-12-22. Read from the code; an entry stays until we agree it is fixed or not a flaw.

**The rule we hold it to:** hexagonal architecture. The domain sits in the middle and depends on nothing. Databases, models, Android and the
screens are adapters that depend on the domain, through ports the domain defines.

**Agreed (owner, 2026-12-22): the memory store is replaceable.** It may be deleted and created again at any time, so nothing core goes in
it: no rules, no definitions, no setting the app cannot work without. It holds your data; the rules live in the domain code.
Checked the same day: schema and seed are applied from code (`MemorySchema.apply`, "Set up the database"). Deleting it still loses the
data itself, including ask windows, daily anchors, principles and per-area privacy choices.

## Decided 2026-12-27 (ADR-043 to ADR-049, nothing built)

No architecture question here is still open (the last one, the book of turns, is ADR-053, 2026-12-28). What is left is building. Read from code on 2026-12-27:

| Flaws | Decision | Still wrong in code |
|---|---|---|
| A6 | One gate, one way out ([ADR-045](../DECISIONS.md)) | `VoicePolicy`, `SpeakPolicy`, the T1 hold check and direct speech sit side by side |
| A10 | Ask a typed policy, get a reason (ADR-045) | `inboxWall` is still a settable flag that is always true |
| A12 | Modes take away capabilities (ADR-045) | Quiet takes away nothing; most payment checks still read the flag |
| A14 | One feed (ADR-045) | The trial and other direct speech skip it |
| A2, A8, A15, A16 | One rulebook, partly (ADR-047) | Skill rules still live in queries |
| A11 | Gemini optional, the app writes (ADR-048) | Filing still waits for Gemini for much of it |
| A1, A3, A4, A9 | Phone store first behind a domain port (ADR-049) | Online database is still the store |
| New: A17 | One abilities list (ADR-046) | Built in `145/40.136` (not yet compiled/checked on a phone in this run): `domain/PhoneAbilities.kt` + `app/PhoneAbilitiesAndroid.kt` drive `ListeningWord`, `CoachHomePane`, Voice settings mode text/model row, trial card, and `ModeOrb`; auto-download on unmetered Wi-Fi, spoken status via `SystemVoice`, vibrate+text at volume 0, and once-per-cause listener-death alerts. |

## Open flaws

| # | Flaw | Evidence | Why it hurts | Status |
|---|---|---|---|---|
| A1 | **The domain is not protected at the core** | `core-coach`, where the rules live, depends on `freellm`, Ktor and cryptography; 10 of its files import the model library and 4 import Ktor. It holds `Neo4jClient`, `McpOAuth` and Gemini code | A vendor change reaches into the rules; the rules cannot be read or changed alone | Open |
| A2 | **No domain model of its own** | 35 of 112 files in `core-coach/.../memory` handle `JsonObject`; the vocabulary is strings in `Contract` | The shape of storage is the shape of the rules | Open |
| A3 | **The storage port leaks** | `GraphStore.run(statement, params: JsonObject, write)` takes Cypher. Callers write database queries | Not a port: swapping or faking the store means understanding Cypher | Open |
| A4 | **One object does everything** | `Memory.kt` is 2,345 lines, with about 350 `fun Memory.x` extensions in 19 files | No boundary between use cases; any part can touch any state | Open |
| A5 | **Screens reach inside** | 51 files in `app` call `Memory` or its settings directly. The new `OrbPanel` does too | No application layer; each screen repeats the rule | Open |
| A6 | **Speaking has no single way out** | 35 places decide it; "ask first" (86/2.1) was added on top of the older checks ([page 10](10-speaking-gates.md)) | Paths get missed, including one that can say a private item aloud | Open, to discuss |
| A7 | **Tests pin the text of the code** | At least 41 test files read source files as strings | Moving code to fix the others fails tests although behaviour is the same | Open |
| A8 | **Skill knowledge is written as database queries** | `SkillParts.kt` (789 lines) states PARA and GTD rules inside Cypher statements sent to Gemini | The domain cannot be read, checked or reused without Neo4j and Gemini | Open |
| A9 | **One catch-all module, and it leaks** | `core-coach` holds memory, agent, prompts, setup and stage code; `shared` re-exports every module as `api`, so `MemoryScreen` calls `McpOAuth` directly | Nothing stops a screen or adapter from depending on anything | Open |
| A10 | **Decisions have no shape** | Callers read flags and decide for themselves; about 67 lines branch on a wall that is always on ([page 11](11-decision-gates.md)) | A new rule means finding every caller, and some are missed | Open, to discuss |
| A11 | **Hand-over is one way and shows its plumbing** | Clipboard and screen typing; reply reading off; choices about how to deliver ([page 12](12-handover.md)) | Slow, fragile, and you make choices that are not yours | Open, to discuss |
| A12 | **App-wide switches have no mechanism** | A global flag each feature must remember; 74 checks in 22 files ([page 13](13-app-wide-modes.md)) | A new feature can ignore Payment mode | Open, to discuss |
| A13 | **Choices, state and constants share a class** | 132 stored properties in `MemorySettings` and `ActiveMode`; most are not choices ([page 15](15-settings-diet.md)) | Levers nobody needs, and every new one makes it worse | Open, to discuss |
| A14 | **A talk has no single feed** | Both sides are written to a chat thread only one page shows; `Speaker.say` writes nothing ([page 14](14-coach-screen.md)) | No subtitles, and screens cannot follow the coach | Open, to discuss |
| A15 | **One rule, two answers** | Stalled project: the app now uses one rule everywhere, `ContractCheck.PROJECT_NO_TASK` included (145/40.115). Left: the audit query in `SkillParts` still counts only tasks and routines, paused ones included (next skill version); `Pause.paused` elsewhere in the app still treats a waiting-for with a later follow-up as paused. Repeats: the skill text lists four, `TieredWall` also takes `yearly` and `every:N` (may be deliberate) | Gemini can still call a project stalled when the app does not, and the agreement test still passes | Partly fixed |
| A16 | **Safeguards have no single home** | Heavy-moment screen, quiet hours and speak-up are built (145/40.116-118). App-side crisis and consent wording for screens and the app's own model prompts now lives in `:domain` (145/40.121), with differing copies kept verbatim side by side until chosen. Left: Gemini's skill text still has no crisis wording (next skill version) ([results](../design-v2/25-one-rulebook.md)) | A safeguard holds on one path and not another | Partly fixed |

## What counts as the domain

| Part | Standing |
|---|---|
| The skills: PARA, GTD, what may be written and how | **Agreed** (owner: "after all that is also the domain"). Packaging and sending them to Gemini is an adapter |
| Graph vocabulary (`Contract`), now-ranking and anchor math, readiness checks, review triage, when Jarvis may speak, privacy rules, coaching rules inside prompts | **Decided** 2026-12-27 (ADR-047) |

## What is already right

`Methodology` and `AttentionDetector` import no HTTP, database or vendor code. `NowPicker` imports none directly, but it takes `WorkingSet`,
which imports `GraphStore` and JSON. Ports exist (`Platform`, `KeyValueStore`, `Scheduler`, `ProactiveHost`, `HandOffHost`).

## The direction (agreed 2026-12-27, ADR-047 to ADR-049)

```text
  app (Compose, Android)   neo4j   gemini   freellm        adapters
            \                |       |        /
             application: use cases, and the ports they need
                              |
             domain: GTD, PARA, coaching rules, own types   (no Ktor, no JSON, no vendor)
```

**First step (revised after review):** free `NowPicker` where it stands. Give it its own small input types in place of `WorkingSet`,
`ReadyChecks.Source` and `Contract`, with a mapper beside the store. Only then move it into a `domain` module with no dependencies, so the
compiler keeps the boundary. Moving it first would drag JSON and the store along.

## Questions, now decided

1. Should each skill rule be written once, in domain code (not in the database), with the Gemini skill text and the app's checks both generated from it?
   - **Advice, 2026-12-25** (two read-only architecture reviews): only partly. Write numbers and word lists once and feed them into the text;
     decide yes/no rules once in `:domain`; keep judgement and database queries hand-written. Gemini writes straight to memory, so text is
     advice and the app can only check afterwards. First step: settle A15 (its app side is done for stalled projects). Not decided then.
   - All agents reviewed it the same day: [the combined proposal](../design-v2/25-one-rulebook.md).
   - **Decided 2026-12-27:** partly ([ADR-047](../DECISIONS.md)).

## Reviews

- 2026-12-22, agy (read-only): confirmed A1 to A7, corrected the counts in A1, A2 and A7, found that `NowPicker` is less free than claimed,
  and added A9. It puts privacy and write rules in the domain, enforced by the adapters.

**On 2026-12-23** (build, tests and iOS compile pass): A5, A6, A7, A11, A14 addressed. A1, A2, A3, A4, A8, A9, A10, A12, A13 partly addressed.
None fully open. The table above keeps each flaw as first recorded.
