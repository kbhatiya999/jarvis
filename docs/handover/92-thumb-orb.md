# 92 One thumb: the orb and the arc (owner, 2026-12-14)

The owner wants to move everywhere with one thumb, one hand, and have it feel amazing, after plans 88 to 91 failed on reach, hidden
gestures and clashes. The design was argued with the owner's GTD and PARA reviewers and drawn before any code; it is saved in the
owner's words in [the requirements](../ui-design/requirements.md). Right thumb. Built in stages: stage 1 is the orb, the arc and back;
stage 2 is ring 3, the forward-only In-Tray, Reflect → Projects and the PARA changes.

## 92/1.1 The orb

`ThumbOrb.kt` `ThumbOrbLayer`, drawn by `LivingShell` while `BARE` is on (it replaces the dock and the strip's mic and capture): a 58 dp gold ring two thirds across the bottom (80 % when unfolded), above the system gesture bar so Android's own Home and Back swipes stay untouched. Tap talks (`rememberWakeButton`); a second tap within 260 ms searches instead (`LivingRoute.Search`), so a tap waits 260 ms; hold for 450 ms captures; slide up opens the arc; slide down goes back; slide sideways moves along. The orb grows on a bouncy spring and leans a little toward the thumb; every step ticks (`CLOCK_TICK`), landing and capture thud (`LONG_PRESS`). Pages end with `PILL_ROOM` (96 dp) so their last row scrolls clear of it.

## 92/1.2 The arc, rings 1 and 2

Sliding up dims the screen and stands ring 1 round the thumb (150 dp, from just past straight left round to a little right of straight up, so five chips never touch): Engage, Clarify (In-Tray count), Reflect (stalled projects count), PARA, Jarvis. Past 196 dp the hovered sector's places stand on ring 2 (240 dp): Engage: Next, Waiting, Checklists, Week, Month; Clarify: In-Tray, Gemini changes, Sync queue; Reflect: Weekly review, Horizons, Day plan, Journal; PARA: the four pillars; Jarvis: Chat, Search, Settings, Sources. The top line says where a release lands. Releasing on ring 2 goes there; on ring 1, to the place last used in that sector (else its first); within 56 dp of the orb, nowhere (cancel). Pages go through `JarvisViewModel.showPage`, places through `host.open`. Built in `LivingShell` as `orbSectors`. Ring 3 (contexts, Horizons levels, recent folders) is stage 2.

## 92/1.3 Sideways and back answer the screen in front

`OrbScreen` / `OrbAnswers`: the screen in front says what sideways and back mean. Calendar: sideways moves the day, one per 34 dp (lift the thumb 70 dp while moving for weeks, 140 dp for months, never before today), and shows the day big above the thumb; back goes from Week or Month to the Day, then from another day to today. Engage and PARA (`SwipePages`, `along = true`): sideways steps through the pages, back returns to the first. When the screen has nothing to step back to, the shell does: a page goes back, any other screen goes to Today.

## 92/1.4 The 91 swipes and navigator retire

The whole-page Day swipes (91/2.1) and the swipe-down navigator (91/2.2) are deleted: gestures that start anywhere fought scrolling and row taps, and the arc reaches every place the navigator did. Back on a Week or Month page still returns to the Day.

## 92/2.1 Ring 3: scrub lists

Ring 3 (`ThumbOrb.kt`, `ArcItem.subs`): resting 400 ms on a ring 2 place that has a list opens it as a column of chips just outside that
place, first entry lowest. Up and down scrub it (one entry per 30 dp, a tick each), letting go lands there, sliding back into ring 1 lets go
of the list. Lists (built in `LivingShell.kt`): Engage › Next has the contexts (page ask `Next:<context>`), Reflect › Horizons has H5 to H1
(page ask `H<n>`, which opens that level and folds the rest), and each PARA pillar has its folders opened most recently (page ask
`Folder:<id>`; the phone keeps the last 12 opened in `RecentFolders`, `ThumbPages.kt`). A place with a list shows `›` after its name.

## 92/2.2 In-Tray by thumb, forward only

In-Tray (`InTrayPane`, `HorizonsPane.kt`): "Do it now · under 2 min" is the first and widest choice, then Next Action, Calendar, Waiting
For and Project + action. Forward only: the orb's sideways does nothing on this screen, and down steps out of a sub-step to the choices; from
the choices it leaves the In-Tray. Items still leave one at a time with no skip.

## 92/2.3 Reflect: Projects and Someday pages

Two new routes under Reflect (`LivingRoute.Projects`, `LivingRoute.Someday`; both in the Horizons workspace), drawn in `ThumbPages.kt`.
Projects is every active GTD project in one flat list: ★ toggles Focus, a stalled one says so in amber and has "+ Next action", one with no
folder has "Add note" (which creates its PARA folder, as on Horizons). The filters (All, ★ Focus, Stalled) sit at the bottom, by the thumb.
"+ Next action" captures "<project>: next action: <text>" to the In-Tray rather than writing a task directly: there is no phone action
that adds a task to a project yet. Someday lists Someday / Maybe on its own. Reflect's ring 2 is now Weekly review, Projects, Horizons,
Someday, Day plan, Journal.

## 92/2.4 PARA by thumb

PARA (`ParaPane.kt`): a "Search all four" bar sits bottom left, beside the orb (it opens Search; double-tap on the orb does the same).
The Projects page's search card is hidden while `BARE` is on. Every folder opened is recorded for ring 3; a `Folder:<id>` ask opens its
pillar's page and the folder. Move and Complete & Extract are unchanged (the folder sheet and the Move button).

## 92/2.5 Engage by thumb: contexts and row swipes

Engage (`EngagePane.kt`): on Next, the orb's sideways walks the contexts (All, then each) with the name shown big; on Waiting and
Checklists it steps the pages. Down clears the context, then goes back to Next. Each next action follows the thumb sideways
(`Modifier.thumbSwipe`, `ThumbPages.kt`): past 96 dp right it is done, past 96 dp left it opens `GtdChoicesSheet` (Tickler date, Someday,
Waiting for, Calendar date, or keep it on its list). There is no snooze anywhere on this path.

## 92/2.6 Today offers "Plan tomorrow?"

From 18:00, Today (`CalendarPane.kt`) shows "Plan tomorrow?" with Show tomorrow / Not now; either answer hides it for that date (key
`plan_tomorrow_<date>` in the `orb` prefs). Show tomorrow selects tomorrow's day: its hard landscape only, no to-do list.

Not built yet from the agreed stage 2: the arc on an unfolded Fold. A direct "add a next
action to this project" phone action (2.3 uses the In-Tray instead).

## 92/3.1 Weekly review as a stepper with live views

`ReviewStepper.kt`; `WeeklyReviewPane` (in `HorizonsPane.kt`) now just shows it. GTD's eleven steps, one at a time: Get clear (mind sweep
with the usual prompts, In-Tray to zero with Clarify now), Get current (last week's calendar, next two weeks, next actions by context
with the row swipes, waiting for, Projects, Areas of focus with Reviewed, checklists), Get creative (Someday / Maybe, be creative and
Finish). Each step shows the real list, read live; the calendar steps and the last step can capture to the In-Tray. Projects and Someday
are the Reflect pages drawn without their titles (`embedded = true`). The step is kept per ISO week in the `orb` prefs, so leaving to
clarify and coming back resumes it; Finish clears it. Back, Next and eleven tappable dots sit at the bottom; the orb's sideways moves
between steps and down leaves the review. "Finish · Gemini records it" calls `startPlanWeek` (Gemini records the review and plans the
week). "Jarvis's checks" shows the old three-stage `ReviewPane` (decisions, gaps, stale items, audit) with its Gemini hand-offs: a
hand-off button may not live in the stepper (`HandOffOnlyInGeminiTabGuardTest`).

