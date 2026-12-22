# 107 Payment mode and the feature gate

Owner, 2026-12-21: unmake Stealth mode; have a Payment mode that does not block or use anything. When switching back to Active or Hyper mode, every disabled feature must come back, be voice operated, be set up by voice, and a gate must decide what may be turned on, asking for permission where one is needed.

107/1.1 (Payment mode) and 107/1.2 (the gate) are built; the rest are drafts. Do not build an F item without the owner's word.

Reviewed 2026-12-21 by the UX, wellbeing and product agents and a code read; their findings are folded in below, and the points where they disagree are under "Open questions".

### 1.1 Payment mode: Jarvis steps back completely, cited as 107/1.1

**Built 2026-12-21, tested by unit tests, lint and the build; not tried on a phone yet, and not with a payment app.**

- **State:** `MemorySettings.paymentMode`, `paymentUntilMs`, `paymentSavedListen`, `paymentOverPending`; the rules (timer choices 15 and 30, `+30 min`, expiry, what listening may come back) are `core/PaymentMode.kt` (`PaymentModeTest`). `AndroidPlatform.payment` is the cached flag (`AndroidPlatform.paymentOn(context)` for code with only a context, `setPaymentNow` set by the switch the moment it changes).
- **Switch:** `PaymentSwitch` (`enter(minutes)`, `exit(restore)`, `plusThirty`, `timerEnded`, `backOn`). Entering saves the listen mode, stops listening at once (`ActiveModeService.stop`), stops persona sound and cancels posted notifications. Reached from the arc (Jarvis sector, "Payment mode"), the top bar shield when it shows, a quiet "Payment mode on" chip, and the Quick Settings tile (`PaymentTileService`, no timer). `PaymentDialog` asks "Back on in 15 minutes, 30 minutes, or no timer" (no timer is the plain answer; no hidden default).
- **The one thing it posts:** its own silent ongoing notice with a countdown when a timer is set, and Exit and +30 min buttons (`PaymentReceiver`, not exported).
- **Timer end:** Payment mode ends; one silent notice says "Payment mode is over. Want me back?" with "Turn back on". Listening comes back only on that tap (or on Exit), and only through `SetupGate.gate`; if something is missing, listening stays off and a notice says which need. Proactive talks, reminders and hand-offs resume by themselves. A timer that ran out while the process was gone is settled when the app opens (`settleIfExpired`).
- **Pause checks (written by agy in three file groups, reviewed here):** listening (`MicHub.open` returns null, `WakeListener.start`, `ActiveModeService` start, wake, talk, onStartCommand and its unprompted speech and notices, `AndroidListenMode.set` refuses active and hyper with "Payment mode is on. Nothing changed.", `ActiveSwitch`, the three tiles go unavailable); posting (`AndroidProactive`, `CalendarAlarms`, `AgentAndroid` receivers, `A11yReminders`, `StageSound`, `FullScreenPersonaAlertActivity`, `AndroidPlatform.notify`, and `Memory.admit` returns a Drop "payment mode"); reading (`GeminiAccountWatcher` ignores events and does not read windows, `AppWatcher`, `RoutineListener` reads no notification text, `GoogleHomeRoutineSetupAutomator`, `GeminiHandOff` entry points return "Paused for payment mode.").
- **Decided by me, owner may change:** the Google routine is not an exit (nothing reads notifications while paused); the notice and the chip are the only on-screen signs.

Traps: Android does not let the app switch its Accessibility service off, so the service stays on and only ignores events; the tile enters with no timer; the saved listen mode only comes back if the gate says the microphone, notifications and (for hyper) battery are ready; the standing notice needs notification permission to show; an older `GeminiHandOff` caller in the shared code still records a pending hand-off when the phone side answers "Paused" (the hand-off is retried later). Not done here: voice tools to switch features back on (107/1.3F), Stealth removal (107/2.1F), the 44 dp icon fix.

Owner answers 2026-12-21: go ahead and build it; the timer is offered (15, 30 or none) and defaults to none; the Google routine is not an exit (only the switch, the tile and the notification). Built in this order: the shared state (`PaymentMode`, `MemorySettings.paymentMode`), the pause checks in three file groups, then the switch, tile and standing notice. Where the timer ends the mode, only *listening* waits for a yes; proactive talks, reminders and hand-offs resume by themselves.

