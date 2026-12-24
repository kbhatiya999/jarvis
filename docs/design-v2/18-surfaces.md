# 18. Every way to show something outside the app's own screens

Researched 24 December 2026. Baseline: Android 17 (API 37), quarterly update QPR2 (API 37.2). Android 18 is in Beta 1, which announces no new surface ([blog][a18]).

**How to read:** the bracket in "Source" is a link. **U** means unverified: from memory, a secondary site, or not confirmed on a primary page. Phone makers can change looks and rules. Nothing here was tried on a device.

## 1. Short answer: what is loud, and what stays

| Loudness | Surface | Stays? | Cost to get it |
|---|---|---|---|
| 1 (whole screen) | Full-screen intent (locked phone) | Until answered | Calls and alarms only by default |
| 2 | Heads-up banner | No, seconds | Channel set to high |
| 3 | Overlay window | Yes, while our service lives | "Display over other apps" switch |
| 4 | Bubble or picture-in-picture | Yes, until the user closes it | User choice; narrow use |
| 5 | Live Update (top of shade, lock screen, status chip) | Yes, user can dismiss or demote | Activity the user started |
| 6 | Widget (home, lock screen) | Yes, permanent | User adds it |
| 7 | Ongoing notification | Mostly: swipeable when unlocked since Android 14 | Notification permission |
| 8 | Normal notification, tile, dot, shortcut | Until cleared / permanent | Low |

## 2. Notifications: styles

Needs `POST_NOTIFICATIONS` (Android 13+; media sessions and call apps are exempt) and a channel (8+). Every one needs a small icon. ([guide][n], [design][nd])

| Style | Looks like | Can do / limits | Height | Sticks? | Android | Source |
|---|---|---|---|---|---|---|
| Standard | Icon, title, one line, optional round or square large icon | Tap, up to 3 buttons. Title about 30, text about 40 characters advised | 1 row | No | all | [create][nc] |
| Big text | Long text block | Styled text | Expanded | No | all | [styles][ne] |
| Big picture | Thumbnail, then large image | Can carry an image in expanded view. Animated image (12+) U | Tallest standard | No | all | [styles][ne] |
| Inbox | Up to 6 one-line rows | Rows past 6 are hidden | Medium | No | all | [styles][ne] |
| Messaging / conversation | Avatars, sender, several messages | Images, reply, group title. "Conversation" ranking and bubbles need a long-lived sharing shortcut | Grows | No | 7+ (conversations 11+) | [styles][ne], [bubbles][bu] |
| Media | Album art tints the card; also in Quick Settings | 5 icon buttons (6 without art), 3 when collapsed; needs a media session | Large | While playing | 5+ | [design][nd] |
| Call | Caller, Answer / Decline / Hang up | System draws and labels buttons; top rank; can be non-dismissible | Large | Yes if ongoing | 12+ | [call][ncall] |
| Progress bar | Bar plus cancel | For user-started work | Medium | Ongoing | all | [design][nd] |
| ProgressStyle | Coloured segments, milestone points, moving tracker icon | Journeys with a start and end | Expanded | With Live Update | 16+ | [progress][pc] |
| MetricStyle | Up to 3 big numbers with labels (10 characters) | Timers, stopwatches, dates, text; 3 buttons; no body text; also on always-on display | Expanded | With Live Update | 17+ (plain fallback below) | [metric][ms] |
| Custom view (decorated) | Our own layout inside the system frame | RemoteViews only. Minimum guaranteed heights: collapsed 48 dp, heads-up 88 dp, expanded 252 dp (often 64 / 256 dp, U). Fully custom banned for target 12+. Android 17 target tightens memory limits | Up to about 256 dp | Cannot be a Live Update | all | [custom][cu], [17][a17] |

## 3. Notifications: behaviours

