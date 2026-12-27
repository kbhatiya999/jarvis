# Next to-dos: what still stops the proxy giving up (2026-12-27)

**Draft for experts to approve. Nothing here is agreed or built.** Follows [24-give-up-todos.md](24-give-up-todos.md) and
[145/40.108-40.124](../handover/145-overnight-todos.md). "Built" below means found in the code by reading it; nothing was run.
The proxy is the `human` agent. It has not seen this list.

## Already built, so dropped

| Dropped | Where |
|---|---|
| W59 Saved, Not saved, Can't tell | 145/40.108 |
| W60 note the ask before leaving; W57 offer the reminder | 145/40.109, 40.110, 40.112 |
| W65 one Needs you card; W72 notice after "Remind me" | 145/40.111 to 40.114 |
| Done and Later on typed reminders (W73) | 145/40.123 |
| A swiped or missed reminder stays on home | 145/40.124 |
| "Clear older wipes bills unseen": Clear older only appears once the older rows are open, and has Undo | `living/NeedsYouCard.kt` |
| A visible Settings on home (part of W71): a gear in the top bar | `living/LivingShell.kt` |
| Change time, set, stop and delete a kept plan (part of W61) | `living/KeptPlansUi.kt` |
| Stopping before paying (most of W67): Payment mode, from a shield on home | `PaymentDialog.kt` |

## Rules for every item

- Words the person knows: saved, not saved, password, reminder. No "hand over", "skill", "keys". No blame, no "late", no red.
- Nothing happens untapped. Nothing personal on the lock screen. Nothing raised during a talk or a heavy moment.
- Shared logic in `commonMain`. Update `docs/ui-design/requirements.md` (and `BEHAVIOR_SPEC.md` for rules) in the same commit, with a
  `> IN PROGRESS` handover number first (145/40.125 onward).
- Done = merged, `tilt:build` passed, and the emulator check below seen. Merging needs the owner's yes.

Paths: `app/` is `app/src/main/java/com/kbhatiya999/jarvis/`, `domain/` is `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/`,
`core/` is `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/`. Size: S under half a day of one agy job, M one job, L several.

## Buildable now

### Batch A: three faults seen today (one job, no card files)

**1. The reminder keeps the time words.** Size S. Depends: none.
- Sees: typing "remind me in 1 minute to feed the fish" shows **Feed the fish** on the notice and on home.
- Also: "remind me at 5pm to call the bank" gives "Call the bank". "in 2 weeks of leave forms" is not cut (strip only a leading time
  followed by "to").
- Files: `core/memory/DateWords.kt` (`stripReminderWords`: handles "in N minutes" at the end, not at the start), `domain/ReminderAsk.kt`
  (the same for card names), `app/JarvisViewModel.kt`.
- Done when: those sentences give those titles on the emulator; a unit test covers them. Reminders already saved are left as they are.

**2. An "Undo" appears on opening the app, for something the person never did.** Size S. Depends: none.
- Sees today: `Undo: the step about "" lapsed`. It is the Undo button shown for any new phone change, including the app's own notes to Gemini.
- Sees after: nothing on open. If a real Undo cannot be done any more: **Too late to undo**.
- **Differs from the proxy's wording** ("Too late to undo" in place of that line): nothing the person did is too late, so no message is
  right there. The proxy confirms.
- Nothing lost: the note stays queued for Gemini. Today tapping that Undo removes it and it is not sent again (read in code).
- Files: `app/living/LivingShell.kt` (leave `PhoneChange.bookkeeping` out of `undoIds`; answer when `undoChange` returns false),
  `core/memory/local/PhoneChanges.kt` (one pure filter, tested).
- Done when: a unit test shows a lapsed entry offers no Undo and stays in the log; on the emulator a To do tick still offers Undo.
  The lapse itself needs a connected memory, so it is not seen on the emulator.

**3. Dark text on a blue button.** Size S. Depends: none.
- Sees: **Move to Mon 4 Jan, 9:00 AM** with readable text, light and dark theme. The same fault affects filled red buttons.
- Files: `app/living/LivingKit.kt` (`LivingButton` uses dark text for blue and red; use the unused `onMove` and `onWarn`).
- Done when: both themes screenshotted, text readable.

### Batch B: the words on the home card (one job; after A, both touch `ReminderAsk.kt`)

**4. "2 more", "3 other things need you", "Drop".** Size S to M. Depends: none.
- Sees: **2 more reminders** (or "1 more reminder"), **3 older reminders**; for the other things, their names:
  **Also waiting: a question, a phone setting, memory sign-in**; the button **Not needed**, then **Marked not needed.** **Undo**.
