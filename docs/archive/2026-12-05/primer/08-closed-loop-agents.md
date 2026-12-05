# 08. Closed-loop agents

Jarvis's vision says it should, "moment by moment, do the single most valuable thing it can, or stay silent". This
primer explains the control idea behind that sentence and what it demands from memory.

## Open loop vs closed loop

Borrowed from control engineering:

- **Open loop:** act on a schedule, regardless of what happens. A timer fires, a reminder is announced, the user is
  asked "did you do it?", and the answer is logged. This is a diary with an alarm clock.
- **Closed loop:** continuously **sense → estimate → act**, and adjust from the result. The aim is the outcome, not
  the announcement.

"Gym at 6" in an open loop means *say something at 6*. In a closed loop it means *start making the gym happen now*:
check whether the bag is packed, notice the user is still in bed at 5:30, suggest the smallest step that keeps it
possible.

## The loop

| Step | Question | Needs from memory |
|---|---|---|
| **Sense** | What's happening right now? | the current moment: activity, place, energy, free time |
| **Estimate** | What's at risk, what's possible? | wants, deadlines, routines, standards, obstacles, patterns |
| **Decide** | What is the single most valuable thing to do now, if anything? | what has worked before in similar moments; boundaries; trust level |
| **Act** | Do the smallest effective thing, or deliberately stay quiet | a vocabulary of actions |
| **Learn** | How did it land? | a record of the decision, its reason and its outcome |

## Active vs passive, and the narrow band

Two failure poles:
- **Passive:** says nothing unless certain. Feels polite; helps no one. Systems drift here because every complaint
  ("too many reminders") gets fixed by adding a restraint.
- **Annoying:** speaks constantly, about everything.

A good agent lives in the narrow band between them: **it assesses far more often than it speaks**, and when it
speaks, it says why.

## Staying silent is a decision

In a closed loop, "do nothing" is one of the actions, chosen because nothing else is worth more right now, not the
default when unsure. When unsure, the right move is often to *learn* (ask one short question), not to stay quiet.

The memory consequence: the agent's choices, including deliberately holding back a ready suggestion, need recording
with the reason. Recording every idle check is wasteful; recording **what it said, what it held back, why, and how
each landed** is what lets it improve.

## A vocabulary of actions

A small, fixed set keeps behaviour inspectable. A typical set:

`remind` · `coach-toward` (prepare in advance) · `check-in` · `encourage` · `seek-context` (ask one question) ·
`rescue` (save a failing attempt now) · `connect-people` · `just-talk` · `stay-silent`

## Intentions as the general unit

If the loop is about outcomes, the thing it serves is an **intention**: anything the person (or the agent) wants
to be true. Reminders, goals, routines and standing values are not different kinds of thing; they are intentions
with different fields filled in:

| Shape | Fields present |
|---|---|
| reminder | a time |
| goal / project | an outcome, a deadline, stakes |
| routine | a cadence |
| standing value ("be healthier") | none of the time fields |

A standing value matters because a pure task manager can't express it, yet it's exactly what lets an agent notice a
free evening and offer a small step towards it.

## Initiative and trust

How much the agent does on its own should track the relationship: rise with success, fall with rejection, and be
set separately per part of life (more freedom with fitness than with money). A "no" must be durable: the agent
doesn't raise it again without a new reason.

## Key takeaways

- Closed loop: sense, estimate, decide, act, learn; aim at outcomes, not announcements.
- Live in the band between passive and annoying; silence is a chosen action.
- Memory must hold the moment, the wants, what has worked, and the agent's own decisions with outcomes.
- Treat reminders, goals, routines and values as shapes of one idea: the intention.
