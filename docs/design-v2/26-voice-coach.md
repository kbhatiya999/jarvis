# Voice coach: decisions and to-dos

> **Overruled by the owner, 2026-12-27. Do not build from this page yet.** Jarvis must speak first and converse hands-free with the
> phone locked on a table: no tap, no Talk button. If something needs the app, it asks for an unlock and then does it. The "talks only
> after a tap" answer (by proxy) and everything built on it below is to be redone.
> Private things may be said aloud too; when in doubt it first asks whether it can speak freely.

**Status: agreed 2026-12-27** by methods, wellbeing, design, voice, lead and the human proxy (the proxy from a
description only). Nothing here is built. The owner says go. Read from code, not tried on a phone. "Built" means merged and `tilt:build` passed. Free tiers only,
Android only, `shared/` stays iOS-compatible.

## The idea

Jarvis coaches as a short conversation about one thing: why now, one question, a few answers, then a change you can undo.
A notification, the orb, Review and voice all open that same conversation.

## The knock question

**Decided by proxy, the owner can overrule:** Jarvis may knock with one buzz and text. It talks only after a tap.
This partly reverses [86/2.2](../handover/86-coach-rebuild.md), which removed unasked pitches, so it needs the ADR below and the
owner's yes before any knock is built. Requirement W8 also applies: only after a yes, few, quiet hours, easing off when ignored.

### ADR draft (not yet in DECISIONS.md)

> **Coaching may knock again.** 86/2.2 removed unasked coaching pitches. A coaching kind may post one quiet buzz with text, only after
> an explicit yes to knocking for that kind. Jarvis never speaks until the person taps. At most 2 coaching knocks a day. Two "Not now"
> or ignored knocks pause that kind until the person turns it back on. Pausing never hides a due review, a missed deadline or a stalled
> project. Own reminders, hard deadlines, bills and the weekly call are not counted and never paused. The old ad-style pacing is not
> revived.

## Domain (`:domain`, still depends on nothing)

| Piece | What it decides |
|---|---|
| `CoachingSession` | kind, subject, why now, one question, typed answers, proposed change, ending. States: knocked, talking, folded, finished. |
| Folding | swiping away, going quiet or "Not now" writes nothing. Reopening resumes the same question. |
| Knock gate (one only) | explicit consent per kind, daily budget, quiet hours, Do Not Disturb, calls, driving, Payment mode. Takes over `SpeakPolicy`'s gate and reuses `NudgePolicy` and `QuietHoursRule`. |
| Subject rule | actions, and projects with no next action. Never feelings, health, people, guesses or captures. Own reminders are not coaching and still ring. |
| No guilt | no failure counts, streaks or "how did it go". Other ages and counts are allowed (G7, G10). |
| Outcomes | done; smaller physical next action; return date (deferrable again); hand off (who, what, since when); someday; drop. |
| Changes | a yes goes through `TypedChangeValidator`; receipt and Undo. A spoken yes counts only while the change is shown. Flexible actions never become time slots; nothing is dropped without the person choosing. |
| Stop | works at once (button offline, also by voice in a live talk), with no why. Stop ends the talk. Quiet also stops all coaching knocks until turned on again. |
| Heavy words | `DistressCheck` and `HeavyMoment`: drop persona, speak plainly, one tap to a trusted person and an emergency line the owner supplied (never an invented number), no coaching for 24 h. Own reminders still ring. |
| Data warning | accepted once and recorded before the first live talk. |
| Why this? | every session can say why it was opened. |

A knock-started session has one question and at most 3 turns. A review or clarify you start has no turn limit.

**Ports:** `Knock`, `Say`, `Converse`, `PhoneFacts` (can notify, vibrate, sound, hear, connect). Models, keys, quota and prompt
wording stay in adapters. A live tool call only proposes; the domain waits for a shown yes. Detectors that read the store stay in
`core-coach` and return domain candidates.

**Kinds:** Rescue and Pre-event (only with a lead time you set). Post-event only for a passed hard deadline. Bookend is shown, not
talked. The kinds are not modes or settings.

## Keep

- Deadline alarms and own reminders.
- Weekly review and clarify (Musts G3, G19, G20): you start or book them and they resume. The weekly call knocks once on your day.
- Morning: today's commitments are shown, not talked (G18, H1).
- A time you set: buzz and text.
- Day Plan "Talk it through", until the session replaces it.
- Active, rant and journal modes, tiles and Talk buttons: not part of this round.

## Remove (each needs the owner's yes; see V9)

Unasked pitches and spoken openings, `AttentionPacer`, band-end, `lookAroundNow`, the In-window and Transition kinds, "how did it go",
the unprompted morning talk, the app-opened prompt, persona flavour in openings, coaching pacing settings, coaching rules written inside
prompt strings, the coaching full-screen or overlay, the Review "Coach by voice" button, the `test_attention` intent extra.

## Found broken or risky

- **Silent notification volume.** On a phone, notification volume was 0 while ring and alarm were up. A normal reminder is then silent
  and the app says nothing (V1).
- **"Coach by voice" in Review looks broken.** The talk is marked unprompted (`VoiceEditUseCase.kt:412-456`), which the ask-first rule
  refuses (`VoicePolicy.kt:100`, `:156`). A tap should always answer "Voice is busy or quiet", after counting the pitch as shown (V2).
  Read from code; not tried.
