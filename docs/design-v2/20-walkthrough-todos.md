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
