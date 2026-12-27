# 148 Say it your way, one book of turns, slipping goals

Plan written 2026-12-28. **Items 148/1.1, 1.2, 2.1, 3.1, 4.1, 4.2, 5.1 and 8.2 are built, 3.1 to 5.1 and 8.2 in part (2.1 to 5.1 and 8.2 not compiled or tested in their sessions); the other items are planned.** Sources: design [29](../design-v2/29-when-a-moment-passes.md) and
[30](../design-v2/30-say-it-your-way.md), ADR-050, ADR-052, ADR-053, and the proxy's later changes to 30: say anything first, slipping goals
before the web round trip, a plain web hand-over when there is no key, urgency with "ease off".

Number `x.y`: x is the wave. Items in one wave share no file and can be built at the same time. A wave starts when the one before is merged.
**Each wave ends in a release with something to try on the phone in under a minute.** Nothing is merged without the owner's yes. File names are a
guide; a builder who needs another file says so before editing it. `CoachVoice.kt` is why most waves hold one item.

## Now: only the owner or a phone can do these

- One working Gemini key from a free account, until its row says "Works". The keys screen and key rotation in the live talk are in the code,
  not tried on a phone. No key must not stall waves 1 to 4.
- Trial on the locked phone (V2 in [the to-do path](../low-level/9-todo-path.md)): test speaking and hearing separately, with listening Off,
  Active and Hyper; at once, after one hour, after two, with battery saver on. **If it cannot speak first, fixing that jumps the queue.** If only
  hearing fails, spoken answers still go ahead.

## Rules for every item

- A passed item is never shown or spoken.
- Words are saved before anything else, and the app never pretends it understood.
- Danger words (self-harm, medical emergency, abuse) are checked before saving or replying.
- Money, medicine and promises never go quiet by guesswork.
- Every release re-proves that the coach still speaks first on the locked phone.
- Waves 1 to 4 stay small, so the gym is not delayed. Gym reminders that ring today keep ringing until 5.1.

## Wave 1: nothing lost, nothing stale

### 148/1.1 The coach talk never drops a sentence (built, not yet run)

Built 2026-12-28. Not compiled, tested or tried on a phone yet.

- **Why:** offline, only fixed phrases were understood; anything else was thrown away.
- **Port and store:** `domain/KeptWords.kt` (`KeptWord`, `KeptWordsPort`, what counts as a sentence), `shared/.../memory/local/KeptWordsStore.kt`
  (`kept-words.json`; a damaged file is copied to `kept-words.damaged` first), `app/.../KeptWordsBox.kt` (lock, recordings in
  `filesDir/kept-words/`, not backed up). `AndroidPlatform.filesOnly` gives file access off the main thread.
- **Live talk (`CoachVoice.kt`):** the turn is saved on every transcript delta; taken out again for a bare answer, noise, exactly the instruction
  a tool carried out, or words that open help.
- **Offline talk:** `listenWithGrammar` runs a second recogniser without the word list over the same audio as it arrives, so a command is not
  slowed by a second pass. After a match it waits for about 1.5 s of quiet, 6 s at most. It checks danger before returning, then keeps words (one recording a
  turn) and says so. A held, cancelled or refused listen keeps a real
  sentence silently. A missing speech model is spoken; `VoicePolicy` now lets the coach speak
  with no model and no key, and standby no longer needs either.
- **To sort:** `LivingPhoneData.inboxRows` lists kept words; `HorizonsPane.kt` shows Play, Add to inbox, Bin it (asks first), Skip; a recording
  stays after Add to inbox; `LivingShell.kt` redraws. ADR-054 covers keeping the audio.
- **Danger words:** `DistressCheck.kindOf` gives self-harm, medical or abuse; `HeavyMoment`, `HeavyMomentStore` and `HeavyMomentScreen` word
  each one. Medical and abuse show the emergency number first and do not pause coaching; abuse is never spoken aloud.
