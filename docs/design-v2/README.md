# New low-level design: the points to think through

Proposal for discussion, 2026-12-23. No code changed. Sources: a read-only agy audit of the Android code (checked here only where marked
**checked**), the [PARA](../para/actions.md), [GTD](../gtd/actions.md) and [voice](../voice-coach/actions.md) charts, and the proposed
[latency ratings](latency.md). The old description is in [docs/low-level](../low-level/README.md).

## 0. What forces the redesign

- **One call decides too much (checked).** The live voice model is offered 28 tools at once, and in the same turn also decides whether it
  was addressed, whether the talk is over, rant mode, language, whether to ask first, and what to say.
- **Voice cannot be fast as set up (checked).** It waits 2 seconds of silence before a turn ends. Nothing rated instant or low can meet its
  target through that path.
- **The same question is answered in several places.** The audit reports 6 copies of the stalled-project check; the domain's own rule is
  used only by its test (checked). It also reports 3 routing layers, 3 model lists and 4 screen routers.
- **Voice sits on top of the app, not beside it (checked in the build files).** `core-voice` depends on `core-coach`.
- **Rules live in prompts and database queries**, so they cannot be tested or reused (flaws A3, A8).

## 1. The hexagon

### 1.1 Domain (the centre: no Android, JSON, database, network or vendor)
- **Types:** Item, NextAction, Project, Area, Resource, Archive, WaitingFor, CalendarEntry, Tickler, Someday, Horizon, Context, Proposal.
- **Action catalogue:** one typed entry for every chart action (section 3).
- **Rules:** stalled, now-ranking, anchor math, readiness, two-minute, review order, PARA placement, what may be deleted.
- **Policies:** may speak, may write, must confirm, must review, may leave the phone, may spend a model call.
- Every policy returns **the decision and its reason**.

### 1.2 Application (use cases)
- One `ActionRunner` for every action, from tap, voice, notification or timer: check slots → check policy → confirm if needed → write to
  the outbox or the store → reply → log.
- Screens and voice call only this. Neither writes to the store itself.
- It owns conversation state: focused item, pending question, review step, mode, undo.

### 1.3 Ports (named in the words of the app)
- `Memory`: `findItems`, `apply(change)`, `pending()`. Never "run this query".
- `Router`: `pickFamily`, `pickAction`. `Reasoner`: deeper, slower work. `HandOver`: to Gemini and back.
- `Ears` (words heard), `Mouth` (words said), `Notifier`, `Scheduler`, `Clock`, `DeviceState` (headphones, locked, call, quiet).

### 1.4 Adapters
- Neo4j, the model providers, Gemini Live, Gemini hand-over, on-device wake and speech, Android services, Compose screens.
- **Test for the design:** delete the database or swap a model vendor, and no domain file changes.

## 2. Latency classes

| Class | Target | Allowed | What you see or hear | If it misses |
|---|---|---|---|---|
| Zero | under 0.2 s | rules and local data; no network | the change itself, a tick or tone | it is a bug |
| Low | under 1.5 s | one small model call | a short confirmation | fall back to a short question or capture it |
| Med | under 5 s | one larger call, may read memory | "checking", then the answer | answer what is known, finish later |
| High | seconds to minutes | many steps, Gemini | "I'll work on it", a notification later | stays in the queue, visible |

Points to decide:
- Rate by **what you need**, not by what the code does today.
- One action can have two speeds: tapped is zero, spoken in free words is low.
- A slow action may start fast: capture your words instantly, sort them later. **Words are never lost.**
- Time is counted from the end of your speech to the first sound or screen change, so the 2-second wait counts.
- Zero and low actions must work offline, or say that they cannot.

Proposed split of 176 actions (144 chart names and 32 assistant controls): zero 49, low 80, med 24, high 23.

## 3. What each action must carry

- Name, method (PARA, GTD, coach), family.
- Latency class, how often it is used.
- Who does it: you, Jarvis, Gemini, or both with the point of hand-over.
- Required and optional details, and the one question to ask when a detail is missing.
- Risk: harmless, reversible, destructive. Confirm: none, spoken yes, tap.
- Review: written directly, or held in the outbox.
- Privacy: may it be said aloud, may it leave the phone.
- Offline behaviour, undo, reply wording, support today (yes, partly, not yet).

## 4. Deciding in stages

```text
words / tap / timer / notification
 → Stage 0  rules on the phone          stop, quiet, yes/no, undo, taps, "note: …", what's next
 → Stage 1  pick ONE family (at most 8 offered)
 → Stage 2  pick the action and details (at most 8 offered)
 → policy   missing detail? confirm? review? private?
 → run now, or Stage 3: queue for Gemini
```

- **At most 8 choices in any call.** The limit is enforced by a test, not by care.
- **Shortlist by context first.** There are 27 families. The screen, review step, mode and focused item choose which 8 are offered, so most
  turns need two calls. The drafted ratings use three (group, family, action), which is too slow for the low class.
- **A way out of the shortlist:** "none of these" opens the full group list. It costs one call only when the guess was wrong.
- **Each stage gets only its own context.** Stage 1: words, screen, mode, last family. Stage 2: that family's actions and matching titles.
- **Several requests in one sentence** ("that's done, remind me Friday"): Stage 1 returns a list, run in order.
- **Follow-ups and corrections** ("and Monday too", "no, the other one") are read against conversation state before any model.
- **Not sure:** ask one short question with at most three choices. Never act on the first match.
- **Capture is the safe default** when nothing fits.
- **No model, no quota, offline:** Stage 0 and capture still work.
- **Cost:** two calls a turn on free tiers. Decide which provider takes routing, and what happens at its limit.

