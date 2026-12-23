# Voice: eight doors, one call

Back to [the design points](README.md). **Decided by the owner, 2026-12-23: C.** The live voice model picks the door and the action in one
call. Nothing is built. Limits marked **checked** were read on Google's pages that day and may change.

This replaces the earlier two-step shape (door first, then a second choice among at most 8). The [trial](#trial-result-2026-12-23) is why.

## The shape

```text
you speak → live model calls ONE door(words, action, details)
          → phone: is the action known? rules → policy (missing detail, confirm, review, private)
          → run, ask one question, or queue for Gemini
          → result back to the live model, which words it
```

The model understands; the phone decides what is allowed and does it.

## The doors

Each door takes your words, an `action` from its list, and details. Family codes are from [the ratings](latency.md), section 4.

| Door | For | Details | Families | Actions |
|---|---|---|---|---|
| `add` | save something new | when, who | F05–F08 | 24 |
| `change` | move, finish, drop, update | item, when | F11–F13 | 22 |
| `sort` | in-tray, reviews, horizons | item | F09, F10, F21–F24 | 38 |
| `projects` | projects, areas, folders | item | F14–F17 | 31 |
| `find` | read, search, what's next | query | F18–F20 | 17 |
| `coach` | reminders, modes, journal, controls | when | F01–F04 | 26 |
| `gemini` | deep planning, set-up, hand-over | none | F25–F27 | 18 |
| `session` | stay silent, end, rant | kind | session controls | 3 |

- The doors and their lists are **generated from the domain's action catalogue** by the voice adapter. Nobody writes them by hand.
- **The limit of 8 per choice is dropped** for the voice call. In the trial, lists of up to 38 did not hurt.
- The draft list is in `tools/voice_trial/doors.json`. It still holds actions the app does not support yet; the catalogue must say which
  are offered.

## Rules for building it

1. Keep your words on the phone before acting.
2. An action that is not in the door's list, or not supported: say so and capture the words. Never guess a neighbour.
3. The model gives no confidence, so the phone finds doubt itself: two matching items, a missing detail, or a risky action means one short
   question with at most three choices.
4. Policy, not the model, decides confirm and review. Destructive needs a tap.
5. A correction ("no, I meant …") undoes and redoes, and is logged.
6. Several requests: one door call each, run in order, each result reported.
7. Follow-ups: the phone keeps the last item, action and pending question.
8. Doors that save are declared waiting (`BLOCKING`), so Jarvis does not answer before the save ends.
9. A refused or failed call is retried; if it still fails, the words are captured. In the trial about 3% of calls got a passing 403.
10. Offline or out of quota: phone rules and capture only; say "queued", not "saved".
11. Log words, door, action, result, time and your correction.
12. Replay the test sentences on every change to the catalogue, a prompt or a model.

## The Decision model: not in the normal path

In the trial it was 7 points behind the live model on the same doors, and about 0.9 s slower. It was right 96% of the time when its
confidence was 0.8 or more. A possible later use is a second opinion before a destructive action. Not decided, not needed to start.

## Live model facts

- **Checked:** the app's model, Gemini 3.8 Live, runs tool calls without waiting by default.
- **Checked:** Gemini 4 Live and Live 1 can swap tools during a session; 3.8 Live is not listed. Google says 4 Live replaces 3.8 Live and
  now recommends Live 1.
- **Checked:** free limits are 20 requests a day for Live 1; 4 Live's are "Not set"; 3.8 Live is not listed. The trial made about 450 short
  3.8 Live sessions in under an hour without a rate-limit refusal.
- The app starts compressing a talk at about 105k tokens, above the 65k a minute these models list. Effect not tested.

## Trial result, 2026-12-23

Run with `mise run tilt:voice-trial` on `gemini-3.8-live` and `gemini-decision-2`; data in `tools/voice_trial/`. 150 typed sentences.

| Setup | Right overall | Plain (80) | Hinglish (30) | Multi (20) | Destructive (20) | Typical time |
|---|---|---|---|---|---|---|
| A: today's 28 tools | 63% | 64% | 83% | 60% | 35% | 0.72 s |
| B: doors, then Decision (as built) | 69% | 65% | 90% | 60% | 65% | 0.62 + 0.93 s |
| **C: doors with action lists, one call** | **98%** | 98% | 100% | 95% | 100% | 0.66 s |
| D: Decision alone on C's doors (147) | 91% | 91% | 96% | 79% | 95% | 0.66 + 0.93 s |

- B's doors did not list their actions, so the door was wrong 17% of the time (C: 3%). D removes that handicap and is still behind.
- C chose no destructive action that was not asked for; B chose one.

**Read with care:** typed, not spoken; one run; sentences and expected answers written by another AI that had read the action
descriptions (this favours B and C over A) and not checked by a person; only the choice was scored, not the details filled in; A was
scored by tool name, and 55 of its sentences had no direct tool.

## Still open

- 30 spoken sentences on the phone with C.
- Whether the details (names, dates) come out right. Not scored yet.
- The 2-second silence makes the "low" class impossible by voice. Shorten it for short commands, or count from the end of the turn?
- Which live model to design for.
- Which model the typed path uses with the same catalogue. Not tested.
