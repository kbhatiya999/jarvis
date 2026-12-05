# 27. Waking active mode from a routine or automation: what works, why it fails, and the fixes

This page is the handover for one investigation and the plan that follows from it. The findings below are current (2026-12-02); the fixes are **future drafts** (`27/x.yF`) except 3.1 and Step 4, which the owner asked for and which are built (the findings below were written before them, so `app/RoutineScreen.kt` there means the earlier screen), not built, and are not to be built without the owner's word (see [AGENTS.md](../../AGENTS.md)). When the owner approves one, it drops the `F`, gets a real number in a plan and a `> IN PROGRESS` placeholder before any code.

Nothing was changed on the phone and no intent, tap or install was sent to it: the evidence is read-only (`dumpsys`, `logcat -d`, `cmd appops get`) plus the code.

## Findings (read 2026-12-02)

### The phone

Pixel 10 Pro Fold (`ro.product.model`), Android 17 (`ro.build.version.release` 17, SDK 37), manufacturer Google. It is **not a Samsung**: Samsung Modes and Routines, Samsung app sleeping and "Never sleeping apps" do not apply to this phone. Installed build `1.0.4-dev+bc3fdbc.dirty`, installed 2026-12-02 08:00 (not debuggable, so `run-as` fails: "package not debuggable"; the app's own log file cannot be read from here). Google Home, the Google app and Gemini are installed. No Tasker, MacroDroid or Samsung Routines package is installed.

### Every way in from outside the app

| Entry | Manifest | Exact trigger | What the code does |
|---|---|---|---|
| `RoutineListener` (notification listener) | exported, `BIND_NOTIFICATION_LISTENER_SERVICE`, action `android.service.notification.NotificationListenerService` | a notification whose text matches `RoutineTrigger` ("Hey Jarvis", or "Jarvis" plus "wake up") **from a Google package** (`com.google.*`, Home, the Google app, Gemini) | cancels the notification, de-duplicates for 5 s, then `ActiveModeService.wake(fromRoutine = true)` **only if the service is already running**, else logs "Active mode is off: nothing to wake" and does nothing (`app/RoutineListener.kt` lines 52 to 55) |
| `TalkActivity` ("Jarvis Talk") | exported, `MAIN` + `LAUNCHER`, `Theme.NoDisplay`, `showWhenLocked`, `noHistory`, empty `taskAffinity` | opening the launcher entry "Jarvis Talk" (Assistant or Gemini "open Jarvis Talk"; an "open app" action) ; optional extra `context` | service running: `ActiveModeService.talk` (starts a talk, "Yes, Sir?"). Not running and no `context`: opens `MainActivity` with extra `talk`, which only works once that activity is resumed (not on the lock screen: `MainActivity` has no `showWhenLocked`). Not running with `context` and active mode enabled: tries `ActiveModeService.start` (the one place that recovers) |
| `TalkTileService` (Quick Settings tile) | exported, `BIND_QUICK_SETTINGS_TILE`, action `android.service.quicksettings.action.QS_TILE` | tap on the tile | running: `ActiveModeService.talk`; else unlock, open `MainActivity` with `talk` |
| `JarvisAssistantService` and session service | exported, `BIND_VOICE_INTERACTION`, enabled by `@bool/assistant_app`, `assistant.xml` (`supportsAssist`, `supportsLaunchVoiceAssistFromKeyguard`) | power-button hold or corner swipe when Jarvis is the chosen Digital assistant | see `app/JarvisAssistant.kt`; not part of this investigation beyond noting it is the only path the OS itself keeps bound |
| `ShareReceiverActivity` | exported, `SEND` `text/plain` | share sheet | keeps text; does not wake |
| `OAuthRedirectActivity` | exported, `VIEW` on `com.kbhatiya999.jarvis://oauth` | Aura sign-in return | does not wake |
| `MainActivity` | exported, `LAUNCHER` | opening the app | `onResume` restarts the service if `activeEnabled` and the mic is allowed (`app/MainActivity.kt` line 186); extra `talk` starts a talk |
| `AgentRearmReceiver` | exported, `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET`, `TIMEZONE_CHANGED` | boot, update, clock | re-arms the agent's alarms only; **does not start active mode** |
| `ActiveModeService` | **`exported="false"`** | its own actions (`WAKE`, `TALK`, `SLEEP`, `STOP`, ...) | reachable only from inside the app, from its notification's PendingIntents (all `FLAG_IMMUTABLE`) and the Wake button |
| `WakeReplyReceiver`, `AgentAlarmReceiver`, `GeminiCopyActivity` | not exported | notification actions, alarms | not entry points for outsiders |

Not present anywhere: `shortcuts.xml` (no app shortcuts, static or dynamic), `actions.xml` or any App Actions capability, a home-screen widget, a `VIEW` deep link that wakes (the only deep link is `oauth`), any exported receiver or activity with a wake action. the xml resources hold `app_watcher`, `assistant`, `backup_rules`, `data_extraction_rules`, `gemini_account_watcher`, `log_paths` only.

So the app supports exactly these outside triggers: **a Google Home routine that posts a notification**, **"Hey Google, open Jarvis Talk"**, **the Quick Settings tile**, **the assistant slot**, and the offline "Jarvis" phrase. It does **not** support Tasker or MacroDroid ("Send Intent" to a service or receiver has nothing exported to hit), Samsung Modes and Routines, a Home screen shortcut, a deep link, or "Hey Google, talk to Jarvis" through App Actions.

### The setup the app tells the owner to make

`app/RoutineScreen.kt` (Settings, Jarvis, Advanced, "Google Home routine"): allow Notification access; make a Google Home automation named "Hey Jarvis", starter "Hey Google" with the same phrase, action Notify with the same phrase; save; lock the phone and say it. It warns "Active mode is off, so the routine has nothing to wake" only while that screen is open. `Settings, Help, Self-check` (`app/SelfCheck.kt`) shows microphone, "Active mode is running", notification access (and whether the system still has it connected), battery optimisation, assistant role, Gemini or Assistant, Google Home. This matches the code. What it does not say: the service must have been started with the app in front **since the last reboot, install or kill**.

### The phone's state right now (healthy)

- `ActiveModeService` is a running foreground service, type `0x80` (microphone), started at `uidState: TOP` (`PROC_STATE_TOP`, reason it was allowed: the app was in front), 32 minutes before the check (the app open after the 08:00 install). `RECORD_AUDIO` is granted (op mode `foreground`, correct for a foreground service started while visible).
- `RoutineListener` is in `enabled_notification_listeners`, bound, and has a live `ServiceRecord`. `AppWatcher` and `GeminiAccountWatcher` also run.
- Battery: standby bucket 5 (exempted), the package is in the user's `deviceidle whitelist`. Doze and Adaptive Battery are not the cause here.
- `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` granted.

### The logs: no wake attempt can be read

`adb logcat -d` holds only about the last 15 minutes of the main buffer on this phone (its first line is from 08:31), and the app's own `Jarvis*` tags (`JarvisRoutine`, `JarvisActive`) do not appear in it at all, so **there is no wake attempt, error, `ForegroundServiceStartNotAllowedException` or "Background activity start" line to show**. The app's rolling log file (Settings, Logs, Share) is the only record and is not readable over adb on a release build. The owner should do one test and share that log (see 27/3.1F). What the code would log: `Notification from <package>: matches` or `no match` (a routine arrived), `Routine trigger from <package>`, `routine wake: waiting for Google to finish`, `wake attempt (routine): ...`, `wake skipped: <reason>`, `Active mode is off: nothing to wake`, `Cannot start active mode`.

### Android restrictions, each checked against the code

| Restriction | Verdict |
|---|---|
| Background activity start (Android 10+, tightened in 15 and later) | The wake path never starts an activity from the background (`RoutineListener` only calls `startService`). `TalkActivity` starts `MainActivity` from a foreground (visible) caller: allowed, but behind the lock screen nothing shows (no `showWhenLocked`) and the talk waits for unlock. |
| Foreground service start from the background (Android 12+, `ForegroundServiceStartNotAllowedException`) | **The core limit.** `ActiveModeService.start` calls `startForegroundService` (`app/ActiveModeService.kt` line 845) and is called only from `MainActivity.onResume` and from the app's switches. From `RoutineListener`, `BOOT_COMPLETED` or `MY_PACKAGE_REPLACED` it would be refused. Nothing in the code tries it, so a stopped service stays stopped. |
| FGS type `microphone` while-in-use (Android 14+) | A microphone service started from the background gets no mic (and a `SecurityException` at `startForeground`). The service's `onCreate` catches this (line 140) and then **sets `activeEnabled = false` and stops itself**, so one failed background start switches the owner's setting off for good. `START_NOT_STICKY` (line 393) is deliberate for the same reason, so a system restart never brings it back. |
| `exported` and permissions | `ActiveModeService` is not exported (nothing outside can wake it directly). The notification listener and tile have the right bind permissions. The exported `AgentRearmReceiver` takes only system broadcasts. |
| `PendingIntent` mutability | All `FLAG_IMMUTABLE`: fine. |
| Battery optimisation and Doze | Exempted and allow-listed on this phone: fine. |
| Lock screen | The routine path needs no activity. `TalkActivity` has `showWhenLocked`. `MainActivity` has none. |
| Samsung app sleeping | Not applicable: this is a Pixel. |
| Microphone held by Google (not asked, but relevant) | Right after "Hey Google" the Assistant or Gemini may still hold the audio or the mic. `ActiveModeService.wakeAfterGoogle` waits up to a limit for it to be quiet, then wakes anyway. If Google still holds the mic, Android may silence Jarvis's capture for that moment. Unverified on the phone. |

### Diagnosis

**Most likely trigger the owner uses:** the Google Home routine ("Hey Google, hey Jarvis" starting a Notify action), because it is the only home or routine automation the app and its Settings screen describe, and "Samsung or Tasker style" triggers have no entry point at all. If the owner instead uses a Samsung, Tasker or MacroDroid style intent, a shortcut or a deep link, it fails for the plain reason that **nothing is exported to receive it** (see the table).

**Exact failure point (by code, not by a log line):** `app/RoutineListener.kt` line 54 to 55. The wake is dropped silently whenever `ActiveModeService` is not running, and the service is not running after any of these: a reboot, a reinstall (the dev build on the phone was installed at 08:00 today, so every `tilt:install` stops it), the process being killed, force stop, or a failed background start that cleared `activeEnabled`. The only way back is opening the app (`MainActivity.onResume`), and the routine itself can never do that, because Android forbids a background-started microphone service. The owner sees nothing: no sound, no notification, only a log line.

**Root cause:** the whole wake design assumes the microphone foreground service is already alive, but only a visible app can start it (Android 12 and 14 rules), nothing keeps it alive across reboots and installs, and the routine path has no fallback and no feedback when it is not.

**Second candidates, to rule out with one log (27/3.1F):** the routine notification not coming from a package in the Google list (then only "Ignoring a ... notification" is logged, and only if the text matched); the notification text not matching `RoutineTrigger`; Gemini not allowed to run Home routines on the lock screen; Google still holding the mic during the wake.

## Step 1: make a missed wake loud and recoverable (no new permissions)

### 1.1 Say so when a routine wake finds active mode off
`RoutineListener`, on a `WakeOutcome.ACTIVE_OFF` routine wake, calls `ActiveModeService.notifyAsleep` instead of logging "Active mode is off: nothing to wake" and dropping it. That posts a high-priority notification on its own channel `wake_missed` ("Jarvis could not wake"; id 4301, request code 51, gone after 10 minutes): "Jarvis was asleep. Active mode had stopped, so the routine could not wake it. Tap to wake Jarvis and talk." (or "Jarvis is not listening" when the owner had switched active mode off). Its tap opens `TalkActivity`; a notification tap is allowed to start a microphone service, so the tap does what the routine could not (1.2). On the lock screen Android asks to unlock first, since `TalkActivity` has no `showWhenLocked`. The text is `AsleepWake.note` (shared); the log line is `routine wake found active mode stopped: posted "…"` (tag `Active`, warn), and the wake log (3.1) says "Active mode was off: asked you to tap to wake".

Tests: `AsleepWakeTest.theAsleepNotificationSaysWhyAndWhatATapDoes`, `theRoutineListenerPostsTheNotificationInsteadOfDroppingTheWake`. Not tried on the phone yet.

### 1.2 `TalkActivity` starts the service when it is in front
`TalkActivity` decides with `AsleepWake.talkOpen(running, activeEnabled, micGranted)` (shared): `TALK` when the service runs; `START_THEN_TALK` when active mode is on, the mic is allowed and the service is stopped (before, only a talk with a `context` extra did this; the plain "Hey Google, open Jarvis Talk", any "open app" automation and the 1.1 tap now do too); `OPEN_APP` otherwise, and also when `ActiveModeService.start` is refused. It logs `Jarvis Talk opened: talk | start_then_talk | open_app` (tag `Talk`).

Tests: `AsleepWakeTest.jarvisTalkStartsAStoppedServiceWhenActiveModeIsOn`, `jarvisTalkUsesTheRuleAndFallsBackWhenTheStartIsRefused`. Not tried on the phone yet.

### 1.3 A failed background start must not switch active mode off
`ActiveModeService.onCreate` no longer sets `activeEnabled = false` when `startForeground` throws: it records the time (`noteStartFailed`, prefs file `jarvis_active_state`, key `start_failed_at`) and stops, so the owner's choice stays and the next visible moment (the app's `onResume`, Jarvis Talk, the 1.1 tap) starts it again. A successful start clears the time. `ActiveModeService.start` now catches a refused `startForegroundService` (`ForegroundServiceStartNotAllowedException` or anything else), records it and returns false instead of crashing; `TalkActivity` uses the result. The Self-check and routine page line "Active mode is running", when red, adds "Android last refused to start it at <time>: opening Jarvis starts it again" (`ActiveModeService.lastStartFailedAt`). The owner's own off (the switch, "turn it off", the notification's Turn off) still clears it.

