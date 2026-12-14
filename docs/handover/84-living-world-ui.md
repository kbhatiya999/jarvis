# 84 Living world UI: GTD work layer over the persona's world

The new interface. The persona's world fills the whole screen behind; the work (Today, Coach, Explore, Project detail) fills the whole
screen in front. They take turns: opening the app, switching workspaces, finishing a task and Peek open the work layer (an iris for
Default Jarvis, stage curtains for MJ) so the persona says a short line, then the next screen paints in. Coaching windows own the screen.

Step 1 (84/1.x) is the shared shell. Seven lanes build on it in their own worktrees: Today (2.x), Coach (3.x), Explore and Project detail
(4.x), coaching windows, notifications, settings and hand-over (5.x), GTD data and triggers (6.x), media packs and search (7.x), Studio (8.x).
The switch-over (9.1) removes the old screens. `4258615` is the rollback point.

## 84/1.1 Living UI switch, reveal speed and new libraries

`MemorySettings.livingUi` (off until 84/9.1) turns the living shell on: Settings, Appearance, New interface, "Living world". While it is
on, `MainActivity` shows `LivingShell` for the routes in `LIVING_SCREENS` (chat, Now, Review, Structure, Journal, day plan, stage) and hides
the classic bottom bar, rail and queue pill there; the settings and setup forms still open as before and Back returns to the shell.
`MemorySettings.revealSpeed` ("quick" default, "peek", "linger") is how long a workspace switch shows the persona. New libraries in
`app/build.gradle.kts`: Media3 ExoPlayer and UI 1.5.1 (the one persona video player) and `androidx.window` 1.3.0 (fold posture).

## 84/1.2 The shell: Today, Coach, Explore, Capture, Queue pill, Peek

`app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt`. Back to front: `LivingWorld`, `PersonaLayer` (hidden in Stealth), the persona's line in serif, and the work
layer (`LivingLook.work`, near opaque) holding the top bar (the queue pill from `UiShellContract.pill`, Peek, Settings), the pane and the
dock (Today, Coach, Explore, and the round Capture button). The queue pill opens the existing `QueueSheet`; Settings opens the classic
Settings route. A short note ("Saved, will sync", "Sent to Gemini") shows when a write was not applied at once (`Outcome`).
`app/src/main/java/com/kbhatiya999/jarvis/living/LivingKit.kt` is the shared look for every lane: `LivingLook` (Default: night blue and cyan; a stage persona: gold and magenta),
`LocalLook`, `LocalStealth`, `safe(title)` (Stealth masks titles), serif `LivingType`, `LivingHeader`, `LivingCard`, `LivingButton`
(sized to its words, one primary per card), `LivingRow`. The living UI's colours belong to the persona's world, not the theme:
`ThemeGuardTest` and `AppButtonGuardTest` allow colours and hairlines only in the living kit files (`LivingKit.kt`, `LivingWorld.kt`,
`PersonaLayer.kt`, `LivingShell.kt`); living screens use `LocalLook`.

## 84/1.3 The world layer and the reveal engine

