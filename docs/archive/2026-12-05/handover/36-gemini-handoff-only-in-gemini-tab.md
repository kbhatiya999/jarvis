# 36. One place to hand work to Gemini: the Gemini tab

> Changed ([38](38-hand-over-everything-and-queue.md) 2.2): Hand over (`Memory.handOffBacklog`, now `suspend`) takes everything that needs sorting in one go (talks, the phone's changes written first, unsorted, journal, due Basics, the tray); Queue is optional and idempotent (38/4.1).

> Added (40/3.1): the queue strip (`QueueStrip.kt`, `QueueView.kt` in `shared`) lists what waits for Gemini on every other top-level screen, just above the bottom bar, with Drop and Undo and one "Open the Gemini tab" button. It never hands over: the Gemini tab stays the one place that does (`QueueStripGuardTest.kt`).

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `36/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.**

Owner's request (2026-12-03): "remove all gemini opening handover from each and every screen and have a single one in this gemini tab, leave no trace of it from any other screen."

Rule from now on: **only `app/GeminiTabScreen.kt` opens Gemini or hands work to it.** Other screens may queue a request (it waits in the tray) and the bottom bar's Gemini icon shows a dot while something waits; nothing else about Gemini is a button, card, link or hint there. Not seen on a phone. Not committed, not installed.

## Step 1: the inventory, the tab and the queue-only requests

### 1.1 Every entry point found, and where it went
Built. Searched `app/` for Gemini, handOff, copyWaiting, openGemini, sendOnWeb, gemini.google, waiting and tray. Removed (screen: what):

| Screen or path | Was | Now |
|---|---|---|
| Chat top bar | mic icon (dictate in Gemini), app/web switch with a count | gone (Dictate is on the tab; app or web is the Settings switch "Open Gemini in the browser") |
| Chat three dots | Gemini Live, Send what is waiting (N), See what is waiting (N), Refresh basics from Gemini, Check what the phone did | gone (Gemini Live, queue refresh and the one hand-over are on the tab) |
| Chat | Waiting for Gemini list with Drop, "Sent to Gemini" line, the hand-off card (prompt, "Copy and open Gemini", steps), the memory chip "via Gemini app" | list and card gone (the tab lists and drops; an old hand-off message is one muted line "Queued for the next hand-off."); chip says "connected elsewhere" |
| Message bar (Chat and Today) | the Gemini button beside Send | gone (`MessageBar` has Send or Talk only; `JarvisViewModel.askGeminiNow`, `openGeminiNow`, `openGemini`, `talkInGemini`, `micInGemini`, `refreshBasics` deleted) |
| Today | Waiting for Gemini card with Hand to Gemini and the helper's notes, Sort in Gemini (Unsorted, Journal rows), Refresh from Gemini and the Basics line, the skill-version line, the loop-health lines, "Check what the phone did", review Start copying for Gemini, the "Copied for Gemini... tray on the chat screen" notes | all gone; the rows only count; Start queues ("The review is queued."); wording of the phone-changes states no longer names Gemini; the Basics line, loop health and skill version are on the tab |
| Structure | "Waiting for Gemini" section with Hand to Gemini; Send to Gemini on the action sheet | section is "Queued" (no button); the sheet's button is **Queue** (the sheet and its Queue button were removed by 40/1.1; "Queued" stays as plain information) |
| Plan ahead and suggestion cards | Send to Gemini | **Queue** |
| Journal | the "wait for Gemini to sort" card with Sort in Gemini; hints naming Gemini | a count only |
| Memory page | the Organise with Gemini card | a count of what waits to be filed |
| Memory export | "pick Gemini in Share" hints | neutral wording |
| Settings, Right now | Check what the phone did (opened Gemini) | only Clean my phone copy (it shows how many changes are not applied) |
| Settings, Memory & Gemini page | a link to a new Gemini chat | removed; the switches and rows stay (1.1 decision below) |
| Setup wizard, Gemini connector and skill pages, Convert flow, Gemini steps | links to Gemini's Connectors, Skills and chat pages; "Test in Gemini"; "Run test"; "Copy a message for Gemini" | one small button "Open the Gemini tab" (`ToGeminiTab`) per step; the test is sent from the tab; the copy button is "Copy the message" |
| Notifications | "Open Gemini" (hand-off offer), "N changes ready" with "File with Gemini", the wake's "Copy for Gemini" (`GeminiCopyActivity`) | see 3.1 |

**What stayed outside the tab, and why.** Settings keeps what is a setting, not an action: the Memory & Gemini page (hand-off switches, the experimental typing switches, connector and skill rows that open their copy pages, the account row), Accounts and Google users (which email Gemini opens as), the "Jarvis Gemini helper" accessibility row (it opens Android's own settings), the connector and skill copy pages (CopyBlocks to paste; no link opens from them), and the setup wizard's text. The Gemini API key screens and Models (a provider, and AI Studio links for keys) are not a hand-off. The People tab's "Gemini app" thread (the answers read back) is a record, not an entry point. Today's and Structure's wording that names Gemini only as an actor of the data (the memory health line of Structure) and the Self-check and Home-routine texts (waking Jarvis from a routine) stay. Not touched: `ios/`, prompts, the skill.

### 1.2 The Gemini tab is the one hand-off point
Built. `app/GeminiTabScreen.kt` (kit pieces only, buttons sized to their label, no `fillMaxWidth`; the update steps are the kit's `Playbook`). Top to bottom: **Waiting** (`Memory.backlog()` as one line, the helper's notes, each tray request with Drop, **Hand over** (`Memory.handOffBacklog`, "Open Gemini" when nothing waits), compact text buttons "Queue: file N unsorted", "Queue: sort the journal", "Queue: refresh the basics", "Gemini Live", "Dictate", the Basics line, loop-health problems); **Skill** (34/1.3 status and update steps); **Reconnect** (34/1.4, with "Read memory again"); **Set up** (links to Gemini's Connectors, Skills and a new chat, "Send a test" and "Check the test", the Gemini account row). `geminiTabBadge(vm)` puts the dot on the bar's Gemini tab when a skill update waits **or** `Memory.backlog().any`; the tab's accessibility label says "something is waiting". The kit's `GeminiLink` is used only here.

### 1.3 Requests from other screens only queue
Built. `Memory.sortInGemini`, `sortJournalInGemini`, `refreshBasicsFromGemini` and `askGeminiNowAsync` take `open: Boolean = true`; the tab passes `false` (they only add to the tray and return "Queued."). `startReview` passes `open = false` (a review Start queues). Reorganise, what-if and suggestion requests already went through the inbox (`askGeminiToReorganise`, `sendWhatIf`) and never opened Gemini; their button is now **Queue** and their notes no longer name Gemini ("Queued... goes out with the next hand-off"). The default `open = true` keeps the old behaviour for the tests and for the tab.

## Step 2: the screens

### 2.1 Chat
Built. `ChatScreen.kt` has no Gemini icon, menu item, waiting list or hand-off card; the menu is Delete this chat, Hide setup reminder, Settings. `UiKit.kt`: `GeminiMicIconButton`, `GeminiTargetIconButton` and the message bar's `onGemini` and button are deleted. `Memory.remindTray` (it put the tray back in the chat each time the app opened) does nothing. Typed text can no longer be sent to Gemini at once from the message bar (the owner's one-place rule; the tab has no text box). Tests: `AccountsGuardTest.theTopBarHasNoGeminiIconsAndTheChatMenuHasNoGeminiItems`, `SettingsLayoutGuardTest`.

### 2.2 Today and the Structure tab
Built. See the table in 1.1. Today keeps what is tied to time and its counts; the skill-version and loop-health lines (30/7.1, 33/6.1) and the Basics line (14/3.3) moved to the tab. Structure's "Queued" section lists items that wait to be applied. Tests: `StructureScreenGuardTest`, `PlanAheadGuardTest`.

### 2.3 Journal, Memory, Settings, Setup, Convert and the other pages
Built. See the table in 1.1 and the list of what stayed. `ToGeminiTab` (`GeminiSteps.kt`) is the only pointer a setup or convert step carries (`vm.open("gemini")`; nothing opens from it).

## Step 3: notifications and the voice and agent paths

### 3.1 Everything that used to open Gemini now opens the tab
Built. New `HandOffHost.offerTab(waiting)` (default "cannot open"; `GeminiHandOff` posts a notification "N waiting for Gemini", action "Open the Gemini tab", whose tap is `MainActivity` with `EXTRA_OPEN = "gemini"`; `MainActivity` routes it to `vm.go("gemini")`). Routes changed: (1) `Memory.copyWaiting(interactive = false)` (a spoken `hand_to_gemini`, `handToGeminiNow`, the router's voice offload, `Whisper` results) now returns `host.offerTab(...)` after `handOffStarted()`: the request stays in the tray, nothing is copied or opened, no follow-up is planned until the tab hands it over; (2) the end of a talk with a question for Gemini (`handOffTalk`) adds the talk to the tray (`TalkHandOff.parts`: request, why, what the phone already has, the Capture id) and offers the tab, with a route note "from your talk · waiting to be handed over" instead of copying with an Open Gemini notification and a chat card; (3) "N changes ready" and the daily Waiting notification (`GeminiHandOff.changesReady`) open the tab; `MainActivity.EXTRA_CHANGES_READY` and its auto hand-off on resume are deleted; (4) the wake's reply that needs Gemini (`AndroidProactive.offerHandOff`) is "Jarvis: this needs a deeper look", tap and action "Open the Gemini tab"; `GeminiCopyActivity` and its manifest entry are deleted. `Whisper`'s two voice results say the request is queued and the Gemini tab hands it over (spoken text, not a prompt or skill text: no golden moved, `docs/v3/gemini-skill.md` untouched, skill stays 13). The helper's own notices (`GeminiAccountWatcher`) and the "Open Gemini" notification of the old interactive path are inside the mechanism files, which only the tab reaches.

## Step 4: guard and pages

### 4.1 The guard test and the changed tests
Built. New `HandOffOnlyInGeminiTabGuardTest` (6 tests): no app source but `GeminiTabScreen.kt`, `GeminiHandOff.kt` and `GeminiAccountWatcher.kt` names a hand-off call (`copyWaiting`, `handOffBacklog`, `openGemini`, `sortInGemini`, `checkWhatThePhoneDid`, `startGeminiTest`, `GeminiLink(`, `gemini.google`, ...), or a hand-off label (whole string literals such as "Hand to Gemini", "Send to Gemini", "Copy for Gemini", "Waiting for Gemini", "Gemini Live"); `GeminiLink(` is used only in the tab; the tab has the actions and no `fillMaxWidth`; notifications open the tab and `GeminiCopyActivity` is gone; non-tab requests queue. Changed because the old buttons are gone: `GeminiTabGuardTest` (badge), `AccountsGuardTest` (the Gemini icons test now says they are gone), `SettingsLayoutGuardTest` (menu), `StructureScreenGuardTest`, `PlanAheadGuardTest`, `OffloadTest` (three tests), `MemoryTest.aSpokenHandOffOffersInsteadOfOpening`, `TalkHandOffTest`, `WakeTest.aSpokenHandOffToGeminiIsFollowedUp`, and `FakeHost.offerTab` in `Fakes.kt`.

### 4.2 The other handover pages
Built. A "Moved" note citing 36/x.y at the top of 01, 02, 04, 05, 07, 08, 09, 10, 11, 13, 14, 16, 21, 22, 24, 26, 31, 32, 33 and 34 (12 does not describe a Gemini entry point); the README row. Older lines in those pages that name the removed buttons are history; the note and the code win.
