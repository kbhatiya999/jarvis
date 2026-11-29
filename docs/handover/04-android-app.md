# 4. The Android app (`app/`)

All files are in `app/src/main/java/com/kbhatiya999/jarvis/` (written `app/` below). Assets: `app/src/main/assets/themes/*.json` (shipped skins). Compose throughout; no Material icon library (icons are `ImageVector`s from SVG path strings in `UiKit.kt`).

## 1. Navigation

- `JarvisViewModel.screen` is a **string** (null = the chat). `go(tab)` jumps to a top-level place (null chat, `"today"`, `"settings"`) and clears the back stack; `open(next, from)` pushes; `closeScreen()` pops. `MainActivity` maps the string to a composable.
- `BottomBar` (in `UiKit.kt`) is one row of five: **Chat, Today, Wake, Journal, Settings**. Wake, the round button in the middle, is not a tab: it wakes Jarvis up from any screen and goes nowhere (`app/WakeButton.kt`). The other four are tabs; `go(tab)` jumps to them. See [09](09-journal-today-screens.md) 3.1 and 3.6.
- Screen strings and files: `today`/`mind` -> `TodayScreen`; `journal` -> `JournalScreen`; `settings` -> `SettingsScreen`; `essentials`, `essentials-edit` -> `SettingControls.kt`; `jarvis`/`active` -> `JarvisScreen`; `routine` -> `RoutineScreen`; `appearance` -> `AppearanceScreen`; `models`/`accounts` -> `ModelsScreen`; `models-allowed`; `memory` -> `MemoryPageScreen` (hub) with `memory-login`, `memory-export`, `memory-convert` (`ConvertScreen`) in `MemoryScreen.kt`; `gemini-app` -> `GeminiAppScreen`; `google-account` -> `GoogleAccountScreen` ("Google users"); `people`, `help`, `contacts`, `languages`, `check` (`CheckScreen`/`SelfCheck`), `logs`, `calls` (the Model calls inspector), `setup` (`SetupScreen`, steps from `SetupGuide`).
- Settings = Essentials on top (the few the person chose) then six pages: Jarvis, Models & keys, Memory, Gemini app, People & language, Help.

## 2. The chat (`ChatScreen.kt`)

A `TopBarFrame` band: title and live status line ("Working on it... N s", from `Memory.working`), a Stop button while a request runs, then **three round icons** (search on the Jarvis tab, active mode, quiet: `SearchIconButton`, `ActiveIconButton`, `QuietIconButton`), then the three dots (`OverflowMenu`: Essential settings, Next look around, Hide setup reminder). Below: the Jarvis/People tabs, status chips only when something needs attention (memory not ready, a failing key), the **`GeminiBar`** (what waits for Gemini, "Copy and open Gemini"), the setup strip. The conversation is a `LazyColumn` of folded entries; a `HandOffCard` ("Offload this to Gemini", one tap copies the whole tray and opens Gemini) appears for offloaded requests. The composer has a **Gemini** button beside Send (Primary when offload-first is on), the mic Talk/Stop button, and a confirm dialog for bulk deletes (`vm.pendingConfirm`).

`JarvisViewModel.sendText` sends typed text; `toggleVoice`/`talkNow` start the voice session; `askGeminiNow` (copy+open straight away); `stopAsking` -> `Memory.cancelAsk`.

## 3. The UI kit (`UiKit.kt`) and its rules