`app/src/main/java/com/kbhatiya999/jarvis/living/LivingWorld.kt` draws the world in code every frame: for Default Jarvis a night sky (soft aurora, stars, two turning orbit rings,
light rain, a shooting star, a city whose windows light and go dark); for a stage persona a stadium (a screen wall rippling, sweeping
beams, haze, a crowd bobbing with hands and phone lights). `WorldMood` changes it (listen ripples; urgent red; dim; focus slows it;
dawn; celebrate), and a `burst` plays shockwave rings (Jarvis) or confetti (stage). With `moving` false it is one still frame.
`app/src/main/java/com/kbhatiya999/jarvis/living/PersonaLayer.kt`: `Cue` is the unified clip slot list for both packs (`greeting`, `back_to_work`, `listening`, `celebration`,
`peek`, `delayed`, `missed`, `urgent`, `focus`, `special_move`, idle), mapped to the existing pack purposes where one exists. A pack MP4
plays in the one `ExoPlayer` (`rememberWorldPlayer`, muted, looping); an animated WebP or still shows through `StageArt`; with no art a
drawn stand-in figure (`DrawnPersona`) takes the cue's `Pose`, so Default Jarvis has a body before its pack exists.
`app/src/main/java/com/kbhatiya999/jarvis/living/Reveal.kt`: `RevealState.play` opens the work layer (`revealMask`: iris from the face for Jarvis, curtains from the middle for a
stage persona, a fade when still), shows the line, swaps the screen, closes. A switch uses `revealSpeed`; opening, Done and Peek use at
least "peek"; a tap skips; a second switch while one plays skips through. Stealth swaps instantly and never opens it; Battery Saver and
"remove animations" use a 180 ms fade with no hold. `app/src/main/java/com/kbhatiya999/jarvis/living/LivingLines.kt` holds the lines (Jarvis's and the stage persona's own coach
words) and `CueAudio`, which plays the pack's audio for the slot only with the ringer on and no other audio playing, never in Stealth.
Since 86/1.10 the background itself keeps moving in Battery Saver.

## 84/1.4 Unfolded and tabletop layout

`app/src/main/java/com/kbhatiya999/jarvis/living/Fold.kt` reads the hinge with `WindowInfoTracker`. From 600 dp the shell shows two panes: Today or the open list on the left,
Coach or the open project (or hand-over) on the right. Half folded with a horizontal hinge (tabletop), the world and persona keep the
top half and the work layer starts below the hinge. Not yet checked on the phone.

## 84/1.5 Stand-in data interfaces for the lanes

