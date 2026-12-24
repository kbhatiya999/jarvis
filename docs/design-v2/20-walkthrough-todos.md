# To-dos from the newcomer walkthrough (2026-12-24)

One fresh `human` agent, one task, on the emulator: "remind me to pay the electricity bill on Friday", typed. Fresh install, a Gemini key with
no credits, no memory set up. It gave up and set a phone alarm. An imagined person's reaction, not proof; causes are from reading code, not run.

Rule agreed by the experts: **a plain reminder never needs a key, account, network or model.**

| No. | To-do | What the person saw | Cause |
|---|---|---|---|
| W1 | Keep the typed words on the phone before anything else, and keep that thread visible after the voice closes | Their words were nowhere | `ensureSession` puts the line in a voice thread; `peekTyped` reads typed threads only (`Chats.kt`) |
| W2 | "Remind me … Friday" makes a reminder offline, and My day and Coming up show it | No reminder anywhere | `FreeWords` sends "remind me" to Talk; only `NotePage`/`NoteSource` read reminders |
| W3 | The answer says what was done (words, day, time, Change, Undo); never "Kept what you said" unless true | A claim with nothing behind it | Default line in `RedrawDay.kt` |
| W4 | A failed model shows one plain line, no codes or addresses, and never takes over the screen | "Closed (1011) … prepayment credits are depleted", "Do I owe money?" | `closeReason` softens only "exhausted" (`LiveSession.kt`) |
| W5 | No "not saved to Gemini" banner when the skill was never added and nothing is queued | Banner that opens "Nothing queued" | `syncBlocked` counts a missing skill as unsaved (`LivingPorts.kt`, `CalendarPane.kt`) |
| W6 | Setup can be skipped; ask for keys and email only when something needs them | Gave up at the first screen | `keyScreen` blocks the app (`MainActivity.kt`) |
| W7 | One input field and one send; no second Talk screen or second Talk button | "Two boxes, two Talk buttons" | Coach pane over the home bar |
| W8 | One "take in what the person said" port for typing and speech: journal, interpret (rules first), one gate, receipt | (not seen; found in code) | Typed goes to the router, speech streams to the live model |

Order: W1 and W2, then W3 to W5, then W6 and W7, then W8 (W1 and W2 can be its first slice).

**Owner's call:** W6 removes the key wall, and W2 makes the phone, not Gemini's memory, the first holder of a reminder.

Not covered: speaking, ticking off, putting something off, correcting a mistake. None could be tried after the first task failed.

## Second round (2026-12-24, after W1-W6)

The reminder now works with no AI: "Reminder set", day, time, "On this phone only". The same newcomer then tried to chat and change the key.

| No. | To-do | What the person saw |
|---|---|---|
| W9 | Ask only for what the thing in hand needs, in plain words | Tapping Talk: "Required before turning on Active mode", "foreground service", accessibility; would have cancelled |
| W10 | Talk must show a conversation, or say why not | "● Listening" and nothing else |
| W11 | An error that says "Settings" takes you there with one tap | Found the key only through Everything, Settings, Advanced, API keys, More, Replace |
| W12 | Plain error on the key screen too, no codes or web addresses | "prepayment credits", "HTTP 402"; "Am I being charged?" |
| W13 | Close the keyboard when a menu opens | The keyboard covered most of "Where to?" |
| W14 | A set reminder stays visible on the home screen | "Nothing is waiting on you": "my bill seems gone" |
| W15 | "Done" on a reminder card must not read as "bill paid" | Would not touch it |

W13 was seen only on the emulator. W14 is what the person saw after an emulator restart; whether the reminder survived was not checked.

Changing the key (same newcomer): "slowed me a lot; without a friend I might have given up".

| No. | To-do | What the person saw |
|---|---|---|
| W16 | Say which key to copy and that the free one is fine; mark the failing one | Several keys on Google's page, the failing one among them; "Set up billing" scared them |
| W17 | Say to come back, and move on to the paste step on return | No way back shown; the app still said "Step 1 of 3, open AI Studio" |
| W18 | Keep the link to the key page visible while replacing a key | "Manage your Gemini API keys" vanished when the box opened |

