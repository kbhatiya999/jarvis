# 26. Handing work to Gemini: an audit of every path, and one design to replace them

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md)): of the paths below, every one that starts from a screen except the Gemini tab's is gone (A5, A7, A8, A10, A12, A13, A17); A1, A2, A6 and the talk and wake notifications now queue and open the Gemini tab (A6's `GeminiCopyActivity` is deleted). This is a step toward the single layer of the 26/x.yF drafts.

This page is an audit and a design, written 2026-12-02 from the code (no code was changed, nothing was installed, the phone was not touched). The audit is current fact. The design is `26/x.yF` future drafts only: nothing here is built, and the owner decides (rule in [AGENTS.md](../../AGENTS.md)). Where this page and the code disagree, the code wins.

The question: the app passes work to Gemini (the trusted assistant that writes to memory) in many places, and each place does it differently. Some post a notification, some copy text and open Gemini, some drive Gemini's page or app through the accessibility helper. This page lists every path, says where they disagree, and proposes one layer.

Pages read for it: [10](10-gemini-account-hyper-wake.md), [11](11-accounts-and-hyper-fix.md), [12](12-speaking-limits.md), [13](13-gemini-experiments.md), [14](14-conversation-and-context.md) (hand-off parts), [16](16-inbox-wall-and-voice-router.md) (inbox wall, 6.2 and 6.3), [21](21-phone-copy-and-change-log.md), [22](22-chats-and-threads.md). Nothing was run on a phone for this audit: where a finding rests on how Android behaves (the notification clash below), it says so.

## What is common to every path today

