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

1. Keep the speech transcript before acting. The model's `words` is a paraphrase, not the record. If the call arrives first, hold it and
   attach the transcript when it lands.
2. Every door lists all its catalogue actions plus `other`. The phone marks what is supported. Unsupported or `other`: capture the words
   and say it was not done. Never guess a neighbour.
3. The model gives no confidence, so the phone finds doubt itself: two matching items or a missing detail means one short question with at
   most three choices.
4. Policy, not the model, decides confirm and review. Destructive needs a tap. A "yes" counts only from your own transcript or a tap, tied
   to one pending question that expires. A model call alone never confirms.
5. A correction ("no, I meant …") undoes, then redoes, and is logged. What cannot be undone (send, share, permanent delete) is confirmed
   before it runs.
6. Several requests in a sentence: one call each, in order, each result reported; one failure does not hide the others.
7. Follow-ups: the phone keeps the last item, action and pending question.
8. Doors that save are declared waiting (`BLOCKING`), so Jarvis does not answer before the save ends.
9. Retry only if the action has not started. Every write is keyed by call and transcript turn, so a repeat cannot save twice. In the trial
   about 3% of calls got a passing 403. If it still fails, capture the words.
10. Offline or out of quota: phone rules and capture only; say "queued", not "saved".
11. Log words, door, action, result, time and your correction.
12. Replay the test sentences on every change to the catalogue, a prompt or a model.
13. The phone's rules and the model never both act on one turn ("yes", "stop", "undo" reach both). The first to claim it wins.
14. Calling nothing is correct for chatter, thinking aloud and talk to other people.
15. The typed path runs rules first and never sends all eight doors to a provider limited to about 8k tokens a minute.

## What could break it

- **Tokens.** The doors and their lists are about 16k characters, roughly 4–5k tokens (estimate; today's tools are about 13k characters).
  Google charges each turn for the whole context, so a long talk may manage only a few turns a minute. Not measured.
- **Unsupported actions.** Most of the 178 are not built.
- **A new live model** needs the trial again. Live 1 and 4 Live in their thinking modes require non-waiting tools, which breaks rule 8.
- **Catalogue faults to fix:** `set_rant_mode` is in both `coach` and `session`; `hand_to_gemini` sits in `coach`; `confirm_yes` must not be
  something the model can call alone.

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

**Expert review of the trial (figures checked):** without the "also acceptable" answers C scores **91%** (136 of 150) and D 82%. Only
112 of 178 actions have a sentence, only one tests staying silent, and only the first of several requests was asked for. The expert
**guesses** 75–90% for real spoken use; it is not a measurement.

**Read with care:** typed, not spoken; one run; sentences and expected answers written by another AI that had read the action
descriptions (this favours B and C over A) and not checked by a person; only the choice was scored, not the details filled in; A was
scored by tool name, and 55 of its sentences had no direct tool.

## Next check, before building

1. Record 40 spoken clips in your own voice and rooms: 15 Hinglish, 8 with several requests, 8 chatter, 5 yes or correction, 4 destructive.
2. Replay them as audio with the app's real system prompt, `other` added and the first-request-only line removed.
3. Score every call and the details (names, dates); log the tokens used. Add one 20-turn talk to see how tokens grow.

Proposed pass marks: action exactly right 85% or more, acceptable 92%, details 90%, at most 1 of 8 chatter clips calling a tool, nothing
destructive run without a tap, tokens a minute within the limit.

## Still open

- The 2-second silence makes the "low" class impossible by voice. Shorten it for short commands, or count from the end of the turn?
- Which live model to design for.
- How the typed path picks a door before sending one door's list. Not designed.
