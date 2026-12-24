# The whole app, redrawn (round 7, 2026-12-24)

[Pictures](12-whole-app-mockups.html), invented data. From [11-requirements.md](11-requirements.md), not from today's screens.
A proposal: not yet judged by the `human` agent, nothing built, **nothing removed without a yes**.
It replaces the screen set of rounds 5 and 6; ADR-032 to ADR-038 still hold.

## The idea

**There are no pages to manage. There is your day, a conversation that asks one thing at a time, and a shelf.**

- The app opens on **now**, on one line of time. Above it is what happened, below it what is coming.
- Anything that needs deciding becomes a **sitting**: one question, big answers, stop whenever.
- Anything kept is on the **shelf**, but asking is quicker than looking.
- Every change leaves a line on your day saying what was done, with Undo.

## What exists

| Surface | What it is |
|---|---|
| **Today** | The line of time: earlier, now, next, coming days. Answers to questions appear at now. |
| **Sitting** | Full screen, one question, up to four answers, "Stop here" keeps your place. |
| **Shelf** | Five lists, then four groups of folders: Doing, Looking after, Kept, Put away. |
| **Thing** | One page for anything: a note, to-do, person, project or folder. Opens from Today or Shelf. |
| Outside the app | Lock screen reminder, small card over another app, persona full screen, share menu, quick tiles. |

**The bar, always the same place:** Today, Shelf, the box, the talk circle (right thumb).
**Unfolded:** Today stays on the right half under the thumb; what you open shows on the left. A sitting's question is on the left, its answers on the right.

## Rules that never bend

- One green button at most. One warm colour for "careful". One neutral look, light and dark. No boxes around lines.
- Nothing moves while you read; new things wait behind "Show".
- Send, pay, delete or change a plan: shown first, then a yes.
- Private items show as "Private note, tap to see"; never on the lock screen or aloud.
- The words PARA, GTD, inbox, context and project stages are never shown.

## Shapes (A2UI-shaped, drawn by our own Compose code)

`Line` (a time-line entry), `Now` (sentence plus one thing), `Reply` (at most three), `Do` (green), `Careful`, `Did` (Undo), `Quote` (dated words), `Ask` (sitting question), `Answer`, `Group` and `Row` (shelf), `Breathe`.

The model returns only an intent and item ids. The phone draws, so a model cannot invent a button. The names map to A2UI messages later.

## Every requirement has a home

T = Today, S = Sitting, Sh = Shelf, Th = Thing, O = outside the app. **New** = I expect this needs new work, not just a new screen (not checked in code).

