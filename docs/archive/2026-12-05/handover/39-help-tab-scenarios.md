# 39. The Help tab: how to use Jarvis, as moments of a day

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `39/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.**

Owner's request (2026-12-04): "give a help in same bottom row after settings this will explain how a person should use this app in its entirety, not features but the scenario based flows, make the scenario like how it would flow in real life".

## Step 1: the scenarios and the tab

### 1.1 The scenarios, as data
Built. `core/HelpGuide.kt` (pure, `commonMain`): `IDEA`, the one line every moment follows (talk any time, Jarvis keeps and reminds, Gemini sorts it when you tap Hand over), and `SCENARIOS`, ten `Scenario(id, title, moment, steps)` in the order of a life with the app: **The first day**, **Morning**, **A thought on the go**, **A long ramble**, **Evening: sorting with Gemini**, **Writing a journal**, **Something is slipping**, **Sunday evening: plan the week**, **Tidying up your life**, **After an app update**. Each step is a `Step(title, line, more)`: what you do or what Jarvis does in one sentence, the why behind it. The words were checked against the code: the Home routine page is under Settings, Talking & voice; private journal entries stay out of searches and history unless asked (the skill's visibility rule), not out of everything; nothing is deleted when retired (31). Changing what the app does means changing the matching step here. Since [40](40-view-only-screens-queue-and-ask-windows.md) 5.1 the moments "Something is slipping" and "Tidying up your life" say what to tell Jarvis (the screens no longer change things), and `WORDS` explains the words on the screens.

### 1.2 Help in the bottom row, after Settings
Built. `UiKit.BottomBar` has an eighth slot, **Help** (the `HelpIcon` the Gemini tab's "?" uses), after Settings: Chat, Today, Structure, Wake, Gemini, Journal, Settings, Help. To fit eight on a 360 dp phone the labels went from 11 sp to 10 sp (Wake's too); **not seen on a phone yet**. `MainActivity` routes `help` to `HelpScreen` (before, `help` was an old alias of `AdvancedScreen`), counts it as a top-level screen (the bar shows on it) and marks the slot selected. `Screens.HELP` joins `Screens.ALL`, so "open help" or "show the guide" by voice or chat opens it.

### 1.3 The Help screen
Built. `app/HelpScreen.kt`: a top-level `Page("Help")` with a **How Jarvis works** block (`IDEA`), then a **Moments of a day** group, one `PrefRow` per scenario (title over when it happens). Tapping one shows it as a `Playbook` titled with the moment (one step at a time, the detail behind Why?); Done, Cancel or the back gesture return to the list. No buttons besides the playbook's own, so the 35 and 37 rules hold.

## Step 2: the guard

### 2.1 The guard test
Built. `HelpGuideTest` (3 tests): at least 8 moments with unique ids, 2 to 5 steps each, a title of at most 30 characters and a line of at most 130; the idea and one moment name Hand over; Help comes after Settings in the bar, `help` routes to `HelpScreen` and not to Advanced, it is top-level, "open help" parses to it, and the screen draws a moment with `Playbook`. `ScreensTest`, `StructureScreenGuardTest` (the tab list) and `SettingsLayoutGuardTest` (`help` is a tab, no longer an alias) were updated for 39/1.2.