## 92/3.2 The orb sits higher, and you can move it

`ThumbOrb.kt`: the default spot is 88 dp above the gesture bar (`ORB_LIFT`, was 18 dp), under the thumb tip rather than its joint;
`PILL_ROOM` grew from 96 to 160 dp so lists still end clear of it, and PARA's search bar rose to sit beside it. Hold now waits for the
release: let go without moving and it captures as before; keep holding and drag, and the orb follows the thumb and stays where it is let
go (a tick when the move starts, a buzz when it lands). The spot is an offset from the default, in dp, kept in the `orb` prefs (`OrbSpot`),
held on screen (8 dp from each side, up to half the screen high, down to 10 dp from the gesture bar). Settings (`LivingSettingsSheet.kt`)
says how to move it and shows "Put it back" once it has moved.

## 92/3.3 The arc locks its sector past ring 1

`ThumbOrb.kt` `arcMove`: a sector is picked only while the thumb is within ring 1 (its radius plus 12 dp). Beyond that it stays locked
until the thumb comes back in, so a sideways slide out to a far place cannot change sector. The owner hit this: Reflect › Weekly review
(the far left of Reflect's places) landed on Clarify › In-Tray, because the path crossed Clarify's chip on the way. Checked on the phone.

## 92/3.4 A rail under the orb for moving along

Replaced by 3.5 (an orbit arc). The owner asked for it: a sideways slide on the orb that started a little upward opened the arc by mistake. `ThumbOrb.kt` draws a thin
line in the gap between the orb and the gesture bar (26 dp up, 28 dp in from each edge, 44 dp tall to touch), only while the screen in
front answers "along" (`OrbScreen.along`, now Compose state so the rail appears and goes with it). Sliding on it steps exactly like the
orb's sideways (one step per 34 dp, lifting the thumb for weeks then months on Calendar) with a green knob under the thumb and the big
label centred above; a tap on its left or right half steps once and flashes the label. The orb keeps its own sideways too. Checked on the
phone: two steps to Wed Dec 16, a tap left back to Tue Dec 15.

## 92/3.5 The rail becomes an orbit, edge to edge through the orb

Replaced by 3.7 (a second orb); the orbit code (`OrbitGeom`, `OrbitState`, `orbitCatch`) is gone. The owner asked for a line from the left edge to the right edge that follows a stretched thumb, in place of the straight rail (3.4's
straight line is gone). `ThumbOrb.kt`: `OrbitGeom.through` makes a circle centred 20 dp past the right edge, below the screen, that
passes through the orb and meets the left edge 77 dp lower, so the arc rises gently from left to right like a thumb's sweep. It follows
the orb when the orb is moved. `ThumbOrbLayer` draws it (only while the screen moves along) with a green knob and the big label while in
use. The touch is caught by `Modifier.orbitCatch` on the shell's root, on the first pass: a slide starting within 22 dp of the line (not
on the orb) that goes sideways is taken and steps (34 dp a step; lifting above the line gives weeks, then months); a tap or an up-and-down
drag there is left to the screen beneath, so rows under the line still work. 3.4's tap-a-half-to-step is gone with it. Drawn on the
phone, through the orb from edge to edge; the slide was checked on the phone after 3.6 (two steps, Tue Dec 15 then Wed Dec 16).

