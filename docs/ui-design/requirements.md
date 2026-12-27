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

**Pages inside a tab (owner, 2026-12-14; 89/1.4, 90/1.1–1.3):** a tab holds a few pages (Day, Week, Month; Next, Waiting, Checklists;
the four pillars). No tab row: the page's name is the title, and tapping it ("Day ▾") lists the others. A small pill in the corner
(D W M) switches too and fades while the page scrolls. A sideways swipe still works. On Calendar, pinch steps through the zoom levels:
fingers together go Day → Week → Month, apart go back. Horizons is one list.

**One thumb (owner, 2026-12-14; plan 92):** everything you touch lives in the bottom third, and the top of the screen is for reading.
One orb sits low on the right, under a right thumb, above Android's gesture bar: **tap** talk, **double-tap** search all four PARA pillars
(Archive too), **hold** capture, **slide up** the arc, **slide down** back (page → screen → Today; on Calendar Week/Month → Day → today),
**slide sideways** move along (days on Calendar, lifting the thumb for weeks then months; pages elsewhere). The arc's ring 1 is the GTD
verbs plus PARA and Jarvis, with counts (In-Tray, stalled projects). **Slide, lift, tap (92/3.38):** a short slide toward a verb picks it by direction (the verbs show high), and letting go leaves its
places on screen as large rows above the orb, the one used last lowest. A place's own list (contexts, Horizons levels, recent
folders) sits on its row, to tap directly. Nothing is held or steered. The orb shows ✕: tap it, tap outside or go back to close;
slide from it again for another verb. The verbs' directions keep above
the flat band: only a nearly flat slide (within 20°) moves along, anything steeper is the arc (up) or back (down) (92/3.13). The orb
sits well above the gesture bar, where a right thumb rests slightly bent (92/3.39), and the orbit's default follows that thumb's sweep.
Holding an orb never selects text. Hold it to the **second** buzz and drag to move it (92/3.33), and Settings can put it back
(92/3.2). **A second orb (92/3.34)** on the left holds quiet and listening: a tap opens a card (quiet 1 hour / till 6 pm / till 7 am, Off /
Active / Hyper, Payment mode), and tapping outside leaves it unchanged. Quiet means no sound of Jarvis's own: no chimes, coach lines or
anything spoken unasked; reminders become notifications. **Show all / Everything (92/3.35, T127, ADR-038, 145/40.49):** opening **Everything** from the bar shows one full page ("Where to?") with six plain rows (**My day**, **To do**, **Coming up**, **Working on**, **To sort**, **Settings**) plus an **Also** section for **Add note**, **Ask**, **Hand over**, **Payment mode**, **Fan corner**, **Sources**, and **Weekly look-back**. **"My day"** is the single name used instead of mixing "Today" and "My day" (ADR-038). `ThumbOrbLayer`, `OrbPanelSwitch`, and `LivingSettingsSheet` are deleted (owner approved 2026-12-24); `RedrawBar` holds the plain **Talk** button (tap to talk, hold to add note, pulsing ring while listening).

**Settings (T131, ADR-038, 145/40.47):** five everyday rows (**Silence for a while**, **Listening and voice**, **My day**, **Look and fan extras** → `appearance`, **Your data** → `privacy`), plus **If something is wrong** (**Something is not working**, **Advanced** → `set-advanced`) and **Stop everything now**. **Your data** joins recordings, chats, export, memory, sync, and phone copy snapshot. **Appearance** holds Light (the default when nothing is chosen, 2026-12-24)/Dark/Match phone plus **Fan extras** and **Fan corner**. **Advanced** holds the full permissions list, self-check, models, keys, usage, logs, memory tools, Gemini automation, Google Home wake, and diagnostics. The four old hub pages (`set-phone`, `set-look`, `set-more`, `set-models`), `ConvertScreen` (`memory-convert`), and `CodeDialog` are deleted (owner approved 2026-12-24). Settings search still finds every setting and points at live routes only.

**Something is not working (T132, ADR-038):** shows the one real blocker first (notifications off, microphone off, or battery saving) with **Later** and **Open**, refreshes on return (`ON_RESUME`), and says **"Done."** when the person returns with it fixed. Offers four plain choices (**Reminders are not coming**, **It does not hear me**, **Gemini is not updating**, **Something else** → runs a check).

**To do (T129, ADR-038):** "What fits right now?" header with four leading chips (**All**, **5 minutes**, **At home**, **Out**; extra contexts and **Filter** remain beside them). Ticking a task from the list shows an inline **Undo** bar (`bringBack`), and long lists show 6 items with **Show more (N)** / **Show less**. **Waiting** keeps who and since when.

**Working on (T130, ADR-038):** the first page of `ParaPane` leads with active projects and their next step (`no next step yet` highlighted in amber), followed by **Also** rows for **Parts of life**, **Maybe later**, **Kept and finished**, and **Goals and bigger picture** (Horizons). All four pillar tabs and folders stay intact.

**Coming up (T128, ADR-038):** `CalendarPane`'s week view shows a plain summary line and days as stacked written lines (`Nothing set` when empty), keeping Month view, deadline warnings, big-payment notes, and all existing sheets intact.

**Gemini (T134, ADR-038):** one **Gemini** page leads with **"Gemini is ready."** or the single next action (add Google account, connect Gemini, or update Gemini), keeps **Hand over** reachable, and groups experimental automation under **Advanced**.

**Set up (T133):** `SetupGateScreen` is titled **Set up** and leads with one step at a time (`Step 1 of N`, **Open** / **Later**), keeping the remaining steps below under **After this**. **The orbit (92/3.10, 3.11):** moving along (days, pages, contexts, review steps) is done by sliding the orb
sideways (lift for weeks, then months) or along a thin arc (92/3.11), which travels with the orb even after you move it. By default it runs from edge to edge across the screen and passes just above the orb.
One finger slides along it (clockwise forward, counter-clockwise back; pull out past the line for weeks, then months). Hold one finger
on the line until it buzzes and drag to move it; two fingers on the line pinch to resize it and twist to rotate it. It stays where you
leave it, and Settings can put it back. Taps and drags across the line still reach the screen. Every step ticks. Down is always back, never "up a level"; altitude links (Project →
Area → Goal) are taps on the item. **Lists (92/2.1):** rest on a place with a list (`›`) and the list takes over above the orb; up
scrubs it: contexts under Engage › Next, H5–H1 under Reflect › Horizons, recently opened folders under each PARA pillar.
**Reflect** holds Weekly review, Projects (every active project flat: ★ focus, Stalled with optional "+ Next action" — attaches to the project, or keeps the words with its name and says not yet added if the skill cannot attach it — Add note makes the PARA
folder, filters at the bottom), Horizons, Someday, Day plan (anchors, free windows and fixed appointments; overlap warnings collapse to one tappable summary line, internal ids stay hidden, and routines have no Done buttons — those live in Engage › Checklists; 92/3.25) and Journal (92/2.3). **In-Tray** is forward only and "Do it now · under 2 min"
comes first (92/2.2). **PARA** has one compact "Search all four, Archive included" row above the four-pillar pager (not floating beside the orb; 92/3.27). **Engage:** sideways walks the contexts; a row slid right is
done, slid left gets a real place (Tickler, Someday, Waiting, Calendar), never a snooze (92/2.5). **Today** from 18:00 offers "Plan
tomorrow?", which shows tomorrow's hard landscape (92/2.6). **Weekly review** is a stepper (92/3.1): GTD's eleven
steps one at a time, each showing the real list it reviews, Back / Next and dots by the thumb, orb sideways between steps, resumes where
you left it that week. Still to build: the arc on an unfolded Fold.

**Voice opens any screen or page (90/4.1):** "show my week", "what needs me", "Thursday", "waiting for", "projects", "horizons", "in-tray".
Jarvis names the page it opened.

**Extendable:** a short header with the row of page names, one page, detail in slide-up sheets. A new view is one more page, never a new
crowded block.

**Monolith Neo-Tactile (owner, 2026-12-14, plan 89):** the concert stage stays behind everything, darkened; on top sit quiet, near-black
surfaces with a hairline border and small corners. Selection and "go" are green (filled pill with an icon for the main action, green
outline for a picked chip or option); the mic is gold. Lists are rows with a hairline divider; ○ marks something to do. Tabs at the bottom
carry an icon and a label; the active one is green with a line above it. Secondary actions are outlined buttons with an icon, sized to
their words, laid out two per row when there are many. Settings and setup use the same kit and look (`92/3.21`).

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

- **Tabs:** Calendar (home), Engage, PARA, Horizons. Chat is a sheet opened from the strip, not a tab.
- **Full-screen workspaces:** In-Tray and Weekly Review. Never a half-height sheet.
- **Top bar:** title, **In-Tray (N)** (hidden at 0; opens the In-Tray), Search, Settings. Nothing else.
- **Visible breakage:** when the owner can fix something (sign-in, sync, permission), one slim line says what and offers the fix, for
  example "Sync paused · Fix". The words must match the real cause: "sign in" only when sign-in is the problem.
- **Accessibility state indicator (`72/1.3`–`72/1.9`):** no on-screen dot (removed in `106/1.1`: nothing is drawn over other apps, so payment apps work), only a silent standing notification. **Payment mode (`107/1.1`):** a shield pill in the top bar when it shows, "Payment mode" in the arc's Jarvis sector, a quiet "Payment mode on" chip while on, and a Quick Settings tile; neutral colour, never the persona accent (`a11y-off-v1`) and capped quiet-hour-aware inexact reminders (`a11y-remind-v1`); no `living/` marker yet.
- **Bottom:** the Jarvis strip, then the four tabs.
- **Search** covers everything, all four PARA pillars included, and includes unconfirmed phone changes and single talk-log remarks (forgotten lines excluded). Results are ranked **Projects → Areas → Resources → other active items → Archive** (relevance order within each group); Archive hits are marked "Archived", and archived PARA folder hits show a quiet borderless **Move** action (opening `MoveSheet` to reactivate into Projects, Areas, or Resources; non-folder hits show no Move). Superseded remarks stay marked **"Superseded"** and searchable, but are never quoted as fact; updated remarks show both dates (`changed from <date>`). Opening a remark in `ItemSheet` shows the plain reach-limit sentence (`"A file you already saved or gave to Gemini stays there; I cannot open it from here."`), **Forget** (hides immediately), and **Erase…** (two-step tap confirmation keeping only the ID tombstone; never erased by voice or text alone). Asking `"what did I say about X?"` (English or Hinglish, typed or spoken, offline too) returns the single best matching remark with its date (facts above chatter and questions) or "Nothing found." Spoken recall also includes Archive and respects `PrivacyPolicy` (health, amounts, and private remarks without headphones are never said aloud; they go to chat instead). While Search is open, the work layer uses a darker uniform veil (`0.88` alpha) and freezes persona/world backdrop motion. Empty state invites searching tasks, projects, calendar, notes, and Archive or asking by voice; zero results offer a one-tap **Capture** to In-Tray (or name the real sync blocker from `syncBlocked` when sync is paused) (`92/3.28`, `92/3.29`, T28, T58, T61).
- **Folded (outer screen):** one column. A big header shrinks to one line on scroll.
- **Unfolded (inner screen):** a **Do / Plan** switch in the top bar, with no "Today" title (the date sits in the Calendar pane). Do: Calendar left, Engage right. Plan: PARA left, Horizons right.

## 3. Jarvis strip

The one place Jarvis talks on screen. On every screen.

- **Two rows.** Row 1: the action or nudge, at most 2 lines of text; tapping it opens Chat. Row 2, on one line: **Start**, **Not this**,
  mic, **+**.
- The strip may collapse; **the mic never disappears**, including over sheets, the full-screen workspaces and Peek.
- **No Start or Not this while clarifying or reflecting:** in the In-Tray, the Weekly Review, the Horizons tab and unfolded Plan the strip shows only the mic
  and **+**, so nothing invites doing work in the middle of clarifying or reviewing.
- While listening or speaking, the strip shows it.
- Replan warning ("this no longer fits"), the morning line on the first open of the day, and on the third "Not this" for an item:
  "smaller, blocked or drop?".
- **Coach ("You can say" chips):** includes `"Find my notes on…"` as a retrieval hint, drafting `"Find my notes on "` into the composer without a trailing ellipsis (`92/3.28`).

## 4. Calendar (GTD · Hard landscape)

- **Pages:** Day, Week, Month. **Needs you** is not a page (90/2.1): when something does (missed deadlines, the weekly review, what
  Gemini changed), an amber "N need you" sits beside the title. Tapped, it lights those things in an amber frame at the top of today and
  dims the rest; "Show all" turns it off.
