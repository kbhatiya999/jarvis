# Jarvis screen requirements

What the screens must do, and why. Change this page in the same commit as any screen or mockup change; git history is the record of how
the requirements moved. Behaviour rules stay in `docs/BEHAVIOR_SPEC.md`, the build plan in `docs/handover/86-coach-rebuild.md`.
Mockups: `docs/ui-design/mockups/`. The word "owner" means the single user of the app.

## 1. Purpose and priorities

The phone is a GTD coach: it shows what is fixed, what can be done now and what is going wrong, and it leads. PARA filing belongs to the
graph and the Gemini app, not to screen chores.

Three priorities, in every screen: **interactive**, **immersive** (it feels alive and natural), **spacious and modern**. A screen that
looks like the old one restyled is a fail.

## 1a. Layers: the owner always sees which one they are in

Someone who knows GTD and PARA must be able to tell, on any screen or sheet, which system they are touching. Each block carries a small
uppercase label. Nothing from one layer is mixed into another.

| Layer | Question | Holds | Where |
|---|---|---|---|
| `GTD · HARD LANDSCAPE` | When | Appointments, hard deadlines of a day, free gaps | Calendar |
| `GTD · WEEKLY REVIEW` | Keep it true | The review when due | Calendar |
| `GTD · IN-TRAY` | Not yet clarified | Raw captures | Inbox chip, queue sheet, capture |
| `GTD · NEXT ACTIONS` (also `WAITING FOR`, `SOMEDAY`, `CHECKLISTS`) | What now | Concrete next physical actions by context | Lists |
| `PARA · PROJECTS` | Toward what | At most 8 active projects, each with its area; one with no next action is marked **Stalled** | Lists |
| `PARA · AREAS` | Why | Areas of focus and the standard each keeps | Areas |
| `PARA · RESOURCES & ARCHIVE` | Reference | Reference notes, finished and dropped things | Lists More, Areas |
| Jarvis (no label) | Coaching over all of them | Strip, voice, persona | Every screen |

- **Sheets carry the same label** as the thing they were opened from.
- **Verbs fit the layer.** GTD: Start, Do now, New date, Not this, Waiting. PARA is maintenance (mark reviewed, park, archive, file): the
  phone does not rewrite PARA structure itself; such a change is queued for Gemini.
- **The strip says why** an item surfaces: its layer and context, for example "Next action · calls" or "Hard deadline today".
- Checklists are reusable lists, not habits or routines. A project is filed under PARA; only its next action appears under GTD.

## 2. Frame

- **Tabs:** Calendar (home), Lists, Areas. No Now screen. Chat is a sheet opened from the strip, not a tab.
- **Top bar:** title, `N queued` pill (only when something waits; opens the queue sheet), Search, Stealth, Settings. Nothing else.
- **Visible breakage:** when the owner can fix something (sign-in, sync, permission), one slim line says what and offers the fix. It is
  never hidden behind a dot. The words must match the real cause: "sign in" only when sign-in is the problem.
- **Bottom:** the Jarvis strip, then the three tabs.
- **Sheets** slide up for: Chat, quick capture, queue, item actions, "Not this", day anchors, area detail, confirmations.
- **Folded (outer screen):** one column. The big header shrinks to one line on scroll.
- **Unfolded (inner screen):** Calendar left, Lists right, Areas one tap away. No single column stretched across. No giant decorative
  header there.

## 3. Jarvis strip

The one place Jarvis talks on screen. On every screen.

- **Two rows.** Row 1: the action or nudge, at most 2 lines of text; tapping it opens Chat. Row 2, on one line: **Start**, **Not this**,
  mic, **+**.
- The strip may collapse; **the mic never disappears**, including over sheets and during Peek.
- While listening or speaking, the strip shows it.
- Later (stage 2): replan warning ("this no longer fits"), the morning line on the first open of the day, and on the third "Not this"
  for an item: "smaller, blocked or drop?".

## 4. Calendar

The hard landscape: only what has a real time or is due that day.

- **Top:** week strip, with a way to reach future weeks and months. A big "next fixed thing" header.
- **Path:** today in time order.
  - Appointments at their time, with **Leave at** only when a lead time was set, and a repeat label when they repeat.
  - Plain "Free until / Free for" gaps between them.
  - Hard deadlines due that day and tasks dated that day, **without a clock time** unless the owner gave one.
- **No time slots for flexible work.** An undated or flexible action never appears at a clock time; it lives in Lists. Putting "call the
  bank" at 18:00 would invent a commitment, and it turns red when missed.
