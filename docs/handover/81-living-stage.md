# 81 Living stage

## 81/1.1 A short entrance, then a dimmed backdrop on Now

When the app wakes or a task is marked done, the active persona's art comes in once over the Now page (about 1.75 s, takes no touches) and dissolves into a dimmed backdrop behind it.

- Rules: `StageMorph` in core-coach. Shell: StageBackdropOverlay (removed in 84/9.1) (`NowStageBackdrop`); the picture helpers are in `StageArt.kt`.
- Nothing at all for the default persona, in Stealth mode or in Battery Saver. With "remove animations" (or stage motion set to Still) there is the backdrop and no entrance or cue.
- "Wakes" means once per app process (the Stage greeting counts, so it is not shown twice), or a `Wake` event while Now is open.
- The picture is a still (a clip's first frame if the pack has no still), so nothing loops. The only sound is the existing stage cue.
- A task done while Now was closed (within two minutes) makes its entrance when Now opens.

Tapping Wake (the button, when it wakes Jarvis) also emits the wake moment, so the entrance plays if Now is open (`WakeButton.kt`).