- **Tests:** `KeptWordsTest`, `KeptWordsStoreTest`, `HeavyMomentTest`.
- **Not covered:** a live talk keeps no audio, so speech the service never transcribes (connection lost mid-sentence) is lost. The unrestricted
  reading's quality, and two recognisers at once, are untried on the phone. The reminder itself does not show the words until 2.1. Words added to
  the inbox appear in To sort again only once the inbox has them.

### 148/1.2 Last night's dinner stays gone (built; tests not run here)

- **Why:** what the owner saw, and the gaps the review of `145/40.145` found.
- **Done:**
  - `domain/.../ItemMoment.kt`: breakfast/brunch, lunch, and dinner/soup/meal accept up to four describing words between the verb (`make`/`making`/`cook`/`eat`/`have`/`serve`/`grab`/`prep`) and the meal (blocking `over`/`from`/`at`/`on` etc.), and require the meal word to end the title or be followed only by time, `with ...`, or cooking tails (e.g. `in instant pot today`). `detectMeal` checks `title` and `textHint` separately after `SOCIAL_MEAL_RE` blocks `have`/`having`/`eat`/`eating`/`grab`/`grabbing ... <meal> with <person>`. Added `ItemMoment.CardLabels` and `ItemMoment.cardLabels(...)`: **Made it** / **Another day** (with **Not making it** inside confirming `"Drop this for good?"` / `"Yes, drop it"`; no direct permanent-drop button) for non-protected meals; **Paid** only when `isBill` or title starts with `pay`/`recharge` and names a `bill`/`fee`; defaults otherwise.
  - `core-coach/.../ItemMomentGate.kt`: added `checkStep(...)` (item's date `deadline?.dueMs ?: entry?.dueMs ?: intention.dueMs`, routine slots keep slot time) and `allowsStep(...)` (drop only on `PASSED`; on `QUIET` keep when `isOwn` or step's local date is after item's local date).
  - `core-coach/.../WakeCandidates.kt`, `Wake.kt`, `shared/.../AttentionUseCase.kt`, `WakeLifecycleUseCase.kt`: `WakeCandidates.steps` gates planned steps with `ItemMomentGate.allowsStep` when `clock != null`; `WakePlanner.next` accepts `catById` and passes `catById` and `clock` through; `AttentionUseCase` and `WakeLifecycleUseCase` pass `clock = c` (and `catById` in `planNextWake`); `WakeSituation.describeItem` uses the item's date (`dl?.dueMs ?: c.dueMs`) and `dueKind`.
  - `app/.../living/RedrawDay.kt`: `openLine` finds non-cancelled `local-rem:` reminders in `items.value` (not just `pending()`); `RemindedShape` titles rung reminders `"Reminder rang: ..."`, re-arms them with `moveById(..., includeRung = true)`, and both **Done** and **Stop reminder** dismiss rung reminders with **Undo** via `restore`.
  - `app/.../living/TodayNext.kt`: `NextStepCard` applies `ItemMoment.cardLabels` without a direct permanent-drop button; **Tomorrow** moves a dated meal via `pickDate` (with Undo) and moves a `local-rem:` via `moveById(..., includeRung = true)` (with Undo via `restoreSnapshot`); local reminder dismissals require confirm and support **Undo** via `restoreSnapshot`.
  - Tests added in `domain/.../ItemMomentTest.kt` and `shared/.../ItemMomentNowStateTest.kt`; updated `docs/BEHAVIOR_SPEC.md` and `docs/ui-design/requirements.md`. Not compiled or run in this session (gradle/tilt/adb/tests were forbidden).
- **Files:** `domain/.../ItemMoment.kt`, `core-coach/.../ItemMomentGate.kt`, `core-coach/.../WakeCandidates.kt`, `Wake.kt`, `shared/.../AttentionUseCase.kt`, `WakeLifecycleUseCase.kt`, `app/.../living/RedrawDay.kt`, `TodayNext.kt`, `domain/.../ItemMomentTest.kt`, `shared/.../ItemMomentNowStateTest.kt`, `docs/BEHAVIOR_SPEC.md`, `docs/ui-design/requirements.md`.
- **Depends:** nothing. **Builder:** agy.

## Wave 2: say anything, anywhere

### 148/2.1 Answer any card in your own words (built in part, not yet run; open until 2.2)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Why:** cards had buttons only.
- **On a card:** `living/CardReply.kt` adds **Say it** and **Type** under the home cards: the next thing and the swamped proposal, each
  "Needs you" item and each "Still to do" reminder, the reminder set / kept / found / talk answer / "do this?" cards, and the hearing, volume,
  speak-up and trusted-person cards. The card shows "You said: ..." (the last two, then a count) and **Saved**, after a restart too.
- **The sentence:** `CardWords.say` sends danger words to help first, by kind, and does not keep them ("I didn't mean that" keeps them). The rest goes
  into 1.1's store with a new `KeptWord.thing` (an item id, `local-rem:<id>` or `card:<name>`) and is listed in **To sort**. It changes nothing.
  A `card:` name is reused by later cards, so those show only today's words. A private item's name is not stored (its visibility counts).
  The answer is always "Saved": no model is asked, so it is the same with or without key and network. Words said in a reminder talk carry the same
  thing and show on its card. A reminder that moves to a new id takes its words along.
- **Notices:** typed and item reminders, including the ones shown when the coach cannot speak, have **Say or type**, which opens a small box
  (`CardSayActivity`) with a keyboard and a mic. A locked phone asks to be unlocked first. The box carries no private words.
  `Platform.notifyReminder` carries `aboutId` for this. When nothing is heard the box stays open: "I did not catch that. Type it."
  Unsaved typing is kept in memory per card, not across an app restart.
- **Mic:** the phone's own speech recogniser. Offline it may not work on every phone; typing always does. Audio is not kept.
- **Files:** `living/CardReply.kt`, `RedrawDay.kt`, `TodayNext.kt`, `NeedsYouCard.kt`, `CoachHomePane.kt`, `ReminderActionReceiver.kt`
  (`TypedReminderActions` lives there), `CoachVoice.kt`. Beyond the planned list: `domain/KeptWords.kt`, `KeptWordsStore.kt`, `KeptWordsBox.kt`,
  `AndroidPlatform.kt`, `HeavyMomentStore.kt`, `core-coach` `Platform.kt` and `Agent.kt`, `shared` `WakeLifecycleUseCase.kt` and `Memory.kt`, `AndroidManifest.xml`. `JarvisViewModel.kt` needed no change.
- **Tests:** `KeptWordsTest`, `KeptWordsStoreTest`.
- **Not covered:** see 2.2.
- **Depends:** 1.1, 1.2. **Builder:** Claude agent.

### 148/2.2 Say it on the surfaces 2.1 missed (planned)

- **Why:** 2.1 says every card and coach question; these still have buttons only.
- **Done when:** in this order, each has Say it and Type (or "Say or type"), with the same rules as 2.1: coaching plan alarms and the full-screen
  alert first; then the Gemini talk cards on home, the step plan and day plan screens, and the cards on the Coach page (it has its own box).
- **Files:** `GeminiCoachAlarms.kt`, `FullScreenPersonaAlertActivity.kt`, `living/GeminiTalkUi.kt`, `StepPlanView.kt`, `DayPlanFlow.kt`,
  `CoachCards.kt`, `CardReply.kt`.
- **Depends:** 2.1. **Builder:** Claude agent.

## Wave 3: plain words act

### 148/3.1 "Not today, this week" settles itself (built in part, not yet compiled or run)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Why:** understanding free sentences, not keywords. First use of the book of turns (ADR-053, ADR-055).
- **Rules (pure, `:domain`):** `TurnBook.kt` reads a sentence with no key and no network and writes one entry per sentence; `ChangeRule.kt`
  says do, ask or unlock. `ItemMoment.Hold` is applied when reading: off the card, the greeting, "Still to do" (item reminders), the coach's
  context, its retry and planned talks; never "Overdue"; still on To do; a named day brings it back for that day. No old store is rewritten.
- **Store:** `shared/.../TurnBookStore.kt` (`turn-book.json`, damaged file copied aside), `app/.../TurnBookBox.kt` (lock, redraw).
- **Understanding is keyword rules for now.** Free sentences are not understood: there are fixed English patterns, and no model reads the words.
- **Acts at once** only on a short whole sentence: "not today, this week", the owner's soup sentence, "no, Thursday", a weekday or "tomorrow"
  for an item with no reminder. Another subject, another negation or "maybe" is asked about or only kept.
- **Asks first:** moving a reminder (any time, "tomorrow please", "move it to ..."); "partner may have paid" or "I think Sam paid"; "I need to
  buy ..." or "add ..."; "not today" and the like (one question, open that day only). A changed number is only acknowledged. Delete, send and pay
  say they wait for unlock. "What did you change?" reads the book. Money, medicine (any reminder of the item counts), firm dates and
  appointments are never held. A hold ends after its last day; an item dated later keeps its date and is told so.
- **Retry:** only an applied week, day or move cancels a reminder's voice retry. **Undo** takes the newest change, book or coach; a move made in
  the book can be undone only while the app keeps running.
- **Where:** **Say it** / **Type** on cards and notices, then the reply shows at the top of home with **Undo** / **OK** or **Yes** / **No**.
  In the offline talk the same rules run on what was heard, then it listens for a correction or "undo". In the live talk the model calls
  `settle_words`, which runs the same rules; if it does not, nothing changes and the words are kept. `skip_today` is turned into the week hold
  when the words say so. Voice "drop for good" on a locked phone now says it waits for unlock.
- **Cut or not covered:**
  - A reminder the person set still rings; the hold never moves or cancels it.
  - Waiting-for is noted in the book and read back only. It is not moved to the Waiting for list.
  - A changed number changes nothing (no goal numbers until 5.1).
  - A sentence typed in the home box, with no card, settles nothing; only "what did you change?" is answered there.
  - "What did you change?" covers the book only, not Done or Move made by buttons or the older voice tools (4.1).
  - The "what's now" brief (`NowBriefUseCase`) does not read the book yet.
  - On a Sunday "this week" means to the end of that day.
  - "Bring back the soup" is 4.1; until then use **Undo** while the message is showing.
- **Files:** as planned, except `TodayNext.kt`, `CoachHomePane.kt`, `TurnBookStore.kt`, `TurnBookBox.kt`, and `core-coach` `Wake.kt`,
  `WakeCandidates.kt`, `shared` `AttentionUseCase.kt`, `WakeLifecycleUseCase.kt`, `Memory.kt`. No typed-router change was needed.
- **Tests:** `TurnBookTest`, `TurnBookStoreTest`.
- **Depends:** 2.1. **Builder:** Claude agent.

## Wave 4: one record

### 148/4.1 Every answer goes in the one book (built in part, not yet compiled or run)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Done:** `Turn.Kind.DONE`, `BED` and `BACK`, all applied when reading (ADR-055), so no old store changes.
  - **Done** from the ring notice, a card, or a coach talk is written in the book. That thing is not asked about again until the day ends:
    no card, greeting, coach context, planned talk or retry. A reminder timed after the done still rings and shows. Money, medicine, firm
    dates and appointments are only recorded, never hidden. Undo (card or voice) takes the record back too.
  - **"Going to bed"** (also "off to bed", "going to sleep"), from 19:00 to 3 am, ends the day; earlier it changes nothing and says so.
    It makes nothing overdue. Reminders timed later still ring. 3 am ends the day if you never say it.
  - **"Bring back the soup"** puts a thing that was put off back on for today.
  - No answer writes nothing: it stays unknown, never "missed".
- **Cut or not covered:**
  - A typed or spoken sentence like "done" on a card does not mark anything; the card's button or the coach talk does.
  - Coaching plan alarms (`GeminiCoachAlarms`), the calendar's appointment Done and Stop or Drop buttons write no entry.
  - An item reopened from its own screen stays off the cards until 3 am. It is still on To do.
  - "Bring back" finds only what was put off (by its short name, or "it" on its own card), not what passed or was marked done.
  - Undated items stay on the cards after "going to bed".
- **Why:** two places must never disagree.
- **Done when:** "done" on a ring, a card or by voice stops every other ask about that thing. "Going to bed" ends the day; 3 am does if you never
  say it. "Bring back the soup" works. No answer is "unknown", never "missed". Reminders ring as before.
- **Files:** `TurnBook.kt`, `CoachVoice.kt`, `living/NeedsYouCard.kt`, `CoachHomePane.kt`, `RedrawDay.kt`, `TodayNext.kt`,
  `ItemMoment.kt`. Beyond the planned list: `TurnBookBox.kt`, `ItemMomentGate.kt`, `ReminderActionReceiver.kt`, `LivingShell.kt`,
  `AndroidPlatform.kt`, `JarvisViewModel.kt`. `CalendarAlarms.kt` and `TimedReminders.kt` needed no change.
- **Tests:** `TurnBookTest`.
- **Depends:** 3.1. **Builder:** Claude agent.

### 148/4.2 No key: take it to Gemini yourself (built in part, not yet compiled or run)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Done:** when a sentence on a card or a "Say or type" notice is not settled by the book, needs thought (a question, or six words or more)
  and no provider key can answer (none, refused, resting or out of quota), **Open in Gemini (needs one unlock)** shows under "Saved". A tap
  opens a new Gemini chat with the words typed (Accessibility helper on) or copied, with no `@jarvis` tag and no Task mode, and **never presses
  send**. The line says to read and send. The prompt asks Gemini only to suggest. Nothing comes back or is filed by the app.
- **Cut or not covered:**
  - The offline and live coach talks and the home box do not offer it.
  - The offer is kept in memory: after an app restart the words are still on the card and in To sort, without the button.
  - "Needs thought" is a length and first-word rule, not understanding.
  - "Gemini only suggests" is what the prompt asks; the app cannot enforce it.
  - How the Gemini app takes typed words without send is untried.
- **Done when:** with no key or no quota, a sentence that needs thought shows "Open in Gemini (needs one unlock)"; Gemini opens with your words;
  the app never says it asked before you send. Gemini only proposes; nothing is filed from it without your yes.
- **Files:** `core-coach/.../HandOff.kt`, `GeminiHandOff.kt`, `living/CardReply.kt`.
- **Tests:** `HandOffThinkTest`.
- **Depends:** 3.1. **Builder:** agy when its allowance is back.

## Wave 5: repeats

### 148/5.1 Say a repeating thing (built in part, not yet compiled or run)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Why:** ADR-050. Without it there is no gym goal.
- **Done when:** "gym six days a week" is read back with its one area, with Undo, before saving. It asks your usual day off once, and once: "If it
  gets tight, shall I push harder?" (silence or an unclear answer is not a yes; it asks once more). It asks "how did it go?" from the first day and never twice beside an old gym reminder. With no fixed days any
  six count; going unasked or late counts. "Three days now" and "pause gym" work. It is visible on the home screen and never "overdue".
- **Done:**
  - `domain/Rhythm.kt` (`Rhythm`, `Rhythms`): pure, on the phone, no key or network. There is no new store: each change is one
    `Turn.Kind.RHYTHM` entry holding the whole rhythm, so Undo is the book's own (ADR-056). `WENT` and `SKIPPED` record a day.
  - "Gym six days a week" (also "go to the gym ... every week", "... times a week") asks first: "Gym, six days a week, under Health.
    Shall I save it?" with **Yes** / **No**; after yes, **Undo**. The area is one of the person's areas by the same name, or a health or fitness
    one for exercise words, else "Health" for exercise, else "with no area yet". "Under Fun" on its card changes it.
  - A card on home (`living/RhythmCard.kt`) shows "2 of 6 this week", the day off question (first day only), the push question (that day and
    once more the next, or once more after an unclear answer), and "How did it go?" with **I went**, **Did half**, **Not today**, Say it and Type.
  - "Three days now", "make it three days", "pause gym", "gym off", "gym back on", "I went to the gym [yesterday]" work from the home box, a
    card and the offline talk. In the live talk the model is told to pass such words to `settle_words`.
  - A reminder whose words are only the name ("Go to the gym") asks instead of the card that day, and its **Done** counts. Money reminders are
    never matched. Reminders still ring; pausing says so.
  - The week is Monday to Sunday; a week started part way counts only the days left. Nothing is ever overdue.
  - After review: a later "yes" cannot save it; going or skipping quiets same-name reminders' asking for the day (not their ring); a moved
    or answered reminder counts as asked (`TimedReminders.Reminder.movedFrom`); a late Done counts on its own day; the card shows one
    question; "make it two days" with no name asks first; after a spoken yes the day off is asked aloud.
- **Cut or not covered:**
  - **No spoken or notified "how did it go?" at a set time.** It is asked on the home card, or by the old gym reminder. No time is asked for.
  - "Shall I push harder?" is only noted; nothing pushes until 6.1.
  - The main Jarvis voice talk (`VoiceToolsUseCase`) cannot make or change one.
  - The area is a label on the phone; nothing is written to memory.
  - Chosen weekdays ("Monday and Thursday"), "every day", named sessions, "what's it for?", "may I say gym out loud?" and offering to switch off
    old gym reminders are not built.
  - Only a reminder matches, not an old routine, appointment or to-do of the same name; "Gym: legs" does not match.
  - The day off cannot be changed by voice from the home box, only on its card ("day off Friday").
- **Files:** `domain/Rhythm.kt`, `TurnBook.kt`, `TurnBookBox.kt`, `CoachVoice.kt`, `living/RhythmCard.kt`, `CoachHomePane.kt`, `Memory.kt`,
  `TimedReminders.kt`. `VoiceToolsUseCase.kt` and `RedrawDay.kt` needed no change.
- **Tests:** `RhythmTest`.
- **Depends:** 4.1. **Builder:** Claude agent.

## Wave 6: it pushes

### 148/6.1 A slipping goal gets more urgent (planned)

- **Why:** the owner: a miss raises urgency, the coach is more intrusive, and once the full goal is impossible it gets as much as it can.
- **Done when,** for a goal you said yes to pushing:
  - after a "no" it asks once more that day; with three wanted and three days left it asks for times; out of reach it says "Two still fit this
    week. Both, one, or leave it?";
  - at most two asks a goal a day, retry included; two refusals or two silences end it for the day; after three such days in a row it stops and asks at
    the weekly talk;
  - it says only what is left, never misses or "you should"; it never fills your day off or adds a second session in a day;
  - "ease off" lowers it, "stop for today" ends it; after pain or illness it waits for your word; quiet hours, calls and bedtime hold it;
  - the lock screen does not name a health goal; next week starts fresh.
- **Files:** urgency rule in `:domain` over the book, `WakeCandidates.kt`, `Wake.kt`, `CoachTurn.kt`, `CoachVoice.kt`.
- **Depends:** 5.1, the trial. **Builder:** Claude agent.

## Wave 7: it thinks and comes back

### 148/7.1 Hard sentences are thought through, and the answer finds you (planned)

- **Why:** design 30 slices 2 and 3, in one release: no thinking without an answer back.
- **Done when:** "gym, odd knee, Thursday's full": the card says it has your words and is thinking; then one question, spoken when allowed,
  otherwise a notification. Answer by voice if the microphone service is already running, else one tap. Restart the app: the question is still
  there. A change shows before and after and waits for yes; one Undo takes it back. Offline or out of quota: "Saved", and it retries. The answer is
  marked as AI. Unanswered, it ends at the week's end, changes nothing, never nags, and your words appear in the weekly look-back.
- **Files:** `shared/.../GeminiHandoverSession.kt`, `HandoverSessionUseCase.kt`, `domain/HandoverSession.kt`, new thread store (on the phone;
  history is memory-only today), its foreground-service caller, `freellm` (thinking depth), `CoachVoice.kt`, `JarvisViewModel.kt`,
  `living/CardReply.kt`. Only filtered words leave the phone.
- **Depends:** 3.1, a working key. **Builder:** Claude agent.

## Wave 8: later

### 148/8.1 Gemini web round trip (planned)

- **Done when:** Gemini's own question is shown and spoken on the phone, and your answer goes back to it. It only proposes.
- **Files:** `SkillParts.kt`, `CardsUseCase.kt`, graph read; the owner pastes the new skill.
- **Depends:** 7.1.

### 148/8.2 Looking back and moving old items (built in part, not yet compiled or run)

Built 2026-12-28. Not compiled, tested or tried on a phone.

- **Done when:** "how often did I go last month?" is answered; the weekly talk names what passed last week, once, the soup included; one late
  birthday offer; old day plans and reminders are offered a few at a time and move only on a yes; an old reminder you did not answer still rings.
- **Done:**
  - "How often did I go last month?" (also this month, this week, last week, or with the name) is answered from the book for repeating things.
  - The weekly review's past-calendar step (step 3) names what went by in the last seven days, the soup included, once a week, until **OK**.
  - A birthday wish up to three days late is offered on home, on one day only: **Wished** / **Leave it**.
  - On the same review step, up to three old things a week: **Let it go** / **Keep**. A yes writes `LETGO` in the book (ADR-057); no old
    store changes and nothing is deleted. It covers only what had rung or was due at the yes. Home's folded **Let go** list has **Bring back**.
    Each thing is offered on one day only (`OFFERED`); no answer changes nothing.
  - Alarms and retries are untouched: a reminder still ahead rings, and its thing is never offered.
  - Money, medicine, firm dates, appointments and private items are never named or offered; the cards are empty on a locked phone.
- **Rules:** `domain/LookBack.kt`; `Turn.Kind.LOOKED`, `LATE`, `LETGO`, `KEPT`, `OFFERED`; `ItemMoment.Hold.letGoAtMs`.
  `ItemMoment.isProtected` also covers any amount and common appointment words.
- **Cut or not covered:**
  - "The weekly talk" is the review screen only. Nothing is spoken or notified, and no voice or Gemini talk names last week.
  - "Move" means let go. There is no "another day" button here; the existing **Still to do** buttons still do that.
  - The count covers repeating things only, not other habits, appointments or old routines, and only from what this phone noted.
  - The offline coach talk answers "how often" only when the whole sentence is not one of its own commands.
  - A birthday kept as a calendar appointment gets no late offer (appointments are left alone). No "Later today" button.
  - Items the working set no longer lists (very old) are not offered; an old reminder for them is.
  - "Went by" includes a thing that was done outside the app: the line says only that nothing was heard.
- **Files:** `domain/LookBack.kt` (new), `TurnBook.kt`, `Rhythm.kt`, `ItemMoment.kt`, `TurnBookBox.kt`, `living/LookBackCard.kt` (new),
  `living/ReviewStepper.kt`, `living/CoachHomePane.kt`, `living/NotePage.kt`, `living/NoteSource.kt`, `ItemMomentGate.kt`.
- **Tests:** `LookBackTest`.
- **Depends:** 4.1. **Builder:** Claude agent.

## Low-level to-do path items

V2 is the trial above. V3 (one gate for every sound) is assumed by 6.1 and 7.1: they use the existing gate and add no second one. 3.1 covers the
read-back, yes and undo of V5 for these changes only. V7 (the whole memory on the phone) is not needed: the book is a new phone record.

## Agy allowance

16% of the week left (read 2026-12-28), reset 2026-12-29 evening. Wave 1: agy takes 1.2 only; its cost is not known in advance. Each build is read
by `reviewer` and judged by `human`.

## Review

Read twice on 2026-12-28 by `reviewer` (against the code), `methods`, `wellbeing`, `designer`, `ai-voice` and `human` (proxy). All agree after the
changes above; the last small fixes from the second reading were applied without a third. What still differs:

| Point | Views | Taken |
|---|---|---|
| Urgency on by default | proxy: on; wellbeing and methods: breaks W8, a Must, without a yes | one question when the goal is made; only the owner can change W8 |
| Asks a day | designer: three; wellbeing: two; owner: more intrusive | two |
| Names on the card buttons | designer: wave 1 | wave 1, over today's actions |
| Gym | proxy put it third | fifth: it must not be asked twice beside old reminders, so the book (3.1, 4.1) comes first |

**For the owner:** you wanted the coach more intrusive. The plan asks one yes per goal first (W8) and at most two asks a day. Keep that, or change
W8? Should saying "push harder" raise it to three?