Tests: `AsleepWakeTest.aRefusedStartKeepsTheOwnersChoice`; `RoutineWakeGuardTest` follows `serviceCheck(c)`. Not tried on the phone yet.

## Step 2: more ways in

### 2.1F An exported wake activity with a documented action
> FUTURE DRAFT

Not built. A `WakeActivity` (`Theme.NoDisplay`, `showWhenLocked`, `noHistory`, `excludeFromRecents`, exported) with the action `com.kbhatiya999.jarvis.action.WAKE` and a `VIEW` deep link `jarvis://wake`, doing what 1.2 does and then `ActiveModeService.wake`. Tasker ("Send Intent", target Activity), MacroDroid, Samsung Routines and Bixby Routines "Open app" or "Run intent", a launcher shortcut and `adb` can all start it. An activity is the right shape because a background broadcast or service cannot start the microphone service, while a started activity can. Guard against abuse: it only wakes, never takes an argument that changes behaviour, and ignores repeats inside 5 s.

### 2.2F Static app shortcuts
> FUTURE DRAFT

Not built. a `shortcuts.xml` resource on `MainActivity` with "Talk to Jarvis" and "Wake Jarvis" pointing at 2.1F's activity (long-press the icon, pin to the home screen, and a routine app can pick them). Handover 04 lists them when built.