| # | Home | How |
|---|---|---|
| H1 | T | Morning "now": fixed things, "leave by", one thing not to miss. |
| H2 | T | School, fees, medicine and visits are dated lines marked "Family". |
| H3 | T | Say or type anything; a line appears: "Kept as ...", Undo, Not that. |
| H4 | T | Ask; dated quotes appear at now, oldest marked "since changed". |
| H5 | T, O | Warn days ahead on bills, renewals and forms; reminder card. |
| H6 | T | Work hours: deadlines and the next step; home lines folded unless urgent. |
| H7 | T, Sh | Reply "Five minutes"; To do has the same filter. |
| H8 | T | Reply "I'm out": buy and errand lines by shop, however old. No location tracking (see Open). |
| H9 | Sh | Waiting list: owed to you and by you, since when, "chase on" date. |
| H10 | T | Night "now": done, moved, get ready for tomorrow. |
| H11 | S | **Make room**: proposes keep and move; nothing moves until yes. |
| H12 | S | In the weekly look: "You've mentioned the tap three times. Do something?" **New** |
| H13 | S | **Steps**: asks what's in the way (exams, visitors, money), one step at a time. |
| H14 | S | Weekly look shows slipping and out-of-date things. |
| H15 | T | "Now Friday, was Thursday", Undo. Old fact only in the Thing's history. |
| Never | all | Undo and history; yes before big actions; "Quiet"; no listening without the word Listening on top; repairs never block capture. |
| G1 | T, O | Box, talk, tile, share menu; dated. |
| G2 | S | **Empty my head**: trigger questions until "That's all". |
| G3 | T, S | Line "4 to sort"; sitting goes one at a time to none. |
| G4 | S | "Is there something to do?": Yes, Just keep, Not now (date or maybe), Bin. |
| G5 | S | After Yes: Did it (2 min), Someone else, On a date, Add to my list. |
| G6 | S | Will not finish without a next step (and "done looks like" if several). |
| G7 | Sh | Doing shows every open one and the true count. |
| G8 | Sh | To do, grouped by places you name ("At home", "Calls"). |
| G9 | T | Only timed or that-day things sit on the time line's days; wishes do not. |
| G10 | Sh, Th | Waiting: who, since; Got it, Chased, Change, Take back. |
| G11 | Sh | Maybe later: Start it or Delete. |
| G12 | S, T | "Not now, on a date": gone until then, then at now. |
| G13 | Th | Notes, links, files under the project. File storage **New** |
| G14 | Sh, Th | Kept folders; no task needed. |
| G15 | Sh, Th | Checklists: edit, tick, Reset. **New** |
| G16 | Th | Edit the words; Move, Make it a project, Drop, Done. By saying it too. |
| G17 | T, S | Right after the last step: "Nothing next for Loft. What is?" Also weekly. |
| G18 | T | Today's fixed, returned and overdue lines, unasked. |
| G19 | T, O | On your day a line and one reminder; "Carry on, step 4". |
| G20 | S | Weekly look in order: collect, sort, 2 weeks back, 4 ahead, to do, waiting, projects, checklists, maybe, new ideas. |
| G21 | T | "What now?": answer place, time, energy as replies; up to three, you pick. |
| G22 | T | "Done" or "Keep this" never asks a follow-up. |
| G23 | Sh | Looking after shows "quiet for 3 weeks". |
| G24 N | Th | "What it's all for", one folder under Kept, offered monthly. |
| G25 N | S | Purpose, outcome, ideas, order, next step. |
| G26 N | Th | A person's page holds "Bring up next time". |
| G27 N | Sh | To read, a checklist. |
| G28 | all | One store; "Not synced yet" mark on the line. Voice says the same. |
| P1 | T, O | Box, talk, share menu; no question of where. Files **New** |
| P2 | S, Th | Sitting answers or Move: the four groups, or Bin. |
| P3 | Th, S | "Done looks like" and "By" are the first two lines, tap to change. |
| P4 | S, Th | New folder offered only while filing something into it. |
| P5 | Sh, Th | Open, read, add, edit. |
| P6 | Th | Move or rename, any group to any group. |
| P7 | Th | Finished, Pause, Drop, Retire: to Put away with contents and reason. |
| P8 | Th | "Bring back" on the Put away page, everything with it. |
| P9 | T | Ask or type; includes Put away. |
| P10 | S, Th | Area is optional; no cap. |
| P11-P13 N | Th | Under "More": Combine, Split, Delete for good (confirm), Give to Gemini. |
| P14 | Sh | Four named groups; Doing shows outcome and date. |
| P15 | T | "Put in Doing, Loft. Undo" or "Not filed yet". |
| P16 | S | Finishing asks what to keep; Skip is there. |
| P17 | T, S | "7 to sort" once a week. |
| P18 | T | Put away hits are grey, "was in Doing", below live ones. |
| P19-P21 N | S, Th | Passed dates and stale weeks asked weekly; related notes on the Thing; monthly "still true?". |
| P22 | Sh | One level, one home; a folder with nothing left is removed. |
| P23 | all | No tags, no setup to file, sync is automatic. |
| P24 | Th | A note needs no status. |
| W1 | T | Offline too: "Saved on this phone, not sent yet". Says so only after it is written. |
| W2 | T | "One small thing", with Smaller, Another, Not now, Stop. |
| W3 | T, O | "Can't miss" and "Missed" lines, bills and health included. |
| W4 | S | On yes: Mine, Someone's, Nothing now. No to-do made from a feeling. |
| W5 | S | "Calm me" starts breathing at once, offline, Stop. |
| W6 | S | Plain screen, no persona: your person, emergency line (both set by you). Phrase list on phone as backstop. **New** |
| W7 | T | "Quiet" ends prompts until you say otherwise; one line, no why. |
| W8 | O | Asked once; few; quiet hours; fewer when ignored. |
| W9 | Sh, Th | "What I know and who gets it" row; "Forget this" on any Thing. |
| W10 | all | Fixed wording rules for rule text and model prompts; no streaks or failure counts. |
| W11 | S | Offers to call or message a person; says it is not therapy. |
| W12-W14 N | S, T | Park until a time; comfort on request; your own "what helps" note. |
| Also asked | O, Sh | Persona full screens and surprise clips outside the app; songs and Fan corner at the foot of Shelf; keys, models, repairs under **Under the hood**. |

## Every existing screen and sheet