| Behaviour | What it does | Limits | Android | Source |
|---|---|---|---|---|
| Actions | Buttons under the card | 3 (media differs); can demand unlock (12+) | all | [create][nc] |
| Inline reply | Type in the notification | Can accept text or an image if declared | 7+ | [create][nc] |
| Suggested replies / actions | System adds chips | App can opt out | 10+ | [create][nc] |
| Heads-up banner | Floats over the current app | Unlocked only; high channel; swipe up snoozes it for a minute. Seconds on screen: U | 5+ | [guide][n], [design][nd] |
| Full-screen intent | Our full screen over the lock screen; a banner if the phone is in use | Play grants it by default only to call and alarm apps; others must ask the user. Declaration required | 10+; restricted 14+ | [create][nc], [Play][fsi] |
| Ongoing | Resists swiping | Since 14 the user can swipe it away when unlocked; not when locked or by "Clear all". Calls, media, device-admin stay | 14+ | [14][a14] |
| Foreground service | Required notice for running work | Shows may be delayed briefly unless asked to be immediate | 8+ | [builder][nb] |
| Live Update | Top of shade and lock screen, always expanded, plus status chip | Must be ongoing, titled, standard / big text / call / progress / metric style; no custom view, no colorised, no group summary, channel above minimum. User-started and time-sensitive only: **no chat, alerts, ads, upcoming events, app shortcuts**. Permission `POST_PROMOTED_NOTIFICATIONS`; user can switch off | 16+ | [live][lu] |
| Status chip | Icon plus short text in the status bar | 96 dp wide; under 7 characters shows whole; can count down or run a timer | 16+ | [live][lu] |
| Semantic colours | Green safe, blue info, orange caution, red danger | Live Update text, metrics, progress | 17+ | [17 features][f17] |
| Colorised | Whole card takes our colour | Only for calls, navigation and similar ongoing work (needs foreground service or media: U) | 8+ | [builder][nb] |
| Channels | User-visible categories | Sound, vibration, importance fixed once created; user decides after | 8+ | [channels][ch] |
| Importance | High: sound and banner. Default: sound. Low: silent. Min: no status icon | User can override | 8+ | [channels][ch] |
| Sound / vibration | Own sound and vibration pattern per channel | At most one sound per second; frequent updates dropped. Cooldown quietens bursts for up to 2 minutes (15+) | 8+ | [create][nc], [overview][n] |
| Do Not Disturb | Category and starred people decide what gets through | User setting | 5+ | [overview][n] |
| Grouping | Bundle with summary | Same app with 4 or more gets bundled anyway; 16 auto-groups more | 7+ | [overview][n] |
| Timeout | Removes itself after a set time | Also "only alert once" for quiet updates | 8+ | [builder][nb], [create][nc] |
| Lock screen visibility | Public, private (with a safe stand-in version), secret | User has the last word | 5+ | [create][nc] |
| Badge dot | Dot on app icon; long press shows the items | Launcher decides | 8+ | [overview][n] |
| Watch mirroring | Appears on a paired watch | Can be kept local | all | [overview][n] |
| Read other apps' notifications | Notification listener service can see, snooze, dismiss | Special access switch; strong privacy duties. Idle ones are frozen from QPR2. Play rules: U | 4.3+ | [18 blog][a18] |

## 4. Drawing over other apps

| Surface | Looks like / can do | Size, prominence | Sticks? | Permission and limits | Android | Source |
|---|---|---|---|---|---|---|
| Overlay window | Any shape, animation, touch: orb, edge handle, card, ring | Up to nearly full screen; below status bar and keyboard | Yes, while the process lives (keep a foreground service) | `SYSTEM_ALERT_WINDOW`, user switches it on. System may move, resize or hide it. Sensitive screens can hide it (12+). Touches passing through need opacity 0.8 or less. Target 15+: a background foreground-service start needs the overlay already visible | 8+ | [window][wl], [tapjack][tj], [15][a15] |
| Blur behind overlay | Frosted glass behind our window | Visual only | n/a | Device may disable it (U for overlays). New in-app backdrop blur in 37.2 | 12+ / 37.2 | [window][wl], [QPR2][q2] |
| Notification bubble | Round head floating; opens our screen in a panel | Panel height we request (e.g. 600) | Until user drags it off; hidden while locked | User allows bubbles; must be a conversation with a shortcut; resizable embedded activity | 11+ | [bubbles][bu] |
| App Bubble | Any app floated by long-pressing its icon | Floating app window; bubble bar on large screens | Until closed | User-started only; our app must resize cleanly | 17+ | [17][a17] |
| Picture-in-picture | Small live window in a corner; drag, pinch, stash at edge | Small; system places it | Until closed | No special permission. Meant for video, calls, navigation; docs say show only video. Buttons only, no normal taps. Do not fake it with an overlay. 37.2 adds a highlighted button and 2 always-visible buttons | 8+ | [PiP][pip] |
| Accessibility overlay | Drawn over anything, can follow a window; can screenshot | Trusted: touches pass even when opaque | While service is on | User enables in Accessibility. Play: declare and disclose; **no autonomous AI actions** unless a true accessibility tool; fixed rules allowed | 8+ (window attach 14+, U) | [service][as], [Play][acc] |
| Assistant overlay | Our panel over any app, with screen text and screenshot | Full screen if wanted; summoned by the assist gesture | No, session only | User must make us the default assistant (U). Secure windows give nothing | 6+ | [session][vis] |
| Toast | Small text pill | Tiny | No, seconds | Custom background toasts blocked | 11+ limits | [tapjack][tj] |

