# The whole app, redrawn (round 7, 2026-12-24)

[Pictures](12-whole-app-mockups.html), invented data. From [11-requirements.md](11-requirements.md), not from today's screens.
A proposal, revised with the experts' and the proxy's findings. Nothing built, **nothing removed without a yes**.
It replaces the screen set of rounds 5 and 6; ADR-032 to ADR-038 still hold.

## The idea

**There are no pages to manage. There is your day, one question at a time when something needs deciding, and a shelf.**

- The app opens on **now**, on one line of time: what happened above, what is coming below.
- Deciding happens **Step by step**: one question, big answers, stop whenever.
- Anything kept is on the **Shelf**, but asking is quicker than looking.
- Every change says what was done and where it went, with Undo.

## What exists

| Surface | What it is |
|---|---|
| **Today** | The line of time: earlier, now, next, coming days. Answers to questions appear at now. |
| **Step by step** | Sorting, weekly look, making room, big jobs, finishing. "Stop here" keeps your place. |
| **Shelf** | Five lists, then four groups: **To finish** (projects), **Ongoing** (areas), **Saved info** (resources), **Old and done** (archive). |
| **Thing** | One page for a note, to-do, person, project or folder, opened from Today or Shelf. |
| Help screens | Calm, danger. Full screen, their own quiet look, never part of a queue of questions. |
| Outside the app | Lock screen, small card over another app, persona full screen, share menu, quick tiles. |

The words in brackets are for this page only; the app never shows them.

**Always there, same place:** a thin row **Calm · Get help · Quiet** (one tap each, pictured icons as well as words, on every app screen), then the bar: Today, Shelf, the box, the talk circle under the right thumb. Outside the app the same three are quick tiles (**new**).
**Listening:** while the microphone is on, a strip says "Listening" and the circle reads **Stop**. One tap stops it.
**Unfolded:** Today, the row and the bar stay on the right half; what you open shows on the left.

## Rules that never bend

- One green button at most. One warm colour for "careful". One neutral look, light and dark. No boxes around lines.
- Nothing moves while you read; new things wait behind "Show".
- Send, pay, delete or change a plan: shown first, then a yes.
- Locked phone and the card over other apps: anything about money, health or family says only **"Important reminder"** ([BEHAVIOR_SPEC](../BEHAVIOR_SPEC.md) line 99). Private items are never spoken.
- **Bills, medicine, health visits, school and care lines are never moved or folded away** by Make room or work hours.
- Work hours: home things fold until the evening unless urgent (a bill due today, medicine, a child to pick up, a leave-by time, "don't let me miss this").

## Receipts: where did it go

Every choice leaves a line with the place, **Change** and Undo.

| Choice | Line shown |
|---|---|
| Just keep | "Kept in Saved info / Home." |
| Not now, a date | "Back on Sat 21 Mar." |
| Not now, one day | "In Maybe later." |
| Put away | "In Old and done." |
| Bin it | "In Old and done, marked binned." Deleting for good is separate and asks first. |

## Folders and projects

- Only **empty Saved info folders** are removed by themselves, with a line and Undo. Projects and ongoing things leave only by **Finished, Drop or Retire**.
- A project with nothing left stays and says **"nothing next"**. The rule is the same however it got there: no next action, no waiting-for and no upcoming event (repeats count).
- **Finished and Drop** both ask what to keep, skippable.
- A new project is saved first; "What's the first step?" comes after, skippable.
- An ongoing thing has an optional line, "What good looks like".

## Weekly look: four steps

On the day you set; shows when you last did it; resumes where you stopped.

| Step | Covers |
|---|---|
| 1. Clear your head | Collect with prompts; sort what waits until none are left. |
| 2. Dates | Last two weeks, next four. |
| 3. Open things | To do, waiting (owed to you and by you, what to chase), To finish (incl. "nothing next"), checklists, anything out of date, Ongoing that has gone quiet. |
| 4. Maybe and new | Maybe later, new ideas, repeated moans (if allowed). |

## Care and safety

