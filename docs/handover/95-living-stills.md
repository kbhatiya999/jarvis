# Plan 95 · Living stills: the persona moves before the AI clips arrive

The persona's pictures are static for now. The owner will later turn them into repeatable AI clips. Until then the stage moves them in code, and the clip slot is untouched, so a real clip replaces the effect with no UI change.

## 1.1 The living still, cited as 95/1.1

`app/src/main/java/com/kbhatiya999/jarvis/LivingStill.kt` adds `Modifier.livingStill(moving, energy, beatKey, seed)`. Three slow cycles (breathing 9 s, drift 23 s, sway 14 s) drive only `graphicsLayer` (scale about 1.06 plus up to 2.5 % breathing, drift about 1.2 % of the width, sway under half a degree) and a spring "beat" whenever the cue changes. `cueEnergy(cue)` sets how lively each cue is (calm 0.4, idle 0.5, talking 1, celebration 1.6, special move 2). `app/src/main/java/com/kbhatiya999/jarvis/StageArt.kt` applies it to a still only; a clip (MP4 in the player, an animated WebP) is shown as before. With `moving` false (Still tier, Battery Saver, animations off, Stealth) the picture is flat, exactly as before. `app/src/main/java/com/kbhatiya999/jarvis/living/PersonaLayer.kt` passes the cue's energy and the cue as the beat key.

## 1.2 Button guard tests follow the Settings restyle, cited as 95/1.2

The restyle maps every `ButtonKind` to a `LivingTone`, and Primary and Done are both `GO`. `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/ButtonPurposeGuardTest.kt` now checks that mapping (Secondary neutral, Open `MOVE`, Danger `DESTRUCTIVE`) instead of the old five fills. Decision D-090 in `docs/product/DECISIONS-LOG.md`.

## 1.3 Tuned after the UX review, cited as 95/1.3

The base zoom is 1.08 (drift and the beat no longer show an edge) and the zoom turns around the upper part of the picture, so a top-aligned face stays in frame. Stills decode no wider than about 1080 px. Not built yet (agreed, later): beats that still fire under Battery Saver at half amplitude, a slow cross-fade between two to four stills of the same persona (every 30 s, 2 s fade), a faint shimmer and vignette pulse. Not verified on the phone: no device was connected.

## 1.4 Stills first while the clips are not AI-made, cited as 95/1.4

The local MJ pack carries `dance.mp4` as the idle clip, and `PersonaLayer` fell back to it for every cue, so the stills (and their motion) never showed; on the phone the clip also looked frozen. `STILLS_FIRST` (in `app/src/main/java/com/kbhatiya999/jarvis/living/PersonaLayer.kt`) now makes the still with motion the persona, and a pack clip plays only for the special move. Set it to false when the AI-made clips are installed.
