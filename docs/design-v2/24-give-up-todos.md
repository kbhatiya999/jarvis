# To-dos that stop the proxy giving up (2026-12-25)

Follows the fifteen tasks at the end of [21-proxy-todos.md](21-proxy-todos.md): 1 finish, 5 unsure, 9 give up. The proxy is the `human` agent, an imagined person, and judged from labels only. Nothing here is built or tried. Code was read, not run.

## In build order

- **W59** Say only Saved, Not saved or Can't tell. Stops a false claim. Small.
- **W60** Note on the phone what was asked, before Gemini opens. Small.
- **W57** Offer the reminder that never got set (already written in 21). Medium.
- **W61** On each saved thing: change time, ring like an alarm, delete with Undo. Medium.
- **W62** Plain words instead of "skill", "hand over", "Accessibility and 2 more". Small.
- **W63** Stop two different buttons both saying "Save a copy". Small.
- **W64** Say whether there is a spare copy of the login, and where to look on a new phone. Small.
- **W58** Automatic spare copy in Drive (already written in 21). Large, needs the owner.
- **W65** One "Needs you" card, most urgent only. Medium.
- **W66** When talking stops, say what still works. Small.
- **W67** "Stop while I pay" on home. Small.
- **W68** "Change memory password" where it can be found. Small.
- **W69** Type a plain request in the bottom box, get one button. Medium.
- **W70** Load memory back from a download. Large, owner decides first.

`designer` ordered it: row actions, then the card with W57, then words, then typed requests. This list moves the false "not saved" claim to the front.

## The fifteen tasks

| Task | What | Proxy | To-dos |
|---|---|---|---|
| T1 | Login back on a new phone | give up | W64, W58 |
| T2 | Reminder told to Gemini before sign-in | give up | W60, W57 |
| T3 | Did Gemini save it | give up | W59 |
| T4 | The "Gemini skill" note | give up | W62 |
| T5 | One reminder impossible to miss | give up | W61 |
| T6 | "Accessibility and 2 more" | give up | W62, W65 |
| T7 | Memory back from an export | give up | W63 (honest words only), W70 |
| T8 | Delete one mistaken item | give up | W61, W69 |
| T9 | Voice stops or key runs out | give up | W66 |
| T10 | "4 to hand over to Gemini" | unsure | W62 |
| T11 | "3 more from Gemini" | unsure | W62 |
| T12 | Change or stop a reminder | unsure | W61 |
| T13 | Change the memory password | unsure | W68 |
| T14 | Stop before a banking app | unsure | W67 |
| T15 | Silence for a meeting | finish | none |

## Rules for every to-do

- My words: saved, not saved, password, reminder. No "hand over", "skill", "keys".
- One problem, one main button, there and back. "Done" only when the app knows.
- Nothing happens untapped. No nagging, no blame, no "missed", "overdue", "failed", "you forgot", no red.
- Nothing personal on the lock screen or a widget. Nothing raised during a talk or distress.
- Done means merged, `tilt:build` passed and the check below done. Each needs the owner's yes to merge, and its own handover number (AGENTS.md).

Paths below: `app/.../` is `app/src/main/java/com/kbhatiya999/jarvis/`, `domain/.../` is `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/`.

## The to-dos

### W59. Say only what is known (T3)

- **Sees:** after Gemini, one of three headings.
  - "Saved" with "Found: <name>."
  - "Not saved" with "Nothing new arrived. Your words are saved on this phone."
  - "Can't tell" with "I can't check whether Gemini saved it. Your words are saved on this phone." One button: "Open Gemini".
