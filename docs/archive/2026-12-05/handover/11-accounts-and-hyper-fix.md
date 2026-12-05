# 11. Hyper wake fix, the Accounts area and a smoother Gemini app hand-off

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.1, 3.1): the chat's Waiting for Gemini list and the "Open Gemini" notification are gone; the Gemini tab lists what waits (with Drop) and hands it over; the notification opens the tab.

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `11/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.** The marker is removed only when the section describes what the code does. Someone working in parallel claims their own numbers and adds their headings here (or on their own page).

Plan (2026-11-29, kept outside the repo). Findings that drive it:
- Hyper mode did not answer "Jarvis": the logcat of the Pixel showed the offline listener hearing the name five times (`JarvisWake: heard: Jarvis`, confidence 0.87 to 1.00) and nothing following. `ActiveModeService.nameSaid()` woke only when the voice-command setting was "always", not in hyper.
- Keys, the Aura login, the Google emails, the Gemini connector and skill and the Jarvis address were on five different screens, with no Accounts entry in Settings or in the three-dots menu.
- The Gemini app has an editable "Ask Gemini" field, "Microphone", "Open Gemini Live" and "Chat" / "Task" labels on its chat screen (one screen dump); it declares only `SEND`, `SEND_MULTIPLE` and `VIEW` intents.

## Step 1: hyper answers the name

### 1.1 The name wakes Jarvis in hyper
Cause: `ActiveModeService.nameSaid()` woke Jarvis only when `wakeMode == WAKE_ALWAYS`, but hyper runs the listener through `ActiveMode.listensAlways` (hyper or "always"), so with voice commands on their default the name was heard (`JarvisWake: heard: Jarvis`) and ignored. Fix: `ActiveMode.wakesOnName(nowMs, lastWakeMs, sessionOpen)` is the one rule (`listensAlways`, no conversation going, at least `NAME_WAKE_GAP_MS` = 10 s since the last wake) and `nameSaid()` uses it; `ActiveMode.nameIgnoredReason(...)` words why not, and the service logs `Active: name heard, not waking: <reason>` whenever the name is heard and ignored, so this cannot hide again. Tests: `ActiveModeTest.theNameWakesJarvisInHyperAndWhenVoiceCommandsAreAlwaysButNotOtherwise` and `theNameDoesNotWakeTwiceWithinTenSecondsOrDuringAConversation`. The listener's other uses of the voice-command setting (`refreshWake`, the settings row, the battery chooser) are correct as they are.

### 1.2 Checked on the phone
> IN PROGRESS

## Step 2: the Accounts area

### 2.1 Placeholders
This page and its README row. (Created before any code.)

### 2.2 `AccountsScreen`
`AccountsScreen.kt` (screen id `accounts`, `MainActivity` routes it; before, `accounts` meant the Keys tab of Models). Sections, top to bottom: **Google and Gemini** (`GoogleUsersBlock`: the emails, default, add, the guide button; then `GeminiAppStatusRows`: the account check, the connector, the skill, the last test), **Model keys** (`KeysTab`: a tab per provider with its health dot, the key panel, "Test all keys"), **Memory login** (one row with `MemoryChip` that opens the existing `memory-login` page: the Aura sign-in and database password), **Your Jarvis** (`JarvisIdentityBlock`: your name, your address, Share, Copy). It only gathers editors that already existed.

### 2.3 The code moves, the data does not
Nothing stored moved: prefs keys, secrets and `MemorySettings` fields are as they were. Code: `GoogleAccountScreen` is now a `Page` around `GoogleUsersBlock` (the page stays, reached from Accounts); `GeminiAppScreen` lost its status rows to `GeminiAppStatusRows` (one row "Connector, skill, account and test" leads to Accounts; it keeps the skill instructions and links); `ContactsScreen` lost your name and address to `JarvisIdentityBlock` (a button leads to Accounts; friends and requests stay); `ModelsScreen` is "Models" with no Keys tab and one row "API keys" to Accounts; the Models hints say "add one in Accounts". **Differences from the plan:** `KeysTab` and its panels stay in `ModelsScreen.kt` (made `internal`) instead of moving to a new file; the memory login is reached by one row to the existing `memory-login` page, not embedded; the Memory page's own menu (sign in, other database) is unchanged. First-run `KeyScreen` is unchanged.

### 2.4 Entry points: Settings and the three-dots menu
Settings: a section "Accounts" right after Essentials (one row, `accountsSummary`: "3 of 4 keys working · you@gmail.com", with `KeysChip`); "Models & keys" is now "Models". The chat's three-dots menu (**changed by 24/2.1**: it no longer has Accounts or Essential settings, it ends with Settings, and the page is now "Accounts & free tiers" with the connector and skill rows moved to Memory & Gemini, 24/4.4): "Accounts" above "Essential settings". Essentials can show an `accounts` entry (summary row, not on by default).

### 2.5 Essentials: the Gemini email typed in its row
The `gemini-account` entry (place "Accounts") is an email field in the row: the current email as the hint, validated by `GeminiLinks.isEmail`, **Save** adds it, makes it the default and clears the field, and with more than one saved email a choice picks another. The `accounts` entry is new (group "Models and Gemini", place "Settings, Accounts"). The `place` of `run-on-phone` and `auto-ranking` says "Models".

### 2.6 Tests and guards
`AccountsGuardTest` (three doors and the route; Accounts holds the five pieces and Models only points to it; the Gemini email field validates and saves). `EssentialsGuardTest`, `LiveSettingsGuardTest`, `AppButtonGuardTest`, `ThemeGuardTest` and `HandoverGuardTest` all pass unchanged.

### 2.7 Close-out
Pages 04 (Settings map, the three dots, Accounts) and 06 (nothing moved in storage) carry a paragraph. **Not seen on a phone:** the whole Accounts area (the screen, the moved rows, the inline email, the Models page without Keys).

## Step 3: a smoother Gemini app hand-off

### 3.1 Text in the chat, and send
The service from 10/2.3 (class `GeminiAccountWatcher`, now labelled **"Jarvis Gemini helper"**; the component name is unchanged) became a **step runner**. `GeminiDrive.plan(mode, hasPrompt, live, checkAccount)` (shared, tested) orders the steps `SWITCH_TASK, FILL, SEND, LIVE, CHECK_ACCOUNT`; `GeminiAccountWatcher.start(context, steps, prompt, email)` begins a run that lasts `GeminiAccountCheck.WINDOW_MS` (60 s), works one screen at a time (events plus a 500 ms tick), and gives each step 9 s. `FILL` finds the chat box by its view id (`assistant_robin_input_collapsed_text_half_sheet`) or the first editable node, keeps a draft (new text goes after it), and sets the text with `ACTION_SET_TEXT`; `SEND` presses a button whose label is "Send", only in mode `send`, and never after a failed fill. The setting is `MemorySettings.geminiFillMode` (`off` default, `type`, `send`; Essentials/Gemini app row `gemini-fill` "Fill Gemini for me"); `GeminiHandOff.armGemini` starts a run after it opens the app **with the person in front of the phone** (interactive hand-offs; a notification tap does not drive) and, when the helper is off, adds how to turn it on. `GeminiDrive.summary` words what happened and says "sent" only when Send was pressed. **Also fixed here:** the service configuration now sets `flagReportViewIds`, `flagIncludeNotImportantViews` and `flagRetrieveInteractiveWindows`; without the first, lookups by view id (including the account check of 10/2.3) find nothing. Not seen on a phone.

### 3.2 Start the mic or Gemini Live
`HandOffHost.talkInGemini()` (Android: `GeminiHandOff.talkInGemini`) opens the app and starts a run with the single step `LIVE`, which presses the control labelled "Gemini Live" ("Open Gemini Live"). The chat bar has a text button "Talk in Gemini Live". Without the helper it opens the app and says how to turn it on or to tap it. Not seen on a phone.

### 3.3 Switch to Task
Step `SWITCH_TASK`: in a new chat it taps the "Task" label (plain text, so by click on a parent or a tap at its position); it comes before `FILL`, so the hand-off no longer asks the person to switch. Not seen on a phone.

### 3.4 Work in the chat that is already open
`SWITCH_TASK` first checks whether the new-chat view (`assistant_robin_zero_state_content_sheet`) is on screen: if it is not, a conversation is open, nothing is switched and the text goes into that chat's box (the summary says so). Web: not done (Jarvis does not know a chat's address). The detection rests on one view id from one dump. Not seen on a phone.

### 3.5 Take back the last response (from memory)
Works as before, a little better: after a hand-off `Memory.checkHandOffs` reads what Gemini wrote since (Events not written by the phone) and tells the person, now with up to 140 characters of each title (was 60). The screen-read copy of an answer was left out as too fragile. For anything Gemini wrote only on screen, use 3.6.

### 3.6 Share back to Jarvis
`ShareReceiverActivity` ("Keep in Jarvis" in the Android share sheet, `ACTION_SEND` `text/plain`, translucent, no history): Share on a Gemini answer (or any text), choose Jarvis, and `Memory.keepShared` keeps up to `GeminiDrive.SHARED_MAX_CHARS` (6,000) characters as said (`keepAsNote`: saved first, queued for Gemini to file) and shows a toast. No permission and no screen reading. Needs memory set up; otherwise it says nothing was kept. Tests: `GeminiDriveTest`. Not seen on a phone.

## Step 4: sign in to memory, and setup on one scrollable page

Findings (Pixel, 19:31 to 19:33): the browser round trip to Aura worked (login opened 19:31:29, redirect back 19:31:32), yet the setup overview still showed "Sign in to memory" as the unfinished step. The step is done only when `neo4jConfigured && graphConnected`, `graphConnected` was set only by a manual connection check, and nothing ran it after the redirect; the redirect also opened the Memory login page, not the wizard, and the wizard forgot which part was open.

### 4.1 The database is checked as soon as sign-in finishes
`Memory.finishSignIn` now calls `checkGraph` right after `oauth.completeSignIn` and `oauthSignedIn = true`, so `graphConnected` (and `graphReady`, the layout) are set at once and the setup step can turn done; `done` gets an error, "Signed in, but the database did not answer: <why>", when the check fails. The redirect's message is "Signed in to Aura, and the database answered." The wizard's sign-in step also has a "Check the database now" button for the case where the person is signed in but the check has not passed (it shows the reason). The rule for the step is unchanged (`neo4jConfigured && graphConnected`).

### 4.2 The redirect returns to where the sign-in started
`SignInStatus.origin` ("memory-login" by default, "setup" when the wizard's button starts the sign-in) is what `OAuthRedirectActivity` puts in `MainActivity.EXTRA_OPEN`; `MainActivity` opens it on resume. `SetupState.part` (a process-wide `mutableStateOf`, replacing the `remember` in `SetupScreen`) keeps which part is open, so the wizard comes back on the sign-in part, not the overview. The Memory login page still returns to itself.

### 4.3 A part is one scrollable page with a status card
`PartScreen` (SetupScreen.kt) shows a whole part on one page: a status card on top (`PartStatus`: each `Step.checks` as a ticked or unticked line, and the last `SignInStatus.message`; green "All done here" when all are ticked), then every instruction in order with its picture (tap to enlarge) and its controls, then one **Done** that turns on when every step's `ready` is true (and a line saying why it is off). No per-step Next or Back, no progress bar of steps. Sign-in part checks: "MCP address pasted", "Signed in to Aura", "Database answered". The overview's notes say "one page". The other parts (connector, skill, test, key) use the same page; they have no checks, so the card shows nothing there. Not seen on a phone.

### 4.4 Website buttons are real buttons
`WebButton(site, label, url, modifier, primary, note)` (UiKit.kt): `primary = true` draws it with the accent fill and a larger verb label (the page's one main button), the subtitle is `note` or "Opens <site> in your browser (<host>)"; without it, the old solid Secondary block with the same text sizes. Used primary where the link is the next thing to do: the Aura step ("Open Aura and create your free database", also on the Memory page), Gemini's Connectors and Skills steps and the first link of the Gemini account guide. `GeminiPage` has a `label` ("Open Gemini Connectors", "Open Gemini Skills", "Open a new Gemini chat") and the email moved to the subtitle ("Opens gemini.google.com as <email>"). `Step.contentFirst` puts such a button before the step's picture. Not seen on a phone.

## Step 5: one button style

Decided with the user (2026-11-29) after screenshots of Accounts on the Pixel: every secondary button was a heavy dark-navy block, "Text" buttons were grey blocks that looked disabled, a red Remove was the loudest thing in a list, and an email wrapped beside two buttons.

### 5.1 The kit's button kinds
`AppButton` (UiKit.kt) draws every button: **Primary** solid accent (one per screen); **Secondary** light-blue block (`Ui.Highlight`) with bold blue text (`Ui.Accent`); **Text** bold blue text, no block; **Danger** light red block (`Ui.BadBg`) with bold red text (always confirmed); **Done** solid green; flat (no elevation). Disabled: faded text and no fill; a Primary or Done keeps a dull block so the main button is still seen. `WebButton` follows: non-primary is the light-blue block with blue text. No outlines. Colours are theme roles only (`ThemeGuardTest`); `AppButtonGuardTest` still holds.

### 5.2 Layout and labels fixed on the way
Google users: the email takes the whole width and "Make default" / "Remove" sit on a line under it (was wrapping). Gemini helper row: title "Gemini helper", button "Turn on" or "Manage" (was "Settings"); "Test" is "Run test". Checked on the Pixel (21:10 to 21:16): Accounts, Essentials, chat, Today, Journal, Models, the Gemini app page, Help and the sign-in part of setup show the new style. Afterwards: no divider between an email and its actions; the Gemini links' subtitle is one line ("As <email>"); the Journal write card offers Private, Normal and Vault. Seen working: the sign-in page (status card all ticked, the big Aura button first, pictures in one scroll) and the overview with every part done, so 4.1 to 4.3 are confirmed.

## Step 6: the Gemini banner becomes two buttons

### 6.1 Gemini is two round icons in the top bar
**Changed by 14/9:** the Gemini star menu and the waveform button are gone; the bar has a microphone button and an app/web switch (see [14](14-conversation-and-context.md) 9.1 and 9.2), and Gemini Live is in the three dots. What follows is how it was before. The banner (text and buttons) is gone. In the chat's top bar, in the same row as search, active mode and quiet, there are two round icons (`IconAction`, UiKit.kt): **Gemini** (`GeminiIconButton`, a four-pointed spark; lit blue with a small count while requests wait) whose tap opens a menu: "Gemini app", "Gemini on the web" (each says "copies N" when something waits) and, when something waits, "See what is waiting (N)"; and **Gemini Live** (`GeminiLiveIconButton`, sound bars; `vm.talkInGemini()`). `GeminiWaiting` (ChatScreen.kt) draws the list of waiting requests (with Drop) under the bar only after "See what is waiting", and one muted line "Sent to Gemini: I will tell you what changed" after a send; nothing otherwise. The status line under the title is one line with an ellipsis, so five icons never wrap it. Targets, copy and helper are as in 10/3 and 11/3. `AccountsGuardTest.geminiIsTwoRoundIconsInTheTopBarRow` pins it. Not seen on a phone.

### 6.2 Accounts shows accounts, not models
The key panel in Accounts (`KeyPanel`, `KeysTab` in ModelsScreen.kt) no longer shows: the "Models tested" list (per-model results of the last key test), the OpenRouter free-allowance card and the NVIDIA note (both about models; the NVIDIA note now shows on the Models page under the NVIDIA tab, the allowance card was already there), the "small shared limit" chip and warning, "Test all keys" (it tests every allowed model; the Models page has "Test now", and each key still has "Test key"), and the Gemini card's own "Google users" row (the Google section above has the list). It still shows each key's state, last four characters, health ("answered a request"), which Google account a Gemini key opens as, Test key, More (replace, add, remove), the other saved keys and which is in use, the page that makes keys, AI Studio's billing page and the "private notes" switch of each non-Gemini provider. `AccountsGuardTest.theKeyPanelsHoldNoModelInformation` pins it. Not seen on a phone.

### 6.3 No account guide, no numbers
The "Find your Gemini account" screen (route `gemini-account-guide`), its two annotated screenshots and the buttons that led to it ("Show me how to find my email" on Google users, "Find my email" in the Essentials row) are removed: the numbered rows 0, 1, 2 only explained `/u/N`, and nobody needs help finding their own email. The Gemini account is an email field; `authuser=<email>` in the link does the rest. The Google users hint is one sentence. Not seen on a phone.

### Not seen on a phone yet (read this first)
The hyper fix is installed (logcat will show `name heard, not waking: ...` when something else blocks); nothing else in this page is installed. The helper's steps (Task, fill, send, Live) and the open-chat detection rest on one dump of the Gemini screen. Gemini's screen can change without notice; every step reports its own failure.

> Update (page [13](13-gemini-experiments.md)): the same helper now also works on **Gemini web in Chrome** (type, send, bring the answer back; the Gemini page only), and the planned change of the app's order (account check first) is 13/6.1.