## 92/3.6 The orbit runs clear of the orb

Replaced by 3.7 with the orbit. The owner asked to keep the orb and the orbit apart, with the orbit a little further out by default. `OrbitGeom.through` (`ThumbOrb.kt`)
now passes 64 dp above the orb's centre (`ORBIT_GAP`; the orb's radius is 29 dp, so about 35 dp of clear space) instead of through it,
and still meets the left edge 77 dp lower than that point. It follows the orb when the orb is moved. Taps under the line still reach the
screen, and a touch on the orb is never taken by the orbit.

## 92/3.7 A second orb for moving along

Replaced by 3.9 (the orbit); the green orb is gone.

The owner asked to remove the orbit and give moving along an orb of its own. `ThumbOrbLayer` (`ThumbOrb.kt`) draws a smaller green orb
(46 dp, `SIDE_ORB`, marked ‹ ›) 120 dp left of the main orb's centre (`SIDE_GAP`, kept 12 dp off the left edge), at the same height, so it
follows the main orb when that is moved. It shows only on screens that move along (`OrbScreen.along` set) and hides while the arc is
open. Dragging it sideways steps (one per 34 dp; lifting the thumb gives weeks, then months on Calendar) with the big label centred
above; a tap on its left or right half steps once and shows the label briefly. The main orb's own sideways still works. Seen on the phone
in the owner's hands: lifted to months, it reached Tue, Feb 16, 2027.

## 92/3.8 The green orb moves, follows the thumb's sweep, and alone moves along

Replaced by 3.9 (the orbit); the green orb is gone.

The owner found the green orb awkwardly placed, asked why it could not be moved, and why it took a straight sideways slide rather than
the hand's natural motion. `ThumbOrb.kt`:
- **Main orb:** sideways does nothing now (`OrbMode.ALONG` is a dead mode); moving along is the green orb's alone. Its hold-then-drag move
  now adds up the thumb's movement (`positionChange`), so the orb no longer fights its own offset while it moves.
- **Default spot:** 84 dp left of and 96 dp above the main orb's centre (`SIDE_DX`, `SIDE_DY`), on the thumb's sweep, following the main
  orb when that moves.
- **Movable:** hold until it buzzes, then drag; it stays where it is let go, kept on screen and below the top 80 dp. Kept in the `orb`
  prefs as `side_dx`/`side_dy` (`OrbSpot`, which now holds both orbs); Settings' "Put it back" resets both.
- **Natural sweep:** steps are counted by how far the thumb sweeps around its pivot, taken as 24 dp past the right edge and 120 dp below
  the bottom: sweeping clockwise on screen (up or right from the orb) moves forward, the other way back, one step per 34 dp of sweep.
  Stretching the thumb further from the pivot gives weeks (70 dp), then months (140 dp). A tap on its left or right half still steps once.
Drawn on the phone in its new spot; the sweep and the move are not yet checked there (the owner left the app during the test).

## 92/3.9 The orbit again, moved and resized with two fingers

The owner asked to go back to the orbit and replace the green orb (3.7, 3.8, now gone): a line that can run from the left edge or the
bottom edge to the right edge, move anywhere, and grow or shrink with two fingers; the main orb moves as before.
- **Shape (`Orbit`, `ThumbOrb.kt`):** the top half of a circle. `Orbit.clamp` keeps its centre at or past the right edge, so it always
  meets the right edge on screen; a circle too small to reach the left edge is held low enough to start at the bottom edge. Radius from
  150 dp to 1.6 screen heights; the right end from 80 dp below the top to 40 dp above the bottom.
- **Default:** as 3.6, 64 dp above the orb and following it. Once moved it stays put, saved in the `orb` prefs (`OrbSpot.saveOrbit`);
  Settings › "Orb and orbit" › "Put it back" resets both.