After the key was replaced with a free-tier one (the person pasted it; Save key and Test key were then pressed).

| No. | To-do | What was seen |
|---|---|---|
| W19 | Free tier: use only models that answer on a free key, and say why the others fail | Test key: "Some models fail", 1 of 5 answers; 3.8 flash, 3.6 flash, 3.1 flash lite, 2.5 flash lite failing; no reason shown or logged |
| W20 | The home card shows the message just sent and its reply (W1 and W3 not met here) | "Nothing sent yet." while the chat held the words and a reply "Listening." |
| W21 | The voice must work on the free tier or say plainly that it cannot | Talk screen header: the key "could not be accepted", after the new key was saved |
| W22 | Clear the old failure as soon as the key changes | The "credits ran out" card stayed on the home screen |

W19 and W21 are D-130 (free tier). Causes are not yet found.

## A key from another email, on another device (owner's need, tried by the proxy 2026-12-24)

**Owner:** keep Gemini keys in one bucket per email. Those other emails are only for keys, not for Gemini in the app. The email may be signed in only on another device.

**Today:** up to 5 keys, More, "Add a key from another account", and an "Opens Google as" email per key. No list by email and no help with another device. The proxy was stuck: "I don't know how it can be done."

| No. | To-do | The proxy's wish |
|---|---|---|
| W23 | List keys under their email; "Add another email" leaves the main one and the Gemini app's account alone | "Change" looks like it swaps the main email |
| W24 | "Open on my other device": the key page as a square code or link | So the laptop opens the right page |
| W25 | Bring the key back without email or chat | "Point my phone at the laptop, or a copy that vanishes"; would not trust it in mail |

Ways to do W25. Owner chose the first on 2026-12-24 (D-131):
- The phone serves a one-time page on the home Wi-Fi; the laptop pastes the key there. Needs care: plain Wi-Fi traffic can be read unless it is encrypted.
- Skip the other device: sign in to that email in a private tab on the phone, copy, paste, close the tab. Nothing to build but the words.
- Scan a code on the laptop screen. Google's key page shows none, so the laptop would need a helper page.

Limits for the paste page: one key, one use, closes after a few minutes; the key is encrypted in the page with a one-time code shown on the phone. That stops someone listening on the Wi-Fi, not someone who can change the traffic, so home Wi-Fi only.

## Built 2026-12-24 (W9, W11, W12, W14, W19-W22): compiled, partly tried on the emulator

Left over from the last review:
- Talk: if a reply starts and never finishes (dropped connection), no idle timer runs until someone speaks.
- A "limit reached" message can name an older model failure as today's cause.
- My day reads the saved-item list while drawing; check it is cheap.
- Old saved key notes can still say "prepayment credits" until the key is tested again.
- The second voice model (`gemini-live-1`) is untried on a free key.

## Tried on the emulator, 2026-12-24 (build 9bd2469, free key)

- Test key: 3 of 5 models answer. `gemini-3.8-flash` was busy or unreachable; `gemini-2.5-flash-lite` is not available on this key. The earlier 1 of 5 included temporary failures.
- The coming reminder shows on the home screen.
- A typed question gets its reply on the home screen.
- Talk closed the microphone by itself after about 20 seconds of silence.
- Payment mode cut the microphone during Talk, kept Talk off, and listening came back on Exit.

Not tried: speech (the emulator hears nothing), the error card with its API keys button, the permission prompts (already granted), My day.

| To-do | What | Seen |
|---|---|---|
| W26 | A typed "what is next" should know the next item | Reply said it is not in today's brief while the home screen showed it |
| W27 | Say why Talk does nothing in Payment mode | The tap gives no visible reason |
| W28 | Say something when Talk ends in silence | The button goes back to Talk with no word |
| W29 | A send button of our own for typed text | Enter adds a new line; sending needed the keyboard's send key |

W26-W29 built the same day (145/40.74-40.75) and merged; compiled for Android and shared iOS, not yet tried on a device.