## 5. Surfaces the user places or picks

| Surface | Looks like / can do | Size | Sticks? | Permission and limits | Android | Source |
|---|---|---|---|---|---|---|
| Home widget | Text, images, lists, buttons, checkboxes, switches, radio buttons | Resizable grid cells | Permanent | User adds it. Fixed view set, no custom views (no text entry: U). App keeps the state. Periodic update floor 30 min (U). Android 17 target: images capped at 6 x screen width x height bytes, or the update fails | 3+ (controls 12+) | [widgets][w], [17 changes][c17] |
| Lock screen widget | Same widget on lock screen or hub | About 4 x 3 cells | Permanent | On by default for all widgets; opt out with `not_keyguard`. Opening a screen needs unlock unless it may show when locked. Trigger chosen by phone maker | 16 QPR1+ phones and tablets (phone maker support U) | [FAQ][lw] |
| Glance / RemoteCompose | Compose-style widgets; richer buttons, animation, particles | As widget | As widget | RemoteCompose is alpha (U); older Android gets plain fallback | full effect 16+ | [Glance][gl], [I/O][io] |
| Generated widgets ("Create My Widget") | User asks Gemini for a custom widget | Resizable | As widget | Google's feature on select phones; no way found for us to drive it (U) | 2026 devices | [I/O][io] |
| Quick Settings tile | Icon, label (18 characters), subtitle, on / off / unavailable; can open a dialog or screen | One tile | Permanent | User adds; we may prompt (13+). 2 per app advised. Works on lock screen; unlock for unsafe actions. Not for just launching the app | 7+ | [tiles][qs] |
| App shortcuts | Long-press menu; pin to home | Usually 4 shown | Pinned ones stay | Pinning needs user consent | 7.1+ | [shortcuts][sc] |
| Live wallpaper | Anything drawn behind icons; gets touches; knows home vs lock | Full screen, behind everything | Permanent | User picks it. Draw only while visible | 2.1+ (lock flag 14+) | [engine][wp] |
| Screen saver (Dream) | Full-screen ambient scene, can be interactive | Full screen | While idle and charging or docked (U) | User picks it | 4.2+ | [dream][dr] |
| Themed icon / icon dot | Colour-matched icon | Icon | Permanent | System themes it even without our layer (16 QPR2) | 13+ | [16][a16] |

## 6. Agents and other new surfaces

| Surface | What it is | Limits | Android | Source |
|---|---|---|---|---|
| AppFunctions | Gemini or another system assistant runs our actions; no screen of ours | Experimental; only authorised assistants may call other apps; Gemini needs a developer preview | 16+ | [AppFunctions][af] |
| Always-on display | Live Updates and metric notices appear dimmed | System draws; we cannot | 16+/17+ | [metric][ms], [QPR2][q2] |
| Samsung Now Bar | Lock screen pill fed by Live Updates | Maker's rules (U) | One UI 8+ | [news][nowbar] |
| Android Auto / cars, Wear, XR glasses | Widgets coming to cars; notices and Live Updates reach watches | Separate design rules | varies | [I/O][io], [live][lu] |
| Handoff | Our screen offered on the user's other device | Both on 17 | 17+ | [17 features][f17] |
| "Look Up" text action | Our app can answer selected text from any app | Text only | 37.2 | [QPR2][q2] |
| `personalcontext` package | Listed as new in 37.2 by a third party | Behaviour unknown (U) | 37.2 | [news][pc37] |

## 7. What standout apps do

| App | What it does | Lesson | Source |
|---|---|---|---|
| Google Maps | Turns into picture-in-picture on leaving while navigating | The surface follows the task | [PiP][pip] |
| Google Clock | Running timer with pause and "+1 min"; metric-style Live Update | Act without opening | [design][nd], [metric][ms] |
| Google Messages | Reply inside the notification | Keep the card after replying | [design][nd] |
| Ride and delivery apps (Lyft among them) | Segmented journey bar, vehicle tracker, chip countdown | Segments tell the story at a glance (adoption U) | [progress][pc], [news][lyft] |
| Media players | Art-coloured card, Quick Settings player | Content colours the surface | [design][nd] |
| Lock screen widget add-ons | Recreate widget panels where the system has none | Demand exists (U) | [news][htg] |

## 8. Impossible, or not allowed

