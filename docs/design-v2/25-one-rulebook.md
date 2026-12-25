# 25 · One rulebook for the app and Gemini (all-agent review, 2026-12-25)

**Status: Open. Nothing here is decided or built.**

The question: should each skill rule be written once in the app's core code, with Gemini's skill text and the app's checks built from it?

## The proposal (lead's combination)

**Partly.** The app owns yes/no rules, numbers and word lists. Judgement stays prose. The whole skill is not generated. Gemini writes
straight to memory, so generated text is only advice.

Smallest first, each reversible:

0. (wellbeing) Confirm the offline crisis path works without Gemini; only the app schedules or rings, after a tap; the app never surfaces
   feelings, people or health as tasks; skill and app take crisis and consent text from one source.
1. One table of invented cases with the right answer (stalled project; crisis, private and refused-nudge cases), run against Kotlin and
   each query on a throwaway local database, never the owner's. Needs a new `tilt:*` task.
2. Build the project cap and the repeat list from code, skill text byte-identical.
3. Give "paused" one meaning across screens.
4. Trial on invented data: Gemini proposes, the app checks and files, only odd ones ask. Count how often they ask (designer).

The proxy's conditions for step 4: show "Got it from Gemini, checking" at once, in the person's words; say so if checking waits for the app
to open; never lose a timed reminder that way; one odd item at a time; never change or drop without a tap.

## Views

| Who | View |
|---|---|
| lead, a second architect, methods, wellbeing, reviewer, AI expert | Partly |
| designer | Yes: rules loaded from memory. Overruled (Gemini could alter rules it reads; stretches "nothing core in the database"); accepts |
| human proxy | One master list if pasting is rare. Deferred, as the skill changes too often; accepts the plan with the conditions above |
| web research | Partly; real enforcement needs checked save tools in place of raw writes |

## Unchecked

- Google's help page says custom Gemini connectors need: 18+, US, personal account, English, history on
  ([help](https://support.google.com/gemini/answer/17209137)). Whether this covers the owner's setup is not checked.
- A tiny skill that fetches rules on each chat, and a free hosted checking server, are both untried.
- What Gemini says in a chat stays outside the app's control in every option.

## For the owner

- May Gemini stop writing to memory directly, if step 4 works?
- Is the limit of 8 active projects advice you can change (methods and lead: yes)?

## Step 0 results: the safeguards (2026-12-25)

Read from the code by agy, main points re-checked by hand. Nothing was run, built or changed.

| Safeguard | Result | What the code does |
|---|---|---|
| Offline crisis path | **Fails** | No crisis response exists, and the specs do not ask for one. `DistressCheck` adds one "are you all right?" line in the capture path only, then carries on to model and capture. Voice, quick capture, share, notification reply and hand-over to Gemini were reported as unchecked (not re-checked by hand) |
| Only the app rings, after a tap | **Fails as worded** | Dated items Gemini wrote arm alarms with no tap, and `CalendarAlarms.fire` does not read the app's quiet hours. Also `dropRemovedChoicesOnce` turns a stored "Jarvis may speak up: off" back on, once |
| Feelings, people, health never surfaced as tasks | **Partly** | Reported: nothing filters them out of Now; the lock screen is masked (not re-checked by hand) |
| One source for crisis and consent wording | **Fails** | Reported: separate copies in the domain, prompts and screens; the skill text has no crisis wording |

**Care before fixing row 2:** asking for a tap would stop a reminder set through Gemini from ringing until the app is opened, which the
proxy's condition rules out. It is a choice, not a plain bug.

## Built and tried (145/40.116-118, 2026-12-25)

The proxy chose all three fixes; wellbeing, designer and methods agreed them. Quiet hours follows the proxy: an item whose author is
unknown is asked about earlier in the day. Built by agy, rejected twice in review, passed the third time, merged. Android and iOS compile;
tests written, not run.

Tried on the emulator with the network off: the heavy-moment screen appeared on a typed phrase, "Not now" kept the words, the call button
filled the dialler without calling, and "Help now" is in Settings. Not tried: voice, notification reply, the other entry points, a trusted
person, "I didn't mean that", quiet hours, the speak-up card buttons, a real phone.

**Proxy's verdict:** mostly satisfied. Wants: the words hidden from view after "Not now"; the trusted-person and speak-up cards not shown
right after; a way to text as well as call; other cards back afterwards; clearer button names on the speak-up card.

The owner approved the help-line numbers on 2026-12-25. **Open:** Reviewer follow-ups: an open sheet or dialog may sit above the screen; after
"I didn't mean that" the line may still be left out of what is saved.
