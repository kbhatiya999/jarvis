# 91 Only the day, for now (owner, 2026-12-14)

After plan [90](90-page-switch.md) the owner asked to see only the day for now: no top bar, no tabs at the bottom, no next action,
no peek, no "N need you". Temporary; recorded in the footer of [requirements](../ui-design/requirements.md).

## 91/1.1 One switch hides the chrome

`LivingShell.kt` `BARE = true`: the shell skips `TopBar` (title, In-Tray pill, Search, Stealth, Settings, peek), `JarvisStrip` (next
action, Start, Not this, mic, quick capture) and `Dock`; `CalendarPane` drops its `NeedsYouPill`. Everything else is untouched: the
title switch, the ghost pill, pinch and voice still work, and setting `BARE = false` brings every piece back as it was.

## 91/1.2 No layer labels

`LivingKit.kt` `LayerTag` draws nothing while `BARE` is on, so "GTD · HARD LANDSCAPE" and the other "GTD · …" labels are gone from every screen.

## 91/1.3 Swipe the bottom to change day

Replaced the same day by 91/2.1. 
`CalendarPane.kt` `DaySwipeZone`: a 64 dp strip along the bottom of the Day page (the left 72 %, so the ghost pill keeps its taps), marked
by a faint handle. A vertical swipe of 36 dp or more steps the shown day: up goes to the next day, down to the one before, never before
today. The day's own list still scrolls everywhere above it.

## 91/1.4 No title, no pill

`SwipePages.kt`: while `BARE` is on there is no title row ("Day ▾") and no ghost pill, and the pages no longer slide sideways (`userScrollEnabled = false`), so a sideways swipe is free for the Day. Pages still change by voice, the navigator and pinch. Back on Week or Month returns to the Day.

## 91/2.1 Swipes on the Day

Replaced the same day by the orb of [92](92-thumb-orb.md); `daySwipes` is deleted. It sat on the whole Day page and read before the rows: a sideways swipe of 48 dp steps the date (left: next day, right: the one before, never before today) and is kept from the rows, so it never taps one. A swipe up flips between today and the day you were on (`away`). A swipe down opens the navigator. Up and down count only when the day's list did not scroll, so a long day still scrolls. Two fingers are left to the pinch. This replaces the bottom handle of 91/1.3.

## 91/2.2 The navigator

Replaced the same day by the arc of [92](92-thumb-orb.md); Navigator.kt is deleted. It was a dark full-screen list of every place, grouped: Calendar (Day, Week, Month), Engage (Next, Waiting, Checklists), PARA (four pillars), Reflect (Horizons, In-Tray, Weekly review, Journal), Jarvis (Chat, Search, Settings). A tap goes there: pages through `JarvisViewModel.showPage` (the voice path of 90/4.1), places through `host.open`. Close, Back or a tap on the empty space closes it. `LivingHost.navigate` opens it. While `BARE` is on, Back from another screen comes home to the Day.