## 5. The live voice model (the hardest choice)

Tools are set when the live session opens. Whether they can change during a session is **not verified**. Three shapes:

| Shape | How | Good | Bad |
|---|---|---|---|
| A. One door | Live hears and speaks; its only job tool is `act(your words)`; the phone's stages decide | full control, testable, under 8 | extra delay and calls; the live model's understanding is used less |
| B. Few doors | Live has up to 8 family tools; one more call picks the action | one call saved | families are fixed for the session; rules split between prompt and code |
| C. Own ears | speech to text on the phone, own routing, Live only for long talk | can be fastest, works partly offline | recognition quality, two voice paths to keep |

- **Chosen direction (owner, 2026-12-23): B, a few family doors**, "if implemented correctly". Details and the trial that could
  overturn it: [5-voice.md](5-voice.md).
- Also to decide: the 2-second silence (shorter cuts you off while thinking), talking over Jarvis, what is said while waiting.

## 6. The parts that decide: what each must become

For every part, record: what it decides, inputs, output, rule or model, latency, fallback, what it may write, where it lives, its test.

| Part | Today | Target home | To think about |
|---|---|---|---|
| Wake word, wake routine | app services | adapter; "should I wake" is policy | payment mode, locked phone, double wake |
| End of turn, addressed to me | live model and phone checks | adapter plus conversation state | 2-second wait, silence, rant |
| Phrase matchers (rant, queue, end) | keyword checks in voice code | Stage 0 | one list, tested with real sentences |
| Intent and tool choice | live model, typed lane, skill prompts | Stages 1 and 2 | one router for voice and text |
| Item matching by name | two matchers; first title hit | domain | ask when unclear; never silently use the current item |
| Model and provider choice | router, fallback order, ledger | model adapter | one list; quota; failure must not lose words |
| Now ranking | domain, plus re-sorting outside it | domain only | one order everywhere |
| Stalled, area health | copies in several files | domain only | waiting and calendar: do they count? |
| May I speak | policy rules and other checks | one policy | private items, headphones, call, quiet |
| May I write | wall, direct writes, holds | one policy | section 7 |
| Hold for review | outbox rules | domain | direct writes must not cancel the hold (checked: they do) |
| Confirm first | prompt wording and code | policy | destructive and children need a tap |
| Hand to Gemini | prompt builder, screen automation | `HandOver` port | prompt built from domain rules, not hand-written |
| Reminders, rhythm, attention | several engines | domain coach (section 8) | one owner of "what interrupts you" |
| Speech voice choice | three voice engines | `Mouth` adapter | fallback order |
| Phone automation | accessibility watchers | adapter with a consent policy | it presses consent buttons itself (checked) |

## 7. Writing and review

- One path: every change is a `Proposal` or a `Change`, and the runner decides which.
- Outbox as temporary truth: screens and answers read store **plus** pending changes.
- Decide what may skip review. Suggested: only what you tapped, and capture.
- Reject and undo must work for every change, including the ones applied at once.
- Never say "saved" before it is.

## 8. Being a coach: decisions beyond PARA and GTD

- **When to open my mouth:** timer, missed anchor, stalled project, review due, you opened the app.
- **Whether to:** quiet, call, driving or meeting, private, how often you ignored it, daily budget of interruptions.
- **What to say:** one next thing, a question, praise, a nudge, a persona line. One message at a time.
- **How hard to push:** first nudge, second, then let go and raise it at review.
- **Act or ask:** which changes it may make unasked (suggested: none).
- **Conversation:** listen silently during a rant, when to summarise, when to end.
- **Overload:** too much planned for the day, offer to drop or move, never pile on.
- **Follow-through:** ask about what you said you would do; record kept and broken promises.
- **Learning:** dismissals and snoozes change timing. Where is that stored, given the memory can be deleted?
- **Rhythm:** morning plan, evening close, weekly review: who triggers each and what a skip means.
- **Safety:** what it must never do (money, sending messages), and what it says to distress.
- Each of these is a rule or policy in the domain. A model may word it; it does not decide it.

## 9. Seeing and testing decisions

- A decision log: words, stage, choices offered, choice, reason, time taken. Kept on the phone, cleared by you.
- A set of real sentences with the expected action, replayed on every change to prompts or models.
- Measure the latency of each class on your phone before calling a target met.
- A screen or voice answer to "why did you do that?"

## 10. Order of work (nothing starts without your yes)

1. Agree the classes and the stage shape, then run the voice trial ([5-voice.md](5-voice.md)).
2. Action catalogue and policies in the domain. No behaviour change.
3. `ActionRunner` and the outbox rule; move writes onto it, one family at a time.
4. Router stages, tried beside today's behaviour and compared in the decision log.
5. Coach decisions.
6. Remove what is replaced. Removals need your permission.

## Found on the way (fix or not, separate from the redesign)

- A direct change during a talk means nothing from that talk is held for review (checked).
- The database set-up automation presses Accept or Continue on sign-in consent screens without asking (checked).
- Reported by the audit, not checked: a few model calls declare the wrong tool need; the after-talk summary has no fallback model.