- If any of the others is a reminder it is named "a reminder", never counted as "not reminders".
- Changes the agreed word "Drop" (W65, 40.124) on this card only. Other screens keep "Drop".
- Files: `domain/NeedsYou.kt`, `domain/ReminderAsk.kt`, `app/living/NeedsYouCard.kt`, `NeedsYouTest` and `ReminderAskTest` in `domain/`.
- Done when: with 3 typed reminders and another need, the proxy says which lines are reminders; Not needed then Undo brings it back.

**5. Plain words that are left (W62).** Size S. Depends: same job as 4.
| Today | Becomes |
|---|---|
| "4 items to hand over", button "Hand over" | "4 not sent to Gemini yet", button "Send" |
| "3 more from Gemini" | "Show 3 more" |
| "Accessibility", button "Turn on" | "A phone setting is off", one line saying what stops, button "Turn on" |
| "The Gemini skill is not set up yet…" | "Jarvis can't save to your memory yet.", button "Set up saving" |
- Files: `domain/NeedsYou.kt`, `domain/GeminiTalk.kt`, `domain/MorningScreen.kt`, `app/living/GeminiTalkUi.kt`, `app/living/CoachHomePane.kt`.
- Done when: no "skill" or "hand over" on home; the proxy says what each line is for.

**6. When talking stops (W66).** Size S. Depends: same job as 4.
- Sees: **I can't talk right now. Typing and your reminders still work.** Button **Type instead**. The key setup sits under "More".
- Files: `domain/NeedsYou.kt`, `app/living/CoachHomePane.kt`, `app/living/RedrawBar.kt`.
- Done when: the card test shows these words for a reached limit; in flight mode "remind me at 5pm to call" still sets a reminder.
  A real used-up limit is not reproduced on the emulator.

### Batch C: login and copies (one job; touches no file of A, B or D)

**7. Two copies, two names (W63).** Size S.
- Sees: **Download all my memory**, under it "A file of what Jarvis remembers. Jarvis cannot load it back yet. It is not your login."
  By the login: **Spare copy of my login**.
- Files: `app/SettingsScreen.kt`, `app/MemoryPageScreen.kt`, `app/MemoryScreen.kt`, `shared/.../core/memory/AuraCredentials.kt`.
- Done when: asked to back up the login, the proxy does not pick the memory download.

**8. Is there a spare copy (W64).** Size S. Depends: 7.
- Sees: by the login, **Spare copy: none yet** or **Spare copy: you said you saved one on 25 Dec**. With no login: **Had a saved copy?**
  **Search Drive** (today the button says "Search Drive for file").
- Files: `app/MemoryScreen.kt`.
- Done when: fresh install shows the line and reaches Drive's search and back. Finding a real file needs the owner's account.

**9. Change the password, where it can be found (W68).** Size S. Depends: 7.
- Sees: in Memory, **Change memory password**, then "Change it on the database website first, then put the new one here.",
  **Open the website**, the password box, **Save**.
- Files: `app/MemoryPageScreen.kt`, `app/MemoryScreen.kt`.
- Done when: the proxy reaches the box from home. A good test saying "Done" needs the owner's sign-in.

### Batch D: act on a saved thing (one job)

**10. Undo and "Ring like an alarm" (rest of W61).** Size M.
- Sees: after Delete or Stop: **Deleted. Undo** / **Reminder stopped. Undo**. On a saved thing: **Done** with Undo and
  **Ring like an alarm**, one confirm, then **Will ring like an alarm: Fri, 5:00 PM**. If blocked, **Allow**.
- Files: `app/living/KeptPlansUi.kt`, `app/GeminiTalkStore.kt`, `app/GeminiCoachAlarms.kt`, `domain/KeptPlan.kt`.
- Done when: the proxy changes a time, makes one ring like an alarm, deletes one and brings it back with its reminder.

**11. "Stop while I pay" (rest of W67).** Size S.
- Sees: the shield and menu say **Stop while I pay**, then **Stopped. I'm not listening or reading the screen.** **Start again**.
- Files: `app/PaymentDialog.kt`, `app/living/LivingShell.kt` (after batch A).
- Done when: two taps from home and listening stops.

**12. A text on a hard day (W73).** Size S. Wording needs `wellbeing`.
- Sees: under the call buttons, when a trusted person is set, **Text <name>**. It opens the phone's message app, empty. Nothing is sent
  by Jarvis; no permission needed.
- Files: `app/HeavyMomentScreen.kt`, `app/HeavyMomentStore.kt`, `domain/HeavyMoment.kt`.
- Done when: the tap opens an empty message to that number on the emulator.

### Batch E: after B (touches the reminder card and the typed path)