`app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt`: `LivingReads` (today, the hub counts, the seven lists, project detail, search) and `LivingActions` (done,
move to a horizon, waiting, a local snooze, pick a date, drop, capture), each write returning an `Outcome`. `LivingData.reads` and
`.actions` are the one place screens get them; Step 1 sets them to `StandIn` (the mockups' sample data) and lane 5A puts the phone copy
behind them. `app/src/main/java/com/kbhatiya999/jarvis/living/LivingHost.kt` is what a screen may ask the shell for (open, back, done with the celebration reveal, note,
capture, peek, queue, settings, react). The lanes own one file each: TodayPane.kt (removed by 86/1.1) and `CaptureSheet.kt` (lane 1), `CoachPane.kt`
(lane 2), `ExplorePane.kt` and `ProjectPane.kt` (lane 3), `CoachingWindows.kt` (lane 4); Step 1 put simple stand-ins in them.

## 84/2.1 Lane 1: Today, Capture and bad-day states

TodayPane.kt (removed by 86/1.1) (with formatting helpers in `app/src/main/java/com/kbhatiya999/jarvis/living/TodayFormat.kt`) renders the Today workspace through `LivingHost` (`reads.today()` and `actions`): a serif time-of-day greeting with done-of-planned, an offline/signed-out sync banner, a collapsed-by-default "Slipping" card with count and expand/move-all-to-tomorrow, the highlighted "Now" focus card (`Done` via `host.done`, `+30 min` via `actions.snooze`, `Tomorrow` via `actions.pickDate`, `Not now` via `actions.drop`), "Later today" rows, a horizontal "Routines" strip (`RoutineRow` windows and streaks), and a sync status footer (tapping opens the queue when items wait). Tapping any task row or the Now card opens `LivingRoute.Project` when `projectId` is present; all titles pass through `safe(...)` for Stealth. Bad-day states show the empty-day card ("Nothing planned. Capture one thing or pick from Next actions" with `Capture` and `Next actions`) and the everything-slipping recovery card ("Pick one, drop the rest to tomorrow").

`app/src/main/java/com/kbhatiya999/jarvis/living/CaptureSheet.kt` provides quick inbox capture with an autofocused `OutlinedTextField` (showing the keyboard and respecting `imePadding`), `Save` (`actions.capture` -> `host.note`), `Cancel`, and Stealth-safe copy; horizon chips were omitted because `LivingActions.capture` accepts only `text`.

No needs from Step 1.

## 84/3.1 Lane 2: Coach (chat, voice, inline triage, weekly review)

`app/src/main/java/com/kbhatiya999/jarvis/living/CoachPane.kt` and `app/src/main/java/com/kbhatiya999/jarvis/living/CoachCards.kt` implement Coach inside `LivingLook`: reuses `JarvisViewModel` chat threads, message folding, `sendText`, `talkNow` / `toggleVoice`, Rant Mode controls, `pendingConfirm`, chat list (`Chats` / `New` / delete confirmation), and `"You can say"` hints (plus stage persona prompt buttons when not in Stealth). Messages render as `LivingCard`s (Jarvis left, you right, using `LocalLook`), a composer `LivingCard` provides text input plus `Send` and `Talk` `LivingButton`s, `vm.listening` triggers `host.react(Cue.LISTENING)`, inline inbox triage (`host.reads.hub()` `INBOX` count > 0) opens `LivingRoute.List(ListKind.INBOX)`, and the Weekly review card opens `LivingRoute.List(ListKind.REVIEW)`. Stealth Mode scrubs message text, hides folded step details and persona prompts, and masks thread titles/previews. No Gemini hand-off is present.

## 84/4.1 Lane 3: Explore, the shared list, Project detail and the item sheet

`app/src/main/java/com/kbhatiya999/jarvis/living/ExplorePane.kt` implements `ExplorePane` (top search field calling `host.reads.search(query)` with matched query tokens highlighted in `LocalLook.current.accent`, calm empty state with a clear button, and the seven-list hub card of `LivingRow`s with counts) and `ListPane(kind, host)` (one shared list layout with section cards, calm empty states with one helpful button, project navigation for `opensProject`, and per-row quick actions). `app/src/main/java/com/kbhatiya999/jarvis/living/ItemSheet.kt` provides the living-look `ModalBottomSheet` (`ItemSheet`) with Done (`host.done`), Move (`Today`/`Week`/`Month`/`Someday` via `actions.move`), Waiting (`actions.waiting`), local Snooze (`actions.snooze`), Pick date (`actions.pickDate`), and Drop (`actions.drop`, honestly stating it queues for Gemini), calling `host.note(outcome)` on every action. `app/src/main/java/com/kbhatiya999/jarvis/living/ProjectPane.kt` renders `ProjectPane` with the outcome line, highlighted next step with a "Next step" primary button, ordered steps, hurdles with if-then plans, and waiting-for rows with who and since.

Needs from Step 1: `ListRow` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt` does not yet carry matched-word tokens for fuzzy or synonym hits, and `LivingRow` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingKit.kt` takes a plain `String`; `ExplorePane` currently highlights exact query token matches in `LocalLook.current.accent` when not in stealth and falls back to `LivingRow` otherwise.

## 84/5.1 Lane 4: coaching windows, notifications, settings sheet and hand-over

- **Coaching windows (`app/src/main/java/com/kbhatiya999/jarvis/living/CoachingWindows.kt`):** Added `sealed class CoachingWindow` (`MorningPlan`, `FocusStart`, `DoneCelebration`, `EveningShutdown`, `WeeklyReviewPrompt`), the `CoachingWindows.show(window)` / `dismiss()` state holder, and `CoachingWindowHost(vm, host)`. Each window renders full-bleed over a dimmed `look.sky` scrim using `LivingCard`, serif `LivingType.heading`, one line of persona-led copy (Default Jarvis or stage persona via `LocalLook`), one primary `LivingButton` and a `"Not now"` secondary button (single `"Continue"` button on `DoneCelebration`), reacts with `host.react(window.cue)` when raised, and shows a plain Stealth version (`safe(...)`, neutral labels, no persona words) when `LocalStealth.current` is true.
- **Hand-over (`app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt`):** `HandoverPane(vm, host, modifier)` reads `observeQueue(vm)` (same `QueueView` source as `app/src/main/java/com/kbhatiya999/jarvis/QueueSheet.kt`), displays the queued count, auth/skill/split/failed-write warnings, queued items with `Drop` (`dropWaiting`) / `Undo` (`undoChange`) masked through `safe(...)` in Stealth, and a primary button calling `vm.go("gemini")` because `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/HandOffOnlyInGeminiTabGuardTest.kt` currently restricts `handOffBacklog` and hand-off labels to GeminiTabScreen (removed in 84/9.1), `app/src/main/java/com/kbhatiya999/jarvis/GeminiHandOff.kt`, and `app/src/main/java/com/kbhatiya999/jarvis/GeminiAccountWatcher.kt`.
- **Living settings sheet (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingSettingsSheet.kt`):** `LivingSettingsSheet(vm, onClose, modifier)` provides the `MemorySettings.livingUi` switch, `MemorySettings.revealSpeed` (`"quick"`, `"peek"`, `"linger"`) choice via `LivingButton`s, and `"More settings"` (`vm.open("settings", null)`).
- **Notifications mapping (existing notification code unchanged):**
  - Morning check-in (`WakeReason.MORNING` via `AndroidProactive.offerTalk` opening `day-plan` in `app/src/main/java/com/kbhatiya999/jarvis/AndroidProactive.kt`, and `FullScreenPersonaAlertActivity` with `PersonaGifPurpose.WAKE_GREETING` in `app/src/main/java/com/kbhatiya999/jarvis/FullScreenPersonaAlertActivity.kt`) → `CoachingWindow.MorningPlan`.
  - Routine / focus wake (`ActiveModeService.wakeAfterGoogle` / `CoachStageEvent.FocusStart` in `app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt`, `PersonaGifPurpose.FOCUS_REHEARSAL`) → `CoachingWindow.FocusStart`.
  - Hard-deadline / overdue / urgency alerts (`AndroidProactive.inferStagePurpose` → `PersonaGifPurpose.URGENCY_NUDGE`, `AttentionKind.HARD_DEADLINE_SLIPPING`, `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/agent/TimedReminders.kt`) → no popup since 86/1.8.
  - Interrupted / missed / calm-recovery cues (`CoachStageEvent.CalmRecovery`, `PersonaGifPurpose.CALM_RECOVERY`, `WakeReason.RETRY` notification fallback) → no popup since 86/1.8.
  - Task completion celebration (`CoachStageEvent.TaskDone`, `PersonaGifPurpose.CELEBRATION_DONE`) → `CoachingWindow.DoneCelebration`.
  - Evening wrap (`WakeReason.EVENING` / `DayClose` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WakeLifecycleOps.kt`) → `CoachingWindow.EveningShutdown`.
  - Weekly review prompt (`Reviews.Due` / `Reviews.wrapLine` in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Reviews.kt`) → `CoachingWindow.WeeklyReviewPrompt`.
  - Queue / hand-off notifications (`GeminiHandOff.offerTab`, `GeminiHandOff.changesReady`, `AndroidProactive.offerHandOff` opening `MainActivity.EXTRA_OPEN = "gemini"` in `app/src/main/java/com/kbhatiya999/jarvis/MainActivity.kt`) → `LivingRoute.Handover` (`HandoverPane`).
- **Needs from Step 1:**
  1. Wire `LivingShell` (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt`) Settings button (`LivingHost.openSettings` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingHost.kt`) to open `LivingSettingsSheet(vm, onClose = ...)` instead of jumping straight to `vm.open("settings", vm.screen)`.
  2. In `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/HandOffOnlyInGeminiTabGuardTest.kt`, allow `HandoverPane.kt` to call `memory.handOffBacklog(...)` directly (or keep `vm.go("gemini")` until `84/9.1` replaces GeminiTabScreen (removed in 84/9.1)).
  3. Add shell navigation from the queue sheet / top bar in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt` to `LivingRoute.Handover`, and route notification / coach triggers (`AndroidProactive.kt`, `MainActivity.kt`) to `CoachingWindows.show(...)`.

## 84/6.1 Lane 5A: inbox list, waiting since, routine trigger and status, focus timer, snooze, bulk triage, step order

Built `LivingPhoneData` (`LivingReads`, `LivingActions`) and `install(jarvis)` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt` behind `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt`:

- **Reads & sync mapping:** Maps `WorkingSet`, `NowPicker`, `RoutineSchedule`, `CatalogueEntry` (with local overlay), `journalEntries`, `weeklyReviewStages()`, `readinessItems()`, and `searchHere(...)` to `TodaySnapshot`, the 7 `HubRow` counts and `ListPage` views (`INBOX`, `NEXT_ACTIONS`, `CALENDAR`, `WAITING`, `HORIZONS`, `REVIEW`, `REFERENCE`), `ProjectDetail` (outcome, area, due date, ordered steps, hurdles with if-then protocols, waiting items), and `search`.
- **Direct writes & fallbacks:** Routes `done`, `move` (horizon `today`/`week`/`month`/`future`), `waiting`, `snooze`, and `pickDate` through `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TieredWall.kt` (`DIRECT_NODE_STATEMENT`, returning `APPLIED` when eligible online or `SAVED_WILL_SYNC` when queued/offline or for routine daily ticks), exposed via pure-Kotlin bridges in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowActionOps.kt` and `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt`. `drop` queues a Gemini reorg drop (`QUEUED_FOR_GEMINI`) and `capture` writes to the inbox (`APPLIED` or `SAVED_WILL_SYNC`).
- **Offline copy extensions:**
  - Inbox note titles list (`WorkingSet.InboxItem` + `inbox` query/section) in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt` and `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`.
  - `:Want.waiting_since` timestamp recorded by `TieredWall`, `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/DirectKnob.kt`, `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ItemMutations.kt`, `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WorkingSet.kt`, `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt`, and `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Overlay.kt`, plus documented in `docs/SCHEMA.md`.
  - Project steps are ordered by `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/StepOrder.kt` (open first, `DEPENDS_ON`, due date, age), used by `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ItemMutations.kt` and `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt`.
  - Per-item local snooze expiry stored locally alongside `next_nudge_at` updates so snoozed items stay hidden from Today and Next actions until the snooze elapses.
- **Wiring note for `84/9.1`:** `LivingData.reads`/`LivingData.actions` are not wired outside `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt`; the switch-over calls `install(jarvis)` at startup.
- **Left out (too large for this lane):** Routine trigger controls, focus timer state, and bulk triage actions.
- **Needs from Step 1:** None.

## 84/7.1 Lane 5B: video packs and limits, search matched words, journal and note text offline

- **MP4 packs, unified clip slots and limits:** `app/src/main/java/com/kbhatiya999/jarvis/persona/PersonaPacks.kt` updates `PersonaPacks.art` to return `.mp4` clips as `Art.clip` (preferring `.mp4` for ExoPlayer while keeping animated WebP working), maps the unified slots (`greeting`/`wake_greeting`, `back_to_work`, `listening`, `celebration_done`, `peek`, `delayed`, `calm_recovery`, `urgency_nudge`, `focus_rehearsal`, `special_move`, `random_stage`), and falls back unknown or missing slots to `random_stage`. `app/src/main/java/com/kbhatiya999/jarvis/persona/SafPackInstaller.kt`, `app/src/main/java/com/kbhatiya999/jarvis/persona/PersonaPackStore.kt`, and `app/src/main/java/com/kbhatiya999/jarvis/persona/PersonaPackImporter.kt` validate and install SAF `.zip` packs with `.mp4`/`.webp` clips, unified slots (normalising unknown slots to `random_stage`), a 300 MB total pack limit, and a 40 MB per-clip limit with clear refusal messages (leaving `PackMode.BUNDLED` on the strict 5 MiB `PackInstaller` path). `app/src/main/java/com/kbhatiya999/jarvis/living/PackSlots.kt` bridges manifest slot strings to `Cue` in `app/src/main/java/com/kbhatiya999/jarvis/living/PersonaLayer.kt`.
- **Search matched words:** `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/WordIndex.kt` and `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Bm25TrigramSearch.kt` add `matchedWords: List<String> = emptyList()` to `Hit` (keeping existing 3-argument callers compiling), populated from matching document surface words via `Words.surfaceTokens`, plus `Words.highlightRanges`. `app/src/main/java/com/kbhatiya999/jarvis/living/PackSearchHighlight.kt` adds `highlightMatches` and `PackSearchRow` (accent highlight via `LocalLook`, masked in Stealth).
- **Journal and note text offline:** Journal entry text is already cached offline in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Journal.kt` (`JournalStore`, up to 200 entries in `journal.json`) and stays excluded from `WordIndex` per `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/JournalTest.kt`. For note text, `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/Catalogue.kt` now reads a bounded `:Note` snippet (`left(n.body, 500)`) as `CatalogueEntry.body: String? = null` (serialized in `catalogue.json` and indexed in `Catalogue.asDocs`; `Note.body` is already in `docs/SCHEMA.md`), and `core-memory/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemoryModels.kt` plus `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ItemMutations.kt` carry `ItemDetail.body: String? = null`.
- **Needs from Step 1:** add `val matchedWords: List<String> = emptyList()` to `ListRow` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt` so `LivingReads.search` can forward `Hit.matchedWords` to `PackSearchRow`; optionally add `body: String? = null` on the living note/detail model in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPorts.kt` to display cached note text offline.

## 84/8.1 Lane 6: Studio for Default Jarvis (pack 0) and MJ (pack 1) with the unified clip slots

Unified the Studio manifest, templates, validator and exporter around all 11 clip slots (`wake_greeting`, `back_to_work`, `listening`, `celebration_done`, `peek`, `delayed`, `calm_recovery`, `urgency_nudge`, `focus_rehearsal`, `special_move`, `random_stage`), supporting an optional `.mp4` or animated `.webp` clip, optional per-slot still (`purpose` optional on stills), optional `.ogg` audio line in Jarvis's own voice (no cloned real-person voice), and `coach.linesByPurpose` text lines:

- **Schema and validator:** `tools/persona_studio/schema/manifest.v2.json` and `tools/persona_studio/validate.py` add the 11 `$defs.purpose` slots, optional `purpose` on stills, `.mp4` in `allowedExtensions`, and relaxed clip dimensions/fps with a 40 MiB (`41943040` bytes) clip cap, 300 MiB (`314572800` bytes) imported (`--saf`) total cap, and 5 MiB (`5242880` bytes) `--bundled` cap while preserving the 2 MiB non-clip entry cap for existing fixtures (`tools/persona_studio/tests/fixtures/README.md`).
- **Exporter, media, UI and API:** `tools/persona_studio/core/pack.py` enforces the 300 MiB total / 40 MiB per-clip imported caps and 5 MiB bundled cap before and after zipping; `tools/persona_studio/core/media.py` adds `make_mp4_clip` and `probe_video` (`MP4_CLIP_MAX = 40 MiB`); `tools/persona_studio/app.py` and `tools/persona_studio/api.py` expose all 11 slots and `clip_format` (`"webp"` or `"mp4"`).
- **Default Jarvis (pack 0) and MJ (pack 1) templates and folders:** `tools/persona_studio/templates/persona_prompt.json`, `tools/persona_studio/templates/mj.values.json`, `tools/persona_studio/templates/default.values.json`, and `tools/persona_studio/core/persona_template.py` render `linesByPurpose`, `clip_prompts` and `still_prompts` for all 11 slots; `tools/persona_studio/personas/_template/persona.json` and `tools/persona_studio/personas/mj/persona.json` add all 11 slots; `tools/persona_studio/personas/default/persona.json` and `tools/persona_studio/personas/default/prompts.json` add Default Jarvis (cool-toned humanoid in a navy coat, cyan accents, night sky world) with image/video generator prompts and Jarvis-voice notes for every slot.

Needs from Step 1: none. (Lane 5B (`84/7.1`) aligns Kotlin `PackLimits` / `ManifestParser` with the `.mp4` extension, 11 slots, and 300 MB / 40 MB caps.)

## 84/10.1 Sources: everything shown about a persona can be checked

Rule from the owner: nothing is attributed to Michael Jackson without a source the person can open. `app/src/main/java/com/kbhatiya999/jarvis/living/Sources.kt`
(top bar, "Sources", not in Stealth) lists every picture, clip and sound of the installed pack with the pack's credit, licence and link, opened only
on a tap, and says that the lines are written by Jarvis and the background is drawn by the app. The line shown over the persona during a reveal is
marked "Jarvis coach line, not a quote", and the persona speaks as "MJ coach (AI)". The unsourced motto and exclamation catchphrase are gone from the
built-in persona and the Studio template, and its style instructions forbid imitating or quoting him. `tools/persona_studio/personas/mj/quotes_evidence.json` is the evidence ledger (two entries with an opened page, the rest listed as unverified
leads). Not done: showing ledger quotes in the app, filling the other slots,
and the classic persona settings screen can still fetch pictures and sounds that carry no source.

## 84/9.2 Guided weekly review

`app/src/main/java/com/kbhatiya999/jarvis/living/ReviewFlow.kt`: three stages with their summaries. Get clear: decision cards, inbox and journal,
stale items, audit marks. Get current: day mode, gaps, overdue nudges, waiting for, the next 14 days, stalled projects. Get creative: someday and
areas. Start review, the Gemini weekly review and the graph audit are here. The classic persona banner is not carried over.

## 84/9.3 Day planning

`app/src/main/java/com/kbhatiya999/jarvis/living/DayPlanFlow.kt`: anchors (add, edit, remove) and free windows, today by morning, afternoon and evening
with warnings, hurdles, done and moves, picking next actions, talk it through and "Plan in Gemini". The plain helpers moved to
`app/src/main/java/com/kbhatiya999/jarvis/DayPlanModel.kt`.

## 84/9.4 Journal reading and editing

`app/src/main/java/com/kbhatiya999/jarvis/living/JournalFlow.kt`: write or talk an entry with moods and visibility, entries by day with a word or mood
filter, read again, and delete behind a second tap. Stealth masks the words. `LivingPage`, `LivingChips` and `LivingField` in the living kit serve the other flows.

## 84/9.5 One item: dates, blockers and waiting

`app/src/main/java/com/kbhatiya999/jarvis/living/ItemFlow.kt` carries the classic item screen over: done, wait for, pause, resume, "Blocked" with the
reason (recorded as a hurdle), horizon, time of day, context, deadline and appointment times, nudges, a project's next actions and add, and history.
It opens from the item sheet's "Details".

## 84/9.6 Gemini hand-off in the living UI

`app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt` now does everything the classic Sync tab did: the queue with drop and undo, queueing
sort and basics requests, hand over to the app, the web or the clipboard, failed writes, skill status, reconnect and the connection test.
`HandOffOnlyInGeminiTabGuardTest` allows it beside the classic tab until the switch-over deletes that file.

## 84/9.7 The media downloader goes; operational coaching is Jarvis

The photo, GIF and audio vaults no longer download anything or read what was downloaded before: pictures and clips come from the user's own
folder or an imported pack (media work is in `tools/persona_studio`). The coaching windows speak plain Jarvis; only the done celebration keeps a
persona line.

## 84/9.1 Switch-over: the old screens go

One shell. The classic chat, Now, Review, day plan, Structure, item, Sync, Journal and stage screens, their bottom bar and rail, the queue pill and
the "Living world" switch are deleted. `MainActivity` shows `LivingShell` for every name in `LIVING_SCREENS` and the settings and setup forms
for theirs. A notification, a voice request or a settings page still asks by the old name (`vm.open("gemini")`, `"day-plan"`, `"item"`), and the
shell turns it into its own route. Wake is a button in the dock. The hand-over lives in `app/src/main/java/com/kbhatiya999/jarvis/living/HandoverPane.kt`
and planning with Gemini in the day plan and weekly review flows. Guard tests that only described the old layouts are deleted. Rollback: `4258615`.
Sections above that mention the classic screens or the switch describe how it was before this change. Not checked on the phone yet.