- With no words typed, leave out the "Your words" sentence.
- **Change from today** (`domain/.../GeminiTalk.kt`, `judgeSave`): when only Jarvis is signed out or not set up, it says "Gemini did not save it" (about lines 149-171). An unrelated memory change is counted as saved, headed "Memory updated" (about lines 217-277). A change that does not match says "Not saved". All of these become "Can't tell". So does the unverified "skill not set up" case. "Saved" stays only for a real match.
- **Files:** `domain/.../GeminiTalk.kt`, `app/.../living/GeminiTalkUi.kt`, `app/.../GeminiTalkStore.kt`, `docs/BEHAVIOR_SPEC.md`.
- **Done when:** signed out, the card never says Gemini did or did not save; an unrelated change never reads "Saved".
- **Owner:** merge.

### W60. Note the ask before leaving (T2, needed by W57)

- **Sees:** under the typed words, before Gemini opens: "Saved on this phone. You asked for a reminder." Nothing when no reminder was asked for.
- **Why:** today "Remind me?" is made only after a memory change, with typed words, a match, a future date and a non-empty earlier list (`GeminiTalkStore.kt`, `handleBump`, about lines 885-905). A new or signed-out person gets no offer.
- **Files:** `app/.../GeminiTalkStore.kt`, `domain/.../GeminiTalk.kt`, using the reminder-word rules already in `FreeWords`.
- **Done when:** signed out, type "remind me about the dentist Friday 5pm", go to Gemini, close the app, reopen: the words and the ask are still there. No alarm was set by itself.
- **Owner:** merge.

### W57. Offer the reminder (T2)

As written in 21. Add three points: show "These didn't get a reminder" only for asks noted by W60; it must work with an empty or signed-out memory; it sits in the W65 card once that exists. Buttons stay as W57 says. Check: the dentist words from W60 bring the card, and nothing rings until a tap.

### W61. Act on the thing itself (T5, T8, T12)

- **Sees:** tap a saved thing: "Saved on this phone", then "Change time", "Ring like an alarm", "Stop reminder", "Delete". After Delete or Stop: "Deleted. Undo" or "Reminder stopped. Undo". "Ring like an alarm" asks once to confirm, then says "Will ring like an alarm: <day, time>". If the phone blocks it, say so with one button "Allow".
- **Today:** a kept plan has "Change", "Set reminder", "Stop reminder" and "Delete" with a confirm. It has no Undo, and changing how loud means stopping and setting again. "Must not miss" shows only while picking a reminder.
- **Do not** head a phone-only plan "Not saved": the proxy read that as lost (W49). `designer` asked for Saved or NOT saved on each row; "Saved on this phone" meets it without that trap.
- **Files:** `app/.../living/KeptPlansUi.kt`, `app/.../GeminiTalkStore.kt`, `app/.../GeminiCoachAlarms.kt`, `domain/.../KeptPlan.kt`.
- **Done when:** on the emulator the proxy changes a time, makes one ring like an alarm, deletes one and brings it back with its reminder.
- **Not covered:** items that live only in memory or reminders set from the bottom box. The builder lists what delete exists for those before adding any.
- **Owner:** merge.

### W62. Plain words (T4, T6, T10, T11)

| Today | Becomes |
|---|---|
| "The Gemini skill is not set up yet…" on home | removed from home; the setup page keeps its own steps |
| "4 to hand over to Gemini", "4 items to hand over" | "4 not sent to Gemini yet", button "Send" |
| "3 more from Gemini" | "Show 3 more" |
| "Accessibility and 2 more" | "A phone setting is off", button "Turn on"; other items under "2 more, when you like" |

- **Files:** `domain/.../GeminiTalk.kt` (notices near lines 176-180, 389, 531), `domain/.../NeedsYou.kt`, `domain/.../MorningScreen.kt`, `app/.../living/GeminiTalkUi.kt`, `app/.../living/CoachHomePane.kt`.
- **Done when:** no "skill" or "hand over" on home; the proxy can say what each line is for.
- **Owner:** merge; yes before any unused skill-warning code is removed.

### W63. Two copies, two names (T7, and the wrong turn on T1)

