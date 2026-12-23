# Voice: a few family doors

Back to [the design points](README.md). 2026-12-23. **Direction chosen by the owner:** a few family doors, "if implemented correctly". Nothing
is built. Reviewed by a free-tier expert subagent; limits marked **checked** were read on Google's pages that day and may change.

## The shape

The live voice model picks one door. The phone runs its rules, then one small choice picks the action among at most 8, then policy
(confirm, review, private) decides, then it runs.

## The doors

Every door takes your words, plus details the live model fills in. Family codes are from [the ratings](latency.md), section 4.

| Door | For | Details | Families (rows) | Second model call |
|---|---|---|---|---|
| `add` | save something new | when, who | F05–F08 (24) | not for plain capture |
| `change` | move, finish, drop, update | item, when | F11–F13 (22) | yes |
| `sort` | in-tray, reviews, horizons | item | F09, F10, F21–F24 (38) | yes; "next", "done" are rules |
| `projects` | projects, areas, folders | item | F14–F17 (31) | yes |
| `find` | read, search, what's next | query | F18–F20 (17) | not for what's next, day view |
| `coach` | reminders, modes, journal, controls | when | F01–F04 (26) | not for stop, yes, no, undo |
| `gemini` | deep planning, set-up, hand-over | none | F25–F27 (18) | no: queue after a spoken yes |
| `session` | stay silent, end, rant | kind | session controls | no |

## The second choice

Proposed: Google's **Decision** model instead of a text model (**checked**: it exists, returns a choice with a confidence, writes no text,
and the free tier allows 200 a minute and 10,000 a day).

- When a door holds more than 8 actions, one request asks "which family?" and one "which action?" per family, each with at most 8 options
  including "none". No extra round trip.
- **To accept or reject:** that is several small questions in one request. The limit of 8 then applies per question, not per request.
- It extracts no text, so the live model must fill the details.
- Needs a new client; `freellm` speaks only chat completions. Hindi and Hinglish support is not documented.

## Implemented correctly means

1. Your words are stored on the phone before any model call.
2. Wrong door: "none" leads to one family pick across all, then one question, then capture. No loops.
3. Several requests: one door call each, run in order, each result reported.
4. Follow-ups: the phone keeps the last item, door and pending question.
5. Low confidence or two matching items: ask, at most three choices.
6. Policy, not the model, decides confirm. Destructive needs a tap.
7. Quota out: Decision, then another provider with a forced tool call, then capture.
8. Offline: rules and capture only; say "queued", not "saved".
9. Log words, door, options, pick, confidence, time and your correction.
10. Replay the test sentences on every change to a prompt or model.

## Live model facts

- **Checked:** the app's model, Gemini 3.8 Live, runs tool calls without waiting by default. The code marks only two tools that way, so it
  seems to assume the others wait. Doors that save must be declared waiting, or Jarvis may answer before the save finishes.
- **Checked:** Gemini 4 Live and Live 1 can swap tools during a session; 3.8 Live is not listed. Google says 4 Live replaces 3.8 Live and
  now recommends Live 1.
- **Checked:** free limits are 20 requests a day for Live 1; 4 Live's are "Not set"; 3.8 Live is not listed. Look at your AI Studio page.
- The app starts compressing a talk at about 105k tokens, above the 65k a minute these models list. Effect not tested.

## Budget for a heavy day (assumptions, not measured)

200 spoken turns, about 130 second choices and typed requests. Decision fits easily. Groq would reach its per-minute and daily token limits
(its figures are unverified). OpenRouter's 50 a day runs out first. The live model's daily limit may be the first real wall.

## The trial before building

150 typed sentences (30 Hinglish, 20 with several requests or follow-ups, 20 destructive), with no change to the app:

- **A:** today's 28 tools. **B:** doors and Decision. **C:** doors whose action list is in the tool itself, one call.
- Then 30 spoken sentences with B on the phone.

B passes if (proposed numbers): door right 95% or more; action right 92% (Hinglish 88%) and no more than 2 points behind A or C; no
destructive action without confirm; no lost words; second choice 0.4 s typical and 1 s at worst in 20; reply within 3.5 s of you stopping,
including the silence; a wrong door recovered 80% of the time.

## Trial result, 2026-12-23

Run with `mise run tilt:voice-trial` on `gemini-3.8-live` and `gemini-decision-2`; data in `tools/voice_trial/`. 150 typed sentences.

| Setup | Right overall | Plain (80) | Hinglish (30) | Multi (20) | Destructive (20) | Typical time |
|---|---|---|---|---|---|---|
| A: today's 28 tools | 63% | 64% | 83% | 60% | 35% | 0.72 s |
| B: doors, then Decision (as built) | 69% | 65% | 90% | 60% | 65% | 0.62 + 0.93 s |
| C: doors with action lists, one call | **98%** | 98% | 100% | 95% | 100% | 0.66 s |
| D: Decision alone on C's doors (147) | 91% | 91% | 96% | 79% | 95% | 0.66 + 0.93 s |

- **B fails** its pass numbers. Its doors did not list their actions, so the door was wrong 17% of the time (C: 3%). That was unfair to B,
  so D repeats the second choice on C's doors: still 7 points behind C, and about 0.9 s slower.
- **C wins.** It is still eight doors, but the live model picks the action too, from lists of up to 38. The limit of 8 per choice did not
  help here.
- C chose no destructive action that was not asked for; B chose one.
- The Decision model is useful as a check: when its confidence was 0.8 or more it was right 96% of the time.
- A few calls (about 3%) got a passing 403 from Google and worked on retry. The app must retry.

**Read with care:** typed, not spoken; one run; sentences and expected answers written by another AI that had read the action
descriptions (this favours B and C over A) and not checked by a person; only the choice was scored, not the details filled in; A was
scored by tool name, and 55 of its sentences had no direct tool.

## Still open

- Whether to take C, which drops the limit of 8 per choice. The doors and their lists would still be generated from the domain's action
  catalogue, and policy on the phone still decides confirm and review.
- The 30 spoken sentences on the phone, now with C.

- The 2-second silence makes the "low" class impossible by voice. Shorten it for short commands, or count from the end of the turn?
- Which live model to design for.
