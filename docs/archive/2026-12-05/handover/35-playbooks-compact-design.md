# 35. Playbooks: one compact pattern, no full-width buttons

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `35/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.**

Owner's request (2026-12-03): a **playbook** is any guided flow where the person follows a set of steps. "I hate the playbooks in this app. Takes too much space, too much scroll needed, too verbose, too much info directly presented. Hate buttons that are full width: don't want them anywhere. Rethink design of playbooks."

## Step 1: the pattern and the kit

### 1.1 The rules
Built. A **playbook** is any guided flow where the person follows steps. The owner's complaints were: too much space, too much scroll, too verbose, too much shown at once, full-width buttons. The rules:

1. **One step at a time.** A progress line on top (one thin segment per step: green done, accent now, grey ahead; "Step 2 of 4" beside it). Only the current step is shown.
2. **One short sentence per step**, plus a short title. Anything more is the step's detail, hidden behind **Why?**. A screenshot is hidden behind **Picture**. Never a paragraph on screen.
3. **Done steps are collapsed to the progress line**: a done segment is tapped to go back to it. No list of done steps.
4. **Actions are compact buttons sized to their label** (36 dp, 13 sp): Back as text, Next solid, the last step's button says what finishes it. Copy rows are one line: number, name over a one-line preview, and a small Copy button.
5. **No full-width button anywhere in the app** (not `fillMaxWidth`, not `weight` on a button). A web link is a content-sized pill with a label and an arrow, never a card with a second line.
6. **One screen.** A playbook plus the page's title bar fits a 360 x 780 dp phone without scrolling (the step's own content is a field, a copy row or a button or two). The sentence that was too long for a line is split at its first full stop: the rest goes behind Why? (`sentenceSplit`).
7. **A list of checks that mostly work is one tick line each**; only a failing check shows its detail and its fix (the self-check).
8. Words come from the existing sources (`ProviderLinks.keySteps`, `RoutineTrigger.homeSteps`, `SkillUpdate.steps`); only the screens shorten them. No prompt or skill text changed.

### 1.2 The `Playbook` composable
Built. `app/UiKit.kt`: `PlaybookStep(title, line, more, image, ready, content)` and `Playbook(steps, key, finishLabel, onFinish, showNav, startAt)`. It draws one `AppCard`: the progress line, the current step's title, sentence, the Why?/Picture text buttons, the step's `content` slot, and a row with Back and Next (or `finishLabel`, which is left out when it is empty). `ready = false` keeps Next off until something happened (an address pasted, a sign-in done). `key` plus `rememberSaveable` keep where the person stopped (across the browser trip or a rotation); `startAt` is the first step to show (the first undone one); `showNav = false` is for a step that brings its own actions (the setup overview). `sentenceSplit(text)` is the helper that turns a long instruction into a line and a detail.

### 1.3 Buttons that size to their content
Built. `AppButton` has a `compact` size (36 dp, 13 sp, small padding) and no caller passes a width. `WebButton` is a pill ("Open Aura ↗"), its `note` is only the screen-reader label; `GeminiLink` and the key page buttons are the same pill. `CopyBlock` is one row with a compact Copy button. The 18 `AppButton` calls that passed `fillMaxWidth` outside the rewritten files were made content-sized, the two journal buttons and Test key lost their `weight`, and every button in the rewritten screens was written without a width (43 `fillMaxWidth` buttons in all, plus every `WebButton`, which was full width by construction, plus 3 `weight` buttons).

## Step 2: every playbook moved to it

### 2.1 Setup (overview and the parts)
Built. `SetupScreen.kt`: the overview is one `Playbook` whose steps are the parts (keys, sign in, database, connector, skill, test, convert), at the part you are on, with one compact button (Continue, Open again) and under it one text button (Skip Gemini, or Back to the chat when done). Each part is a `Playbook` of its own steps: the Aura sign-in is 10 steps of one sentence each with its screenshot behind Picture, the connector 7, the skill 4, the test 2. The status card became one line under the playbook (ticks for what is true, the last thing the sign-in said). Before: a full-width Continue, three hints and a page of every instruction and picture per part.

### 2.2 Gemini connector and Gemini skill pages, and their copies in the convert flow
Built. `GeminiSetupScreens.kt`: both pages are a status line (added or not, with "Mark not added") over a `Playbook` (connector 5 steps, skill 3 steps to add, 2 to update when Gemini's copy is older), then "With pictures" and "Google account" or "Run test" as compact text buttons. `GeminiSteps.kt`: `ConnectorStep` and `SkillStep` (used by the convert flow) are `Playbook`s too, `Marked` is compact, and `GeminiOwnMemoryNote` is three lines. The "Run test" button (`Memory.startGeminiTest`) and every `GeminiLink` are unchanged in what they do.

### 2.3 Connecting memory (Aura guide and the memory login)
Built. `MemoryScreen.kt`: `AuraGuide` is a `Playbook` (4 steps for the sign-in way, 3 for the password way) behind "Show steps" once memory is connected; the notes under the login fields are one line each. The two buttons of `CheckAndSetUp` and the export buttons are content-sized. `MemoryPageScreen.kt` (the Memory page) had only full-width buttons; they are content-sized and nothing else on it changed.

### 2.4 Key entry (first run, Models) and the Home routine steps
Built. `KeyUi.kt` `KeyPlaybook(p, ...)`: how a key is made, as a `Playbook` of the provider's own steps (`ProviderLinks.keySteps`, first sentence shown, the rest behind Why?): step one holds the page that makes the key, the last holds the paste field and the Save button. Used by the first-run key screen (`MainActivity.kt`, Gemini with the email field in step one, and the other missing keys), and by `ModelsScreen.kt` `KeyForm` (add, replace). `RoutineScreen.kt`: the seven Google Home steps are a `Playbook` (titles Open Home, Name it, The starter, The action, Save, Try it, If Gemini answers). `ConvertScreen.kt`: the 8 numbered sections are one `Playbook` whose steps fit where the database is (earlier layout: snapshot, backup, Gemini first, erase; empty: set up, convert; set up: convert, Gemini forms it, check and remove the copy), starting at the first one not done; the notes were cut to one line each. Nothing about what a step does changed.

### 2.5 Self-check
Built. `CheckScreen.kt`: a line saying how many checks fail; each check that works is one tick line; a failing check shows its detail and its fix as a compact button at the right of its row; "Run test" is one row with its title. The long intro and the results note are gone.

### 2.6 Accounts: the Gemini helper row
Built, no change needed. The Gemini helper row on Accounts (`GeminiAppStatusRows`) is a status row with one content-sized "Manage" or "Turn on" button, not a step flow, and `AccountsScreen` has no numbered steps. The Gemini hand-off code it sits near was not touched (see 3.2).

## Step 3: the guard and what is left

### 3.1 The guard test: no full-width button
Built. `PlaybookGuardTest` (4 tests): a call of `AppButton`, `WebButton`, `GeminiLink`, `ChoiceChip`, `KeyPageButton` or `StudioProjectsButton` may not be given `fillMaxWidth`, `fillMaxSize` or `weight`; the kit's three button bodies hold no full-width modifier and `AppButton` has `compact`; the playbook screens (setup, the Gemini pages and steps, memory, convert, first-run keys, Models, Home routine, `KeyUi`) use `Playbook`; no screen writes its own numbered instructions (`"${i + 1}. "`, `Title("1. ...")`).

### 3.2 Left for the Gemini tab
Built (a note, no code). `GeminiTabScreen.kt` was being rewritten by another session while this was built; it already shows its update steps in a `Playbook` and passes the guard. `GeminiHandOff.kt` and every "Ask Gemini" / "Hand to Gemini" / "Organise with Gemini" / "Test in Gemini" button were left as they are except that their width was removed: the "Organise with Gemini" card on `MemoryPageScreen.kt`, "Test in Gemini" (setup test step) and "Run test" (skill page), and the Gemini rows on Today and Structure. Where the hand-off moves into the Gemini tab, it takes the `Playbook` and compact buttons with it.

## Step 4: buttons that look like what they do

### 4.1 One colour per purpose
Built (owner, 2026-12-03: "different purpose different colors, have 3-4 colors of buttons"). Before, Primary, Secondary and Text were all blue, so every button looked the same. `ButtonKind` in `app/src/main/java/com/kbhatiya999/jarvis/UiKit.kt` is now a purpose, and each purpose has its own solid fill from the theme:

- **Primary**: blue (`accent`). What you came to do.
- **Secondary**: slate (`secondary`: dark slate on the light theme, pale on the dark one). Another action that stays on the screen, such as copy, queue or refresh.
- **Open**: violet (new `Ui.Open`). Goes somewhere else, such as a website, another tab or screen, or a system setting, and does nothing by itself. Every `WebButton` link (and so `GeminiLink`, the key-page buttons) is Open unless it is the step's main action.
- **Danger**: solid red (`bad`). Removes or undoes, always confirmed. It used to be a pale red block.
- **Done**: green (`ok`). A finished step, and since 37/3.1 the yes: it commits what you chose or typed or turns something on (Save, Add, Accept, Allow, Turn on, Sign in, a playbook's last step). Primary stays the one main thing, at most one per block.
- **Text**: no block. A small move, such as back, hide or skip.

A disabled button of any kind but Text keeps a dull block. `Palette.open` (`app/src/main/java/com/kbhatiya999/jarvis/Theme.kt`) is the theme's optional `open` colour, else its `chart3` (violet in both built-in themes), so a pasted theme without it still works; `ThemeSpec.TOKENS` did not change.

### 4.2 Every screen picks the purpose, not a weight
Built. The 19 buttons that only open another screen, tab, app setting or app page are now `ButtonKind.Open`, for example "Open Accounts", "Plan ahead", "Open the Gemini tab", "With pictures", "App info", and setup's "Open" on a step that is not the current one. The other kinds kept their places: their meaning did not change, only their colour.

`ButtonPurposeGuardTest` (3 tests since 37/4.2) checks that each purpose has its own fill in the kit and that the five fills differ in both built-in themes. It also fails for a Secondary or Text button whose click opens a screen (`vm.open(`, `startActivity(`, `ToGeminiTab`).
