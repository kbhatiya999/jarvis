# 88 One focus: no tabs, one thing on screen (owner, 2026-12-14)

**Replaced the same day by [89](89-monolith.md):** the owner found the empty home did nothing visible and chose the Monolith Neo-Tactile
style with tabs. All of 88 was reverted in code; this page is kept as the record.

## 88/1.1 The focus screen and the hidden map

The home is one thing and the mic. Swipe sideways for the place, up or down for the next thing, tap for actions, press and hold for the map,
two-finger tap for Stealth.

Built: FocusHome.kt (deleted by 89) (the screen, the gestures, the map; what each place offers is `focusOf`), `LivingRoute.Home` (the start and what Back
returns to). `LivingShell.kt` lost the top bar, the tab dock and the Do / Plan split; other routes get a name, Close and the capture-only
strip. The full panes of 87 are unchanged behind "All of (place)". Requirements sections 1, 2 and 3.

Trap: the home handles raw pointers, so anything added to it must take its own touch or it will count as a gesture. The hidden gestures are
also TalkBack custom actions; keep the two in step. Not built: the "sync paused" line on the home.

# Zero widgets (owner, 2026-12-14: "Build all of it", from the drawn screens)

## 88/2.1 The kit loses its boxes

`LivingKit.kt`: `LivingCard` is open space (a highlight is a thin gold thread), `LivingButton` is a pill only when primary, `LivingCompactButton`, `LivingIconPill`, `LivingFilterChip` and `LivingDatePill` are words (picked = gold underline), `LivingField` is a gold underline. `look.card` is transparent and `look.sheet` a smoked veil, so every sheet and screen changed with it. The Jarvis strip (`LivingStrip.kt`) has no panel, only a fade up from the floor. Anything new must use these, not Material containers.

## 88/2.2 The map as floating words

`FocusMap` in FocusHome.kt (deleted by 89): places are light words, the current one gold, the In-Tray gold with its count.

## 88/2.3 Shapes and the Calendar beam

`LivingPath.kt`: the day path is a thin gold beam with hollow ◆ (fixed), ○ (action, green) and red ○ (missed). `ParaPane.kt`: ▢ before each folder.

## 88/2.4 The Horizons thread

`HorizonsPane.kt`: the five swipe pages became one scroll: the review line (amber when due), then a gold thread H5 to H1 with a node per level (H5 to H3 folded, Areas and Projects open, stalled in amber text), then Someday and Journal.

## 88/2.5 Chat as lines

`CoachCards.kt`: no bubbles, your words grey on the right, Jarvis larger and white on the left. `CoachPane.kt`: the input is a gold underline. Not built: the gold waveform while listening (the mic still turns green).

## 88/2.6 The In-Tray dims the stage

`LivingShell.kt` darkens the stage to 90 % for the In-Tray and Weekly Review; `InTrayPane` shows a filling gold line and the capture as large floating text.