**13. One quiet note next morning for a bill.** Size M. Depends: 1, 4. Experts approve the question first.
- Why: typed reminders have no mark, so the person is asked when setting one.
- Sees: after setting a reminder whose words say pay, bill, fee, rent, recharge, instalment or renew:
  **If it's not done, remind you once next morning?** **Yes, once** / **No**. Next morning, after quiet hours, one silent notice:
  **Still to do: pay the water bill**, **Done** / **Later**. Never a second time. Nothing for unmarked reminders.
- Lock screen: "Jarvis reminder" only.
- Files: `core/agent/TimedReminders.kt` (the mark), a new pure rule in `domain/`, `app/JarvisViewModel.kt`, `app/living/RedrawDay.kt`,
  `app/ReminderActionReceiver.kt`, `app/AndroidPlatform.kt`.
- Done when: with the emulator clock moved to next morning, the marked one posts once without sound, the unmarked one does not, and
  Done before morning cancels it. Survives a restart.
- Owner: merge. This adds a second notice where 40.123 agreed one sound; it is silent, so that stays true.

**14. Say that "remind me" can be typed (W73).** Size S.
- Sees: in the empty box, **Type, or "remind me at 5pm…"**.
- Files: `app/living/RedrawBar.kt`.
- Done when: the proxy sets a reminder without going to Gemini.

### Batch F: after D and B

**15. Ask in plain words (W69).** Size M. Depends: 10.
- Sees: typing "stop the dentist reminder", "delete that", "did it save", "change my password" or "stop while I pay" shows one button
  naming the thing. Two matches: **Which one?** Nothing runs until tapped. No network needed.
- Files: `domain/FreeWords.kt`, `domain/ItemMatch.kt`, `app/living/RedrawDay.kt`.
- Done when: the five sentences work in flight mode, with Undo after stop or delete.

### Batch G: after C

**16. One short Settings page (rest of W71).** Size M. Depends: 7.
- Sees: **Quiet, Voice, Reminders, My memory and password, Looks, Help**; one **Fix** line only when something is broken;
  technical rows inside Help under **For whoever is fixing this**. Nothing removed; no "Advanced".
- Files: `app/SettingsScreen.kt` and the pages it opens.
- Done when: the proxy finds quiet, reminders and the password without opening a technical row.

**Run order:** A and C side by side (and item 10, 12); item 11 after A; then B; then E; then F and G. A new agy session per batch.

## NOT buildable now: needs the owner

| # | Item | Needs |
|---|---|---|
| 17 | **Hear a reminder** ring from a pocket, another room, on silent, after a swipe and a restart. The proxy's first worry. A second ring is decided only after this | a real phone |
| 18 | **Login back on a new phone**, automatic spare copy (W58) | a free Google client, a yes to Drive's hidden app folder, a real account |
| 19 | **Load memory back** from a download (W70) | owner decides whether; writes to the database |
| 20 | **Asking about a project gets nothing back, with no reason** (W73). Reproduce first; no cause found | a connected memory |
| 21 | **Remember useful things from this chat** (below) | database writes, a model key or the Gemini account |

**21, ranked later by the proxy.** One button, **Remember useful things from this chat**, only when tapped, one chat first. Up to five
plain lines, each **Keep** / **Skip**; nothing is kept until Keep. Never passwords, codes or ID numbers. Health and money lines only if
ticked. No reminders made from old chats. Not the whole history.
- **Unverified:** whether Gemini can read older chats. Today's skill text tells Gemini never to use past chats or its own memory, so
  only "the chat you are in" fits without reversing that (which would need an ADR).
- Files when allowed: `core/memory/GeminiSkill.kt` or `SkillParts.kt`, `app/living/GeminiTalkUi.kt`; a new skill version to paste.

## Questions for the experts

1. Item 2: no message on open, with "Too late to undo" only for a real Undo. Agreed?
2. Item 4: named list, or a shorter "3 other things, not reminders" when none are?
3. Item 13: ask by bill words, or a small "Bill" choice on every reminder?
4. Linked reminders (tied to a saved thing) still do not stay on home after a swipe (40.124). Add to batch E?

**Stays unfixed:** reminders asked only by voice inside Gemini; a new phone with no spare copy saved.

## Agreed (2026-12-27): proxy, methods, wellbeing, design

This section wins over anything above that differs.

1. Title drops only the words that set the time, at the start or end, with the "to" after them ("in 1 minute to feed the fish" -> "Feed the fish",
   "tomorrow at 9 to call" -> "Call"). If unsure, keep every word. Typed and spoken reminders use the same rule.
