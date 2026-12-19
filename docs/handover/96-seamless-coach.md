# Plan 96 · A seamless coach: voice tone, the guest appearance, and handover, In-Tray and sync (future drafts)

Status: **planned 2026-12-16 with the product owner, UX, GTD and PARA agents, not built.** Every item is a future draft (an `F` number): do not build one without the owner's word. Source lines were checked by the agents; where code and this page disagree, the code wins.

Goal: Jarvis sounds calmer and more exact, the persona appears as a short guest and then hands over to Jarvis, and capture, In-Tray, handover and sync feel like one quiet flow, with Gemini doing the deep thinking.

## A. Voice tone and the guest appearance

### 1.1F Tone in the voice prompt, cited as 96/1.1F

> FUTURE DRAFT

Per moment, by wording and length cap only (the live audio is model-made, so pace and pause numbers are guidance, not settings): wake 2 words ("Yes?"), nudge one item plus a reason in 18 words or fewer, celebration crisp credit in 10 or fewer, urgent a calm fact plus a choice in 25 or fewer, calm recovery no shame and one small step in 22 or fewer, end of talk "Done." Keep the current voice and the 2 s silence for end of turn.

### 1.2F One audio gate, cited as 96/1.2F

> FUTURE DRAFT

Stage cues skip audio focus and the call check today (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingLines.kt`). Send every cue through the one stage sound gate (sound on, not quiet, not Stealth, not on a call) and duck or cancel a cue the moment the mic opens.

### 1.3F The guest beat, cited as 96/1.3F

> FUTURE DRAFT

One small coordinator (idle, trigger, guest, handover) in place of scattered `reveal.play` calls. Triggers: first open of the day, a last-task or In-Tray-zero finish, a hard deadline under 45 minutes, the first miss of the day, and the user's own peek. Never on Search, Settings or tab switches, or during a call or voice session. At most one unrequested beat per 2 hours (finish and peek exempt). It lasts 2 to 3.5 s; any touch settles it in 180 ms. It never speaks Jarvis's words and never carries the action: the line ends, then Jarvis states the one next action. Stealth: no persona, no beat.

### 1.4F The persona line, cited as 96/1.4F

> FUTURE DRAFT

One short line, labelled as a Jarvis coach line and not a quote; never a made-up quote and never "Sir". It never changes which task Jarvis picks. Sources open from the peek.

### 1.5F Veil crossfade instead of cuts, cited as 96/1.5F

> FUTURE DRAFT

Entry: the reading veil parts (0.78 to 0.15 over 260 ms) and the still pushes in; exit: the veil returns over 380 ms and the orb pulses once. The content changes underneath with no blink.

### 1.6F Touch settles the beat, cited as 96/1.6F

> FUTURE DRAFT

A non-consuming pointer handler settles the beat in 180 ms and the touch still reaches the screen.

### 1.7F The orb carries the voice, cited as 96/1.7F

> FUTURE DRAFT

With the bare shell there is no text surface for a nudge. Show output level as a soft halo on the orb so speech has a visible home.

## B. Handover, In-Tray and sync (GTD)

### 2.1F One calm sync indicator, cited as 96/2.1F

> FUTURE DRAFT

Quiet when caught up; "Syncing · N" when work is queued or the phone is offline; "Needs attention" only for a real sign-in, skill-version or write failure, and tapping it opens the fix. Never the words Neo4j or PhoneChange. Today only Calendar shows the sync banner because the bare shell hides the top bar.

### 2.2F Offline is not signed out, cited as 96/2.2F

> FUTURE DRAFT

A network drop must show "Syncing · N", never a sign-in prompt. Checked 2026-12-16: the phone-side status already means signed out only when memory is not set up (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt`); what is left to check is the attention flag read by `syncBlocked`.

### 2.3F A true "changed" count, cited as 96/2.3F

> FUTURE DRAFT

Count only real incoming Gemini results in the changed total (today it counts the talks ready to hand over). Needs a new source of incoming results first.

### 2.4F Ask Gemini on an In-Tray item, cited as 96/2.4F

> FUTURE DRAFT