- **One clipboard, one notification slot.** Every hand-off that carries text puts it on the one system clipboard (`GeminiHandOff.handOff`, marked sensitive) and, when the app is not in front, posts the "Open Gemini" notification with one fixed id (7). A second hand-off before the person acts overwrites the first prompt and the first notification.
- **The prompt is the contract with the skill.** A request starts `@jarvis <words>` and ends `(context: now=..., source=..., captured=..., why handed off: ..., already saved on the phone: ...)`. The Gemini skill recognises some requests by their words (`ask.inbox`: "file my talks"; `ask.phone`: "check what the phone did"; `ask.basics`: "refresh my basics"). Nothing ties the other request strings to the skill (inconsistency 3).
- **The tray.** `Memory.addToTray` puts a `TrayItem` in `MemorySettings.waiting()` (kept 40, the oldest dropped silently). `Memory.copyWaiting` is the sender: it bundles up to 8 items and 12,000 characters (`HandOff.bundle`), calls the host, **removes the items from the tray**, records one `PendingHandOff` each (the last 5 are kept) and plans a follow-up wake 30 minutes later.
- **By default nothing is automated.** `geminiFillMode` is `off`, so the default hand-off is: copy, open, and the person pastes and presses send. The helper (typing, sending, reading the answer back) is opt-in and experimental. `GeminiTarget` has `WEB` and `APP`, but **no caller passes them**: every call uses `DEFAULT`, which follows `handOffInBrowser` (on by default, so the browser, as the person's email).
- **"Interactive" decides the route.** `interactive = true` (the app is in front): open Gemini at once and arm the helper. `interactive = false` (after a talk, from a wake): copy, notification, and **the helper is never armed**, even when the person taps the notification, because that notification opens Gemini directly (`GeminiHandOff.offer`).

## The audit

Row ids (A1 to A21) are used by the later sections. Two tables, one row each, because the columns do not fit on one line. "Wall" is the inbox wall (16/3.3), on by default. "Steps" is what the person does from the trigger on, counting the trigger tap when it is one, with the default settings (helper off) unless it says otherwise.

### Table 1: what starts it, what is sent, how it travels

| # | Path | Trigger (where) | Payload (how it is built) | Mechanism |
|---|---|---|---|---|
| A1 | Voice talk: something kept to go with the talk (wall on) | `hand_to_gemini` (`Tools.kt` -> `Memory.handToGeminiFromVoice`) or `consult_mind` ending in `Route.HandOff` (`Memory.offload` with `voiceAsk`) -> `withTalk` puts a `TalkHandOff.Ask` on `Talk.forGemini`; at the talk's end `Jarvis.createSession.onTalkEnded` -> `Memory.captureTalk` -> `handOffTalk` | `TalkHandOff.prompt` (the owner's words, why, `capture=<id>`, the mind's notes on one line, at most 2,000 characters) through `HandOff.prompt` | Clipboard plus the "Open Gemini" notification (`interactive = false`) and a hand-off card in the chat |
| A2 | Voice talk ended with nothing asked: "N changes ready" | `captureTalk` -> `Memory.changesReady` (list kept 20, notification id 8, chat route line); the tap opens `MainActivity` (`EXTRA_CHANGES_READY`), whose `onResume` calls `Memory.handOffReady(interactive = true)` | `ChangesReady.prompt`: "file my talks: N changes ready in the inbox (capture=...)" | The notification only brings Jarvis forward; then clipboard, open and the helper if on |
| A3 | Captures that are not voice talks: the typed chats (idle 5 minutes, or forced), journal entries (`journalToInbox`), shared text (`keepShared`) | `Memory.captureTypedThreads`, `journalToInbox`, `keepShared` -> `captureTalk` | The Capture itself is the payload (written to the graph or queued). The hand-off is the same "N changes ready" as A2 | As A2. The notification says "A talk is ready to file" even for a journal entry |
| A4 | A spoken request that goes to Gemini outside a talk's end: `hand_to_gemini` with no talk object or with the wall off (`handToGeminiNow`); the old `Answer.HandedOff` | `Memory.offload` (source not TEXT or NOTIFICATION) -> `copyWaiting(interactive = false)` | The tray bundle (`HandOff.bundle`) | Clipboard plus notification. The voice is told Gemini is not open yet |
| A5 | A typed request that needs Gemini: the card | `Memory.askNow` -> `editFirst` or `attempt` -> `offload` -> `Answer.HandOffCard`; `ChatScreen.kt` `HandOffCard`; the button calls `JarvisViewModel.openGemini` -> `Memory.openGemini` | The tray bundle, or (nothing waiting) the card's own prompt | Clipboard, open, helper if on |
| A6 | A reply typed into a notification that needs Gemini | `Memory.replyFromNotification` -> `Answer.HandOffCard` -> `AndroidProactive.offerHandOff` -> notification "Copy for Gemini" -> `GeminiCopyActivity` -> `Memory.openGemini` | As A5 | Notification, then as A5 |
| A7 | The "Gemini" button next to Send (chat) and in Today's message bar | `MessageBar` (`UiKit.kt`) -> `JarvisViewModel.askGeminiNow` -> `Memory.askGeminiNowAsync` (adds the words to the tray, then `copyWaiting(true)`) | The tray bundle | As A5 |
| A8 | "Send what is waiting to Gemini (N)" in the three dots, and the card `Memory.remindTray` puts back each time the app opens | `JarvisViewModel.openGeminiNow` -> `copyWaiting(true)`; `remindTray` from `onAppOpened` | The tray bundle | As A5 |
| A9 | Today's taps (done, skipped, later, remind, cancel) and answered check-ins | `PhoneEdits` -> `PhoneChangeLog`; `Memory.sendPhoneChanges` about 2 minutes later (`PhoneSync.STATEMENT`, `:PhoneChange` nodes); `talkEnded` records `RAISED` | The log entries, as graph nodes. **No request to Gemini is made** | None: Gemini applies them only when someone asks (A10) |
| A10 | "Check what the phone did" (Today, three dots) | `Memory.checkWhatThePhoneDid`: sends the log, adds "check what the phone did: N changes from the phone waiting" to the tray, `copyWaiting(true)` | Tray bundle; the log is in the graph and the prompt carries only the count | As A5 |
| A11 | "Clean my phone copy" | `Memory.cleanPhoneCopy` | Withdraws sent entries by adding `WITHDRAW` entries that Gemini will settle as rejected the next time it is asked (A10) | None |
| A12 | "Sort in Gemini" (Today's Unsorted, Journal) | `Memory.sortInGemini`, `sortJournalInGemini` -> tray -> `copyWaiting(true)` | `SORT_REQUEST` and `JOURNAL_SORT_REQUEST`, fixed sentences in `Memory.kt` | As A5 |
| A13 | The Basics refresh: Today's "Refresh from Gemini", the three dots, and the morning wake | `Memory.refreshBasicsFromGemini` (interactive); `askGeminiForBasics` from the first wake of the day (`copyWaiting(false)`, so a notification, and it **sends the whole tray with it**) | `Basics.REQUEST` ("Refresh my basics.") | As A5 (button) or as A4 (wake) |
| A14 | A wake that finds something too big: the wake model's `offload` tool; and the follow-up wake after a hand-off | `result.offloaded` in `Memory` puts it in the tray silently; `scheduleFollowUp` plans a `FOLLOW_UP` wake 30 minutes after a hand-off | The request in the wake model's words | The tray waits until A5, A7 or A8 (or a notification from A13) sends it. The follow-up wake only looks at the plan |
| A15 | Gemini helper on Gemini web (Chrome, the Gemini page only) | `GeminiHandOff.armWeb` -> `GeminiAccountWatcher.start(web = true)`; steps from `GeminiDrive.planWeb` (wait for the page, read the account, fill, send, wait for and read the answer) | The same prompt as the hand-off that opened Gemini (the helper pastes the clipboard, else sets the text) | Accessibility service, a 60-second run (3 minutes while it waits for an answer) |
| A16 | Gemini helper in the Gemini app | `GeminiHandOff.armGemini` -> `start`; steps from `GeminiDrive.plan` (new chat, account check, switch to Task, fill, send, read the answer, or Gemini Live and speak) | The same prompt | Accessibility service |
| A17 | The mic button and "Gemini Live" (three dots) | `JarvisViewModel.micInGemini`, `talkInGemini` -> `GeminiHandOff.micInGemini`, `talkInGemini` | None (they open Gemini and tap a control; "Speak for me" says the request aloud through text to speech, 13/6.3) | Accessibility service |
| A18 | Keep in Jarvis (the other direction: a Gemini answer shared back) | `ShareReceiverActivity` -> `Memory.keepShared` | Up to 6,000 characters as a Capture plus a `NOTE` log entry | The Android share sheet; then A3 |
| A19 | The setup test | `Memory.startGeminiTest` (`SetupScreen.kt`) | `HandOff.prompt` with a random token, **not through the tray** | Clipboard, open, helper if on |
| A20 | Setup and repair copy blocks: connector address, skill text, the convert message, "Copy a message for Gemini" in `ConvertScreen.kt`, the Gemini links | `CopyBlock`, `copyText`, `GeminiLink` | Fixed text (the convert message has no `@jarvis` tag and no context line) | Clipboard and a manual paste, or a browser link built by `GeminiLinks` |
| A21 | The Gemini bridge: Gemini writing back to the phone (`tell_jarvis`) | `GeminiBridge.kt`, `Relay.kt` (`receive(fromBridge = true)`), the GEMINI chat thread | A relayed message "From the Gemini app" | Still compiled and still handled, but no screen pairs it (inconsistency 8) |

Hyper mode, the Wake button and the lock screen are not paths of their own: they start voice talks, so their hand-offs are A1, A2 and A4, all non-interactive (a notification; a tap needs the phone unlocked, and the helper does not run).

### Table 2: account, feedback, failure, effort, coverage

| # | Account | Feedback | On failure | Steps | Tests | Handover |
|---|---|---|---|---|---|---|
| A1 | Web: the email in the address (the notification opens it). App: whatever is signed in, never checked (no helper) | A `PendingHandOff` and `Memory.checkHandOffs` on the next app open; the 30-minute `FOLLOW_UP` wake. The talk's own Capture is found by Gemini | `handOffTalk` ignores the host's answer, so "Notifications are off" is shown nowhere. The Capture is safe; **`forGemini` is only on the in-memory `Talk`**: lost if `captureTalk` returns false (memory off or not ready) or the app dies first | Tap the notification (unlock first), paste, send: 3 or more | `TalkHandOffTest` | 16/6.3, 10/4 |
| A2 | As A1 for the open; when the helper is on, it checks the account | Pending plus `checkHandOffs`. The `changes_ready` list is cleared when the prompt is copied, not when the talks are filed | The list is cleared even if Gemini would not open. Gemini still finds waiting Captures itself (`CAPTURES COUNT`) | Tap (opens Jarvis, then Gemini), paste, send: 3, or 1 with the helper in "send" mode | `ChangesReadyTest` | 16/6.2 |
| A3 | As A2 | None specific: a Capture entry settles from its Capture's status (21/5.2), but a voice talk's Capture is not tracked | As A2 | As A2 | `ChangesReadyTest`, `PhoneCopyFlowTest` | 16/6.2, 21/3.6 |
| A4 | As A1 | Pending plus `checkHandOffs` | Items are removed from the tray when copied, whatever the host answered. One clipboard: the next hand-off overwrites this prompt | As A1 | `OffloadTest` | 10/4, 16/6.3 |
| A5 | Web: email in the address; the helper cannot read the page's account (unknown, accepted). App: no way to choose; the panel is unreadable on the Pixel, so the helper types but does not send (14/10.2) | Pending; with the helper's "Bring Gemini's answer back" on, the answer is shown in the chat (not saved) | **The card ignores the returned line**: "Gemini would not open" is never shown, and the card then says "start a Task chat, paste and send". Tray already emptied | Tap, paste, send: 3. Helper "type": 2. Helper "send": 1 | `OffloadTest` | 10/3, 11/3, 13 |
| A6 | As A5 | As A5 | `GeminiCopyActivity` shows nothing and drops the result | Tap the notification, then as A5 | `WakeTest` (records the offer only) | 04 (named it wrongly: fixed) |
| A7 | As A5 | As A5 | The chat button drops the success or failure line (`askGeminiNow` shows only an exception). **Today's bar says "Copied for Gemini. It waits in the tray on the chat screen"**: wrong, it copies and opens at once | As A5 | `OffloadTest` | 14/9, 11 |
| A8 | As A5 | As A5 | `openGeminiNow` result is discarded in the menu | As A5 | `OffloadTest` | 10/3 |
| A9 | Not a Gemini hand-off: writes go to Neo4j through the connector login | Entries settle from Gemini's `PhoneSync` version (21/5.2): the best feedback of any path | Entries stay `UNSENT` or queued in `phone_changes.json`: nothing is lost | 0 (Gemini does not know until A10) | `PhoneCopyFlowTest`, `PhoneSyncTest` | 21 |
| A10 | As A5 | Settle (as A9), plus pending | `sendPhoneChanges` errors are only logged; the entries stay. An old count in an item already waiting is not refreshed | Tap, then as A5 | `PhoneCopyFlowTest`, `CleanCopyTest` | 21/4.5 |
| A11 | None | Gemini settles the `WITHDRAW` entries only if asked (A10) | n/a | 1 confirm | `CleanCopyTest` | 21/6.1 |
| A12 | As A5 | Counts on Today after the next read; pending | As A5. The sentence marks `said` Events sorted; the phone writes none behind the wall, so it should read as "file my talks" | As A5 | `OffloadTest`, `JournalTest` | 09, 02 |
| A13 | As A5 (wake: as A4) | The best of the pull paths: the Basics record's `as_of` moves (`Basics.state`, `ws.basicsAtMs`) | As A4 for the wake (the notification may never be tapped, and the tray then carries other items too) | As A5 or A4 | `WakeTest`, `BriefsTest` | 14/3 |
| A14 | n/a | None until sent | The tray holds 40, then drops the oldest silently | 0 until someone taps | `WakeTest` | 14/6.2 |
| A15 | The address asks Google for the email's account; the page does not show it, so the check says "unknown" and goes on (13/3.1). Chrome must be the default browser | The answer is read and shown in the chat (`Memory.geminiAnswered`: "not saved"). **It does not clear the pending hand-off**, so a later "nothing new in memory, did you paste and send?" can still appear | The helper's summary is a caption and a notification (id 8). A failed fill or page step says so and never sends | 1 (send mode), 2 (type mode) | `GeminiDriveTest`, `GeminiWebGuardTest`, `GeminiAccountCheckTest`. The accessibility code has no unit test | 13, 14/10 |
| A16 | Not choosable. The helper reads the panel's email, which never reaches it on the Pixel; "switch account" never triggers. Unreadable: type only | As A15 | As A15; a wrong account that was read stops and brings Jarvis forward | 2 to 3 (type, then send yourself) | `GeminiDriveTest` | 11/3, 13/6, 14/10.2 |
| A17 | As A16 | The helper's summary only | "I could not tap the microphone: tap it yourself". The buttons drop the line returned | 1 | `GeminiDriveTest` | 13/6.3, 14/9.1 |
| A18 | Not a Gemini account issue | The Capture's status settles the log entry | "Nothing was kept" toast when memory is off | 2 (share, choose Jarvis) | `PhoneCopyFlowTest` | 11/3.6, 21/3.6 |
| A19 | As A5 | `checkGeminiTest` finds an Event holding the token, for an hour | A hand-off that opens but is never sent just leaves "Send the test again" | As A5 | `SetupTest` | 11, 18 |
| A20 | The links carry `authuser=<email>`; copy blocks have no account | None | None | Many | `GeminiLinksTest`, `AppLinksGuardTest` | 10/2, 11/4 |
| A21 | Not a Google account | The GEMINI thread | n/a | n/a | `BridgeTest` | 01 (said it was removed: fixed), 08 (leftover), 22/3.4 |

## Cross-cutting findings

### Account choice
- **Web:** the person's email (`MemorySettings.webEmail()`, the default of the Google users list) becomes `?authuser=<email>` in `GeminiLinks.chat`. Tested 2026-11-29: Gemini redirects to `/u/N/app` for that account (10/2). It is the only route where the account is chosen by Jarvis, and it needs no reading of the screen. The helper's account check cannot confirm it (no account node on the page), so on the web the check is "unknown, go on".
- **App:** no intent extra works, so the account is whatever is signed in. The helper reads the panel and could switch, but on the Pixel the panel's window never reaches the service (13/6.1, 6.2), so the check is always "unreadable" and the app route types without sending (14/10.2).
- **Not interactive:** nothing checks anything. Opening by notification does not arm the helper (A1, A4, A13 from a wake).
- **What a wrong account does:** Gemini without the connector or the skill answers as a plain chat. Nothing is written, and the phone learns only 20 minutes later and only when the app is next opened (`checkHandOffs`: "Did you paste and send?").
- The doc comment of `GeminiLinks` still says it is "not verified" that gemini.google.com honours `authuser=<email>`; 10/2 verified it on the phone. (A code comment, not changed here.)

### Notifications and the clipboard
- Ids and request codes used for Gemini: the hand-off offer is id 7 and request code 3; "N changes ready" is id 8 and request code 4 (channel `changes_ready`); **the helper's summary (`GeminiAccountWatcher.say`) is also id 8 and request code 4** (channel `gemini-account`). Android identifies a notification by its id, not its channel, so the helper's summary replaces the "File with Gemini" notification, and `clearChangesReady()` cancels whichever is showing. The two `PendingIntent`s open the same activity and differ only by an extra (`EXTRA_CHANGES_READY`); by Android's matching rules (extras are ignored, `FLAG_UPDATE_CURRENT` replaces them) the later one rewrites the earlier one's extras, so a tap on "File with Gemini" can open Jarvis without handing off. Read from the code; not reproduced on a phone.
- Prompts go on the clipboard with the sensitive flag (23/5.1). The clipboard is the carrier for the manual paste and, on the web, the helper pastes from it first.

### Hyper mode
Hyper only keeps the name listener running (10/5, 11/1). Its talks end in A1 or A2: notification only, no helper. With the phone locked, the tap needs an unlock, and the paste and send are the person's.

### Check-ins
Planned steps and reminders are the phone's own wakes (`Wake.kt`); they are not requests to Gemini. An answered check-in becomes a `RAISED` or `ACK_STEP` entry in the change log (21/3.5), sent as in A9 and applied only when Gemini is asked (A10). The 30-minute `FOLLOW_UP` wake after a hand-off is a spoken look at the plan; behind the wall the plan is the phone's copy, which changes only when Gemini has settled entries.

## Inconsistencies, worst first

1. **The tray is emptied before anything is known, and the failure lines are dropped.** `Memory.copyWaiting` removes the items and records a pending hand-off after `host.handOff` returns, whatever the line says (`APP_MISSING`, "Gemini would not open", "Notifications are off"). The callers that have a screen mostly discard the line (A5 card, A7 chat button, A8 menu, A17), and the ones without a screen ignore it (A1 `handOffTalk`, A4, A13 from a wake). So a request can be lost with no sign. The words usually survive somewhere else (the typed chat's Capture, the talk's Capture), but the request ("answer this", "refresh the basics") does not. With one clipboard and one notification id, a second non-interactive hand-off also overwrites the first prompt, which the tray no longer holds.
2. **Notification id 8 and request code 4 are shared** by "N changes ready" and the helper's summary (above). A helper run after a hand-off can remove or break the very notification that is the only prompt to file the talks.
3. **The same Gemini work is asked in different words and by different routes.** Filing the inbox: "file my talks" (A2, the tap leads through Jarvis and the helper runs) versus `SORT_REQUEST` (A12, a pre-wall sentence about `said` Events, with no matching skill part) versus a talk's own question (A1, a direct notification, and the helper never runs). The phone's log is applied through "check what the phone did" (A10), but a "changes ready" notification counts phone changes in its title without asking for them. The request strings in `Memory.kt` and `Basics.kt` have no test tying them to the skill; only the "file my talks" prefix is asserted (`ChangesReadyTest`).
4. **Whether the helper and the account check run depends on which button started it, not on what is being asked.** Interactive paths arm it; every notification path does not (A1, A4, A13 from a wake), although the person taps the notification and is just as present.
5. **Feedback is thin and sometimes false.** `checkHandOffs` runs only on app open, looks from the oldest of the last 5 pending hand-offs, takes any Event Gemini wrote since as the answer to all of them, clears all at once, and after 20 minutes says "Nothing new in memory... Did you paste and send?" A Q&A answered in Gemini's chat writes nothing, and a helper that read the answer (A15, A16) does not clear the pending list, so both give a false alarm. Voice-talk Captures are not tracked by status (only log entries of kind journal, note and typed chat are). The good signals (the Basics `as_of`, the `PhoneSync` version, a Capture's status) are not used by the pending check.
6. **Words that do not match the code.** Today's bar says the request "waits in the tray" after copying and opening it (A7). The `INSTRUCTION` line says "start a Task chat (not Chat)" for the web too, but a Task switch was only seen in the app (11/3.3). The notification text says "Start a Task chat, paste and send" even when nothing needs pasting. Behind the wall `capture` returns null, yet `Memory.note` and `keepAsNote` still tell the person "queued for Gemini ... when the connection is back" and mark the tray item "kept on the phone as said", which the context line then passes to Gemini as "already saved on the phone" (the skill says not to write that again); the words survive only through the typed chat's Capture. A journal entry's notification says "A talk is ready to file".
7. **Queues with silent caps, and one that is not durable.** Tray 40, pending 5, `changes_ready` 20 are all `takeLast`. `Talk.forGemini` is not written into the Capture, so a question the voice said would go to Gemini at the end of the talk is lost if the app dies, or if `captureTalk` returns false.
8. **Dead or stale code and docs.** `GeminiTarget.WEB` and `APP` are never passed; `Memory.phoneChangesPrompt` is a fourth, unused prompt builder; `talk=<id>` in the context line is always absent behind the wall (`recordTalks` returns before it sets `lastTalkId`), while the README and 14/8.3 described it as the way Gemini learns the conversation (fixed); `GeminiBridge.kt`, `Jarvis.bridge` and the GEMINI thread remain though 01 said they were removed (fixed).
9. **No test covers the Android half.** Every test uses `FakeHost`, which always answers success. `GeminiHandOff` (open, offer, arm, notification) and `GeminiAccountWatcher` have no unit test, so none of 1, 2 or 4 can be caught by the suite.

## Payload builders today (to be one)

`HandOff.prompt` (one item), `HandOff.bundle` (several, with a different context line), `TalkHandOff.prompt` (calls `HandOff.prompt`), `ChangesReady.prompt` (calls `HandOff.prompt`), `Memory.phoneChangesPrompt` (calls it, unused), `Memory.startGeminiTest` (calls it, outside the tray), and the convert and setup copy blocks (raw text). The skill reads the context line (`SkillParts`, THE USER AND THE CLOCK) and the request phrases (`ask.*`).

## Corrections made to other pages by this audit

README (the "Gemini does not know what we were talking about" row), 01 (the bridge), 02 section 8 (the "no way to open Gemini with text" sentence and the wall), 04 (`GeminiCopyActivity`), 10 (3.1, 3.2 and 4.1), 14 (8.3). The code was not touched.

## The proposed design

Everything below is a future draft. Names are proposals, not files.

## Step 1: fixes that stand without the new layer

### 1.1F One notification id and request code per notification
> FUTURE DRAFT

Give the helper's summary its own id and request code, and add a guard test that every `notify(` id and every `PendingIntent` request code in `app/` is unique. This fixes inconsistency 2 alone and can be done first, on its own.

### 1.2F A hand-off is sent only when the host says it was
> FUTURE DRAFT

`HandOffHost.handOff` and `openGemini` return a structured result instead of a sentence: opened, copied only, notified, or failed with a reason. `copyWaiting`, `handOffTalk` and `handOffReady` keep the items (and the "N changes ready" list) when the result is a failure, record a pending hand-off only for an opened or notified one, and every caller shows the result's line. A fake host that can fail makes this testable.

### 1.3F Words that match what happens
> FUTURE DRAFT

Fix the strings listed in inconsistency 6 (Today's note, the Task-chat line for the web, the notification text, the journal wording, and the "kept on the phone as said" claim behind the wall).

## Step 2: one request, one outbox, one payload builder

### 2.1F `HandOffRequest`
> FUTURE DRAFT

One type for everything that asks Gemini to act: `id`, `kind` (`ASK`, `FILE_TALKS`, `APPLY_PHONE`, `BASICS`, `SORT`, `SETUP_TEST`), the person's words, `source`, `why`, what the phone already saved (`captureId`, and the ids of the change-log entries it refers to), `talkId` for a talk's question, `createdAt`, `state`, `attempts`, the route last tried and its result. It carries references, never copies of what already lives in a Capture or a `PhoneChange`: those stay in their own outboxes (graph writes), and the request only points at them, because Gemini already finds both itself (`CAPTURES COUNT`, `phoneChangesCount`).

### 2.2F One outbox
> FUTURE DRAFT

One watchable file, in the style of `phone_changes.json`, replaces `tray`, `pending`, `changes_ready` and `Talk.forGemini`. A talk's question becomes a request the moment the voice keeps it (so it survives a dead app), marked "waits for the talk's Capture"; it is released when `captureTalk` has written or queued the Capture. Caps become a visible limit with a warning instead of a silent drop. A one-time migration turns the old tray and list into requests.

### 2.3F One payload builder
> FUTURE DRAFT

`HandOffPayload.build(requests, now)` replaces `HandOff.prompt`, `HandOff.bundle`, `TalkHandOff.prompt`, `ChangesReady.prompt`, `phoneChangesPrompt` and the setup test's sentence. One item is one request line; several are the numbered list that exists today. The request phrases become constants in one object, and one test (in the style of `CaptureFilingTest`) asserts that the skill's `ask.*` parts name every one of them, which closes inconsistency 3. The `saved` line is built only from what the phone really wrote (nothing "already saved" behind the wall unless a Capture id exists). No skill change is needed if the existing phrases are kept; merging them into one "check in" phrase would need a new skill version, which the owner would have to paste.

## Step 3: one place chooses the route

### 3.1F The environment and the fallback order
> FUTURE DRAFT

`HandOffRoute.choose(request, env)`, a pure function. `env` is what is known now: the person is present (the app in front, or arriving through a notification tap), the screen is unlocked, the helper service is on, Chrome is the default browser, the Gemini app is installed, notifications are allowed, whether an email is set, and the owner's preferences. One fallback order, tried in turn, with the reason for each failure kept on the request:

1. **Web helper** (Chrome, the person's email in the address, type or send per setting, read the answer back).
2. **App helper** (only if the owner prefers the app or Chrome is not the default browser).
3. **Open and paste** (clipboard, open the web link as the email; the person pastes and sends).
4. **Notify** (not present or locked: a notification whose tap goes to step 3 or 1; see 3.3F).
5. **Copy only** (nothing could open): the request stays queued and the UI says so.

### 3.2F The default is the web
> FUTURE DRAFT

Recommended default route: Gemini on the web in Chrome, as the person's email, with "open and paste" until the owner turns the helper on, then "type" (and "send" only when chosen). Why, from what the earlier pages found: `authuser=<email>` is the one way to choose the account, and it works (10/2); the web page can be typed into, sent and read back end to end (13/7.2); the app cannot be pointed at an account, its account panel is unreadable on the Pixel, and so its helper types but does not send (14/10.2). The app stays a choice for the owner who wants it, and for the things only it does (Gemini Live, the microphone, "speak for me"), which are actions on a route rather than requests and go through the same environment check and the same account rule. Open question for the owner, not decided here: whether the web needs its account check made strict (14/10.1 is still not done).

### 3.3F A notification only reminds; its tap runs the outbox
> FUTURE DRAFT

Every notification (the offer, "N changes ready", a wake's hand-off) becomes "something is waiting for Gemini" and carries no prompt. Its tap always opens Jarvis through one activity that runs the route with the person present, as "N changes ready" already does. That makes the helper available after a talk, removes the second clipboard owner, and means a hand-off is never lost by a later one: the requests wait in the outbox, not on the clipboard.

### 3.4F Account handling in one place
> FUTURE DRAFT

The route chooser owns the account rule: the email goes into every link; before typing or sending on a route that can read the account, the check runs; a wrong account that was read stops and brings Jarvis forward; an unreadable account follows the owner's setting for that route. A request on a route that cannot check anything (open and paste) says so in its status line ("opened as you@gmail.com; I cannot check it"). The Gemini target switch and the helper settings (`handOffInBrowser`, `geminiFillMode`, `geminiReadReply`, `geminiSendUnreadable`, `geminiSwitchAccount`, `geminiSpeakForMe`) become the inputs of this chooser; the Settings pages are another plan's ([24](24-settings-redesign.md)).

## Step 4: one status, evidence, and retry

### 4.1F Four states the screen can show
> FUTURE DRAFT

- **Queued**: in the outbox, not delivered (with the reason: waiting for you, no route yet, waiting for the talk to be captured).
- **Sent**: delivered to Gemini's composer (typed, sent, or opened with the text on the clipboard, which counts as sent only when the host said it opened).
- **Answered**: evidence of effect (4.2F).
- **Failed**: a route failed and none is left, or no evidence came by the deadline; the reason is shown.

One place shows them (the Gemini bar and the Chats activity thread read the same list), each with Send now, Try again and Drop.

### 4.2F Evidence replaces `checkHandOffs`
> FUTURE DRAFT

Evidence is matched per request, not for all at once: the helper read an answer (web or app); a Capture's status moved (extend the tracked Captures to voice talks); a `PhoneChange` entry settled; the Basics `as_of` is newer than the request; an Event by Gemini appeared since the request (only for `ASK`, as a weak signal). A Q&A that wrote nothing and was read back by the helper is Answered. With no evidence by the deadline, a request is Failed (unconfirmed) with a plain question, and a request of an idempotent kind (`FILE_TALKS`, `APPLY_PHONE`, `BASICS`) may be re-sent by the person in one tap; an `ASK` is never re-sent on its own.

### 4.3F Retry without losing work
> FUTURE DRAFT

A request leaves the outbox only on Answered, on the person's Drop, or after a long expiry that says so. A failed route moves to the next route in 3.1F with `attempts` counted. Because Captures and `PhoneChange` entries are durable on their own, a lost request never loses what the person said; it only delays the ask.

## Step 5: moving to it

### 5.1F Migration order
> FUTURE DRAFT

1. 1.1F, then 1.2F and 1.3F (small, independent, remove the worst inconsistencies at once; no new storage).
2. 2.1F to 2.3F behind the current API: `copyWaiting`, `openGemini`, `handOffReady` and `handOffTalk` keep their signatures but read and write the outbox and call the one builder. The current tests stay green; the builders' outputs are asserted equal before the old ones are deleted.
3. 3.1F, 3.2F and 3.4F: move the DEFAULT and target logic and `armGemini`/`armWeb` into the route chooser; the paths A5 to A8, A10, A12, A13 and A19 (all already go through the tray and `copyWaiting`) move first.
4. 3.3F: the notification paths A1, A4 and A13 from a wake, then A2 and A3 (already trampolined).
5. The talk's question (A1) last of the senders: it is the one with a lifecycle (a talk in progress), so 2.2F's "waits for the talk's Capture" state lands here.
6. 4.1F to 4.3F: status UI and evidence; delete `checkHandOffs`, `PendingHandOff`, `phoneChangesPrompt`, the old callers of `HandOff.prompt`, and the three old settings keys.
7. Last: fold the helper's mic, Live and speak actions in as route actions; decide the app route's future; remove `GeminiTarget.WEB` and `APP` or start using them.

### 5.2F Risks
> FUTURE DRAFT

- **The skill contract.** Request phrases are the interface; changing any word without a skill version silently disables an `ask.*` part. Keep the phrases, and add the test of 2.3F before moving anything.
- **The helper is fragile.** It rests on Gemini's current labels and view ids and has never been seen on a long answer or a wrong account. Open and paste must stay a working last route, so a Gemini update degrades the helper, not the hand-off.
- **Background limits.** A notification tap is allowed to start an activity; a helper cannot bring Jarvis forward from the background reliably (14/10.2 says the same). Keep the tap as the trigger.
- **Migration of live data.** The tray, the pending list and `changes_ready` hold real unsent work; the migration must run once, keep the old keys until the new outbox has the items, and be tested with a full tray (40) and a full list (20).
- **Wall and phone-copy rules.** The outbox holds words on the phone only; it must not write to the graph (16/3.3, 21/4.2), and it must never carry text the Capture withholds as secret-shaped.
- **Behaviour changes for the owner.** After a talk the helper would start running (3.3F); that is a visible change and should be a setting at first. A strict web account check (14/10.1) could stop requests that work today.
- **Idempotency.** Re-sending `ASK` can make Gemini answer twice; hence 4.2F's rule. `FILE_TALKS` and `APPLY_PHONE` are safe to repeat (the skill skips what is filed and settles by id).

### 5.3F Tests this needs
> FUTURE DRAFT

A fake host that can fail each way (cannot open, notifications off, helper off, wrong account); a test that a failed hand-off keeps its requests; the uniqueness guard of 1.1F; the skill-phrase test of 2.3F; a migration test; evidence tests per kind; and a source guard that no file outside the route chooser calls the host directly, so a new path cannot invent its own mechanism again.

### 5.4F Not decided here
> FUTURE DRAFT

Whether the notification after a talk should open Jarvis first (3.3F) even when the owner is in Hyper mode with the phone locked; whether the Gemini app route should be kept at all once the web route reads answers back; how long an unconfirmed request waits before it is called failed (20 minutes is today's number, from `checkHandOffs`); and whether a single "check in with Gemini" phrase (one skill version) is worth the paste.
