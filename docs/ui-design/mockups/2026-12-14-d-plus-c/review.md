# Jarvis screen design D + C: requirements check (2026-12-14)

For review against requirements. Mockups only; nothing is built from them.

## Outcome (2026-12-14)

The owner answered: C1 keep Calendar left and Lists right; C2 persona always on; C3 Search, Stealth, Settings, and Peek by tapping the
figure; C4 purpose colours in every persona. B1 to B7, M1 to M8 and M13 are now drawn (`phone.png`, `unfolded.png`, `states.png`);
M9 to M12 wait for the later stages. Everything below is the check of the **first** version.

## Proposal

- Look: D (night sky, one big "next thing") over C (the day as a path). The big header shrinks on scroll.
- Three tabs: Calendar, Lists, Areas. Bottom strip: nudge text (opens Chat), mic, quick capture. Actions open in slide-up sheets.
- Persona: the MJ layer stays on screen, dimmed behind text and the strip, and steps forward on open, peek and finishing something.
- Alive: it reacts while Jarvis talks and when something is finished.

No single design requirement document exists. Sources used: the Plan 86 page and its later decisions, the log of the owner's wants,
the behaviour spec, the owner's PARA/GTD conversation and the owner's standing screen preferences.

## Decisions the owner has to make (requirements that disagree)

| # | Conflict | Older rule | What the mockups do | Builder's pick |
|---|---|---|---|---|
| C1 | Unfolded layout | Calendar left, Lists right (Plan 86) | Big header left, day path right | Keep Calendar + Lists |
| C2 | Persona presence | App open and peek only (Plan 86) | Always on screen | Already changed by the owner: update Plan 86 |
| C3 | Top bar | Search and Stealth | Adds Settings, and Peek in MJ | Keep Settings; Peek becomes a tap on the figure |
| C4 | Button colours | By purpose, including green | The "go" button takes the theme colour (gold in MJ) | Green stays "go" in every persona |

## Breaks a requirement: fix before building

| # | Requirement | In the mockups |
|---|---|---|
| B1 | No time slots for flexible actions | "18:00 Call the bank" and "Tonight" sit on the time path |
| B2 | The strip is at most 2 lines | 3 lines when the nudge wraps |
| B3 | The strip offers one next action with Start and "Not this" | Neither button is there |
| B4 | The mic never disappears | Sheets and Peek cover it |
| B5 | Stealth: titles read "Task", persona pictures hidden | The whole screen is blurred, the figure stays |
| B6 | Drop asks first; reversible changes show Undo | Drop acts at once, no Undo anywhere |
| B7 | Appointments are fixed, not things to tick off | The dentist has a tick circle |

## Missing

| # | Requirement |
|---|---|
| M1 | Add, move and cancel an appointment; repeat labels |
| M2 | Reaching future weeks and months |
| M3 | Weekly review card on Calendar when due, and its 3 conclusions with evidence |
| M4 | Journal, reference notes, weekly review and Gemini hand-over (the "More" block in Lists) |
| M5 | The queue ("11 queued") |
| M6 | A "Sources" way to open the citation for every MJ picture; "Jarvis coach line, not a quote" |
| M7 | Ask before speaking: the on-screen ask and its yes or no |
| M8 | Silent "what changed" card after Gemini, masked in Stealth |
| M9 | Replan warning ("this no longer fits"), morning line, "smaller, blocked or drop?" after the third "Not this" |
| M10 | Jarvis pointing at an item, and up to 3 choices with one recommended |
| M11 | The persona reaction after a miss or a stall (a 2 to 4 second beat, then Jarvis gives the action) |
| M12 | The sky shifting as a deadline nears |
| M13 | Empty day, offline, signed out; "anywhere" context group |

## Met

Three tabs, Calendar first. Search and Stealth in the top bar. Free gaps and leave time. Buttons on one overdue item only, the rest
as one row. "Do now" sets focus and keeps the date. Lists chips including Projects, Waiting, Someday, Checklists with "Uncheck all";
checklists only under their chip. "Not this" with smaller, swap, blocked, move. Area colours with a reason; "quiet is fine";
Resources and Archive; at most 8 active projects; no goals. No full-width action buttons. Coach is called Jarvis; no "Sir". A
visible line when sync is broken. Motion stops when the system asks for reduced motion.

## Risks

- Gold (MJ accent) and amber (an area needing care) look alike.
- Small text (11 to 12 px) over a moving backdrop.
- Blur and many moving layers may cost battery and frames on the phone; not measured. Motion now runs in Battery Saver too.
- The MJ figure is a plain stand-in; a real picture needs a curated, cited still.

## Questions for the reviewer

1. Which "missing" items must be drawn before any code, and which can wait for Stage 2 or 3?
2. Is any requirement above wrong, out of date, or not listed?
3. For C1 to C4, what would you pick, and what does the owner lose with it?