One tap on an item: flush the queue first, send the item ids, the project and area names and a ready prompt together, open Gemini in Task mode, return to the app after. No copy and paste. Worth a hand-off: ambiguous or multi-loop items, planning a new multi-step project, the weekly review creative stage, a stalled project. Quick decisions (trash, two-minute, next action, waiting for, calendar, tickler, someday) stay on the phone.

### 2.5F Offline writes show locally, cited as 96/2.5F

> FUTURE DRAFT

An offline V2 write is queued without a visible local change today. Project it into the local view so the user sees it at once.

### 2.6F "+ Next action" on a stalled project writes to the project, cited as 96/2.6F

> FUTURE DRAFT

It captures to the In-Tray today. The user has already decided the action, so write it straight to the project. Needs a new direct phone write for a task under a project; none exists yet.

### 2.7 One stalled rule, cited as 96/2.7

Built 2026-12-16. `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/NowActionOps.kt` now uses the same rule as the Projects index in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingV2.kt`: no open next action, no open waiting-for, and no upcoming linked calendar event. The earlier version counted only next actions.

### 2.8 Weekly review window and cap line, cited as 96/2.8

Built 2026-12-16. The review shows the last two weeks and the next four (`app/src/main/java/com/kbhatiya999/jarvis/living/ReviewStepper.kt`), and the Projects List line in `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/WeeklyReviewStages.kt` no longer prints the focus cap.

## C. PARA filing and the Gemini hand-off

### 3.1 Small PARA fixes, cited as 96/3.1

Built in part 2026-12-16: a paused project (stored as waiting, paused) no longer gets an active Projects folder (`app/src/main/java/com/kbhatiya999/jarvis/living/LivingV2.kt`), and a queued file-to-reference now shows its waiting-for-Gemini line (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/V2Ops.kt`). Not done: letting typed notes count as support, and Projects as extract targets. The PARA rule sends reusable notes to Resources or Areas, so Projects stay out; typed notes need the owner's word.

### 3.2F Local projection and conflict check for the v2 ops, cited as 96/3.2F

> FUTURE DRAFT

Check that para_move, complete_extract and file_reference have wire values in the reorg request; if not, add them so the local overlay and the conflict check run. Then add Rename to the folder sheet. Phone-direct (projected locally, Gemini confirms): move to a pillar, archive, reactivate, rename. Gemini deep thinking: where an inbox item belongs, merging folders or areas, restructuring, extracting reusable notes. Gemini and the graph win a conflict; the item drops the phone's overlay and the summary says "not applied".

### 3.3F The project cap leaves the PARA schema, cited as 96/3.3F

> FUTURE DRAFT

Remove the project-needs-an-Area flag and the active-project cap of 8 from the Gemini skill, the schema doc and the docs; if the cap stays it lives only in the coach layer (the Focus star). Needs the owner's word: it reverses the schema text of plan 87.

### 3.4F Complete and Extract apply shape, cited as 96/3.4F

> FUTURE DRAFT

A Gemini apply shape that promotes the reusable notes before the folder moves to Archive.

### 3.5F Docs catch up with the code, cited as 96/3.5F

> FUTURE DRAFT

Bring `docs/ARCHITECTURE.md`, `docs/BEHAVIOR_SPEC.md` and `docs/SCHEMA.md` in line (queue pill instead of the strip, schema version, the cap).

## Cut

The full-screen coaching cards, the tab-switch curtain, mixing text-to-speech during a voice session, snooze on next actions (check first what snooze and swap for today act on), the next-actions section and health dots on an Area page, Due and Waiting rows on a project folder page, the Reference layer, and the legacy Explore and Review panes (unchecked).

## Owner decisions this plan needs

1. Zero-chrome shell versus Monolith bars: the bare shell hides the strip, so a nudge has no text surface (1.7F, 2.1F).
2. Proactive speech: the app asks first with a Talk button today; spoken nudges would reverse that.
3. Battery Saver: should event beats still fire at half amplitude (the plan says yes)?
4. Remove the PARA project cap from the skill and schema (3.3F).
5. Confirm the old chat's four tabs and two-row strip notes are stale (D-054).

Build order, smallest first: 2.2F, 2.1F, 2.3F, 3.1F, 2.6F, 2.7F, 2.8F, 1.2F, 1.1F, 1.3F with 1.5F and 1.6F, 2.4F, 1.7F, 3.2F, 3.3F with 3.4F, 3.5F.