- **One finger (`Modifier.orbitCatch`, on the shell's root):** a slide starting within 24 dp of the line and going along it steps, one
  per 34 dp, clockwise forward; pulled out past the line it gives weeks, then months. A tap or a drag across the line goes to the screen.
- **Two fingers:** both within 48 dp of the line move it and pinch it, about the point between the fingers.
- The orbit shows, and takes touches, only on screens that move along (`OrbScreen.along`). The main orb's sideways stays off (3.8).

## 92/3.10 Two fingers scale and rotate the orbit; hold and drag moves it

Changed the orbit's gestures and dropped the top-half limit (`ThumbOrb.kt`, `LivingSettingsSheet.kt`):
- **Whole circle (`Orbit`, `ThumbOrbLayer`):** drawn with `drawCircle` (clipped by the screen) and hit-tested with `abs(|p - c| - r)`
  with no `p.y > c.y` cut-off, so the line can be tilted anywhere. `Orbit.clamp` keeps the radius in 150 dp to 1.6 screen heights,
  keeps `c` at or past the right edge (`c.x >= w`) or at or below the bottom edge (`c.y >= h`) so the screen always shows an
  edge-to-edge arc, and keeps part of the circle inside a safe screen inset (56 dp from sides and bottom, 96 dp from top). Default
  (`Orbit.through`) and saved format (`OrbSpot`) are unchanged.
- **One-finger hold-then-drag (`Modifier.orbitCatch`):** holding within 24 dp of the line for ~350 ms (shorter than
  `longPressTimeoutMillis`, via `withTimeoutOrNull`) buzzes and consumes all later events of the gesture so the screen underneath
  never clicks, long-presses or scrolls. Dragging past `touchSlop` ticks and moves the orbit continuously, then saves and buzzes on
  release; lifting without dragging does nothing. Sliding along the line before the hold fires still steps as in 3.9 (with angle wrap
  fixed across `±π`); a tap or a drag across still goes to the screen beneath.
- **Two fingers:** both within 48 dp of the line pinch to scale and twist to rotate the circle around their midpoint (`calculateZoom`,
  `calculateRotation`, `calculateCentroid`), with no two-finger panning.
- **Settings (`LivingSettingsSheet.kt`):** "Orb and orbit" help text updated for hold-and-drag and two-finger resize/rotate.

## 92/3.11 Sideways on the orb again; the orbit stays with the orb

The owner asked for both. `ThumbOrb.kt`: sliding the orb sideways moves along again (one step per 34 dp, lifting for weeks then months),
undoing 3.8. A moved orbit is now kept relative to the orb (`orbit_ox`, `orbit_oy`, `orbit_rr` in the `orb` prefs), so it travels with
the orb and stays draggable, resizable and rotatable; `Orbit.clamp` still keeps it in view, so near a screen edge the gap to the orb can
shrink. A position saved by 3.9 or 3.10 is not carried over: the line starts at its default.

## 92/3.12 The arc fits itself around the orb

The owner saw places cut off with the orb moved. `ThumbOrb.kt`: the fixed ring angles are replaced by `fan`, which takes the widest run
of angles where a chip stays on screen from where the orb is, nearest the usual up-and-left fan, and spreads the places over at most 120°
(ring 1) or 92° (ring 2), first place leftmost. Picking uses the same angles (`nearest`), and `centredAt` keeps every chip inside the
screen.

## 92/3.13 Sideways is a flat slide; the arc keeps clear of it

Heading for a low place on the arc read as moving along. `ThumbOrb.kt`: the direction is read at twice the touch slop; only a slide
within 20° of flat (`FLAT_DEG`), on a screen that moves along, moves along; steeper is the arc (up) or back (down). `fan` keeps places
between 20° and 160° (ring 1 is 162 dp out, chips to 40 dp from the sides, so five do not overlap). With the orb against a side edge they do not fit there, and it falls back to any on-screen angle, so some can sit
level with or below the orb.

## 92/3.14 The orbit stays under the finger while dragged

The owner saw it move at random. A drag on the phone showed it lagging the finger sideways: `Orbit.clamp` forced the centre to the right
of or below the screen and snapped between the two. That rule is gone (`ThumbOrb.kt`): the line goes wherever it is dragged, and the
point grabbed stays under the finger. So a small circle left in the middle of the screen now shows whole.

## 92/3.15 The orbit can be dragged above the orb

The owner could not. Two causes. The line was drawn as a full circle (3.10), so its lower side hung down past the orb wherever it was
dragged; and `Orbit.clamp` pushed a high line back down. Now (`ThumbOrb.kt`) only the top half is drawn and touched, turned by a saved
`orbit_tilt` that the two-finger twist changes, and `clamp` moves the line only when none of it is on screen. A small or moved circle
can end in mid-air instead of at a screen edge. Also: the one-finger grab band is 32 dp and the orb's dead zone 31 dp; the orbit's
touches are measured from the shell's own origin (`LivingShell.kt`); it is re-read from prefs only on a reset; and Calendar's pinch
(`SwipePages.kt`) ignores fingers the orbit has taken.

## 92/3.16 The orb can be dragged again

In `ThumbOrb.kt`'s orb `pointerInput` gesture, `ch.consume()` ran before `ch.positionChange()`, so since `92/3.8` `positionChange()` always returned `Offset.Zero` and `dragPx` stayed zero while dragging. The delta is now read before `ch.consume()`, and `pointerInput` sits before the orb's `graphicsLayer` (`grow`/`stretch`) so `dragPx` tracks the thumb 1:1 as the orb's `.offset` moves. The other pointer gestures in `living/` (`orbitCatch` in `ThumbOrb.kt`, `pinchSteps` in `SwipePages.kt`, and `thumbSwipe` in `ThumbPages.kt`) already read their deltas or zoom/rotation before consuming.

## 92/3.17 No text popup when holding the orbit line

Holding the line over text also long-pressed the text, showing Copy / Select all: a still finger sends no events for `orbitCatch` to
consume, and the text's long press (about 400 ms) fires anyway. Now a touch that starts on the line sets `OrbitState.onLine`, and the
shell's `ViewConfiguration` (`LivingShell.kt`) gives everything under it a 60 s long-press time until the next touch.

## 92/3.18 A live-design collage of every screen

The owner asked for a dated collage of each screen, kept in the repo, as the live design. `scripts/design-collage.sh` (with the Pillow helper
`scripts/design-collage.py`) opens 51 screens and pages on the phone with `am start --es open <screen>[:<Page>]` (read-only; no taps), checks
before every shot that the app is in front, the screen is awake and no call is on, crops the status bar and writes one labelled collage
named `YYYY-MM-DD-HHMM.png` into `docs/ui-design/live/`, plus a `README.md` there that lists the collages newest first. Both are ignored by
that folder's own `.gitignore`: the screens show private tasks and accounts and the repository is public, so only the script is committed.
To make `--es open` reach pages, `MainActivity.kt` takes `screen:Page` (it calls `vm.showPage`) and `LivingShell.kt` maps `projects`,
`someday`, `search`, `reference`, `handover`, `dayplan` and `coach`. Not captured: sheets, overlays, and screens for one project, area or item.
Run it with `bash scripts/design-collage.sh`.

## 92/3.19 Trail at the top of every page; no automatic keyboard; new line key

The owner found pages with no title, a keyboard that opened by itself on Search, and a send key on text fields.
- **Trail (`Breadcrumb.kt`, `LivingShell.kt`):** a row above every page (bare shell) says where you are in the arc's own names: `Today`,
  `Engage › Next`, `Clarify › In-Tray`, `Reflect › Weekly review › 4 of 11 · Projects`, `PARA › Archive`, `Jarvis › Search`. `trailOf`
  maps the route; `SwipePages` and `ReviewStepper` tell it the page and the step through `CrumbAnswers`. An earlier name (Reflect) goes to
  that sector's first place when tapped.
- **No automatic keyboard:** `LivingSearchPane.kt` no longer focuses its field; the Capture sheet still does, because typing is its job.
- **New line, not send:** the key on Capture (`CaptureSheet.kt`) and on every `LivingField` is a new line; Save and the screen's buttons submit.
  The Coach box already used a new line; Search keeps its Search key.

## 92/3.20 Readable captures: one image per screen and a few big sheets

`scripts/design-collage.sh` and `scripts/design-collage.py` now also save full-resolution cropped PNGs (`NN-<slug>.png`) and big readable area sheets (`sheet-NN-<group>.png`, 700 px wide per phone, up to 3 per row except PARA which places Projects, Areas, Resources and Archive 4-across) inside `docs/ui-design/live/<stamp>/`, alongside the overview collage `docs/ui-design/live/<stamp>.png`. `docs/ui-design/live/README.md` lists each run newest-first with its overview image, links to its sheets, and a link to its per-screen folder; `docs/ui-design/live/.gitignore` ignores `*/` folders as well as `*.png` and `README.md`. Passing group or slug arguments (for example `bash scripts/design-collage.sh para`, or `--list`) shoots only those screens into `<stamp>-<tag>.png` and `<stamp>-<tag>/` with the same read-only safety checks. `MainActivity.kt` and `LivingShell.kt` accept `para:Folder:<id>` only when a folder ID is already known; `FolderSheet` without a known ID, `MoveSheet`, `ExtractSheet`, and populated `Search` results require taps and cannot be captured by `--es open` alone.

## 92/3.21 Settings in the Monolith style

The Settings and setup screens now share the Monolith Neo-Tactile look with `LivingSettingsSheet.kt`. `UiKit.kt` (`MonolithTheme`, `AppButton`, `ChoiceChip`, `WebButton`, `AppCard`, `Group`, `PrefRow`, `PrefSwitch`, `PrefChoice`, `ProviderTabs`, `Page`, `TopBarFrame`, `CopyBlock`, `Playbook`, `CodeDialog`), `Chips.kt` (`Chip`), and `SettingControls.kt` reuse `LivingKit.kt` (`LivingCard`, `LivingButton`, `LivingFilterChip`, `LivingType`, `LocalLook`, `livingOutline`) for near-black `look.sheet` / `look.card` surfaces, `look.line` hairlines, small corners, green (`look.go`) selection/switches/primary pills, outlined secondary buttons, and amber (`look.amber`) reserved for warnings and counts. `MainActivity.kt` provides `LocalLook` and `LocalStealth` and applies `MonolithTheme` to `KeyScreen`, while `SettingsScreen.kt`, `AppearanceScreen.kt`, `ModelsScreen.kt`, `MemoryPageScreen.kt`, `MemoryScreen.kt`, `ConvertScreen.kt`, `GeminiSetupScreens.kt`, `GeminiSteps.kt`, `GoogleAccountScreen.kt`, `JarvisScreen.kt`, `RoutineScreen.kt`, `PersonaPluginsScreen.kt`, `LanguagesScreen.kt`, `CheckScreen.kt`, `LogsScreen.kt`, `CallsScreen.kt`, `SetupScreen.kt`, `KeyUi.kt`, `PreflightUi.kt`, and `QueueSheet.kt` replace remaining `Ui.*` colours and Material field/checkbox/switch defaults with `LocalLook` and the kit helpers.

## 92/3.26 Review sheets: three screens a sheet, grouped by area (first version, before 3.23)

An outside reviewer could not sign off the 51-screen collage: at that size body copy, badges and sheet actions cannot be read. The
capture (`scripts/design-collage.sh` and `scripts/design-collage.py`, 3.18) now also saves every screen at full resolution and builds
**review sheets**: one row of at most three phones (four for PARA's pillars), 700 px each, grouped by area (Today, Engage, Clarify, Reflect,
PARA, Jarvis, Settings), so a sheet stays readable when shrunk to fit a screen. The single all-screens image remains as an overview for finding
a screen, and is marked as too small to review. A run writes `docs/ui-design/live/<date>-<time>.png` (overview) and a folder of the same name
with the sheets; the `README.md` there lists runs newest first. All of it stays out of git (3.18).

## 92/3.22 Sheets and single screens in separate folders

The owner asked for them apart. A capture run's folder (`docs/ui-design/live/<date>-<time>/`) now holds `sheets/` (the review sheets, three to four
screens each) and `screens/` (one full-size image per screen); the overview image stays beside the folder. The README there links both. The run
of 11:44 was moved into the new layout by hand.