2. Nothing about a lapsed step on opening. "Too late to undo" only after a real Undo tap. Nothing queued is lost.
3. As listed.
4. "2 more reminders". "Drop" becomes "Not needed"; "Clear older" becomes "Older not needed". Done and Not needed have Undo on every card,
   including "Still need it?". On a saved plan the button is "Stop reminder", then "Reminder stopped. The plan is kept." The other-things
   button becomes a quiet tappable line "Also waiting: 2 reminders, a question, memory sign-in": kinds and counts only, never saved words,
   at most three kinds then "and N more". The save-unknown card keeps "Not now" and one other action, not three.
5. "4 things not saved to Gemini yet" ("1 thing"), button "See them"; sending is a second tap there. The setting card says truthfully what
   is lost ("Reminders may not ring" only when that is so), button "Turn on". Also rename "Hand over" to "Send to Gemini", "See kept plans
   (N)" to "Your plans (N)".
6. "I can't talk right now. Reminders still work: type \"remind me at 5pm to call\"." Button "Type a reminder"; small "More" opens the
   key screen. Help now stays visible. No "API keys" or "Gemini key" wording on the way.
7-8. "Download all my memory" stays apart from the password. By the login: "Password not saved anywhere else yet." (or "You said you saved
   a copy on 25 Dec."), button "Save a copy of your password".
9. As listed.
10. "Ring like an alarm" renames the existing "Must not miss" level (keep the note about calls, driving, Do Not Disturb). Delete acts at once
    with Undo, replacing the confirm. Done shows on any saved thing with a reminder, stops it and keeps the thing, findable. Undo restores
    words, date, time and level; if the time passed, "Back, with no reminder: that time has passed." Upcoming typed reminders: "Undo" under
    "Coming up" becomes "Stop reminder" with the same Undo.
11. Home choice "Stop listening while I pay". Stopped line: "Stopped. Not listening or reading the screen." plus what truly happens to
    reminders (saved-plan reminders wait). Button "Start again". No "Payment mode" wording anywhere. The home gear looks like a gear.
    Every listener, including the wake word, must really stop.
12. "Text <name>" under "Call <name>": opens messages with "Can you call me?" typed, unsent, never mentions Jarvis, not followed up. If no
    app opens: "Couldn't open messages. You can still call."
13. After setting a reminder with a whole word pay, bill, fee, rent, recharge, EMI, instalment, installment, premium, renew or renewal
    (a house rule): "If it isn't done, remind you once more the next morning?" "Yes, once" / "No". No answer means No; the reminder is
    already set. Not asked during a talk or heavy moment, or with notifications off. One silent notice the morning after it last rang, after
    quiet hours, only if still unanswered: "You asked for one more reminder: <words>", Done / Later. Once per bill, across every Later and
    time change. Done, Not needed or Delete cancels; Undo brings it back. Survives restart. Not posted in quiet or the heavy-moment pause.
    Lock screen: "Jarvis reminder".
14. Empty box hint "remind me at 5pm to call" (moves to batch B).
15. In `JarvisViewModel.sendText` after the heavy-moment check; whole messages only; searches typed reminders and saved plans; button names
    the thing ("Delete: Dentist, Tue 3pm") beside "Keep these words"; "Which one?" also offers "None of these"; no match falls through.
16. As listed, plus Help now and the trusted person, and "Stop listening while I pay", stay visible at the top; move rows only; Fix links
    still land.
22. A swiped or missed reminder tied to a saved plan stays on home like a typed one, with no new notice.
23. While talking is unavailable, typed words that are not a command are kept and say "Saved on this phone".

Batches, one fresh agy job each: A (1-3), C (7-9), D (10) side by side; then D2 (11, 12), B (4, 5, 6, 14), E (13, 22), F (15, 23), G (16).

Open, needs the owner: a reminder heard on the real phone (the proxy's first worry), login on a new phone, loading memory back, reminders
asked only by voice inside Gemini.

## Built and tried (2026-12-27, 145/40.125-133)

All sixteen buildable items are merged and compile for Android and iOS; the APK builds. No tests were run.

Seen on the emulator: the bill reminder titled cleanly and rang as a notice, the next-morning question, "Delete: <name>" from a typed
request, pause and Start again, one-screen Settings, the plain memory page, the waiting line. Not seen: the next-morning note itself, Undo
after deleting a saved plan, the Text button, a second ring, anything heard.

Proxy (from descriptions): first said no (memory page, pause line, waiting line, two extra questions), fixed in 145/40.133; then satisfied
with those fixes. Small niggles left: "0 notes with no home" says nothing; "1 setup step" is unnamed; "No timer" can be forgotten. Not a
yes for the whole app until a reminder is heard on the real phone.
