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
