# 5. Voice, the agent framework and speaking up

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 3.1): `hand_to_gemini` and a talk that ends with a question for Gemini queue the request and post a notification that opens the Gemini tab; nothing is copied or opened by itself, and the follow-up is planned when the tab hands it over.

## 1. Voice (`core/LiveSession.kt`, `core/Tools.kt`, `core/Prompts.kt`)

- `LiveSession`: one Gemini Live WebSocket session (`MODEL = "models/gemini-3.8-live"`, `VOICE = "Charon"`), mic audio 16 kHz PCM up, voice 24 kHz PCM down, transcripts of both sides, tool calls. Created by `Jarvis.createSession(systemPrompt, listener, speakOnly, interruptible)`; callbacks on the main thread. It uses the Gemini key in `Jarvis.apiKey` (also settable as the Gemini key in memory settings).
- `Jarvis.systemPrompt(extra)` = `Prompts.PERSONA` + `Prompts.context` (contacts, language rules, `addressedRules`: only answer speech meant for Jarvis, else `stay_silent`; `thinkingAloud` (16/2.3): a long talk is welcome, no rushing in, a short acknowledgement at most mid-thought, an answer that takes in the whole talk) + (memory off: `timedContext` with the pending timed reminders; **memory on: just "The current local time is ..."**) + `voiceContext()` (14/2.3: only the planned talks, `render(planOnly = true)`, headed "PLANNED (a filtered window ... not the truth)"; the voice model may say what is planned next and sends anything about how things stand to `consult_mind`) + `extra` (one of `Prompts.proactive|wakeTalk|followUp|relay`) + the conversation memory.
- **Voice tools** (`Tools.declarations`): `send_message`, `set_timed_reminder`, `move_timed_reminder`, `cancel_timed_reminder`, `list_timed_reminders`, `stay_silent` and `end_conversation` (handled by the session), and, **only when memory is on**, `consult_mind(about, kind)` (16/4.2, declared `NON_BLOCKING` so the voice keeps talking; -> `Memory.consultFromVoice` -> `Memory.ask(Whisper.request(...), Source.VOICE)`, the same front door as typing, read-only behind the wall; the answer is a `Whisper`: facts under `Whisper.HEADER`, `scheduling` `WHEN_IDLE` for a question and `SILENT` for a note; it replaced `ask_jarvis`; the mind's questions, 16/4.5, reach the voice as held context after the user's turn, not through a tool) `read_back` (16/4.6, `NON_BLOCKING`: at the end of a talk with changes, the counts and the new, changed and needs-a-yes items, the full list in the chat; -> `Memory.readBackFromVoice`), `go_quiet(until, reason)` (free, `Memory.quietUntilLocal`), `save_journal(text, mood)` (free, `Memory.journal`: their own words, private, honest result) and `show_screen(screen)` (free, `Memory.showScreen`).
- With memory on the voice prompt tells the model to send reminders and changes to `consult_mind`; the phone-local timed-reminder tools remain as the fallback and for memory-off use.
- **16/2.4** (see [16](16-inbox-wall-and-voice-router.md)): the mic's hold while Jarvis speaks ends with the voice the session received (`playbackRemainingMs`, `HOLD_GRACE_MS`), the phrase listener hearing the name keeps the talk open (`heardSpeech`), and the log carries a line of mic numbers every 5 s and when Gemini's first words came.
- **16/2.5** (see [16](16-inbox-wall-and-voice-router.md)): once the person has started talking, only 8 s of quiet (`SpeechHold.TALK_QUIET_MS`) ends a talk (also past the 3-minute cap), the ceiling is 30 minutes, the first words never shorten the answer window, a talk the mic heard is kept as a Capture even with no transcript, and a tool-call turn counts as addressed (`LiveSession.lastTurnReplied`).
- **15/2, 15/3** (see [15](15-speak-freely-and-voice-switches.md)): a talk is not ended while the person speaks (`SpeechHold`: the answer window and the 3-minute cap wait, 15 minutes at most); `LiveSession` ends a turn after 2 s of silence with low end-of-speech sensitivity (`activityDetection`); the words of a turn cut by the session closing go to `Memory.keepSaid` (a raw `said` Event); free voice tools `set_listen_mode(off|active|hyper)` (`ListenModeHost`, `AndroidListenMode`; off waits for the goodbye, `ActiveModeService.stopAfterTalk`) and `set_gemini_target(app|web)` (`handOffInBrowser`), offered with or without memory.
- A voice turn does not wait for a deep run: `escalate` for a voice request runs the deep side in the background and says it will come back (`Memory.followUp` speaks the answer later).
- After a conversation ends, `Memory.conversationEnded` schedules `digest()` (keeps what memory should hold from what the voice model answered alone).

