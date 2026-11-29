# 1. Architecture

## Modules

| Module | What | Notes |
|---|---|---|
| `shared` | Kotlin Multiplatform: all logic (`commonMain`), Android specifics (`androidMain`), iOS specifics (`iosMain`), and **all unit tests** (`androidUnitTest`) | targets Android and iOS; keep `commonMain` free of Android APIs |
| `app` | Android application: Compose screens, services, receivers, audio, platform glue | `applicationId com.kbhatiya999.jarvis`, minSdk 26, target/compile 35, ABIs arm64-v8a and armeabi-v7a (Vosk) |
| `ios` | Swift app | **on hold**; do not touch or run its builds in routine work |

## The one `Jarvis` object

`core/Jarvis.kt`: one instance per process (`Jarvis.setUp(platform)` once, then `Jarvis.shared`). **Main thread only.** It owns, among others:

| Field | What it is |
|---|---|
| `conversation` | the chat (Jarvis's own thread and one per friend), saved to `conversation.json`; the voice model reads it back |
| `agent` | the alarm framework (`core/agent`): timers, `TimedReminders`, `WakeFeature` plug in here |
| `memory` | the v3 memory (`core/memory/Memory.kt`): router, skill runs, caches, Gemini tray, wake planner |
| `tools` | what the voice model may call (`core/Tools.kt`) |
| `active` | active mode rules (`core/ActiveMode.kt`) |
| `contacts`, `identity`, `relay`, `inbox` | Jarvis-to-Jarvis encrypted messages over ntfy.sh (older feature; still live) |
| `languages`, `apiKey` | languages spoken; the Gemini key used by the voice model (also a key in memory settings) |
| `scope` | the coroutine scope (on Android it is bound to the main dispatcher, see gotchas) |

`Jarvis.createSession(...)` makes a `LiveSession` (the voice). `Jarvis.systemPrompt()` builds the voice model's prompt (persona, contacts, language rules, the time, the working-set summary, the chat memory).

## The platform seam

`core/Platform.kt` is what each app provides: `store(namespace)` (key-value), `secrets`, `readFile/writeFile/deleteFile`, `notify`, `createAudio`, `nowMillis`, `log`. Android's is `app/AndroidPlatform.kt` (SharedPreferences, Android Keystore, `filesDir`). Other seams, set by Android when it builds `Jarvis` (`AndroidPlatform.jarvis(app)`):

| Seam | Interface (where) | Android implementation |
|---|---|---|
| hand off to Gemini | `HandOffHost` (`memory/HandOff.kt`) | `app/GeminiHandOff.kt` (clipboard, open Gemini in the browser or app, a notification when the background may not open it) |
| speak up on its own | `ProactiveHost` (`memory/Wake.kt`) | `app/AndroidProactive.kt` (what the phone senses; notification with Talk and inline Reply) |
| alarms and speech output | `Scheduler`, `Output` (`core/agent/Agent.kt`) | `app/AgentAndroid.kt` (exact alarms, `WakeWorker`, `ActiveModeService.speak`) |
| the clock | `AgentClock` | the phone's time zone (`UtcClock` in tests) |
| network back | `Memory.onNetworkBack()` | called from a network callback in `AndroidPlatform` |

## Four ways in

1. **Typed** (chat): `JarvisViewModel.sendText` -> `memory.askAsync` (when memory is on; else the text goes to the voice model) -> `Memory.ask`.
2. **Voice**: `LiveSession` (Gemini Live, `models/gemini-3.8-live`, voice Charon) -> a tool call; `ask_jarvis` -> `Memory.askFromVoice` -> `Memory.ask(…, Source.VOICE)`. Free voice tools need no memory call (`go_quiet`, timed reminders, `send_message`).
3. **Wake**: an exact alarm (`wake:next`) -> `WakeFeature` -> `Memory.wake(plan)` -> maybe `Outcome.Speak` (a talk) or silence.
4. **Outside triggers**: Google Home routine notification (`RoutineListener`), "Jarvis Talk" activity, Quick Settings tile, digital-assistant slot, the "Jarvis" phrase (Vosk `WakeListener`), notification reply (`WakeReplyReceiver`).

## Where truth and caches live

```
          Neo4j Aura (the memory: truth)  <--- also read and written by the Gemini app skill
              ^   |  Query API (user+password) or Aura MCP (OAuth)
   writes     |   v  reads
   (queue)  ┌─────────────────────────────────────────────┐
            │ phone caches (never the truth)               │
            │  working_set.json  next 2-3 days, 1 query    │
            │  catalogue.json    titles of everything      │
            │  write_queue.json  writes waiting for network│
            └─────────────────────────────────────────────┘
   local state (not in memory): conversation.json, settings (prefs), timed reminders, wake log, tray, keys (Keystore)
```

## The request, end to end (typed, offload-first on, the default)

```
JarvisViewModel.sendText
 └─ Memory.ask  (takes runLock: one phone run at a time)
     └─ askNow
         ├─ Offload.applies(offloadFirst, source, canHandOff)?   (not for a wake)
         │    └─ editFirst   ── ONE request in the edit lane (SkillKit Lane.EDIT)
         │         ├─ plain text      -> Answer.Replied
         │         ├─ tool calls      -> EditWrites (Templates) -> queue/graph -> patch cache -> refresh -> Answer.Replied
         │         └─ offload / all models failed -> capture + tray card (Answer.HandOffCard)
         └─ otherwise: capture, attempt(LIGHT, QUICK) -> Router.route
              ├─ Route.Local   -> runLocal (SkillRuntime, graph tools, 8 calls) -> Answer.Replied | Escalated -> escalate (HEAVY)
              ├─ Route.HandOff -> offload (tray card)
              ├─ Route.Defer   -> deferred 24 h, retried on app open
              └─ Route.VoiceOnly -> Answer.UseVoice (no memory needed or unreachable)
```

Everything in `Memory` that runs a model or writes goes through `runLock` (a `Mutex`), so a wake and a typed request wait for each other.

## Legacy and parked

- `core/Reminders.kt`: the old standing wellbeing list; unused on Android, kept only because the on-hold iOS app reads it.
- `core/GeminiBridge.kt` and the `bridge/` MCP server: removed from the code 2026-11-27 and parked (details in `docs/v3/04-stalled-ideas-details.md`).
- `core/agent/Profile.kt`: a small visible-facts store, the seed of a person model; barely used now.
- The Python lab (`docs/v3/lab`): a dry run of the PARA schema on a throwaway Neo4j; not a model benchmark.