## 92/3.23 Fewer, denser sheets; sheets can be rebuilt without the phone

Seventeen sheets were too many. `scripts/design-collage.py` now packs whole areas in order onto a sheet of up to eight screens (four across, two down,
600 px each: about the same size on screen as three across at 700 px), splits only an area bigger than a sheet, and never splits PARA's four
pillars: 51 screens now make 7 sheets (Today + Engage + Clarify; Reflect; PARA + Jarvis; four of Settings). `python3 scripts/design-collage.py
--rebuild <run folder>` rebuilds `sheets/` from the run's saved `screens/`, so the layout can change without another trip to the phone.

## 92/3.24 PARA and GTD fixes from the expert review

PARA and GTD fixes from `docs/ui-design/review-2026-12-15.md`:
- **Reference hidden (`ExplorePane.kt`, `LivingPhoneData.kt`, `LivingPorts.kt`):** removed `Reference notes` from `ExplorePane` and `ListKind.REFERENCE` from `hub()`; `ListKind.REFERENCE` stays only for direct route calls (Diagnostics lives in `SettingsScreen.kt`, untouched here).
- **In-Tray binary toggle & File to PARA (`HorizonsPane.kt`):** `InTrayPane` starts on `TrayStep.ASK` (toggle only), shows only `Actionable Options` on `TrayStep.YES` and `Organizing Options` on `TrayStep.NO`, renames `Reference` to `File to PARA`, and offers compact pillar buttons (the write takes the pillar only; the folder is chosen later with Move).
- **PARA Archive & scroll clearance (`ParaPane.kt`, `LivingV2.kt`):** mapped `Pillar.ARCHIVE` folder `status` from `waiting` to `paused` and `null`/`active` to `archived`, and added `72.dp` bottom clearance below `PageScroll` so lists clear the floating search pill and the orb.
- **Search Archived hits (`LivingPorts.kt`, `LivingPhoneData.kt`, `LivingSearchPane.kt`):** `ListRow.archived` marks archived catalogue hits, sorts them last, names Archive in `LivingSearchPane`'s placeholder and empty card, and draws an `Archived` badge even in stealth.
- **Engage Next & Waiting (`EngagePane.kt`, `LivingV2.kt`):** `V2Phone.waitingItems()` now reads `WorkingSet.waitingFor` for `who` and `sinceMs` (`since <date>`), and Next's context chips scroll on one horizontal row with `Filter` fixed at the right.
- **Horizons H2 stalled roll-up (`LivingV2.kt`):** `V2Phone.areaReviews()` shares `projectIndexAndStalledByArea()` with `projectIndex()`, matching projects to Areas via `servesId` / `homeId` with `p.home` title fallback.
- **Single count sources (`LivingPhoneData.kt`, `CoachPane.kt`):** `LivingPhoneData.inboxCount()` and `hub()` use `V2Phone.trayItems().size` (`CoachPane` `Sort` opens `LivingRoute.InTray`), and `clearSummary` builds Stage 1's hub/list detail from that In-Tray count and `calendarDay(...).missedHardDeadlines.size` (matching `CalendarPane.kt`). `WeeklyReviewStages.kt` still computes backend review totals (`capturesWaiting + unsortedRaw + unsortedInbox + unsortedJournal` and `staleUndatedNudges`).

