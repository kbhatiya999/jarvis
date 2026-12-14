# 87 v2 screens: four tabs, In-Tray and Weekly Review (2026-12-14, approved by the owner after a PARA and a GTD expert passed the design)

The screens in `docs/ui-design/requirements.md` (v2) with the mockups in `docs/ui-design/mockups/2026-12-14-v2/`. It replaces the Lists and
Areas tabs of [86-coach-rebuild.md](86-coach-rebuild.md). **The UX will be revised again; ship working behaviour first.**

## Data contract (decided for this plan)

Everything new is optional; nothing is required at capture. No new label: the graph keeps its labels and uses `:Note` kinds.

| What | Where in the graph |
|---|---|
| Tickler | `tickler_date` (`YYYY-MM-DD`) on a Task or a capture. Hidden from every list until that local morning, then back in the In-Tray. |
| Day-specific information | `:Note {kind: 'day_info', on_date: 'YYYY-MM-DD'}`. Never an appointment or action: no tick, never overdue. |
| Time, energy, priority | On a Task: `minutes` (int), `energy` (`low` or `high`); priority is the existing `criticality`. |
| H5 Purpose, H4 Vision, H3 Goals | `:Note {kind: 'horizon', level: 5, 4 or 3}`, text only; optional `ADVANCES` links upward. |
| Focus star | `focus: true` on a Project. |
| Support material | Notes `IN` a Project, Area or Resource; a link is a Note with `url`. No files. |
| PARA moves, Complete and extract | Phone changes queued for Gemini; extract names each note's own destination. |

## Rules for every step

- Compile Android and the iOS shared targets; run the existing guard and unit tests. `ios/` is not touched.
- The phone writes GTD (clarify routes, ticklers, focus). PARA structure is queued for Gemini and shown as pending.
- The phone is installed to only when the owner asks or the plan's last step is reached. Every write to the live graph by hand is shown
  first and waits for a go.
- Screen work is split into lanes (agy writes, the builder reviews every diff and runs the checks).

# Stage 0: data

## 87/0.1 Read the new fields

The phone copy reads `tickler_date`, `minutes`, `energy`, `focus`, notes and links per folder, day information and horizon notes.

Built: the catalogue query and `CatalogueEntry` carry `note_kind`, `on_date`, `level`, `url`, `tickler_date`, `minutes`, `energy` and `focus` (saved copy too). `LivingV2.kt` is the v2 screen contract (`V2Reads`, `V2Actions`) with a stand-in and the phone reads (`V2Phone`): Engage rows enriched from the catalogue and hidden while a tickler waits, just-in-time project folders, live Stalled (no next action, no waiting-for, no coming appointment), areas review, horizon notes, In-Tray with ticklers that came due, day information.

## 87/0.2 Write GTD from the phone

Phone changes for: clarify a capture into a next action, calendar entry, waiting-for, project (with outcome and first action), someday or
trash; set or clear a tickler; set focus; unschedule an overdue item into Engage.

Built in `V2Ops.kt` (shared): one statement per write, run at once or queued offline, each leaving an applied :PhoneChange (source `v2`). An unfiled note becomes the task in place; spoken words get a new note FROM them and `sorted_at`; a project is made with its outcome and first task together; trash goes IN Archive with status `discarded`; ticklers, focus and unschedule (date off, horizon `week`) are one property write. Not tried against the live graph yet.

## 87/0.3 Queue PARA for Gemini

Move to Projects, Areas, Resources or Archive (the current pillar cannot be picked) and Complete and extract with a destination per note.

Built: `para_move` and `complete_extract` are reorganise phone changes (values `to`, `keep` = `noteId>folderId;...`); a folder shows "Moving to … · waiting for Gemini" while one waits. Reference from the In-Tray gets `file_to` and leaves the In-Tray until Gemini files it.

## 87/0.4 Schema page and Gemini skill

`docs/SCHEMA.md` names every field above; the skill learns the new change kinds and fields. The owner pastes the new skill.

Built: `docs/SCHEMA.md` lists the fields; skill 26 adds the Gemini-only part `graph.v2` (fields, what the phone writes itself so it is not filed twice, `file_to`, `para_move`, `complete_extract`). The working-set inbox leaves out horizon and day-information notes, reference waiting for Gemini and anything with a tickler in the future. **The owner pastes skill 26**; until then Gemini does not know the new change kinds.

# Stage 1: frame

## 87/1.1 Four tabs and the top bar

Calendar, Engage, PARA, Horizons; In-Tray (N) in the top bar; Search covers all four pillars with Archive last.

Built: `Workspace` is Calendar, Engage, PARA, Horizons; routes `engage`, `para`, `horizons`, `intray` (old `lists` and `areas` names still open them). The top bar shows In-Tray (N) when the inbox is not empty; the sync queue moved inside the In-Tray. Engage and PARA still show the Lists and Areas screens until 87/2.2 and 87/2.3.

## 87/1.2 Strip modes

Start and Not this only on Calendar and Engage; In-Tray, Weekly Review, Horizons and unfolded Plan show only the mic and capture.

Built: `JarvisStrip(captureOnly)` hides Start, Not this and the next-action line in the In-Tray, the Weekly Review, Horizons and unfolded Plan.

## 87/1.3 Unfolded Do and Plan

Do: Calendar left, Engage right. Plan: PARA left, Horizons right. No "Today" title.

Built: a Do / Plan switch replaces the title when unfolded; Do pairs Calendar and Engage, Plan pairs PARA and Horizons; an open page takes the right pane. The persona layer is now full-bleed (room for 87/4.1F).