- Drawing over the status bar or keyboard with a normal overlay.
- Forcing an overlay onto a screen that hides overlays.
- A notification the user can never remove or silence. Channels and importance belong to the user.
- A banner that stays up for as long as we like, or a notification taller than the system allows.
- A fully custom notification with no system frame (target 12+). Text boxes, custom views or gestures inside one, other than system inline reply.
- A custom-drawn or colorised Live Update; a Live Update for chat, reminders of future events, coaching nudges or ads.
- Full-screen takeover without the permission; ordinary apps will not get it by default from Play.
- Opening our screen from the background just because we want to (activity start limits, tighter in 17; holding the overlay permission is an exception, U).
- Playing sound from the background without a proper foreground service (Android 17).
- Placing a widget, tile, wallpaper, screen saver or bubble without the user's action.
- Ads or monetisation on the lock screen, or ads over other apps ([Play][ads]).
- Using accessibility so an AI acts on its own.
- Changing the system lock screen, always-on display or status bar layout directly (U).
- Calling other apps' AppFunctions as a normal app.

## 9. Ideas worth testing for this app (not decisions)

| Idea | Surface | Honest catch |
|---|---|---|
| One current task with a countdown in the status chip | Live Update, metric or progress | Only for a task the user started; not for nudges |
| Morning or leaving-home journey as a segmented bar | ProgressStyle | Same rule |
| Answer the coach without opening | Messaging style plus inline reply, bubble | Needs conversation shortcut |
| Orb that changes shape and opens an arc | Overlay | Permission; hidden on sensitive screens |
| Calm ambient "now" card | Lock screen widget, screen saver, live wallpaper | User must add it; private data visible on lock screen |
| Loud only for real deadlines | Full-screen intent for user-set alarms | Play must accept the app as an alarm app |

[n]: https://developer.android.com/develop/ui/compose/notifications
[nc]: https://developer.android.com/develop/ui/views/notifications/build-notification
[ne]: https://developer.android.com/develop/ui/compose/notifications/expanded
[nd]: https://developer.android.com/design/ui/mobile/guides/home-screen/notifications
[ncall]: https://developer.android.com/develop/ui/compose/notifications/call-style
[pc]: https://developer.android.com/about/versions/16/features/progress-centric-notifications
[ms]: https://developer.android.com/develop/ui/views/notifications/metric-style
[cu]: https://developer.android.com/develop/ui/views/notifications/custom-notification
[lu]: https://developer.android.com/develop/ui/views/notifications/live-update
[ch]: https://developer.android.com/develop/ui/views/notifications/channels
[nb]: https://developer.android.com/reference/android/app/Notification.Builder
[bu]: https://developer.android.com/develop/ui/views/notifications/bubbles
[fsi]: https://support.google.com/googleplay/android-developer/answer/13392821
[a14]: https://developer.android.com/about/versions/14/behavior-changes-all
[a15]: https://developer.android.com/about/versions/15/behavior-changes-15
[a16]: https://developer.android.com/about/versions/16/behavior-changes-all
[a17]: https://android-developers.googleblog.com/2026/06/Android-17.html
[f17]: https://developer.android.com/about/versions/17/features
[c17]: https://developer.android.com/about/versions/17/behavior-changes-17
[q2]: https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp
[a18]: https://developer.android.com/blog/posts/the-first-beta-of-android-18
[wl]: https://developer.android.com/reference/android/view/WindowManager.LayoutParams
[tj]: https://developer.android.com/privacy-and-security/risks/tapjacking
[pip]: https://developer.android.com/develop/ui/views/picture-in-picture
[as]: https://developer.android.com/reference/android/accessibilityservice/AccessibilityService
[acc]: https://support.google.com/googleplay/android-developer/answer/10964491
[vis]: https://developer.android.com/reference/android/service/voice/VoiceInteractionSession
[w]: https://developer.android.com/develop/ui/views/appwidgets
[lw]: https://android-developers.googleblog.com/2025/03/widgets-on-lock-screen-faq.html
[gl]: https://developer.android.com/develop/ui/compose/glance
[io]: https://android-developers.googleblog.com/2026/05/the-android-show-developers-cut-2026.html
[qs]: https://developer.android.com/develop/ui/views/quicksettings-tiles
[sc]: https://developer.android.com/develop/ui/compose/system/shortcuts
[wp]: https://developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine
[dr]: https://developer.android.com/reference/android/service/dreams/DreamService
[af]: https://developer.android.com/ai/appfunctions
[ads]: https://support.google.com/googleplay/android-developer/answer/9857753
[nowbar]: https://www.androidauthority.com/one-ui-8-live-updates-support-3573794/
[pc37]: https://vinish.dev/android-17-qpr2-aosp-release-memory-budgets-pip
[lyft]: https://www.androidauthority.com/amazing-android-feature-live-updates-notifications-3640808/
[htg]: https://www.howtogeek.com/android-lock-screen-widgets-how-they-work/