## 2. Active mode (`core/ActiveMode.kt`, `app/ActiveModeService.kt`)

Shared rules (on/off, the wait between talks (`cooldownSeconds`, none by default), quiet-hour ranges (off by default) `HourRange`, when it last spoke, the wake phrase mode `WAKE_CONVERSATION|ALWAYS|OFF`, `interruptible`, `privateAloud`) in prefs `jarvis_active`. Android adds the bad-moment checks (a call, Do Not Disturb, silent mode, locked screen, headphones: `AndroidProactive.senses()`). `ActiveModeService.speak(outcome)` is how a wake's talk is spoken; if it cannot, a notification with Talk and an inline Reply is posted (`WakeReplyReceiver` -> `Memory.replyFromNotification`).

## 3. The agent framework (`core/agent/Agent.kt`)

Flow per alarm: `Trigger` -> already handled? (`wasHandled(key)`) -> the `Feature` that `handles` it -> `Outcome` (`Speak`, `Notify`, `Silent`) -> `Output` -> journal line (`onDecision` shows decisions in the chat). `agent.schedule(id, atMillis, payload)`, `cancel`, `onAlarm`, `rearm` (after reboot), `pending()`; persisted in prefs `agent`. Android plugs in `AlarmScheduler` (exact alarms), the `Output`, and the phone's zone clock (`AgentClock.parseLocal("YYYY-MM-DDTHH:MM")`, `describe`, `nowForPrompt`, `hour`, `localDate`).