Design:

One switch. Placement (UX review): the top bar is hidden while `BARE = true` in `LivingShell`, so a switch "where Stealth is" cannot be reached then. It goes in the top bar when that shows, **and** as an arc sector under Jarvis **and** as a Quick Settings tile. It is its own control, never merged into the three-state listen-mode icon. Look: an outlined shield with "PAY" when off, a filled neutral-steel shield when on (green is only for "go" and "open" buttons, red only for blockers). It also leaves a silent standing notification with "+30 min" and "Exit". While on, the listen-mode icon is dimmed and a tap on it asks "Exit Payment mode?". While on, Jarvis:

- listens to nothing: Active and Hyper mode stop (`ListenMode.OFF`), the wake listener and its wake lock are released;
- speaks and posts nothing of its own: no proactive talks, no nudges, no hand-offs to Gemini, no reminders;
- reads nothing from other apps: the accessibility service stays installed but ignores every event and inspects no window (`AppWatcher`, `GeminiAccountWatcher`);
- draws nothing over the screen (see `106/1.1`).

Android does not let an app switch its own Accessibility service off (D-030). Some banking apps check for any active accessibility service, so Payment mode also offers one tap to the Accessibility settings, and says plainly that "ignoring" is not "off".

Where the pause goes (code read; no "paused" check exists today, Stealth only masks): a cached flag like `AndroidPlatform.stealth`, with the watcher that already cancels notifications and stops audio on Stealth, as the template. Checks go at: `MicHub.open` (the only `AudioRecord` use), `ActiveModeService.start` and `onStartCommand` (and release the hyper wake lock), `WakeListener.start`, the top of `AndroidListenMode.set` and `ActiveSwitch`, `AndroidProactive.notify`, `CalendarAlarms.fire` and `rearm`, the agent alarm receivers, `A11yReminders.onAlarmFired` and `scheduleNext`, `platform.notify` and the other notice sites, `jarvis.memory.admit`, the first line of `GeminiAccountWatcher.onAccessibilityEvent` (plus `step` and `setActiveServiceInfo`), `AppWatcher`, the first line of `RoutineListener.onNotificationPosted` (it reads every app's notification text today), `GeminiHandOff.handOffImpl`, and each tile's `onClick`.

On entering, Payment mode saves what was on (listen mode, proactive, hand-off, routine wake) so that leaving can restore exactly that.

### 1.2 The feature gate: one rule for turning anything back on, cited as 107/1.2

Built 2026-12-21 (written by agy in a worktree, reviewed and tested here): `SetupGate.Feature`, `SetupGate.gate`, `SetupGate.gateAll` and `SetupGate.next` in `core/SetupGate.kt`, tested by `FeatureGateTest`. Nothing calls it yet; the callers are 107/1.1F and 107/1.3F. The speech model is not a `Need` yet, so Active mode's "speech model" requirement is still checked where it is today.

Extends `core/SetupGate.kt`. Each feature names what it needs, from the same `Need` list the Finish-setup page uses:

| Feature | Needs |
|---|---|
| Active mode (wake word) | Microphone, Notifications (its foreground notice), the speech model |
| Hyper mode | The above, plus Battery unrestricted |
| Proactive talks and nudges | Notifications |
| Background talks and hand-offs to Gemini | Accessibility |
| "Hey Google, hey Jarvis" wake | Notification access, Gemini or Google Assistant app, Google Home app |
| Accessibility reminders and standing notice | Notifications (silent in Payment mode) |
| Phone-to-Aura write queue, "What changed" card, setup pill | Nothing new; the queue is held, not lost, while Payment mode is on |

`gate(feature, facts)` answers either Ready or the list of missing `Need`s, in the order the setup page asks. Every way of turning a feature on goes through it: the top-bar switch, the tile, the voice tool `SET_LISTEN_MODE` (its host returns a reason today; it would return the gate's answer), and leaving Payment mode. The gate never turns a permission on by itself and never says "done" for something still missing.

### 1.3F Leaving Payment mode by voice, and setting up by voice, cited as 107/1.3F

> FUTURE DRAFT

- **Getting out when nothing listens.** In Payment mode Jarvis has no microphone, so the first move cannot be Jarvis's own voice. Ways out: the top-bar switch, the tile, or (owner to decide) the "Hey Google, hey Jarvis" routine, which uses Google's microphone and reaches Jarvis only as a notification.
- **After that, voice runs it.** "Jarvis, hyper mode" and "Jarvis, off" already work through `SET_LISTEN_MODE`; the other features get the same kind of tool (proactive on/off, hand-offs on/off) so each can be switched back on by voice.
- **Words (wellbeing review):** short, plain, 12 words or fewer. Entering: "Okay, I'm stepping back. Pay in peace. Back on in 15 minutes, 30, or not?" Leaving: "Welcome back. Want me to turn things on again?" Never "you forgot", never a count of time off. At the end of a timer one soft prompt, then wait; never switch on silently.
- **One step per turn, with "later".** "I need the microphone to listen. Shall I open the screen?" then "Tap Allow. I'll wait." If it stays off: "That one is still off, so I'll stay quiet. Nothing is wrong." A compact card above the strip shows `N of M`, the reason and a text-sized green "Open settings" and "Not now" (which keeps the feature off). Touching the screen cancels speech. The gate re-runs once on resume, with no polling.
- **When the gate says something is missing, Jarvis says so out loud:** what is missing, why in one short sentence (`Need.why`), and the next step. For a permission it opens the system screen (the intents the setup page already uses) and waits. When the phone comes back to Jarvis it re-reads the facts itself and carries on with the next missing item, or turns the feature on and says so.
- **What voice cannot do:** grant a permission. Android needs a touch on its own screens, and Accessibility can only be switched on by the person (D-030). Jarvis guides; the person taps.
- **Nothing half-on.** If something stays missing, the feature stays off and Jarvis says which one, rather than running with a part of it.

### 2.1F Stealth mode is unmade, cited as 107/2.1F

> FUTURE DRAFT

Wellbeing review: a person coaching on family stress may rely on hidden titles and notification text when someone at home glances at the screen. Proposed small replacement, no toggle: notifications and the lock screen always show only "Jarvis" and a neutral line, never topics or names, plus a one-tap "hide this screen" to the home screen. Payment mode also works as a cover (nothing shown, nothing spoken). Also needed: log D-063 and the Stealth rules in `docs/ui-design/requirements.md` (top bar, sections 12 and others) as superseded.

`MemorySettings.stealthMode` and the masking behind it run through about 78 files (titles, persona art, sound, notification text, `ActiveModeService`, `Tools`, `NowBriefOps`, `LivingDayOps`). Removal goes after Payment mode exists, a file at a time with the tests, then the top-bar Stealth button, the Privacy row, `docs/ui-design/requirements.md` and an ADR. The wellbeing advice to keep one plain privacy toggle is superseded by the owner's call.

### Build order (product review)

1. The gate (`SetupGate.gate`) with tests.
2. The Payment switch, saved state and restore, silent notices, the tile.
3. Voice tools for each feature.
4. Stealth removal, file by file with tests, then top bar, requirements page and ADR.

Side fixes the UX review found, not part of 107: `IconAction` is 40 dp (the page asks for 44), hyper mode uses the red tone (red is for blockers), and the In-Tray pill uses green (green is for go).

### Open questions for the owner

- **Decided 2026-12-21 (owner): on entering, Jarvis offers "Back on in 15 minutes, 30 minutes, or not?"; the default is off (no timer).** The standing notification keeps "Exit" and "+30 min". If a timer was chosen, at its end Payment mode stops being on, then one silent notification and one soft line say "Payment mode is over. Want me back?"; features come back only when the person says or taps yes, and then only through the gate. It never switches the microphone on by itself.
- Does the top bar stay hidden (`BARE = true`)? The switch needs one of the other two places if it does.

- May the Google routine wake Jarvis out of Payment mode, or only the switch and the tile?
- Manual switch only, or also automatic when a payment app opens (which means watching which app is in front)?
- Should Payment mode end by itself after a time (for example 30 minutes), so it is never forgotten?