- **Sees:** in Your data: "Download all my memory", under it "A file of what Jarvis remembers. Jarvis cannot load it back yet. It is not your login." By the login: "Spare copy of my login".
- **Files:** `app/.../SettingsScreen.kt`, `app/.../MemoryPageScreen.kt`, `app/.../MemoryScreen.kt` (including the messages that say "Use Save a copy"), `shared/.../core/memory/AuraCredentials.kt` for the same messages.
- **Done when:** the proxy, asked to back up the login, does not pick the memory download.
- **Owner:** merge.

### W64. Is there a spare copy (T1)

- **Sees:** by the login, "Spare copy: none yet" or "Spare copy: you said you saved one on 25 Dec". On a phone with no login, "Had a saved copy?" and one button "Search Drive".
- "Drive" and "you said" stay honest: the app cannot see the file.
- **Files:** `app/.../MemoryScreen.kt`, `app/.../living/RedrawDay.kt` (the "Memory is not set up." line).
- **Done when:** the proxy finds the line from home, and on a fresh install reaches Drive's search and comes back.
- **Owner:** merge. A real try needs the owner's Google account on the phone.
- **Limit:** a stopgap. The person still has to have saved it.

### W58. Automatic spare copy (T1)

As written in 21. It replaces W64's lines when built. Why it is needed: the app's backup rules leave out all settings, so a new phone gets no login.
**Owner:** a free Google client, and a yes to Drive's hidden app folder if it meets the privacy points (not verified).

### W65. One "Needs you" card (T6)

- **Sees:** one card on home with one thing, one main button, a quiet "Not now" with Undo, and "2 more, when you like".
- **Order:** reminder ahead, save unconfirmed, time passed, spare copy, setup.
- Replaces the folded line and the separate signed-out and door lines. Silent during a talk or distress. Nothing when locked.
- **Files:** `domain/.../NeedsYou.kt`, `app/.../living/RedrawDay.kt`, `app/.../living/CoachHomePane.kt`.
- **Done when:** with three things waiting, only the most urgent shows, and "Not now" stays put until the next day.
- **Owner:** merge.

### W66. When talking stops (T9)

- **Sees:** "I can't talk right now. Typing and your reminders still work." Button "Type instead". The setup route for the password-like code sits under "More". Today: "Free limit reached… check your key in API keys" with a button "API keys".
- **Files:** `domain/.../NeedsYou.kt`, `app/.../living/RedrawDay.kt`, `domain/.../KeyError` wording.
- **Done when:** with no network or a used-up limit, the line shows and "remind me at 5pm" typed still sets a reminder. Check that before saying it.
- **Owner:** merge.

### W67. Stop before paying (T14)

- **Sees:** on home's menu, "Stop while I pay". Then "Stopped. I'm not listening or reading the screen." One button "Start again".
- **Files:** `app/.../living/RedrawDay.kt` or `CoachHomePane.kt`, reusing Payment mode (`app/.../PaymentDialog.kt`).
- **Done when:** two taps from home, and listening really stops.
- **Owner:** merge. Some banking apps object to the accessibility setting itself; this does not turn that off (not verified).

### W68. Find the password (T13)

- **Sees:** in Memory, "Change memory password". Then: "Change it on the database website first, then put the new one here." Button "Open the website", then the password box and "Save".
- **Files:** `app/.../MemoryPageScreen.kt`, `app/.../MemoryScreen.kt`.
- **Done when:** the proxy reaches the box, and a good test says "Done".
- **Owner:** merge; a real try needs the owner's sign-in.

### W69. Ask in plain words (T8, T12, T13, T14)

- **Sees:** typing "stop the dentist reminder", "delete that", "did it save", "change my password" or "stop while I pay" shows one button that does it. Nothing runs until tapped. Works with no network. If two things match, "Which one?"
- **Files:** `domain/.../FreeWords`, `app/.../living/RedrawDay.kt`.
- **Done when:** those five sentences each work in flight mode, with Undo after a delete or stop.
- **Owner:** merge. The spoken voice helper stays parked.

### W70. Load memory back (T7)