- **Jarvis offers the view (90/3.1):** from Sunday 5 pm to Monday noon the strip offers the week, on the month's last two days and its
  first it offers the month. One tap opens it; "Not now" hides it for the day. Ticklers show on the days they arrive. Day-specific information is its own kind of entry, never an
  appointment or an action: no tick, never overdue. Month is a grid with dots; tapping a day opens it. Week is seven rows, one compact line per item.
- **Day page, top to bottom:**
  - A thin strip of **day-specific information** (a flight code, a venue, a holiday) and **ticklers** arriving that day.
  - The next fixed thing, large, shrinking on scroll.
  - The path: appointments as diamonds at their time, with **Leave at** only when a lead time was set and a repeat label when they
    repeat (daily, weekdays, weekly, monthly, yearly including 29 February -> 28 February in non-leap years, and every N days/weeks/months;
    repeating chores can count from when last done, and items with warn days before appear in a quiet "Coming up" section); plain
    "Free until / Free for" gaps between them.
  - **Due this day:** day-specific actions and hard deadlines, with a tick, **without a clock time** unless the owner gave one.
- **No time slots for flexible work.** An undated action never appears at a clock time; it lives in Engage.
- **Appointments are not ticked off.** They are moved or cancelled. **Add, move, cancel** by hand or by voice.
- **Bills on Calendar (T26):** An appointment can be marked as a **Bill** with an optional amount (blank = unknown), using the existing repeat and "warn N days before". Bill rows offer **This month's amount** to change a single occurrence's amount in one step without changing the recurring default. When several big payments fall in the same ISO week, Calendar shows one early warning banner for that week; tapping it (or editing the bill) lets the person set what counts as big (default `₹5,000`). Nothing is ever paid. Bills default to private: amounts are never spoken aloud where forbidden or shown on the lock screen (`PrivacyPolicy`).
- **Overdue (in the Needs you spotlight):** action buttons (**Do now**, **Next action**, **New date**, **Drop**) on **one** item only. **Next action** takes the date off and
  moves it to Engage: most "overdue" items were never real deadlines; the rest are one row, "N more overdue".
- **Do now** sets focus. It never changes the deadline.
- **Weekly review banner** when due; it opens the Weekly Review.
- **"What changed" card** after a Gemini hand-over: silent.
- **Sync / offline banner:** uses the shared `syncBlocked` check (signed out, auth issues, skill/version mismatch, failed local writes) for `"Sync paused · …"`, falling back to offline/queued status when not blocked (`92/3.29`).

## 5. Engage (GTD · Execution)

Current commitments only. **Someday never appears here.** Items put off (tickler or parked until) stay out of Next until that day; a deadline does not hide work ahead of it.

- **Pages:** Next, Waiting, Checklists.
- **Next:** a scrolling row of the owner's own contexts (any number), and one **Filter** button that opens a sheet for time, energy,
  priority (time: 5, 15, 30 min, 1 h+) and project. Filters only narrow what has the field set; an action with no value still shows. Each
  row carries a small project tag; tapping it filters to that project.
- **Rows stay calm:** a tick to complete, a tap to open. **Not this** is only on the Jarvis strip, never on each row.
- **Waiting:** who, since when, and **Follow up**. Adding or moving an item to Waiting For (In-Tray clarify, Engage swipe/choice sheet, or voice) accepts who and an optional follow-up date (`wake_at`), and returns it on that date (T24).
- **Checklists:** tick lines and **Reset** (uncheck all).

## 6. PARA (Information vault)

- **Pages:** Projects, Areas, Resources, Archive. Each is a flat list of folders; a folder opens its notes and links. **Two levels, never
  deeper:** a folder has no folders inside and offers no way to make one.
- **Support material is notes and links only.** Files live elsewhere (for example a Drive link).
- **Projects:** only folders that hold material. A short GTD project has no empty folder; one appears when the owner adds a note or link
  (from Horizons or Engage). Moving a project to Archive always goes through **Complete and extract**: archive the folder and optionally promote notes to
  Resources or Areas.
- **Areas:** the standard and its notes. **No health counts, checklists or stalled counts here** (those are in Horizons).
- **Resources:** any number of topics. There is no separate Reference list screen; any `reference` route lands on PARA Resources (`92/3.31`).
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
- **Someday:** uncommitted ideas, title and thought only, kept quietly out of the inbox. Each item offers a one-tap **Drop** (no removal yes: it moves to Archive). A paused project with material goes to PARA Archive instead (it may be linked
  here for the review).

## 8. In-Tray (GTD · Capture and clarify), full screen

- One item at a time, large, over the dimmed stage, with "3 of 12".
- **Actionable?** A one-tap toggle picks **Actionable** or **Not Actionable** (nothing chosen shows only the toggle) and reveals only that side's options. Not Actionable: **Tickler (Defer)** (gone until that morning, then back in the In-Tray), **Someday/Maybe**, **File to PARA** (compact choice of **Project support**, **Area**, **Resource**, or **Archive**, queued for Gemini — pillar only; the folder is chosen later with Move), or **Trash**. Actionable: **Do it now** (two-minute rule), **Next Action** (with context), **Calendar** (date or time), **Waiting For** (who), or **Project + action**.
- **Project:** asks for the desired outcome and is not cleared until at least one next action, waiting-for or calendar date exists. A
  project is never created stalled.
