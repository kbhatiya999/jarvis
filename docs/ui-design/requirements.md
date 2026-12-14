# Jarvis screen requirements

What the screens must do, and why. Change this page in the same commit as any screen or mockup change; git history is the record of how
the requirements moved. Behaviour rules stay in `docs/BEHAVIOR_SPEC.md`, the build plan in `docs/handover/86-coach-rebuild.md`.
Mockups: `docs/ui-design/mockups/` (v2: `2026-12-14-v2/`). The word "owner" means the single user of the app.

Version 2 (2026-12-14): the owner locked the v2 layout and the seven decisions in section 14, after review by a PARA expert and a GTD expert.

## 1. Purpose and priorities

The phone is a GTD coach: it shows what is fixed, what can be done now and what is going wrong, and it leads. The phone clarifies into the
GTD lists itself; **PARA structure is decided by Gemini**, which sees the whole graph (section 14, decision 1).

Three priorities, in every screen: **interactive**, **immersive** (it feels alive and natural), **spacious and modern**. The persona and
the feeling that the app is alive are always required.

**One focus (owner, 2026-12-14):** the home shows **one thing and the mic** on an open screen. No tabs, no bar, no cards. Everything else
is hidden behind a gesture (section 2). Nothing may be added to the home that competes with that one thing.

**Extendable:** a new view is one more place in the map or one more item to swipe to, never a new block on the home.

**Zero widgets (owner, 2026-12-14, 88/2.x):** no cards, borders, dividers, boxed chips or boxed buttons anywhere. Words float on the dimmed
stage, grouped by space. Only the main action of a screen is a pill; other actions are words in their purpose colour. Choices are words
that glow when picked (gold underline) and sit in mist when not. Text fields are a gold underline. Shapes carry meaning: ○ something to
do, ◆ a fixed appointment (never ticked), ▢ a PARA container. Status is coloured text (amber stalled, red overdue), never a badge.

## 1a. Layers: the owner always sees which one they are in

Someone who knows GTD and PARA must be able to tell, on any screen or sheet, which system they are touching. Each block carries a small
uppercase label. Nothing from one layer is mixed into another.

| Layer label | Question | Holds | Where |
|---|---|---|---|
| `GTD · HARD LANDSCAPE` | When | Appointments, day-specific actions, day-specific information, free gaps, ticklers arriving | Calendar |
| `GTD · IN-TRAY` | Not yet clarified | Raw captures, ticklers that came due | In-Tray (full screen) |
| `GTD · NEXT ACTIONS`, `GTD · WAITING FOR`, `GTD · CHECKLISTS` | What now | Current commitments only | Engage |
| `PARA · PROJECTS`, `· AREAS`, `· RESOURCES`, `· ARCHIVE` | Where it lives | Support material: notes and links | PARA |
| `GTD · HORIZONS` (H5 to H1), `GTD · SOMEDAY`, `GTD · WEEKLY REVIEW` | Why, and keeping it true | Purpose, vision, goals, areas review, projects index, incubation | Horizons, Weekly Review |
| Jarvis (no label) | Coaching over all of them | Strip, voice, persona | Every screen |

- **Sheets carry the same label** as the thing they were opened from.
- **Verbs fit the layer.** GTD: Start, Do now, New date, Not this, Waiting, Defer. PARA: Move to P / A / R / A, Complete and extract;
  these are queued for Gemini and shown at once on the phone as pending.
- **The strip says why** an item surfaces: its layer and context, for example "Next action · calls" or "Hard deadline today".
- Checklists are reusable lists, not habits or routines.

## 2. Frame

**The home: one focus.** A small layer label, one large line, one short line under it, the mic. The persona fills the screen behind.

| Gesture | What happens |
|---|---|
| Swipe left or right | Change place: Calendar, Engage, PARA, Horizons |
| Swipe up or down | The next or previous thing in that place |
| Tap | Its actions: **Start**, **Done**, **Not this** (next actions), **Open**, **All of (place)** |
| Press and hold | The map: In-Tray with its count, the four places, Chat, Add, Search, Stealth, Settings, Peek |
| Two-finger tap | Stealth on or off |

- **Hints:** the first six opens show one line naming the gestures.
- **In-Tray:** a dot on the mic when something waits; the count is in the map.
- **Without gestures:** the screen reader offers Next, Previous, Next place, Actions and Map as actions.
- **Full lists and pages** (Calendar, Engage, PARA, Horizons, In-Tray, Weekly Review, an item) open from the home with only a name, **Close**
  and the mic. Back returns to the home.
