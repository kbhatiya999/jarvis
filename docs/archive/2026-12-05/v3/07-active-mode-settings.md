# Active mode: settings redesign (proposal, 2026-11-28)

Status: **built (2026-11-28), except what is listed under "Not verified" in section 15 of 03-android-thin-client.md.** It started as a proposal, written after kb said the Active mode screen "is a mess" and asked what to keep, what to add and what no longer
makes sense. Facts below were read from the code on 2026-11-28 (`ActiveScreen.kt`, `ActiveMode.kt`, `MemorySettings.kt`, `ActiveModeService.kt`,
`WakeListener.kt`, `Wake.kt`).

## 1. Why it is a mess

The screen grew in three layers, and each added its own knobs for the same questions.

1. **The first active mode** (app-open speaking): an accessibility service sees you open an app and Jarvis relays messages from other Jarvises.
   Its knobs: a cooldown, quiet hours, "listen" seconds, lock screen, interruption.
2. **Hands-free waking**: "Jarvis wake up" through a Google Home routine and an offline listener ("Jarvis wake up", "Jarvis power down", "Jarvis").
   Its knobs: wake mode, rest at night, battery, chimes.
3. **Jarvis starts talks itself** (added today, from the coach direction: nothing external triggers it). Its knobs: on/off, talks a day, gap,
   look-around interval, plus quiet hours, calls and Do Not Disturb.

So the same question has several answers in different places:

| Question | Today it is answered by |
|---|---|
| How often may Jarvis speak? | the app-open **cooldown** (30 min) and, separately, **talks a day** + **gap** + **look-around** |
| When must it be silent? | **quiet hours** (now ranges), **"rest at night 11 pm–7 am"** (a second, fixed night for voice listening), a **"be quiet until"** only the model can set, Do Not Disturb, silent mode, calls |
| How long does it wait for my answer? | **listen seconds** (8 s) for app-open talks and a hard-coded **20 s** for talks it starts |
| What is "Active mode"? | a switch that starts a microphone service, and also, in the intro text, "passes on messages when you open an app": three different things |

It also conflicts with the direction kb set: **no command words**. The screen teaches "Jarvis wake up", "Jarvis power down", "that's enough",
"stop" as fixed phrases, and the offline recogniser only accepts those exact words.

## 2. Every setting today, with a verdict

| Setting (where it lives) | Default | Verdict | Why |
|---|---|---|---|
| Active mode switch (`ActiveMode.enabled`) | off | **Keep, rename and re-explain** | It really means "Jarvis may talk out loud and listen" (mic service, notification, tile). Without it Jarvis still wakes itself and sends a notification |
| Setup: Notification access | needed for the Google Home routine only | **Move to Advanced** | Only that one path needs it |
| Setup: App watcher (accessibility) | off | **Keep, re-label** | It is what lets Jarvis start a talk from the background (delivery tier 2), not "speak when you open an app" |
| Setup: Speech model (40 MB) | on demand | **Keep, fold into "Say Jarvis"** | Needed for the hot word and cutting off |
| Test now | | **Keep** | |
| Google Home routine "Jarvis wake up" + 7 steps | | **Demote to Advanced** | A workaround for waking on the lock screen. Useful, not central |
| Talk on the notification / Quick Settings tile / "open Jarvis Talk" | always on | **Keep, drop the "Other ways" text** | They are features, not settings |
| Phone listens for "Jarvis" (`wakeMode`: always, only while talking, never) | only while talking | **Keep** | The one hot word. Fixed phrases after it go (section 4) |
| Rest at night 11 pm–7 am (`wakePauseAtNight`) | on | **Remove** | Becomes "the listener rests in quiet hours" (one definition of night) |
| Rest below battery % (`wakeMinBattery`) | 20 % | **Keep, widen** | Also lengthens the look-around interval, since each look costs a model call |
| Wake and sleep sounds (`chimes`) | on | **Keep**, move to Conversation | |
| Cooldown "how often, when you open an app" (`cooldownSeconds`: every open, 30 s … 1 h, custom) | 30 min | **Remove from the screen** | Opening an app is no longer a reason to speak. It only relays friends' messages now (it stays silent otherwise). Messages follow the same gap and quiet rules as every talk |
| Quiet hours switch (`quietHours`) | on | **Hide, keep in code** | An empty list already means "no quiet hours". The iOS app reads this flag |
| Quiet hours ranges (`quietRanges`, built today) | 11 pm–7 am | **Keep** | |
| Speak up during calls (`speakOnCalls`, built today) | on | **Keep** | |
| Do Not Disturb, silent mode, ringing, phone app open | always hold it back | **Keep as fixed rules, say so** | Shown as one line, not as settings |
| Listen seconds (`listenSeconds`: 3 … 20) and the hard-coded 20 s | 8 s / 20 s | **Merge into one: "How long it waits for my answer"** | |
| On the lock screen (`speakWhenLocked`) | on | **Keep**, rename "Speak while the phone is locked" | |
| Cutting off (`interruptMode`: by saying Jarvis, any talking, never) | by name | **Keep** | |
| "that's enough" / "stop" / "Jarvis power down" text | | **Remove the text** | The model understands "I'm done" (section 4) |
| Speak up on its own (`proactive`) | on | **Keep, merge with the switch above** (section 3) | |
| Talks a day, gap, look-around interval (`dailyCap` 8, `minGapMinutes` 20, `floorHours` 3) | | **Replace by one "How talkative" dial**, numbers under Custom | Three numbers nobody can reason about together |
| Be quiet until (`quietUntil`, set only by the model or "Speak up again") | none | **Promote to a button** | "Quiet for 1 h / until tomorrow" belongs on the screen and on the talk notification |