Registered features: `TimedReminders` (the phone-local list, prefs `agent_timed_reminders`, max pending enforced, says the reminder at its time) and `WakeFeature` (`wake:` timers; `missed` re-plans). Android's `AgentAlarmReceiver` sends a `wake:` alarm to `WakeWorker` instead of firing in the receiver.

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 3
- **30/3.1 to 3.4**: every unprompted talk and notification is decided by `SpeakPolicy` (urgency earns a voice, one budget of 6 a day for talks and notifications, a back-off per item from the ledger that doubles from 1 h to a day, one batched talk of at most 3 items, no model for a look that changed nothing, no regular look at night). See the page for the rules and the settings.
- **30/3.5**: a reminder is one sentence and a question, a brief is at most 3 items, a talk Jarvis opened ends after 45 s unless the person speaks (`ActiveModeService.openedTalkLimit`), and "not now" is `end_conversation` with the reason `not_now` (it sets the item's cooldown). `Prompts.wakeTalk` and `SkillParts.WAKE` say so.
- **30/4.1 to 4.4**: the channel follows the person (asleep, in a meeting, locked, headphones, car, low battery: `SpeakPolicy.ladder`, filled by `AndroidProactive.senses()`; new optional permission `READ_CALENDAR` for the meeting signal), an ignored urgent item climbs (next slot, quiet note, a card on Today) instead of vanishing, the digest and the Waiting for Gemini backlog are cards on Today with one daily quiet notification, and a step nobody raised lapses on the phone's copy. See [30](30-speak-policy-and-graph-contract.md).
- **30/5.1 and 5.2**: quiet hours and the evening wrap are on by default; the morning is the first unlock after the quiet window (`ActiveModeService` calls `Memory.onUnlocked` on `ACTION_USER_PRESENT`), once a day, as a brief of at most 3 things; a Home routine's "Hey Jarvis" is an addressed turn and the first of the day opens with the same brief (`Memory.routineOpening`).

## 4. Quiet

"Quiet" = a time before which Jarvis does not speak up on its own (`settings.quietUntil`, in `WakePlanner` and the gate's holds, `SpeakPolicy.hold`, which replaced `mustStayQuiet` in 30/3.1). Ways to set it: the zzz icon (`Memory.quietFor(HOUR|EVENING|TOMORROW)`, `clearQuiet`), by voice (`go_quiet`), by typing/saying it to the edit lane (`quiet_until` tool), or a model run on the phone (`PhoneTools.quietUntil`). All end in `Memory.quietUntilLocal` or `quietFor`; both re-plan the next wake. It does not stop the person talking to Jarvis.

## 5. Reminders: the two paths, joined

1. **In memory**: a planned step on a want (a `Move` with `due_at` and `Want.next_nudge_at`), written by the edit lane (`remind`), by a phone run, or by Gemini. Raised at a wake, so the limits that are on (quiet hours, wait, daily limit) can move it. This is the record Today and Gemini see.
2. **Phone-local timed reminders** (`TimedReminders`): exact alarm, spoken or notified at the time; not held back by any limit (`proactive = false`).

**12/4.1: the edit lane's `remind` does both.** `Memory` calls `TimedReminders.armForStep(text, at, moveId, aboutId)` for every applied step with action `remind` (also a moved one: the old timer is replaced), `cancelForAbout` when the step ends, and `WakePlanner.next` skips the steps in `exactMoveIds()`. So "in 2 minutes" is exact, at night too. Known gap: after the reminder is said the step stays pending in the graph until the next sort (the planner ignores it); a reminder spoken by the timer is not yet written back as acted. A log line `Reminder: armed for ...` records each one.

## 6. Jarvis to Jarvis (older, still live)

`Contacts`, `Identity` (an EC P-256 key pair; the address `jarvis:<inbox topic>.<public key>`; AES-256-GCM with HKDF over ECDH: changing the format breaks messaging between versions), `Relay` (ntfy.sh topics, ciphertext only, ~12 h retention, live stream while an app holds one, poll on open and every 15 min), `Inbox`. `send_message` is the voice tool.

## Changed by page 09 (journal, Today actions, Wake)

- **09/2.5** done: `save_journal` and `show_screen` (section 1 above and [09](09-journal-today-screens.md)).
- **09/2.8** done: the pure `WakeAction.next(activeOn, awake, chatListening)` decides what a tap on the Wake button does.
- **09/3.3** done: `JarvisViewModel.startJournalTalk()` and `Prompts.JOURNAL_MODE`; the Journal screen's Talk starts it.
- **09/3.6** done: the Wake button in the bottom bar wakes Jarvis from any screen like "Jarvis wake up": `ActiveModeService.wake` (existing), and new `awake` and `sleep(context)` (an `ACTION_SLEEP` that runs `powerDown()`); see [09](09-journal-today-screens.md).

## Added by page [10](10-gemini-account-hyper-wake.md)
- **Hyper mode:** `ActiveMode.hyper` makes the offline "Jarvis" listener run all the time with no rests and a partial wake lock, so it wakes on the lock screen with no Google routine; it still needs the app opened once after a reboot or kill ([10](10-gemini-account-hyper-wake.md) 5.1 to 5.3).
- **Voice tools:** `hand_to_gemini(topic)` saves, queues and posts the "Open Gemini" notification (it does not open Gemini by itself); behind the wall it is kept on the talk and handed off with the talk and the mind's notes when the talk ends, and so is a `consult_mind` question that needs Gemini (`Answer.WithTalk`, [16](16-inbox-wall-and-voice-router.md) 6.3); `save_journal` needs `visibility` private or normal, asked from the user ([10](10-gemini-account-hyper-wake.md) 4.1, 6.1).

- **Hyper fix:** the name wakes Jarvis whenever the listener runs (`ActiveMode.wakesOnName`); a heard-but-ignored name is logged with the reason ([11](11-accounts-and-hyper-fix.md) 1.1).

## Added by page [21](21-phone-copy-and-change-log.md)
- A reminder set by voice (`set_timed_reminder`) also records a `TIMED_REMINDER` entry behind the wall (21/3.7). `ActiveModeService` (~444-448) does not run `Memory.talkEnded` for a wake told inside an ongoing session: the local `RAISED` entry written when Jarvis speaks keeps the step from being raised again (21/3.5); calling `talkEnded` there would also record the answer.