- **Unfolded:** the same single focus, centred. There are no two-pane layouts.
- **Visible breakage:** when the owner can fix something (sign-in, sync, permission), one slim line says what and offers the fix, for
  example "Sync paused · Fix". The words must match the real cause: "sign in" only when sign-in is the problem.
- **Search** covers everything, all four PARA pillars included; Archive hits come last, marked "Archived", restorable in one tap.

## 3. Jarvis strip

- **On the home there is no strip:** the focus and the mic are Jarvis. A replan warning ("this no longer fits") takes the first Calendar
  place; on the third "Not this" for an item Jarvis asks "smaller, blocked or drop?".
- **On full lists and pages** the strip is only the mic and **+**, and a line that opens Chat.
- **The mic never disappears**, including over sheets, the full-screen workspaces and Peek.
- While listening or speaking, the screen shows it.

## 4. Calendar (GTD · Hard landscape)

- **Pages:** Day, **Needs you** (only when something does: missed deadlines, the weekly review, what Gemini changed), Week, Month.
  The Day page shows how many need you and jumps there. Ticklers show on the days they arrive. Day-specific information is its own kind of entry, never an
  appointment or an action: no tick, never overdue. Month is a grid with dots; tapping a day opens it. Week is seven rows, one compact line per item.
- **Day page, top to bottom:**
  - A thin strip of **day-specific information** (a flight code, a venue, a holiday) and **ticklers** arriving that day.
  - The next fixed thing, large, shrinking on scroll.
  - The path: appointments as diamonds at their time, with **Leave at** only when a lead time was set and a repeat label when they
    repeat; plain "Free until / Free for" gaps between them.
  - **Due this day:** day-specific actions and hard deadlines, with a tick, **without a clock time** unless the owner gave one.
- **No time slots for flexible work.** An undated action never appears at a clock time; it lives in Engage.
- **Appointments are not ticked off.** They are moved or cancelled. **Add, move, cancel** by hand or by voice.
- **Overdue (on Needs you):** action buttons (**Do now**, **Next action**, **New date**, **Drop**) on **one** item only. **Next action** takes the date off and
  moves it to Engage: most "overdue" items were never real deadlines; the rest are one row, "N more overdue".
- **Do now** sets focus. It never changes the deadline.
- **Weekly review banner** when due; it opens the Weekly Review.
- **"What changed" card** after a Gemini hand-over: silent, masked in Stealth.

## 5. Engage (GTD · Execution)

Current commitments only. **Someday never appears here.**

- **Pages:** Next, Waiting, Checklists.
- **Next:** a scrolling row of the owner's own contexts (any number), and one **Filter** button that opens a sheet for time, energy,
  priority (time: 5, 15, 30 min, 1 h+) and project. Filters only narrow what has the field set; an action with no value still shows. Each
  row carries a small project tag; tapping it filters to that project.
- **Rows stay calm:** a tick to complete, a tap to open. **Not this** is only on the Jarvis strip, never on each row.
- **Waiting:** who, since when, and **Follow up**.
- **Checklists:** tick lines and **Reset** (uncheck all).

## 6. PARA (Information vault)

- **Pages:** Projects, Areas, Resources, Archive. Each is a flat list of folders; a folder opens its notes and links. **Two levels, never
  deeper:** a folder has no folders inside and offers no way to make one.
- **Support material is notes and links only.** Files live elsewhere (for example a Drive link).
- **Projects:** only folders that hold material. A short GTD project has no empty folder; one appears when the owner adds a note or link
  (from Horizons or Engage). Moving a project to Archive always goes through **Complete and extract**: archive the folder and optionally promote notes to
  Resources or Areas.
- **Areas:** the standard and its notes. **No health counts, checklists or stalled counts here** (those are in Horizons).
- **Resources:** any number of topics.
- **Archive:** paused and finished folders, hidden from daily browsing, restorable.
- **Every folder and note has Move to P / A / R / A.** The move is queued for Gemini and shown on the phone at once as pending. The
  current pillar is shown as current and cannot be picked, so no move does nothing.
- **Complete and extract** routes each chosen note or link on its own (one to an Area, another to a Resource) in the same hand-over that
  moves the rest of the folder to Archive.

## 7. Horizons (GTD · Altitude and review)

**Pages**, one per swipe: Review, Purpose, Areas, Projects, Someday.

