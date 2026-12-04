# 28. A behaviour audit: when Jarvis speaks, and why

> **Being built as plan [30](30-speak-policy-and-graph-contract.md)** (planned 2026-12-02). Each heading there names the draft here that it builds; a draft drops its `F` once built.

Written 2026-12-02 from the code, the owner's memory graph (read only) and the phone's adb log (which held no app lines, see "What could not be determined"). No code, prompt or test was changed, nothing was installed, the phone was not touched. The audit and the simulation are current fact (the simulation is a model, not a recording). The proposals are `28/x.yF` future drafts only: nothing here is built, and the owner decides (rule in [AGENTS.md](../../AGENTS.md)). Where this page and the code disagree, the code wins.

The question: the owner says Jarvis feels noisy, unplanned and not intelligent about when to speak, and that nobody designed it from a behaviour point of view. Verdict, with evidence below: **the parts are designed, the behaviour is not.** Every trigger is a well-made mechanism (alarms, senses, quiet, limits, a model that decides) but there is no single rule that says what earns an interruption, no budget for interruptions, no memory of what was already said today that the code enforces, no rhythm of the day, and the safe defaults were switched off on purpose ([12](12-speaking-limits.md)). The result is what the owner feels: a regular ping every 3 hours around the clock, a burst of talks whenever a planner stacks steps on one minute, and no brief at the one time a brief would help.

Pages read: [05](05-voice-agent-proactive.md), [12](12-speaking-limits.md), [14](14-conversation-and-context.md) (briefs, reminders), [16](16-inbox-wall-and-voice-router.md) (wall, hand-offs), [19](19-token-budget.md), [20](20-free-tier-framework.md), [24](24-settings-redesign.md), [27](27-routine-wake.md), and the product intent in [docs/v3](../v3/README.md) (the proactive coach). Path prefixes are those of the [README](README.md): `core/`, `memory/`, `app/`.

## Defaults that decide everything (the settings a fresh install and the "reset everyone" leave)

| Setting | Default | Where | Effect |
|---|---|---|---|
| Speaking up on its own (`proactive`) | on | `MemorySettings.kt:873` | the wake planner runs |
| Quiet hours | **off** (`resetLimitsOnce` turned them off once per install) | `ActiveMode.kt:22`, `ActiveMode.kt:168` | no hour of the day is silent; the 11 pm to 7 am range only counts when the switch is on |
| Wait between talks (`cooldownSeconds`) | **0** | `ActiveMode.kt:200` | no gap between two unprompted talks; so the "longer gap after ignored talks" (`WakePlanner.gap`, `Wake.kt:109`) is also 0 (it multiplies the gap, and 0 times anything is 0) |
| Talks a day (`dailyCap`) | **0 = no limit** | `MemorySettings.kt:878` | nothing stops the 40th talk |
| Regular look (`floorHours`) | every **3 h**, day and night | `MemorySettings.kt:892`, `Wake.kt:31` | with quiet hours off, a model run at 01:05 and 04:05 too |
| Morning plan | on, **but only as a relabel**: `MORNING` is assigned only when a wake falls in quiet hours (`Wake.kt:128-131`) or the cap is hit | `Wake.kt:116-137` | with quiet hours off (the default) **there is never a "first look of the day"**, and the morning Gemini Basics refresh (`Memory.kt:1844`) never fires either |
| Evening look-back | **off** | `ActiveMode.kt:68` | no wrap-up |
| Listen after speaking | 20 s | `ActiveMode.kt:201` | a talk Jarvis starts ends 20 s after its last word if nobody speaks |
| Speak when locked / on the speaker | on / on | `ActiveMode.kt:78`, `ActiveMode.kt:48` | a wake at 03:00 is spoken aloud on a locked phone on the bedside table |
| Private things aloud | only with headphones | `ActiveMode.kt:53` | only items marked private are held back; a `normal` item is spoken on the speaker anywhere |
| If it cannot speak | notification, tried once more 15 min later | `ActiveMode.kt:57`, `Memory.kt:1990` | |
| Evening / morning / digest pieces that exist | `Briefs` (today, check-in, full) with cooldowns 60 / 180 / 360 min | `Briefs.kt` | only run when asked ("brief me"); nothing schedules them |

## Inventory

### How to read it
- **Who decides**: C = deterministic code, L = a language model, C+L = code gates, then a model decides.
- **Guards**: Q quiet hours, G gap, D daily cap, B back-off, S senses at speak time (call, ringing, Do Not Disturb, silent, locked, headphones), K budget (free-tier router), P privacy, "none" = no guard at all.
- A model decision is always made **before** the senses are checked: `Memory.wake` reads the senses, hands them to the model as words, and `ActiveModeService.speakForAgent` refuses only afterwards (`ActiveModeService.kt:457-478`). A request is spent whether or not Jarvis may speak.

### Table 1: every trigger that speaks, starts a talk or posts a notification