## Describe a project in Gemini, then find it in Jarvis (owner's task, tried by the proxy 2026-12-24)

Result: it did not reach Jarvis. Memory was not signed in and the Gemini skill was not set up on this emulator, and the message did not ask Gemini to make calendar entries, so this does not show what a set-up phone would do. No Gemini app is installed on the emulator, so only the web page was tried.

Where the proxy got lost, in order:
1. Nothing about Gemini on the first screen.
2. Found it under Everything, scrolled down, as "Hand over". A chat about a project does not feel like handing over.
3. "Hand over" showed two red warnings (skill version, memory sign-in) and unfamiliar names. Gave up on Jarvis here.
4. "More" asked for copy-and-paste setup between two places.
5. The web page worked, but Jarvis never said which Google account it expects.
6. Gemini gave a plan with no word about anything being saved.
7. "Coming up" opens on Today and says "Offline" although the phone is online.

Owner's need (2026-12-24): Jarvis stays on standby, confirms the first message was really saved, and if not, offers the other way (app to web or web to app), starting from the person's choice. Signing in and connecting stay with the person.

From the code: after a web hand-off sent by the Accessibility helper, Jarvis waits up to 2 minutes for memory to change and comes back to the front if it does. On no change it says nothing, and it never switches between app and web.

| To-do | What |
|---|---|
| W30 | One clear "Talk it over with Gemini" on the first screen, app or web, remembering the choice |
| W31 | Wait and say "Saved" or "Not saved"; offer the other way and keep what was said |
| W32 | No setup homework on the way: one plain line naming what the owner must sign in to and with which account; keep the words and dates on the phone meanwhile |
| W33 | Coaching for what was said to Gemini: a nudge before the date, one next step, then "did it happen?", without pestering |

Asked afterwards, the proxy was not satisfied with the calendar, did not believe telling Gemini is as good as telling Jarvis, and would stop using this route without coaching. The nudging Jarvis does for things it already holds was not tried.

W30-W33 built the same day (145/40.76-40.80) and merged; compiled for Android and shared iOS, not yet tried on a device. "Saved" is a careful match of your words against what arrived, not a confirmation from Gemini.

## Second try with the Gemini button (proxy, on the emulator, 2026-12-24, after W30-W33)

The button was found at once and Jarvis said honestly that it could not check. The proxy would still give up: memory was not signed in, nothing had been typed in Jarvis first, so nothing was kept and no reminders were set.

| To-do | What | Seen |
|---|---|---|
| W34 | Do not say words and dates are kept when nothing was typed in Jarvis | The card said so after the words were typed only into Gemini |
| W35 | Say what to tell Gemini, and whether it can be saved, before leaving Jarvis | Gemini opened with an empty box; "Say @jarvis" appeared only afterwards |
| W36 | Do not offer "Gemini app" or "Use app" when the app is not installed; say what "Change" changes | Both were offered beside "not installed" |

Also: "Memory is not signed in" appears twice in the same card. The database sign-in can already use Aura's credentials file (**Choose the .txt file**); the emulator has no Drive in its file list, so that was not tried.

## Paste once, then pick the database file up by itself (owner's idea, 2026-12-24)

| To-do | What |
|---|---|
| W37 | After a paste, offer (never silently) to keep a copy in Drive, remember it and read it next time; open its folder in the Drive app or on the web |

Today: **Paste copied text** fills the form, **Save a copy (Google Drive)…** writes the file where the person chooses, and **Choose the .txt file** reads it back. Nothing remembers the file, and Jarvis does not open a Drive folder.

The proxy wants not to paste again (new phone, reinstall), does not care about opening the folder, and would be put off by silent saving, a request for all Drive files, another sign-in, a stale file picked up silently, or the password on screen. They want to be asked, told which Google account, and able to remove it.

| To-do | What |
|---|---|
| W38 | Say on the first screen, in one short line that can be sorted or ignored, when memory is signed out; not a repeated nag |

Asked afterwards, the proxy was bothered to learn it only in small print after setting off for Gemini, while the home screen read "Next up" as if all was well.
