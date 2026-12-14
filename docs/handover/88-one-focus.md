# 88 One focus: no tabs, one thing on screen (owner, 2026-12-14)

## 88/1.1 The focus screen and the hidden map

The home is one thing and the mic. Swipe sideways for the place, up or down for the next thing, tap for actions, press and hold for the map,
two-finger tap for Stealth.

Built: `FocusHome.kt` (the screen, the gestures, the map; what each place offers is `focusOf`), `LivingRoute.Home` (the start and what Back
returns to). `LivingShell.kt` lost the top bar, the tab dock and the Do / Plan split; other routes get a name, Close and the capture-only
strip. The full panes of 87 are unchanged behind "All of (place)". Requirements sections 1, 2 and 3.

Trap: the home handles raw pointers, so anything added to it must take its own touch or it will count as a gesture. The hidden gestures are
also TalkBack custom actions; keep the two in step. Not built: the "sync paused" line on the home.