### 2.3F An exported wake receiver guarded by a token
> FUTURE DRAFT

Not built, and lower value than 2.1F: a broadcast receiver cannot start the microphone service from the background, so it would work only while the service is already running (the same limit as the listener today). If built: exported, requires an extra `token` equal to a random per-install value shown in Settings, so only the owner's automation can use it. Prefer 2.1F.

### 2.4F App Actions or a Gemini extension
> FUTURE DRAFT

Not built. `actions.xml` with a built-in intent for "open a feature of this app" to make "Hey Google, talk to Jarvis" work. Low priority: Gemini does not open apps while locked (see the comment in `app/TalkActivity.kt`), which is why the routine exists.

## Step 3: tell the owner, and see what happens

### 3.1 Wake attempts in a log the owner can read
Done (27/4.1 to 4.3). The routine path keeps the last 20 wake attempts: when, which app posted (Google Home, the Google app, Gemini or another package), the outcome and, for a refusal, the reason. The page "Wake from a Home routine" shows them. Not built from the old draft: a "Last wake" line in Self-check, and writing a line from `TalkActivity` and the tile (they are not the routine path). Today's logcat still keeps only minutes, so this list is the record after the fact.

### 3.2F Keep active mode alive better, and say how it died
> FUTURE DRAFT

Not built. `ActiveModeService.onDestroy` records why it ended (stopped by the owner, stopped by the system, reinstall) and `onTaskRemoved` does not stop it. A `MY_PACKAGE_REPLACED` and `BOOT_COMPLETED` branch in `AgentRearmReceiver` posts "Open Jarvis once to wake it" because it cannot start the service itself. `tilt:install` could finish by opening the app on the phone (a developer step, not an app change, and the owner's call because it touches the live phone). Also: when Jarvis is the assistant app (`JarvisAssistantService`, which the system keeps bound), try the microphone start from there and keep it only if it works on the phone; unverified.

## Step 4: a "Wake from a Home routine" page under Active mode (owner's request 2026-12-02: "check home automation is set properly... separate settings for this under Jarvis Active mode")

### 4.1 The pure rules and the wake log (shared)
Done. `RoutineTrigger` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/RoutineTrigger.kt`) now holds the Google package list and `isGoogle(package)` (moved out of `RoutineListener`, same rule: the three apps and any `com.google.*`), `LEGACY_PHRASE`, `listensFor()` (the sentence the page shows) and `homeSteps()` (the Google Home steps, built from `PHRASE`). `RoutineWake` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/RoutineWake.kt`): `classify(package, text, running)` gives one of `WakeOutcome` (`WOKE`, `ACTIVE_OFF`, `NO_MATCH`, `NOT_GOOGLE`, plus `SKIPPED` which only the service sets), `worthLogging` (a mismatch is logged only from Google Home, the Google app or Gemini, so the list is not flooded by Calendar or Photos), `sourceName`. `RoutineWakeLog`: keeps 20 newest first, counts repeated mismatches from one app within a minute on one line (`x4`), and has a one-line-per-attempt text form (`time|package|OUTCOME|count|detail`). Tests: `RoutineWakeTest` (six).