- **Sees:** "Load my memory from a file", what it will add, then one button.
- No import was found in the app or shared code. This writes to the database, so it needs a design: what happens to what is already there, and private items.
- **Owner:** whether to build it at all. Until then W63 says it cannot.

## Stays unfixed

- A talk where nothing was typed: Jarvis does not know a reminder was asked for, so W57 cannot offer it.
- "Can't tell" is honest but does not tell the person whether it saved. Knowing needs a confirmation tied to the talk, which nothing here provides.
- A new phone with no spare copy saved: no way back to the login.
- Memory cannot be loaded from a download (until W70).
- Free talking limits still run out.
- Reminders are unproven on a real phone, after a restart and under Do Not Disturb.
- The app cannot see whether a file reached Drive (until W58).
- All verdicts are the proxy's from labels; after W59-W64 it should try the fifteen tasks again on the emulator.

## Proxy verdict on this list (2026-12-25, from the words only, nothing tried)

- Stops them giving up mostly, not completely. Top three: W57 (offer the missed reminder), W65 ("Needs you" card), W58 (automatic copy).
- **Their order replaces the one above:** W57 with W65 first (W60 is needed for W57), then W59 and W62, then W58. W64 is cheap, so early. W61 before W68.
- "Can't tell" is acceptable only with the next step ("Check now" or "Remind me anyway"); alone they would give up.
- Would not notice W63; hardly W60 or W66 until something goes wrong.
- Still missing: one button to fix "cannot save until the skill is set up"; what the "hand over" and "from Gemini" items are, in their words; getting back to the password without hunting.
- Not satisfied until reminders ring on their real phone and they have got the login back on a new one.

## W71: Settings the proxy can use (2026-12-25)

Proxy judged the six Settings pages from their on-screen text (read on the emulator, nothing changed, the pages behind Advanced rows not opened): **not satisfied**.

- Reaching it is luck: nothing on home says Settings.
- "Five things" is really about eight; "My day" opens "Quiet & voice", six screens long.
- Repeated: listening mode and its Fix; Voice, Google Home wake, memory, Appearance.
- Not understood: listening modes, wake wording, voice engine and file names, sync and phone-copy rows, nearly all of Advanced. "Drops what was not seen" reads as deleting their things.
- "3 of 6 done" is hidden under "Something is not working".

**Done when:** Settings is visible from home; one short page (Quiet, Voice, Reminders, My memory and password, Looks, Help); each thing in one place in plain words; unfinished or broken shown at the top with one "Fix"; technical rows out of sight (moved, not removed); nothing sounds like deleting without saying what and asking first.

## Agreed (2026-12-25): methods, wellbeing, design and the proxy

This section wins over anything above that differs.

**Batch 1:** W59, W60, W57, W65 together.

- **W59:** only "Saved", "Not saved" (when the app knows) or "Can't tell". "Nothing new arrived" alone is "Can't tell". "Can't tell" always has a button: "Check now" only when Jarvis can read memory, else "Remind me anyway" if a reminder was asked for, else "Open Gemini" with what to look for. "Your words are saved" only if they were kept.
- **W57/W60:** an ask with no readable time is kept and offers "Pick time". Before leaving for Gemini, once and briefly: "Type it here if you want a reminder."
- **W65:** title "No reminder is set for this". Ahead: main "Remind me", small "No". Passed: "Still need it?", main "New time", small "Done", "Drop". One item; "2 more" opens them all, soonest first; none vanish. "Not now" never hides a reminder past its time: it returns once, quietly, an hour before (at once if less than that is left).

**Later changes**
- **W62:** the setup warning is not dropped: if saving cannot work, the card says so with one button "Set up saving", which goes through and back and claims nothing until a save works. "Not sent" and "from Gemini" items open to show what they are.
- **W61:** also "Done" with Undo; Delete stops its reminder.
- **W69:** the button names the item.
- **W71:** a visible "Settings" on home; one page (Quiet, Voice, Reminders, My memory and password, Looks, Help); a Fix line only when something is broken; technical rows under Help, nothing removed; choices left off never count as unfinished.

