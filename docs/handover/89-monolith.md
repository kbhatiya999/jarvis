# 89 Monolith Neo-Tactile (owner, 2026-12-14)

The owner picked "Style 4: Monolith Neo-Tactile" from a drawn board (Engage, Horizons, In-Tray Clarify on the Fold outer screen) after
the one-focus home of [88](88-one-focus.md) felt like it did nothing. Built on the v2 frame of [87](87-v2-screens.md).

## 89/1.1 The kit: quiet bordered surfaces

`LivingKit.kt`: `LivingCard` is a near-black surface with a 1 dp hairline and 12 dp corners; `LivingButton` is a filled green pill when primary (optional `icon`), otherwise outlined; `LivingFilterChip` and `LivingCompactButton` are outlined, green when picked; `LivingSubTabs` and `Modifier.hairline` are new. `look.go` is a deeper green with white text; ○ is a quiet outline.

## 89/1.2 Top bar and icon tabs

`LivingShell.kt`: the title has a line under it saying what the place is for (`subtitleOf`); the In-Tray is a green pill with a count badge; Search, Stealth and Settings are bare icons. `Dock` draws an icon over each label (`tabIcon`, drawn on a Canvas: calendar, bolt, tag, sunrise); the active tab is green with a line above it, on a dark floor so the labels read over the video. The selected day in the date strip is green.

## 89/1.3 The coach strip

`LivingStrip.kt`: a bordered panel; the coach line starts with a green dot; Start carries ▶; the mic is a gold ring (green while listening); + is an outlined circle.

## 89/1.4 Engage

`SwipePages.kt`: text tabs (`LivingSubTabs`) for up to four pages, chips beyond; pages slide sideways (`HorizontalPager`), replacing the swipe-up pages of 87/5.1. `EngagePane.kt`: contexts wrap as `@context` chips with Filter on the right; rows have hairlines, the project in the grey line and a green Project tag on the right that filters to it.

## 89/1.5 Horizons as one list

`HorizonsPane.kt`: one list: a Weekly Review card with Start, H5 to H3 as rows that open in place, H2 Areas and H1 Projects open (stars, amber Stalled tag), Someday / Maybe folded.

## 89/1.6 In-Tray clarify

`InTrayPane`: an Actionable / Not Actionable switch and every route as an outlined button with a symbol, two per row; the switch dims the other group. Reference opens a pillar choice (`TrayStep.REFERENCE`).