- **Calm** starts breathing at once: no question, no signal, stoppable.
- **Get help** shows calm words, "Who can I talk to?" (your own people and what helps, offline) and, **only if you set them**, your trusted person and emergency number. None set: words only, no invented or dead button.
- The same screen opens at once on words of **danger to you or others, abuse or a medical emergency**. A small fixed phrase list (English and Hinglish) on the phone only opens the screen: it files, counts and sends nothing.
- After **"I'm safe"**, persona, clips, songs and nudges stay paused for the rest of the day.
- **Calm or worry help is offered** only after you said yes to coaching: once, a quiet line inside the app, never spoken, never on the lock screen or over another app, not in payment mode.
- **Worries and feelings** are kept and are never asked "is there something to do?" unless you choose worry sorting (Mine, Someone's, Nothing now). Something not yet read waits outside sorting until it is, unless you open it yourself.
- **Check-ins** are off until you say yes, marked "Check-in" when they come, and "stop checking in" ends them.
- **Noticing moans** is off until a yes, and only about things and chores: never people, health, feelings or private items.
- **Wording rules cover model replies too:** no diagnosis, no medicine, diet or substance advice, no "you should", no promises, no pushing to confront, no counting failures. No "gone quiet" mark on your own health.
- **Forget this** removes the item and the places that quote your words from it.

## Shapes (A2UI-shaped, our own Compose code)

`Line`, `Now` (sentence plus one thing), `Reply` (at most three), `Do` (green), `Careful`, `Did` (where it went, Change, Undo), `Quote`, `Ask`, `Answer`, `Group`, `Row`, `Breathe`.

The model returns only an intent and item ids. The phone draws, so a model cannot invent a button.

## Every requirement has a home

T = Today, S = Step by step, Sh = Shelf, Th = Thing, O = outside the app, C = help screens. **New** = I expect new work, not just a new screen (not checked in code).

| # | Home | How |
|---|---|---|
| H1 | T | Morning: fixed things, "leave by", one thing not to miss. |
| H2 | T | School, fees, medicine and visits are dated lines marked "Family". |
| H3 | T | Say or type anything: kept, with the receipt. |
| H4 | T | Ask; dated quotes appear at now, replaced ones marked. |
| H5 | T, O | Warn days ahead on bills, renewals and forms. |
| H6 | T | Work hours: deadlines and next step; home folded unless urgent. |
| H7 | T | Reply "What fits 5 minutes?"; To do has the same filter. |
| H8 | T | "I'm out", or "what do I need from the chemist?". |
| H9 | T, Sh | Waiting: "Owed to you" and "You owe", since when, chase date; the chase shows on Today. |
| H10 | T | Night wrap-up: done, moved, get ready. |
| H11 | S | Make room: shows keep and move; nothing moves until yes. |
| H12 | S | Step 4 of the weekly look, only if allowed. **New** |
| H13 | S | Big job: what's in the way (exams, visitors, money), then one step. |
| H14 | S | Step 3 shows slipping and out-of-date things. |
| H15 | T | "Now Friday, was Thursday", Undo. Old fact only in history. |
| Never | all | Receipts and history; yes before big actions; Quiet; Listening shown; repairs never block capture. |
| G1 | T, O | Box, talk, tile, share menu; dated. |
| G2 | S | Empty my head: trigger questions until "That's all". |
| G3 | T, S | "4 to sort"; one at a time to none. |
| G4 | S | Yes, Just keep, Not now (date or maybe), Bin it; each with its receipt. |
| G5 | S | After Yes: Did it (2 min), Someone else, On a date, Add to my list. |
| G6 | S | Not finished without a next step (and "done looks like" if several). |
| G7 | Sh | To finish shows every open one, the true count and "nothing next". |
| G8 | Sh | To do, grouped by places you name. |
| G9 | T | Only timed or that-day things on the days; wishes never. |
| G10 | Sh, Th | Who, since; Got it, Chased, Change, Take back. |
| G11 | Sh | Maybe later: Start it or Delete. |
| G12 | S, T | Gone until the date; returns that day and asks the sort question again; can be deferred again. |
| G13 | Th | Notes, links, files under the project. Files **New** |
| G14 | Sh, Th | Saved info; no task needed. |
| G15 | Sh, Th | Checklists: edit, tick, Reset. **New** |
| G16 | Th | Edit words; Move, Make it a project, Drop, Done; by voice too. |
| G17 | T, S | Said right after the last step, and in the weekly look (rule above). |
| G18 | T | Today's fixed, returned and overdue lines, unasked. |
| G19 | T, O | Settings: your weekly day. Line and reminder; "last done 6 Mar"; resumes. |
| G20 | S | The four steps above. |
| G21 | T, Th | "What now?" by place, time, energy; you pick. Each thing has "takes about" and "energy": model's guess marked, "?" if unknown, you can edit. **New** |
| G22 | T | "Done" or "Keep this" asks no follow-up. |
| G23 | S, Sh | Ongoing, looked at in step 3; quiet ones marked (not your own health). |
| G24 N | Th | "What it's all for", a note under Saved info. |
| G25 N | S | Purpose, outcome, ideas, order, next step. |
| G26 N | Th | A person's page holds "Bring up next time". |
| G27 N | Sh | To read, a checklist. |
| G28 | all | One store; "Not synced yet" on the line; voice says the same. |
| P1 | T, O | No question of where. Files **New** (build step 6) |
| P2 | S, Th | Move: To finish, Ongoing, Saved info, Old and done, or Bin; receipt names the folder. |
| P3 | Th | "Done looks like" and "By", editable; saved before any step is asked. |
| P4 | S, Th | New folder offered while filing into it; optional "What good looks like". |
| P5 | Sh, Th | Open, read, add, edit. |
| P6 | Th | Move or rename, any group to any group. |
| P7 | Th | Finished, Pause, Drop, Retire: to Old and done with contents and reason. |
| P8 | Th | "Bring back", everything with it, one tap. |
| P9 | T | Ask or type; includes Old and done. |
| P10 | Th | Ongoing link optional; no cap. |
| P11-P13 N | Th | Under More: Combine, Split, Delete for good (confirm), Give to Gemini. |
| P14 | Sh | Four named groups; To finish shows outcome and date. |
| P15 | T | "Kept in <folder>. Change, Undo" or "Not filed yet". |
| P16 | S | Finished and Drop ask what to keep; Skip. |
| P17 | T, S | "7 to sort" once a week. |
| P18 | T | Old hits grey, "was in To finish", below live ones. |
| P19-P21 N | S, Th | Passed dates and stale weeks asked weekly; related notes on the Thing; monthly "still true?". |
| P22 | Sh | One level, one home; only empty Saved info folders go by themselves. |
| P23 | all | No tags, no setup to file, sync is automatic. |
| P24 | Th | Keeping never needs a task or status. |
| W1 | T | Offline: "Saved on this phone. Not read yet". Later: "Read now", with what it became. |
| W2 | T | "One small thing": Smaller, Another, Not now, Stop. |
| W3 | T, O | "Can't miss" and "Missed", bills and health included; never moved or folded. |
| W4 | S | Worry sorting only when chosen. |
| W5 | C | Calm, one tap from anywhere. |
| W6 | C | Get help, one tap from anywhere, or opened by danger words. **New** |
| W7 | T | Quiet, one tap or one phrase; "Quiet is on · Undo". |
| W8 | O | Off until yes; few, quiet hours, easing off; stop by voice. |
| W9 | Sh, Th, O | "What I know and who gets it"; Forget this; lock screen rule. |
| W10 | all | Wording rules for fixed text and model replies. |
| W11 | C | Who can I talk to?, offline; says it is not therapy. |
| W12-W14 N | S, C | Park until a time; comfort on request; your "what helps". |
| Also asked | O, Sh | Persona full screens and clips outside the app; songs and Fan corner at the foot of Shelf; keys, models, repairs under **Under the hood**. |

## Every existing screen and sheet

Kept idea = survives in new form. Absorbed = its job moves. Deleted = screen and job go (needs a yes).

| Existing | Fate |
|---|---|
| My day, coach home | Absorbed: Today |
| Talk, capture sheet, message bar | Absorbed: bar and lines on Today |
| Search / Ask | Absorbed: ask at now |
| Calendar; its jump, new date, drop, cancel and edit sheets | Absorbed: coming days on Today; Thing; jump by asking or "Pick a date" |
| To do and its filter, List, "Not this" sheet | Absorbed: Shelf To do; "Another" reply |
| PARA pillars, folder, move and extract sheets, Projects, Part of life, Maybe later | Absorbed: Shelf and Thing |
| Project, item page, item sheet | Kept idea: Thing |
| GTD choices sheet | Absorbed: answers and Thing |
| Horizons | Absorbed: one note, "What it's all for" |
| To sort, weekly look-back (stepper, review), day plan, step plan | Kept idea: Step by step |
| Journal | Absorbed: earlier days on Today |
| Hand over, queue sheet, change-before-sending | Absorbed: "For Gemini" list on Shelf, shown first as a card |
| Orb arc, Everything panel, orb help sheet, code dialog | Deleted |
| First key, finish setup, set up, setup and repair, permissions, memory login, connector, skill, ready check | Absorbed: a card on Today, opening one fix screen at a time |
| Settings | Kept idea: one plain list at the foot of Shelf |
| Quiet & voice, voice, speak up, coaching limits, languages | Absorbed: Settings rows "When I speak" and "Voice and language" |
| Privacy, memory & data hub, export, phone and privacy hub | Absorbed: "What I know and who gets it" |
| Appearance, look hub | Deleted: follows the phone |
| Help | Absorbed: ask "how do I" (short answers offline) |
| Models and keys, model and key panels, allowed models, API keys, Gemini and Google accounts, limits, usage, memory tools, phone copy, convert memory, Google Home wake | Absorbed: **Under the hood**, rows that open in place |
| Gemini automation (experimental), self-check, logs, diagnostics screens | Screens deleted; self-check runs inside a fix; "Copy a report" replaces logs. Automation feature needs a yes |
| More hub | Deleted |
| Payment dialog | Absorbed: a choice card from its tile |
| Persona plugins, Fan corner, Sources, songs, clip view | Absorbed into Fan corner; clip view stays outside the app |
| Reminder card, full-screen persona alert, lock screen notices | Kept (ADR-034, ADR-035) |
| Share receiver, talk window, sign-in return, quick tiles | Kept: ways in, not screens. Tiles not reviewed |

## With and without a model

| Works offline and out of quota | Needs a model call |
|---|---|
| Keeping typed words and recorded speech | Turning speech into words; reading words into a kind, date or person |
| Today, "what now", five minutes, "I'm out", night | A question the phone search cannot answer |
| Step-by-step questions, Make room, weekly look; sorting of read items (unread ones if you open them) | Suggesting a next step, plan, "takes about" and energy (you can type your own) |
| Shelf, Thing, move, undo, finish, bring back | Noticing repeated moans (weekly, optional) |
| Word search, reminders, Calm, Get help, Quiet | Gentle wording of check-ins (fixed text if none) |

Estimates from [9-redraw.md](9-redraw.md), not measured: a tap costs nothing; a typed or spoken sentence about 1,500 tokens in and 100 out; a plan 2,000 in and 500 out; about 120 sentences a day on one free model. The effort guess should ride on the sorting call.

Offline words are marked "not read yet"; a time inside them will not ring, and the line offers "Set a time". When read, a line says **"Read now"** and what it became.

## Build order

Each step ships alone; old screens stay until their replacement is accepted.

1. Calm, Get help, Quiet: the row and the two screens.
2. Bar and Today, read only, with the lock screen rule kept.
3. Keeping: receipts, Change, Undo, Listening, "not read yet" and "Read now".
4. Coming days on Today; retire Calendar pages.
5. Thing page.
6. File storage: save a file or share one, open it from its Thing.
7. Shelf and the folder rules; retire folder, project and list pages.
8. Step by step with sorting, then Empty my head.
9. Weekly look, day wrap-up, Make room, big jobs.
10. Fix cards and Under the hood; retire settings pages.
11. Unfolded halves.

## Open

- Owner: the trusted person and emergency number (W6).
- A "you're near a shop" offer: later, and only if you turn it on. Not in this build.