**Order:** batch 1, W62, W64 with W63, W71, W61, W68, W66, W67, W69. W58 when the owner supplies the Google client. W70 waits for the owner.

**Not solved:** asks made only by voice inside Gemini. Not done until a reminder rings on the real phone.

**W71, Advanced (proxy, 2026-12-25):** reads as "do not touch"; the "Advanced" drawer goes. Needed things come as a plain line with one button, only when wrong (reminders blocked "Allow", voice stopped "Fix", "Finish setting up"). Self-check, repair and model choice run by themselves and speak only on failure; they never delete, sign out or cost money without asking. Account under "My memory and password"; languages under Voice; appearance under Looks. Everything technical (first piece, usage, logs, diagnostics, experimental automation) sits in one small "For whoever is fixing this" at the bottom of Help, with "Send a report" that shows its contents, holds no password or keys and sends nothing until tapped. Hidden first, nothing removed.

## Batch 1 trial on the emulator (2026-12-25)

Built and merged (145/40.108-40.113). Typed an ask, went to Gemini in the browser, sent nothing, came back.

Proxy, judging from descriptions:
- **Satisfied:** the card at the top (it was below the fold first, and they would have missed it); "Will ring: Sun 27 Dec, 5:00 PM (Once)".
- **Not satisfied:** "Can't tell" lands in the same card and reads as if the reminder failed. It says it can't check, yet offers "Check now". "Keep on phone", "Not now" and "Dismiss" sound the same. The new reminder shows twice and repeats "remind me about". The typed words stay in the box. "3 more" says nothing.
- **Wanted there:** "Your reminder is set. Not saved to memory yet." with "Set up saving" and "Not now", apart from the reminder card.

Not seen: the reminder ringing, the passed-time card, the signed-out flow.

### W72: the notice after "Remind me" (proxy: fix next, 2026-12-25)

- The confirmation "Will ring: <time> (Once)" stands alone with "Got it" (closes the message only). The reminder is not shown a second time lower down.
- Separately and lower: "Your reminder is set. Jarvis couldn't save a note of this to your memory." ("may not be saved" unless it knows), with "Set up saving" and "Not now". No "Check now", "Keep on phone" or "Dismiss".
- "Not now": comes back once tomorrow, then stays quietly in the list.
- The bottom box empties only after the words are saved, and they can be seen somewhere.
- "N more" reads "N other things need you" and tapping shows them all.
- "Set up saving": one step at a time in plain words, no pasting or hunting where avoidable, brings them back, can stop halfway, says "Working" only after a real save, and the note goes in without retyping.
- Also: check that a reminder really rings, a few minutes ahead.

**W72 agreed** (methods, wellbeing, design, proxy; wins over the bullets above):
- "Will ring: <name>, <time> (Once)" only once the phone accepted the alarm; "Got it" (main, closes quietly), small "Undo". If blocked, say it is not set, with "Allow".
- After "Got it" the reminder stays reachable on home (change, stop, delete).
- Save unknown: "Your reminder is set. Jarvis can't tell if a note of it was saved to your memory." "Couldn't save" only when known. No second primary-looking button.
- "Not now": returns once tomorrow, home only, no sound or notification.
- "1 other thing needs you" / "N other things need you".
- "Set up saving" opens today's setup steps for now, returns to this notice, survives stopping halfway, says "Working" only after a real save, keeps the words and sends them once saving works. Fewer steps and no pasting are later goals.

### W72 trial on the emulator (2026-12-25)

Built, reviewed, merged (145/40.114). Ask typed at 10:20 for 10:27; "Remind me"; the app left; notification posted at 10:27 with "Done" and "Stop reminder" (high importance, default sound; nobody heard it).

