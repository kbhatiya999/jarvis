# Proxy to-dos, in order (2026-12-24)

Covers W30-W38 from [20-walkthrough-todos.md](20-walkthrough-todos.md) and D-133, D-134. The proxy is the `human` agent: an imagined person, not proof.

**Owner's wish: say that memory needs signing in early**, on the first screen, before the person sets off to Gemini. Not after, and not only in small print.

A step is done when it is merged, `tilt:build` has passed and the check below has been done. Merging needs the owner's yes.

## 1. Being built now (agy, branch `handoff-w34`)

No commit or change was visible in that branch when this was written. Order follows D-133.

| Id | When done, a person can | How the proxy checks it | Size |
|---|---|---|---|
| W34 | trust what Jarvis says it kept | Type only into Gemini, not Jarvis: the card must not say words or dates are kept. Then type in Jarvis first: it says so, and they are there | small |
| W38 | see at once that memory is signed out, and sort it or ignore it | Open the app signed out: one short line on the first screen leads to sign-in. Ignore it: no repeated nag. Sign in: the line goes | small |
| W35 | know what to tell Gemini, and whether it can be saved, before leaving | Press the Gemini button signed out and signed in: both say the words to use and the truth about saving, before Gemini opens | small |
| W36 | pick only what works | With no Gemini app installed, it is not offered. "Change" says what it changes. "Memory is not signed in" shows once | small |
| W37 (button only) | open their saved database file in Drive, app or web | Save a copy, press the button: Drive shows it. One plain line says the file is the password. Nothing is saved, sent or filled in without them | small to medium |

W36 is the one to drop if time runs short.

**Risk in W37:** today Jarvis does not remember where the copy was saved. It may not be able to open that exact file, above all on the web. Not verified. If only Drive itself can be opened, the button must say so.

## 2. Blocked on the owner

| Id | When done, a person can | How the proxy checks it | Size |
|---|---|---|---|
| O1 | use a signed-in memory (the owner enters the password themselves, on their phone; it never goes into chat or the repo) | Test the connection passes and the signed-out line is gone | small |
| O2 | rely on it on a real phone: speech, the Gemini app, Drive, permission prompts | The owner tries the steps below and tells the proxy in plain words what happened | medium |

## 3. Built but not properly tried (after section 1, O1 and O2)

All compiled and merged. The proxy saw only part of W30 and the "cannot check" case, signed out.

| Id | When done, a person can | How the proxy checks it | Size |
|---|---|---|---|
| W30 | start "Talk it over with Gemini" from the first screen, app or web, and have the choice remembered | Choose once, close Jarvis, come back: same choice | small |
| W31 | learn whether it was saved, and take the other way if not | Describe an invented project: "Saved" only if it arrived. Force a miss: "Not saved", other way offered, words kept | medium |
| W32 | go through with no setup homework | One line names what to sign in to and with which account; words and dates stay on the phone meanwhile | small |
| W33 | be coached on what they told Gemini | A nudge before the date, one next step, then "did it happen?". Count the nudges: would they mute it? | medium |

"Saved" is Jarvis matching your words against what arrived. Gemini does not confirm it.

## Dropped (D-134)

Automatic writing, uploading, downloading or filling in of the database file. So also: picking it up by itself after a reinstall or on a new phone. Saving and choosing it stay by hand.

## Open questions for the proxy

1. W38: after "ignore", is the line gone for good, until the next start, or until something needs memory? (Suggest: until something needs memory.)
2. W35: signed out, should the Gemini button still go on, or offer sign-in first? (Suggest: offer sign-in, with "Go anyway".)
3. W37: if the button can only open Drive, not the file itself, is it still worth having?

## Added after the checks (2026-12-24)

W34, W35, W36, W38 and the Drive search button (W37) are merged and compile for Android and shared iOS (145/40.81-40.87). Not tried on a device.

Proxy's later answers (D-135): the signed-out line returns once, the next day; signed out, the Gemini button offers "Sign in first" beside "Go anyway".

Not built yet, from `methods` and `wellbeing` (reading only):

