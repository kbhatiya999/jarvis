# 2 · Speaking and listening

Back to [the overview](README.md). Screens: Settings › Quiet & voice (`SpeakUpScreen`, `TalkingScreen`) and the second orb (`ModeOrb`).

## The gates, in order

```mermaid
flowchart TD
  A["Jarvis wants to say something on its own"] --> P{"Payment mode?"}
  P -- on --> Z["nothing"]
  P --> Q{"Quiet asked for?<br/>quietUntil"}
  Q -- yes --> N["notification or nothing"]
  Q --> H{"Quiet hours?"}
  H -- yes --> N
  H --> E{"Proactive on,<br/>memory connected?"}
  E -- no --> Z
  E --> B{"Today's cap and gap (Pace),<br/>ask windows, urgency"}
  B -- fail --> N
  B --> S{"Phone can? call, DND, silent,<br/>lock, headphones (Speak aloud)"}
  S -- no --> C["If it cannot speak:<br/>notify · wait · drop"]
  S --> V["speaks"]
```

A talk you start yourself skips every gate except Payment mode.

## Listening

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **Listening: Off / Active / Hyper** (second orb, Quiet & voice) | `enabled`, `hyper` | Off: nothing runs. Active: may speak up; after you start it, hears "Jarvis". Hyper: hears "Jarvis" all the time, even locked; more battery | `ActiveSwitch.choose` starts or stops `ActiveModeService`; `refreshWake` creates or stops `WakeListener`; Hyper takes a CPU wake lock (`holdWake`) and `wakePauseReason` never rests |
| **Rest below this battery** (Voice) | `wake_min_battery` | The listener stops on low battery unless charging | `ActiveMode.wakePauseReason` → `ActiveModeService.pauseReason`. Shown only when `wakeMode` is "always" |
| Voice commands: when to listen | `wake_mode` | Default: only during a conversation | `ActiveMode.listensAlways`, `wakesOnName`; set from `JarvisViewModel` |
| Listen wait, chimes, interrupt word, speak on calls | fixed | 20 s wait; chimes on (except in a quiet); "Jarvis" cuts it off; calls always wait | `listenSeconds`, `chimes`, `interruptMode`, `speakOnCalls` are constants in `ActiveMode` |

## Speaking

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **Quiet** (second orb, or by voice) | `quiet_until` | No sounds of its own until then; reminders arrive as notifications; your own talks still answer aloud | `QuietMode.on` in `ActiveModeService.cantSpeak`, `allowedNow`, `chime`; `SpeakPolicy.hold`; wakes are replanned |
| **Proactive / How Jarvis reaches you** | `proactive` + listening | Out loud, notification, or waits until you ask | `Memory.wakeRules().enabled` (also needs Neo4j configured); `planNextWake` arms or disarms the alarm |
| **How much may Jarvis start** (Pace) | `pace` | Rarely / Sometimes / Often | One key gives five numbers, see below |
| **Speak aloud** | `speak_aloud` | Notifications only / Headphones only / Anywhere | `aloudAtAll` is checked by `ActiveModeService.cantSpeak` and `allowedNow`, `startTalkFromBackground` and `senses`. `speakWithoutHeadphones` is read by `senses` only ([gap](README.md)); `speakWhenLocked` by `senses` and `ActiveModeService` |
| **Quiet hours** (My day) | `quiet_hours`, `quiet_ranges` | Silent in that stretch; also sets evening and sleep times | `isQuietHour`; `wakeRules`; `MergedChoices.quiet` |
| **Usually free from** | `free_from_hour` | Asks only after you are free | `askRange` → `askFromHour`; free slots in `DayPlanFlow`, `WakePlanOps` |
| **Morning brief** | `morning_plan` | A brief at first unlock after quiet hours | `wakeRules().morning`; `AttentionOps` |
| **Evening look-back** | `evening_lookback` | A wrap-up 3 h before quiet hours | `wakeRules().eveningHour` |
| **Look around every** | `floor_hours` (default 3) | How often it checks with nothing planned; each look is a model request | `wakeRules().floorMs` → `WakePlanner` |
| **Private things out loud** | `private_aloud` | Private items only on headphones, always, or never | `voiceOk` in `WakeLifecycleOps` and `VoiceEditOps` |
| **If it cannot speak right now** | `if_cannot` | Notify, wait, or drop | `Memory.undelivered` and the audio-focus fallback in `WakeLifecycleOps` |

### What Pace turns into

| Pace | Gap between talks | Talks a day | Interruptions a day | Asks a day | Things per talk |
|---|---|---|---|---|---|
| Rarely | 60 min | 3 | 3 | 2 | 1 |
| Sometimes | 20 min | 8 | 8 | 5 | 2 |
| Often | 5 min | 20 | 20 | 10 | 3 |

```mermaid
flowchart LR
  pace["pace"] --> cd["cooldownSeconds"] --> gap["WakeRules.minGapMs"]
  pace --> dc["dailyCap"] --> hold["SpeakPolicy.hold"]
  pace --> sb["speakBudget"] --> dec["SpeakPolicy.decide"]
  pace --> ap["askPerDay, askPerGo"] --> asks["AskWindows fallback<br/>(your stated windows win)"]
  q["quiet hours"] --> ev["eveningHour (from minus 3 h)"]
  q --> sl["sleepHours"]
  q --> ar["ask hours"]
  free["free from"] --> ar
```