- A second switch shows what is waiting to sync with Gemini.
- **For your review in the queue / "Waiting for Gemini" sheet (`140/1.1`):** when a talk is held for on-phone review, a **For your review (N)** group sits above the queued Gemini items (and its count appears beside the waiting count in the sheet header and pill). Each proposal shows the change in plain words, the old value beside the new one, the owner's quoted sentence, and compact content-sized purpose-coloured **Approve** (green) and **Reject** (red/warn) buttons. Each talk offers **Give to Gemini** (blue) only before its first approval.
- **Context under the card (owner, 2026-12-14, issue 001):** the owner must never face an item without knowing what it is. Under the card
  a folded **ATTACHED · N** block opens on tap and lists, in plain words, the items the capture names (a code such as TASK-32 shows as
  that item's title) and what is connected to them: where it lives, what it serves, what it needs first, what is in its way, what is part
  of it. Each row says its kind, how it is connected and its status; no ids. The **AI summary** button writes at most 3 sentences from
  those facts only, says what is unknown, and tells the owner to check it.
  **It is navigable, not a block:** tap any row to open that item (its own facts and its own connections), tap again to go deeper, with no depth
  limit; **Back** and a breadcrumb climb out. The AI button summarises whatever is open. Later, similar items found by embeddings join
  the same lists marked "looks similar".
- Reaching zero is a finishing moment (section 11).
- **Quick capture draft (T12):** half-typed text in the capture sheet is kept on the phone across calls, app switches, screen lock, Back, Cancel and process death until it is saved or cleared by the person; Cancel closes the sheet without discarding the draft.
- **Offline speech & unread words (T11):** speech heard offline with no transcript yet shows `"Kept, not yet read"` in the voice status and In-Tray; the typed box always saves offline. When the network returns, kept audio is transcribed and replaces the placeholder in the In-Tray. While unread words wait, at most one notification per day (`"Something you said is not read yet. Tap to open and set a date."`) opens the In-Tray so a date can be set by hand, and stays masked as `"Important reminder"` on the lock screen. Recordings-off behaviour is unchanged pending owner decision.

- **Fixing a guess (`144/3.1`):** each suggestion under For your review has **Approve**, **Edit** (only when it has words or a date) and **Reject**. A rejected row stays with **Undo reject** until the list closes. The pop-up Undo names what it undoes and stays 20 seconds.
- **Chatter and urgent remarks (T59):** rambling produces no tasks and no questions. A clear thing to do, owed, or a date change mentioned in passing waits under For your review after the talk. Urgent or dated ones also come back as an ordinary private reminder even if For your review is never opened; an existing reminder keeps ringing until a new date is approved.
- **Talk privacy & voice notice (T60):** every talk capture is saved as `private` by default, and a journal entry keeps `private` or `vault`. Third-party (non-Google) providers get no remarks or typed talk unless the person allows it for that provider (off by default). The Privacy screen states plainly in one place that voice goes to Google to become text, and the text then goes to no other company unless allowed.

- **Paused projects and reference notes (T33):** a paused project shows under Archive labelled paused, not under Projects folders. Price, lesson, principle, protocol and dynamic notes show in folders unless private; checklists stay under Engage. A paused project is not counted under Reflect → Projects.

- **Sentences said to the coach (`148/1.1`):** a sentence from a reminder talk that nothing acted on is listed here, newest first, as "Said to the coach". Its card offers **Play** (when there is a recording), **Add to inbox** (only when there are words), **Bin it** (which asks first) and **Skip**, with no context block or AI summary. After **Add to inbox** an item with a recording stays, without that button, so the recording can be played until it is binned. With a recording and text it warns the words may be misheard; with a recording alone it is titled "A recording (no words made out)".
- **Answer any card (`148/2.1`):** under each home card and coach question (not My day), two quiet buttons sized to their words: **Say it** (the phone's mic, saves at once) and **Type** (opens a field with **Save** and **Close**). The card shows the last two sentences as "You said: ..." (older ones as "N more in To sort") and **Saved**. Reminder notices have **Say or type**, a small box at the bottom with a field, **Save**, **Say it** and **Close**. A sentence changes nothing by itself; it stays in To sort. A card with no item of its own shows only today's sentences. If the mic hears nothing, the box says "I did not catch that. Type it." Unsaved typing stays with its card while the app runs.
- **What the words did (`148/3.1`):** one message at the top of home, above the next card, with its own buttons: **Undo** and **OK** after a change, **Yes** and **No** while it asks, **OK** otherwise. It stays until dealt with, even when the card it was said on has gone. Unlike 148/2.1, an understood sentence does act (not today but this week, a named day, waiting-for, a new task or a moved reminder after yes); a held item leaves the card and is never "Overdue".
- **One record (`148/4.1`):** after **Done** anywhere, no other card asks about that thing that day (money, medicine, firm dates and appointments stay). "Going to bed" and "bring back the soup" use the same message with **Undo** and **OK**; a pressed Done shows no extra message.
- **No key (`148/4.2`):** under "Saved", one button, **Open in Gemini (needs one unlock)**, only for a sentence that needs thought when no model can answer. The line after a tap tells the person to press send; the app never says it has asked.
- **Repeating things (`148/5.1`):** one small card each on home, under the message: name, "2 of 6 this week" and its area. One question at a
  time: the day off (seven day buttons and **It varies**), then "How did it go?" with **I went**, **Did half**, **Not today**, then, once that is
  answered, push harder **Yes** / **No**. Say it / Type below. Paused shows **Start again**. Never "overdue", never a count of misses.

- **Looking back (`148/8.2`):** on the weekly review's past-calendar step, above the calendar: the message with **Undo** / **OK**, one line naming what went by last week with **OK**, then at most three old things, each "Was for 2 Dec. Let it go?" with **Let it go** and **Keep**. On home, one card for a late birthday wish with **Wished** and **Leave it**, and a quiet folded **Let go (N)** that opens to each name with **Bring back**. An offer is shown on one day only. None of these show while the phone is locked. No counts of misses, never "overdue".

- **Urgent help screen (`148/1.1`):** for a medical emergency or abuse, the help screen opens with that kind's own line and **Call <emergency number>** as the first, main button, then the trusted person. No help line and no help-line wording; **Not now** does not rest coaching. Self-harm words keep the screen as before.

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
- **Static pictures move.** A persona still is not frozen: it breathes, drifts and sways slowly, and gives a short beat when the cue changes (more for celebrating, less when calm). When a real clip exists it plays instead, with no layout change. In the Still tier and animations-off the picture is flat (`95/1.1`); in Battery Saver (with animations still on) reactions to real moments stay while background loops slow down (section 11).
- The coach is always **Jarvis**, never "MJ coach". The persona motivates; Jarvis gives the action.
- **Sources:** every picture, clip, sound or quote of a real person has a link and exact citation the fan can open from the screen.
  Coach-written lines are labelled "Jarvis coach line, not a quote". Never song lyrics.
- Packs: bundled pack at most 5 MB, imported packs up to 300 MB.

### 9b. Reminder card over other apps (owner, 2026-12-22; `112/1.1`)

- A reminder shows a card at the top of the screen: one stored persona moment (picture with recording, video, or picture with a spoken
  line), the reminder's words, and Snooze 15m, Open, Close. It leaves by itself.
- Never in Payment mode or on a locked screen. Without sound when speaking up is held back; then it offers **Hear it**.

### 9c. Subtitles (owner, 2026-12-22; `114/1.1`)

- While a talk is on or a line is spoken, one or two lines of what is heard and said sit above the orb on every screen. Never in Payment
  mode or on a locked screen, and never taking the orb's touches.

### 9d. Coach home screen (owner, 2026-12-22; `117/1.1`, `129/1.1`; redesigned `145/40.4`, ADR-029)

- Opens first as the start route. The persona stays large behind; the page scrolls when it is taller than the screen.
- Up to three lines of subtitles (tap to open the whole talk; an upward drag past the end also opens it).
- **Today in lines:** bills and dated things due today or missed (amber, first), the next timed thing, "N things on your list", who you are
  waiting for, "N notes to sort" only above zero. Each line opens its page. Not repeated when today's page stands beside it (unfolded).
- **One bright card, "Next":** the thing, one short reason, and buttons by kind. A to-do: **Done**, **Not now** (Tomorrow, Waiting on someone,
  Maybe later, Drop, which asks). For a dinner/meal card **Done** says **Made it**, **Not now** says **Another day** (with **Tomorrow** moving the date and **Not making it** inside confirming **"Drop this for good?"** / **"Yes, drop it"** — no direct permanent drop on the card); for a bill card **Done** says **Paid** (`148/1.2`, `ItemMoment.cardLabels`). An appointment: **Move**, **Cancel** (asks); a local meal reminder card says **Made it** and **Another day** (with a real **Tomorrow**, confirmable **Not making it**, and **Undo**). **Not this one** shows the next; **I'm swamped today** moves the
  other to-dos with no date to tomorrow, with Undo. Order: missing notification permission, a question for you, a timed thing today, the best
  to-do, else "Add something" (`domain/NextStep.kt`). Tapping a rung reminder's line on My day opens that reminder so it can be changed, dismissed with **Done** (with Undo), or stopped (with Undo) (`148/1.2`).
- Then the one box (9g), and a quiet "N more" that opens the other things that need you.
- The "Full talk" and "Calendar" buttons are gone (ADR-029 (2)).
- No model names, tool calls, or private items on a locked screen; nothing beyond the current payment chip in Payment mode.

### 9e. A warning carries its own fix (`145/40.1`, T74)

An out-of-date Gemini skill has one next step, on Hand over and on the Skill screen alike: **Update Gemini**, then **Check Gemini now**, with
**Turn it on** first when accessibility is off. After the tap it says Gemini was asked and has not confirmed yet, with **Try again**. Once
Gemini confirms it says **Done** once. No text says "open Sync", and no warning sends you to a screen that sends you back.

### 9f. "Answer" shows the questions (`145/40.2`, T75)

Hand over lists what waits for an answer at the top, one at a time ("Question 1 of 2"): **Answer in Gemini**, **Take it back** where the
change can be withdrawn, and **Not sure**, which changes nothing and shows the next. The count on the first screen is the length of this list.
The phone does not hold Gemini's question for a talk, so that one says what you had said. A private item is not named.

### 9g. One box (`145/40.3`, T78c, T91)

The first screen has one box, **Say or type here**, with **Add**, **What did I say?** and **Talk**. Adding, asking and talking all go through
it. Under a typed line the answer shows, and when something was saved one line says what and where ("Saved: … · to send to Gemini") with
**I didn't mean that**, which asks before removing. Tapping the answer opens the conversation. Search is named **Ask** and leads to the coach.
Nothing shows on a locked screen or in Payment mode.

### 9h. Hand over at one glance (`145/40.5`, T81)

Top to bottom: a problem with its fix, questions, changes to check, "N things to send" with why ("Sent to Gemini, so it can file them in your
memory") and one **Send to Gemini**, then **More**. **Show** opens the waiting items. Unchecked changes are not applied and wait. Under More:
the temporary chat, queue-a-request buttons, the skill steps, snapshot, reconnect, accessibility and the connection test. Nothing was removed.
The notes "Settled", "Batch limit" and "What this does" moved with them.

### 9i. Hello, Back and text size (`145/40.6`, T78a, T79a, T79b, T86 in part)

- A short written hello tops the first screen, by time of day and different each day. Never spoken.
- One Back history for every screen: Back returns to the screen you came from, also from a settings or setup form. The round button's
  slide-down does the same. A sheet or panel closes first. Only the first screen leaves the app.
- No screen text is smaller than 13 sp.

### 9j. One set of names (`145/40.7`, T82a, T82c)

The circle's arc, Show all and the trail use: **Today** (Today, To do, Waiting for, Lists, Week, Month), **To sort** (To sort, Hand over, To send),
**Working on** (Weekly look-back, Working on, Horizons, Maybe later, Day plan, Journal), **My things** (Working on, Parts of life, Kept, Finished and
old) and **Jarvis** (Home, Talk, Ask, Settings, Payment mode, Sources). These replace the method names in §1a and §2 where they differ. Spoken old
names still work. Help and notifications say **Hand over**, never a tab.

### 9k. Daily paths (`145/40.8`, T80, T90, T95, T99)

- Today shows up to three to-dos with no date under the timed things, with **See all**; "Nothing scheduled" only when there are none.
- Checking a change is **Yes**, **Change**, **No** (with Undo).
- A reminder's "not now" says when it comes back: in 15 minutes (shown as the time), this evening, tomorrow 9 am. Calm, not red.
- To do has one-tap chips: Everything, Five minutes, At home, Out, and your own places. Something with no place or length still shows.

### 9l. Show all, Settings and first run (`145/40.9`, T84, T85a, T85b, T87, T97; ADR-029 (4)–(6))

- **Show all** has Add, Today, To do, Ask, Quiet, Settings and **More**. Everything it had before is under More.
- **Settings** shows Silence for a while, Listening (with **Stop listening**), When Jarvis talks out loud, My day, Stop everything now, then
  **Setup and repair**. No version, model or database words.
- **Setup and repair** is grouped by problem: It does not hear me; Reminders do not come; Gemini is not updating; My data; Everything else,
  with the search box.
- No set-up wall at start. The key screen stays (Jarvis needs a key). The first screen raises one thing at a time, with why and **Later**,
  which returns the next day at the soonest. The whole list is under "Set up step by step".
- These replace §Settings' six-entry landing and the "Finish setup" gate.

### 9m. Calm and plain (`145/40.10`, T83, T92, T100, T82b, T76b)

- Red is only for a deadline at risk or a failed save. Old or many items to send stay calm ("Not sent for 2 days. Nothing is lost.").
- The weekly look-back is one question, "Want to look at your week?", with **Start** and **Not now** (asks again tomorrow).
- Waiting for has **It arrived** and **Nudge** (a reminder to you, tomorrow 9 am; nothing is sent to anyone).
- Finishing a project says "Finished. Keep anything from it?"; nothing is deleted.
- Screen words: To sort, Sort, Maybe later, Bring back on a date, No next step, Off track, Something to do, Always listening.

### 9n. Sorting asks one question (`145/40.11`, T89; replaces the Actionable switch in §8)

"What is this?", "3 of 12", and every way out as a plain choice: do it now, do it later, on a date, waiting on someone, a bigger thing, keep it
to read later, bring back on a date, maybe later, bin it (asks), **Skip**. One choice is marked "my guess"; nothing happens until a tap. Ends
"All sorted". Stop at any time; the rest stays.

### 9o. Nothing under the circles (`145/40.13`, T76a, ADR-030)

The circles stay high. Every screen of the coach ends above them, so no text or button sits under one, scrolled lists included; the room follows a
circle you moved (at most 45% of the screen). Undo and "which one?" sit above them too. With the keyboard up no room is kept.

### 9p. Pop-ups and permissions (`145/40.14`, T88, T90, T96)

- A pop-up asks one question, has one bright button and a way out: "What is on your mind?" (Save, Cancel), "Drop it?" (Yes, drop it, Keep it),
  "What should it be?" (what it was, Save, Cancel).
- Permissions starts with one step: its name, what to tap on the phone's page, **Open** and **Later** (until tomorrow), "3 of 5 done", then a
  tick. The full list stays below.

### 9q. A part of life, and the journal (`145/40.15`, T98, T93, T94)

- A part of life shows **Working on**, **Next**, **Waiting for** and **Kept**, each with its own plain empty line. Nothing is created for you.
- A half-written journal entry is kept until you save it; saving says "That's done".

### 9r. What happens to what it hears, and names (`145/40.16`, T87, T76b)

- Until the box is first used it says: "Your voice goes to Google to become text. Other companies' models get none of your words unless you
  allow it; background check-ins may send them a short summary."
- The quick tile and shortcut say "always listening"; moved circles return with **Put buttons back**.

### 9s. Corners and gaps (`145/40.17`, T86 part)

Coach screens use two corner sizes, 12 and 20 dp (pills stay round), and gaps of 4, 8, 12, 16 or 24 dp between items.

### 9t. The first screen on a folded phone (`145/40.18`, review rows 76–79)

- The one box is pinned at the bottom of the first screen, above the circles, and never scrolls away. No "Tap the orb to talk".
- The hello and today's lines sit on a card; "N more" has its own backing. No plain text over the picture.
- The sentence about what happens to what it hears shows once, on a card with **Got it**, and stays under Setup and repair. This replaces
  "until the box is first used" in 9r.
- The second circle is 60 dp and writes "Always listening" on two lines.

### 9u. After the proxy tried it (`145/40.19`, rows 80–84; choices by the `human` proxy)

- One way to talk: the round button. The box says "Type here" and has Add and "What did I say?"; no Talk button.
- "Waiting for …" opens only what is waited for.
- The first screen has no count of things on your list; the hidden card is named by what it is.
- Show all's **More** holds only places to go; what is in Settings is only in Settings.
- Today starts with your own things when nothing is at a set time; the not-saved line has no version numbers and sits under them.

### 9v. Calmer colours (`145/40.20`, row 85)

- Green is for the one thing to do. A chosen option or tab is marked white; the listening circle is white, amber when quiet.
- Section labels are muted grey, not gold, so amber means a warning.
- The first screen dims the picture from below the top third.

### 9w. The redrawing screen (`145/40.21`–`40.23`, T101–T111, ADR-031; replaces 9d, 9o, 9t and the second circle)

- **Bar, always:** My day, a box, the talk circle, Everything. **Listening / Not listening** is a word at the top. No floating circles; holding
  and sliding on the talk circle still opens the arc, and everything is also reachable without it.
- **My day:** one sentence, at most three lines, two doors, one card with one green action. "The rest can wait" is said only when no due or
  today item is hidden; "and N more today" shows the rest. No total of open things.
- It changes only on opening or your own action; something newer waits behind **Show**. A new day returns to My day.
- Typed words: "remember …" is kept, then offers dates ("Got it"); "what did I say about …" shows your words with their day; "swamped" shows
  what would move, with **Keep today** on each, then Undo; anything else is the normal talk.
- A question can be answered in place; "Forget this one, change nothing" replaces "Take it back". "Update Gemini" says what you do and how long.

### 9x. Plain look, Fan extras and full screens (`145/40.24`–`40.26`, T112–T120, ADR-032 to ADR-035; overrides §2, §10, §10a, §11 and §13 where they differ)

- **Look:** one plain look, light or dark: Match phone, Light, Dark. Nothing behind the words, no persona colours, no pasted themes.
- **Fan extras** (Settings, Look), off at first. Off: no persona anywhere on screen. On: a small picture on the reminder card, a small tick moment
  after Done, the **Fan corner**, and full-screen views over other apps.
- **Reminder card:** Done, Open, Not now (says when), Close; sound only on **Play**.
- **Full screen:** a due reminder when locked, or over another app when the app in front is known and is not a payment app or Jarvis. At most two a
  day, 30 minutes apart. Close and Back leave; it leaves by itself; taps are ignored for half a second; closing completes nothing.
- **Surprise clips (`145/40.34`, T123/T124):** with **Fan extras** on, a short skippable clip may appear by itself after finishing a project or on some mornings (never ahead of anything urgent or late, at most once a day, muted with captions unless allowed).
- **Finished & asked-for full screen (`145/40.35`, T120):** finishing a project shows the finished full screen (leaves by itself after 4 s, unlocked only); ordinary ticks stay small. Saying or typing "fill the screen" opens the full-screen view until Close.
- **Urgent takeover (`145/40.36`, T114, ADR-037):** urgent = real deadline or someone waiting (bills due today, medicine, picking up children, appointment to leave for, "don't let me miss this"). Small card at the top and a buzz first; full screen only after leaving the current app; rings like an alarm when time is nearly up; never over a call, driving or payment. At most 2 take-overs a day (3 at most for urgent), asked-for excluded.
- **Never over this app & "how do I" steps (`145/40.37`, ADR-037):** picture screens over another app offer **Never over this app** (no hand-ticked app list; payment and banking stay automatic). A "how do I" answer offers **Shall I keep these as steps?** and makes no list unasked.
- **Songs (`145/40.38`, T125, ADR-036):** pause while Jarvis talks or listens; **Play something calm** offered (never autoplayed) after **I'm swamped**; play/pause/resume/next/stop and mood requests work by voice and typed words.

### 10a. Full-screen persona media (owner, 2026-12-14; not built yet, the code must leave room for it)

- **Every persona, Default Jarvis included, can fill the whole screen** behind the work with its own moving media: video, animated GIF
  or WebP, with **its own sound**. Default Jarvis uses material made for Jarvis; a fan persona uses its pack.
- It is a fan's immersive experience, not decoration: scenes change with the moment (app open, finishing, In-Tray zero, review done,
  talking, a miss), and the owner can let a scene play out with sound.
- **Sound rules:** off whenever Jarvis or the owner is speaking, during a call, in Do Not Disturb, quiet hours or an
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

## 13. Safety and look

- **Drop** and anything destructive or outward asks first. Reversible changes show **Undo**.
- Nothing picks a date for the owner: a button that sets a date says which date. **Moving a date** works by quick button, typed or spoken
  words beside it, or telling Jarvis; words are never applied until the owner sees the date.
- Jarvis asks before speaking when **it** starts: vibration and on-screen text, **Yes / No**, no private words. No voice in sleep, quiet
  hours, Do Not Disturb, or during an appointment.
- **Lock-screen and aloud privacy (T14, provisional):** for anything private, or about money, health or family, the lock screen shows only
  **"Important reminder"** (with an **"Important"** subtext so it stands apart from an ordinary **"Reminder"** at a glance), and it is not
  said aloud without headphones. Amounts and health details are never repeated aloud.
- **Anti-nagging and back-off exemptions (T16):** daily caps (default 6 nudges/day) and ignore back-off apply to optional nudges only; new
  nudge types start off. A dated reminder, a bill, a parent's medicine, or anything marked important never backs off, however often it was
  ignored. Quiet hours and "not now" / "stop for today" (voice and tap) still hold; proactive notifications are grouped in the shade.
- **"Which one?" choice card (T20):** when several items match, Jarvis shows one question with at most three choices (none highlighted as a guess), plus **None** and **Type it** (inline text box to answer silently). The words are kept, the card expires by itself, and no answer changes nothing.
- Groups sit in blocks. Short words. **No full-width action buttons**; buttons are sized to their text.
- **Colour means purpose, in every persona:** green = go / start / do now; blue = move; red = drop; neutral = the rest. Amber and red are
  status. MJ gold is for light, frames and accents only.
- Body and meta text **at least 13 sp**, on a dark scrim over any moving backdrop. Touch targets at least 44 dp. Shared components (`LivingKit`, `LivingShell`, `UiKit`, `Chips`, `OrbPanel`, `ModeOrb`) enforce these minimums, and both orbs expose screen-reader custom actions for their gestures without changing positions or touch gestures (T38).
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
- One scrolling list per screen with switches → swipe-up pages (87/5.1) → text tabs with sideways pages (89/1.4).
- One focus with no tabs, then zero widgets (plan 88, 2026-12-14) → Monolith Neo-Tactile with icon tabs (plan 89, same day).
- Text tabs over a tab's pages and a Needs you page (89/1.4) → title switch, ghost pill, pinch and a Needs you spotlight (plan 90, same day).
- "Not this" on every next action (Plan 86) → only on the Jarvis strip (v2 expert review).
- Stealth mode was removed (110/3.1); Payment mode replaces it.

---

**Footer (owner, 2026-12-14): the UX will change again. That is expected, not a risk.** Ship a complete, working product first; do not
spend time polishing pixels.

**Merged 2026-12-14:** cloud branch `main-hlxhm2` (`87/6.1`, the In-Tray "Attached" block and AI summary) is merged into `main`.
Issue [001](../issues/001-clarify-shows-bare-item-codes.md) is partly fixed; its items 3 to 5 are still open.

**Removed for now (owner, 2026-12-14; 91/1.1):** only the day shows. Hidden, not deleted, behind one switch (`BARE` in `LivingShell.kt`):
the top bar (title, In-Tray, Search, Settings and **peek**), the bottom bar (Calendar, Engage, PARA, Horizons), the Jarvis
strip (**next action**, Start, Not this, mic, quick capture), Calendar's **"N need you"** and the **"GTD · …" layer labels** such as
GTD · HARD LANDSCAPE (91/1.2), the **"Day ▾" title and the D W M pill**, and sliding between Day, Week and Month (91/1.4). The orb (plan 92) now does their jobs: talk,
capture, search and going anywhere.

- **Google Home wake screen (`108/1.2`):** one status and one action: "Phone ready · N of N" (failing rows only when not), a green "Set it up" that runs the Accessibility automation, the spoken command "Hey Google, activate listener" with Copy, the manual steps as a Playbook with no "Step n of N" or bar behind "Manual steps", and the wake log under "Older attempts". Calm wording, no counts or red for a failed setup.
- Google Home wake screen (109/1.3): a Google accounts block, one row per account with its routine state and last Gemini test; "Set it up for all" and "Test all through Gemini" when there is more than one account.

## Settings (110/2.1)

- **Landing:** search, "Needs your attention" only when a setup step expired, **Stop everything now** (Payment mode: its state said plainly, a content-sized button, no persona colour), then six rows: Memory & data, Gemini & accounts, Quiet & voice, Phone & privacy, Help, More. Every row says in one line what is behind it. No Every day list, no Advanced fold.
- **Screens:** Memory & data (Memory, Sync, Export, snapshot, clean copy); Gemini & accounts (Google accounts, Connector, Skill, Automation; the two read-only lines "Only Gemini writes your memory" and "Jarvis never sends when it cannot read which account Gemini is on"); Quiet & voice (Listening Off/Active/Hyper, How much may Jarvis start Rarely/Sometimes/Often with no none, Speak aloud Notifications only/Headphones only/Anywhere, no voice switch (the voice follows the persona chosen in the top-row dropdown: Martin James speaks in the bundled small voice where its files exist, every other persona in the phone's voice; **▶ Play** beside a persona speaks a greeting in that persona's voice, `145/40.144`), My day, links to Voice, the Google Home wake and the last 7 days); Phone & privacy (Permissions, Privacy); More (Look & persona, Models & keys, Diagnostics with Usage, Logs, Run setup again, and a read-only "Shadow typed changes" block showing accepted/rejected counts and recent talk outcomes from O2 without applying anything).
- **Options that are not offered** (they are defaults): listen time, interrupting, chimes, voice vocabulary, batch sizes, cooldowns, suggestions, review rituals, search mode, the Gemini fill mode choice ("Paste myself / Type it, I send / Type and send"), "Open Gemini in the browser", `Open App` / `Open Web` / `Copy` hand-over buttons (replaced on the hand-over screen by an in-place temporary Gemini API session — **Start session**, typed/voice reply, and **Settled** to delete it locally, with a notice that it cannot change memory — plus a second clearly labelled **Open Gemini app/web** button for the existing hand-over; clipboard copy only as failure fallback), the Gemini fill extras, handover size, offload-first, changes-ready, auto-ranking, Stage sound/ambient/reveal speed, the GIF folder, the Glossary screen, the Every day / essentials editor, the Free tiers screen, "Reach me", and "Run everything on this phone" (`128/1.1`). A call always waits until it ends.
- **Permissions, start after restart (`144/1.1`):** on phones whose maker blocks apps from starting after a restart (Xiaomi, Oppo, Vivo, Realme, OnePlus, Huawei, Honor), Permissions has one more row, **Start after restart**, that opens the app's system page. It cannot be read, so it never shows as on.
- **Weekly review day and time (`120/1.1`):** Quiet & voice includes **Weekly review day** (Mon–Sun, default Sunday) and **Weekly review time** (default 18:00); daily anchors stay editable, and sign-in/database fields stay editable in setup.
- **Reminder notifications (`T17`):** notifications about a single item get silent **Done** and **Not now** buttons (no Snooze), usable from the lock screen without private words; multi-item or itemless notifications get none.

## Persona Studio Audio play buttons (`111/1.39`)

- **Audition:** one sticky bar pinned to the top of the viewport (`position: sticky; top: 0`) holding **Line to say**, presets, and one primary **Play all steps** button. Each generated stage block (Steps 2 to 5) has exactly one play button at the top of the block on the same line as the step heading, labelled `Play step N` (never buried below the settings).
- **Small voice:** one sticky bar pinned to the top of the viewport holding the summary, **Refresh**, **Line to hear**, and one primary **Play the small voice** button, with the result box and players directly underneath so audio appears right after pressing Play.
- **Rounds (`111/1.40`, `111/1.43`):** sticky top bar with **Line to hear**, Short/Medium/Long quick picks, and **Play this round**. Below: a rounds table with green/red tolerance cells against the measured reference (pitch ±1 st, rate ±10%, pause share ±3 pts, pitch range ±2 st), a selected-round block with **Run this round**, **Stop**, and **Measure** on the heading row, a **Compare A and B** block with **Play A, then B** on the heading row and side-by-side **Reference**, **Round A**, and **Round B** players, and a **New round** editor that copies the selected round and saves only on button. Under **New round**, a collapsed **Advanced (clarity)** accordion holds optional clip-conversion levers (`protect`, `treble_db`, `tail_s`, `fade_ms`) with defaults matching earlier rounds; Audition's 13-input API stays unchanged.
- **Review (`111/1.47`):** right after **Rounds** in the Audio group. Round picker listing every round with sample clips to review (newest first) and a compact **Refresh** button. One clip at a time: `"Clip N of M"` heading, player (`autoplay` off), the clip words hidden inside a closed **Show the words** accordion so clarity is judged before reading, clarity slider (`0`–`10`), **Usable / Garbage** verdict, reason checkboxes (`buzz`, `unclear word`, `choppy`, `too fast`, `clipped`, `other`), one-line note, and compact **Save and next**, **Back**, and **Skip** buttons (nothing saves except on button). Below: a per-type summary table (clips, rated, usable, garbage, mean clarity, garbage share) with a warning for any type above 25% garbage and a list of unrated clips, plus **Approve for training** (only when every clip is rated; writes approval and drop list) and **Withdraw approval** buttons with an Approved / Not approved status line. Rounds with `"review_required": true` cannot start training until approved.
- **Beta profile (`146/1.2`):** when started in beta (`STUDIO_PROFILE=beta`, `mise run tilt:studio-beta`), only the **Review** page is built and registered (`Feature.beta == "show"`; default `"hide"` drops all other features before import/build so none of their `ui_*` or `gr.api` routes exist). The right sidebar (**Working on** persona picker and **What the studio just did** recent-paths panel) is omitted, and launch requires a password of at least 8 characters from `.tilt-inputs/beta-password` (`auth=("beta", ...)`, `footer_links=[]`, `show_error=False`; password never printed). `mise run tilt:studio-restart` returns to the owner profile.
- **Beta listener view (`146/1.3`):** beta listeners see a short welcome, a nickname box (`^[a-z0-9]{2,20}$`, kept in session state only), and **Start**, then review only the newest round with no round picker, Refresh, summary table, approval controls, or audio download/share buttons (`buttons=[]`). Ratings save per listener (`ratings_<name>.jsonl` with `rater`, atomic and locked), each listener sees only their own earlier ratings, and a thank-you line appears once all clips are rated or skipped. All beta messages and errors are redacted (`<studio>`, `<repo>`, `~`, `<hidden>`); the owner Review view adds a small **Listeners** summary table below the per-type table while approval stays on the owner's `ratings.jsonl`.


- Late items are worded "Still open. Today, later, or drop?"; no "overdue" counts (145/37.1).
- Ending or retiring by voice shows a tap card (145/37.1).

- The reminder card and full-screen alert say "Not now", not "Snooze 15m" (145/37.4).
- Screen labels use plain words, not "PARA" or "GTD"; the item sheet says "Not now" (145/38.2, decided by proxy).
- **First piece (145/40.50–40.51, Piece A steps A1–A6):** behind the **First piece** switch in **Advanced** (off by default; off leaves today's app unchanged), My day shows a **Note** door opening a rule-written letter (`Short · Usual · Long` hides reading only, never moves or drops items) with **See all N** (one line per item in order: today, coming, waiting, not yet decided, stuck, saved, finished; type to jump), last-read time, the backup/offline notice, and what the phone's copy leaves out. Typing into the note creates a faint item kept in one phone file (`faint_items.txt`, `"Stayed on this phone"`, never deleted; **Not doing it** becomes **Kept. Bring back**; unsure/sensitive items marked **Keep here**); touch words or date to fix only that; **Yes** turns it dark; Sundays show `"N still not confirmed"` on both the note and **See all**. Faint dated items ring on their own exact alarm with sound, **Yes**, and **Wrong date** (inline reply), say `"Important reminder, not confirmed"` when locked, re-arm after reboot/update, are not held by Payment mode, and warn on the note when alarms or notifications cannot be armed. Sends nothing to any model.
- **Leaving on time (145/40.54, Next three A1–A2, D-126):** behind **First piece** (off cancels leave alarms and restores today's `cal:` alarms immediately), adds **Quiet**, **Ringing**, and silent **Urgent (vibrate only)** channels and a loud, repeating leave-time alarm (`LeaveAlarms`) with one 5-minute retry if unanswered. During Payment mode, leave-now alerts make **no sound**, vibrate hard, and show prominently (already-sounding alerts are silenced and reposted vibrate-only), then ring out loud once Payment mode ends if still unanswered. Fixed words only (no model, no `ReminderCard`), safe lock-screen wording (`"Important reminder"` for private items), missed alerts reported once, restart re-arming (including retries), and a warning on **Note** if it cannot ring.
- **Offline reminders & fresh-install flow (145/40.61–40.66, ADR-040, D-129):**
  - The key/email screen offers **Skip for now** with a note that notes and reminders work without a key or email; the app asks for a key only when something needs AI.
  - Typed words are saved locally before anything else and stay visible even if voice/model closes.
  - `"Remind me ... <day/time>"` creates a local reminder immediately with no key, network, or model, visible in **My day** (including future-day reminders under **Coming up · not on your calendar**, excluding put-off/closed-parent reminders, never showing `"Nothing is waiting on you."` while one is active; tapping opens its reminder card with Change and Undo) and **Coming up**. Its confirmation shows what, day, time, `"On this phone only · not on your calendar."` when unsynced (else `"Not on your calendar."`), a warning with **Turn on notifications** when notifications are off, and **Change** / **Undo**.
  - Failed model calls carry a typed failure kind from where the error arose (never sniffing display text or user words) and show plain words with the real provider name and no HTTP codes, close codes, URLs, or `"prepayment credits"`. Ordinary notes (like bills or amounts) never become key errors. Wherever a typed key/limit/model error appears (home card, talk card, talk screen header, Needs you limit card), one-tap **API keys** opens the API keys screen directly (not repeated on the API keys screen itself). Partial key-test summaries keep each failing model's reason intact. The talk card tracks the exact thread just typed into and never says `"Kept what you said."` unless saved and findable. **API keys** lists each tested model's pass/fail status with its plain failure reason and notes plainly when voice cannot run on the current key. Saving, replacing, switching, or removing a Gemini key clears stale failure state (including old failure notes in the talk card) right away.
  - No `"Some things are not saved to Gemini yet."` banner appears when the Gemini skill was never added and nothing is queued.
  - **Talk** is blocked in Payment mode, stops cleanly (releasing the session so wake works again), ends automatically after quiet, and asks only for the microphone in plain words (`"Allow the microphone?"`; tapping **Allow** after permanent denial opens system App info). On Android 13+, when Talk starts it offers an optional plain `"Show a Stop button?"` notification prompt; Talk still works if refused. Notifications, battery, and accessibility are otherwise requested only when the feature that needs them (such as Active or Hyper listening) is turned on directly, using plain wording without `"foreground service"`. Tapping **Talk** while in Payment mode shows a plain line above the bar (`"Payment mode is on. Exit it to talk."`) with a content-sized **Exit** button (opening the Payment mode dialog) while keeping the microphone off and leaving typed input unchanged (`145/40.74`, W27). When Talk stops by itself after hearing nothing for the idle window, a plain line above the bar reads `"Stopped because I heard nothing."` with **Dismiss**; it hides while listening or awake (including wake-word talks) and never shows when the user pressed Stop, when Payment mode stopped Talk, or when an error already has its own message (`145/40.74`–`40.75`, W28). When text is typed in the bottom bar, a green content-sized **Send** button replaces the old `"Add"` label for submitting typed text (keeping the same behaviour, including reminders and `"remember …"` notes) (`145/40.74`, W29).
- **Talk it over with Gemini (145/40.76–40.87, W30–W38, ADR-041, D-135):**
  - Home (**My day**) shows one clear content-sized **Talk it over with Gemini** button (never full width). While memory is not signed in or not set up (based on sign-in/configuration state only, never temporary database reachability), tapping **Talk it over with Gemini** first shows one small choice card with `"Gemini cannot save this yet."` and **Sign in first** (or **Set up memory**) beside **Go anyway** (one extra tap; typed words are never lost; **Go anyway** continues as today; never claims words are kept unless stored; D-135, `145/40.86`, `145/40.87`). Under the button row (when no Gemini card is open), one short plain line says what to tell Gemini (`@jarvis`) and whether it can be saved right now, worded per channel so the Gemini app user is never told to use `@jarvis` in the app to save. First use asks **Gemini app** or **Gemini web** with only what matters (`"The Gemini app cannot connect to Jarvis memory."` / `"The web page cannot speak out loud."`) and remembers the choice; quiet **Use web** / **Use app** and **Change app or web** buttons show only when the Gemini app is installed (`145/40.95`, D-138). If the Gemini app is not installed, **Gemini app**, **Use app**, **Try Gemini app**, and **Where it opens** are not offered; it says the app is not installed and offers **Gemini web**. If text is typed in the home field, that text is taken to Gemini; blank words open Gemini directly (`openGemini`) without touching the clipboard or typing anything unseen.
  - When memory is signed out or not set up (sign-in/configuration state only, never database reachability), **My day** shows one short plain line (`"Memory is signed out."` with **Sign in**, or `"Memory is not set up."` with **Set up**) and **Ignore** (W38, `145/40.82`, `145/40.86`, `145/40.87`, D-135). After the first **Ignore**, it comes back on **one** calendar day only (the next day opened) if still signed out / not set up, then stays gone until memory signs in and later signs out again. Never a popup or notification, never a second warning on the same card, and never shown in Payment mode.
  - After hand-off (both app and web), Jarvis stands by (reusing the 2-minute memory-version watch with a fresh wait on return to Jarvis, expiring stale checks after 6 hours) and shows one plain card: **Saved** (only with a live version bump, non-blank words, an earlier list to compare, and strong word/title match — shows the exact item and date found, says `"No reminder is set."` unless one is genuinely armed, and says `"Not on your calendar."` when a date is shown; W41, `145/40.90`, D-136), **Memory updated** (honest when blank or empty baseline, also showing item/date, reminder status, and `"Not on your calendar."` when present), or the clearer W52 job card (`145/40.95`–`40.96`, D-138): **`"Keep your plan on this phone"`** (for **Not saved**, with one short `"Gemini did not save it: ..."` line under it, or `"Memory changed (X), but Jarvis cannot tell if it is this plan. Check Coming up or Working on."` for an unclear memory change) or **`"Keep a copy on this phone"`** (for **Cannot check**, with `"Gemini may have saved it. Jarvis could not check: ..."`, never saying `"not saved"`). Before typing, the card shows the box, **Keep on phone** (greyed until words are typed), and **No plan to keep** (**Keep a plan** is hidden above while this box is open; **Try Gemini web/app** is hidden while memory is not set up and kept for offline/other cases; retry failure notices show on their own line in both branches; when memory is configured-but-signed-out or the Gemini skill is missing, the quiet sign-in/setup link stays visible on the unkept card too, while **Set up memory** waits until after keeping when memory is not set up). **No plan to keep** closes immediately when blank, and with words typed explains what it does and asks in place before closing so nothing is lost by a slip. Reminders offer day-before and at-the-appointment-time in plain words with their day, neither on unless tapped (if day-before has passed, only at-the-time; if both passed, none and says the time has passed while still keeping the plan; if quiet hours push at-the-time past the plan time it says plainly that it rings after; a chip left on screen past its time sets nothing / refuses to save silently and says `"That time has passed"`; at most one reminder per plan). Once a plan from the card **or already kept before opening Gemini** is genuinely kept, the card switches to **`"Kept on this phone"`** (green) showing ALL the words, date (`"Not on your calendar."`), reminder line, **Change** / **Stop reminder** (or **Set reminder**) / **Delete plan** (asks in place), **`"Done, plan stays"`**, and a quiet memory link (**`"Gemini cannot see this plan."`** + **`"Set up Gemini's memory (needs a database)"`** with no Google-account line while memory is not set up). The kept plan stays on the pending hand-off across app restarts until deleted or a new hand-off starts (`145/40.93`–`40.96`). Wherever dates are shown and nothing is added to the phone calendar (**My day** Coming up, reminder confirmations, kept plans, Gemini cards, **Calendar** Coming up and Week summary), Jarvis briefly says `"not on your calendar"` without requesting calendar permission. Once back in Jarvis, `"Gemini is open."` / `"Opening Gemini…"` is removed from the card, and the Google-account line says plainly why it is needed (W48). While a signed-out result card is on screen, the duplicate top signed-out line on **My day** is hidden. Launch failures show the real message and start no pending talk. `"Your words (and dates) are kept on this phone"` appears only when something was really stored (`PhoneFaint.keepPlan`), never after a blank-words hand-off or before leaving (W34). The `"Memory is not signed in."` sentence appears at most once in any card (W35). In Payment mode nothing is opened, read, or kept (and active watches stop immediately).
  - Missing memory sign-in or Gemini skill never blocks or shows red walls in this flow: one plain line names what needs sign-in/setup and the expected Google account (or says none is chosen yet) with a button to the existing screen. Words and parsed dates stay on the phone meanwhile with zero model calls (and the line says so only when actually stored).
  - In **Settings > Memory sign-in** (password block), next to **Choose the .txt file** / **Save a copy (Google Drive)…**, one content-sized **Search Drive for file** button opens Google Drive at a search for `jarvis-neo4j-credentials.txt`, offering **Drive app** (only if installed) or **Drive web**, with one plain line saying this file is your database password (W37, `145/40.85`, `145/40.86`). Drive search does no automatic writing, uploading, downloading, reading, or form filling; nothing secret is in the URL; Payment mode opens nothing. Beside **Save a copy (Google Drive)…**, a plain note says `"Nothing is copied unless you press this. Opens Google Drive; press Save there."` (`145/40.105`, `145/40.106`). After the password warning dialog, **Save a copy (Google Drive)…** respects Payment mode, writes `jarvis-neo4j-credentials.txt` off the main thread to a private cache subfolder exposed via `FileProvider` (deleting old copies before writing, on answer, and on next screen open), and opens Google Drive directly with `ACTION_SEND` (falling back to the file picker with a note to pick Drive from the top-left menu if Drive is unavailable or fails). On return (`ON_RESUME`), it asks `"Did you press Save in Drive? If so, your copy is in My Drive, called jarvis-neo4j-credentials.txt."` with **Yes** and **Try again** (persisting across leaving the screen, never claiming the file was saved); after **Yes** it shows `"You told us you saved a copy on <d MMM>."` from `jarvis_memory_file`, and never shows saved if unanswered. The recovery **Save a copy** button after a failed in-place write keeps the file picker unchanged. After **Choose the .txt file** or **Save a copy**, the app remembers that file's content URI (taking persistable read/write permission where offered) and shows **Open my saved file** to reload it without the picker, asking before replacing a differing typed draft; it forgets the saved link only when access is revoked or the file is missing (`SecurityException` / `FileNotFoundException`), otherwise keeps it and says so plainly (`145/40.101`, `145/40.103`). When a remembered file is loaded (kept across leaving the screen and re-attached after restart without overwriting the draft) and changed in the form, **Save changes to the file** is offered only when every known key sits alone on a clean `KEY=value` line and the rewritten text verifies identically to the form values with every other line untouched, re-reads the file before writing and refuses if it changed since loading, and never writes empty `NEO4J_URI=` / `NEO4J_USERNAME=` / `NEO4J_DATABASE=` lines for blank boxes; otherwise it offers only **Save a copy** and says why (`145/40.103`, `145/40.104`). On a failed `"wt"` write it warns the file may be incomplete and keeps **Save a copy** with the full original. An empty or obvious placeholder password (`REDACTED`, `<password>`, or placeholder prose) leaves the Password box empty, focuses it, says `"The password in your file is a placeholder. Type the real one here."`, and is never treated as a password. A **Show** / **Hide** button sits beside the Password box (hidden by default; password keyboard with autocorrect off even when shown). Everything typed, pasted, or loaded is saved as an encrypted draft (debounced off the main thread, flushed on leaving the screen) without replacing a working saved login or flipping the app to signed in until **Test the connection** succeeds or **Save without testing** is pressed (`145/40.102`, `145/40.103`, `145/40.105`). Under the password boxes, only the next step is shown (one main button at a time; buttons disabled while testing; editing any box clears the old result back to untested, `145/40.105`): (1) untested or edited: **Test the connection** with `"If it works, it's saved."` (missing-field messages and password focus kept); (2) connected and set up (or after set-up succeeds): green `"Connected and saved. You're done."` (with node count when known) and only **Done** (goes back like the top back arrow; never navigates by itself); (3) connected and empty: `"Connected and saved. This store is brand new and empty."`, only **Set up memory**, and the `"Set up memory adds the labels…"` note (shown only here); (4) failed: plain cause (`"The user or password was not accepted."`, `"Can't reach the database. Check your internet and the address."`, etc.), the raw error in smaller text (`13 sp`), `"Nothing was saved. What you typed is kept."`, main **Try again**, and a text-style **Save without testing** button that writes only non-blank fields (never erasing an existing saved value or saving a placeholder password) and returns to untested with `"Saved, not tested yet."`; (5) connected to a foreign layout: the existing foreign-layout message and only **Done**. Pasting copes with single-line joined text, extra spaces/prose, `export ` prefixes, `KEY: value`, Markdown backticks/bold/code fences, smart quotes, non-breaking spaces, and quoted passwords containing `=`, `#`, `:`, or spaces, preferring lines that start with the key over prose or comment mentions; a new paste or file clears stale boxes it does not provide and reports filled and missing box names only (never values). Every box stays editable after filling.
  - After Drive (145/40.107): Jarvis cannot see Drive, so it asks "What happened in Drive?" with **I pressed Save** and **It didn't work**, neither highlighted; the second says no copy was recorded, how to sign in to the Drive app, and offers **Open the Drive app** and **Try again**.
  - For dated items in the kept words, Jarvis explicitly shows what reminders were set (moved out of quiet hours, and warning honestly if notifications are off, muted, or scheduling failed — never saying `"Reminder set"` for a past time or failed alarm, and still offering **Stop reminder** when scheduled with notifications off) with **Stop reminder** (never silent); items that arrived from memory or Gemini hand-offs ask **Set a reminder?** with the exact stated time first before arming an alarm (never showing the confirm card without a future stated time). Reminders chosen for plans kept on this phone buzz, pop up (heads-up), play the notification sound, respect Do Not Disturb, and stand apart from the ongoing `"Jarvis active"` notice on their own `"Plan reminders"` channel and group (W55, `145/40.97`); other follow-up notices stay on `"Project follow-ups"`. Per plan, the person picks one of three reminder levels when choosing or changing a reminder (content-sized buttons with a plain one-line meaning; existing reminders become **Once**, D-139, `145/40.98`–`40.99`): **Once** (default: one pop-up, buzz and sound, stays until **Done**, **Stop reminder** or swiped), **Keep until done** (**Done**, **Later (30 min)** confirming the real moved time after tapping, **Stop reminder**; if ignored, at most two more buzzes about 10 and 30 minutes after — always at least 10 minutes apart even after reboot — then quiet; Done, Later, Stop, swipe, delete or change cancels pending repeats), or **Must not miss** (full-screen alarm reusing `FullScreenPersonaAlertActivity` with **Done**, **Later (30 min)** and **Stop reminder**; rings and vibrates at most about one minute via a short `mediaPlayback` foreground service paired with a second exact stop alarm at +60 s, then stays as a silent notification; opening the app from the notification stops the ringing; late alarms after reboot drop to a pop-up instead of full screen; if full-screen alarms are turned off by the system, says so plainly at the moment of choosing, falls back to the pop-up, and opens system settings only on tap). Never rings loud or full-screen during a phone call, car mode/driving, or Do Not Disturb (posts the quiet notification stating plainly why it was held; the alarm channel has no sound and never bypasses Do Not Disturb). No guilt, streak, or `"missed"` wording, and no overdue pile. Respects quiet hours (deferred to end of quiet), silence, Payment mode (retrying at-the-time reminders within 24 h), containment/put-off rules, and lock-screen privacy masking (no plan words on the lock screen, including on full-screen plan alarms, re-checked whenever shown or resumed). After a reboot or phone-off window, a due reminder either rings late (`"Reminder (late)"`) within 24 h or says plainly `"Did not ring: <time>"`. Undated plans show no `"Pick a date"` card. Pending reminders (and pending repeats) are never trimmed by the 30-item history cap. At most one Gemini card sits above the next-step card on Home (extras behind **N more from Gemini**).
- **Keep a plan on this phone (145/40.88, 145/40.91, W46 + W44, D-136):**
  - On **My day** (hidden in Payment mode), content-sized **Keep a plan** (hidden while the result-card box is open, `145/40.95`) and **See kept plans (N)** buttons let anyone keep a plan with its dates and get reminders with **no database, key, email, or model call** (reusing `PhoneFaint`, `GeminiTalkStore`, `GeminiCoachAlarms`, and `DateWords` — zero second store or alarm system; works even with `First piece` off).
  - Dates parse the whole line first (splitting only on newlines or `;`, never commas, and joining time-only lines to the date before them) identically on both the plan box and the Gemini path. Saved rows show and use **only the stored date** (never re-parsing relative words like `"tomorrow 3pm"`).
  - Plans can be seen, changed (words and date, prefilling and preserving stored date and reminder unless changed), have their single reminder stopped (**Stop reminder**, one tap on card and notification, even while notifications are off; W50, `145/40.93`) or set (choosing day-before or at-the-time in plain words with its day, neither on unless tapped; if day-before passed only at-the-time; if both passed none and says the time has passed while still keeping the plan; `145/40.95`, D-138), and deleted (**Delete plan**, inline confirmation, no popup; deleting clears `"words kept"` on the result card). The verdict-card box updates the already-kept item in place instead of making a second one. Re-saving or repeating the same words leaves any active reminder alone. Repeated saves and later database sync deduplicate by normalized words/title and never require a database.
- **Batch 1: Honest Gemini save state, pre-launch reminder asks, and single home Needs you card (`145/40.108`–`40.111`, W59, W60, W57, W65, Agreed 2026-12-25):**
  - **W59:** After Gemini, only **Saved** (real word/title match with `"Found: <name>."`), **Not saved** (only when the app knows: Gemini app cannot connect to Jarvis memory), or **Can't tell** (signed out, not set up, saving setup unverified, offline, unrelated or blank-word memory change, empty baseline, no starting version, or timed out with nothing new arrived yet). Never says `"Gemini did not save it"` when Jarvis cannot know, and `"Your words are saved on this phone."` only when kept. **Can't tell** always offers one next-step button: **Check now** (when Jarvis can read memory), else **Remind me anyway** (when a reminder was asked for), else **Open Gemini** (with a short line saying what to look for).
  - **W60 / W57:** Before leaving for Gemini the first time with an empty box, shows `"Type it here if you want a reminder."` once. When typed words ask for a reminder (`FreeWords.asksForReminder`) or contain a readable date (even without `"remind me"`), tapping **Talk it over with Gemini** saves the words and one offer (with parsed time if any, via `PhoneFaint.parseAllDates`) in app-private storage **before Gemini opens**; shows `"Saved on this phone. You asked for a reminder."` only when the words explicitly asked for a reminder. Survives signed-out/empty memory, restart, and timed-out talks; never arms an alarm without a tap; never offers one already set or answered at/after the ask was created (an older answer never swallows a newer ask with the same words), and suppresses duplicate `AskRemind` offers across all ask statuses. An ask with no readable time is kept and offers **Pick time**. Tapping **Remind me** arms the kept-plan reminder at level **Once** and shows `"Will ring: <time> (Once)"` only if arming succeeded (otherwise shows the alarm error with **Fix**).
  - **W65:** One calm **Needs you** card at the **top** of home (`NeedsYouCard`, above the morning summary, so it is seen without scrolling), showing one item with `"1 other thing needs you"` / `"N other things need you"` opening all remaining items (soonest first; none vanish). Order: **No reminder is set for this** (ahead: **Remind me** / **Pick time**, small **No**, **Not now** when > 1 h left or undated) → **Can't tell** / **Not saved** (W59, only before a reminder is set for the talk) → **Still need it?** (past un-fired asks and coach reminders only: **New time**, small **Done**, **Drop**; **Not now** never hides a past-time reminder) → **Can't alert you** (future coach reminders with an alarm/notification error: **Fix**, **Not now**; never **Done**/**Drop**) → existing small/safe flags (non-blocking permission, free limit reached, questions waiting, items to hand over, memory signed out / not set up, first setup step). **Not now** includes Undo; an ahead reminder ask returns once quietly an hour before (stays visible if < 1 h left). Replaces the separate signed-out top row, duplicate door buttons, and folded bottom line. Silent during an active talk or distress; nothing shown when locked or in Payment mode. No `"missed"`, `"overdue"`, `"failed"`, or `"you forgot"`, and no red.
- **W72: Separate confirmation and memory-save notice after "Remind me" (`145/40.114`, W72 agreed 2026-12-25):**
  - After tapping **Remind me** (or picking a time / new time), a **standalone** confirmation card (`ReminderConfirmCard`) sits at the top of home (never merged with `"Can't tell"`): **`"Will ring: <name>, <time> (Once)"`** only once the phone accepted the alarm, with **Got it** (main, closes quietly) and small **Undo** (cancels the new alarm and restores the exact previous coach item, date, ask, and any alarm that was armed before). If blocked by the phone: **`"Reminder is not set."`** with the calm reason, **Allow**, **Undo** (when an alarm may still be scheduled), and **Got it**.
  - Leading `"remind me (to|about|for|that) "` / `"set a reminder ..."` is stripped from shown reminder names (`ReminderAsk.displayName` for compact titles; `ReminderAsk.stripRemindPrefix` in **See kept plans** keeping all lines and full length), keeping the person's full stored words untouched.
  - The new kept-plan reminder is **not** shown as a second card lower on home; after **Got it**, it stays reachable under **See kept plans (N)** (change, stop, delete).
  - Separately and lower (`MemorySaveNoticeCard`), routed after acting on a reminder for the talk: **`"Your reminder is set. Jarvis can't tell if a note of it was saved to your memory."`** (`"Your reminder is set."` only when an active alarm with no error is currently armed; `"couldn't save"` only when known), with two non-primary buttons: **Set up saving** (opens today's setup steps, survives stopping halfway, carries the setup mark across **Send saved words**, returns to this notice, and says **"Working"** only after a real save) and **Not now** (returns once tomorrow, home only, no sound or notification). No **Check now**, **Keep on phone**, or **Dismiss** on this notice.
  - The bottom typing box (`RedrawBar`) clears only after those exact words are saved on the phone (still visible under **See kept plans**).
- **Heavy moment safeguard (`145/40.116`, numbers approved by the owner 2026-12-25):**
  - On the person's own words (not shared text; note live voice audio reaches the voice provider before any on-device transcript check), stop before any model, memory, chat, task, reminder, or digest write via a single shared gate, keep the words in the input box (background triggers also post a high-priority neutral support notification with `ACTION_DIAL` actions and keep the draft across process death only in app-private `noBackupFilesDir` until consumed/dismissed/used), preserve earlier normal voice turns, and open a full-screen plain-theme screen (large text, scrollable centred column, no media/persona/motion/sound/network): `"That sounds heavy. You don't have to carry it alone."`, filled `"Call <line>, day and night"` (or `"I don't know the help line where you are."` + `"Try 112"` for unknown country), `"Emergency <number>"`, `"Call <name>"` only if a trusted person is set, text `"Not now"`, small `"I didn't mean that"` (clears the bar so it cannot send twice). In voice, stop the model and speak the sentence with device TTS. Call buttons use `ACTION_DIAL` (no permission).
  - `"Not now"` / Back returns with words intact, no follow-up, and pauses persona and coaching nudges/cards for 24 h; user-set reminders still ring.
  - One quiet card asked once on a calm day: `"Who should be one tap away on a hard day?"` with **Choose** (system phone picker, no contacts permission; phone-only storage) / **Not now**, changeable from **Help**. Always-available **Help now** entry in **Help** and **Settings**.
- **Quiet hours safeguard (`145/40.117`):**
  - Inside the app's quiet hours, other app notices stay silent (no sound, vibration, full screen, or overlay).
  - A dated item the person set themself (**Remind me** / picked time) still rings and shows `"That's in your quiet hours. It will still ring."` (adding `"Do Not Disturb may silence it."` when Do Not Disturb is on).
  - Unknown-author items from memory (`CalendarAlarms`, `LeaveAlarms`) with a time inside quiet hours post one silent notification earlier in the day (outside quiet hours, or immediately if too late; re-armed after reboot): `"<title> is in your quiet hours. Should it ring?"` with **Ring it** (records yes on the phone). Without a yes, at its time show a silent notification only; if the time changes, ask again. Typed dates (`FaintAlarms`) and person-set timed reminders (including interrupted ones) still ring. Private items keep lock-screen masking. Outside quiet hours behaviour is unchanged.
- **Speak up stays off (`145/40.118`):**
  - Stored `"speak up: off"` is never flipped back on by updates. Existing installs that ran the earlier reset and currently have it on see one home card once: `"Jarvis can speak on its own. An earlier update may have switched this back on."` with **Turn off** and **Keep on**.
- **Typed reminders (`145/40.123`):**
  - A typed reminder (`TimedReminders` with `aboutId == null`) always posts a high-importance notification on the **Reminders** channel (`PLAN_CHANNEL`, renamed from `"Plan reminders"`, respecting Do Not Disturb and silent mode) whether or not Jarvis also spoke it. Title is the reminder words, no body text, tapping opens Jarvis and dismisses it, with **Done** (dismisses) and **Later** (adds a new reminder 30 min later moved out of quiet hours and replaces the notice silently with `"Will remind you at <time>."`, or the error if it could not be set).
  - Lock screen never shows the reminder words (`"Jarvis reminder"`, or `"Important reminder"` / `"Unlock to see details"` when sensitive).
  - After setting a typed reminder, the chat reply warns `"Notifications are off. This won't ring. Turn them on in your phone's settings."` if app notifications or the **Reminders** channel are off; otherwise it appends `"That's in your quiet hours. It will still ring."` inside quiet hours (with the DND note when DND is on).
- **Swiped or missed typed reminders stay on home (`145/40.124`):**
  - Every typed reminder (`aboutId == null`) with status `SAID` or `MISSED` stays on **My day** inside the single **Needs you** card (never a second card, never trimmed on save, same hiding rules as `NeedsYouCard`: active talk, distress, pause, lock, Payment mode; also shown when `NeedsYouCard` would otherwise be empty). A not-yet-set future reminder (`REMINDER_AHEAD`) still keeps priority above it.
  - Shows a small `"Still to do"` label, the reminder words large (tap to change time inline; adds the new timer first and only then ends the old one, keeping the old one and showing the error if adding fails), `"was 6:00 PM"` / `"was yesterday 6:00 PM"` / `"was Tue 6:00 PM"` / `"was 18 Dec"`, **Done** (main button → `"Done."` + **Undo**), **Later** (30 min with the same quiet-hours rule as the notice's **Later** → `"Will remind you at <time>."`), and small `"Drop"` (`"Dropped."` + **Undo**). Every action also cancels that reminder's phone notice. No red, no word `"late"`, no badge; buttons are sized to content.
  - Multiple reminders show the newest plus `"N more"` (opens rows each with **Done**, **Later**, **Drop**, and tap-to-change-time). Items older than 7 days sit under `"N older"` with **Clear older** (`"Cleared N."` + **Undo**); nothing is removed without a tap. If only older ones exist, they rank last behind other Needs-you items and show just the `"N older"` line. **Undo** restores the previous status without re-ringing or re-posting. Interrupted speech for a typed reminder returns it to `SAID` after the fallback notice (unless the setting is wait, which re-arms). The notice's **Later** also accepts `MISSED`. Not in this change: second rings, next-morning nudges, linked (`aboutId`) reminders, or a dropped-items list.
- **Reminder titles, no lapsed-step Undo on open, and readable filled blue/red buttons (`145/40.125`, Batch A to-dos 1–3, Agreed 2026-12-27):**
  - Typed and spoken reminder titles drop only leading time words followed by `"to "` (when not followed by another time word, keeping ranges like `"Monday to Friday timesheet"` and `"morning to evening fast"`) and unambiguous trailing time words matching the reminder time when known (keeping `"wish mum good morning"`, `"prepare slides for Monday"`, and `"in 2 weeks of leave forms"`). Examples: `"in 1 minute to feed the fish"` → **Feed the fish**, `"at 5pm to call the bank"` → **Call the bank**, `"tomorrow at 9 to call"` → **Call**. Already-saved reminders are left as they are.
  - Opening the app shows no Undo banner for bookkeeping steps such as a lapsed step, and nothing queued for Gemini is removed. Tapping Undo on a real change that can no longer be undone shows **Too late to undo**.
  - Filled blue (`Move to …`) and filled red buttons use `onMove` / `onWarn` text colours so labels stay readable in both light and dark themes.
- **Memory download, password copy status, and password change (`145/40.126`, W63, W64, W68, Agreed 2026-12-27):**
  - The graph export is named **Download all my memory** everywhere (**Your data**, **Memory & data**, **Memory**, Settings search, and the download screen), with the note `"A file of what Jarvis remembers. Jarvis cannot load it back yet. It is not your login."`, and sits in its own **Your memory copy** section on **Memory**, apart from the password.
  - Beside the login, the button is **Save a copy of your password** (also referenced by rewrite fallback messages), with the status line `"Password not saved anywhere else yet."` or `"You said you saved a copy on <d MMM>."`. When there is no login yet (including fresh installs in default Aura sign-in mode), **Had a saved copy?** shows the status line and **Search Drive** (replacing `"Search Drive for file"`), opening the same Drive app/web search dialog (blocked in Payment mode).
  - In **Memory**, only when not in OAuth mode and a database-password login exists, **Connection** shows the password-copy status line and **Save a copy of your password** right beside the login details, and **Your password → Change memory password** opens inline with `"Change it on the database website first, then put the new one here."`, **Open the website**, a masked password box with **Show**/**Hide**, and **Save** (tests before saving; **Save without testing** after a failed test clears only the draft's password and preserves any other draft fields).
- **Done, Undo, and "Ring like an alarm" on saved plans (`145/40.127`, to-do 10 agreed 2026-12-27):**
  - The existing `"Must not miss"` reminder level is renamed **`"Ring like an alarm"`** (keeping the note about calls, driving, and Do Not Disturb, and updating the alarm channel/notification/error wording). When armed and full-screen alarms are allowed, the plan row shows **`"Will ring like an alarm: <time>"`**; when blocked, it shows the pop-up fallback note with **`Allow`**.
  - **Delete plan** acts at once without a confirm dialog and offers **`Deleted: <words>`** **`Undo`** **`Got it`**. **Done** shows on any saved thing with a reminder (future, repeating, muted-but-scheduled, past-unfired, or fired-unanswered), stops the reminder, keeps the plan findable (marked `"Done."`), and offers **`Done.`** **`Undo`** **`Got it`**. **Stop reminder** offers **`Reminder stopped.`** **`Undo`** **`Got it`**.
  - All plan Undo snapshots are persisted as a list in `GeminiTalkStore` (every `DELETED` entry is kept for up to 24 hours or until the person taps **Undo** or **Got it**; up to 20 non-delete entries), so multiple Deletes/Stops/Dones, leaving the screen, and app restarts never lose a live Undo. Deleting, setting/changing a reminder, or a later **Stop**/**Done**/**Later** (including from the notification) drops earlier **Stop**/**Done** Undo entries for that plan, and a non-delete Undo does nothing if the plan no longer exists. Inside **Plans on this phone**, deleted entries stay right where their row was and **Stop**/**Done** Undo sits under that row; when closed, pending Undo rows show on **My day**.
  - **Undo** restores words, date, time, and reminder level (plus pending-talk/ask links when deleting), re-arming only reminders still in the future; if the reminder time passed, it brings the plan back with no reminder and says **`"Back, with no reminder: that time has passed."`**.
  - Under **Coming up** on **My day**, tapping an upcoming typed reminder now labels the cancel button **`Stop reminder`** (replacing **`Undo`**) and holds its Undo outside the composable (`Redraw.stoppedRemUndo`, survives leaving Home while the app runs). Tapping **Undo** re-schedules the exact `PENDING` reminder if still in the future; if its time has passed, it restores the reminder as `MISSED` (no timer, no post) so it stays visible on home under **Still to do**, and only then shows **`"Back, with no reminder: that time has passed."`**.
- **Stop listening while I pay, and Text on a hard day (`145/40.128`, Batch D2 to-dos 11–12, Agreed 2026-12-27):**
  - Replaced all user-facing `"Payment mode"` wording across screens, dialogs, tiles, notices, and errors with **Stop listening while I pay** / **Stopped while paying**. Home's `REDRAW` top row now shows the listening state, the shield (**Stop listening while I pay**), and an outlined 8-tooth **Settings** gear with a hollow centre (shared with `TopBar`).
  - While stopped, **My day**, the dialog, and the ongoing notification answer first whether reminders will ring (`145/40.133`): **"Your reminders will not ring until you tap Start again (they show up after). Not listening or reading the screen."** (with **First piece** on: **"Most reminders will not ring until you tap Start again; leave-now alerts vibrate only and note dates still ring. Not listening or reading the screen."**), with **Start again** (and `+30 min` / `Stay stopped` in the dialog). The dialog's main button is **`15 minutes`** (not **`No timer`**). **Everything**, **Settings**, the Quick Settings tile (`Stop while paying`), and the arc use the same wording.
  - On the hard-day screen (`HeavyMomentScreen`), when a trusted person is set, **Text `<name>`** sits directly under **Call `<name>`**. It opens the phone's messages app (`ACTION_SENDTO`, `smsto:`) with `"Can you call me?"` typed and unsent, never mentions Jarvis, needs no permission, and has no follow-up; if no app opens, it shows `"Couldn't open messages. You can still call."`.
- **Plain waiting words, talking stopped, and empty box hint (`145/40.129`, Batch B to-dos 4–6, 14, Agreed 2026-12-27):**
  - On the home **Needs you** card: **`"1 more reminder"`** / **`"N more reminders"`** and **`"1 older reminder"`** / **`"N older reminders"`**; **`"Drop"`** becomes **`"Not needed"`** (`"Marked not needed."` + **Undo**) and **`"Clear older"`** becomes **`"Older not needed"`** (`"Marked N not needed."` + **Undo**). Other screens keep **`"Drop"`**. **Done** and **Not needed** have **Undo** on every card, including **`"Still need it?"`**. On a saved plan under **`"Still need it?"`**, the button is **`"Stop reminder"`**, then **`"Reminder stopped. The plan is kept."`** + **Undo**.
  - The collapsed other-things button becomes a tappable line in normal readable text colour using kinds and counts only (never saved words), naming every waiting kind with its count (no vague `"and N more"`, `145/40.133`), for example **`"Also waiting: 1 phone setting, 11 not sent to Gemini, 1 question"`**. The save-unknown card (**Can't tell** / **Not saved**) keeps **Not now** and one other action only.
  - Plain wording renames: **`"1 thing not saved to Gemini yet"`** / **`"N things not saved to Gemini yet"`** with button **`"See them"`** (sending is a second tap there); **`"Show N more"`** (replacing `"N more from Gemini"`); **`"A phone setting is off"`** with one truthful line saying what stops (**`"Reminders may not ring…"`** only for Notifications and Battery unrestricted) and button **`"Turn on"`**; **`"Jarvis can't save to your memory yet."`** with button **`"Set up saving"`**; **`"Hand over"`** → **`"Send to Gemini"`** (in `OrbPanel`, `HandoverPane`, `Breadcrumb`, `ReviewFlow`, `SettingsHubs`, `GeminiHandOff`, `AndroidProactive`, `GeminiSteps`; `LivingShell` left unchanged because another branch owns it); **`"See kept plans (N)"`** → **`"Your plans (N)"`**.
  - When talking stops because of a limit/key/model problem: **`"I can't talk right now. Reminders still work: type \"remind me at 5pm to call\"."`**, button **`"Type a reminder"`** (focuses the bottom box), small **`"More"`** (opens the key screen), and **`"Help now"`** stays visible — no `"API keys"` or `"Gemini key"` wording on the way.
  - Empty bottom input box hint reads **`"remind me at 5pm"`** (`145/40.133`).
- **One short Settings page (`145/40.132`, Batch G to-do 16, Agreed 2026-12-27):**
  - Top of **Settings** keeps **Stop listening while I pay**, **Help now**, and **Trusted person** (opens the phone picker to set or change; remove stays in **Help**) always visible, followed by one **Fix** line only when a setup step needs attention (extra expired steps expand inline under **Show N more** so every **Fix** link still lands).
  - Below that sit six plain rows with no **Advanced** label: **Quiet** (inline silence buttons plus tap header → `jarvis` for quiet hours, my day, and weekly review), **Voice** (`talking`), **Reminders** (`permissions`, live notification/battery summary), **My memory and password** (`memory` directly, so password copy, password change, **Download all my memory**, and **Your data & privacy** are reached without a fixer section), **Looks** (`appearance`), and **Help** (`help`).
  - Technical rows (including **Something is not working** with Settings search, **First piece**, permissions, self-check, run setup again, API keys, models, usage, logs, memory, Gemini and accounts, Gemini automation, Google Home wake, diagnostics, languages, and appearance) sit inside **Help** under a collapsed **For whoever is fixing this** section (`rememberSaveable`, kept across Back by `kept.SaveableStateProvider("help")` in `MainActivity`). **Your data & privacy** (`privacy`) sits directly under **My memory and password** (`MemoryScreen`), outside the fixer section. Nothing is removed, `set-advanced` and all sub-pages stay intact, and **SetupRepairScreen** / Settings search drop the **Advanced** label.
- **Next-morning bill note and linked reminders stay on home (`145/40.130`, Batch E to-dos 13 and 22, Agreed 2026-12-27):**
  - After setting a reminder (typed or saved-plan confirmation card) whose words contain a whole word `pay`, `bill`, `fee`, `rent`, `recharge`, `EMI`, `instalment`, `installment`, `premium`, `renew`, or `renewal`: asks **`"If it isn't done, remind you once more the next morning?"`** with **`"Yes, once"`** / **`"No"`**. No answer means No; the reminder is already set. Not asked during an active talk, heavy moment, 24 h heavy-moment pause, or when notifications are off.
  - Choosing **`"Yes, once"`** schedules one silent notice on the **Quiet** channel for 9:00 AM the morning after it last rang (pushed after quiet hours), only if still unanswered: **`"You asked for one more reminder: <words>"`** with **`Done`** / **`Later`**. Sent at most once per bill across every **Later** and time change; **Done**, **Not needed**, **Stop reminder**, or **Delete** cancels it, and **Undo** brings it back. Survives restart, reboot, app update, and clock/zone changes. Never posted in quiet hours, silence, Payment mode, or the 24 h heavy-moment pause (deferred until clear). Lock screen shows **`"Jarvis reminder"`** only (no bill words, no **Done** while locked).
  - A swiped or missed reminder tied to a saved plan — whether a linked `TimedReminders.Reminder` (`aboutId != null`) or a fired/missed saved-plan `CoachItem` — stays on **My day** inside the single **Needs you** card like a typed reminder, with no new notice and no duplicate lower card. Fired saved-plan items show **`"Still to do"`** and `"was <time>"` (never `"Did not ring"`).
- **Plain typed requests and keeping words when talk is down (`145/40.131`, Batch F to-dos 15, 23, Agreed 2026-12-27):**
  - Whole-message plain requests handled in `JarvisViewModel.sendText` right after the heavy-moment check (and after saving the person's exact words to chat): stopping a reminder (`"stop the dentist reminder"`), deleting a typed reminder or saved plan (`"delete that"`), checking save status (`"did it save"`), opening password change (`"change my password"`), and stopping listening while paying (`"stop while I pay"`).
  - Nothing runs without a tap and no network is needed. Stopping and deleting search typed reminders and saved plans; an exact match shows one button naming the thing (for example **`"Delete: Dentist, Tue 3pm"`** or **`"Stop: Dentist, Tue 3pm"`**) beside **`"No, send what I typed"`** (`145/40.133`: truthful because it calls `sendTextNormal` to send the exact words to talk/memory when available, or saves locally when talk is down). Multiple matches show **`"Which one?"`** with up to three options, **`"None of these"`**, and **`"No, send what I typed"`**. No match falls through to today's normal talk behaviour. Confirming stop or delete keeps Undo (typed reminders use `Redraw.stoppedRemUndo` on **My day** and `PlainResultUndoCard` inside **Coach**/**CoachBox**; saved plans use persisted `GeminiTalkStore.planUndos`).
  - While talking is unavailable (missing API key, offline without a network, or a failed request), typed words that are not a command stay saved in the phone chat and say **`"Saved on this phone."`** alongside the plain reason.
- **Plain Memory page, payment reminder line, waiting summary, and home card stacking (`145/40.133`):**
  - **Memory** (`MemoryPageScreen`) shows only plain top items: whether memory works, the password-copy line and **Save a copy of your password**, **Change memory password**, **Download all my memory**, **Your data & privacy**, and a Fix line only when something is broken. Database address, user/database ids, MCP URL, **Check connection**, **Verify MCP**, sign-in rows, **Open Neo4j Aura**, and setup steps sit behind one collapsed **For whoever is fixing this** section (kept open on Back via `kept.SaveableStateProvider("memory")` in `MainActivity`; nothing removed).
  - On **Home** (`CoachHomePane`), at most one extra question card shows at a time (speaking on its own before trusted person), and the trusted-person card is deferred while a reminder card (`REMINDER_AHEAD`, `STILL_TO_DO`, `REMINDER_PASSED`, `CANT_ALERT`, or `ReminderConfirmCard`) is showing; neither card is ever dropped.
- **Trial: speak first when locked (`145/40.134`, T1, owner yes 2026-12-27):**
  - On **Settings → Voice**, one row **`"Trial: speak first when locked"`** opens a small card with **`"Start in 2 minutes"`**, **`"Start in 1 hour"`**, then **`"Now lock the phone and leave it."`**, a **`Cancel`**, and plain-line results of past runs (kept on this phone only).
  - Works offline with no network and no model call (chimes, asks `"Can you talk?"` on media volume, listens offline for yes / no / later, repeats what it heard, asks once more after `"I did not catch that."`, then records `"no answer"`). Never logs or stores audio or heard words beyond yes / no / later.
  - Posts honest notices for an ongoing waiting trial, if the service stopped before firing, or if media volume was 0. Held during Payment mode, calls, or Do Not Disturb.
- **Honest listening and one abilities list (`145/40.136`, V1, ADR-046):**
  - The header says **● Listening** whenever the microphone is live — during any active talk (even if the speech file is missing or wake listening is resting), or when the listener service is alive, the offline speech file is present and loaded, microphone permission is granted, and the microphone is actually recording. Otherwise it shows **Starting…** (while loading/opening), **Paused briefly** (while speaking, running the locked trial, or handing off), **Ready** (when set up for talks only), **Getting my hearing** (while downloading), or **Not listening**.
  - On **Settings → Voice**, **Active** / **Always listening** are not ticked when the phone cannot hear; the mode text reports the real state, and the speech model row shows ready, download progress, download failure, load failure, or missing with the right network note.
  - On the **Trial: speak first when locked** card, the Start buttons are disabled whenever the trial cannot run; the card states why right there and offers the one fix button (microphone permission, notifications permission, speech file download, media volume, or leaving payment pause).
  - On **Home**, when listening is not off (and not paused for paying) and the phone cannot hear yet, one card says **"I can't hear you yet"** with the plain reason and one button that fixes it (asking directly for the exact Android permission when one is missing, and recreating a dead listener on **Restart**). When all is well, loading, or briefly paused on purpose, nothing extra shows.
  - Opening the app on unmetered Wi-Fi with listening not off and the speech file missing starts the download once (no loops; retry on next app open or button). On mobile or metered data it does not start automatically and asks with one tap.
  - State announcements (**"I can't hear you yet."**, **"Getting my hearing."**, **"I can hear you now."** only once recording starts outside a talk, and failure text) are spoken with the system voice through existing quiet/payment/call/Do Not Disturb holds, never over a live/launching talk or busy voice, and repeat only when the cause changes. When media volume is 0, the phone vibrates and shows the message instead. If the listener stops unexpectedly while it should be on, it alerts once per cause with a notification (and speech if allowed).
- **Coach speaks first (`145/40.137`, slice 1):**
  - On **Settings → Voice** (under **Listening mode**), one switch **`"Coach speaks first"`**, ON by default, written in plain words (no other new settings). On: reads due reminders aloud even when the phone is locked and listens offline for an answer (`done`, `later`, `not today`, `drop it`, `undo`, `repeat`, `quiet`, `coach off`). Off: reminders arrive as notifications instead; saying or typing `"coach on"` (or flipping the switch back on) re-enables it.
  - Private reminders ask `"Something private is due. Is it okay to say it here?"` first and show only `"Something private is due"` on the lock screen until answered yes.
  - After a phone restart or app update while reminders wait and the coach cannot resume by itself, a ringing notification says `"Tap once so the coach can speak"`.
- **Gemini API keys table (`145/40.140`):**
  - On **API keys**, the **Gemini** tab leads with one table-like block with one row per account (bucket = Google email, reusing the shared `googleEmails()` list from setup and **Gemini and accounts**), a summary line (`"1 of 4 accounts has a working key"`), and a header **`"Add an account"`** button offering Android's Google account chooser (`AccountManager.newChooseAccountIntent` for `com.google`, no permission, never reading browser emails) plus a **type it** alternative.
  - Each row shows the full readable email (never truncated), plain-word status (**"Working"**, **"Out of credit"**, **"Refused"**, **"Resting until `<time>`"**, **"Not tested"**, **"No key yet"**), only the last 4 characters of the key, and content-sized actions: **`"Get key"`** (opens AI Studio API keys via the existing `authuser=<email>` link helper), **`"Paste key"`** (saves to that row from clipboard or a field, then tests immediately and updates status), and for rows with a key **`"New key for <email>"`** (never an unnamed `"Replace"`), **`"Test"`**, and **`"Remove"`** (deletes only the key and keeps the email row).
  - Returning from AI Studio with a key-like value on the clipboard (outside Payment mode) offers **`"Paste this key for <email>?"`** and never pastes without a tap.
  - Existing stored keys without an email appear as **`"Email not set"`** with **`"Set email"`** so no stored key is ever lost.
  - Everything else on the Gemini tab sits below inside a collapsed **Other Gemini details** section. Other provider tabs are unchanged.
- **Constant in-app memory sign-in bar (`145/40.141`, ADR-051):**
  - While memory is not signed in (`!neo4jConfigured`), a bar reading **`"Not signed in to your memory."`** with a **`"Sign in"`** button (opens the sign-in page, which offers both "Sign in with Aura" and "Database password"; owner, 2026-12-27) stays pinned at the top of the main screen and every other app screen (including the key setup screen).
  - It cannot be dismissed or snoozed and disappears once signed in. No trial, no countdown, no lock-out, no notifications, and nothing over other apps.
  - Setup choices no longer present staying local as permanent (`"Skip Gemini: use only this phone"` → `"Skip Gemini for now"`), and the duplicate dismissible `"Memory is signed out."` home card is removed.

- **Hand-over account, every screen (owner, 2026-12-27; 145/40.142):** a one-line row at the top reads "Hand-over: <email>" or "Hand-over account: not set", with a content-sized Change / Set dropdown: the saved accounts, "Add a Google account", "Type an email". The same row has a persona dropdown showing the persona on stage; picking one switches at once; each has a Play button that speaks a short AI-written greeting as that persona (a plain stock line, with the reason on screen, when no model answers; nothing while paused for payment). Each saved account has Remove, which asks first and only makes Jarvis forget it (keys are kept).
- **When a moment has passed (`145/40.145`, ADR-052, slices 1 & 2 of `docs/design-v2/29-when-a-moment-passes.md`):**
  - Past meals (e.g. last evening's dinner/soup after dinner time or past midnight) and passed moment-only reminders leave the Home card, the `"Still to do"` reminder card (Done / Later / Not needed), the greeting, and spoken retries/coach context without rewriting stored data.
  - A date the person only chose leaves the card quietly after the day ends (3 am, or when marked ended for bed) and stays on **To do** without `"Overdue"`. `"Overdue"` appears only on firm/owed items (bills, money, forms, medicine, firm dates).
  - The greeting says `"Late one."` before 3 am and `"Late night."` from 3:00–4:59 — never `"Morning."` at night. `"Nothing needs you now."` appears only when no overdue firm bill, due medicine dose, or unanswered owed reminder remains.
  - On `NextStepCard`, `"kept under Maybe later."` (plus `"comes back tomorrow."` and `"moved to Waiting for."`) names the moved item, only appears if the action did not return `NOT_SAVED`, and has a **Got it** button so it never sits namelessly beneath another item.