- **Weekly Review** card: due date and **Start**; opens the Weekly Review.
- **H5 Purpose, H4 Vision, H3 Goals:** folded by default, simple editable text. Links upward are optional, never required.
- **H2 Areas review:** each area's standard, stalled project count, last reviewed date.
- **H1 Projects index:** any number of active projects. Tapping one opens its PARA folder (unfolded: in the left pane), or for a project with
  no folder offers **Add note** / **Add link**, which creates it. **Stalled** = no next action, no waiting-for and no coming calendar entry, worked out live from those lists; its reason
  reads "No next action, waiting, or date". An
  optional **Focus** star; Jarvis coaches toward at most 8 focused projects, nothing blocks a ninth.
- **Someday:** uncommitted ideas, title and thought only. A paused project with material goes to PARA Archive instead (it may be linked
  here for the review).

## 8. In-Tray (GTD · Capture and clarify), full screen

- One item at a time, large, over the dimmed stage, with "3 of 12".
- **Actionable?** A one-tap switch flips between the Yes and No routes at any time. No: Someday, Trash, **Defer to date** (a tickler: gone until that morning, then back in the
  In-Tray), or reference filed in one tap to **Project support**, **Area**, **Resource** or **Archive** (queued for Gemini). Yes: **Do now** (two-minute rule), Next action (with context), Calendar (date or time), Waiting (who), or Project.
- **Project:** asks for the desired outcome and is not cleared until at least one next action, waiting-for or calendar date exists. A
  project is never created stalled.
- A second switch shows what is waiting to sync with Gemini.
- **Context under the card (owner, 2026-12-14, issue 001):** the owner must never face an item without knowing what it is. Under the card
  a folded **ATTACHED · N** block opens on tap and lists, in plain words, the items the capture names (a code such as TASK-32 shows as
  that item's title) and what is connected to them: where it lives, what it serves, what it needs first, what is in its way, what is part
  of it. Each row says its kind, how it is connected and its status; no ids. The **AI summary** button writes at most 3 sentences from
  those facts only, says what is unknown, and tells the owner to check it. In Stealth titles are masked and the AI button is hidden.
  **It is navigable, not a block:** tap any row to open that item (its own facts and its own connections), tap again to go deeper, with no depth
  limit; **Back** and a breadcrumb climb out. The AI button summarises whatever is open. Later, similar items found by embeddings join
  the same lists marked "looks similar".
- Reaching zero is a finishing moment (section 11).

## 9. Weekly Review, full screen

- A three-step bar: **Get Clear**, **Get Current**, **Get Creative**, with sub-steps inside each that show live lists to act on, so the
  owner never hops between tabs.
- **Get Clear** opens with a mind sweep: "What else is on your mind?" with a capture box, then the In-Tray. While the In-Tray is not at 0
  the step says so and its button reads **Continue anyway**.
- **Get Current:** calendar (past 2 weeks, next 4 weeks), Waiting, projects, next actions.
- **Get Creative:** Someday and Horizons.
- Up to 3 conclusions with their evidence, accepted or rejected one by one. It can stop and resume; finishing is a finishing moment.

## 10. Persona and the world

- Each persona has a **world** (backdrop, light, particles, palette). The layout is the same for all, so switching never moves a control.
  Default: night sky and aurora. MJ: midnight stage, spotlight, gold.
- The persona layer is **always on screen**, under the work, darkened behind text and the strip. It steps forward on app open, on finishing
  something, and on Peek (**tap the figure or stage**; Peek also holds **Sources**).
- The coach is always **Jarvis**, never "MJ coach". The persona motivates; Jarvis gives the action.
- **Sources:** every picture, clip, sound or quote of a real person has a link and exact citation the fan can open from the screen.
  Coach-written lines are labelled "Jarvis coach line, not a quote". Never song lyrics.
- Packs: bundled pack at most 5 MB, imported packs up to 300 MB.

### 10a. Full-screen persona media (owner, 2026-12-14; not built yet, the code must leave room for it)

- **Every persona, Default Jarvis included, can fill the whole screen** behind the work with its own moving media: video, animated GIF
  or WebP, with **its own sound**. Default Jarvis uses material made for Jarvis; a fan persona uses its pack.
- It is a fan's immersive experience, not decoration: scenes change with the moment (app open, finishing, In-Tray zero, review done,
  talking, a miss), and the owner can let a scene play out with sound.
- **Sound rules:** off whenever Jarvis or the owner is speaking, during a call, in Do Not Disturb, quiet hours, Stealth or an
  appointment; a mute control on screen. Never song lyrics as text; every clip carries its source (section 10).
- **Room left in the code:** the persona layer is full-bleed (no fixed padding), a pack names a backdrop clip per moment and an optional
  audio track, and the one player decides sound by the rules above. Until it is built, the drawn world and the current picture stay.

## 11. Alive

