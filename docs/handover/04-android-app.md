# 4. The Android app (`app/`)

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 1.1 to 2.3): no screen but the Gemini tab opens Gemini or hands work to it. Gone from Chat: the mic and app/web icons, the three-dots items (Gemini Live, Send what is waiting, See what is waiting, Refresh basics, Check what the phone did), the Waiting for Gemini list and the hand-off card; from the message bar: the Gemini button; from Today: the Waiting for Gemini card, Sort in Gemini, Refresh from Gemini and the Basics line; from Structure: Hand to Gemini; from Journal and Memory: the sort and organise buttons; from Settings: Check what the phone did; `GeminiCopyActivity` is deleted. Send to Gemini buttons are now Queue. Lines below that describe them are history; the code and 36 win.

All files are in `app/src/main/java/com/kbhatiya999/jarvis/` (written `app/` below). Assets: `app/src/main/assets/themes/*.json` (shipped skins). Compose throughout; no Material icon library (icons are `ImageVector`s from SVG path strings in `UiKit.kt`).

## 1. Navigation

- `JarvisViewModel.screen` is a **string** (null = the chat). `go(tab)` jumps to a top-level place (null chat, `"today"`, `"settings"`) and clears the back stack; `open(next, from)` pushes; `closeScreen()` pops. `MainActivity` maps the string to a composable.
- `BottomBar` (in `UiKit.kt`) is one row of seven since 34/1.2: **Chat, Today, Structure, Wake, Gemini, Journal, Settings** (labels 11 sp; a dot on Gemini while a newer skill is waiting; the Gemini tab, `GeminiTabScreen`, is the skill status, the update steps and Reconnect Jarvis memory: [34](34-gemini-tab-skill-update-and-reconnect.md) 1.2 to 1.4). It was six since 31/2.4: Chat, Today, Structure, Wake, Journal, Settings. Wake, the round button, is not a tab: it wakes Jarvis up from any screen and goes nowhere (`app/WakeButton.kt`). The others are tabs; `go(tab)` jumps to them. Structure (`ParaScreen`, screen `para`, 31/2.2) is where things live; Today is what is tied to time. See [09](09-journal-today-screens.md) 3.1 and 3.6, and [31](31-routines-para-and-goal-horizons.md) 2.2 and 2.4.
- Today shows the Basics line ("Basics as of ... (Gemini)", with "may be out of date" after 12 hours) and a "Refresh from Gemini" button; the chat's three-dots menu has "Refresh basics from Gemini" (`JarvisViewModel.refreshBasics`, [14](14-conversation-and-context.md) 3.3).
- Today also has the **Briefs** section (14/7.3): one row per kind (today brief, check-in, full brief) with when it last ran, its cooldown and a "Run now" button (`JarvisViewModel.runBrief`, ignores the cooldown), the last run's line, and three rows to set each kind's cooldown (`SettingCatalog` ids `brief-cooldown-today|checkin|brief`, section Jarvis).
- Screen strings and files: `today`/`mind` -> `TodayScreen`; `plan` -> `PlanScreen` (Plan ahead, 31/3.2, opened with `vm.open`, not a tab); `para` -> `ParaScreen` (Structure, 31/2.2; `JarvisViewModel.openPara(anchor)` opens it scrolled to a row, `paraFocus`); `journal` -> `JournalScreen`; `settings` -> `SettingsScreen`; `essentials-edit` ("Change this list") -> `SettingControls.kt`; `jarvis`/`active` -> `SpeakUpScreen` ("When Jarvis speaks up") and `talking` -> `TalkingScreen` ("Talking & voice"), both in `JarvisScreen.kt`; `privacy` -> `PrivacyScreen` and `advanced`/`help` -> `AdvancedScreen` in `SettingsScreen.kt`; `routine` -> `RoutineScreen` ("Wake from a Home routine", 27/4.3, opened from Talking & voice); `appearance` -> `AppearanceScreen`; `models` -> `ModelsScreen` (reached from Advanced); `accounts` -> `AccountsScreen`; `models-allowed`; `memory` -> `MemoryPageScreen` (hub) with `memory-login`, `memory-export`, `memory-convert` (`ConvertScreen`) in `MemoryScreen.kt`; `gemini-app` -> `GeminiAppScreen` ("Memory & Gemini"); `gemini-connector`, `gemini-skill` -> `GeminiSetupScreens.kt` ([18](18-connector-and-skill-sections.md) 2.1); `google-account` -> `GoogleAccountScreen` ("Google users"); `people`, `help`, `contacts`, `languages`, `check` (`CheckScreen`/`SelfCheck`), `logs`, `calls` (the Model calls inspector), `setup` (`SetupScreen`, steps from `SetupGuide`).
- Settings (24/3.3), top to bottom: the setup card until setup is done; **Every day** (the person's own list, drawn on the page itself; default listening mode, how Jarvis reaches you, offload to Gemini first, run everything on this phone, quiet hours, keep and delete talk recordings); **Right now** (Check what the phone did, Clean my phone copy); **How Jarvis behaves** (Talking & voice, When Jarvis speaks up); **Memory and Gemini** (Memory & Gemini); **You and this phone** (Privacy & data, People & languages, Appearance); **Setup** (Accounts & free tiers, Advanced & diagnostics). The full tree and the audit are in [24](24-settings-redesign.md).

## 2. The chat (`ChatScreen.kt`)

A `TopBarFrame` band: title and live status line ("Working on it... N s", from `Memory.working`), a Stop button while a request runs, then **three round icons** (search on the Jarvis tab, active mode, quiet: `SearchIconButton`, `ActiveIconButton`, `QuietIconButton`), then the three dots (`OverflowMenu`, 24/2.1: Gemini Live, Send/See what is waiting (only while something waits), Refresh basics from Gemini, Check what the phone did, Delete this chat and Hide setup reminder (only when they apply), a `MenuDivider`, and Settings last; what the last two actions answer shows once in a dialog). Below: the **Jarvis / Chats / Activity / People** tabs and a New chat icon (22/5): Jarvis shows one chat (an older one opened from the list, else the open talk, else the typed thread used in the last 30 minutes, else an empty new one), watched on its own (`Chats.messagesOf`) and followed only while the list is at the bottom; Chats lists the talks and typed chats (kind icon, title, time, last line, unread dot, Delete); Activity is what Jarvis did in the background (dot while a notice is unread); People lists the friends' threads and the Gemini app's reports; a search hit opens its thread; "Delete this chat" is in the three dots; Settings > Privacy & data has "Clear all Jarvis chats" ([22](22-chats-and-threads.md) 5.1 to 5.5). Below that: status chips only when something needs attention (memory not ready, a failing key), the **`GeminiBar`** (what waits for Gemini, "Copy and open Gemini"), the setup strip. The conversation is a `LazyColumn` of folded entries; a `HandOffCard` ("Offload this to Gemini", one tap copies the whole tray and opens Gemini) appears for offloaded requests. The composer has a **Gemini** button beside Send (Primary when offload-first is on), the mic Talk/Stop button, and a confirm dialog for bulk deletes (`vm.pendingConfirm`).

`JarvisViewModel.sendText` sends typed text into `typedTarget()` (22/3.2; `viewing`, `showChats`, `openChat`, `newChat`, `deleteChat`); `toggleVoice`/`talkNow` start the voice session; `askGeminiNow` (copy+open straight away); `stopAsking` -> `Memory.cancelAsk`.

## 3. The UI kit (`UiKit.kt`) and its rules

One place for every control. Components: `AppButton(text, ButtonKind Primary|Secondary|Open|Text|Danger|Done)` (one colour per purpose, 35/4.1), `ChoiceChip`, `PrefChoice`, `WebButton`, `AppCard`/`InfoCard` (`CardTone.Plain|Highlight`), `Block(title)`/`BlockTitle`/`BlockDivider` and `Group(title)`/`GroupNote`/`GroupActions`/`GroupDetail` (the titled blocks every screen is made of, 37/1.2), `CopyBlock`, `PrefRow`, `PrefSwitch(..., locked)`, `ProviderTabs`, `Hint`, `TopBarFrame`, `Page`, `OverflowMenu`/`MenuItem`, `IconAction` (+`IconTone`), the three bar icon buttons, `CodeDialog`, `BottomBar`, `TickBox`, `MessageBar` (the chat's and Today's bar; defaults are the chat's `sendText` and `askGeminiNow`), `Page(..., bottom)` (a slot under the scrolling content), `GeminiLink`, `QuietMenu`. `Ui` holds the colour **roles** (Background, Surface, Surface2, Line, Text, Muted, Accent, OnAccent, Ok/OkBg, Warn/WarnBg, Bad/BadBg, Highlight, Secondary/OnSecondary, Quiet/OnQuiet, OnOk, OnBad, Open/OnOpen (35/4.1), Chart(i)).

Rules, enforced by tests that read the sources (so a violation fails `mise run test`):

| Rule | Test |
|---|---|
| no screen draws a Material `Button`/`OutlinedButton`/`TextButton`/chip, a border or its own card; buttons are solid (never an outline or a dim tint) | `AppButtonGuardTest` |
| no screen writes a colour of its own: only `Ui.*` roles; themes re-skin everything | `ThemeGuardTest` |
| a composable that shows a setting calls `settings.live()` itself (settings are plain values, not Compose state; without it a switch saves but redraws old state) | `LiveSettingsGuardTest` |
| a setting shown on Essentials is drawn by ONE control from `SettingCatalog`; pages call `SettingRow(id)` rather than drawing a copy | `EssentialsGuardTest` |
| no link to a documentation page or a `/docs` path; links only to pages where the person acts | `AppLinksGuardTest` |
| every gemini.google.com / aistudio.google.com address is built in `GeminiLinks` (Google user as `authuser=<email>`, never `/u/N`) | `GeminiLinksTest` |
| the communication audio mode is named only in `CallPath.kt` | `CallPathGuardTest` |
| the chat bar keeps search/active/quiet as icons; no "You handle it"; "Everything on this phone" is not in the chat menu and is locked in Settings | `ChatBarGuardTest` |
| no button is full width (`fillMaxWidth`, `fillMaxSize` or `weight` on `AppButton`, `WebButton`, `GeminiLink`, `ChoiceChip`), every guided flow is a `Playbook`, no hand-written numbered instructions (35/3.1) | `PlaybookGuardTest` |
| every `Page` is made of blocks (no loose control or text at its top), no `SectionLabel`, green is the yes (Save, Add, Accept, Allow, Turn on, Sign in, a playbook's last step) beside blue (37/4.1) | `BlockGuardTest`, `ButtonPurposeGuardTest` |

## 4. Themes

`core/theme/ThemeSpec.kt` (shared): `ThemeSpec`, `ThemeParser` (JSON, a custom theme leaves out what its base gives), `Themes` (`LIGHT` is the white default, `DARK`, `SYSTEM`). `app/Theme.kt`: `Palette(spec)` turns tokens into Compose colours (the only place a colour number becomes a `Color`), `ThemeStore` (shipped skins from assets, custom ones saved, `Ui.palette` set on apply). `AppearanceScreen` picks/imports. `ThemeTest` checks contrast and completeness.

## 5. Every day, formerly Essentials (`SettingControls.kt`)

`SettingCatalog` is a list of `SettingEntry(id, group, title, place, content)`; `SettingRow(id)` draws one; `EssentialsStore` (prefs `jarvis_essentials`, key `ids`: unchanged by 24, so a saved list survives) keeps which ids are under **Every day**, drawn at the top of Settings by `EveryDayRows` (24/3.1; there is no Essentials page any more); `DEFAULT = active-mode, reach-me, offload-first, run-on-phone, quiet-hours, keep-recordings, delete-recordings` (a list saved before 24 is kept as it is). `essentials-edit` is "Change this list". Each entry's `place` names its page in the new words (Talking & voice, When Jarvis speaks up, Memory & Gemini, Privacy & data, Accounts & free tiers, Advanced & diagnostics). The `inbox-wall` entry ("Only Gemini writes memory", 16/3.3) switches the inbox wall. The `voice-vocabulary` entry ("Listen for my names", under Talking, 16/5.1) switches the names given to the voice's transcription and the correction of misheard names in a Capture's transcript (16/5.3), and says when the model refused them. The `changes-ready` entry ("Tell me when changes are ready", on the Gemini app page, 16/6.2) switches the "N changes ready" notification, whose tap opens `MainActivity` with `EXTRA_CHANGES_READY` to hand the talks off. The locked "Run everything on this phone" entry (`run-on-phone`) shows a code dialog (`CodeDialog`, `MemorySettings.unlockPower`).

## 6. Services, receivers, activities (manifest)

| Component | File | Does |
|---|---|---|
| `ActiveModeService` (foreground, microphone) | `ActiveModeService.kt` (~800 lines) | active mode: speaks up when an app opens or a wake says so, then listens; phrase listening; wake/sleep chimes; holds the mic so Talk works locked |
| `VoiceChatService` | `VoiceChatService.kt` | keeps a chat's voice session alive when the screen locks (foreground notification with Stop) |
| `AppWatcher` (accessibility service) | `AppWatcher.kt` | tells active mode which app came to the front |
| `RoutineListener` (notification listener) | `RoutineListener.kt` | sees the Google Home routine's "Hey Jarvis" notification (only from Google apps, list and text rule in `RoutineTrigger`), removes it, wakes Jarvis, and records each attempt's outcome in `RoutineWakeStore` (27/4.2) |
| `TalkTileService`, `TalkActivity`, `JarvisAssistantService` (+session service) | | Quick Settings tile, "Hey Google, open Jarvis Talk", the digital-assistant slot |
| `AgentAlarmReceiver`, `AgentRearmReceiver` (boot, time change), `WakeReplyReceiver` (notification inline reply) | `AgentAndroid.kt`, `AndroidProactive.kt` | exact alarms; the `WakeWorker` (WorkManager) runs a wake |
| `RelayPollWorker` (WorkManager, every 15 min) | `Background.kt` | polls the relay, flushes the write queue, `refreshIfStale()` |
| `GeminiCopyActivity`, `OAuthRedirectActivity` | | the "Copy for Gemini" action of the "this needs the Gemini app" notification (`AndroidProactive.offerHandOff`; it calls `Memory.openGemini`); the Aura OAuth redirect. The "Open Gemini" notification of a hand-off opens Gemini directly (`GeminiHandOff.offer`) |
| `MainActivity` | `MainActivity.kt` | hosts Compose; in `onResume` polls the relay and calls `memory.onAppOpened()` (flush queue, refresh, retry deferred, check hand-offs, remind the tray) |

`OneJarvis.kt` makes only one Jarvis conversation run at a time (active mode vs the chat). Permissions: INTERNET, RECORD_AUDIO, MODIFY_AUDIO_SETTINGS, FOREGROUND_SERVICE(+_MICROPHONE), POST_NOTIFICATIONS, ACCESS_NETWORK_STATE, USE_EXACT_ALARM (+SCHEDULE_EXACT_ALARM up to API 32), RECEIVE_BOOT_COMPLETED, and the accessibility and notification-listener grants the user gives by hand.

## 7. Audio

- `MicHub.kt`: the one mic recording (16 kHz mono PCM) shared by a voice session and the phrase listener; echo cancel on; cheap plain reads while only the phrase listener runs. Both hear the same chunks, so a talk the phrase listener heard but Gemini did not was lost after the recorder (16/2.4).
- `AndroidAudio.kt`: mic via MicHub, speaker at 24 kHz; asks audio focus "may duck" so other audio dips while Jarvis speaks; plays as voice-communication audio while the call path is on.
- `CallPath.kt`: on the loudspeaker the mic would hear Jarvis and cut it off, so while the mic listens the phone is put in `MODE_IN_COMMUNICATION` on the speaker (not with headphones/Bluetooth or when another call has the mode); `CallPath.otherCall/modeBusy` are the only way to ask "is a call going?".
- `WakeListener.kt`: Vosk (offline, a one-time ~40 MB model download) hears the one word "Jarvis"; what follows is the voice model's to understand.
- `Chime.kt` wake/sleep sounds; `OtherAudioLog.kt` diagnostics.

## 8. Other app files

`GeminiHandOff.kt` (clipboard + open Gemini in the browser by default, `Settings > Gemini app`; a notification tap when the background may not open it), `AndroidProactive.kt` (what the phone senses; the talk notification), `KeyUi.kt` (key cards, Google user picker), `GoogleAccountScreen.kt`, `SetupScreen.kt` + `GeminiSteps.kt` (guided setup), `CheckScreen.kt`/`SelfCheck.kt` (a self-check of permissions and listeners), `CallsScreen.kt` (Model calls: prompt, size breakdown, where the router sent the call and why (20/6.1), share), `FreeTiersScreen.kt` (Settings, Models, Free tiers: each free allowance's room now and today, rest, grade, last refusal (20/6.2)), `LogsScreen.kt`/`AppLog.kt` (rolling log file ~1 MB, level from Settings > Logs, shareable), `ExportFiles.kt`, `ContactsScreen.kt`, `LanguagesScreen.kt`.

## Changed by page 09 (journal, Today actions, Wake)

- **09/2.3** done: a screen can be asked for by name; the app follows (3.5).
- **09/3.1** done: the five-slot bar, `TickBox`, `MessageBar` (the "row menu" is the existing `OverflowMenu`); `BottomBarGuardTest`.
- **09/3.2** done: `JournalScreen.kt`, see [09](09-journal-today-screens.md).
- **09/3.4** done: `TodayScreen.kt` rewritten with action rows and a message bar; see [09](09-journal-today-screens.md).
- **09/3.5** done: `JarvisViewModel.screenRequests`, `MainActivity` route.
- **09/3.6** done: `WakeButton.kt` and `ActiveModeService.awake/sleep`.

## Added by page [10](10-gemini-account-hyper-wake.md)
- **Gemini account:** one email field (the Essentials row `gemini-account`, and the Google section of Accounts); no guide.
- **Gemini bar:** two buttons, "Gemini web" and "Gemini app", and under it the journal card (`JournalAskCard`) while a journal question waits ([10](10-gemini-account-hyper-wake.md) 3.2, 6.1).
- **Mode icon:** three icons in three colours (grey struck-through person, solid green, solid red with waves) from `ActiveIconButton(mode, onNext)`; `IconTone` has `Green` and `Red` ([10](10-gemini-account-hyper-wake.md) 5.4).
- **Account check:** a second accessibility service, `GeminiAccountWatcher.kt`, on the Gemini app screen row ([10](10-gemini-account-hyper-wake.md) 2.3).

## Added by page [11](11-accounts-and-hyper-fix.md)
- **Settings** was then (changed by [24](24-settings-redesign.md) 3.3): Essentials, **Accounts**, Jarvis, Models / Memory / Gemini app, People & language, Appearance, Help. **Accounts** (`AccountsScreen.kt`, screen `accounts`) gathers the Google users, the Gemini app's connector, skill and account check, the model keys, the memory login and your Jarvis address; also reached from the chat's three dots and from Essentials. "Models" has no Keys tab any more ([11](11-accounts-and-hyper-fix.md) 2.2 to 2.5).

- **Gemini bar** also has "Talk in Gemini Live"; the Gemini app page has "Fill Gemini for me" (`gemini-fill`); the share sheet has "Keep in Jarvis" (`ShareReceiverActivity`) ([11](11-accounts-and-hyper-fix.md) 3.1 to 3.6).
- **Setup** shows each part as one scrollable page with a status card on top and one Done; the sign-in's redirect returns to it and the database is checked at once ([11](11-accounts-and-hyper-fix.md) 4.1 to 4.3).
- **Gemini** is two round icons in the chat top bar next to search, active mode and quiet: a spark that opens an app-or-web menu (with a count while requests wait) and a sound-bars icon for Gemini Live; there is no banner ([11](11-accounts-and-hyper-fix.md) 6.1).

## Added by page [23](23-privacy.md)
- **Settings > Jarvis > Talking with Jarvis** has "Keep talk recordings" (`keep-recordings`, `MemorySettings.keepTalkRecordings`, on by default) and "Delete recordings now" (`delete-recordings`: shows the size kept and asks before deleting every file in `talks/`) (23/3.1). The hand-off text is copied with the sensitive clipboard flag (`copyText(sensitive = true)` in `GeminiHandOff`, 23/5.1).

## Added by page [21](21-phone-copy-and-change-log.md)
- `TodayScreen` has a "Changes on this phone" section (Undo, Withdraw, "Check what the phone did", "Clean my phone copy" with a confirm) and marks rows "changed on phone" (21/7.1, 21/4.5). The Journal screen lists journal entries still waiting as Captures (21/3.6).

## Added by page [24](24-settings-redesign.md)
- **Settings and the three dots are organised by task and frequency** (audit, tree and plan in the page). `SettingsLayoutGuardTest` (24/5.1) pins the shape: a short menu with Settings last, Every day first and with no page between, a description on every top-level row, the diagnostics under Advanced, every screen linked and every catalog setting on a page.
- **24/2.1** done: the chat's three dots (see 2). `MenuDivider` is a kit piece.
- **24/3.1** done: Every day (5). **24/3.2** done: `PhoneCopyRows` (Settings, "Right now"): "Check what the phone did" (`Memory.checkWhatThePhoneDid`, says "Nothing ... waiting" when there is none) and "Clean my phone copy" (confirm dialog, `Memory.cleanPhoneCopy`); Today keeps its own buttons inside its "Changes on this phone" list, which are the same calls.
- **24/4.1** done: `JarvisScreen.kt` is two pages. **When Jarvis speaks up** (`SpeakUpScreen`): how it reaches you, quiet, limits, when it may talk, looking around. **Talking & voice** (`TalkingScreen`): listening mode, how a talk goes (wait for your answer, cutting it off, chimes, `voice-vocabulary`, which had no page), and waking by voice (the word "Jarvis", battery floor, speech model, App watcher). The Google Home routine is one row under the listening mode and has its own page (27/4.3): a live checklist (notification access, listener connected, active mode running, battery, microphone; each green or red with a button to the page that fixes it), the Google Home steps with the words from `RoutineTrigger`, and the last 20 wake attempts (`RoutineWakeStore`, prefs `jarvis_routine_wake`; outcomes woke, active mode was off, text did not match, not from Google, reached Jarvis but refused). Self-check (`SelfCheck.routineChecks`) feeds it.
- **24/4.2** done: `GeminiAppScreen` is **Memory & Gemini**: Memory (state, `inbox-wall`, which had no page), handing things to Gemini (offload first, browser, changes ready, morning basics), the experimental typing switches, then Set up in Gemini (connector, skill, Gemini account) and the Gemini link.
- **24/4.3** done: `PrivacyScreen`: recordings (`keep-recordings`, `delete-recordings`), Clear all Jarvis chats, Export memory.
- **24/4.4** done: Accounts & free tiers: the Free tiers row sits under the keys; `GeminiAppStatusRows` keeps the Gemini helper row and has one link to Memory & Gemini in place of the connector, skill and test rows.
- **24/4.5** done: `AdvancedScreen` (was Help): Self-check, Logs, Run setup again, Models and ranking (the Models page), Model calls, the version.
- **25/6.5, 6.8** done: the Free tiers screen's rows come from `FreeTierReports.build`, which now reads `FreeLlm.status()` (usage, limits, rests, keys) instead of the ledger and the settings piece by piece; the Models screen still reads the per-model record in `MemorySettings` (25/6.10F). The screens import `Provider`, `ModelRef`, `Grade` and `PingKind` from `dev.freellm` (the aliases are gone): imports only, no layout changed.

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 2
- `TodayScreen` lists "Due today" (since 31/2.4: due today or past; it was "Due soon") most urgent first with "no step planned" on a slipping deadline (30/2.1), and adds routines whose `rrule` falls on today to "Routines today" (30/2.3). The "Memory health: ..." line (`ContractCheck.line`, 30/2.2, with the seven kind checks of 31/1.1) is no longer on Today: it is on the Structure screen. Today has a **Stuck** section (31/1.2, `StuckCard`: Done, Move to a date, Only a reminder, Drop, Keep) and `ParaLink` on its rows (the item's project or area, a kit text button that opens the Structure tab at that row).

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 3
- `JarvisScreen` (When Jarvis speaks up) has a group of four rows under Limits (30/3.1, 3.3): "Interruptions a day" (`speakBudget`, 6, 0 = no budget), "Voice for" (`voiceFromUrgency`, 2), "Batch window" (`batchWindowMinutes`, 20) and "Items in a brief" (`batchMaxItems`, 3); the Limits summary adds "N interruptions a day". The rows are `SettingEntry`s in `SettingControls.kt` (`interruption-budget`, `voice-for`, `batch-window`, `batch-items`).
- `ActiveModeService`: `addressedThisTalk` (an addressed turn, for the ledger), `openedTalkLimit` (45 s for a talk Jarvis opened, 30/3.5), `end()` calls `talkEnded(addressed, declined)`, and `lateToolResult` asks `Memory.admit`. `GeminiHandOff.offer` and `GeminiAccountWatcher.say` ask the gate too (30/3.1).
- 30/4 and 30/5 (Android half): `AndroidCalendar.kt` (new, read only, `READ_CALENDAR`); `AndroidProactive.senses()` fills asleep, the next alarm, in use, car, meeting, battery; `ActiveModeService` calls `Memory.onUnlocked()` on `ACTION_USER_PRESENT` and `wakePhrase` opens a forced (Home routine) wake with `Memory.routineOpening()`; `GeminiHandOff.Offer` says where a refused offer went. `TodayScreen` has a "Needs you" card section (Done and Later), a "Waiting for Gemini" card with "Hand to Gemini" and its notes, a digest section ("N things kept for later"), and its planned list is filtered through `PlanReducer.apply`. `MainActivity`'s notification tap calls `handOffBacklog`. When Jarvis speaks up (`SettingControls.kt`, `JarvisScreen.kt`): `meeting-signal` ("Know when I am in a meeting", asks `READ_CALENDAR`), `sort-time` ("Evening wrap and sort time", default 20:30) and a "Morning brief" switch; a hint says once that quiet hours and the wrap were turned on. Not seen on a phone.

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 6 and 7

- `JarvisScreen` (When Jarvis speaks up): a **Last 7 days** section of rows from `Weekly.lines(memory.weeklyReport())` with a hint (30/6.2); the tuning lines of 30/6.3 are in it.
- `TodayScreen`: the old Gemini-version hint is replaced by `Contract.versionLine(ws.handshake)` plus "Update it under Settings, Memory & Gemini." (30/7.1); the Changes list leaves out the bookkeeping entries `spoke` and `lapsed`.

## 31/x.y (structure, 2026-12-02)

- **31/2.2 and 31/2.4** `ParaScreen.kt` (screen `para`, "Structure", a bottom-bar tab): Projects, Areas with their routines and today's slots, Coming up, Needs a home or a look, Resources, Archive, the memory health line; a row menu (Rename, Move to, Pause, Convert to, Terminate or Retire) opens a sheet (an `AppCard`: name field, area, date or kind chips) that ends in the exact request and "Send to Gemini" (`Memory.askGeminiToReorganise`). Reached from the bar, from Settings, Memory & Gemini ("Your structure"), from `show_screen` and from `TodayScreen.ParaLink`. UI kit pieces only; `StructureScreenGuardTest`.
- **31/1.2** `TodayScreen.StuckCard`, five exits; `Memory.stuckExit`; `Stuck.kt`. Tests `StuckTest`.
- **31/3.2 and 3.3** `PlanScreen.kt` (screen `plan`, "Plan ahead", a place with a back arrow, not a tab; `MainActivity` routes it): the scale (3 days, 2 weeks, 2 months), day rows with a text load bar and flags, week rows, the suggestions, the routines editor, the draft sheet with its diff and **Send to Gemini**, and the Planning group (the daily load cap and one switch per suggestion rule). Reached from the Plan ahead button of `ParaScreen`'s top bar and of Today's first card (`vm.open("plan", ...)`). Kit pieces only. Tests `PlanAheadGuardTest`.
- **31/3.4** `SuggestionCards.kt` (`SuggestionCard`, kit only): a suggestion by rule with one button per offer (previewed, then **Send to Gemini**), Plan ahead and Not now; at most three on Today under "Suggestions" (after the Stuck cards) and the rest on Plan ahead. It posts nothing.
- **31/6.1** `ParaScreen`'s first group is the goal ladder, six `PrefRow`s Direction to Today from `ParaTree.Tree.goals` (a tap on Week and Month opens Plan ahead, on Today opens Today).

## Added by page [31](31-routines-para-and-goal-horizons.md) (skill 13)

`ParaScreen` (31/6.2, 6.3) has a **Goals** group (a row per stored goal with level, progress, a text bar, pace, date and what it advances; menu Rename, Move to, Re-parent to, Achieved, Terminate; the cap lines), bars on the ladder rungs, and a goal picker in the draft sheet for Re-parent. `TodayScreen` (31/6.4, 6.5) shows **one review card** (Start hands the pack to Gemini, Not now hides it for the day, the skip note) after the Stuck cards and **one goal row** ("For a goal"). `PlanScreen`'s Planning group has one switch per review kind (31/6.4). Kit pieces only; none of them posts a notification or speaks.

`TodayScreen` routine rows show the adherence line (31/4.3); `ParaScreen` lists "Recent changes you can undo" (31/5.4) and opens the cascade sheet when the voice tool proposes a reorganisation (31/5.5, `Memory.reorgSheet`); `JarvisScreen` passes the day for a result. No new screen, kit pieces only.

## Added by page [35](35-playbooks-compact-design.md) (playbooks)

- **35/1.2 and 35/1.3** the UI kit has `Playbook`/`PlaybookStep` (one step at a time, a progress line, one sentence, "Why?" and "Picture" behind a tap, compact actions), `sentenceSplit`, `AppButton(compact = true)`, a content-sized `WebButton` pill and a one-row `CopyBlock`. No button is full width anywhere (`PlaybookGuardTest`, 35/3.1).
- **35/2.1 to 35/2.5** moved to `Playbook`: `SetupScreen` (overview and every part), `GeminiSetupScreens` (connector and skill pages), `GeminiSteps` (convert flow copies), `MemoryScreen.AuraGuide`, the first-run key screen and `KeyForm` (`KeyUi.KeyPlaybook`), `RoutineScreen` Home steps, `ConvertScreen` (one playbook by layout); `CheckScreen` shows a working check as one tick line and only a failing check with its fix.

## Added by page [37](37-blocks-and-green-buttons.md) (blocks and green)

- **37/1.1 and 37/1.2** every screen is a few titled blocks: `Block(title)` (a card with a muted title) and `Group(title)` (rows) with `GroupNote`, `GroupActions`, `GroupDetail`, `BlockDivider`; `Playbook(title, onCancel)`; `SectionLabel` is gone. No loose control at the top of a page, no card inside a card.
- **37/2.1 to 37/2.8** each screen regrouped (Chat search and journal card, Today, Structure, Plan ahead, Journal, the Gemini tab and pages, Settings and its sub-pages, Accounts, Contacts, Models, Memory, Convert, Calls, Routine, Setup, Check, Logs, Languages, Appearance, first run). Contacts, Check, Logs and Languages now use `Page`.
- **37/3.1 and 37/3.2** `ButtonKind.Done` (green) is the yes: it commits or turns on (Save, Add, Accept, Allow, Turn on, Sign in, Start, Set up, a playbook's last step); blue `Primary` is the one main thing, at most one per block; `CopyBlock`'s Copy is slate; Erase and Remove are red.
- **37/4.1 and 37/4.2** `BlockGuardTest` and `ButtonPurposeGuardTest`.