# Stage 2: the four tabs

## 87/2.1 Calendar

Day, Week and Month; day information and ticklers at the top of a day; overdue gains Next action (unschedule).

Built in `CalendarPane.kt`: Day, Week and Month switches (Week and Month tap through to a day; ticklers and day information show on their days), a strip of day information and ticklers at the top of a day, and **Next action** on the overdue item, which takes the date off (`V2Actions.unschedule`).

## 87/2.2 Engage

Next, Waiting, Checklists; the owner's contexts; Filter for time, energy, priority and project; calm rows.

Built in `EngagePane.kt`: Next, Waiting, Checklists; a scrolling row of contexts with Filter pinned beside it; the Filter sheet (time 5, 15, 30 min, 1 h+; energy; high priority; project) keeps actions that have no value; a project tag filters to that project; rows have a tick and open the item, with no Not this. Lists stays in the code (`ExplorePane.kt`) for its checklist card and Not this sheet.

## 87/2.3 PARA

Four pillars of flat folders; a folder holds notes and links; Move and Complete and extract.

Built in `ParaPane.kt`: the four pillars, a search row that opens Search, folder sheets with notes and links and Add note / Add link (no folders inside folders), a Move sheet where the current pillar shows "here" and cannot be picked, and Complete and extract with a destination per note. The writes go through `V2Actions` (stand-in until 87/0.2 and 87/0.3).

## 87/2.4 Horizons

Review card, H5 to H3 folded, H2 areas review, H1 projects with Focus and live Stalled, Someday.

Built in `HorizonsPane.kt`: review card, H5 to H3 folded and editable, H2 areas review (standard, stalled count, last reviewed), H1 projects with the Focus star ("N OF 8 FOCUSED"), live Stalled and its reason, Someday, and Journal. A project with no folder offers a first note or link.

# Stage 3: full-screen workspaces

## 87/3.1 In-Tray

One item at a time; the Yes and No routes with a switch between them; a project is never left stalled; Waiting to sync.

Built in `HorizonsPane.kt` (`InTrayPane`): one item at a time with "N of M"; Yes and No routes with a switch both ways; Next action asks the context, Calendar and Defer to date take typed or spoken dates, Waiting asks who, Project asks the outcome and a first action and will not save without both, Trash asks first; reference goes to a pillar in one tap. Zero plays the celebration. The sync queue is behind "Waiting to sync".

## 87/3.2 Weekly Review

Get Clear (mind sweep, In-Tray to zero or continue anyway), Get Current, Get Creative; stop and resume.

Built (`WeeklyReviewPane`): the mind sweep (one line per thing, each to the In-Tray) and the In-Tray at zero, or Continue anyway, come first; then the existing review page with its stages and conclusions.

## 87/5.1 Swipe-up pages on the four tabs (owner, 2026-12-14)

Each tab is a vertical pager: one thing per screen, swipe up for the next. Built in `SwipePages.kt` (names row, next-page line, `PageScroll`). Calendar: Day, Needs you (missed deadlines, weekly review, Gemini changes; only when non-empty), Week, Month. Engage and PARA: one page per list and pillar. Horizons: Review, Purpose, Areas, Projects, Someday. When Jarvis points at an item, the tab turns to its page. The mockups still show the earlier single-list screens.

## 87/5.2 The v2 writes reach the graph (review, 2026-12-14)

As built in 87/0.2 the inbox wall refused every v2 write and the queue never sent them. Now the statements live in `V2Statements.kt`, are on
`TieredWall`'s allow-list, are queued as `tier-a` and return their change id. Also: a new project is no longer `:Note`; clarified nodes get
`clarified_at` and leave the inbox; reference also queues `file_reference` for Gemini; ticklers that came due on any earlier day return;
trash drops the old `IN` edge. The three most complex statements were planned with `EXPLAIN` on the graph; none has been run.

## 87/6.1 In-Tray shows what the item is attached to (issue 001, owner 2026-12-14)

Item codes in a capture resolve to titles; a folded "ATTACHED · N" block lists the connected items; an AI button summarises the capture from that context.

Built: `TrayContext.kt` (pure: `codes`, `build`, `prompt`; reads only the offline catalogue: home, serves, needs, advances, in the way, parts, waits on it), `TrayContextOps.kt` (`Memory.trayContext`, `Memory.summariseTray` through `FreeLlm.chat`, light duty, never throws), `V2Reads.trayContext` / `summariseTray`, and `TrayContextBlock` in `HorizonsPane.kt` under the In-Tray card. The block is navigable: rows open that item (`TrayContext.detail`: facts plus its own connections), to any depth, with Back and a breadcrumb; the AI button summarises the open item (`Memory.summariseItem`). Stealth masks titles and facts and hides the AI button. Tests: `TrayContextTest`, `TrayContextGuardTest`. Not yet done: the "item's own actions" offer for a capture about an existing item, the source of a capture (voice or typed), and embedding matches (same list, why = "looks similar"). Written in a cloud session without an Android SDK; after the merge two compile errors were fixed, and it now builds and passes the tests. Not tried on the phone.

# Later

## 4.1F Full-screen persona media with sound, cited as 87/4.1F

> FUTURE DRAFT

Every persona, Default Jarvis included, fills the screen with its own video or animated picture and sound, per moment, with the sound
rules of the requirements page (section 10a). Not built until the owner says so; stage 1 keeps the persona layer full-bleed so it fits.
