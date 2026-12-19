# 90 Switching pages without tabs (owner, 2026-12-14)

The owner asked what could replace the text tabs over a tab's pages (Day, Needs you, Week, Month) and for voice navigation on every
screen. From ten drawn ideas they picked: pinch to zoom time (1), the title as the switch (3), a ghost pill that fades while scrolling (4),
Needs you as a spotlight instead of a page (7), Jarvis offering the view (10), and voice. Built on [89](89-monolith.md).

## 90/1.1 The title is the switch

`SwipePages.kt`: the text tabs (`LivingSubTabs`) are gone from every paged tab (Calendar, Engage, PARA). The page in front is the title with a green ▾; tapping it opens a `DropdownMenu` of the pages, the current one green. A `trailing` slot ends the title row.

## 90/1.2 The ghost pill

`SwipePages.kt` `GhostPill`: a small bordered pill at the bottom right of the pages, one tappable short name per page (`shortNames`: the shortest start no other page shares, so "Are" and "Arc" for Areas and Archive), the one in front green. A `NestedScrollConnection` sees vertical scrolling and fades it to 15 % until 1.2 s after scrolling stops. It fades, never vanishes (the owner rejected hidden controls in 88). Pages end with `PILL_ROOM` (44 dp) so the last row scrolls clear of it.

## 90/1.3 Pinch to zoom time

`SwipePages(pinch = true)`, used by Calendar only: `pinchSteps` watches two-finger gestures in the `Initial` pass and consumes only those, so one-finger swipes and taps are untouched. Fingers together past 0.8× go to the next, wider page (Day → Week → Month); apart past 1.25× go back.

## 90/2.1 Needs you as a spotlight

`CalendarPane.kt`: the Needs you page is gone; the pages are Day, Week, Month. `NeedsYouPill` (amber, "N need you") sits in the title row whenever today has something (counted from today's snapshot, whichever day is shown). Tapping it opens today and sets `spotlight`: the former Needs you content (what Gemini changed, missed deadlines with their four ways out, the review banner) shows in an amber frame at the top of the Day and the rest of the Day is drawn at 30 %. The pill then reads "Show all". Pointing at a missed item (86/3.1) lights the spotlight.

## 90/3.1 Jarvis offers the view

`LivingStrip.kt` `viewOffer`: from Sunday 17:00 to Monday 12:00 the strip shows "A new week. Look at it whole?" with Show week; on the month's last two days and its 1st, "The month is turning. See the month?" with Show month. Not now (or using it) hides it for that day (`strip` prefs `offer_<date>_<page>`). Opening goes through `JarvisViewModel.showPage`, the same path as voice. Hidden while listening and in capture-only mode.

## 90/4.1 Voice opens a page

`Screens.kt` (core-coach): `HORIZONS` and `INTRAY` are screens; `Screens.page` maps page words to a screen and the page's shown name (`week` → Calendar/Week, `needs`/`overdue` → `NEEDS_YOU`, weekdays → `Day:1`…`Day:7`, `next`/`waiting`/`checklists` → Engage, `projects`/`resources`/`archive` → PARA); `pageLabel` says it back. `ScreenRequest.page` carries it; `showScreenImpl` lets a page win over its screen; the `show_screen` tool lists the pages and replies "Asked the app to open Week". `JarvisViewModel.pageAsk` holds it; `LivingShell` provides it as `LocalPageAsk`; `SwipePages` goes to a page of that name and Calendar handles `Needs you` and `Day:n` (`nextDayWithDow`), each then clearing the ask. No local word matching: speech goes straight to the live Gemini session, which calls the tool. Tests: `ScreensTest.aPageIsFoundInsideItsScreen`, `VoiceJournalTest.aPageIsAskedForInsideItsScreen`.