## 92/3.25 Readability fixes from the expert review

Readability and GTD-trust fixes from the review:
- **Reading veil (`LivingKit.kt`, `LivingShell.kt`):** `LivingLook.work` is now `0xC7060810` (~0.78) and `LivingLook.workVeil` draws a vertical gradient over the work layer (0.62 at the top so the persona stays visible, 0.78 across the list area, 0.88 in the bright bottom third) when not peeking; works in both Default and Stage looks and sits under `ThumbOrbLayer` so the orb and orbit line stay uncovered.
- **Calendar · Day (`CalendarPane.kt`):** `DeadlineRowItem` takes `showTime` (false under "Due today, any time") so rows with no appointment time never show a clock time such as `09:00`, showing only repeat/area/context while timed hard deadlines and appointments keep their times.
- **Plan the day (`DayPlanFlow.kt`):** removed `codeTag` so internal ids such as `ROUTINE-22` stay hidden (keeping only `"Pending sync"` for `phone:` ids), collapsed `Lookahead.FlagKind.CONFLICT` warnings into one tappable `"N overlap(s) in today's plan"` line, and removed the `Done` button from routine rows while keeping free windows and fixed appointments.
- **Reference list (`ExplorePane.kt`):** `ListPane` adds `12.dp` top padding inside its scroll column so the heading is not clipped at the top edge.

## 92/3.27 One search row above the PARA pillars

Replaced the floating `"Search all four"` pill and the Projects-only search card in `ParaPane.kt` with one compact `"Search all four, Archive included"` row above `SwipePages` (`Modifier.weight(1f).fillMaxWidth()`) in both `BARE` and non-`BARE` modes, opening `LivingRoute.Search`: one vault-level search reaching all four pillars, with nothing floating over Areas standards or repeated per pillar. Shrunk the extra bottom `Spacer` inside `PageScroll` from `72.dp` to `24.dp` (below `PILL_ROOM`, keeping orb clearance).

## 92/3.28 Search words in Jarvis's voice and a retrieval hint