### 4.2 The listener and the service write the log
Done. `RoutineListener.onNotificationPosted` calls `RoutineWake.classify`, writes the outcome through `RoutineWakeStore` (`app/RoutineWakeStore.kt`; its own prefs file `jarvis_routine_wake`, key `log`, no existing key touched; not backed up, the backup rules exclude all shared preferences) and wakes only for `WOKE`. It never stores the notification's text. `ActiveModeService.wakePhrase` adds one line: a routine wake it refuses ("voice chat is open", "in a call", "no API key") is recorded as `SKIPPED` with that reason. Behaviour is otherwise unchanged (same 5 s de-duplication, same log lines). Test: `RoutineWakeGuardTest`.

### 4.3 The page
Done. `RoutineScreen` (screen `routine`, `RoutineScreen.kt`) is "Wake from a Home routine". It is opened by a row under the listening mode on Talking & voice (24/4.1), which shows "Ready" or "Fix" from the same checks; the old row "Wake from the lock screen" in the voice group was moved, not copied, and there was no routine toggle or phrase setting to move (none existed; no stored key changed). The page, top to bottom: **What this phone needs**, five live lines refreshed every second (`SelfCheck.routineChecks`): Notification access (button opens the listener's detail page), Listener connected (the system has bound it; same button), Active mode is running (button "Turn on" uses the same switch as the chat bar and asks for the microphone first), Battery optimisation off (opens the battery page), Microphone permission (opens app info); each shows a green "OK" or red "Fix" chip. Then the "Greyed out? Allow restricted settings" help while access is off, **Set it up in Google Home, once** (a copy block with the phrase and the seven steps from `RoutineTrigger.homeSteps()`, then `listensFor()`), and **Last wake attempts** (time, app, outcome; "Clear this list"). Tests: `RoutineWakeGuardTest` (the page never types the phrase, it uses the constants; the five lines; the row's place).

