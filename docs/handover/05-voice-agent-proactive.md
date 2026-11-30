# 5. Voice, the agent framework and speaking up

## 1. Voice (`core/LiveSession.kt`, `core/Tools.kt`, `core/Prompts.kt`)

- `LiveSession`: one Gemini Live WebSocket session (`MODEL = "models/gemini-3.8-live"`, `VOICE = "Charon"`), mic audio 16 kHz PCM up, voice 24 kHz PCM down, transcripts of both sides, tool calls. Created by `Jarvis.createSession(systemPrompt, listener, speakOnly, interruptible)`; callbacks on the main thread. It uses the Gemini key in `Jarvis.apiKey` (also settable as the Gemini key in memory settings).
- `Jarvis.systemPrompt(extra)` = `Prompts.PERSONA` + `Prompts.context` (contacts, language rules, `addressedRules`: only answer speech meant for Jarvis, else `stay_silent`) + (memory off: `timedContext` with the pending timed reminders; **memory on: just "The current local time is ..."**) + `voiceContext()` (the working-set summary: "WHAT YOU KNOW FROM THE USER'S MEMORY") + `extra` (one of `Prompts.proactive|wakeTalk|followUp|relay`) + the conversation memory.
- **Voice tools** (`Tools.declarations`): `send_message`, `set_timed_reminder`, `move_timed_reminder`, `cancel_timed_reminder`, `list_timed_reminders`, `stay_silent` and `end_conversation` (handled by the session), and, **only when memory is on**, `ask_jarvis` (-> `Memory.askFromVoice` -> `Memory.ask(..., Source.VOICE)`, the same front door as typing, so an edit is one cheap request; the result text is said by the voice model) `go_quiet(until, reason)` (free, `Memory.quietUntilLocal`), `save_journal(text, mood)` (free, `Memory.journal`: their own words, private, honest result) and `show_screen(screen)` (free, `Memory.showScreen`).
- With memory on the voice prompt tells the model to send reminders and changes to `ask_jarvis`; the phone-local timed-reminder tools remain as the fallback and for memory-off use.
- A voice turn does not wait for a deep run: `escalate` for a voice request runs the deep side in the background and says it will come back (`Memory.followUp` speaks the answer later).
- After a conversation ends, `Memory.conversationEnded` schedules `digest()` (keeps what memory should hold from what the voice model answered alone).

## 2. Active mode (`core/ActiveMode.kt`, `app/ActiveModeService.kt`)

Shared rules (on/off, the wait between talks (`cooldownSeconds`, none by default), quiet-hour ranges (off by default) `HourRange`, when it last spoke, the wake phrase mode `WAKE_CONVERSATION|ALWAYS|OFF`, `interruptible`, `privateAloud`) in prefs `jarvis_active`. Android adds the bad-moment checks (a call, Do Not Disturb, silent mode, locked screen, headphones: `AndroidProactive.senses()`). `ActiveModeService.speak(outcome)` is how a wake's talk is spoken; if it cannot, a notification with Talk and an inline Reply is posted (`WakeReplyReceiver` -> `Memory.replyFromNotification`).

## 3. The agent framework (`core/agent/Agent.kt`)

Flow per alarm: `Trigger` -> already handled? (`wasHandled(key)`) -> the `Feature` that `handles` it -> `Outcome` (`Speak`, `Notify`, `Silent`) -> `Output` -> journal line (`onDecision` shows decisions in the chat). `agent.schedule(id, atMillis, payload)`, `cancel`, `onAlarm`, `rearm` (after reboot), `pending()`; persisted in prefs `agent`. Android plugs in `AlarmScheduler` (exact alarms), the `Output`, and the phone's zone clock (`AgentClock.parseLocal("YYYY-MM-DDTHH:MM")`, `describe`, `nowForPrompt`, `hour`, `localDate`).

Registered features: `TimedReminders` (the phone-local list, prefs `agent_timed_reminders`, max pending enforced, says the reminder at its time) and `WakeFeature` (`wake:` timers; `missed` re-plans). Android's `AgentAlarmReceiver` sends a `wake:` alarm to `WakeWorker` instead of firing in the receiver.

## 4. Quiet

"Quiet" = a time before which Jarvis does not speak up on its own (`settings.quietUntil`, in `WakePlanner` and `mustStayQuiet`). Ways to set it: the zzz icon (`Memory.quietFor(HOUR|EVENING|TOMORROW)`, `clearQuiet`), by voice (`go_quiet`), by typing/saying it to the edit lane (`quiet_until` tool), or a model run on the phone (`PhoneTools.quietUntil`). All end in `Memory.quietUntilLocal` or `quietFor`; both re-plan the next wake. It does not stop the person talking to Jarvis.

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
- **Voice tools:** `hand_to_gemini(topic)` saves, queues and posts the "Open Gemini" notification (it does not open Gemini by itself); `save_journal` needs `visibility` private or normal, asked from the user ([10](10-gemini-account-hyper-wake.md) 4.1, 6.1).

- **Hyper fix:** the name wakes Jarvis whenever the listener runs (`ActiveMode.wakesOnName`); a heard-but-ignored name is logged with the reason ([11](11-accounts-and-hyper-fix.md) 1.1).