| id | What | From |
|---|---|---|
| W39 | "Not yet" should ask when, or what is next, instead of ending the follow-up | methods |
| W40 | A project that arrives without a date still needs a next action, or is shown as stalled | methods |
| W41 | "Saved" reads surer than a word match: say what was found, and never imply a reminder that is not set | wellbeing, methods |
| W42 | Offer real dates to the phone's calendar, or say "not on your calendar" | methods |
| W43 | One calm kept item to retry, edit or delete after "Not saved" or time away; no backlog or overdue pile | wellbeing |
| W44 | Coaching: at most one nudge per thing, a one-tap "stop this", no "missed" wording | wellbeing |
| W45 | A signed-in, end-to-end try: describe, find it, get the nudge, answer "Not yet" (needs the owner's sign-in) | methods |

Open disagreement: `wellbeing` would not put a sign-in choice between a tired person and talking; the proxy wants it, with "Go anyway". The proxy's choice is what is built.

## Third try on the emulator (fresh proxy, build 710adfe, 2026-12-24)

Seen: the first screen said memory is not set up; the Gemini button offered "Set up memory" or "Go anyway"; nothing claimed words were kept. The proxy found it mostly honest but would not use it again for plans. No message was sent to Gemini this time.

| id | What | Seen |
|---|---|---|
| W46 | Keep a plan and its dates, with reminders, without any database set up | Ten steps and a database password are where the proxy gives up |
| W47 | On coming back, say "Not saved" plainly and let the person type the plan and dates right there | "Cannot check if it saved" sounds as if it might have, after being told it could not |
| W48 | Tidy the result card: drop "Gemini is open" once back in Jarvis, and say what the account line is for | Both read as odd |

Also: an old result card from an earlier try stayed on the first screen beside the top line, so memory was mentioned twice.

## Proxy's next order (D-136, 2026-12-24)

1. W46 with W44's reminder rules. 2. W47 with W48. 3. W41.
Later: W42 (say "not on your calendar" meanwhile), W43, W40. Left: W39. W45 waits for the owner's sign-in.

W46 starts from what exists: the phone already holds a reminder first and syncs later (D-129), and keeps typed words (`PhoneFaint`). The database stays replaceable.

## Built: D-136 (145/40.88-40.92), 2026-12-24

W46, W44, W47, W48 and W41 are merged and compile for Android and shared iOS. Not tried on a device; no tests added.

Smaller points the last review left open:
- A chosen reminder on a plan linked to a memory item with a different time is cancelled and asked again; if that card is ignored it is lost.
- While a silence or quiet-hours retry waits, the row says "Did not ring" with no Stop, though it will still ring once.
- A time on a later, unrelated line ("dentist 18 Jan; call Sam 5pm") moves the earlier date to that time.
- The "Pick a date" card can no longer appear; removing its code needs the owner's yes.

## Emulator try of D-136 (fresh proxy, build d001185, 2026-12-24)

Worked: "dentist 18 Jan, 7pm" read as Mon 18 Jan 7:00 PM; the day-before reminder was really scheduled (17 Jan 19:00 in the system's alarms); changing the words kept date and reminder; "Stop this" removed the alarm and said "Reminder stopped". The proxy mostly trusts it and would keep a dentist date here.

Not tried: a reminder actually ringing, a reboot, "Saved", speech, Gemini.

| id | What | Seen |
|---|---|---|
| W49 | Once kept, the card's heading should say it is kept, not "Not saved"; the memory and account text should not sit above the plan | The proxy would believe the heading and write it down elsewhere (the worst one) |
| W50 | "Stop this" should say it stops the reminder | Unclear beside "Delete" |
| W51 | Make clear what "● Listening" means | The proxy could not tell if the phone was hearing them |

Also seen: "Use Sun 17 Jan, 7:00 PM" sits beside "Keep reminder" and means the same; an evening popup covered the home screen on opening.

## The result card, asked button by button (same proxy, 2026-12-24)

W49 seen working after a restart: "Kept on this phone", the plan first, the memory line below (build 82e767e). "Stop reminder" (W50) was not on screen in that look.

| id | What | Proxy, from the picture only |
|---|---|---|
| W52 | Before anything is typed, the card must make sense and every button must say what it does | Only the box and "Keep on phone" were clear. No idea about "Set up memory", "Dismiss", "Keep a plan" (how it differs from the box) or "Where it opens". The card reads like an error message and a notepad stuck together |
| W53 | Spoken help that answers "what is this?" about the screen, and can be talked back to | Wanted only when asked: never starting by itself, no opening tour, not needed with sound off. It does not replace a clear card |

## The clearer card on the emulator (build a09a596, 2026-12-24)

W52 built (145/40.95-40.96) and seen: the empty card and the kept card match the drawing; "Where it opens" is hidden without the Gemini app. The proxy finds it clear and, by proxy, good enough for the phone. Not seen: "No plan to keep" with typed words, the reminder choices in the new card, a reminder ringing.

| id | What | Seen |
|---|---|---|
| W54 | A date with no time shows "9:00 AM", which the person never said | Reads as made up and slows the reader |

## A reminder rang (emulator, 2026-12-24)

"drink water today 8:48pm" with the at-the-time choice: the alarm was set, and at 8:48 the app (in the background) posted "Reminder: drink water today 8:48pm". Its channel is default importance with sound, no vibration and no pop-up; the sound was not heard or checked. Not tried: a later day, after a restart, the day-before one, the phone itself.

| id | What | Proxy |
|---|---|---|
| W55 | A plan reminder should buzz and pop up, respect Do Not Disturb, and stand apart from "Jarvis active" | Would probably miss it |

W55 built (145/40.97) and seen on the emulator: at 9:00 PM the plan reminder popped up over the home screen with "Stop reminder", on its own "Plan reminders" channel (high importance, vibration on, does not bypass Do Not Disturb). Buzz and sound not felt or heard; locked screen, restart, a later day and Do Not Disturb not tried. Someone who had silenced "Project follow-ups" will have plan reminders pop up again. The proxy would notice it when looking at the phone.

## How insistent should reminders be (proxy, and a web search, 2026-12-24)

| id | What | Proxy |
|---|---|---|
| W56 | Ordinary things: as now, once. Appointments and bills: stay on the lock screen and list until dealt with, with "Done" and "Later", buzz once or twice more if ignored, then stop. A full-screen ringing alarm only for what the person marks "must not miss". Never over a call, while driving or through Do Not Disturb. Without asking: at most one pop-up, buzz and sound at the chosen time, then sit quietly. No guilt or streak messages | Too short for things that must not be missed; endless repeats would make them uninstall |

Seen on the web (search summaries, pages not opened): open-source Android reminder apps ring until answered or raise an ignored reminder to full screen ([habits-reminders-todos](https://github.com/wwwescape/habits-reminders-todos), [Cadence](https://github.com/shreyansh-deb/Cadence)); blockers and scheduled AI calls are the stricter kind, pets and forgiving streaks the gentler ([survey](https://www.routinery.app/blog/apps-that-nudge-you-when-you-skip-goal)). From Android 14, full-screen alerts are granted by default only to alarm and call apps ([Android](https://developer.android.com/about/versions/14/behavior-changes-14)). Jarvis already declares full-screen, draw-over and exact-alarm permissions.

W56 built (D-139, 145/40.98-40.100) and tried on the emulator. The three choices show when keeping a plan. "Must not miss" with the app in the background: pop-up with Done, Later (30 min), Stop reminder, alarm sound and vibration requested, gone after about a minute, quiet notice left. With the screen off: full-screen alarm; "Stop reminder" was white on white, fixed and seen working; Done and Stop ended the ringing. Not tried: "Keep until done" and its extra buzzes, Later, a call, driving, Do Not Disturb, a locked phone with a PIN, restart, a real phone.

Silent reminders (proxy, 2026-12-24): silent is fine; reading a plan aloud in public would make them switch it off. If ever built: opt-in for "Must not miss" only, said once, never in calls, Do Not Disturb, silent or at night, and only after reminders are proven on a real phone.

Gemini round trip on the emulator (2026-12-24): from the app, "Talk it over with Gemini" (then "Go anyway" while memory is not set up) opened Gemini web signed in; the jarvis skill was there; a test reminder was sent; it stopped at the person's own consent screen for Jarvis Memory. The app's memory is still not set up. By design a reminder arriving from memory is offered on the phone and set only after a tap.

Round trip, continued (2026-12-25): after the person connected Jarvis Memory in Gemini, Gemini saved the test reminder. It was answered after midnight, so "tomorrow" became the 26th, and Gemini said so. Back in Jarvis, whose own memory is still not signed in, the card said "Gemini did not save it". That is false: the app cannot know. Open: say it cannot check, not that Gemini failed.

Memory login form (145/40.101-40.104), seen on the emulator with a made-up file: a placeholder password is left empty with the cursor there; typed values survive leaving the screen; "Save changes to the file" rewrote only the password line. Not tried: paste, a Drive file, Test the connection with a real login, restart. Small: the save dialog names jarvis-neo4j-credentials.txt whatever the file is called.

Login buttons (145/40.105), proxy answer 2026-12-25: one main button at a time; after a good test say done; Set up memory only for an empty store; Google Drive stays a manual button for now (automatic is later, not dropped). Built and installed on the emulator. Seen there: an untested screen shows only "Test the connection". Not seen: the done, empty, failed and other-layout states.

| W57 (to build) | A reminder asked for must never vanish unseen. After sign-in or a late sync, one quiet card "These didn't get a reminder": still ahead "Remind me / No"; time passed "Done / New time / Drop"; three at most, then "N more". Never ring or set anything without a tap, never offer one already set or refused. Say at talk time when a reminder cannot be offered yet | Silent miss would break trust |

W57 cause, read from the code (2026-12-25): a talk started while the app's memory was signed out has no starting version, so it is marked timed out and no "Remind me?" is made from it. Open: the app may not know which saved items the person asked to be reminded of.

Drive upload tried on the emulator in Drive web, 2026-12-25. The phone view has no upload button; it needs "Desktop Version" (tiny text), New, New folder, New, File upload. The proxy would not have found it and takes back "good enough": a copy that depends on remembering is not a backup. A Jarvis folder now holds the saved copy, uploaded by hand.

| W58 (to build, after W57) | Ask once to keep a spare copy in Google Drive; then save and update it with no folder or name to choose; on a new phone offer "Found your saved login. Use it?"; show the date of the last copy and say when it stops working; touch only its own file; the copy not readable by just opening it; no extra password; "No" is respected | Would not remember a manual copy |

W58 to check before building: Drive's hidden app-data folder may meet the privacy points; needs a free Google client set up by the owner. Not verified.

Proxy, same day, asked to back up remembering nothing with what exists: cannot. Until W58, wants a line by the login: "Spare copy: saved on <date>" or "none yet" (say "Drive" only if known), and on a new phone "Had a saved copy? Search Drive".

First-time copy, tried from the app with the proxy (2026-12-25, both earlier copies removed): "Save a copy (Google Drive)" then "Choose where" opens Downloads with no mention of Drive. The proxy would press SAVE and believe it went to Drive (not pressed in the trial). The old green line "Saved a copy where you chose." also reads as already done. Under W58: go straight to Drive, clear the old line, and never say Drive unless it went there.

Straight-to-Drive built (145/40.106, proxy said do it first) and tried on the emulator, 2026-12-25: warning, "Open Drive", then the Drive app's own box. It had no Google account, so nothing was saved (cancelled). Back in Jarvis: "Did you press Save in Drive?" with Yes / Try again. Not seen: Drive's upload screen, the file arriving, the "You told us" line.

Proxy verdict, 2026-12-25: the straight-to-Drive trial FAILED and the proxy gave up; 145/40.106 is not done. With no account in the Drive app they do not know what to do, the app says nothing about signing in, "If so, your copy is in My Drive" reads as saved and they might tap Yes to clear it, and they would not copy by hand. No copy the app made is in Drive now (the hand-made one is in Trash).

Proxy tried again from the home screen with the Drive app signed in, 2026-12-25: GAVE UP, not satisfied. Nothing there mentions a spare copy. Path guessed: Everything, Settings, Your data, then "Export memory" (because it says "Save a copy"), which saves the whole memory to Downloads, not the login to Drive. It stopped there and would not have tried the "Memory, Ready" line, which reads as status. So 40.106/40.107 were never reached by this route.

Fifteen tasks judged by the proxy from labels only, nothing tried, 2026-12-25: 1 finish, 5 unsure, 9 give up. Not satisfied.
- Give up: login back on a new phone; reminder told to Gemini before sign-in; whether Gemini saved it; the "Gemini skill" note; one reminder impossible to miss; "Accessibility and 2 more"; memory back from an export; delete one mistaken item; voice stops or key runs out.
- Unsure: "4 to hand over to Gemini"; "3 more from Gemini"; change or stop a reminder; change the memory password; stop before a banking app.
- Finish: silence for a meeting.
- Three worst: the missed reminder, not knowing it saved, the new phone.