- **Appointments are not ticked off.** They happen; they are moved or cancelled. Only actions and deadlines have a check circle.
- **Add, move, cancel** an appointment by hand.
- **Overdue:** action buttons (**Do now**, **New date**, **Drop**) on **one** item only; the rest are one row, "N more overdue".
- **Do now** sets focus. It never changes the deadline; the item stays missed until done, dropped or given a new date.
- **Weekly review card** when due, with up to 3 conclusions, each with its evidence, accepted or rejected one by one.
- **"What changed" card** after a Gemini hand-over: silent, masked in Stealth.

## 5. Lists

- Chips: Inbox (with count), **Next** (default), Projects, Waiting, Someday, Checklists.
- Next is grouped by context: **desk, home, calls, anywhere**.
- Checklists appear only under their chip; tick lines, "Uncheck all". Checklists are not habits or routines.
- **Not this** on any next action: make it smaller, swap, blocked, move.
- At most **8** active projects.
- **More** block: Journal, Weekly review, Reference notes (Resources), hand over to Gemini. Gemini hand-off happens only there.

## 6. Areas

- One card per area with a colour and a one-line reason: **red** a missed hard deadline not renegotiated; **amber** a project with no
  next action, or nothing changed for 14 days unless the area is "quiet is fine"; **green** otherwise.
- Opening an area shows its projects and next actions. Resources and Archive below. **No goals** for now.

## 7. Persona and the world

- Each persona has a **world** (backdrop, light, particles, palette). The layout is the same for all, so switching never moves a control.
  Default: night sky and aurora. MJ: midnight stage, spotlight, gold.
- The persona layer is **always on screen**, under the work, darkened behind text and the strip. It steps forward on app open, on finishing
  something, and on Peek (**tap the figure or stage**; Peek also holds **Sources**).
- The coach is always **Jarvis**, never "MJ coach". The persona motivates; Jarvis gives the action.
- **Sources:** every picture, clip, sound or quote of a real person has a link and exact citation the fan can open from the screen.
  Coach-written lines are labelled "Jarvis coach line, not a quote". Never song lyrics.
- Packs: bundled pack at most 5 MB, imported packs up to 300 MB.

## 8. Alive

It reacts to real moments; moving scenery alone is not enough.

- First: **Jarvis talking** (strip and stage respond) and **finishing something** (the path lights, a short celebration).
- Later: the light shifts as a deadline nears; after a miss or a stall, a 2 to 4 second persona beat with no shame, then Jarvis offers a
  choice (shrink, move, log the blocker).
- **System "remove animations" on:** all motion stops.
- **Battery Saver on** (animations not removed): reactions to real moments stay (the path lighting on completion, the pulse while
  speaking, Peek); the continuous background loops are slowed right down.
- **Stealth:** no persona, no motion.

## 9. Stealth

Titles read **"Task"**; details hidden; persona pictures and sounds hidden; notifications generic. It is **not a blur**: the screen stays
usable. Capture still works. Voice talks the owner starts play normally.

## 10. Safety of actions

- **Drop** and anything destructive or outward asks first.
- Reversible changes show **Undo**.
- Nothing picks a date for the owner: a button that sets a date says which date.
- **Moving a date** works three ways on the same screen: a quick button, words typed or spoken beside it ("Friday 3pm"), or telling Jarvis
  through the strip mic. Words are never applied until the owner sees the date.
- Jarvis asks before speaking when **it** starts: vibration and on-screen text, **Yes / No**, no private words. No answer means a silent
  notification. No voice in sleep, quiet hours, Do Not Disturb, or during an appointment from the Jarvis calendar.

## 11. Look

- Groups sit in blocks. Short words. **No full-width action buttons**; buttons are sized to their text.
- **Colour means purpose, in every persona:** green = go / start / do now; blue = move; red = drop; neutral = the rest. Amber and red are
  status. A persona's colour (MJ gold) is for light, frames and accents, never for a button's purpose.
- Body and meta text **at least 13 sp**, on a dark scrim over any moving backdrop. Touch targets at least 44 dp.
- States to design, not just the happy one: empty day, offline, signed out, very many overdue.

## 12. Open

Nothing.

## 13. When each part is built

- **Shell pass:** sections 2 to 7, the first two moments of section 8, sections 9 to 11, and the ask and "what changed" cards.
- **Later (Plan 86 stages 2 and 3):** replan warning, morning line, third "Not this", Jarvis pointing at items and offering up to 3
  choices, the miss/stall persona beat, deadline light shift.

## Replaced rules

- "MJ only on app open and peek" (Plan 86, 2026-12-14) → always on, dimmed (2026-12-14).
- "Screens are view-only; Gemini decides" (2026-12-05) → Calendar and Lists change things directly (Plan 86).
- "Keep the background moving in Battery Saver" (86/1.10) → still in Battery Saver → slowed, with event reactions kept (2026-12-14).

---

**Footer (owner, 2026-12-14): the UX will change again. That is expected, not a risk.** Ship a complete, working product first; do not
spend time polishing pixels.