It reacts to real moments; moving scenery alone is not enough.

- **Jarvis talking** (strip and stage respond) and **finishing something** (a tick lights the path; In-Tray zero and a finished review
  get a celebration).
- The light shifts as a deadline nears; after a miss or a stall, a 2 to 4 second persona beat with no shame, then Jarvis offers a choice.
- **System "remove animations" on:** all motion stops.
- **Battery Saver on** (animations not removed): reactions to real moments stay; the continuous background loops are slowed right down.
- **Stealth:** no persona, no motion.

## 12. Stealth

Titles read **"Task"**; details hidden; persona pictures and sounds hidden; notifications generic. It is **not a blur**: the screen stays
usable. Capture still works. Voice talks the owner starts play normally.

## 13. Safety and look

- **Drop** and anything destructive or outward asks first. Reversible changes show **Undo**.
- Nothing picks a date for the owner: a button that sets a date says which date. **Moving a date** works by quick button, typed or spoken
  words beside it, or telling Jarvis; words are never applied until the owner sees the date.
- Jarvis asks before speaking when **it** starts: vibration and on-screen text, **Yes / No**, no private words. No voice in sleep, quiet
  hours, Do Not Disturb, or during an appointment.
- Groups sit in blocks. Short words. **No full-width action buttons**; buttons are sized to their text.
- **Colour means purpose, in every persona:** green = go / start / do now; blue = move; red = drop; neutral = the rest. Amber and red are
  status. MJ gold is for light, frames and accents only.
- Body and meta text **at least 13 sp**, on a dark scrim over any moving backdrop. Touch targets at least 44 dp.
- States to design: empty day, empty In-Tray, offline, signed out, very many overdue.

## 14. The v2 decisions (owner, 2026-12-14)

1. **The phone clarifies GTD; Gemini owns PARA structure.** In-Tray routes to the GTD lists are written by the phone. PARA moves and
   Complete and extract are queued for Gemini and shown as pending at once.
2. **H3 to H5 come back**, light: folded, editable text, optional upward links. Needs graph data and a Gemini skill update.
3. **No project cap.** At most 8 is a coaching guideline through the Focus star.
4. **Notes and links only**; no file storage in the database.
5. **New optional fields:** tickler (defer until a date), day-specific information, and time, energy and priority on actions. None is
   ever required at capture.
6. **The v2 layout** (passed 100% by the PARA and GTD experts with the fixes above, 2026-12-14) replaces Lists and Areas: four tabs, two full-screen workspaces, the unfolded Do / Plan switch.
7. Repository baseline at the decision: `21e5f35`.

- A **tickler** keeps its trigger date; until that morning the item is in no list (not Engage, not In-Tray), then it re-enters the
  In-Tray to be clarified again.

## 15. Open

- The graph changes for decisions 2 and 5 (names, where they live) are set in the build plan and `docs/SCHEMA.md`.

## Replaced rules

- "MJ only on app open and peek" (Plan 86, 2026-12-14) → always on, dimmed (2026-12-14).
- "Screens are view-only; Gemini decides" (2026-12-05) → the phone writes GTD directly; PARA structure stays Gemini's (v2).
- "Keep the background moving in Battery Saver" (86/1.10) → slowed, with event reactions kept (2026-12-14).
- Tabs Calendar, Lists, Areas (Plan 86) → Calendar, Engage, PARA, Horizons with In-Tray and Weekly Review full screen (v2).
- "At most 8 active projects" (2026-12-05 PARA conversation) → no cap; 8 is a Focus guideline (v2).
- "No goals for now" (2026-12-13) → H3 to H5 as light text bands (v2).
- Unfolded "Calendar left, Lists right" → Do / Plan switch (v2).
- One scrolling list per screen with switches → swipe-up pages, one thing per screen (owner, 2026-12-14).
- Four tabs, a top bar, the unfolded Do / Plan switch and swipe-up pages on the home (v2, 87/5.1) → one focus, no tabs, a hidden map (owner,
  2026-12-14, 88/1.1). Section headings below still say what each place and its full list hold.
- "Not this" on every next action (Plan 86) → only on the Jarvis strip (v2 expert review).

---

**Footer (owner, 2026-12-14): the UX will change again. That is expected, not a risk.** Ship a complete, working product first; do not
spend time polishing pixels.

**Merged 2026-12-14:** cloud branch `main-hlxhm2` (`87/6.1`, the In-Tray "Attached" block and AI summary) is merged into `main`.
Issue [001](../issues/001-clarify-shows-bare-item-codes.md) is partly fixed; its items 3 to 5 are still open.