## 3. The new design

One page, six cards, in the order people ask the questions. The page keeps its name, **Active mode**.

**1. Jarvis** (the top card, always visible)
- **When Jarvis has something to say** (one choice, three answers):
  - *Say it out loud* (default when active mode is on): voice talk, listens for the answer.
  - *Send a notification*: it still looks around and plans, but never speaks; a notification with Talk and Reply.
  - *Wait until I ask*: it does not start talks.
  Maps to the existing flags: out loud = `enabled` + `proactive`; notification = `proactive` and not `enabled`; wait = not `proactive`.
- **Quiet for…** one tap: 1 hour, until this evening, until tomorrow morning (sets `quietUntil`; "Speak up again" cancels).
- Status line: "Next look around 6:53 pm" (what What's next shows) and **Test now**.

**2. When Jarvis may talk** (rules, all "respect me" settings)
- **Quiet hours**: a list of ranges (any number), default 11 pm–7 am, with presets to add (Sleep, Lunch, Work block).
- **During calls**: speak (default) or wait.
- **While the phone is locked**: speak (default) or wait.
- **Out loud without headphones**: yes (default) or only with headphones, otherwise a notification. *New.*
- **Private things out loud**: only with headphones (default), always, or never (notification only). *New.* Replaces the rule that today lives only in the model's prompt.
- Fixed, shown as one sentence: Do Not Disturb, silent mode and a ringing phone always hold it back.
- **If it cannot speak right now**: send a notification (default), or wait for a good moment, or drop it. *New; today it is always a notification plus one retry.*

**3. How talkative**
- One dial: **Rarely** (4 a day, 60 min apart, looks every 6 h), **Balanced** (8, 20 min, 3 h; today's numbers, the default), **Often** (12, 10 min, 2 h), and **Custom** showing the three numbers.
- It already backs off after talks that get no answer; say that in one line.
- **Daily rhythm** *(new, phase 2)*: morning plan (on; first waking moment, or a time) and evening look-back (off by default, at a time). Today the "morning" look is only the first look after quiet hours.

**4. Talking with Jarvis**
- **How long it waits for my answer**: 8, 12, 20, 30 s (default 20; replaces both numbers).
- **Cutting it off**: by saying "Jarvis" (default), any talking, never.
- **Sounds**: wake and sleep chimes.
- Language: a link to the Languages page (it is not an active-mode setting).

**5. Reaching Jarvis**
- **Say "Jarvis"**: only while we are talking (default), all the time, never; battery rule: rest below X % unless charging (default 20 %); rests in quiet hours.
- Starting a talk from the background (the App watcher permission), with one line on why.
- **Advanced** (folded): the Google Home routine "Hey Google, Jarvis wake up" and its steps, Notification access.

**6. Permissions**: microphone, notifications, App watcher, Notification access (Advanced only), speech model; only what is missing shows a button; "Allow restricted settings" help stays.

## 4. Phrases: the command-word clean-up

The hot word becomes just **"Jarvis"**. After it, anything is allowed and the live model understands it: "that's enough", "stop", "go to sleep",
"I'm done". Concretely:
- The offline recogniser's grammar `["jarvis wake up", "jarvis power down", "jarvis", "[unk]"]` becomes `["jarvis", "[unk]"]`. "Jarvis" alone wakes it when asleep and cuts it off when it speaks.
- Ending a conversation: the live model gets an `end_conversation` tool it calls when the person is done (today a spoken phrase is matched in code).
- The Google Home routine keeps its fixed text because the routine, not Jarvis, defines it; it is Advanced.
- Risk: "power down" works even mid-sentence because the recogniser hears it offline; with only "Jarvis" the cut-off is the same mechanism, but "stop" after it relies on the model hearing it. To check on the phone before removing the old phrases.

## 5. What stays the same underneath

- The stores (`jarvis_active`, `MemorySettings`) and their keys stay, so nobody loses a choice. The iOS app reads `enabled`, `cooldownSeconds`,
  `quietHours`, `allowed`, `markSpoke` and `appOpenedPrompt`; they stay in the shared code and iOS stays untouched (on hold).
- Defaults are today's, except: calls no longer block, and "listen" is 20 s.
- Old values map over: the cooldown is simply no longer shown; `wakePauseAtNight` off becomes "rests in quiet hours" with no ranges; the three
  talk numbers pick the nearest dial position, else Custom.

## 6. Build order

1. **Regroup and trim (one go):** the six cards, the "when Jarvis has something to say" choice, the dial with Custom, "Quiet for…", one wait-for-answer value,
   remove the cooldown and "rest at night" from the screen, Advanced fold, reworded texts. Unit tests for the mappings and the dial.
2. **New delivery rules:** headphones and private-things rules, "if it cannot speak" (notify, wait, drop), "Quiet for…" on the notification.
3. **Phrases:** the one-word grammar and `end_conversation` (needs a try on the phone).
4. **Daily rhythm:** morning plan and evening look-back as wake reasons.

## 7. Questions only kb can answer

1. Is the Google Home "Hey Google, Jarvis wake up" routine in use? If not, it can be removed rather than demoted.
2. Should *Often* really allow 12 talks a day? (It is a ceiling, not a target.)
3. Evening look-back: wanted, and at what time?