- **Coach retrieval chip (`CoachCards.kt`, `CoachPane.kt`):** added `"Find my notes on…"` to `COACH_SAY_HINTS` (5 chips total). In `CoachPane.kt` a tapped chip populates `input` rather than sending immediately; `CoachYouCanSayCard` strips the trailing `…` when passing the draft (`"Find my notes on "`) so a tap followed by Send does not send a broken ellipsis query.
- **Search copy, zero-result capture, and sync-paused state (`LivingSearchPane.kt`):** updated the empty-state card to `"Search tasks, projects, calendar, notes, and Archive, or ask by voice."`; updated zero-result copy to `"Nothing matched \"<query>\" in active items or Archive. Capture it to In-Tray?"` with a compact wrap-content `LivingButton("Capture")` wired to `host.note(host.actions.capture(trimmed))` (same path as `CaptureSheet.kt`), and to `"No local match for \"<query>\". Sync is paused, so newer memory items are not here yet."` when `calendarDay(...).status.signedOut` or `listsAttention()` reports sign-in/auth pause; Stealth masks the query text as `"your search"`.

## 92/3.30 A pulsing ring while the orb listens

While the orb is listening (it fills green) a green ring now pulses outward around it every 0.9 s, so a glance shows Jarvis heard you. When the phone's animations are off the ring is steady. Battery Saver does not stop it. Code: the `drawBehind` in `app/src/main/java/com/kbhatiya999/jarvis/living/ThumbOrb.kt`. Not tested on the phone yet.

## 92/3.29 Search veil, one sync-blocker rule, Move on archived hits

- **Search reading veil & still backdrop (`LivingKit.kt`, `LivingShell.kt`):** added `LivingLook.searchVeil` (uniform `work.copy(alpha = 0.88f)` via `SolidColor`) and used it on `LivingRoute.Search` instead of `look.workVeil` while passing `moving = !(still || route == LivingRoute.Search)` to `LivingWorld` and `PersonaLayer` (Stealth still omits `PersonaLayer`; other routes unchanged).
- **One sync-blocker rule (`LivingPorts.kt`, `CalendarPane.kt`, `LivingSearchPane.kt`):** added `syncBlocked(reads, status, stealth)` reading `reads.listsAttention()` (`authIssues`, `signedOut`, `skillWarning`, `failedWrites`) and `SyncStatus.signedOut` from `calendarDay`. Used in `CalendarPane.kt` (`SyncBannerCard`) and `LivingSearchPane.kt` zero-results copy. Blockers on `HandoverPane.kt` not separately exposed by `LivingReads` (`MemoryState.NOT_SET_UP` folded into `SyncStatus.offline`, `skillPendingVerify`, `loopHealth().problems` other than skill warning, `splitNotice`) remain handover-only.
- **Move on archived PARA hits (`ParaPane.kt`, `LivingSearchPane.kt`):** made `MoveSheet` `internal` in `ParaPane.kt`; in `LivingSearchPane.kt`, archived hits matching a folder in `LivingV2.reads.folders(Pillar.ARCHIVE)` show a quiet borderless `Move` text action (`look.muted`) that opens `MoveSheet` and calls `LivingV2.actions.moveTo` (showing `folder.pending` when queued). Non-folder archived hits show no `Move`. Not compiled or run here (file edits only).

92/3.30 follow-up (UX audit): the ring's clock now runs only while listening. In Search the gold accent text (cursor, count, matched words) became plain text, and the capture confirmation is green.

## 92/3.31 PARA audit fixes

- **Reference unreachable (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt`, `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt`, `app/src/main/java/com/kbhatiya999/jarvis/living/ExplorePane.kt`, `scripts/design-collage.sh`):** route `"reference"` lands on `LivingRoute.Para` with `Resources` asked via `vm.showPage`, saved `list:REFERENCE` keys coerce to `LivingRoute.Para`, `"reference"` is dropped from `LIVING_SCREENS` and `scripts/design-collage.sh`, and `ListKind.REFERENCE` / `ListPane` are marked retired in comments while staying compilable.
- **File to PARA pillar-only (`app/src/main/java/com/kbhatiya999/jarvis/living/HorizonsPane.kt`):** removed the dead folder-picker second step on `TrayStep.REFERENCE` (`paraPillar`, folder list, and `"X itself"`); the four pillar buttons file straight to the pillar, and the folder is chosen later with Move.
- **Archive row status & folder counts (`app/src/main/java/com/kbhatiya999/jarvis/living/ParaPane.kt`, `app/src/main/java/com/kbhatiya999/jarvis/living/LivingV2.kt`):** Archive folder statuses map `waiting`/`paused` to `paused`, `done` to `done`, `dropped`/`declined`/`lapsed` to `dropped`, and everything else to `archived`; `V2Phone.folders(Pillar.ARCHIVE)` no longer filters out archived support notes/links when counting `notes` and `links`.
- **Search ranking & Move touch target (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt`, `app/src/main/java/com/kbhatiya999/jarvis/living/LivingSearchPane.kt`):** `search()` fetches up to 50 hits from `memory.searchHere`, places non-archived hits before archived hits (preserving order within each group), and truncates to 25; the archived folder's borderless `Move` text sits in a 40 dp minimum-height touch target.
- **`app/src/main/java/com/kbhatiya999/jarvis/living/AreasPane.kt`:** left in place (no non-shell repo-wide search available in this edit-only pass to verify every reference across tests and handover docs).
- Not compiled or run here (file edits only).

## 92/3.32 Places open inward, and a clear way to leave