Kept idea = its own place survives in new form. Absorbed = its job moves. Deleted = screen and job go (needs a yes).

| Existing | Fate |
|---|---|
| My day, coach home | Absorbed: Today |
| Talk, capture sheet, message bar | Absorbed: the bar and lines on Today |
| Search / Ask | Absorbed: ask at now |
| Calendar; its jump, new date, drop, cancel and edit sheets | Absorbed: coming days on Today; Thing; jump by asking or "Pick a date" |
| To do and its filter, List, "Not this" sheet | Absorbed: Shelf To do; "Another" reply |
| PARA pillars, folder, move and extract sheets, Projects, Part of life, Maybe later | Absorbed: Shelf and Thing |
| Project, item page, item sheet | Kept idea: Thing |
| GTD choices sheet | Absorbed: sitting answers and Thing |
| Horizons | Absorbed: one folder, "What it's all for" |
| To sort, weekly look-back (stepper, review), day plan, step plan | Kept idea: sittings |
| Journal | Absorbed: earlier days on Today |
| Hand over, queue sheet, change-before-sending | Absorbed: "For Gemini" list on Shelf, shown first as a card |
| Orb arc, Everything panel, orb help sheet, code dialog | Deleted |
| First key, finish setup, set up, setup and repair, permissions, memory login, connector, skill, ready check | Absorbed: **Set up** and **Fix** sittings, one step each, asked when needed |
| Settings | Kept idea: one plain list at the foot of Shelf |
| Quiet & voice, voice, speak up, coaching limits, languages | Absorbed: Settings rows "When I speak" and "Voice and language" |
| Privacy, memory & data hub, export, phone and privacy hub | Absorbed: "What I know and who gets it" |
| Appearance, look hub | Deleted: follows the phone |
| Help | Absorbed: ask "how do I" (short answers offline) |
| Models and keys, model and key panels, allowed models, API keys, Gemini and Google accounts, limits, usage, memory tools, phone copy, convert memory, Google Home wake | Absorbed: **Under the hood**, one page of rows that open in place |
| Gemini automation (experimental), self-check, logs, diagnostics screens | Screens deleted; self-check runs inside Fix; "Copy a report" replaces logs. Automation feature needs a yes |
| More hub | Deleted |
| Payment dialog | Absorbed: a choice card from its tile |
| Persona plugins, Fan corner, Sources, songs, clip view | Absorbed into Fan corner; clip view stays outside the app |
| Reminder card, full-screen persona alert, lock screen notices | Kept (ADR-034, ADR-035) |
| Share receiver, talk window, sign-in return, quick tiles | Kept: ways in, not screens. Tiles not reviewed |

## With and without a model

| Works offline and out of quota | Needs a model call |
|---|---|
| Keeping typed words and recorded speech | Turning speech into words; reading free words into a kind, date or person |
| Today, "what now", "five minutes", "I'm out", night | A question the phone search cannot answer |
| All sittings' questions and buttons, Make room, weekly look | Suggesting a next step or plan steps (you can type your own) |
| Shelf, Thing, move, undo, finish, bring back | Noticing repeated moans (weekly, optional) |
| Word search, reminders, calm, danger screen phrases, quiet | Gentle wording of check-ins (fixed text if none) |

Estimates from [9-redraw.md](9-redraw.md), not measured: a tap costs nothing; a typed or spoken sentence about 1,500 tokens in and 100 out; a plan 2,000 in and 500 out; about 120 sentences a day on one free model. Out of quota: "Kept. I'll read it later."

Offline words are marked "not read yet", so a reminder inside them will not ring until read. The line says so and offers "Set a time".

## Build order

Each step ships alone; old screens stay until their replacement is accepted.

1. Bar and Today, read only: now, next, earlier.
2. Receipts: keep, Undo, Not that, offline truth.
3. Coming days on Today; retire Calendar pages.
4. Thing page.
5. Shelf; retire the folder, project and list pages.
6. Sitting engine with Sort, then Empty my head.
7. Weekly look, day plan, Make room, Steps.
8. Calm, danger screen, Quiet.
9. Set up, Fix, Under the hood; retire the settings pages.
10. Unfolded halves.

## Open

- Owner: the trusted person and emergency number (W6).
- H8 says "nearby". This uses your word ("I'm out"), not location. Is location wanted?
- W6 offline needs a fixed phrase list, against the usual no-keyword-rules direction. It only adds the screen, never decides anything else.
- Offer calm and worry sorting once when words sound heavy? (Advisor: yes, after a yes to coaching.)
