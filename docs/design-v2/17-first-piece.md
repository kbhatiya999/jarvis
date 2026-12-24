# Piece A: the letter, small facts, the school photo (2026-12-24)

To-dos from [14-revolution.md](14-revolution.md). Decided by proxy (D-111, D-112, D-118, D-121), from an imagined week, not a real test. Nothing built yet.

## Rules for every step
- Behind one switch, **First piece** (off by default), beside today's app. Off means today's app, unchanged.
- Nothing removed, no data moved. It reads today's store; new things from the note or a photo go in one new phone file.
- **The new parts send nothing to any model.** Rules and on-phone text reading only. So the three-way sending choice, name swapping and "Send the picture" wait (none of them exists today). The talk button keeps today's path and sends your voice to Google.
- No model writes the letter or an answer.
- Before code, take the next handover number and its `> IN PROGRESS` placeholder; finish it in the same commit.

**Proof:** `mise run tilt:build` passes, plus `mise run tilt:ios-kmp` when `domain/` or `shared/` changes. That proves it compiles, **not that it behaves**. The "you notice" column is checked by hand on the phone.

Paths: `app/` means `app/src/main/java/com/kbhatiya999/jarvis/`; `domain/` means `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/`.

## Steps

| Id | Build | Files | Reuse | You notice | After |
|---|---|---|---|---|---|
| A1 | The switch and an empty note page with a door to it on Home | `app/living/`: `LivingPorts.kt` (new route), `LivingShell.kt`, `RedrawDay.kt`, new `NotePage.kt`; `app/SettingsHubs.kt` | `LivingCard`, `LivingButton` | Switch on: a **Note** door. Off: no change | - |
| A2 | The letter rules: things in, sentences and a "See all N" count out. Short · Usual · Long hides reading only. Order: today, coming, waiting, not yet decided, stuck, saved, finished | new `domain/Letter.kt` | `MorningScreen`, `NextStep` | Nothing yet | - |
| A3 | Fill the note from the phone's copy, and **See all**: one line each, type to jump. Shows when the copy was last read | new `app/living/NoteSource.kt`, `NotePage.kt` | `livingCatalogue()`, `LivingV2.reads`, `calendarDay`, queue view, pending phone reminders, `searchHere` | A letter about your day; N equals the lines in See all | A1, A2 |
| A4 | Faint items: words, date, where from, when, state (faint, yes, not doing). Never deleted by the app; "Not doing it", then "Kept. Bring back". Unsure or sensitive is marked keep-here | new `domain/Faint.kt` (rules and storage port), new `app/PhoneFaint.kt` | `PrivacyPolicy.isSensitive` | Nothing yet | - |
| A5 | Type into the note. A date read by the phone shows faint; touch a word to fix only that; **Yes** turns it dark. The line says "Stayed on this phone". A Sunday line: "N still not confirmed" (also in See all) | `NotePage.kt`, `NoteSource.kt`, `domain/Letter.kt` | `DateWords.read` | Type "fees friday", fix the day, say Yes | A3, A4 |
| A6 | **Faint dates ring.** An exact alarm of its own, a fixed notice with no model, sound. Buttons **Yes** and **Wrong date** (type the new date there). Locked: "Important reminder, not confirmed". Set again after restart or update. If it cannot be armed, the note says so | new `app/FaintAlarms.kt`; `AgentAndroid.kt` (route and re-arm), `ReminderActionReceiver.kt`, `AndroidManifest.xml` | `AlarmScheduler`, `CalendarAlarms` as the pattern, `LockScreenNotifications`, `PrivacyPolicy.lockScreenPreview` | An unconfirmed date still sounds, and can be fixed from the notice | A4 |
| A7 | **School photo.** Take or pick a picture; read the words on the phone; show the picture and the words with **Keep on phone** only. Each dated line becomes its own faint item. A line with numbers that was not read as a date is listed "check this". No date read: the note says nothing will ring | new `app/PhotoIntake.kt`; `app/build.gradle.kts` (on-device text recognition), `res/xml/log_paths.xml` (camera file path) | system camera and photo picker (no camera permission), A4, A5, A6 | Photograph a school letter; faint dates appear, one wrong one fixed alone | A5, A6 |
| A8 | **Small facts.** Ask or type: one large line quoted from what is stored, with whose, where from and date. Two matches: both shown. Unconfirmed: faint. Old: says how old. None: "I have nothing on that." No owner on record: "whose: not recorded", never guessed | new `domain/Fact.kt`; `NotePage.kt`, `NoteSource.kt` | `searchHere` and its `Hit`, `ItemMatch`, `FreeWords.Want.Recall` | "What did Ravi charge?" gets one line (invented name) | A3, A4 |

**Order:** A1 and A2, then A3. A4, then A5 and A6, then A7. A8 after A3 and A4; it can run beside A6 and A7. A2 and A4 can run at the same time. **Do not start living with it before A6**: a faint date that cannot ring fails the week.

## The week
Silent letter, no check-ins from the new parts; today's notices carry on. It fails on one missed date, one wrong or unfound fact, or one early nag.

**Say this on the note:** things kept only here are lost if the phone is lost or the app is removed (all app files are excluded from Android backup). Confirmed items are not filed to the database or seen by Gemini in this piece. This is the price of D-112 and D-121.

## Not in piece A
Sending words or pictures, one icon, no modes, no overlays, stopping the taps, widget, tiles, side button, Sunday questions, monthly look, moving data.

## Not verified
- That the current commit builds. Nothing was run.
- On-device text recognition: library version, app size, Hindi (may need its own model), handwriting.
- That the phone's copy holds **every** thing (the catalogue read has a 5,000 limit; private items and unsent items may differ). Without this, "See all" cannot promise nothing is missing. Builder to check in A3 and write what is left out on the page.
- That stored items say whose they are; I found no owner field on the catalogue entry.
- That alarms ring after a restart when the agent is not armed, and on this phone's battery settings. **Payment mode blocks notices today**, so a date can be held: check in A6.
- That `DateWords` reads school-letter dates (it takes one date from a piece of text; A7 feeds it line by line).
- Spoken "ask" on the phone without Google: not planned; A8 is typed first.