One place for every control. Components: `AppButton(text, ButtonKind Primary|Secondary|Text|Danger|Done)`, `ChoiceChip`, `PrefChoice`, `WebButton`, `AppCard`/`InfoCard` (`CardTone.Plain|Highlight`), `CopyBlock`, `Group`, `PrefRow`, `PrefSwitch(..., locked)`, `ProviderTabs`, `Hint`, `SectionLabel`, `TopBarFrame`, `Page`, `OverflowMenu`/`MenuItem`, `IconAction` (+`IconTone`), the three bar icon buttons, `CodeDialog`, `BottomBar`, `TickBox`, `MessageBar` (the chat's and Today's bar; defaults are the chat's `sendText` and `askGeminiNow`), `Page(..., bottom)` (a slot under the scrolling content), `GeminiLink`, `QuietMenu`. `Ui` holds the colour **roles** (Background, Surface, Surface2, Line, Text, Muted, Accent, OnAccent, Ok/OkBg, Warn/WarnBg, Bad/BadBg, Highlight, Secondary/OnSecondary, Quiet/OnQuiet, OnOk, OnBad, Chart(i)).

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

## 4. Themes

`core/theme/ThemeSpec.kt` (shared): `ThemeSpec`, `ThemeParser` (JSON, a custom theme leaves out what its base gives), `Themes` (`LIGHT` is the white default, `DARK`, `SYSTEM`). `app/Theme.kt`: `Palette(spec)` turns tokens into Compose colours (the only place a colour number becomes a `Color`), `ThemeStore` (shipped skins from assets, custom ones saved, `Ui.palette` set on apply). `AppearanceScreen` picks/imports. `ThemeTest` checks contrast and completeness.

## 5. Essentials (`SettingControls.kt`)

`SettingCatalog` is a list of `SettingEntry(id, group, title, place, content)`; `SettingRow(id)` draws one; `EssentialsStore` (prefs `jarvis_essentials`) keeps which ids are shown, `DEFAULT = offload-first, active-mode, reach-me, quiet-hours, interrupt, gemini-in-browser`. The locked "Run everything on this phone" entry (`run-on-phone`) shows a code dialog (`CodeDialog`, `MemorySettings.unlockPower`).

## 6. Services, receivers, activities (manifest)

| Component | File | Does |
|---|---|---|
| `ActiveModeService` (foreground, microphone) | `ActiveModeService.kt` (~800 lines) | active mode: speaks up when an app opens or a wake says so, then listens; phrase listening; wake/sleep chimes; holds the mic so Talk works locked |
| `VoiceChatService` | `VoiceChatService.kt` | keeps a chat's voice session alive when the screen locks (foreground notification with Stop) |
| `AppWatcher` (accessibility service) | `AppWatcher.kt` | tells active mode which app came to the front |
| `RoutineListener` (notification listener) | `RoutineListener.kt` | sees the Google Home routine's "Hey Jarvis" notification (only from Google apps), removes it, wakes Jarvis |
| `TalkTileService`, `TalkActivity`, `JarvisAssistantService` (+session service) | | Quick Settings tile, "Hey Google, open Jarvis Talk", the digital-assistant slot |
| `AgentAlarmReceiver`, `AgentRearmReceiver` (boot, time change), `WakeReplyReceiver` (notification inline reply) | `AgentAndroid.kt`, `AndroidProactive.kt` | exact alarms; the `WakeWorker` (WorkManager) runs a wake |
| `RelayPollWorker` (WorkManager, every 15 min) | `Background.kt` | polls the relay, flushes the write queue, `refreshIfStale()` |
| `GeminiCopyActivity`, `OAuthRedirectActivity` | | the "Open Gemini" notification tap; the Aura OAuth redirect |
| `MainActivity` | `MainActivity.kt` | hosts Compose; in `onResume` polls the relay and calls `memory.onAppOpened()` (flush queue, refresh, retry deferred, check hand-offs, remind the tray) |

`OneJarvis.kt` makes only one Jarvis conversation run at a time (active mode vs the chat). Permissions: INTERNET, RECORD_AUDIO, MODIFY_AUDIO_SETTINGS, FOREGROUND_SERVICE(+_MICROPHONE), POST_NOTIFICATIONS, ACCESS_NETWORK_STATE, USE_EXACT_ALARM (+SCHEDULE_EXACT_ALARM up to API 32), RECEIVE_BOOT_COMPLETED, and the accessibility and notification-listener grants the user gives by hand.

## 7. Audio

- `MicHub.kt`: the one mic recording (16 kHz mono PCM) shared by a voice session and the phrase listener; echo cancel on; cheap plain reads while only the phrase listener runs.
- `AndroidAudio.kt`: mic via MicHub, speaker at 24 kHz; asks audio focus "may duck" so other audio dips while Jarvis speaks; plays as voice-communication audio while the call path is on.
- `CallPath.kt`: on the loudspeaker the mic would hear Jarvis and cut it off, so while the mic listens the phone is put in `MODE_IN_COMMUNICATION` on the speaker (not with headphones/Bluetooth or when another call has the mode); `CallPath.otherCall/modeBusy` are the only way to ask "is a call going?".
- `WakeListener.kt`: Vosk (offline, a one-time ~40 MB model download) hears the one word "Jarvis"; what follows is the voice model's to understand.
- `Chime.kt` wake/sleep sounds; `OtherAudioLog.kt` diagnostics.

## 8. Other app files

`GeminiHandOff.kt` (clipboard + open Gemini in the browser by default, `Settings > Gemini app`; a notification tap when the background may not open it), `AndroidProactive.kt` (what the phone senses; the talk notification), `KeyUi.kt` (key cards, Google user picker), `GoogleAccountScreen.kt`, `SetupScreen.kt` + `GeminiSteps.kt` (guided setup), `CheckScreen.kt`/`SelfCheck.kt` (a self-check of permissions and listeners), `CallsScreen.kt` (Model calls: prompt, size breakdown, share), `LogsScreen.kt`/`AppLog.kt` (rolling log file ~1 MB, level from Settings > Logs, shareable), `ExportFiles.kt`, `ContactsScreen.kt`, `LanguagesScreen.kt`.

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
- **Settings** is now: Essentials, **Accounts**, Jarvis, Models / Memory / Gemini app, People & language, Appearance, Help. **Accounts** (`AccountsScreen.kt`, screen `accounts`) gathers the Google users, the Gemini app's connector, skill and account check, the model keys, the memory login and your Jarvis address; also reached from the chat's three dots and from Essentials. "Models" has no Keys tab any more ([11](11-accounts-and-hyper-fix.md) 2.2 to 2.5).

- **Gemini bar** also has "Talk in Gemini Live"; the Gemini app page has "Fill Gemini for me" (`gemini-fill`); the share sheet has "Keep in Jarvis" (`ShareReceiverActivity`) ([11](11-accounts-and-hyper-fix.md) 3.1 to 3.6).
- **Setup** shows each part as one scrollable page with a status card on top and one Done; the sign-in's redirect returns to it and the database is checked at once ([11](11-accounts-and-hyper-fix.md) 4.1 to 4.3).
- **Gemini** is two round icons in the chat top bar next to search, active mode and quiet: a spark that opens an app-or-web menu (with a count while requests wait) and a sound-bars icon for Gemini Live; there is no banner ([11](11-accounts-and-hyper-fix.md) 6.1).