Proxy: "much better, I'd use this".
- **Satisfied:** the card, the box emptying, "Will ring" with Undo, the notification arriving.
- **Left:** time written twice; should read "Drink water"; wants "Later"; "Done" and "Stop reminder" sound the same on a one-off.
- **Accessibility card:** not understood, "Turn on" sounds like handing over the phone (W62).
- The memory note two screens down will not be seen; accepted.
- **Not proven:** heard from the next room or a pocket; on silent; after swiping it away. Needs the real phone.

## W73 · Proxy's verdict on every flow (2026-12-25)

From a plain description, not tried. **Not satisfied.** Would give up, worst first: (1) new phone and memory login; (2) a reminder not
heard; (3) asking about a project and getting nothing back with no reason; (4) Settings and Advanced, mildly. Also missing: **Later** on a
reminder, changing or deleting saved things (not checked whether the app has it), a text option on the heavy screen. Confusing words:
"Talk it over with Gemini", "kept plans", "hand over", "To sort", "Working on", Accessibility "Turn on".

Typing "remind me ..." with a time and pressing Send sets the reminder on the phone with no model or Gemini (read in
`JarvisViewModel.sendText`), but a search of the screens found no line that says so. The proxy would not find it and would go through
Gemini.

### W73 where lead and proxy agree (2026-12-25)

Each ranked the candidates without seeing the other's answer. Lead read the code; nothing run. **A ranking, not a go-ahead to build.**

| | Proxy | Lead |
|---|---|---|
| 1 | Reminder heard | Reminder heard, with "Later" |
| 2 | Memory login on a new phone | Memory login on a new phone |
| 3 | Say why nothing came back | Say on screen that "remind me" can be typed |

- **Agreed:** reminder heard first, memory login second. Settings tidy is not next. The heavy-screen text option stays on the list.
- **Differs:** third place. The proxy puts "Later" next, then the hint.
- **Lead's code findings:** "Later" exists on coached reminders but not on typed ones (`notifyReminder` in `AndroidPlatform.kt`: no buttons,
  ordinary sound). Changing and deleting largely exist (typed reminders not checked). A one-time "Type it here if you want a reminder."
  exists (`GeminiTalk.kt`), so the line above saying no screen mentions it is wrong; it gives no example. A save-to-Drive path for the
  login exists; lead believes nothing prompts for it.

### Typed reminders with Done and Later: agreed, built, tried (2026-12-25, 145/40.123)

**Agreed** (proxy, methods, wellbeing, designer): always a notice, words as title, **Done** and **Later** (30 min, new time shown), words
kept off the lock screen, one sound. Choices made where they differed: no second sound (wellbeing and W56 over proxy and design);
"Later", not "In 30 min"; speech rules unchanged (wellbeing wanted speech only in a talk the person started, design never when locked).

**Tried on the emulator** (no tests run; sound not heard; not on the real phone): drops down over the home screen with a bell; own row;
**Later** shows the words and the new time, and home lists it; **Done** removes it. Not tried: lock screen, silent, quiet hours, spoken,
swipe, notifications off.

**Proxy: partly satisfied**, would use it for small things. Would give up: (1) swiped means gone, not even on home; (2) one ping,
missed from another room; (3) nobody has heard it. Also wants cancel or done after **Later**.

**Not built, asked for:** keep a swiped or unanswered one on home until **Done** (methods, proxy); the same for reminders tied to a saved
item; words on the lock screen are still visible if the phone is set to show everything.


## A swiped or missed reminder stays on home: agreed, built, tried (145/40.124, 2026-12-27)

- Agreed: one card ("Still to do") with Done, Later, Drop; never removed without a tap; no red, no "late".
- Left out: the next-morning nudge. Experts allow it only for reminders the person marked and said yes to; typed reminders have no mark yet.
- Proxy on the built card: mostly satisfied. Would give up if never heard, if a bill sits unseen for days, or if Clear older wipes bills
  unseen. Annoyed by "in 1 minute to" staying in the words, and by "2 more" next to "3 other things need you". Reads Drop as delete.
- Proxy wants next: hear one ring, then the bill nudge.