- A notification's Talk passes only the words (`AndroidProactive.kt:108`), so the coaching instruction seems to be lost (V6).
- An exported activity accepts `test_attention`, so another app can force a pitch (`MainActivity.kt:199`).
- Live voice audio reaches the provider before the distress check, which reads the transcript (`ActiveModeService.kt:710`).
- `HeavyMomentStore.kt:435` makes its own TextToSpeech, although `SystemVoice` is meant to be the only owner.
- Voice can match the wrong item by title ([voice actions](../voice-coach/actions.md)). A session must carry the item id.
- Not measured: what one coaching talk costs on the free tier (V3 records it).

## To-dos, in order

"Owner yes" is on top of the go-ahead for the whole plan.

### First slice: usable on the phone

#### V1. Warn when reminders are silent

- **Changes:** `app/` checks notification volume and the channel; one line with a button to sound settings.
- **Done when:** with notification volume at 0 the app says reminders will be silent; the line goes when volume is up.
- **Owner yes:** no.

#### V2. Coach one item with buttons, offline

- **Changes:** `:domain` `CoachingSession` (Rescue) and its tests; an `app/` card opened from Review, replacing "Coach by voice".
- **Done when:**
  - In Review, tapping Coach on an item shows "Done, shrink it, move it, let it go?" with "Not now". It works in flight mode.
  - Every follow-up can be answered by tapping. Shrink offers a typed box for the smaller step; saying it comes with V3.
    Move offers two or three dates and Pick. Let it go opens Someday, Hand off and Drop. The keyboard opens only if chosen.
  - Move sets a return date, never a time slot. A project is offered a next action.
  - A choice shows a receipt with Undo. "Not now" changes nothing.
- **Owner yes:** yes, the old button goes.

#### V3. Talk it through

- **Changes:** `Converse` and `Say` ports. The live voice adapter gets the session's item id and facts, and sends only that item's
  facts. The voice is labelled as AI. A one-time warning before the first talk says that voice, transcript and item facts go to
  Google, which may use free-tier data, and that live voice reaches the provider before the distress check.
- **Done when:**
  - From the V2 card, "Talk it through" has Jarvis name that item and ask one question. Nothing changes until a yes, and a spoken yes
    counts only while the change is shown.
  - Both sides show as large subtitles and the answer buttons stay visible.
  - With sound off the card says "Sound is off. Read along" with a button to sound settings. The app never raises the volume.
  - Offline, out of quota, warning declined or connection lost: the same question and buttons stay, and one line says why.
  - Swiping away or going quiet folds without writing; reopening resumes the same question.
  - The tokens of one talk are recorded from a phone trial.
- **Owner yes:** no.

#### V4. Stop and heavy words

Ships with V3, not after it.

- **Changes:** session rules in `:domain`; safety speech through `SystemVoice` on a path no quiet or persona setting blocks.
- **Done when:**
  - The Stop button ends it at once, also offline; saying "stop" ends a live talk. Quiet stops all coaching knocks until turned on again, and says so.
    It never silences your own reminders, hard deadlines or bills.
  - Swiping away or going quiet writes nothing, and reopening resumes the same question.
  - A test phrase of danger gets plain words, one tap to the trusted person and the owner's emergency line, and no coaching for 24 h.
    Own reminders still ring.
- **Owner yes:** no. The owner supplies the trusted person and the line.

### Then

#### V5. One knock gate

- **Changes:** the gate moves into `:domain` behind `Knock` and `PhoneFacts`. Knocks are off until an explicit yes to knocking for that
  kind; using or tapping a kind is not a yes; it can be turned off at any time.
- **Done when:** tests show that without a yes there is no knock, quiet hours and Do Not Disturb hold it, and own reminders still ring.
  Nothing changes on screen yet.
- **Owner yes:** no.

#### V6. Knock, then tap to talk

- **Changes:** the notification adapter opens the same session by id.
- **Done when:**
  - A chosen test item buzzes once with text and stays quiet. The knock has "Not now" and a button naming what it opens ("Open: <item>"), and is never full screen.
  - A locked screen shows no item words; the button says "Open coach".
  - A Rescue knock comes only for a task the person picked or agreed to revisit, and never says how long it has waited.
  - Two "Not now" or ignored knocks pause that kind until the person turns it back on. Home shows one line saying which kind is
    paused, with "Turn on again".
  - Pausing never hides a due review, a missed deadline or a stalled project.
- **Owner yes:** yes, ADR.

#### V7. Pre-event, passed deadline, weekly call

- **Changes:** detectors in `core-coach` return candidates to the gate; the weekly review resumes.
- **Done when:** an appointment without a lead time offers "Buzz me before this?" on screen (10 or 30 minutes); the weekly call comes
  only on a day the person chose (until one is chosen, Review asks which day) and says what it wants ("10 minutes to see what is stuck. Stop any time."); a set lead time gives one knock; a passed hard deadline offers done, new date or drop; the weekly call opens at the
  first unfinished step, a skipped step is not marked done, and the review stays shown as due.
- **Owner yes:** yes, ADR.

#### V8. One door from everywhere

- **Changes:** orb, voice and Day Plan open the same session; coaching rules leave the prompt strings.
- **Done when:** the same item asked from orb, voice, Review and notification gives the same question and answers.
- **Owner yes:** no.

#### V9. Remove the old paths

- **Changes:** everything under Remove, in small changes, with their docs, tests and handover pages.
- **Done when:** each removal was asked in everyday words, saying what would be lost; each listed thing is gone, the build passes and nothing under Keep changed.
- **Owner yes:** **yes, per item.**

## Later round, not in this plan

Talked Clarify (G3 to G6) and talked Weekly Review (G20). Today's screens remain the way.

## Open

- Owner: overrule or accept the knock answer above.
- Cost of one live talk on the free tier.