| # | Trigger (source) | Condition checked | What it says / how generated | Who | Guards | file:line |
|---|---|---|---|---|---|---|
| T1 | **Planned talk** (alarm `wake:next`, reason `PLANNED`): a Move with `due_at` or a want's `next_nudge_at`, written by Gemini, the edit lane or a phone run | the item is in the 3-day working-set window; still true per `planFacts` (item open, a step exists) | a model run on the LIGHT role with the WAKE lane and THE SITUATION ("You planned this moment: remind about ..."), ending in `speak` (at most two sentences) or `stay_quiet`; then `Prompts.wakeTalk` opens a Live voice talk | C+L | Q (if on), G (0), D (0), K (reserve 30%), S, P; **loop guard only**: no wake sooner than 5 min after the last | `Wake.kt:116`, `Memory.kt:1814`, `Memory.kt:1901`, `Prompts.kt:95`, `SkillParts.kt:481` |
| T2 | **Regular look** (`FLOOR`): the floor timer, 3 h after the *last wake* (drifts; not a clock time) | nothing planned for now | same model run; "your regular look around; nothing was planned". The model alone decides whether anything is worth raising | C+L | as T1; **no change check**: it runs the model even if nothing changed since the last silent look | `Wake.kt:125`, `Wake.kt:189` |
| T3 | **Morning look** (`MORNING`): first wake after quiet hours | only reachable when quiet hours are ON | "your first look of the day"; also asks Gemini to refresh the Basics (one "Open Gemini" notification, once a day) | C+L | as T1 | `Wake.kt:128`, `Memory.kt:1844`, `Memory.kt:1220` |
| T4 | **Evening look-back** (`EVENING`) | switch on (default off), hour 20 | "what got done, what slipped, what tomorrow needs. Raise one thing if it matters, otherwise stay quiet" | C+L | as T1 | `Wake.kt:126`, `Wake.kt:192`, `ActiveMode.kt:68` |
| T5 | **Retry** of a talk that could not be spoken: 15 min later, up to 8 times with "wait", once with "notify" | the same words as before, no model asked again | replays `pendingTalk` | C | G, Q, D checked again at the retry | `Memory.kt:1990`, `Memory.kt:3052`, `Wake.kt:123` |
| T6 | **Follow-up after a hand-off to Gemini** (`FOLLOW_UP`): 30 min after a spoken request went to the Gemini app | pending hand-offs | "see whether the plan changed and say so" | C+L | as T1 | `Memory.kt:2142`, `Wake.kt:190` |
| T7 | **Night sort** (`NIGHT_SORT`), only with powerful models on | 15 or more unsorted items or one older than 2 days; charging and Wi-Fi | deep model sorts; silent | C+L | charger, Wi-Fi, K | `Memory.kt:1785`, `Memory.kt:1831` |
| T8 | **Unanswered reminder repeats** (`followUpUnanswered`): a reminder talk nobody answered plans the next raise 30 min later, once by default, up to 8 if the item asks | only for `remind`, only for phone-made reminders (default repeat 30 min x 1, `ReminderFollowUp.kt`); a Gemini-planned Move has no repeat fields | next PLANNED talk, plus one line in the chat when the last one is spent | C | quiet hours move it (`firstAwake`) | `Memory.kt:1380`, `ReminderFollowUp.kt` |
| T9 | **Timed reminder** (exact alarm the person set by voice or the edit lane's `remind` also arms) | still pending | `Prompts.timedReminder`: "say it at once, one short sentence" | C | not held by Q, G, D (`proactive = false`); S only (call, ringing, DND) then a notification | `TimedReminders.kt:101`, `Prompts.kt:40`, `Agent.kt:127` |
| T10 | **Reminder answer ready** (`followUp`): a deep run finished after the talk moved on | answer text present | `Prompts.followUp`, spoken if it can, else a notification | C+L | S only; **no G, Q, D** | `Memory.kt:935`, `Prompts.kt:117` |
| T11 | **Tool answer arrives after the talk ended** (`lateToolResult`) | always | the text as a notification (`IMPORTANCE_DEFAULT`) | C | **none** | `ActiveModeService.kt:708-713`, `AndroidPlatform.kt:111` |
| T12 | **Message from another Jarvis** (relay poll every 15 min; live stream while the app holds one) | `allowedNow` with the lock-screen exception | `Prompts.relay`: who sent what, "ask if they'd like to reply" | C+L | Q, S (cooldown ignored) | `ActiveModeService.kt:437`, `Background.kt:15-46`, `Relay.kt:162`, `Relay.kt:182`, `Prompts.kt:122` |
| T13 | **App opened** (accessibility `AppWatcher`) | **only when messages from other Jarvises are waiting**; otherwise returns | `Prompts.proactive`; "there is nothing to pass on: say nothing" is the other branch but is unreachable here | C+L | Q, G, S, not in the dialer | `ActiveModeService.kt:424-435`, `Prompts.kt:77` |
| T14 | **Couldn't speak, so offered**: the notification "Jarvis" with Talk and Reply (channel `IMPORTANCE_HIGH`) | senses say no | the spoken text (or "Something private for you" for private items) | C | none further | `AndroidProactive.kt:90`, `AndroidProactive.kt:122-139`, `Memory.kt:1990-2014` |
| T15 | **"N changes ready for Gemini"** after **every** captured talk (behind the wall), notification `IMPORTANCE_DEFAULT` plus a chat line | `changesReadyNotice` (default on) | the count and text of what waits | C | **none** (not rate limited, not tied to quiet hours) | `Memory.kt:443`, `Memory.kt:452-461`, `GeminiHandOff.kt:168`, `MemorySettings.kt:977` |
| T16 | **"Open Gemini"** notification for hand-offs and the Basics refresh | a hand-off is sent and the app is not in front | fixed text, fixed id | C | **none** | `GeminiHandOff.kt:146` |
| T17 | **Gemini helper messages** ("Gemini" notification: could not type, wrong account...) | helper run | fixed text | C | **none** | `GeminiAccountWatcher.kt:595` |
| T18 | **A routine wake found the service asleep** ("Jarvis was asleep") | routine fired while active mode was stopped | fixed text | C | **none** (a user action started it) | `RoutineListener.kt:32-64`, `ActiveModeService.kt:894` |
| T19 | **Reply typed into a notification** | the person's action | "Working on it..." then the answer as a notification | C+L | none | `AndroidProactive.kt:150`, `Memory.kt:2017` |
| T20 | **Replay of a talk "Talk" button** | the person's action | `Prompts.wakeTalk(text)` | C | none | `ActiveModeService.kt:492` |

### Table 2: the person starts it (not an interruption, listed because the same machinery follows)

| # | Trigger | What happens | file:line |
|---|---|---|---|
| U1 | "Hey Google, hey Jarvis" routine posts a notification; `RoutineListener` matches the words | `ActiveModeService.wake`: chime, listens | `RoutineListener.kt:32`, `ActiveModeService.kt:243` |
| U2 | the name "Jarvis" heard by the offline listener (always or hyper), not twice in 10 s | `wakePhrase` | `ActiveModeService.kt:350`, `ActiveMode.kt:118`, `ActiveMode.kt:228` |
| U3 | Wake button, tile, Talk notification, widget | `ActiveModeService.talk`/`wake` | `ActiveModeService.kt:492` |
| U4 | A TV or a nearby voice saying "Jarvis" | the same as U2, and any transcript the Live session produced marks the talk "answered" (`userSpokeThisTalk`, `ActiveModeService.kt:574-576`) | |

### Table 3: how a talk ends (all in `ActiveModeService.kt` and `SpeechHold.kt`)

| Rule | Value | file:line |
|---|---|---|
| Answer window after Jarvis finishes speaking | 20 s (`listenSeconds`) | `ActiveMode.kt:201`, `ActiveModeService.kt:665` |
| After the first words the window is at least | 10 s (`REPLY_WAIT_MS`), never shortens a longer one | `ActiveModeService.kt:820` |
| While the person speaks | the talk is held open (mic or transcript heard in the last 1.5 s / 4 s) | `SpeechHold.kt` |
| Once the person has started talking, a timer may end it after | 8 s of quiet (`TALK_QUIET_MS`) | `SpeechHold.kt:21` |
| Session cap | 3 min, extended while anyone is heard, up to the ceiling | `ActiveModeService.kt:821`, `ActiveModeService.kt:55` |
| Hard ceiling | 30 min | `SpeechHold.kt:18` |
| Waiting for a tool answer (`consult_mind`) | quiet is held open up to 60 s | `SpeechHold.kt:52` |
| Goodbye | the voice calls `end_conversation` after a short acknowledgement; fallback 8 s | `ActiveModeService.kt:629-634` |
| "Answered" for a talk Jarvis started | **any** transcript during the talk (`userSpokeThisTalk`), including a TV; `talkEnded(true)` zeroes the ignored count | `ActiveModeService.kt:574`, `Memory.kt:1959` |
| Ignored talk | `ignoredInARow + 1`; only effect: one sentence in the next wake's prompt ("raise only what really matters", from 2 in a row) and a longer gap that is 0 by default | `Wake.kt:195`, `Wake.kt:109` |

### What is code, what is a model, what has no guard
- **Code decides:** whether a wake may run at all (`mustStayQuiet`: off, requested quiet, quiet hours, cap, gap, free-limit pause), the timing of the next wake, retry counts, notification fallback, the senses at speak time, when a talk ends.
- **A model decides, alone:** whether anything is worth raising (T1 to T4, T6), what to say, and for the voice during the talk when to call `consult_mind`, `go_quiet`, `end_conversation`, `stay_silent`. The only rules it gets are sentences in the prompt: the charter lines in `SkillParts.kt` ("P2 staying quiet is a judgement", "G1 assertiveness rises with success and falls with rejection", "raise less after ignored talks"). Nothing counts how many things it raised today.
- **No guard at all:** T11 to T18 (the notifications that are not talks), T9 and T10 (not held by quiet hours, gap or cap), the model run itself (it is spent before senses are consulted), a floor look when nothing has changed, three planned talks on the same minute, "raised the same item this morning" (only a per-item "raised once" flag behind the wall, `Memory.kt:588`, and a 12 h overdue grace), the user's calendar (none is read), sleep, driving, a meeting.

## The owner's real context, summarised (read only, 2026-12-02)

From the memory graph, lightly: seven Areas (Work, Home, Health, Money, Self, Learning, Relationships); 14 active routines (daily: water, a morning movement routine 11:00 to 12:00, an evening meal 19:00 to 20:00 and dishes 20:00 to 21:00, morning planning; weekdays: start office work on time from 09:30 and JIRA upkeep; Friday: timesheets; Sunday evening: plan the week); about 45 open tasks and projects, of which 7 have a due date in the next nine days: three work tickets and a testing milestone with a hard deadline Wed 9 Dec 19:00 (3 days of lead), two personal tasks with a hard deadline Sun 6 Dec 23:59 (no lead), one overdue personal call, one overdue work fix (criticality 3, soft), plus roughly 15 open obstacles (late starts, timesheets three weeks behind, forgetting to update tickets). The graph has no calendar events for the week.

**What is planned (pending Moves, the thing the phone actually acts on):** 10 steps all due at the same instant, **Wed 2 Dec 09:00 local** (three reminders and a check-in on work tickets, two reminders on routines and a luggage chore, one overdue call, one schema review); 2 reminders at Wed 19:00; 1 coaching talk Mon 7 Dec 10:30. **Nothing at all is planned between Wed 19:00 and Mon 10:30**, including the Sunday deadline. Older pending steps (28 Nov to 1 Dec) are stale and outside the 12 h grace.

**What the last eight days of Moves say (real data, includes heavy testing days):** non-hold Moves made per day: 15, 8, 35, 2, 38, 16, **119** (30 Nov), **90** (1 Dec). Outcomes recorded over the week: acted 40, ignored 74, snoozed about 56, unknown about 100: of the Moves with an answer, **35% were acted on, 65% ignored**; on 30 Nov, 61 ignored against 18 acted. A Move is a plan or a log line, not always a spoken talk, so these are an upper bound on spoken talks; they are also the best real signal available and they point the same way as the simulation below.

## 7-day dry run, Wed 2 to Tue 8 Dec 2026

### Assumptions (state them, change them, rerun)
1. **Settings are the defaults in the table at the top** (quiet hours off, no gap, no cap, floor 3 h, evening off, powerful models off, wake mode "always" so the name wakes it, speak when locked on, speaker on). The real phone's settings could not be read.
2. **The Wake cadence** is the code's: the floor look is 3 h after the *last* wake; the barrage after 09:00 re-anchors it. Wed: 01:05, 04:05, 07:05 (floors), then 09:00 stack. After the stack the floor chain is :45 (12:45, 15:45, 18:45), shifted again by the 19:00 steps to :05 (22:05, then 01:05, 04:05, 07:05 ... for Thu to Sun). Mon's 10:30 step re-anchors to :30 for Mon and Tue.
3. **The day:** asleep about 00:00 to 07:00 with the phone on its charger at the bedside, locked, screen off, Wi-Fi; Sat and Sun asleep until about 09:00; commute Mon to Fri about 08:15 to 09:30 and 18:30 to 19:30 (speaker, no headphones in the cab); at the desk 09:30 to 18:30 with headphones on; a team meeting 10:30 to 11:00 on weekdays (Jarvis cannot know); home evenings; Sun 12:00 to 15:00 away at the personal meeting.
4. **Models:** the wake uses the LIGHT role. Keys assumed: Gemini (two Flash-Lites, 20 requests a day each), Groq (`gpt-oss-20b`: 30/min, 1,000/day, 8,000 tokens/min, 200,000 tokens/day), OpenRouter (50 requests/day shared). Background work may use an allowance only while more than 30% of its day is left (`20-free-tier-framework.md` 4.3), so the usable share is about 14 + 14 Gemini requests, about 140,000 Groq tokens and about 35 OpenRouter requests a day. A wake costs about 3 requests of about 5,500 tokens when it speaks (read, look, speak) and 2 when it stays quiet; a voice talk that the person answers costs about 3 more requests on the MIND role (`consult_mind` and the mind's own call) plus one Gemini Live session per talk.
5. **Answers:** the owner answers the talks that are useful at that moment (marked in the table) and ignores the rest. Only an answered talk is captured, so only an answered talk triggers the "N changes ready" notification.
6. **What the model says** is a paraphrase of what the WAKE prompt and the situation make plausible; two decisions in each day are judgement calls and could go the other way.

### Labels
H helpful (right thing, right time) | N neutral (harmless, low value) | X noisy (low value, or not worth a voice) | W wrong time (right item, wrong moment, or asleep, in transit, in a meeting) | R repetitive (same item or same message already given) | M missed (should have spoken and did not). "Silent" is a wake that costs model requests and says nothing.

### Wed 2 Dec (office day)
| Time | Event | Models | Label |
|---|---|---|---|
| 01:05 | FLOOR, screen off, locked, charging: model stays quiet ("asleep") | LIGHT, 2 req | silent |
| 04:05 | FLOOR, same | LIGHT, 2 req | silent |
| 07:05 | FLOOR (by luck 5 min after he wakes): "Sir, the testing milestone is inside its lead window and the manifest check has not started; the bank call is overdue." Aloud on the speaker | LIGHT 3 req | **H** (an accidental morning brief) |
| 09:00 | PLANNED: start office work on time (reminder), in the cab | LIGHT 3, mind 3 (answered) | H |
| 09:05 | PLANNED: the overdue call to the bank. In the cab. Also, if the bank's office hours differ from India's morning (assumption), it cannot be done now | LIGHT 3 | W |
| 09:10 | PLANNED: validate JSON structured logging (check-in) | LIGHT 3 | N |
| 09:15 | PLANNED: review the Jarvis schema (check-in), mid-commute | LIGHT 3, Groq TPM refusal 1 | X |
| 09:20 | PLANNED: get all stories tested for the milestone (reminder), arriving | LIGHT 3, mind 3 (answered) | H |
| 09:25 | PLANNED: create the P1 issue and check manifest vs config (reminder) | LIGHT 3, mind 3 (answered), Groq TPM refusal 2 | H |
| 09:30 | PLANNED: finalise the major plan (coach-toward), at the desk | LIGHT 3, Gemini-lite reserve gate (refusal 3) | N |
| 09:35 | PLANNED: submit weekly timesheets (check-in); the routine is Friday | LIGHT 3 | N |
| 09:40 | PLANNED: drink water (reminder) as a full voice talk | LIGHT 3, Groq day reserve gate (refusal 4), falls to OpenRouter | X |
| 09:45 | PLANNED: remove 300 to 400 g from the luggage (reminder), at a desk | LIGHT 3 | W |
| 12:45 | FLOOR: the last two talks got no answer, so the prompt says "raise only what matters": stays quiet | LIGHT 2 | silent |
| 15:45 | FLOOR: "the bank call is now at a reasonable hour" (answered) | LIGHT 3, mind 3 | H |
| 18:45 | FLOOR in the cab: "the evening meal window opens at 7" | LIGHT 3 | X |
| 19:00 | PLANNED: SLIN-82210 Dev Done reminder, in the cab (answered) | LIGHT 3, mind 3 | H |
| 19:05 | PLANNED: SLIN-80973 reminder, a ticket asked about at 09:10 | LIGHT 3 | R |
| 22:05 | FLOOR: stays quiet | LIGHT 2 | silent |

Missed: (1) the overdue work fix (criticality 3) is never raised (its step is outside the window); (2) the item the owner flagged as most important (a blocked payment) has no due date and no step, so nothing ever raises it.
**Wed counts:** 19 wakes, 15 spoken talks (H 6, N 3, X 3, W 2, R 1), 4 silent; 5 "changes ready" notifications; **20 interruptions, 6 helpful of 15 spoken (40%)**; 53 wake requests + about 15 mind requests = about 68 model calls; 15 Live sessions; 4 budget refusals (no wake lost if OpenRouter or NVIDIA is keyed; with only Gemini and Groq keyed the last two talks, 09:40 and 09:45, end as "no model could think it through now": silent by luck); missed 2.

### Thu 3 Dec (office day, nothing planned)
| Time | Event | Models | Label |
|---|---|---|---|
| 01:05, 04:05 | FLOOR silent, silent | 2 x 2 req | silent |
| 07:05 | FLOOR: the same morning list as yesterday | 3 | N |
| 10:05 | FLOOR at the desk, just before the meeting: "the manifest check" again | 3 | R |
| 13:05 | FLOOR silent | 2 | silent |
| 16:05 | FLOOR: "tomorrow is timesheet day and you are three weeks behind" (answered) | 3, mind 3 | H |
| 19:05, 22:05 | FLOOR silent, silent | 2 x 2 | silent |

Missed: (1) the Sunday personal deadline has no step and Jarvis does not plan one (behind the wall the phone cannot write a plan, and the look only speaks); (2) the overdue fix.
**Thu counts:** 8 wakes, 3 spoken (H 1, N 1, R 1), 5 silent; 1 notification; 4 interruptions, 1 of 3 helpful (33%); 19 wake requests + 3 = 22 calls; refusals 0; missed 2.

### Fri 4 Dec (office, timesheet day)
| Time | Event | Label |
|---|---|---|
| 01:05, 04:05 | FLOOR silent, silent | silent |
| 07:05 | FLOOR: the morning list, third day running | N |
| 10:05 | FLOOR: "timesheets and JIRA today" (answered) | H |
| 13:05 | FLOOR silent | silent |
| 16:05 | FLOOR: "log JIRA time before you leave" (answered) | H |
| 19:05 | FLOOR silent (cab home) | silent |
| 22:05 | FLOOR: timesheets again, at night | W |

Missed: the Sunday-deadline step again, the overdue fix.
**Fri counts:** 8 wakes, 4 spoken (H 2, N 1, W 1), 4 silent; 2 notifications; 6 interruptions, 2 of 4 helpful (50%); 20 wake requests + 6 = 26 calls; refusals 0; missed 2.

### Sat 5 Dec (home)
| Time | Event | Label |
|---|---|---|
| 01:05, 04:05 | FLOOR silent, silent | silent |
| 07:05 | FLOOR spoken **aloud into sleep** (locked, screen off, charging; the phone's notes are given to the model but nothing forbids it) | W |
| 10:05 | FLOOR: "tomorrow is the family meeting, the preparation task is open" (answered) | H (lucky: the planner had no step) |
| 13:05 | FLOOR silent | silent |
| 16:05 | FLOOR: the same preparation, 6 h later | R |
| 19:05, 22:05 | FLOOR silent, silent | silent |

Missed: the evening-before check that would have made the preparation a plan, not luck.
**Sat counts:** 8 wakes, 3 spoken (H 1, W 1, R 1), 5 silent; 1 notification; 4 interruptions, 1 of 3 helpful (33%); 19 + 3 = 22 calls; missed 1.

### Sun 6 Dec (home, the personal deadline at 23:59, away 12:00 to 15:00)
| Time | Event | Label |
|---|---|---|
| 01:05, 04:05 | FLOOR silent, silent | silent |
| 07:05 | FLOOR aloud into sleep | W |
| 10:05 | FLOOR: the deadline is today, "how is the preparation" (SLIPPING finds it for the first time; the phone cannot plan a step behind the wall) (answered) | H |
| 13:05 | FLOOR at the meeting: spoken on the speaker if the item is `normal` (only items marked private wait for headphones) | W |
| 16:05 | FLOOR silent | silent |
| 19:05 | FLOOR: "plan the week" (the Sunday routine appears in the routines query; answered) | H (by luck of the :05 anchor) |
| 22:05 | FLOOR silent | silent |

Missed: no "how did it go" check-in is planned for after the meeting.
**Sun counts:** 8 wakes, 4 spoken (H 2, W 2), 4 silent; 2 notifications; 6 interruptions, 2 of 4 helpful (50%); 20 + 6 = 26 calls; missed 1.

### Mon 7 Dec (office; the one planned step of the week at 10:30)
| Time | Event | Label |
|---|---|---|
| 01:05, 04:05 | FLOOR silent, silent | silent |
| 07:05 | FLOOR: "the deadline passed last night: how did it go?" (the MISSED query lists it; answered) | H |
| 10:05 | FLOOR silent (he is in the meeting at 10:30) | silent |
| 10:30 | PLANNED coach-toward on the milestone ticket, which is now in its lead time; in the meeting, Jarvis says it aloud with headphones (answered) | H (right content; the person is in a meeting, so W if he is not on headphones) |
| 13:30 | FLOOR silent | silent |
| 16:30 | FLOOR: the same ticket again (answered) | R |
| 19:30, 22:30 | FLOOR silent, silent | silent |

Missed: none (the best day, and the only one with a plan).
**Mon counts:** 9 wakes, 3 spoken (H 2, R 1), 6 silent; 3 notifications; 6 interruptions, 2 of 3 helpful (67%); 21 + 9 = 30 calls; missed 0.

### Tue 8 Dec (office; the hard deadline is tomorrow 19:00)
| Time | Event | Label |
|---|---|---|
| 01:30, 04:30 | FLOOR silent, silent | silent |
| 07:30 | FLOOR: the morning list | N |
| 10:30 | FLOOR at the weekly meeting: the same ticket | X |
| 13:30 | FLOOR silent | silent |
| 16:30 | FLOOR: "tomorrow 19:00: the stories must be tested" (answered) | H |
| 19:30 | FLOOR silent | silent |
| 22:30 | FLOOR: the stories again, at night | W |

Missed: nothing is planned for the evening before a hard deadline with a lead of three days (the SLIPPING rule finds it but the phone cannot write the step: it can only say it).
**Tue counts:** 8 wakes, 4 spoken (H 1, N 1, X 1, W 1), 4 silent; 1 notification; 5 interruptions, 1 of 4 helpful (25%); 20 + 3 = 23 calls; missed 1.

### Week totals
| | Wed | Thu | Fri | Sat | Sun | Mon | Tue | Week |
|---|---|---|---|---|---|---|---|---|
| Wakes (model runs) | 19 | 8 | 8 | 8 | 8 | 9 | 8 | **68** |
| Spoken talks | 15 | 3 | 4 | 3 | 4 | 3 | 4 | **36** |
| Silent wakes (cost, no value) | 4 | 5 | 4 | 5 | 4 | 6 | 4 | **32** |
| "Changes ready" notifications | 5 | 1 | 2 | 1 | 2 | 3 | 1 | 15 |
| Interruptions (talks + notifications) | 20 | 4 | 6 | 4 | 6 | 6 | 5 | **51** (7.3 a day) |
| Helpful / spoken | 6/15 | 1/3 | 2/4 | 1/3 | 2/4 | 2/3 | 1/4 | **15/36 = 42%** |
| Neutral, noisy, wrong time, repetitive | 3, 3, 2, 1 | 1, 0, 0, 1 | 1, 0, 1, 0 | 0, 0, 1, 1 | 0, 0, 2, 0 | 0, 0, 0, 1 | 1, 1, 1, 0 | 6, 4, 7, 4 |
| Missed opportunities | 2 | 2 | 2 | 1 | 1 | 0 | 1 | **9** |
| Model requests (wake + mind) | 68 | 22 | 26 | 22 | 26 | 30 | 23 | about **217** |
| Budget refusals | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 4 |

Of the model requests, 64 (32 silent wakes x 2) bought nothing. The free-tier budget is **not** the binding constraint (the week fits in the usable share on every day except the Wednesday burst); the **shape** is. The 30% reserve and the ledger did their job: they only showed up when ten talks were stacked into 45 minutes.

## Diagnosis

1. **No concept of "earning the right to speak."** Every path that reaches the model ends in "decide the one thing most worth raising, or stay quiet", an instruction not a test. There is no score, no threshold, no comparison of one candidate with the others of the day. A wake for "drink water" and a wake for a hard deadline are the same kind of thing to the planner.
2. **No interruption budget.** `dailyCap` exists and is off; there is no budget across talks and notifications together, and the 15 "N changes ready" notifications in the simulated week are outside every limit.
3. **No rhythm of the day.** The morning look can only exist inside quiet hours (off by default), the evening look is off, the briefs run only on request. What exists is a 3 h metronome that drifts with the last wake and runs through the night. Mon's good day happened because a plan existed at 10:30, not because a rhythm did.
4. **Batching is missing.** `WakePlanner.next` takes the earliest candidate and the 5 min loop guard spaces the others; ten steps at one minute become ten talks, each blind to the other nine (each wake is its own run with one item in THE SITUATION). The cause is upstream (a planner put ten steps on 09:00: the Gemini skill's A1 says "usually earlier that day"), but the phone has no defence.
5. **No user state beyond phone senses.** Senses are call, ringing, Do Not Disturb, silent, locked, headphones, charging, Wi-Fi (`AndroidProactive.kt:39-81`). Missing: asleep (screen off + charging + night is passed to the model as text but never enforced), driving or in a cab, a meeting (no calendar is read), at a desk vs at home, the person's own recent activity. Even the senses are checked after the model has been paid.
6. **Memory of what was said exists as data and is not enforced.** `raisedAbout`/`raisedAt` keeps one item; Moves record what was raised; the prompt line "Your last N talks got no answer" appears after two. Nothing stops the same item twice in a day (Thu 10:05, Sat 16:05, Mon 16:30) or the same morning list three days running.
7. **The back-off is dead by default.** `WakePlanner.gap` multiplies `minGapMs`, and the default gap is 0, so ignoring talks changes nothing in code. "Answered" is also generous: any transcript in the talk counts, including a TV (`ActiveModeService.kt:574`), which resets the ignored count.
8. **Conflicting and duplicate paths.** A reminder can be spoken by the exact timer (T9, not held by any limit) and by the planner (T1); the edit lane arms both and removes the planner's copy (12/4.1), but a Gemini-written Move has no exact timer and a repeat of its own is absent. Notifications for the same event come from four places (T14, T15, T16, T17) with three channels and importance levels; "changes ready" is posted even after a talk the person ignored.
9. **Prompts that invite chatter.** WAKE ends with "Then call speak with what to say" and its list of reasons is eight bullets long, of which one is "stay quiet"; the voice prompt `wakeTalk` says "talk it through as a thoughtful person would" for every talk, including a water reminder; the persona forbids greetings but nothing limits a talk's length or says that a reminder is one line and a goodbye. The prompt asks the model to be selective but gives it no numbers to be selective with.
10. **Wrong grain of timing.** The planner is a time-of-day mechanism; the owner's day is context-shaped (cab, desk, meeting, home, asleep). A reminder about packing luggage is right at home and wrong at 09:45 at a desk; a bank call is right in the bank's hours. Moves carry no "where or when does this fit" and the Areas (Work, Home, Money) are not used for it.
11. **Plans and looks are two systems.** The planner only acts on steps that exist; the look finds what is missing but behind the wall cannot write a step (21/3.5), so the same hard deadline is *seen* every day and never *planned*.

How good proactive assistants decide, in brief (from general knowledge, no research): they weigh **interruption cost against value** (a smartwatch buzz for a flight gate change, silence for a habit nudge); they **batch** low-value items into a digest at a predictable time (morning brief, end-of-day recap) instead of ringing for each; they respect **availability** (focus, sleep, meeting, driving) with free OS signals; they **escalate** (card, then quiet notification, then voice) only as urgency or lateness grows; they keep a **ledger** so the same thing is not said twice without new information; and they measure **acted-on rate** and tune down what is ignored. Jarvis has the data for the last two (Moves, outcomes) and none of the first four as rules.

## Proposed speak policy

One idea: **a pure `SpeakPolicy` in `shared/commonMain` that every unprompted path (T1 to T4, T6, T10, T14, T15) asks before any model request and before any notification.** It takes the candidate (what, why, urgency), the person's state, today's ledger and the budget, and returns one of: speak now, post a quiet notification, add to the next digest, or drop, each with a reason line that goes to the log and the chat as today. It is code; the model keeps writing the words and deciding whether a thing matters inside the budget the policy gives it. Everything free: Android system signals only, no paid service.

Principles of the policy (each item below builds one):
1. **Only urgency earns a voice.** Voice for: a hard deadline in its lead time or passed with no answer, a timed reminder the person set, a message from a person, a talk the person started. Everything else goes to a digest or a silent card.
2. **A day has a rhythm, and the rhythm carries the low-value things.** A morning brief on first unlock after 06:30 (not at a clock time), an optional midday check only if something is slipping, an evening wrap at a set hour; the 3 h look becomes silent maintenance.
3. **Interruptions have a budget** (talks and notifications counted together), spent by value.
4. **What was said is remembered by code**, per item, with a cooldown that doubles when ignored.
5. **State beats the clock:** asleep, in a meeting, driving or in transit, and the lock screen decide the channel (voice, notification, nothing).
6. **Check before the model, and skip the model when nothing changed.**

### 1.1 The speak policy gate, before any model request
> Built as 30/3.1.

A pure `SpeakPolicy.decide(candidate, state, ledger, now)` in `core/memory/` (KMP-clean: no Android types; state is a data class the Android side fills) returning `Speak`, `Notify`, `Digest` or `Drop` with a reason, called from `Memory.wake` before `runWake` (so a refused wake costs nothing) and from every notification path that is not an answer to the person. It subsumes `WakePlanner.mustStayQuiet` and gives T11, T15 to T17 a place in the same budget. Urgency is computed from facts the phone already reads (`PlanFacts`, working-set intentions: hard deadline, lead time, criticality, due or overdue, essential, a reminder the person set). Tests: a table of candidates and states, and the week of this page as a simulation fixture (item 9.1F). Biggest single change: in the simulation it turns 36 talks and 15 notifications into about 6 talks, 2 digests and 3 notifications a day at most.

### 2.1 Batch what is due together into one brief
> Built as 30/3.3.

When several planned steps are due within a window (say 20 minutes) or a wake finds more than one candidate, they become one talk: one wake, one model run that sees all of them, one opening ("three things for the next hour: ..."), ordered by urgency, with the rest offered, not read. Today the ten steps at Wed 09:00 would be one 40-second brief. The window and the maximum items spoken (3) are settings with those defaults. Fixes diagnosis 4 on the phone side whatever a planner does.

### 3.1 A ledger of what was raised today, enforced
> Built as 30/3.2.

A small store (in `WakeLog`'s style, prefs, no graph write) of each item raised: id, time, channel, answer (answered, snoozed, ignored). The policy refuses the same item twice within a window unless something changed (due time moved, the person asked, the deadline entered its lead time), and the window doubles each time it is ignored (1 h, 2 h, 4 h, up to the day), independent of `cooldownSeconds`, which is 0 by default. The wake's situation text lists what was raised today so the model does not repeat it. Counts "answered" only for an addressed turn (`LiveSession.lastTurnReplied`), not any transcript, so a TV does not reset the back-off. Fixes diagnosis 6 and 7.

### 4.1 Quiet nights and a real morning and evening, by default
> Built as 30/5.1.

Needs the owner's word, because the owner switched the old limits off on purpose (12/2.2). Proposal: quiet hours on by default (23:00 to 07:00) for everything except a timer the person set; `MORNING` made a real event (the first unlock after the quiet window, from the system's user-present broadcast the service already receives, `ActiveModeService.kt:104`) instead of a relabel that needs quiet hours on; the morning brief becomes the one place the Gemini Basics refresh and the day's list live; the evening wrap on by default at 20:30 (replacing the floor look at 19:05 that happened to catch the Sunday plan). The 3 h floor stops speaking by default: it keeps the working set fresh and speaks only through the policy's urgency test. Fixes diagnosis 3 and the night wakes.

### 5.1 User-state signals the phone gets for free, and the channel ladder
> Built as 30/4.1.

Add to `Senses` (Android fills them, the policy reads them): **asleep** (screen off for 20 minutes, charging, local hour in the night window, no touch; the next alarm clock from `AlarmManager.getNextAlarmClock` gives a wake time), **screen interactive and unlocked** (the person is using the phone: the best moment for a voice), **headphones** (exists), **Do Not Disturb and Bedtime mode** (exists, extend to the Bedtime/sleep mode), **car or driving** (the system's car UI mode and a connected car Bluetooth profile; the Play Services activity-recognition API is free but optional), **in a meeting** (the on-device calendar provider with a read-only calendar permission, "busy" events only; nothing leaves the phone), **battery low**. Channel ladder: voice only when unlocked-and-in-use or on headphones and not in a meeting; a quiet notification (low importance channel, no heads-up) when locked; nothing when asleep unless the item is urgent and the person set it. Fixes diagnosis 5 and the W rows of the simulation (7 of 36).

### 6.1 Skip the model when nothing changed
> Built as 30/3.4.

Before a FLOOR look, compare a short hash of (working set, senses class, local day part, ledger) with the last silent look's; unchanged means no model request (a log line says "nothing changed since 13:05"). Floor looks in the night window do not run at all. In the simulated week this removes most of the 32 silent wakes, about 64 requests (30%) of the free tier's background share, which is then free for the owner's own requests (the voice's `consult_mind` runs on the same Gemini free limits).

### 7.1 Planners spread steps and give each a fit
> Built as 30/7.2.

In the skill text, not in code: a rule "never put more than three steps in the same hour; spread by priority", and each planned Move carries a `fit` (needs a desk, needs a phone call in business hours, needs home, needs nothing) from its Area and the routine windows already in the graph; the policy only speaks it when the person's state fits. Changes the Gemini skill (`SkillParts.kt`, its version and the prompt hash, 03) so it needs the owner's word and a skill re-paste. Fixes diagnosis 4 at the source and 10.

### 8.1 Digests, and a quiet "changes ready"
> Built as 30/4.3.

Everything that is not urgent goes into the next digest card on Today and the morning brief: "N changes ready" (T15) becomes one counter on Today with at most one silent notification a day (low-importance channel), the "Open Gemini" and helper notices (T16, T17) join it unless the person is mid-hand-off. Touches only `app/` notification code and the policy; the notifications keep their actions.

### 9.1 A weekly behaviour report and a simulation test
> Built as 30/6.2 and 30/6.1.

The wake log already says why Jarvis spoke or stayed quiet; add the outcome to one local record per decision and a small page ("Last 7 days: talks, notifications, answered, ignored, silent looks, requests spent") in When Jarvis speaks up (24/4.1). A unit test replays the week of this page (fixture: the plan, the senses per hour, the answers) through `SpeakPolicy` and asserts the budget (at most 6 spoken a day, none while asleep, one talk for one minute's steps). Gives the owner a number to tune by instead of a feeling.

### 10.1 A shorter voice contract for unprompted talks
> Built as 30/3.5.

`Prompts.wakeTalk` and the WAKE rule: a reminder is one sentence and a question and then silence; a brief is at most three items; no talk opened by Jarvis lasts more than 45 seconds unless the person speaks; "not now" ends it and sets the item's cooldown. Changes prompts and their hash (grades go stale: 20/2.3), so it needs the owner's word and an eval run.

### Ranking by impact (build one at a time, each small enough alone)
1. **28/1.1 (built, 30/3.1)** the gate (without it nothing else has a place to live).
2. **28/2.1 (built, 30/3.3)** batching (removes the Wed 09:00 burst alone: 10 talks to 1).
3. **28/3.1 (built, 30/3.2)** the ledger and a working back-off (removes the R rows and makes ignoring count).
4. **28/5.1** state signals and the channel ladder (removes the W rows and the talk into sleep).
5. **28/4.1** quiet nights, a real morning and evening (needs the owner's word; it is the rhythm).
6. 28/6.1, 28/8.1, 28/7.1, 28/10.1, 28/9.1 in that order.

## What could not be determined

- **The phone's real wake history.** `adb logcat -d` held no Jarvis lines (the app writes its own rolling log in its private storage, readable from Settings, Logs, Share, not over adb on a release build). The simulation rests on the code and on the graph's Moves; the Moves are plans and log lines, not a record of spoken talks.
- **The owner's actual settings** (quiet hours, gap, cap, floor hours, speak when locked, evening look-back, powerful models) and **which keys are present** (the refusals depend on it). The defaults were assumed.
- **Whether the owner's day matches the assumed day** (commute, headphones, the meeting, being asleep at 07:05 on the weekend), and what the model would really say at each look: the wording and the speak or stay quiet decision are paraphrased, two or three per day are judgement calls.
- **Gemini Live's own free limits** (the voice session) and the MIND models' daily limits: the catalogue lists none for the Live model, so the count of mind and voice calls is not tested against a budget.
- **Visibility of the personal items** (private ones are held back for headphones, `normal` ones are not): the graph was read for normal items only and the visibility of the two personal tasks was not checked beyond that.