The owner: the slide went out and then further out; it should go out and then come back in, and there was no obvious way to leave. Replaces
the ring 1 / ring 2 geometry of 1.2 and 2.1 and the sector lock of 3.3. `ThumbOrb.kt`:
- **Verbs** stand on the outer ring (`VERB_R`, 252 dp). Past `VERB_PICK` (214 dp) the thumb picks one.
- **Places** of the picked verb stand between the verbs and the orb in a grid two wide (`placesAt`), so chips cannot overlap. Coming back in
  keeps the verb and lights the place nearest the thumb (within 58 dp). To change verb, go back out.
- **Landing:** letting go on a lit place opens it; letting go still out on a verb opens the place last used there.
- **Leaving:** the orb shows ✕ while the arc is open. Letting go on it (60 dp), or anywhere nothing is lit, does nothing. The top line says
  which of the two a release will do.
- **Lists (2.1):** resting on a place with `›` swaps the arc for its list, stacked above the orb; up scrubs it, a slide 76 dp to the side
  returns to the places.

## 92/3.33 A longer hold before anything moves

The owner moved the orb by mistake. A hold still captures from 450 ms (first buzz), but the orb moves only after `MOVE_HOLD_MS` (1.2 s, second
buzz). A pause and then a slide before the second buzz is an ordinary slide (arc, back or along). The orbit line needs 1 s (was 350 ms,
`ORBIT_HOLD_MS`). Code: `ThumbOrb.kt`.

## 92/3.34 A second orb for quiet and listening modes

The owner wanted to quieten Jarvis in an office or a public place without going through the arc.
- **The orb (`ModeOrb.kt`):** 48 dp on the left, level with the main orb, labelled Off, Active, Hyper or Quiet. A tap opens a card: quiet for
  1 hour, till 6 pm or till 7 am (or Sound on), Listening Off / Active / Hyper, Payment mode, Close. Tapping outside or Back also leaves it
  unchanged; a slide on the orb does nothing. It moves like the main orb (second buzz), saved as `mode_dx` / `mode_dy`; "Put it back" resets
  it. It hides while the arc is open.
- **What quiet holds (`QuietMode.kt`):** choosing it cuts off what is sounding and ends an open talk. While it lasts there are no chimes
  (`ActiveModeService.chime`), no coach lines (`CueAudio`), and nothing spoken unasked (`cantSpeak`, `allowedNow`), so your own reminders
  arrive as notifications. A talk you start yourself is still answered aloud. A quiet set by voice counts the same.
- **Test:** `QuietModeGuardTest`.

## 92/3.35 Show all: the orb as a panel

The owner asked to see and reach everything, above all what changes often, without holding a gesture. A **Show all** switch travels under the
orb. It opens `OrbPanel.kt` over the screen: a straight vertical list on the right (Capture, Now, the five arc verbs, Quiet, Listening,
Speak aloud, Jarvis starts, My day, Stop everything, Setup), each row showing its current value. Touching or sliding down the list opens
that row's choices on the left; a choice with its own list (`›`) replaces them, with "‹ Back". Changing a setting keeps the panel open;
going somewhere closes it, as do "Hide all", a tap outside and Back. Rows thin out on a short screen rather than scroll. The arc, both
orbs and every settings screen are unchanged; nothing was removed. Code: `OrbPanel.kt`, `ThumbOrb.kt` (`onShowAll`), `LivingShell.kt`.
Proposal: `docs/low-level/7-keep-simplify-remove.md`.

## 92/3.36 The thumb never covers the choice

Owner: go up more and down more, so the thumb does not hide what is being chosen. In `ThumbOrb.kt` the verbs stand farther out
(`VERB_R` 320 dp, picked from `VERB_PICK` 236 dp, so the thumb stops below the chip), the places' lowest row is higher
(`PLACE_LOW` 150 dp) and a place lights when the thumb is `PLACE_LIFT` (64 dp) under it. Past `VERB_PICK` the thumb always picks a
verb. Not yet tried on the phone.

## 92/3.37 Thumb low, choices high

Owner's photo: the right hand covered the lit verb and every place under it (3.32 and 3.36 drew them along the thumb's own line).
Replaces both layouts. In `ThumbOrb.kt` the verbs and places are drawn in the upper half; the thumb gives only a direction
(`verbAngles`, picked from `VERB_PICK` 120 dp) and, coming back `TURN` 16 dp, steps down the places (`PLACE_MIN`-`PLACE_MAX`).
A place's own list (2.1) is drawn high too and scrubbed upward. Not yet tried on the phone.

## 92/3.38 Slide, lift, tap

Owner after trying 3.37: the short slide is good; stepping up and down while holding, then a third level, is slow and fussy.
In `ThumbOrb.kt` letting go on a lit verb now opens its places as rows to tap (`open`, `PlaceButton`), with each place's `subs` on
its row. Stepping by drag, the resting-to-open list (2.1) and the release straight to the last place are gone. Not yet tried on the phone.

## 92/3.39 Comfortable defaults, and holding an orb never selects text

Owner (with a photo of the right hand): the second orb selected text instead of moving; set comfortable defaults. The living shell's
orb layers are inside `DisableSelection` (`MainActivity` wraps the app in one `SelectionContainer`). `ORB_LIFT` 88 → 180 dp, the orb
at 74% across (about where the owner had dragged it), and `Orbit.through` is now centred past the right edge below the orb, a right thumb's sweep. Saved positions are offsets from
the default, so their keys are renamed (`spot39_` etc.) and everyone starts at the new default. The numbers are read off the photo; not yet tried on the phone.