### 4.4 The other handover pages
Done. [24](24-settings-redesign.md) (4.1 section and its screen row), [04](04-android-app.md) (the screen, the listener row, the section) and the README row.

## Phone-side settings the owner can set now

Exact click paths on the Pixel (Android 17). None of them fixes a stopped service, but they remove the other causes.

1. **Keep active mode on after every install or reboot:** open Jarvis once; the chat's three-dots menu, Active mode (or the Wake button, which turns it on). Check `Settings, Help, Self-check`: "Active mode is running" must be green.
2. **Notification access:** Settings, Notifications, Device and app notifications (or Apps, Special app access, Notification read, reply and control), Jarvis on. If greyed out: Settings, Apps, Jarvis, three dots, "Allow restricted settings", then try again. Self-check must show "On and connected".
3. **Battery:** Settings, Apps, Jarvis, App battery usage, Unrestricted. (Already exempted on this phone.)
4. **Gemini and Home:** in Gemini, Settings, Connected apps or Extensions, Google Home on; Settings, Lock screen access ("Use Gemini on lock screen" or "Personal results on lock screen") on, or the routine will not run while locked. In Google Home, Automations, the "Hey Jarvis" routine, check the starter is "Hey Google" with the exact phrase, and the action is Notify to **this phone** with the text "Hey Jarvis".
5. **Do a test:** unlock, open Jarvis, confirm Self-check; lock the phone; say "Hey Google, hey Jarvis"; then Settings, Logs, Share and send the log, or read it in the app. Look for `Notification from`, `Routine trigger` and `wake attempt`.

## Ranking

1. 1.1, 1.2 and 1.3 (built 2026-12-02): they turn a silent loss into a visible one-tap recovery, and make "open Jarvis Talk" self-starting. Small, no new permission.
2. 3.1 (built): needed to confirm which of the second candidates is real.
3. 2.1F and 2.2F: the only way Tasker, Samsung, shortcut or intent style automations can work at all.
4. 3.2F, 2.3F, 2.4F: later.

## Added by page [30](30-speak-policy-and-graph-contract.md) 30/5.2
A routine wake opens through `Memory.routineOpening()` (called by `ActiveModeService.wakePhrase` when the wake is forced): what Jarvis had just raised counts as answered, and the first one of the day opens with the morning brief (at most 3 things; the items it mentions are marked answered, so none is raised again; it also uses up the day's unlock brief). A second routine wake the same day opens as before. No model request is made for the opening.

## What is not verified

Everything about what happens when the routine fires: no log of a wake attempt was available, and no intent or tap was sent to the phone. The statement that the service is the cause is from the code and the Android rules; the phone's current state (service running, listener bound) shows the setup is correct when the app has been opened since the install. The assistant-role exemption in 3.2F and the effect of Google holding the mic are untested.
