# 24. Settings and the three-dots menu, organised by what the person needs often

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.1, 2.3): the chat's three dots no longer hold Gemini Live, Send/See what is waiting, Refresh basics or Check what the phone did, and Settings' Right now has only Clean my phone copy; they live on the Gemini tab (or, for the phone's changes, in its one hand-over).

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `24/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)). The owner found Settings and the chat's three-dots menu (the vertical ellipsis) very hard to use: the important options were not at the top level, and everything was grouped by technical detail (models, providers, keys, storage). This plan regroups them by task and frequency. It is UI restructuring only: **no setting's stored key or behaviour changes**, and a setting keeps its persisted value after it moves.

## Findings (audit 2026-12-02)

"Taps" counts from the chat screen (the Settings tab is one tap). "How often": **D** daily, **W** weekly, **S** setup-only, **X** debug or diagnostic.

| Item | Where it lived | Taps | How often | Problem |
|---|---|---|---|---|
| Listening mode (Off, Active, Hyper) | icon in the chat bar; Essentials; not on the Jarvis page | 1 / 3 | D | fine as an icon, but its sibling settings are two taps away |
| How Jarvis reaches you (out loud, notification, wait) | Settings, Jarvis, first section | 3 | D | deep |
| Offload to Gemini first | Settings, Gemini app (first of nine) | 3 | D | deep, filed under "Gemini app" |
| Run everything on this phone (powerful models, code-locked) | Settings, Models, top | 3 | D | filed under a technical page |
| Quiet hours, Wait between talks, Daily limit | Settings, Jarvis, the "Limits" part | 3 | W | long page |
| Gemini target (app or web) and Gemini microphone | icons in the chat bar | 1 | D | fine |
| Gemini Live | three dots (first) | 2 | D | fine, kept |
| Send what is waiting to Gemini; See what is waiting | three dots, only when something waits | 2 | D | fine, kept |
| Refresh basics from Gemini | three dots; Today | 2 | D | no answer shown after the tap |
| Keep talk recordings | Settings, Jarvis, "Talking with Jarvis" (sixth section, far down) | 3 + scroll | D (owner) | buried under limits |
| Delete recordings now | same | 3 + scroll | D (owner) | buried |
| Check what the phone did | Today, only while a change is open | 2 + scroll | D (owner) | hidden when nothing is open; not in any menu |
| Clean my phone copy | Today, same section | 2 + scroll | D (owner) | hidden, far down |
| Essentials (the person's own list) | three dots, "Essential settings"; Settings, first row | 2 | D | a page of its own that repeats rows from other pages |
| Accounts | three dots; Settings; Essentials; Models | 2 | S | four doors to one page |
| Next look around | three dots; Jarvis page; Today | 2 | W | three places |
| Hide setup reminder; Delete this chat | three dots, conditional | 2 | W | fine, kept |
| Talking: wait for answer, cutting it off, chimes | Settings, Jarvis, "Talking" | 3 | W | mixed in with limits |
| Listen for my names (`voice-vocabulary`) | only in the catalog (reachable only by adding it to Essentials) | n/a | W | not on any page |
| The phone listens for "Jarvis" (wake word), battery floor, speech model, App watcher | Settings, Jarvis, "Reaching Jarvis" | 3 | W | mixed in with limits |
| Google Home routine | Settings, Jarvis, last row called "Advanced" | 4 | S | an "Advanced" row inside a page that is not Advanced |
| Only Gemini writes memory (`inbox-wall`), Tell me when changes are ready | `inbox-wall` only in the catalog; `changes-ready` on the Gemini app page | n/a / 3 | W | one is on no page |
| Gemini hand-off switches (browser, fill, read reply, speak for me, switch account, send unreadable, morning basics) | Settings, Gemini app | 3 | W | seven switches in a row, experimental ones mixed with plain ones |
| Gemini connector and skill, their test | Settings (two rows); the Gemini app page; Accounts (three rows) | 2 / 3 | S | the same rows in four places |
| Memory sign-in, check, export, convert, Aura console | Settings, Memory; Accounts; the three dots on Memory | 2 | S / W | memory in three places |
| Gemini account email; Google users | Accounts; Essentials | 3 | S | |
| Model keys, test, replace, same account | Accounts | 3 | S | |
| Free tiers | Settings, Models, bottom row | 3 | W | under Models |
| Models order, Allowed models, one model's tests and stats, Test now, Automatic ranking | Settings, Models | 3 to 4 | X | a daily-looking page for a debug topic |
| People: Contacts, Languages | Settings, People & language | 3 | W | |
| Appearance | Settings | 2 | S | |
| Self-check, Logs, Model calls (the prompt inspector), Run setup again | Settings, Help | 3 | X | |
| Clear all Jarvis chats | Settings, Help | 3 | W | a privacy action under "Help" |
| Briefs: three cooldowns, Run now | Today, bottom | 2 + scroll | W | fine where they are |

**Duplicates found:** the connector and skill rows (Settings x2, Gemini app, Accounts x3), Accounts (four doors), Memory (Settings, Accounts, Memory's dots), the Models page's key row (a link to Accounts), Essentials (a page repeating rows). **Settings with no page:** `voice-vocabulary`, `inbox-wall`, `gemini-account` and `accounts` appear only in the Essentials chooser.

## The new information architecture

```
Bottom bar: Chat | Today | Wake | Journal | Settings
Chat top bar: icons (search, listening mode, quiet, Gemini microphone, Gemini app/web) and the three dots

Three dots (short; 4 to 8 items, each conditional one only when it applies)
  Gemini Live
  Send what is waiting to Gemini (N)      only when something waits
  See what is waiting (N)                 only when something waits
  Refresh basics from Gemini
  Check what the phone did
  Delete this chat                        only on an open chat
  Hide setup reminder                     only while setup is unfinished
  ----
  Settings

Settings
  Finish setting up (card, until setup is done)
  EVERY DAY      the person's own list, drawn right here (default below), and "Change this list"
                   Listening mode, How Jarvis reaches you, Offload to Gemini first,
                   Run everything on this phone, Quiet hours, Keep talk recordings, Delete recordings now
  RIGHT NOW      Check what the phone did, Clean my phone copy
  HOW JARVIS BEHAVES
    Talking & voice          how a talk goes, the word "Jarvis", the names it listens for
    When Jarvis speaks up    how it reaches you, quiet hours, limits, where and when out loud, looking around
  MEMORY AND GEMINI
    Memory & Gemini          memory sign-in and organising; handing things to Gemini; the connector and skill
      Memory (-> memory, memory-login, memory-export, memory-convert)
      Handing things to Gemini (switches), Typing into Gemini for me (experimental switches)
      Set up in Gemini: Gemini connector, Gemini skill
  YOU AND THIS PHONE
    Privacy & data           recordings, chats on this phone, export memory
    People & languages       contacts, languages
    Appearance               theme
  SETUP
    Accounts & free tiers    Google emails, model keys, memory sign-in, your Jarvis address, free tiers
    Advanced & diagnostics   Models and ranking, Self-check, Logs, Model calls, Run setup again, version
```

**Top-level items and why they earned the place.** Every day: the owner's daily switches, one tap from the Settings tab with no page between. Right now: the two phone-copy actions the owner uses daily, which were hidden on Today. Talking & voice and When Jarvis speaks up: the two questions people ask about Jarvis ("how does a talk go", "when will it talk"), split from one long page. Memory & Gemini: one place for everything about the memory and Gemini (it was Memory, Gemini app, Gemini connector, Gemini skill and half of Accounts). Privacy & data: what stays on the phone and how to delete it. People & languages and Appearance: unchanged. Accounts & free tiers: sign-ins and keys are setup, so they sit low, with the free allowances beside the keys they belong to. Advanced & diagnostics: Models (ranking and allowed lists), Self-check, Logs, Model calls, Run setup again: developer and diagnostic items.

**Screen strings.** New: `talking` (Talking & voice), `advanced` (Advanced & diagnostics), `privacy` (Privacy & data). Kept and retitled: `jarvis` and `active` (now "When Jarvis speaks up"), `gemini-app` (now "Memory & Gemini"), `accounts` ("Accounts & free tiers"), `people` ("People & languages"). `help` is an alias of `advanced`. The `essentials` screen is gone (the list is the first section of Settings; nothing opened it any more); `essentials-edit` is "Change this list". `models` keeps its screen, now reached from Advanced. Nothing in `ios/` or `shared/` changed.

## The plan

### Step 1: placeholders

#### 1.1 Placeholders
Done. This page and its README row, created before any code.

### Step 2: the three-dots menu

#### 2.1 A short menu with Settings at the bottom
Done. `ChatScreen.kt`: the three dots hold Gemini Live; Send what is waiting and See what is waiting (only while something waits); Refresh basics from Gemini; Check what the phone did; Delete this chat and Hide setup reminder (only when they apply); a `MenuDivider` (new kit piece, `UiKit.kt`); Settings (`vm.go("settings")`). Gone from the menu: Accounts and Essential settings (Settings has both, one tap lower) and Next look around (Today and When Jarvis speaks up show it). The answer of Refresh basics and Check what the phone did, which was thrown away, shows once in a small dialog. Tests: `SettingsLayoutGuardTest.theThreeDotsAreShortAndEndWithSettings`; `AccountsGuardTest` and `ChatBarGuardTest` updated or still true.

### Step 3: the top of Settings

#### 3.1 "Every day": the person's own list, drawn on Settings
Done. The Essentials page is gone: `EveryDayRows` (`SettingControls.kt`) draws the person's list as the first section of Settings, with "Change this list" (`essentials-edit`) as its last row. The store is unchanged (prefs `jarvis_essentials`, key `ids`), so a list already saved is kept. Only the default for a phone that never saved one changed, to the daily switches: Active mode, How Jarvis reaches you, Offload to Gemini first, Run everything on this phone (still code-locked), Quiet hours, Keep talk recordings, Delete recordings now. Each entry's `group` and `place` were reworded to the new page names. Tests: `SettingsLayoutGuardTest.theDailyThingsAreAtTheTopOfSettingsWithNoPageBetween`, `EssentialsGuardTest` (unchanged).

#### 3.2 "Right now": the phone-copy actions, out of Today
Done. `PhoneCopyRows` (`SettingsScreen.kt`): Check what the phone did (says how many changes wait, then `Memory.checkWhatThePhoneDid`) and Clean my phone copy (a confirm dialog, then `Memory.cleanPhoneCopy`). They were at the bottom of Today and only while a change was open; the same two buttons stay inside Today's "Changes on this phone" list. Same calls, no behaviour change.

#### 3.3 The new top-level rows
Done. `SettingsScreen`: setup card, Every day, Right now, then Talking & voice, When Jarvis speaks up, Memory & Gemini, Privacy & data, People & languages, Appearance, Accounts & free tiers, Advanced & diagnostics; each row has a one-line description and, where it helps, a chip (memory not ready, keys failing, new contact requests). Test: `SettingsLayoutGuardTest.everyTopLevelRowSaysInOneLineWhatIsBehindIt`.

### Step 4: the pages

#### 4.1 Talking & voice, and When Jarvis speaks up
Done. `JarvisScreen.kt` is split into `SpeakUpScreen` (screens `jarvis` and `active`) and `TalkingScreen` (screen `talking`); what each holds is in [04](04-android-app.md). `voice-vocabulary` (Listen for my names) is on Talking & voice: it had no page. Recordings are one row away in Privacy & data. Test: `SettingsLayoutGuardTest.theTalkingPageHoldsHowATalkGoesAndTheSpeakUpPageHoldsWhenJarvisSpeaks`.

> **27/4.3:** the Google Home routine row ("Wake from the lock screen", in the voice group) moved up to the Listening mode section as "Wake from a Home routine" (a Ready or Fix chip), and its page is a live checklist, the Google Home steps and a log of the last wake attempts. No stored key changed.

#### 4.2 Memory & Gemini
Done. `GeminiAppScreen` (screen `gemini-app`) is Memory & Gemini: Memory row and `inbox-wall` (which had no page), the plain hand-off switches, the experimental typing switches under their own heading, then Set up in Gemini (connector, skill, Gemini account) and the link to a new Gemini chat. The memory page itself (`memory`, with its three dots for sign-in, export, convert) is unchanged and is reached from here. The 18 files `GeminiSetupScreens.kt` and the skill text were not touched.

#### 4.3 Privacy & data
Done. `PrivacyScreen` (screen `privacy`, `SettingsScreen.kt`): the two recordings settings (same catalog controls), Clear all Jarvis chats (was under Help), Export memory (was only in Memory's three dots). Test: `SettingsLayoutGuardTest`.

#### 4.4 Accounts & free tiers
Done. `AccountsScreen` is titled Accounts & free tiers and has the Free tiers row under the keys. `GeminiAppStatusRows` keeps the Gemini helper row and replaces the Connector, Skill and Last test rows with one link to Memory & Gemini (the test stays on the Gemini skill page). The Models page keeps its own Free tiers link. Tests: `SettingsLayoutGuardTest.theConnectorAndSkillRowsAreOnMemoryAndGeminiOnlyAndAccountsLinksToThem`, `AccountsGuardTest` (updated).

#### 4.5 Advanced & diagnostics
Done. `AdvancedScreen` (screens `advanced` and `help`) replaces Help: Self-check, Logs, Run setup again; Models and ranking (the `models` page: order, Allowed models, one model's stats, Test now) and Model calls (the prompt inspector); the version. Test: `SettingsLayoutGuardTest.developerAndDiagnosticItemsAreUnderAdvancedNotAtTheTop`.

### Step 5: tests and the other pages

#### 5.1 Guard tests
Done. `SettingsLayoutGuardTest` (eight tests): the menu's size and order, Every day first, a description on every row, diagnostics under Advanced, one home for the connector and skill rows, every screen linked and every link routed, every catalog setting on a page, and which page holds which settings. `AccountsGuardTest.accountsHasThreeDoorsAndARoute` was updated for the new doors.

#### 5.2 The other handover pages
Done. [04](04-android-app.md) (navigation, the chat, Every day, a section for this page), the README row, and the paths named in [06](06-state-and-storage.md), [07](07-build-test-release.md), [08](08-decisions-gaps-gotchas.md), [11](11-accounts-and-hyper-fix.md), [22](22-chats-and-threads.md) and [23](23-privacy.md). The older pages still tell their plans as they were; where a place moved they now say so.

### Step 6: later

#### 6.1F Search in Settings
> FUTURE DRAFT

Not built. Planned: a search field at the top of Settings that matches a row's title and its one-line description across every page and opens that page (needs a registry of rows, which `SettingCatalog` is only a part of). Needs the owner's word.

#### 6.2F The voice and the model can open a settings page by name
> FUTURE DRAFT

Not built. `Screens` (shared) knows Chat, Today, Structure (31/2.4), Journal and Settings. Planned: "open the talking settings" and similar, mapping words to the new screen strings. It changes what the voice tools accept, so it is a behaviour change. Needs the owner's word.

#### 6.3F Reorder the "Every day" list by dragging
> FUTURE DRAFT

Not built. The list follows the catalog's order today, and the chooser only switches rows on and off. Planned: drag to reorder, stored with the ids.

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 4 and 5
In the Speaking up group of the catalog (`SettingControls.kt`): `meeting-signal` ("Know when I am in a meeting": a switch that asks the optional `READ_CALENDAR` permission and stays off when refused, 30/4.1) and `sort-time` ("Evening wrap and sort time": a choice of time that sets `eveningHour` and `eveningMinute`, default 20:30, 30/5.1), replacing the old evening-hour picker; `JarvisScreen` also has a "Morning brief" switch (`morningPlan`) and a hint when quiet hours and the evening wrap were turned on by the migration (30/5.1). Not seen on a phone.

## Not verified

Built and unit-tested only. **Not seen on a phone or an emulator**: layouts, the dialog after a menu action, the length of Every day and the Talking & voice page. The default Every day list applies to a phone that never saved one; a phone that did keeps its list (so the owner's phone may still show the old seven rows until "Back to the suggested list").

> **25/6.8:** the four `typealias`es the Settings screens used (`Provider`, `ModelRef`, `Grade`, `PingKind`) were removed; the screens now import `dev.freellm.*`. Imports only: the layouts this page describes are unchanged.

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 6 and 7

In **When Jarvis speaks up** the new section **Last 7 days** (30/6.2) shows talks, notifications, kept for the digest, answered, ignored, silent looks, requests spent and the tuning lines. It has no control: it is a reading.


## 31/2.4 additions (2026-12-02): the bar and the Memory & Gemini page

- The **bottom bar** is six slots, **Chat, Today, Structure, Wake, Journal, Settings**: Structure (`para`, [31](31-routines-para-and-goal-horizons.md) 2.2) is a place beside Today. The chat's three dots are unchanged. `BottomBarGuardTest` and `SettingsLayoutGuardTest` (its list of tab screens) were updated for it; `StructureScreenGuardTest` pins the new order.
- **Settings, Memory & Gemini** gained one row in its first group, "Your structure", which opens the Structure tab. The Settings page itself (Every day, Right now and the pages by task) is unchanged, and the section "Reviews and planning" of the 31 design is not built.
- **31/3 planning settings are on Plan ahead, not in Settings.** The daily load cap (weekday and weekend) and one switch per suggestion rule are the **Planning** group at the bottom of the Plan ahead screen ([31](31-routines-para-and-goal-horizons.md) 3.2 and 3.4), because they only matter there; the Settings tree, "Every day" and the chat's three dots are unchanged (`SettingsLayoutGuardTest` passes as it was). The section "Reviews and planning" of the 31 design is still not built (the weekly, monthly and yearly review settings are 6.4F); when it is, the cap and the switches can move into it.
