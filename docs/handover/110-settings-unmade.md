# 110 Settings unmade and redrawn

Owner, 2026-12-22: nothing is protected from unmaking by past rules; where the five reviewers (UX, GTD, PARA, wellbeing, product owner) agreed, build it, and make the UX modern. Decisions: D-107 (declutter), D-108 (two defaults), D-110 (no past rule protects a setting). Reviewers' vetoes that stay as design rules: Pause and Help on the landing; no persona gold on Pause or Settings toggles; content-sized buttons, never full width; inbox-wall always true and send-unreadable always false, shown as plain lines; Calendar and Tickler delivery never depend on a setting; no "None" or "No limit" on interruptions; no folds or "Advanced" list hiding rows.

### 1.1 Fixed defaults: the options that should simply be defaults are gone, cited as 110/1.1

The options a person should never need are removed from Settings and fixed in `MemorySettings` and `ActiveMode`; an old stored value is ignored. Fixed: listen time 20 s, "Say Jarvis" interrupts (never off), chimes on, voice vocabulary on, the batch window and size, neglect threshold, ready lead, the three brief cooldowns, suggestions on, review rituals on (no toggle), the Skills layout on, read-reply off, speak-for-me off, the morning snapshot automatic, handover batch 100, search mode auto, offload-first on, changes-ready on, auto-ranking on, Stage sound/ambient/reveal speed, and the GIF folder controls. `inboxWall` (true) and `geminiSendUnreadable` (false) have no switch; the Gemini automation screen states each as one plain line. The experimental "switch the Gemini app's account" flag and its pre-flight target are gone: the helper switches whenever an expected email differs (the wake test and 109 rely on it). The "Custom model entry" row is gone (a model id is added inside Models later).

Traps: a few settings are plain in-memory fields (`inboxWall`, `offloadFirst`, `autoRanking`, `voiceFromUrgency`, `handoverBatchSize`, `changesReadyNotice`, `geminiSkillsUiV2`, `voiceVocabulary`, `setSuggestOff`, `setReviewOff`, `setBriefCooldownMinutes`) only so a test can assign them; nothing stores or offers them. Tests that tested the removed switches were deleted (the wall-off paths are not reachable in the app). The old "reset limits to none" migration (`resetLimitsOnce`) no longer writes anything: it wrote keys that make a new install look like an old one. Pre-existing uncommitted test edits were mixed with these, so every test file touched here is worth a glance in review.

### 1.2 Merged settings: Listening, My day, How much may Jarvis start, Speak aloud, cited as 110/1.2

`SettingsMerged` (core-coach, `SettingsMergedTest`) holds the numbers; `MergedChoices` (shared) reads and stores them. **How much may Jarvis start** (Rarely, Sometimes, Often; no none, no no-limit) replaces wait-between-talks, daily limit, interruptions a day, ask per day and ask per go: `ActiveMode.cooldownSeconds`, `dailyCap`, `speakBudget`, `askPerDay`, `askPerGo` are derived from it. **Speak aloud** (Notifications only, Headphones only, Anywhere) replaces speak on calls, speak while locked, out loud without headphones and "speak aloud for"; a call always waits (`speakOnCalls` is false). **My day** is one quiet stretch plus "usually free from"; sleep hours, the evening wrap (three hours before quiet starts) and the ask hours are derived from it. **Listening** (Off/Active/Hyper) is the old Active mode row, and the wake-mode row is gone (wake follows it).

An install that already had any old value keeps today's behaviour (the nearest level: no old limit means Often, speaker and locked on means Anywhere), so nothing changes for it silently. A new install starts at Rarely and Headphones only; these two defaults are the reviewers' recommendation and still need the owner's confirmation (D-108, Leaning). Today's old defaults were no limit at all, so Rarely is a real first limit. Ask windows that Gemini sets by voice are no longer the fallback numbers: the fallback is now derived from the pace and My day.

### 1.3 "Notifications only" holds every unasked voice, cited as 110/1.3

The choice was only reaching the planner through "speaker off and no headphones", so with headphones on Jarvis still spoke, and reminders
and incoming messages never looked at it. `SpeakAloud.aloudAtAll` is now checked in `ActiveModeService.cantSpeak` (reminders and every talk
the agent asks for that reaches it; reminders and proactive talks are already refused earlier by 86/2.1), `allowedNow` (app opened, incoming message), `startTalkFromBackground`
(service not running; it now also respects a requested quiet, 92/3.34) and `AndroidProactive.senses`. A talk you start with Talk is still
answered aloud. **Test:** `NotificationsOnlyGuardTest`.

### 2.1 The new Settings landing and its screens, cited as 110/2.1

Settings is: search; "Needs your attention" only when a setup step expired; **Stop everything now** (`PauseRow`: Payment mode, its state said plainly, a content-sized button, no persona colour); then six rows: Memory & data, Gemini & accounts, Quiet & voice, Phone & privacy, Help, More. The screens are in `SettingsHubs.kt` (`MemoryDataScreen`, `GeminiAccountsHubScreen`, `PhonePrivacyScreen`, `MoreSettingsScreen` with `LookPersonaScreen`, `ModelsKeysScreen`, `DiagnosticsScreen`); Quiet & voice is the former Proactive screen (route `jarvis`, `SpeakUpScreen`) with the three merged choices on top and links to Voice, the Google Home wake and the last-7-days page. No Every day list, no Advanced fold, no seven groups on the landing; every row says in one line what is behind it. The search index (`SettingsSearchResults`) lists every route.

Not done: the catch-up of due Calendar and Tickler items after Payment mode (110/4.1F, a draft); the crisis path on Help (it needs the helper and number from the owner); the "Needs attention" block does not yet show the Payment-mode count; the old guard tests that fixed the seven-group layout were rewritten for this layout. Not checked on the phone.

### 3.1 Stealth removed, cited as 110/3.1

Stealth mode (D-063) is unmade; Payment mode (107) replaces it. Removed: the `stealthMode` setting and its stored key, the title and notification masking (`StealthMask`, `stealthScrub`, `maskedTitle`, the platform's `stealth` flag and watcher), the top-bar eye pill, the Settings block, the theme override, the persona art and sound hiding in the stage, and the `stealth` parameters of `SpeakPolicy`, `StageKit`, `StageMorph`, the day and queue ops and about 40 screens (`safe(title)` at 59 call sites is now the title itself). Titles and notification text are never masked any more. Requirements §12 was deleted; `76/...` no longer names the mask file. Traps: a payment app is still protected by Payment mode only, which stops the listening, the speaking, the notices and the screen reading (the Accessibility service itself stays on: D-030); the notification text of a calendar alarm is the real title.

### 4.1F Catch-up of due Calendar and Tickler items after Payment mode, cited as 110/4.1F

> FUTURE DRAFT

Needs building: while Payment mode is on, due items must be kept and shown once at the end as a dismissible catch-up with a "Paused, N due items waiting" line on the landing. Not built; until it is, Payment mode silences Calendar alarms (107/1.1) and a due item can pass unseen. Reviewer (GTD) condition for Payment mode, not the owner's word yet.
