# 1 · The parts and the four paths through them

Back to [the overview](README.md).

## Modules

```mermaid
flowchart TD
  app["app · Android<br/>Compose screens, services, mic, alarms"]
  shared["shared · the umbrella<br/>Jarvis, Memory, tools, settings"]
  coach["core-coach · pure rules<br/>SpeakPolicy, NowPicker, Router, ModelRanker"]
  voice["core-voice · Gemini Live<br/>LiveSession"]
  mem["core-memory"]
  persona["core-persona · themes, persona plugins"]
  llm["freellm · free model providers"]
  app --> shared
  shared --> coach & voice & mem & persona & llm
  shared --> neo[("Neo4j Aura")]
  voice --> gem["Gemini Live"]
  llm --> prov["Gemini · Groq · OpenRouter · NVIDIA"]
  app --> gweb["Gemini app or web<br/>(skill writes PARA)"]
  gweb --> neo
```

## Where settings live

```mermaid
flowchart LR
  ui["Settings screens<br/>SettingControls, JarvisScreen, ModelsScreen"]
  ms["MemorySettings<br/>store jarvis_memory"]
  am["ActiveMode<br/>store jarvis_active"]
  sec["encrypted secrets<br/>keys, Neo4j password"]
  ph["phone-only prefs<br/>orb, theme, voice, log"]
  mc["MergedChoices<br/>one choice gives several numbers"]
  ui --> ms & am & ph
  ms --> sec
  ms --> mc
  am --> mc
```

`MemorySettings.changes` is bumped on a write, and screens (and `AndroidPlatform.watchPayment`) watch it to redraw or react.

## Path A · you tap Talk

```mermaid
sequenceDiagram
  participant O as Orb (ThumbOrb)
  participant W as rememberWakeButton
  participant S as ActiveModeService
  participant L as LiveSession
  participant G as Gemini Live
  participant M as Memory (tools)
  O->>W: tap
  W->>S: wake() (turns active mode on first if off)
  S->>L: startSession
  L->>G: mic audio
  G-->>L: speech and tool calls
  L->>M: VoiceTools (mark, remind, capture, go_quiet ...)
  L-->>S: onTurnComplete / onClosed
```

## Path B · Jarvis speaks on its own

```mermaid
flowchart TD
  t["Trigger: alarm, app opened, message, unlock"] --> p["Memory.wakeRules + speakState<br/>(settings become SpeakPolicy.State)"]
  s["AndroidProactive.senses<br/>call, DND, silent, lock, headphones"] --> p
  p --> h{"SpeakPolicy.hold / decide"}
  h -- held --> x["silent, digest, or notification"]
  h -- speak --> a["ActiveModeService.speakForAgent / allowedNow"]
  a -- "cannot: quiet, payment, call, DND" --> n["Memory.undelivered<br/>(If it cannot speak: notify, wait, drop)"]
  a --> v["LiveSession, or Speaker for the local voice"]
```

## Path C · a change you make

```mermaid
flowchart LR
  u["tap or voice"] --> q{"one of the six<br/>allowed direct writes?"}
  q -- yes --> d["TieredWall: written at once,<br/>logged as PhoneChange applied"]
  q -- no --> c["Capture or PhoneChange<br/>queued in WriteQueue"]
  d --> neo[("Neo4j")]
  c --> neo
  neo --> g["Gemini skill files it,<br/>bumps PhoneSync.version"]
  g --> r["phone refreshes its working set"]
```

## Path D · which model answers a typed or background request

See [3 · Models and keys](3-models-and-keys.md).
