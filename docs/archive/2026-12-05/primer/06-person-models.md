# 06. Person models

Jarvis's vision starts with "a **living model of one person**". This primer explains what that means and how it
differs from simply storing a person's information.

## A store of information vs a model of a person

| A store of information | A model of a person |
|---|---|
| "Sam's dentist appointment is on the 4th" | "Sam avoids medical appointments and needs a nudge the day before" |
| "Sam bought a sponge" | "Sam stalls on chores when the tools aren't ready" |
| organised by where things are filed | organised around what Sam wants, how Sam behaves, what helps Sam |
| answers "what do I have?" | answers "what will help Sam right now?" |

Both are useful. The difference is that a model lets the system **predict and decide**, not just look things up.
A system can have a perfect store and still understand nothing about its user.

## Three layers, borrowed from cognitive science

Psychology describes human memory in layers; person models often copy the split.

| Layer | Holds | Example | Changes |
|---|---|---|---|
| **Semantic** | lasting knowledge: values, preferences, relationships, hurdles, patterns | "Sam prefers simple language"; "Sam loses evenings to phone scrolling" | slowly, on evidence |
| **Episodic** | what happened, and how it went | "Tuesday 18:14: Sam was stuck scrolling; a 'stand up and stretch' nudge worked" | appended, never rewritten |
| **Working** | the current moment | "Sam is at a café, ordering lunch, short on time" | constantly; expires fast |

Systems often build the first two and forget the third. Without a working layer, "what should Sam do now?" can only
be answered from the clock and a list, which turns an assistant back into a scheduler.

## What a person model contains

- **Wants:** what the person wants to be true, at every scale: a deadline ("pay the bill by Wednesday"), a routine
  ("cook dinner nightly"), a standing value ("be healthier") with no date at all.
- **Standards:** what "going well" looks like in each part of life.
- **Obstacles:** what gets in the way, often in the doing rather than the remembering.
- **Methods:** what works for this person (step-by-step ways of doing things, tricks, workarounds).
- **Experiences:** things lived through, with the lesson learned.
- **Patterns:** recurring behaviour the system has noticed ("late starts on days without breakfast").
- **People:** who matters, and whose views are whose.
- **Boundaries:** what the person has said no to.
- **The relationship:** how much the person trusts the system to act on its own, per part of life.

## Beliefs, not facts

Much of a person model is the system's *guesses*. Treat them as beliefs:

- **Confidence:** how sure (0–1).
- **Evidence:** links to the events that support it.
- **Status:** `hypothesis` until there's enough evidence (or the person confirms), then `active`, and `retired` if
  disproved. Keep retired beliefs so they aren't re-learned.
- **Revision:** when evidence contradicts a belief, lower the confidence or replace it with a new version.

A common rule: no single bad day becomes a pattern. Require several independent pieces of evidence before a guess
changes behaviour.

## Whose belief is it?

People tell assistants about other people. "Alex thinks committing to one option means losing all the others" is
Alex's view, not the user's. A model needs to separate:
- statements **about** a person (facts concerning them), and
- statements **held by** a person (their beliefs).

Otherwise the system will one day advise the user using someone else's values.

## Learning from outcomes

A model is "living" only if it changes from what happens:
- a method that keeps failing loses confidence;
- nudges that get ignored at a certain hour teach the system not to speak then;
- a corrected fact ("the meeting is on Thursdays, not Tuesdays") replaces the old one, with history kept.

This needs the system's own actions *and their outcomes* in memory, not just the user's data (see primer 08).

## Visible and deletable

Everything the system believes about a person should be visible to them and deletable by them. This is both a trust
requirement and a quality tool: users correct wrong beliefs when they can see them.

## Key takeaways

- A store answers "what do I have?"; a model answers "what will help this person now?"
- Semantic (lasting), episodic (what happened) and working (now) layers; don't forget the working layer.
- Model wants at every scale, including standing values with no date.
- Treat inferences as beliefs with confidence, evidence and revision; separate "about" from "held by".
