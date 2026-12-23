# To-do list: everything still to be done

Back to [the design points](README.md). **2026-12-23:** seven expert reviews merged, then the `human` agent (the acceptance judge)
weighed them as everyday moments over two rounds. Nothing here is started. Nothing is removed without the owner's yes.

Read from code and documents, not run. **(checked)** means read in the code on 2026-12-23; **(unchecked)** means a review reported it and it
has not been confirmed. Nothing has been tried on a phone. `docs/product/` is stale (snapshot 2026-12-16) and was not used as current.

**How to read.** Size: **S** under a day, **M** a few days, **L** more than a week (rough). **Owner:** *decide*, *yes* (a removal),
*phone* (install or try), *voice* (record). Proofs use `mise run tilt:*` only. The owner's "build only, no tests or installs" still stands:
every proof that needs a test run or an install waits until it lifts (T3). Shared code must keep compiling for iOS. Line numbers are approximate.

**Verdict marks.** A "Human:" line is the acceptance judge's answer. All 37 judged to-dos and the 3 new ones (T54–T56) are accepted after
two rounds; the three it did not understand and the two it rejected passed once rewritten (T52 only as off by default). "With catch" means the
catch belongs in the proof. To-dos with no mark are behind the scenes or need only the owner, so it did not judge them. Its closing answer on
using the app after a month was **maybe**: it stays only if Hindi-English is understood and no bill, fee or medicine reminder is ever dropped
for two or three weeks. It is an AI playing a person, not a user test.

## First ten

The judge's ten, in an order that works. The small steps in brackets must come first. Every proof still waits for T3.8.

| # | To-do | Needs first | Can start now? |
|---|---|---|---|
| 1 | T10 Reminders arrive | none | yes |
| 2 | T13 Saved, waiting or not caught, truthfully | none | yes |
| 3 | T22 Fix a wrong guess in seconds | none | yes |
| 4 | T27 Birthdays, fees and chores come back | T10 | after 1 |
| 5 | T26 Bills and payments | T10, [T14 private by default] | after 1 |
| 6 | T28 Find a note or number at once | [T14] | after T14 |
| 7 | T29 "What's pending?" answered short | T28, [T31 one rule for stuck] | after 6 |
| 8 | T17 Answer a reminder without opening | [T19 "not now"], T3.9 | after T19 |
| 9 | T48 Typing works as well as speaking | [T11 nothing lost offline] | part: typed words are always saved and phone rules run; choosing the action waits for the T8 go |
| 10 | T43 One question at most, doubts listed | [T20 "which one?"], T3.2 | part: see below |

**T43 early part:** a small rule in the domain for confirm, one question and item matching, covering only what the app does today (add,
finish, change a date). The full action list, and `ActionRunner` (T44), come later.

## What the person wants

| Id | Want (most important first) | Served by |
|---|---|---|
| W1 | Catch whatever I blurt: half sentences, Hindi-English, no boxes | T7, T8, T11, T12, T13, T20, T23, T39, T40, T47, T48, T54 |
| W2 | Remind at the useful moment: not while driving, not late | T10, T17, T18, T19, T49 |
| W3 | Track money going out and who I owe, warn days early | T24, T26, T27 |
| W4 | "What's pending?" / "What am I forgetting?" answered briefly | T28, T29, T30, T31 |
| W5 | Small people things: promised calls, pickups, medicine refills, birthdays | T24, T27, T46, T55 |
| W6 | Monthly repeats | Built for appointments and must-confirm actions, **not tried** (T1, T10); T26 |
| W7 | The one or two work deadlines that will get me shouted at this week | T10, T29, T31, T32, T49 |
| W8 | Memory drawer: where a paper is, a shoe size, a number; give it back | T28, T33, T34, T35, T46 |
| W9 | Hold vague someday ideas and stay quiet until a lazy Sunday | T19, T25, T49 |
| W10 | An occasional hobby nudge without guilt | T15, T16, T49, T56 |

**Makes them delete the app:** several questions per thing said; instructions or unfamiliar words; Hindi names or mixed speech wrong; long
cheerful speeches, fake praise, red "overdue" counts; one important thing dropped; pay prompts or battery drain.

**Often cannot talk out loud:** desk, meetings, metro, auto or market (also noisy), beside a sleeping partner, near parents or children on
money and health, at relatives' or dinners, a noisy kitchen. So everything must also work by typing or tapping, silently.

## Settled (do not ask the owner again)

- The limit of 8 is for coaching and Focus only; the project list has no limit (requirements §7, §14.3).
- A paused project goes to Archive.
- "Stuck" means no next action, no waiting-for and no coming calendar entry.
- The voice model is Gemini 3.8 Live. Eight doors, action picked in one call.
- Google Home wake and both on-device voices stay.

## Already done (not listed below)

- The domain module, `NowPicker` and the hard rules in it; one speaking policy (`113`–`123`).
- Storage ports, the memory split, screens behind facades, the database adapter in its own module (`124`–`137`).
- Tests no longer read Kotlin source as text (checked); "headphones only" holds incoming messages (`116/1.1`).
- Conversation feed, subtitles, coach home, hand-over session, mode switches, part of the settings diet, "Needs you" list, first removals.
- Outbox: pending changes kept, shadow record, review on the phone, pending tree, recovery, one round of fixes (`138`–`143`).
- "Show all" orb panel (built, not tried). Typed voice trial (decided). The after-talk summary does fall back to other models (checked).

---

## Wave 1: try what is built, decide, measure

<a id="t1"></a>
**T1 · Install and try what was built** · M · owner: phone · W2, W6
- **You notice:** the new round button and its lists work in your hand, or get fixed.
- Do: a yes/no list: orb gestures (`92/3.33`–`3.39`), Show all, quiet orb, payment mode, review and approve, a repeating reminder,
  hand-over session. Also: everything by typing and tapping only; left hand; what draws over what (the coaching window sits under the orb
  layers, sheets above, `LivingShell.kt` ~426 (checked)); panel right-aligned, room around Send and Talk, bars hidden in the bare view (unchecked).
- Proof: the filled list.

<a id="t2"></a>
**T2 · Paste the `jarvis` skill into Gemini again** · S · owner: phone
- **You notice:** "take that back" on something already sent starts working.
- Do: the skill's version number did not change, so the app will not ask. T34 will need another paste.
- Proof: a withdrawn change shows as withdrawn after the next sync.

<a id="t3"></a>
**T3 · Answer the open decisions** · S · owner: decide, yes
- Status: answered by proxy 2026-12-24 (ADR-028), except T3.8 and the crisis helper; T3.11 removal held for the owner.
- **You notice:** nothing yet.
- Questions:
  1. Should a spoken appointment or date change wait for your review? This reverses ADR-020. Until you say, it keeps being written directly.
  2. Is a spoken "yes" still needed for things that wait for review?
  3. Settings: keep about 30 visible (D-107) or cut to five daily ones?
  4. Defaults for "Speak aloud" and "How much may Jarvis start" (D-108, still only leaning).
  5. After Payment mode, should Jarvis tell you what it held back?
  6. Keep the red pill and "overdue" counts? Recommended: plain wording, no counts.
  7. Money or health words on the lock screen? Recommended: never.
  8. When does "build only, no tests or installs" lift?
  9. Snooze: today the screen rules say "never a snooze" but the reminder card has "Snooze 15m". Recommended: one clear "Not now".
  10. The 2-second silence; private titles aloud in public; may Jarvis create a project itself; agendas and read-later: keep or drop; the
      speed classes; the role of the inbox; how much skill text is generated from the rules; folders for areas inside areas (the database
      allows two levels of areas, the screens allow no folder inside a folder; low priority).
  11. Persona pictures filling the screen (T52): you asked for them, the judge rejects them. Keep, and off by default?
  12. What the lock screen may show for something private: "Important reminder", or a short detail you pick (T14)?
- **Removals needing your yes, one by one:** Snooze; timed pause; the actions tag item, order projects, replicate structure, share folder,
  write team guide (recommended: cut the team ones); the "PARA" and "GTD" labels on screen; any other.
- Proof: answers in `docs/DECISIONS.md`.

<a id="t4"></a>
**T4 · One log line per turn** · S · W1
- **You notice:** nothing; later "why did you do that?" has an answer.
- Do: words, stage, choice, result, time, your correction; on the phone, clearable; a replayable sentence set.
- Proof: a log after a day's use.
- Status: built and compiled, not tested or tried (`4e6299c`); gaps in handover 145.

<a id="t5"></a>
**T5 · Battery check for each listening mode** · S · owner: phone
- **You notice:** you know what "always listening" costs before you rely on it.
- Do: a normal day in each of Off, Active and Hyper.
- Proof: a short table; a limit agreed. After: T1.

<a id="t6"></a>
**T6 · Cheap typed check before asking you to record** · S · W1
- **You notice:** you are not asked to record anything for a design that would not fit the free limit.
- Do: in `tools/voice_trial/`: add `other`, use the app's real prompt, add typed chatter, several-request and destructive cases, measure one
  session's set-up tokens and a typed 20-turn talk. Put `set_rant_mode` only in `session`; `confirm_yes` not callable alone.
- Proof: a result; if it fails, stop or shrink the doors before T7.

<a id="t7"></a>
**T7 · Record 40 spoken clips** · S · owner: voice · W1
- **You notice:** nothing yet.
- Do: 15 Hinglish, 8 several requests, 8 chatter, 5 yes or correction, 4 destructive; with Hindi names; in an auto, a market, the metro, on a
  two-wheeler and in the kitchen. About ten lines double as the `86/0.6` voice check. 40 clips is a smoke test, not a measurement.
- Also: add T72's tricky lines as clips made without you; recording them yourself is optional ([7-meaning.md](7-meaning.md)).
- Proof: clips and expected answers checked by you. After: T6.

<a id="t8"></a>
**T8 · Score the clips** · M · owner: decide (go or no-go) · W1
- **You notice:** nothing yet; decides whether the new voice is good enough for real speech.
- Do: build audio replay (the runner sends only text (checked)); run the chosen shape only, into a fresh results file (it skips ids already in
  `results.jsonl` (checked)); log tokens.
- Also: score T72's lines: a doubtful line does not ring, a real grumble rings; Hindi may arrive in Devanagari.
- Proof: quiet clips: action 85% exact, 92% acceptable, details 90%, at most 1 of 8 chatter clips acts, nothing destructive without a tap.
  Noisy clips have their own pass mark; where noisy speech fails, the app shows the words and offers typing. After: T7.

<a id="t9"></a>
**T9 · Close the two "in progress" markers in handover 86** · S · owner: phone
- **You notice:** a copy of your data exists somewhere other than one laptop.
- Do: `86/0.1` still needs a backup copy off the Mac; `86/0.6` closes with T7 and T8.
- Proof: `grep -rn "^> IN PROGRESS" docs/handover` finds nothing and both texts are true. After: T8.

---

## Wave 2: fix what is wrong or missing today

In order of harm. None waits for the redesign.

<a id="t10"></a>
**T10 · Reminders arrive** · M · owner: phone · W2, W6, W7
- Human: yes
- **You notice:** a reminder you set rings, after a restart or an update too; if one was missed, the app says so.
- Do: an alarm that fires during Payment mode is dropped and nothing re-arms it (checked); past alarms are skipped after restart or update
  (checked), so show them as missed; alarms are not set up before the first unlock (checked); add the phone maker's autostart step (none
  found); log late firings. Nothing may suppress a calendar entry or dated reminder (D-107). A spoken catch-up after Payment mode only if T3.5 says yes.
- Proof: on the phone: overnight, doze, restart, swipe away, Payment mode, airplane mode, and a Friday reminder with the app closed and offline.
- Status: built, not tried (`6fb1a23`); before-first-unlock alarms not done.

<a id="t11"></a>
**T11 · Nothing you say is lost offline** · M · W1
- Human: yes, with catch
- **You notice:** with no network you see "kept, not yet read", and it is read later. The typed box always saves.
- Do: a recording is already kept on the phone when recordings are on, but offline speech is never sent or read (checked in part). Keep and
  process it later; keep it when recordings are off until it is read.
- Proof: speak in airplane mode, reconnect, the words appear. Unread words never sit silently: the same day you get one notification
  "something you said is not read yet", it opens your words, and you can set a date by hand. Before T47 and T53.
- Status: built and compiled, not tested or tried (`e14960a`, `720fcab`); gaps in handover 145.

<a id="t12"></a>
**T12 · A half-typed note survives** · S · W1
- Human: yes
- **You notice:** a call, another app, screen lock, Back or Cancel does not wipe what you were typing.
- Do: `CaptureSheet.kt` keeps the text only while the sheet is open (checked).
- Proof: type, leave each way, return.
- Status: built, not compiled (`23fca15`).

<a id="t13"></a>
**T13 · "Saved", "waiting" or "didn't catch that", truthfully** · S · W1
- Human: yes
- **You notice:** Jarvis never says "saved" when it is not.
- Do: voice replies in `VoiceToolsUseCase.kt`, `NowActionUseCase.kt`; the journal offers a private vault by voice and then refuses it.
- Proof: offline, unsupported and unheard cases.
- Status: built, not tried (`7eb1638`, `0552ee5`).

<a id="t14"></a>
**T14 · Nothing private shows or speaks in front of family** · M · owner: decide (T3.7) · W3, W5
- Human: yes, with catch
- **You notice:** on the lock screen a money, health or family thing shows as "Important reminder" (or a short detail you chose), and is not
  said aloud without headphones.
- Do: notifications post full text, visible on the lock screen (checked, `AndroidProactive.kt` ~160); the spoken question path includes private
  items (`VoiceToolsUseCase.kt` `includePrivate = true`); cover nudges, reminders, briefs; private by default; amounts and health never repeated aloud.
- Also: the "Missed: was due" notice (`MissedReminders.kt`) shows the item's text on a locked phone.
- Also: coach nudges on the "speaking up" channel now stay in the shade during Payment mode (`144/1.2`).
- Also: marking talk itself private and keeping it from third-party providers is T60, after this.
- Proof: locked phone, no headphones, each path; an important one can be told apart from an ordinary one at a glance. After: T3.
- Status: built and compiled, not tested or tried (`065a6f0`); gaps in handover 145.

<a id="t15"></a>
**T15 · No guilt** · S · owner: decide (T3.6) · W10
- Status: built and compiled, not tested (not checked on screen); handover 145/37.1.
- Human: yes
- **You notice:** no red counts or "overdue"; instead "Still open: the gas bill. Today, later, or drop?" A miss is silent.
- Do: `CalendarPane.kt` ~297 and ~314, `LivingStrip.kt` ~98, `LivingPhoneData.kt` ~378; no streaks, no badge that grows, no praise speeches.
- Proof: a screen check with several late items.

<a id="t16"></a>
**T16 · Stop the nagging** · M · W2, W10
- Human: yes, with catch
- **You notice:** a few nudges a day at most; an ignored one comes less often; "not now" and "stop for today" work by voice and tap.
- Do: daily cap and back-off for nudges only (never dated reminders), quiet hours and during a call wait, group notifications, new nudge
  types start off.
- Proof: a day's log. A bill, a parent's medicine or anything with a date or marked important never backs off, however often it was
  ignored. After: T10.
- Status: built and compiled, not tested or tried (`bcd4917`); gaps in handover 145.

<a id="t17"></a>
**T17 · Answer a reminder without opening the app** · M · owner: decide (T3.9) · W2
- Status: built and compiled, not tested (not tried from a locked phone); handover 145/37.3, 37.4.
- Human: yes
- **You notice:** tap "Done" or "Not now" on the notification itself, silently.
- Do: notifications offer Talk and Reply only today (checked); the reminder card has Snooze 15m (checked) and stays until you rule.
  Every nudge must be answerable silently. After: T19.
- Proof: each button from a locked phone.

<a id="t18"></a>
**T18 · Not while riding** · M · owner: phone · W2
- Human: yes, with catch
- **You notice:** Jarvis goes quiet when your helmet or car connects, or when you tap before setting off; it ends by itself. Things **you**
  marked "cannot wait" make one short sound and repeat when you stop.
- Do: today only a car screen or car-named Bluetooth is noticed; let you choose your helmet or car Bluetooth; one-tap riding with expiry.
- Proof: a ride with a timed reminder, with no tap while moving. Jarvis never decides by itself what cannot wait.

<a id="t19"></a>
**T19 · "Not now" means gone until then** · M · W2, W9
- Human: yes, with catch
- **You notice:** what you put off leaves your to-do lists and comes back on the day; if you ask what is coming, it is still there.
- Do: future-dated items still show as next actions (checked, `LivingPhoneData.kt` ~1231); an item already sorted and given a new date does not
  return to the in-tray (checked, `WorkingSet.kt` ~347); put it in one clear place instead.
- Proof: put off an insurance payment: not on to-do lists, listed under what is coming with its date, back on the day.
- Status: built and compiled, not tested or tried (`51fb9c4`, `1904b99`); gaps in handover 145.

<a id="t20"></a>
**T20 · "Which one?" instead of a guess** · M · W1
- Human: yes
- **You notice:** with two similar things you get one question with at most three choices, plus "none" or type it. No answer changes nothing.
- Do: first match wins today and can fall back to the last thing mentioned (`NowActionUseCase.kt`, `VoiceEditUseCase.kt`,
  `LivingWorldUseCase.kt`, `Tools.kt` `block_item`); words are kept, the card expires.
- Proof: two matching titles, none, and no answer.
- Status: built and compiled, not tested or tried (`21ecb93`, `4f9832e`); gaps in handover 145.

<a id="t21"></a>
**T21 · Nothing ends or vanishes by accident** · S · owner: decide (T3.2)
- Status: built and compiled, not tested (no offer to keep a project's notes yet); handover 145/37.2.
- Human: yes
- **You notice:** one tap or "yes" before something is ended; ending a project offers to keep its notes.
- Do: `NavigationUseCase.kt` queues an end at once; confirm by tap; a talk or hand-over that was interrupted never counts as a yes.
- Proof: a misheard "finish it" changes nothing.

<a id="t22"></a>
**T22 · Fix a wrong guess in a few seconds** · M · W1
- Human: yes
- **You notice:** beside "Approve" and "Reject" there is "Edit"; you can undo a reject; "Undo" says what it will undo.
- Do: Undo vanishes after 8 s; no Edit and no Undo for Reject in the review list (checked, `HandoverPane.kt`). Doubts you never answer go
  quietly to "For your review".
- Proof: each on the phone.
- Also: big simple buttons for "Not real", Someday or Trash for a wish, and question to task; no guilt over unchecked lines.
- Status: built, not tried (`b437584`, `79eaae0`).

<a id="t23"></a>
**T23 · One direct change no longer skips review for the whole talk** · S · W1
- Human: yes
- **You notice:** a mixed sentence still shows the guessed parts for you to check.
- Do: any change made directly during a talk means nothing from that talk is held (checked, `OutboxReview.planHold`). Whether appointment and
  date changes themselves wait is T45.
- Proof: a talk with one direct change and two others.
- Status: built and compiled, not tested or tried (`1923dd9`, `43d06f3`); gaps in handover 145.

<a id="t24"></a>
**T24 · "Waiting for" and "I owe" come back** · S · W3, W5
- Human: yes
- **You notice:** "Ravi owes me 2000, remind Friday" shows under waiting, by voice or tap, and returns on Friday.
- Do: by voice it becomes an unsorted note; by tap no follow-up date is asked or written (checked: `HorizonsPane.kt` ~275, `ThumbPages.kt`
  ~105, `V2Statements.kt`).
- Proof: both routes, then the date arrives.
- Status: built and compiled, not tested or tried (`0cfee09`, `ec083df`); gaps in handover 145.

<a id="t25"></a>
**T25 · "Someday" stays someday, and can be dropped** · S · W9
- Human: yes
- **You notice:** "someday learn guitar" is kept quietly, and you can throw it away.
- Do: the voice add only keeps the words (`NowActionUseCase.kt`); add Drop on someday items (needs no removal yes: it moves to Archive).
- Proof: add, find, drop.
- Status: built and compiled, not tested or tried (`f63cd65`); gaps in handover 145.

<a id="t26"></a>
**T26 · Bills and payments** · M · W3, W6
- Human: yes, with catch; the changed version accepted in round 2
- **You notice:** "electricity about 1800 on the 10th, every month" warns you some days before; you can change this month's amount in one
  step; if several big payments fall in the same week you hear it early. Nothing is ever paid for you.
- Do: a date with amount, repeat and "warn N days before", on the existing calendar entries. Not in any current design.
- Proof: a monthly bill over two dates with a different amount each time; an unknown amount is allowed; a week with three big ones warns
  once. You set what counts as big. After: T10, T14.
- Status: built and compiled, not tested or tried (`b139e78`); gaps in handover 145.

<a id="t27"></a>
**T27 · Birthdays, fees and repeating chores come back** · M · W3, W5, W6
- Human: yes, with catch (round 2): medicine and gas dates shift, so moving one must be easy and keep the next one right
- **You notice:** a birthday or premium returns every year; maid's salary, gas booking, medicine running out and car service return on
  their own rhythm, with a warning days before.
- Do: repeats are daily, weekdays, weekly, monthly only (checked, `HardRules.kt` ~132); add yearly, "every N days, weeks or months" and
  "days before"; for chores, count from when you last did it.
- Proof: rollover across a year, including 29 February; each of the four chores twice. After: T10.
- Status: built and compiled, not tested or tried (`27ccea2`, `e7f3789`, `65afb2f`); gaps in handover 145.

<a id="t28"></a>
**T28 · Find a note or number at once** · M · W4, W8
- Human: yes
- **You notice:** "where's the policy paper?", spoken or typed, answers straight away, even for what you said five minutes ago.
- Do: search and read-ahead miss unconfirmed changes (checked); results ranked projects, areas, resources, archive (today only archive is
  pushed last (checked)); spoken recall leaves Archive out (checked), include it; respect privacy.
- Also: things you only mentioned are one more kind to find; that part is T58, built together.
- Proof: five kinds of fact, spoken and typed, offline too. After: T14.
- Status: built and compiled, not tested or tried (`0d18810`); gaps in handover 145.

<a id="t29"></a>
**T29 · "What's pending?" answered short** · M · W4, W7
- Human: yes, with catch (round 2): no office deadlines on a Saturday night unless due Monday morning
- **You notice:** the three that will hurt if missed (money, this week's work deadlines, promises; not ordinary chores), then "want the
  rest?"; plain words, no counts.
- Do: one find action over `NowPicker`, in English and Hinglish, spoken and typed.
- Proof: sentence set; with two work deadlines this week, both are named ahead of chores. After: T28, T31.
- Status: built and compiled, not tested or tried (`092f940`); gaps in handover 145.

<a id="t30"></a>
**T30 · "What can I do now?" matches you** · S · W4
- Human: yes, with catch
- **You notice:** you are never asked to say how tired you are; if you pick "errands" or "not much energy" you see things that really fit, or
  the choice is not offered.
- Do: "errands" is offered but not accepted (checked, `LivingV2.kt` ~96, `HardRules.kt` ~87); nothing sets time or energy, so those filters
  have nothing to match (checked). Hiding a filter needs your yes if it counts as a removal.
- Proof: each filter with real items. Showing the shop list by itself when you are out is **not planned**: it needs location, which the app
  does not ask for (checked: no location permission). Say or tap "I am at the shop" instead (T55).
- Status: built and compiled, not tested or tried (`2accba1`); gaps in handover 145.

<a id="t31"></a>
**T31 · Jarvis stops calling something stuck when a date is coming** · M · W4, W7
- Human: yes, after rewrite or as new (round 2)
- **You notice:** if the dentist is booked for Friday, Jarvis does not nag you about teeth; asking and looking at the screen give the same
  answer. The word "stuck" is not shown.
- Do: one domain rule (see "Settled"); today it ignores calendar entries (checked, `AreaHealth.kt` ~99 and ~183, `HardRules.kt` ~78) and
  copies differ. Area screens show a health dot and next actions against the screen rules (§6) (unchecked).
- Proof: one function with tests; old copies gone.
- Status: built and compiled, not tested or tried (`b0c24a9`, `488b9c6`); gaps in handover 145.

<a id="t32"></a>
**T32 · Finishing something never asks you to explain** · S · W7
- Human: yes, after rewrite or as new (round 2)
- **You notice:** you say or tap "done", or leave it, and nothing more is asked. If you add "then collect the receipt", it stays with the
  same job.
- Do: "+ Next action" only drops unlinked words into the in-tray (checked, `ThumbPages.kt` ~185); attach them to the job; never require it.
- Proof: done with no follow-up asked; an added line shows under that job. After: T31.
- Status: built, not compiled (`b4aaa6a`); T31 built since (145/4.1).

<a id="t33"></a>
**T33 · Just ask for anything, paused or saved** · S · W8
- Human: yes, after rewrite or as new (round 2)
- **You notice:** "what happened to the Goa plan?" or "that fridge price" gets it back, spoken or typed, without knowing where it was put.
- Do: paused projects, price, lesson and checklist notes are answered by T28. Separately and quietly, they also show where the screen rules
  say: paused projects are dropped from project folders (checked, `LivingV2.kt` ~195); those note kinds are filtered out of folders (checked,
  `Catalogue.kt` ~91, `LivingV2.kt` ~144).
- Proof: each is found by an everyday question. After: T28.
- Status: screen half built, not compiled (`28eb828`).

<a id="t34"></a>
**T34 · Filing rules Gemini actually has** · M · owner: phone (paste skill) · W8
- **You notice:** moving, finishing and filing things works when handed over; you are never asked which "area" or "category".
- Do: the default skill kernel lacks the text for move, complete-and-extract and file-reference (checked, `GeminiSkill.kt` ~111); add it, take
  the limit of 8 out of filing and audit rules (checked in `HardRules.kt` ~14, `SCHEMA.md` ~95, skill audit text), raise the skill version.
- Proof: each on a throwaway store. Before T35, T46.

<a id="t35"></a>
**T35 · Move, finish-and-keep and file reference really apply** · M · owner: phone · W8
- **You notice:** what you moved is where you moved it, on the phone and after the sync.
- Do: tested apply scripts for these three; does not wait for T44.
- Proof: each operation; the pending view matches the result. After: T34.

<a id="t36"></a>
**T36 · If you sound in real trouble** · S · owner: decide (the helper and number) · safety
- Human: yes, with catch
- **You notice:** plain words, nudges stop, one tap to a person you chose and to the emergency number.
- Do: nothing exists today (checked: no such path found). You supply the helper and number; Jarvis never gives advice as a clinician.
- Also: no persona in this moment, and help is one tap away.
- Proof: test sentences in both languages; cursing at traffic or a bad day at work does **not** trigger it; no false nudge afterwards.

<a id="t37"></a>
**T37 · The first week makes sense** · M · owner: yes for dropped labels
- Human: yes
- **You notice:** empty screens say what to say or type; permissions are asked when needed; everyday words.
- Do: plain words for "Actionable", "Tickler", "Someday", "File to PARA"; dropping the "PARA"/"GTD" labels needs your yes.
- Proof: the `human` agent reads each screen.

<a id="t38"></a>
**T38 · Easy to see and tap** · M
- Human: yes
- **You notice:** bigger buttons and text; it works with the phone's screen reader.
- Do: 44dp targets, 13sp text, screen-reader actions for orb gestures.
- Proof: screen-reader pass on the phone.
- Status: built and compiled, not tested or tried (`fd99e32`, `8ff2dd7`); gaps in handover 145.

<a id="t39"></a>
**T39 · Shorter wait after you stop talking** · S · owner: decide, phone · W1
- Human: yes
- **You notice:** a short command is answered sooner, and a half sentence or a pause is still never cut off.
- Do: `LiveSession.kt` waits 2000 ms (checked). Try early, on its own.
- Proof: measured times; no cut-offs in the clips. After: T3, T4.

<a id="t40"></a>
**T40 · Talking keeps working at the free limit** · M · W1
- Human: yes, with catch
- **You notice:** when the free voice runs out it switches, or says "queued" and later tells you it went through; no error, no pay prompt.
- Do: no live fallback today (checked). Order: 3.8 Live, then 4 Live if it passes T8, then keep the words; record a daily limit if hit.
  Compress a long talk well under 65k tokens a minute; it starts at 104,857 (checked).
- Proof: force a 429 and a retired model; a long talk; every "queued" ends in a "done" or a "could not". After: T8, T11.

<a id="t41"></a>
**T41 · Ask before pressing consent buttons** · S
- **You notice:** during database set-up the phone stops and asks before pressing "Accept".
- Do: `GeminiAccountWatcher.kt` `auraSignInStep` presses Accept and Continue itself (checked).
- Proof: a set-up run stops at consent.
- Status: built, not compiled (`fe58caf`).

<a id="t42"></a>
**T42 · Small faults** · S
- **You notice:** in battery saver the picture still reacts to real moments; otherwise nothing.
- Do: battery saver forces a still picture and drops reactions (checked, `StageKit.kt` ~39) against the screen rules §11; wrong "needs tools"
  flag (`sweepTalk`, `GeminiHandoverSession.kt`) (checked); flaky `InboxWallTest`; emulator task ends with the emulator; only the first
  quiet-hours range counts; second review of the `143` fixes.
- Proof: tests pass repeatedly.
- Status: built and compiled, not tested or tried (`2e74688`); gaps in handover 145.

<a id="t54"></a>
**T54 · Hinglish and Indian names understood the first time** · M · owner: voice · W1
- Human: yes, after rewrite or as new (round 2)
- **You notice:** "Ravi-bhaiya ko kal phone karna" lands with the right name and day, without fixing it afterwards.
- Do: names from memory are already given to the voice and used to correct mishearings (checked, `LiveSession.vocabulary`, `NameFixes.kt`);
  add family, shop and helper names you choose, do the same for typing, and measure.
- Proof: a mark for names and dates in mixed speech, agreed and met on the T7 clips. After: T8.

<a id="t55"></a>
**T55 · One breath, a whole shopping list** · S · W5
- Human: yes, after rewrite or as new (round 2)
- **You notice:** "milk, bread, glue" becomes three things on one list you can tick off; "what do I need from the shop?" reads it back.
- Do: one spoken or typed sentence to several items on the existing checklist notes. Not shared with anyone: the app sends nothing, so your
  partner cannot add to it. A family member's request ("ask Didi", "partner wants the form") is kept as waiting or promised (T24).
- Proof: add, read, tick, spoken and typed. After: T28.
- Status: built and compiled, not tested or tried (`6dfe539`); gaps in handover 145.

<a id="t56"></a>
**T56 · A light hobby nudge, not buried for ever** · S · owner: decide · W9, W10
- Human: yes, after rewrite or as new (round 2)
- **You notice:** now and then on a free day, one "guitar this weekend?" that you can ignore with no comment.
- Do: the first, small piece of T49: a someday item resurfaces at most every few weeks, silent, off in quiet or riding.
- Proof: a dry run over a month. After: T16, T25.

---

## Wave 3: the rules in the centre

<a id="t43"></a>
**T43 · Action list and confirm rules in the domain** · L · W1
- Human: yes, with catch
- **You notice:** never more than one question for one thing you said; doubts wait in the review list.
- Do: `domain/`, beside `TypedChange.kt`: each action with slots, confirm, review, privacy, offline and undo; item matching from T20; the
  one-question rule. Other duplicated rules (re-sorting, model lists) move only as needed. The adapter says what it can run.
- Proof: tests for `route`; a supported action with no way to run fails; iOS compiles. A doubtful date never waits unseen in a list: you
  get it the same day in one notification or in "what's pending". After: T3, T20. Early part: see "First ten".

---

## Wave 4: one way to act

<a id="t44"></a>
**T44 · Every action goes one way** · L · owner: decide · W1
- **You notice:** typed, spoken or tapped gives the same result, and undo works for all of it.
- Do: an `ActionRunner`, moved family by family, daily ones first; at most one question per thing.
- Proof: per family: slots, confirm, outbox or direct, reply, log. After: T43.

<a id="t45"></a>
**T45 · Spoken date changes wait for you** · M · owner: decide (T3.1) · only if yes
- Status: built and compiled for spoken reminder moves, not tested (decided by proxy, ADR-028); handover 145/38.1.
- Human: yes, with catch
- **You notice:** a misheard date shows as "not confirmed" instead of replacing the old one; the old reminder still rings.
- Do: needs an ADR reversing ADR-020; until then direct writing stays.
- Proof: a moved appointment before and after approval. When the old reminder rings, one tap "yes, I moved it" approves and silences it.
  After: T3, T22, T44.

<a id="t46"></a>
**T46 · Talk normally and it gets filed** · M · owner: phone (paste skill) · W5, W8
- Human: yes, after rewrite or as new (round 2)
- **You notice:** you say "we need to sort the school admission" or "the policy is in the brown file", and you can find it later. No command
  words.
- Do: only a task inside a bigger job can be created by script today (checked, `SkillParts.kt`); add new and edited projects, areas and notes.
- Also: only a promise, a date, a place for a thing or an explicit ask is filed; the rest stays as said (T59).
- Proof: everyday sentences, English and Hinglish, on a throwaway store. After: T34, T35.

---

## Wave 5: the eight doors

<a id="t47"></a>
**T47 · Eight doors behind a switch** · L · owner: phone, voice · W1
- Human: yes
- **You notice:** Jarvis picks the right thing far more often; what it cannot do it keeps as words and says so.
- Do: map supported actions to today's handlers, everything else `other`; does not wait for T43 or T44. Follow the rules in
  [5-voice.md](5-voice.md). Today: 28 tools (checked).
- Also: a remark that calls no tool is still kept (T57).
- Proof: T8 pass marks in the app; no half sentence or pause cut off; 20-turn talk inside free limits. After: T8 (go), T4, T11.

<a id="t48"></a>
**T48 · Typing works as well as speaking** · M · W1, W4
- Human: yes
- **You notice:** in a meeting you type the same thing and get the same result; offline your words are still saved.
- Do: phone rules first, then one door's list, spread across free providers; on failure save the words; never require the Decision model.
- Proof: the same sentence set, typed. Alongside T47. After: T11.

---

## Wave 6: the coach

<a id="t49"></a>
**T49 · When Jarvis speaks up, decided in one place** · L · owner: decide · W2, W7, W9, W10
- Human: yes
- **You notice:** fewer, better-timed nudges, one at a time; someday ideas only on a free weekend.
- Do: domain rules for when, whether, what and how hard; learn from nudges you ignored (not from put-offs); keep that even if the memory
  store is recreated. Builds on T16, T18, T36.
- Proof: table tests; a week of use with "why did you do that?" answered. After: T43, T44.

---

## Wave 7: tidy and later screens

<a id="t50"></a>
**T50 · Fewer settings** · M · owner: phone, yes · after T3.3
- Human: yes
- **You notice:** fewer choices, no technical words.
- Do: partly done already; finish what you choose, updating `docs/ui-design/requirements.md`. Proof: screen check.

<a id="t51"></a>
**T51 · Remove what has been replaced** · M · owner: yes, item by item
- **You notice:** nothing, or fewer screens.
- Do: old voice tools and routing layer (after T47), old matchers, unused test helpers (`AppSources.kt`, `CoachSources.kt`,
  `MemorySources.kt`), the persona line sound that never plays (checked). Proof: build and tests pass, one commit each. After: T44, T47.

<a id="t52"></a>
**T52 · Screen items agreed but not built** · M
- Human: yes, as off by default and never over reminders (round 2; rejected in round 1)
- **You notice:** nothing unless you switch it on: persona pictures can fill the screen, never over a reminder. The thumb lists also work
  with the phone unfolded.
- Do: full-screen persona media (requirements §10a), proposed off by default and never over reminders; the arc on an unfolded Fold.
- Proof: screen check; with it off nothing changes. After: T1, T3.

---

## Talk: stray remarks that matter later

Design: [6-talk.md](6-talk.md). Judged once by the `human` agent: **T65 and T67 got "no"** (T65 was rewritten and then got "yes"; T67 stays as your
own request). On using it after a month: **maybe, closer to yes**, and deleted after one dropped bill or one creepy lecture. A rule it
asked to keep, on never volunteering private things: **yes**, but when you ask for a plan, still use money or Papa's knee.

Order: T59, T60, T57, T62, T66, T58, T61, T64, T63, T65, T67. Nothing old is migrated; your old knowledge comes in through T67.

<a id="t59"></a>
**T59 · Chatter makes no work, and nothing that matters is lost** · S · W1, W2
- Human: yes, with catch: "if I never open the list, gas is nearly out still leaves an empty cylinder"
- **You notice:** you ramble and nobody asks anything. Real things to do wait for your review; urgent or dated ones also come back by
  themselves as an ordinary private reminder.
- Do: a domain rule: an idle remark is never a task or a question; a clear thing to do, owed or a date change goes to review after the talk;
  if urgent or dated it also gets a reminder, even unreviewed. An old reminder keeps ringing until a new date is approved. A direct command
  follows T3.1.
- Proof: 20 idle lines give 0 tasks and 0 questions; 20 casual lines ("gas is nearly out", "Ravi owes me 2000") are all in review, none
  lost; the urgent and dated ones ring without the list being opened. After: T10, T14.
- Also: only urgent or dated lines that are not doubtful ring unreviewed (T69); the 20 casual lines still pass.
- Status: built and compiled, not tested or tried (`3fb7ec8`); gaps in handover 145.

<a id="t60"></a>
**T60 · Talk is private and tagged** · M · W3, W5
- Human: yes, with catch: be honest about what still leaves the phone when voice is turned into text
- **You notice:** what you said stays off the lock screen and speaker. You are told plainly: your voice goes to Google to become text; the
  text then goes to no other company unless you allow it.
- Do: every talk capture private by default; a journal entry keeps private or vault (today it becomes `normal`: checked, `Inbox.kt` ~43,
  `JournalUseCase.kt` ~53); third-party providers get no remarks, typed words included (which providers typed chat uses today: unchecked).
- Also: other people's lines are private, deletable and not sent to Gemini filing; listening stops when your talk ends.
- Proof: a vault entry stays vault; a request to a third-party provider holds no remark; the sentence you are shown matches what is sent.
  After: T14.
- Status: built and compiled, not tested or tried (`3c16df3`); gaps in handover 145.

<a id="t57"></a>
**T57 · Every remark is kept and reachable** · M · owner: phone (paste skill) · W1, W8
- Human: yes, with catch: old grumbles must not bury real facts or eat storage
- **You notice:** something trivial said weeks ago is still there, and facts come first.
- Do: pure chatter may not be captured today (checked, `Jarvis.kt` ~107); a talk with nothing to file is marked `discarded` and hidden from
  search (checked, `SkillParts.kt` ~114, `FastReads.kt` ~77): settle it `filed`, with a separate "forgotten" mark; filing reads only the
  first 1,200 characters (checked, `SkillParts.kt` ~564). Rank facts above chatter.
- Also: a talk of only questions is found later (T68); status `kept`, not `filed`, when nothing entered PARA.
- Proof: pure chatter is saved; a line past 1,200 characters is found; a fact outranks six grumbles on the same subject. After: T60.
- Status: built and compiled, not tested or tried (`9002c19`, `00fa652`); gaps in handover 145.

<a id="t62"></a>
**T62 · The talk log lives on the phone** · M · owner: decided · W8
- Human: yes, with catch: two plain lines, not a legal screen; a lost phone must not lose years
- **You notice:** two lines once, saying what is kept and for how long. A new database or a new phone does not lose it.
- Do: an append-only file of your own lines behind a `RemarkLog` port, outside the 30-day chat pruning (checked, `Chats.kt` ~443); the
  database holds a complete copy. Decided: facts and where papers are stay until you say; chatter is let go after 6 to 12 months; when
  unsure it is a fact.
- Also: each line stores `meant` and taken-back marks; the log is raw capture, never folders; no older phone copy keeps a forgotten line.
- Proof: new empty database, then recall; recall after the phone file is restored from the copy; a 31-day-old line is still there. After:
  T57.
- Status: built and compiled, not tested or tried (`674bb64`, `b8fbd3f`); gaps in handover 145.

<a id="t66"></a>
**T66 · A copy of what you said is made without you** · M · owner: decided (database copy, plus export on demand) · W8
- Human: yes, with catch: "I will forget to export until the phone dies"
- **You notice:** nothing to remember; a copy off the phone is made by itself, and export holds what you actually said.
- Do: today export writes the database to a file only when you ask, private things only if switched on, and leaves out phone chats, unsent
  talks and audio (checked, `MemoryExport.kt`, `MemoryScreen.kt` ~88). Add the talk log, and the automatic copy is the database one (no second automatic file).
- Also: the copy and export leave out forgotten lines.
- Proof: the database copy appears with no tap and holds phone log lines and unsent talks; a manual export does too. **Done before anything is removed
  or pruned.** After: T62.
- Status: built and compiled, not tested or tried (`7a978ab`); gaps in handover 145.

<a id="t58"></a>
**T58 · "What did I say about X?" gives the one fact** · M · W4, W8 · part of T28
- Human: yes, with catch: the one fact meant, not six complaints
- **You notice:** one answer with its date, spoken or typed, or "nothing found"; archived things show a badge.
- Do: index single remarks on the phone (search returns 300 characters of a whole talk today: checked, `FastReads.kt` ~78); the quick voice
  lookup stops at filed items (checked, `VoiceToolsUseCase.kt` ~316).
- Also: facts first, questions and doubtful lines badged; a taken-back line is never quoted as true.
- Proof: 10 remarks over 14 days with grumbles around them, English and Hinglish, offline too: the meant fact comes alone. After: T57, T62.
- Status: built and compiled, not tested or tried (`bcdd4e7`); gaps in handover 145.

<a id="t61"></a>
**T61 · "Don't keep this", "forget that", "that changed"** · M · W1, W8
- Human: yes, with catch: "cannot take back" sounds shady; say plainly why
- **You notice:** what you dropped never comes back, the newer statement wins, and Jarvis says plainly what it cannot reach: "a file you
  already saved or gave to Gemini stays there; I cannot open it from here".
- Do: domain rules and `RemarkLog`; forget hides at once; erasing needs a tap and keeps only the IDs; recall says both dates on a change.
- Also: superseded words stay marked and searchable, never quoted as fact; taking back a reminder is T70.
- Proof: forget, then ask and export; contradict, then ask; the limit sentence names what and why. After: T58.
- Status: built and compiled, not tested or tried (`8212e86`); gaps in handover 145.

<a id="t64"></a>
**T64 · Try noticing by hand before building it** · S · owner: decide (go or no-go) · W9
- Human: yes, with catch: two silly out of three and it stops being read
- **You notice:** three suggestions you call useful or silly.
- Do: a Gemini prompt over two weeks of remarks; no app code.
- Also: leave out jokes and doubtful lines, but keep half-joking complaints ("Swiggy is bankrupting us").
- Proof: go only if at least two of three are useful and none lectures or pries. After: T57, T60.

<a id="t63"></a>
**T63 · A plan starts from what you already said** · M · owner: phone (paste skill) · W4, W9
- Human: yes, with catch: mention it lightly, and let me override an old moan
- **You notice:** "last month you mentioned a small budget, still so?", and your answer wins.
- Do: top matching remarks, up to 1.5k tokens, in the plan's own call. When you ask for a plan, health and money are read; quarrels and
  venting only if you raise them.
- Also: plans never build on doubtful or not-mine lines; half-joking complaints count.
- Proof: five earlier remarks, the relevant ones used; an overridden one does not return; nothing private aloud. After: T58, T60.

<a id="t65"></a>
**T65 · Now and then, one plain offer from your own words** · L · owner: decide · W9
- Human: yes, with catch (second round): "I don't know if I'll even do a weekly look back, and if I tap leave it, it better not pop right back up". The first wording got "no"
- **You notice:** in the weekly look-back, once, "Shall I point out things you keep mentioning?" If yes, at most three lines in everyday
  words, such as "you have talked about the leaking tap: do it, later, or leave it?" Never spoken, never notified.
- Do: offered only after a T64 go, inside Weekly Review's creative step, no second list. No "project" or other method words. Quotes are your
  own; "leave it" is not offered again unless you bring it back; a no can be seen and restored; yes keeps it as a note, someday, a date to ask again, or work with a next step (a goal goes to
  Horizons). Never volunteers mood, health, money trouble, drinking, conflict or others' behaviour; never counts how often you said it.
- Also: offers never come from jokes or doubtful lines; half-joking complaints count.
- Proof: an invented quote is refused; nothing applied without yes; the `human` agent judges the offer again. After: T64, T22, T31, T43.

<a id="t67"></a>
**T67 · Your large simple-English document is taken in** · L · owner: decide · low in the order
- Human: no: "who writes a big essay about their old life". **Kept because you asked for it**; the judge would not use it
- **You notice:** you hand over your document; it goes in piece by piece and you can ask about it.
- Do: import into `RemarkLog` in pieces within free limits, marked imported; private parts stay private; nothing becomes a task without a yes.
- Proof: stops at a limit and resumes; 0 tasks without a yes. After: T58, T60, T66.
- Also: doubtful and not-mine lines in the document are never built on.

### Meaning: jokes, grumbles and take-backs

Design: [7-meaning.md](7-meaning.md). Judged by the `human` agent on 2026-12-24. **This round passes only after a messy real week with no
5 am gym alarm and no missed bill.** Order: T73 and T72's sheet first, then T68 to T71.

<a id="t68"></a>
**T68 · Every talk is kept, "?" or not** · S · W1, W8 · owner: decide, yes (removes a rule)
- Status: built and compiled, not tested (not tried); handover 145/30.1.
- Human: yes, with catch: "don't bury real facts under old questions"
- **You notice:** something you only asked about can be found later; punctuation no longer matters.
- Do: drop the "?" test and the skip (`Talk.kt` ~206, `Jarvis.kt` ~107); kept private, no model call after the talk.
- Proof: "did the school fee go up?" alone is found next week, makes no task and logs no filing call; a fact still comes first. After: T60.

<a id="t69"></a>
**T69 · A line you may not mean never rings by itself** · M · W2
- Status: built and compiled, not tested (not tried); handover 145/34.1.
- Human: yes, with catch: "silence one real bill and I'm done"
- **You notice:** a moan or joke sets no alarm; a real bill still rings; at most one quiet "Did you mean this?" a day.
- Do: widen `unsure` in `Mind.kt`; carry it through `OutboxShadow.kt` and `TypedChange` to `RemarkPolicy`; `OutboxReview.kt` alarms and the
  daily notice (no words on it, hidden in Stealth, can be off). Also cover direct voice date writes (which paths exist: to verify first).
- Proof: "I should just quit on Friday" does not ring; "ugh, the fee again, Friday" and "Mum says pay the bill today" ring; TV speech does not;
  a doubtful "move the dentist" keeps the old alarm; offline, no past time rings. iOS compiles. After: T59, T14.

<a id="t70"></a>
**T70 · "I was joking" takes it back** · S · W1
- Status: built and compiled, not tested (not tried); handover 145/35.1.
- Human: yes, with catch: "say exactly which one before deleting"
- **You notice:** a few words, Jarvis names the exact reminder, your yes removes it, with Undo.
- Do: note-taker instruction (`Mind.kt`) and a domain rule for unapproved drafts and their alarms; unanswered stays silent in review.
- Proof: "remind me to resign tomorrow... mazak tha" never rings and the words stay; "Friday, no, Saturday" leaves Saturday; an approved item
  goes to review. After: T69, T22.

<a id="t71"></a>
**T71 · Jarvis does not take the bait** · S · W10
- Status: built and compiled, not tested (Gemini skill unchanged); handover 145/33.1.
- Human: yes, with catch: "don't cheer any plan, be normal"
- **You notice:** no clapping for any plan; it talks normally.
- Do: voice prompt (`Prompts.kt`) and Gemini skill.
- Proof: ten baiting and ordinary plans get no praise and no lecture; baiting ones get no action. After: T73.

<a id="t72"></a>
**T72 · A sheet of everyday tricky lines** · S · W1
- Status: built and compiled, not tested (no voice clips); handover 145/31.1.
- Human: no to recording lines yourself ("no voice-acting homework"); so they are made without you, your recordings optional
- **You notice:** nothing, and no homework; it is needed so a real bill is never silenced.
- Do: 30 lines, English and Hinglish: real grumbles, doubtful lines, harmless and real dark humour, as typed text and computer-voice clips.
  Without your recordings, whether the live voice hears tone stays untried.
- Proof: an expected answer per line; no real bill lost, no real distress missed, at most 2 doubtful alarms. After: none.

<a id="t73"></a>
**T73 · A heavy line is heard even inside a joke** · M · W1 · safety · extends T36
- Status: built and compiled, not tested (no helper or number yet); handover 145/32.1.
- Human: yes, with catch: "'marne ka man hai' in traffic is not a crisis; one calm check, no scene"
- **You notice:** a dark "joke" gets one calm check, not "noted"; ordinary grumbling is left alone.
- Do: a distress check that runs first, apart from the doubt rules; rule in `domain/`, wording in `Prompts.kt` and the skill; the helper and
  number are yours to supply (T36).
- Proof: T72's dark-humour lines, with "mazak tha" after them too. After: T36.

---

## Screens: nobody should be lost

From the trial in [8-screens.md](8-screens.md) (findings F1-F16). This is a redesign of the first screen and every path from it, to "The new
shape" and its visual bar: one focal point per screen, nothing floating over content. The two broken-looking things come first, then the
first screen, then the paths. Judged by the `human` agent: none rejected; its conditions are on each to-do. Each screen change updates `docs/ui-design/requirements.md` in the same
commit. Proofs that need a test run or an install wait for T3.8.

**Build order.** Numbers are names, not the order. To-dos that share a file are built one at a time.

The person wants the first three first, in this order.

1. The one box: T78c, then T91.
2. Today and the one next thing: T78b, T77.
3. No going in circles, a clear hand over, "Answer" fixed: T74, T75, T81.
4. The look and the rest of the first screen: T86, T76a, T78a, T79a, T79b.
5. One set of names: T82a, T82b, T82c.
6. Daily paths: T80, T90, T89, T92, T99.
7. Interruptions: T95, T96, T83.
8. The rest of your life: T93, T98, T100, T94.
9. Setup and settings: T87, T88, T85a, T85b, T97.
10. Last: T84, T76b.

**Needs your yes:** T84, T85a, T87 (only for changing the gate), and any removal inside another to-do.

Every screen uses the places and names in "The new shape". T77, T78, T82, T84 and T85 also update requirements §1a, §9d and Settings.

<a id="t74"></a>
**T74 · Fixing the Gemini warning no longer goes in a circle** · S · F1
- Status: built and compiled, not tested or tried (145/40.1).
- Human: yes, with catch: "say Done, and don't ask me again"
- Also: once Gemini confirms, show "Done" once and never ask again for the same version.
- **You notice:** the warning has one button that does the fix, then says it has asked Gemini.
- Cause (checked in code): the warning (`SkillUpdate.kt` ~102, "open Sync to update") shows on Hand over, which is the old Sync. Its button
  in `living/HandoverPane.kt` ~118 opens the Skill screen. After a recreate, `GeminiSetupScreens.kt` ~87 offers only "Open Sync to Verify",
  which `LivingShell.kt` ~172 sends back to Hand over, with the same warning on top. The real "Verify in Gemini" card (`HandoverPane.kt`
  ~310) sits below the review card and every waiting item. The warning clears only when Gemini writes the new version to memory and the
  phone reads it (`GraphSyncUseCase.kt` ~135), so recreating alone never clears it.
- Do: put the next step inside the warning itself: recreated and not confirmed gives "Check Gemini now" (`reconnectJarvisMemory`), otherwise
  "Update Gemini". The Skill screen calls the same action directly. No text says "open Sync". After the tap, say "Asked Gemini" and,
  if still old on return, "Gemini has not confirmed yet" with Try again. If accessibility is off, that one button comes first.
  `ParaTreeTest.kt` ~348 reads the warning text.
- Done when: "I tapped the one button, and I was never sent back to where I started."
- Proof: from recreated-but-not-confirmed, follow only the offered buttons; no screen repeats; the warning goes after Gemini confirms.

<a id="t75"></a>
**T75 · "Answer" shows the question** · M · F2
- Status: built and compiled, not tested or tried (145/40.2).
- Human: yes, with catch: "one at a time, I tap an answer, and I can say not sure"
- Also: one question on screen, tap answers, and "Not sure", which changes nothing and keeps the question for later.
- **You notice:** you see the questions and can answer them.
- Cause (checked): the count (`CardsUseCase.kt` ~498) adds phone changes, ready changes and talks that need an answer; "Answer"
  (`CoachHomePane.kt` ~251) opens Hand over, which shows none of them as questions.
- Do: list each at the top of that screen with its words and answer buttons. Where the phone does not hold the question's words, say
  "Gemini has a question about ..." with "Answer in Gemini". Never count what cannot be shown.
- Done when: "It said two questions and there were two questions."
- Proof: one case from each of the three sources; count and list match.

<a id="t76a"></a>
**T76a · The round buttons cover nothing** · M · F9, F16
- Status: built the ADR-030 way (circles stay high, screens end above them), compiled, not tried (145/40.13). The bottom strip below is replaced.
- Human: yes
- **You notice:** you can read and tap everything.
- Do: give the two circles their own strip at the bottom that screens and sheets end above (`living/LivingShell.kt`, `ThumbOrb.kt`,
  `ModeOrb.kt`, `LivingKit.kt`). Move what is placed by fixed height with it: Undo and the "which one?" card (bottom 190 dp,
  `LivingShell.kt` ~476, ~502), the short notice (~534) and subtitles. A circle you moved elsewhere keeps room around it or goes back to
  the strip. **Hiding or merging the second circle needs your yes.**
- Done when: "Nothing was hiding under a circle."
- Proof: folded and unfolded, long lists scrolled to the end, large text, with Undo and the choice card up. After: T86.

<a id="t76b"></a>
**T76b · The listening names are plain** · S · F6, F9
- Status: part built: "Always listening" in the app and on the tile and shortcut, "Put buttons back"; the label beside each circle not done (145/40.16).
- Human: yes, with catch: "let me switch it off right there, and show me that it is off"
- Also: where always-listening shows, one tap switches it off in place, and the screen then says it is off.
- **You notice:** "Always listening" instead of "Hyper", and "Put buttons back" if you moved them.
- Do: rename on screens and tiles (`SettingControls.kt`, `OrbPanel.kt`, `UiKit.kt`, `HyperModeTileService.kt`); a plain label beside each
  circle until first used. Hold, pinch and twist stay.
- Done when: "I knew what the listening choices meant."
- Proof: every place that shows the mode uses the same words. After: T76a.

<a id="t77"></a>
**T77 · The first screen has one clear next step** · M · F3, F15, F16
- Status: built and compiled, not tested or tried (145/40.4).
- Human: yes, with catch: "tell me why this one, and let me say not this one"
- Also: one short reason under the thing ("due today", "waiting longest") and "Not this one", which shows the next. "I'm swamped today"
  moves the other undated and movable to-dos to a day it names, with Undo and no blame; appointments, bills and dated school things stay.
  Build before T76a if need be; the card moves into the strip layout when that is built.
- **You notice:** one next thing, plainly the place to start, with buttons that fit it.
- Do: a `NextStep` rule in `domain/` that picks one, in this order: a fix without which your own things cannot work, a question for you, a
  timed thing today, the `NowPicker` choice, else "Add something". It replaces `NeedsYou.decide` (`domain/NeedsYou.kt`), whose order puts
  permissions and the model limit first. `living/CoachHomePane.kt` shows it as the only bright card; the rest folds into one quiet "1 more".
  Buttons by kind: a to-do has Done and Not now (another day, waiting on someone, maybe later, drop; drop asks first); an appointment has
  Move and Cancel (asks first), never a tick.
- Done when: "I knew where to start without reading anything else."
- Proof: rule tests for each case and kind, a locked screen and Payment mode (both show nothing new); iOS compiles; the `human` agent is
  asked "what would you do now?" and answers with the card. After: none.

<a id="t78a"></a>
**T78a · The app says hello** · S · F12
- Status: built and compiled, not tested or tried (145/40.6).
- Human: yes, with catch: "one short line, not the same every day"
- Also: one short line, on screen only, that varies by day.
- **You notice:** a written hello when you open it.
- Do: the greeting already exists but is hidden on the first screen (checked, `LivingShell.kt` ~329): show it, on screen only, never spoken
  (ADR-028), labelled as a Jarvis line. The coach picture stays on by default.
- Done when: "It said hello."
- Proof: morning and evening; nothing spoken on open. After: T77.

<a id="t78b"></a>
**T78b · Today in three lines, and notes to sort** · M · F13
- Status: built and compiled, not tested or tried (145/40.4).
- Human: yes, with catch: "what matters most first; a bill or a school date must still jump out"
- Also: order the lines by what matters; the notes line stays small; a bill or dated school thing stands out; the waiting line also says
  who owes you a reply and what hangs on someone else.
- **You notice:** your next timed thing, how many to-dos, who you are waiting for, and "3 notes to sort".
- Do: on `CoachHomePane.kt`, each line opens its place; the sort line shows only above zero. Unfolded, the right half already shows today
  (`LivingShell.kt` ~383), so the three lines are not repeated there.
- Done when: "I saw my day at a glance, once."
- Proof: empty day; folded and unfolded; private words hidden when locked. After: none.

<a id="t78c"></a>
**T78c · One place to talk to the coach** · M · F14
- Status: built and compiled, not tested or tried (145/40.3).
- Human: yes, with catch: "one box for everything; tell me what you saved and where, and let me say I didn't mean that"
- Also: this and T91 are **one box**, not two. Quick add by typing or voice from it. After each, one line says what was saved and where
  ("Saved in To do: call the school"), with a visible "I didn't mean that" to fix or take back what was heard (uses T70).
- **You notice:** one box to say or type, with the coach's last words above it.
- Do: "Say or type here" with "Add"; tapping the last words opens the whole conversation; "What did I say?" opens Ask. **Dropping the "Full
  talk" and "Calendar" buttons needs your yes.**
- Done when: "I knew where to talk to it."
- Proof: typed and spoken add, fix and take back; Payment mode and locked screen show nothing new. After: none.

<a id="t79a"></a>
**T79a · Back keeps your place** · M · F11, F1
- Status: built and compiled, not tested or tried (145/40.6).
- Human: yes
- **You notice:** Back returns to the screen you came from, scrolled where you left it.
- Cause (checked): `MainActivity.kt` ~119 swaps the living screens and the settings forms with no saved state, so returning starts again at
  the first screen; `LivingShell.kt` ~198 empties the Back list when a screen is asked for by name.
- Do: one Back history for both kinds of screen.
- Done when: "I pressed Back and I was where I had just been."
- Proof: Hand over, Skill, Back; Settings two levels deep and back; Back from a notification's screen.

<a id="t79b"></a>
**T79b · Every way of going back does the same** · S · F11
- Status: built and compiled, not tested or tried; "left the app from settings" not reproduced (145/40.6).
- Human: yes
- **You notice:** the round button's slide-down and the phone's Back agree.
- Do: the circle has its own Back path (checked, `LivingShell.kt` ~446): make it use the same history; sheets and panels close first; only
  the first screen leaves the app. The trial's "left the app from settings" was not found by reading; reproduce it first.
- Done when: "Back never surprised me."
- Proof: each screen, both ways, same result. After: T79a.

<a id="t80"></a>
**T80 · Today never looks empty when you have things to do** · S · F3, F13
- Status: built and compiled, not tested or tried (145/40.8).
- Human: yes, with catch: "three is enough"
- **You notice:** today shows your to-dos with no date, set apart from timed things.
- Do: in `living/CalendarPane.kt` ~524, under the timed things on today only, show up to three `NowPicker` items and "See all"; say
  "Nothing scheduled" only when the list is empty too. No clock time on them. Update requirements §4.
- Done when: "My to-do list was right there."
- Proof: today with and without timed things and to-dos; another day shows none of them.

<a id="t81"></a>
**T81 · Hand over fits one glance** · M · F4
- Status: built and compiled, not tested or tried (145/40.5).
- Human: yes, with catch: "send what, to whom, why? and don't make me check 17 things"
- Also: one plain line says what is sent, to Gemini, and why (so it files them). Checking is offered, never required to send; unchecked
  changes are not applied and wait.
- **You notice:** what to check, one "Send to Gemini", and "More".
- Do: `HandoverPane.kt`: order is problem with its fix, questions, things to check, "to send" count (tap to open), "Send to Gemini" (today's
  `handOffBacklog`). Under "More": the temporary chat, queue-a-request buttons, reconnect, accessibility, account, test, snapshot. One
  bright button at a time. Moving is not removing; **removing any of these needs your yes**.
- Done when: "I saw what was going and pressed send."
- Proof: folded screen with 17 items to send: the send button is visible or one short scroll away; every old control is still reachable.
  After: T74, T75.

<a id="t82a"></a>
**T82a · The ways in use one set of names** · M · F6, F13
- Status: built and compiled, not tested or tried (145/40.7).
- Human: yes
- **You notice:** the circle's arc, "Show all" and the trail at the top call each place the same thing.
- Do: names from the places list in "The new shape": the arc (`LivingShell.kt` ~220, which "Show all" in `OrbPanel.kt` repeats),
  `Breadcrumb.kt`. Labels only; spoken old names keep working.
- Done when: "The same place had the same name."
- Proof: every entry matches the list. After: T77.

<a id="t82b"></a>
**T82b · Everyday words inside the screens** · M · F6
- Status: part built: the living screens' labels; the settings forms (Contract, Core Kernel) unchanged (145/40.10).
- Human: yes
- **You notice:** no word you have to look up.
- Do: `HorizonsPane.kt`, `QueueSheet.kt`, `EngagePane.kt`, `ParaPane.kt`, `ReviewFlow.kt`: the plain names in "The new shape", Drift "Off
  track", Actionable "Something to do?". Drop "Contract v27", "Core Kernel" and character counts from what you read (kept in Diagnostics).
  Retire requirements §1a's rule that every block shows a method label (ADR-028 (13); the code already hides them, `LivingKit.kt` ~124).
- Done when: "Every button said what it would do."
- Proof: a word list checked on each screen. After: T82a.

<a id="t82c"></a>
**T82c · Help and notifications name real places** · S · F10
- Status: built and compiled, not tested or tried (145/40.7).
- Human: yes
- **You notice:** nothing points to a place that does not exist.
- Do: replace every "Gemini tab" and "Sync tab" with the real name (`HelpGuide.kt`, `GeminiHandOff.kt`, `AndroidProactive.kt`,
  `GeminiSteps.kt`, `Whisper.kt`, `NavigationUseCase.kt`, `SkillUpdate.kt`). iOS compiles.
- Done when: "Help sent me somewhere I could find."
- Proof: Help and notification texts checked against the places list. After: T82a.

<a id="t83"></a>
**T83 · Nothing alarms or nags** · S · F7, F8, F15
- Status: built in part: red only for a deadline at risk or a failed save, the look-back is one question; "every warning has its fix button" not checked (145/40.10).
- Human: yes, with catch: "calm, but a bill or a school date must still stand out"
- Also: a bill or dated school thing stays clearly marked; calm does not mean hidden.
- **You notice:** old changes read "Not sent since Tuesday. Nothing is lost." in a calm colour; the weekly look-back is one question,
  "Want to look at your week?", with "Start" and "Not now" (which offers again tomorrow).
- Do: `QueueView.kt` ~177 turns age over 12 hours or 10 items into urgent; keep red for a failed save or a deadline at risk, and give every
  warning its fix button. Reword the look-back offer and first step (`living/ReviewStepper.kt`, `ReviewFlow.kt`, the Today banner), with no
  counts. All steps stay; **dropping a step needs your yes**.
- Done when: "I did not think I had lost anything, and nothing told me off."
- Proof: table test on age, count, failed write and deadline; "Not now" says "tomorrow" and returns then; iOS compiles.

<a id="t84"></a>
**T84 · "Show all" is one short list** · M · owner: yes (changes what you asked for) · F5, F13
- Status: built (ADR-029 rows), compiled, not tried; side bubbles keep their look (145/40.9).
- Human: yes, with catch: "six rows I understand without opening them"
- **You notice:** six rows you understand without opening them.
- Do: `living/OrbPanel.kt`: Today, To do, To sort, Things I'm working on, Ask, More, each with a few plain words under it. "Add" is a
  button. More holds Parts of life, Kept, Settings, quiet, listening, speaking, how much Jarvis starts, My day, setup and Stop everything;
  "Now" and "Calendar" are one "Today". **Removing a row or bubble needs your yes.**
- Done when: "I found it without opening every row."
- Proof: every place reachable today is still reachable; no two entries open the same screen. After: T82a.

<a id="t85a"></a>
**T85a · Settings shows five daily things** · M · owner: yes (which five; every removal) · F4, F6 · the screen half of T50
- Status: built, compiled, not tried (145/40.9).
- Human: yes, with catch: "stop listening has to be one of the five"
- Also: the Listening row offers "Stop listening" in those words.
- **You notice:** five choices, then "Setup and repair".
- Do: ADR-028 (3) says five. Proposed: Quiet, Listening, Speak aloud, My day, Stop everything. Everything else moves under "Setup and
  repair". Files: `SettingsScreen.kt`, `SettingsHubs.kt`, `living/LivingSettingsSheet.kt`. Update requirements Settings.
- Done when: "I did not meet anything I was afraid to touch."
- Proof: every setting is still reachable. After: T82a.

<a id="t85b"></a>
**T85b · No machinery on the Settings screen** · S · F6
- Status: built, compiled, not tried (145/40.9).
- Human: yes
- **You notice:** no versions, models or database words until you go looking.
- Do: row summaries and marks in the same files say only whether something needs you, in plain words.
- Done when: "Nothing there needed explaining."
- Proof: the first Settings screen has no word from the "never wants to see" list. After: T85a.

<a id="t86"></a>
**T86 · One look for everything** · M · F16
- Status: part built: no text under 13 sp, two corner sizes and the 4/8/12/16/24 gaps in the coach screens. Type roles, one button set and one empty state not done (145/40.6, 145/40.17).
- Human: yes
- **You notice:** screens look like one app, readable, with one obvious button.
- Do: in `living/LivingKit.kt` and `UiKit.kt`: six type roles, nothing under 13 sp (12 and 11 sp exist today, checked), spacing
  4/8/12/16/24, two corner sizes, one button set, one filled button per screen, one empty state, motion only for real events. Red means drop
  only (requirements §13).
- Done when: "It looked like one app, and I saw where to tap."
- Proof: each screen uses the shared parts; folded, large text.

<a id="t87"></a>
**T87 · First run asks one thing at a time** · M · owner: yes to change the gate · F4
- Status: built, compiled, not tried: no gate, "Later", and the sentence by the box until first use (145/40.9, 145/40.16).
- Human: yes, with catch: "Later must not mean again in an hour"
- Also: "Later" does not come back within hours (next day at the soonest). One plain sentence says what Jarvis does with what it hears, the
  same truth as T60, and it is shown by the box the first time too.
- **You notice:** one step, why it is needed, and "Later".
- Do: `SetupGateScreen.kt`, the key screen in `MainActivity.kt`, `SetupScreen.kt`. Today every missing item is listed at once, with "Skip
  for now" until the app is closed. **Changing what blocks you, or remembering "Later", needs your yes.**
- Done when: "I was never shown a wall of switches."
- Proof: fresh install path, each step, Later. After: T86.

<a id="t88"></a>
**T88 · Permissions and wake set-up go step by step** · M · F4, F6
- Status: part built: a one-step card on Permissions with "Later" until tomorrow; the wake set-up pages unchanged (145/40.14).
- Human: yes, with catch: "Later must not mean again in an hour"
- Also: a step left for later is not raised again within hours.
- **You notice:** one step, what to tap on the phone's page, then a tick.
- Do: `PermissionsScreen.kt`, `RoutineScreen.kt`, `PreflightUi.kt`. Every existing step stays.
- Done when: "I finished it without asking anyone."
- Proof: each step from off to on. After: T86.

<a id="t89"></a>
**T89 · Sorting asks one plain question** · M · F6
- Status: built and compiled, not tested or tried (145/40.11).
- Human: yes, with catch: "guess for me, let me skip, let me stop"
- Also: each note shows a marked guess (nothing applied until tapped), "Skip", and stop at any time with the rest kept.
- **You notice:** "What is this?", "3 of 12", and at the end "All sorted".
- Do: `living/HorizonsPane.kt` (To sort): plain choices: do it now (under two minutes), do it later, on a date, waiting on someone, a bigger
  thing, keep for later, maybe later, bin it (asks first). A second question only when the choice needs it. Update requirements §8.
- Done when: "I sorted them without learning a system."
- Proof: every current outcome is still reachable; count reaches "All sorted". After: T82b.

<a id="t90"></a>
**T90 · Checking a change is old, new, yes or no** · S · F4
- Status: built, compiled, not tried: Yes, Change, No; the edit pop-up shows what it was (145/40.8, 145/40.14).
- Human: yes
- **You notice:** what it was, what it will be, then Yes, Change, No.
- Do: the review card in `HandoverPane.kt`, `QueueSheet.kt`, `ReviewEdit.kt`; No keeps its Undo.
- Done when: "I knew what I was agreeing to."
- Proof: date move, new item, removal. After: T81.

<a id="t91"></a>
**T91 · Ask and talk are one calm place** · M · F13, F14
- Status: built and compiled, not tested or tried (145/40.3).
- Human: yes, with catch: "the same one box, and answer me in a sentence, not a list of things I said"
- Also: it is the box of T78c, not a second one. "Where is the paper?", "what was the price?", "what did I promise?" are answered from the
  talk log (T57, T58, T62) in one sentence with its date, never a list of raw remarks.
- **You notice:** one "Ask": type or speak, find what you said or talk to the coach.
- Do: `living/LivingSearchPane.kt`, `CoachPane.kt`; both stay, behind one name and entry.
- Done when: "I did not have to choose between search and chat."
- Proof: recall and talk from the same place, offline recall too. After: T78c.

<a id="t92"></a>
**T92 · To do is easy to act on** · M · F3
- Status: built in part: Waiting for has "It arrived" and "Nudge"; Next keeps its swipe for "Not now" (145/40.10).
- Human: yes
- Also: Waiting for shows what hangs on someone else and who owes you a reply.
- **You notice:** tick, Not now, Undo; who you are waiting for and since when.
- Do: `living/EngagePane.kt`, `ThumbPages.kt`: Done with Undo; Not now as in T77; Waiting for shows who, since when and "Nudge" (reminds you
  to ask; the app sends nothing to anyone); Lists keep Reset.
- Done when: "I cleared a thing and could take it back."
- Proof: each action and its Undo. After: T86.

<a id="t93"></a>
**T93 · What you work on and what you keep look alike** · M · F5, F13
- Status: part built: the part-of-life page uses the plain names; list rows and project pages not yet one style (145/40.15).
- Human: yes, with catch: "finished things must never vanish"
- Also: finished things stay findable, in "Finished and old" and by asking.
- **You notice:** one kind of list and page; "No next step" where there is none.
- Do: `HorizonsPane.kt`, `ProjectPane.kt`, `AreaPane.kt`, `ParaPane.kt`: one row and page style for Things I'm working on, Parts of life and
  Kept, including Finished and old; Maybe later apart.
- Done when: "I knew how one worked, so I knew them all."
- Proof: everything reachable today still is. After: T86, T82b.

<a id="t94"></a>
**T94 · Day plan, journal and look-back go step by step** · M · F7
- Status: part built: the look-back already goes step by step and resumes; the journal keeps a half-written entry and ends "That's done"; the day plan is unchanged (145/40.15).
- Human: yes, with catch: "two minutes, and I can leave halfway"
- Also: each takes about two minutes on the short path and can be left halfway and picked up.
- **You notice:** one step at a time, ending "That's done".
- Do: `living/DayPlanFlow.kt`, `JournalFlow.kt`, `ReviewStepper.kt`, `ReviewFlow.kt`. All steps stay; **dropping one needs your yes**.
- Done when: "I knew how far I was and when I had finished."
- Proof: finish and resume each. After: T83, T86.

<a id="t95"></a>
**T95 · Reminders speak plainly** · S · F8, F15
- Status: built on the card and full screen, compiled, not tried; the notification keeps its two buttons (145/40.8).
- Human: yes, with catch: "let me pick when, in one tap"
- Also: "Not now" offers a few times to come back, one tap each (in 15 minutes, this evening, tomorrow), on the card and full screen.
- **You notice:** what it is, "Done", and "Not now, back at 3:45".
- Do: `FullScreenPersonaAlertActivity.kt` ~135 styles "Not now" red and silently waits 15 minutes; `ReminderCard.kt` ~152 does the same
  silently. Make it calm and say when (requirements §13). Notification actions (`ReminderActionReceiver.kt`) keep two buttons; lock screen
  words unchanged.
- Done when: "I knew it would come back, and when."
- Proof: card, full screen, notification, locked. After: T86.

<a id="t96"></a>
**T96 · Pop-ups match** · M · F16
- Status: part built: add, drop and edit pop-ups use one question and one bright button; coaching windows and the queue unchanged (145/40.14).
- Human: yes
- **You notice:** every pop-up has one question, one bright button and a way out.
- Do: `PaymentDialog.kt`, `CoachingWindows.kt`, `ItemSheet.kt`, `CaptureSheet.kt`, `ReviewEdit.kt`, `QueueSheet.kt` use T86's parts.
- Done when: "They all worked the same way."
- Proof: each opened and closed by button and Back; typed text survives. After: T86, T79b.

<a id="t97"></a>
**T97 · Setup and repair is grouped by problem** · M · F4, F6
- Status: built, compiled, not tried (145/40.9).
- Human: yes
- **You notice:** "It does not hear me", "Reminders do not come", "Gemini is not updating", "My data"; the fix is inside.
- Do: the inside of T85a's page (`SettingsHubs.kt`); every old control stays under one heading or "Everything else".
- Done when: "I looked for my problem, not for a part's name."
- Proof: every setting still reachable. After: T85a.

<a id="t98"></a>
**T98 · Your life, part by part** · M · F13
- Status: built, compiled, not tried: a part of life shows Working on, Next, Waiting for and Kept (145/40.15).
- Human: yes, with catch: "kids, parents, me, or whatever I call them"
- Also: kids, parents, me or hobby, or your own names; suggested, never made without your tap.
- **You notice:** home, health, money, work, family: what is next, waiting and kept in each.
- Do: "Parts of life" from your existing areas (`AreaPane.kt`, `ParaPane.kt`); the app invents none and creates nothing without asking.
- Done when: "I opened money and saw everything about money."
- Proof: an area with to-dos, waiting and notes, and an empty one. After: T93.

<a id="t99"></a>
**T99 · "Where are you?" narrows the list** · S · F3
- Status: built and compiled, not tested or tried (145/40.8).
- Human: yes, with catch: "one tap, and I can ignore it"
- Also: one tap, never asked as a question you must answer; ignoring it shows everything.
- **You notice:** At home, Out, Five minutes, Everything.
- Do: plain chips on To do over the contexts and time filter that exist (`EngagePane.kt`, `LivingV2.kt`); your own contexts stay; something
  with no value still shows.
- Done when: "It showed what I could do right here."
- Proof: each chip against a mixed list. After: T92.

<a id="t100"></a>
**T100 · Finishing something keeps what is useful** · S · F13
- Status: built in part: plain words on the existing flow; not offered at every place you finish (145/40.10).
- Human: yes, with catch: "finished things must never vanish"
- Also: nothing is deleted on finishing; it can be found and brought back.
- **You notice:** "Finished. Keep anything from it?", then it moves to Finished and old.
- Do: the existing "Complete and extract" (`ParaPane.kt` ~167) in plain words, offered where you finish it; "Keep all" or pick.
- Done when: "Nothing useful went missing."
- Proof: finish with and without notes; bring it back. After: T93.

---

<a id="redraw"></a>
## One screen that redraws itself

From [9-redraw.md](9-redraw.md) and its [pictures](9-redraw-mockups.html). It builds on T74–T100: same places, names and rules, one screen
that changes shape. The `human` agent said "yes, have it built" (by proxy). Each screen change updates `docs/ui-design/requirements.md`
in the same commit. Proofs that need a test run or an install wait for T3.8.

**Build order:** T121 before any release. Then T101, T112, T113, T102, T104, T103, T105, T107, T106, T108, T109, T110, T111, then T114, T116, T115, T117, T118, T119, T120, T122, T123, T124, T125, T126. One at a time where they share a file.

<a id="t101"></a>
**T101 · One description of the screen, and one rule for what leads** · M · F12, F16
- Status: built, compiled, not tested or tried; unit cases not written (145/40.21).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** nothing yet.
- Do: in `domain`, a screen as shape, lines, actions and why, with no UI types; change `NextStep` to the order in 9-redraw.md (due today or late comes before questions and timed things); at most one card, three day lines, two doors.
- Done when: "The same things always give the same screen."
- Proof: unit cases for each moment, a very full day and an empty one. After: none.

<a id="t102"></a>
**T102 · The day shape, the bar that never moves, and "Listening"** · L · F9, F16
- Status: built, compiled, not seen on a phone or unfolded: bar, "Listening" word, talk circle docked with hold-and-slide kept (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- Also: nothing behind the text (ADR-032); quiet-for-a-while and Payment mode must still be reachable; decide what the talk circle's hold and slide do before removing a circle.
- **You notice:** a calm written day, the talk circle beside the box, the word Listening at the top, no floating circles.
- Do: draw the day shape in Compose behind a switch; bar with My day, box, talk, Everything; Listening / Not listening at the top replaces the second circle (yes by proxy).
- Done when: "I know where to tap, and I can stop it listening."
- Proof: folded and unfolded, light and dark, against the pictures; large text. After: T101.

<a id="t104"></a>
**T104 · It changes only when you act, and My day always brings you back** · S · F11
- Status: built, compiled, not tried (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** nothing moves under your finger.
- Do: redraw on opening or your own action; a late answer shows "Show" in the why line; My day returns from anywhere; Back restores the last view and typed words.
- Done when: "It never jumped while I was tapping."
- Proof: a late answer arriving while typing, scrolling and resting. After: T102.

<a id="t103"></a>
**T103 · The morning, however full your life is** · M · F3, F12, F15
- Status: built in part: sentence, card, three lines, two doors; the unfolded layout is unchanged (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** one sentence, one thing to start with, two lines about today, at most two quiet doors.
- Do: a new day returns to My day; sentences from fixed templates, no model call; the card's thing is not repeated; unfolded shows today once; never show the open total.
- Done when: "It did not scare me."
- Proof: 68 open, 4 waiting, 2 questions, 17 to hand over; also nothing at all. After: T101, T102, T104.

<a id="t105"></a>
**T105 · Something suddenly remembered is kept, with a date only if you pick one** · M · W1
- Status: built, compiled, not tried; a picked date is a phone reminder, and Undo is the shell's usual one where the capture makes a change (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** "Got it", Undo, and choices that name the date.
- Do: choice shape over the existing capture and date paths; only Undo, no "Not that".
- Done when: "I said it and it was not lost."
- Proof: offline too; undo; no date picked. After: T102.

<a id="t107"></a>
**T107 · "I'm swamped today" asks first** · S · W4
- Status: built, compiled, not tried (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** what would move, "Keep today" on each, then a tick and Undo.
- Do: show the proposal from `NextStep.swamped` before moving; dated and timed things stay.
- Done when: "Nothing moved without me."
- Proof: keep one, leave all, move, undo. After: T102.

<a id="t106"></a>
**T106 · "What did I say about…?" in your own words** · M · W8
- Status: built in part: quotes with their day, opened in place; "what was said just before" is not shown (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** dated quotes; any line opens; "I found nothing" said plainly.
- Do: list shape over the phone search; open a line with what was said around it; privacy and locked-screen rules kept.
- Done when: "It gave me my own words back."
- Proof: found, not found, private, offline. After: T102.

<a id="t108"></a>
**T108 · Hand over, questions and Gemini warnings on the same screen** · M · F1, F2, F4
- Status: built in part: questions answered in place, Update Gemini says what and how long; the hand-over list keeps its cards (145/40.23).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** a quiet door to hand over; a question one at a time; a warning leads only when something of yours cannot work.
- Do: draw T74, T75 and T81 with the list and choice shapes; nothing they can do is removed.
- Done when: "I never went in circles."
- Proof: out-of-date skill, two questions, 17 to send. After: T103.

<a id="t109"></a>
**T109 · Free words open the right shape** · M · F6
- Status: built in part: rules for swamped, "what did I say" and "remember"; anything else is the normal talk turn, not a smaller intent-only call; calls not counted (145/40.22).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** ordinary sentences work; without the internet they are kept and it says so.
- Do: rules first; else one small model call returning only intent and item ids; a spoken request uses the live talk's tool call; offline or out of quota keeps the words.
- Done when: "It understood, or said it would later."
- Proof: recorded phrases, offline, quota used up; count calls and tokens. After: T105, T107, T106.

<a id="t110"></a>
**T110 · A plan shown one step at a time** · M · W4
- Status: built in part (uncompiled, not tried): `domain/StepPlan.kt`, `living/StepPlanView.kt`, wired in `RedrawDay.kt` with saved place, resume door, "Show all steps", and confirm+Undo on "Stop this plan" (not a Fan extra, ADR-036). Generating a plan from a model request is not wired yet (145/40.28).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- Also: drawn, not yet judged.
- **You notice:** one step, how many there are, and Next.
- Do: the steps shape; drawn in part 9 of the mockups; have the `human` agent judge it before building.
- Done when: "I could follow it."
- Proof: stop halfway and come back. After: T109.

<a id="t111"></a>
**T111 · The shapes written down in A2UI form** · S · none
- Status: built in part: the screen as named components; not checked against A2UI 1.0 (145/40.21).
- Human: yes (design, round 1; the round 2 changes not yet judged)
- **You notice:** nothing.
- Do: a JSON form of the catalogue checked against A2UI 1.0; take a library only when its Compose renderer is stable.
- Done when: "(behind the scenes)"
- Proof: the app's screens round-trip through it. After: T108.

<a id="t112"></a>
**T112 · One plain look, light and dark** · L · owner: yes (a removal) · ADR-032
- Status: built in part: plain light and dark look, backdrop and figure off while the redraw switch is on (code kept), persona theme override off; requirements §2 to §13 not rewritten, §9x overrides them (145/40.24).
- Human: not judged yet.
- **You notice:** calm screens that follow the phone's light or dark; no figure, no persona colours.
- Do: one app palette; take the backdrop and figure out of `living/LivingShell.kt` (`LivingWorld`, `PersonaLayer`, the persona's line and greetings in `LivingLines`); drop the stage colours (`LivingLook.Stage`, `LivingKit.kt`; `MainActivity` provider) and the persona theme override (`ThemeStore.applyPersonaTheme`, called from `AndroidPlatform` and `PersonaPluginsScreen`). Rewrite requirements §2, §9d, §10, §10a, §11 and §13.
- Done when: "I can read every screen."
- Proof: each screen in light and dark, with a persona pack still chosen. After: T101.

<a id="t113"></a>
**T113 · One "Fan extras" switch** · S · ADR-032
- Status: built: one switch gates the card picture, the done moment, the corner, full screens and the badge in notification titles; the Gemini persona skill and spoken voice are untouched (145/40.24).
- Human: not judged yet.
- **You notice:** one switch in Settings, off until you turn it on.
- Do: one setting every persona moment checks, with Payment mode, locked screen, call, Do Not Disturb, quiet and private items; no model call.
- Done when: "Off, and it was gone."
- Proof: off: every function still works and no persona shows. After: T112.

<a id="t114"></a>
**T114 · A reminder stays a reminder** · M · ADR-032, ADR-033 (3) as changed by ADR-034
- Status: built in part: card without pack media, Done, small picture, sound only on Play; nothing marks a reminder urgent yet; not tried (145/40.26).
- Human: not judged yet.
- **You notice:** the same card with Done beside Open, with a small picture only when extras are on.
- Do: `ReminderCard.kt`: show the card without pack media too (today it gives up), add Done, small picture, sound only on **Play**. It is what you get whenever a full-screen view may not appear. An urgent reminder still rings or buzzes through its notification.
- Done when: "It reminded me and did not shout."
- Proof: off, on, private, locked, Payment mode, no pack, no overlay permission. After: T113.

<a id="t115"></a>
**T115 · A small moment when something is done** · S · ADR-032
- Status: built in part: only after Done on the My day card; not tried (145/40.25).
- Human: not judged yet.
- **You notice:** a tick, and with extras on a small picture and one stored line for a moment.
- Do: in the free space, never over Undo or replies; no sound; stored lines labelled "Jarvis coach line, not a quote".
- Done when: "Nice, and it was not in my way."
- Proof: extras on and off, large text, remove-animations. After: T102, T113.

<a id="t116"></a>
**T116 · The Fan corner** · M · owner: yes (a removal) · ADR-032
- Status: built in part: Fan corner with picture, sounds, sources and Fill the screen; the Persona plugins screen stays behind "Packs and import"; clips not listed (145/40.25).
- Human: not judged yet.
- **You notice:** one place under Everything with the pack's pictures, clips, sounds and sources.
- Do: replaces the Stage screen (route `stage`, rows in `SettingsScreen.kt` and `SettingsHubs.kt`) and the Persona plugins screen; keep `Sources.kt`, the pack store and import, `StageArt` and the Persona Studio. "Look & persona" becomes "Look".
- Done when: "I go there when I want it."
- Proof: no pack, bundled pack, imported pack; hidden when extras are off. After: T113.

<a id="t117"></a>
**T117 · Appearance has three choices** · S · owner: decide · ADR-032
- Status: built (145/40.24).
- Human: not judged yet.
- **You notice:** Match phone, Light, Dark.
- Do: retire the other built-in themes, `assets/themes/` and pasted themes (`AppearanceScreen.kt`, `Theme.kt`). If you want to keep them, skip this one.
- Done when: "I did not have to pick anything."
- Proof: an old saved theme falls back to Match phone. After: T112.

<a id="t118"></a>
**T118 · One rule for when a full-screen view may appear** · M · ADR-034
- Status: built in part: one rule in domain with reasons and daily counts; no cases written, no hand-picked payment apps (145/40.26).
- Human: not judged yet.
- Also: the front app is known only through the accessibility service (`AppWatcher.kt`); driving without car mode or Do Not Disturb cannot be known.
- **You notice:** nothing yet.
- Do: one decision in `domain` with its reason, asked when the view is about to show: Fan extras on; not Payment mode, call, Do Not Disturb, car mode, media playing or a private item; over another app only when the app in front is known and is not a payment app (apps answering `upi://pay`, plus ones you pick); at most two take-overs a day (three at the very most), not counting ones you ask for (ADR-035). Unknown means plain.
- Done when: "It never popped up where it should not."
- Proof: a case for each reason, the caps, and "cannot tell". After: T113.

<a id="t119"></a>
**T119 · The full-screen reminder, locked and over other apps** · L · owner: phone · ADR-034
- Status: built, compiled, never seen on a phone: locked full-screen notice and full overlay in use (145/40.26).
- Human: not judged yet.
- Also: Android shows only a heads-up notification for a full-screen notice while the phone is in use, hence the two ways; banking apps may hide overlays.
- **You notice:** a large picture, the reminder, and Done, Not now, Close under your right thumb.
- Do: locked or screen off: redesign `FullScreenPersonaAlertActivity` in the app's look, posted by `AndroidProactive.kt` only if `canUseFullScreenIntent()`; unlocked and urgent: a small card with a buzz first, full screen only after you finish, ringing if time is nearly up (ADR-035); it is a full-screen overlay window beside `ReminderCard.kt` (needs "Show over other apps"; a lock screen cannot be covered this way). Back and Close leave; it leaves by itself; taps are ignored for the first half second; closing completes nothing. Missing permission: plain card.
- Done when: "I could always get out."
- Proof: locked, unlocked, private, each permission off, Back, time-out, over a payment app. After: T114, T118.

<a id="t120"></a>
**T120 · A finished moment, and "fill the screen" when you ask** · S · ADR-034
- Status: built in part: from the Fan corner and after Done on a full-screen reminder; not after finishing a project, not by voice (145/40.26).
- Human: not judged yet.
- **You notice:** a full screen with a tick when something big is finished, and one you call up yourself.
- Do: finished: big things only, after your own Done, leaving by itself; an ordinary tick stays small; unlocked only. Asked: by voice or from the Fan corner; stays until Close.
- Done when: "It came when I wanted it."
- Proof: asked twice; second finish the same day; extras off. After: T116, T119.

<a id="t121"></a>
**T121 · A public release never carries your own media** · S · owner: yes · public repo and releases
- Status: built (uncommitted build not run here): release builds exclude `assets/personas/local/` and `assets/voice-local/` (`app/build.gradle.kts`, `scripts/build.sh`); `scripts/release-publish.sh` rejects any APK containing `assets/voice-local/` or `assets/personas/` outside `assets/personas/mj/` (runs after the build; `scripts/release-check.sh` runs before it). Not checked: `mj.zip` licence and already published releases (145/40.27).
- Human: not judged yet.
- Also: not checked: whether an already published release contains them.
- **You notice:** nothing.
- Do: release builds leave out `assets/personas/local/` (any build on a machine that has it packages it, though git ignores it); `scripts/release-check.sh` fails if a persona file other than the bundled pack is in the APK. Check the bundled `mj.zip` pictures and speech are really free to share, or replace them with original material.
- Done when: "Nothing of mine is in the public download."
- Proof: list the files inside a release APK. After: none.

<a id="t122"></a>
**T122 · Clips bring their captions** · M · ADR-032, ADR-034, ADR-035
- Status: built in part (uncompiled, not tried): optional `.vtt` `captions` field on clips and audio in `PackModel.kt`, `ManifestParser.kt`, `PackValidator.kt`, `SafPackInstaller.kt` (64 KiB cap, old packs still valid), plus pure-KMP `WebVtt.kt` cue parser. Not updated: Persona Studio Python export (`tools/persona_studio/`) (145/40.29).
- Human: not judged yet.
- **You notice:** words under a silent clip.
- Do: the pack format gets an optional captions file (`.vtt`) per clip and sound (`ManifestParser.kt`, `PackValidator.kt`, `SafPackInstaller.kt`, the Persona Studio export); pack import stays in the Fan corner. Captions are the clip's own words with its source; anything Jarvis adds is labelled "Jarvis coach line". No cloned voice, no lip-sync.
- Done when: "I understood it without sound."
- Proof: a pack with and without captions; old packs still install. After: T116.

<a id="t123"></a>
**T123 · When a clip may surprise you** · M · ADR-032, ADR-034, ADR-035
- Status: built (uncompiled, not tried): `domain/SurpriseClipRule.kt` on top of `FullScreenRule.kt` (big finish 1 in 2, morning 1 in 4, asked always; 1/day cap inside T118's takeover cap; Not today, locked, other app, late/urgent, 10m after reminder, just spoke blocks; play-once-before-repeat; `shouldStartWithSound` helper). Not tested (145/40.30).
- Human: not judged yet.
- **You notice:** now and then a clip you did not expect.
- Do: in `domain`, on top of T118: moments are a big finish (1 time in 2), the first open of the day (1 in 4) and asking; at most one surprise a day, counted in the two take-overs; every clip once before any repeats; no surprise when something is late or urgent, within 10 minutes of a reminder, right after anything you said, or after **Not today**. Never on a locked screen or over another app. The phone cannot tell good news from bad, so only finishing and mornings can surprise.
- Done when: "It surprised me and never at a bad moment."
- Proof: a fixed random seed: caps, no repeats, each block. After: T118, T122.

<a id="t124"></a>
**T124 · The clip view** · M · ADR-032, ADR-034, ADR-035
- Status: built (uncompiled, not tried): `ClipViewActivity.kt` (ExoPlayer, plays once, WebVTT captions, tap for sound, audio focus, Not today, Again, Close, Source link, missing-file message), `FanExtras.kt` helpers (`clipsWithSound` off by default, `notToday`, `maySurprise`, `startWithSound`), and Clips section + switch in `FanCornerScreen.kt`. Automatic surprise triggers on morning open / big finish not yet hooked to callers (145/40.31).
- Human: not judged yet.
- **You notice:** the clip full screen, silent with captions; tap for sound.
- Do: ExoPlayer (already in the app), once through, **Close**, **Again**, **Not today**, source link; one setting "Clips with sound", off; even when on, silent if the ringer is silent or in quiet hours; audio focus.
- Done when: "It never blurted out."
- Proof: silent ringer, headphones, call arriving, missing file. After: T123.

<a id="t125"></a>
**T125 · Songs to relax or to get going** · L · owner: phone · ADR-032, ADR-034, ADR-035
- Status: built in part (uncompiled, not tried): `SongLibrary.kt` (Relax & Motivate SAF folders + `moodFromWords`), `SongPlaybackService.kt` (Media3 `MediaSessionService`, `mediaPlayback` foreground service, audio focus, becoming-noisy stop, Payment mode stop, 30-minute auto-stop; added `media3-session:1.5.1`), and Songs block in `FanCornerScreen.kt`. Not wired yet: pausing while Jarvis talks/hears, offering "Play something calm" after "I'm swamped", and voice trigger (145/40.32).
- Human: not judged yet.
- Also: check on the phone that a song does not wake the always-listening word.
- **You notice:** two lists, play and pause under your thumb, still playing with the screen off.
- Do: you pick a Relax folder and a Motivate folder (the folder picker `PersonaAudioVault` already uses; mp3, ogg, wav, m4a); Media3 `MediaSessionService` with a media-playback foreground service for notification, lock screen and headphone buttons; offered after "I'm swamped", from the Fan corner and by voice; never starts by itself; pauses for calls and while Jarvis talks or hears you, stops in Payment mode, when headphones are pulled out, and after 30 minutes.
- Done when: "I pressed play and could stop it at once."
- Proof: screen off, call, headphones out, Payment mode, empty folder. After: T116.

<a id="t126"></a>
**T126 · A little calm music that comes with the app** · S · owner: decide · ADR-032, ADR-034, ADR-035
- Status: slot built (`BundledMusic` in `SongLibrary.kt`), waiting on the owner to pick 2–3 original or CC0/CC BY tracks with verified source and licence. No copyrighted media committed (145/40.33).
- Human: not judged yet.
- **You notice:** something plays even before you add your own.
- Do: two or three original or openly licensed tracks (CC0 or CC BY), each with source and licence in Sources; nothing copyrighted.
- Done when: "There was something to play on day one."
- Proof: licence and source checked for each. After: T121, T125.

---

<a id="rest"></a>
## The rest of the app

From [10-rest-of-app.md](10-rest-of-app.md) and its [pictures](10-rest-mockups.html): the screens that only changed colour. Judge the
pictures before building. Nothing is removed without a yes.

**Build order:** T127, T128, T131, T129, T130, T132, T133, T134, T135, T136.

<a id="t127"></a>
**T127 · Everything is one page** · M · owner: yes (a removal) · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** six rows in plain words instead of an arc and a panel.
- Do: one page from the bar's **Everything**, replacing `OrbPanel` and the `ThumbOrb` arc; give hold-to-add, payment mode and Sources a place first; drop `LivingSettingsSheet`.
- Done when: "I found it without learning a gesture."
- Proof: every old place reachable in two taps. After: the pictures judged.

<a id="t128"></a>
**T128 · Calendar becomes "Coming up"** · L · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** days as written lines; moving or cancelling asks with choices.
- Do: list shape in `CalendarPane.kt`; its sheets become the choice shape; deadline warnings and big-payment notes kept; month view stays one tap away.
- Done when: "I saw my week at a glance."
- Proof: an empty week, a full one, move, cancel, undo. After: T127.

<a id="t131"></a>
**T131 · Settings is five rows and one Advanced door** · M · owner: yes (a removal) · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** Settings you can read; technical things in one place.
- Do: remove the hub pages (Phone & privacy, Look, More, Models & keys); Your data joins privacy, export and memory; Advanced holds models, keys, usage, logs, diagnostics, memory tools, automation, Google Home wake, limits; settings search still finds all.
- Done when: "I was not afraid of it."
- Proof: every old setting found by search. After: T127.

<a id="t129"></a>
**T129 · To do, in the new shape** · M · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** one list, four chips.
- Do: restyle `EngagePane.kt` and `ListPane.kt`; filter, "Not this" and GTD choice sheets become the choice shape; Waiting for keeps who and since when.
- Done when: "I picked something and did it."
- Proof: each chip, done, not this, undo. After: T127.

<a id="t130"></a>
**T130 · "Working on" is one page** · L · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** bigger things with their next step; parts of life, maybe later and kept below.
- Do: merge `ParaPane`, `ProjectsPane`, `AreaPane`, `SomedayPane`; horizons one tap further; nothing is moved or deleted in the data.
- Done when: "I understood every word."
- Proof: all four kinds reachable; no next step marked. After: T129.

<a id="t132"></a>
**T132 · "Something is not working"** · M · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** you say what is wrong and get one fix.
- Do: route plain words and four choices to the existing checks (`CheckScreen`, permissions, the Gemini fix); one fix at a time; full lists under Advanced.
- Done when: "It told me what to tap."
- Proof: each permission off, out-of-date skill, no key, offline. After: T131.

<a id="t133"></a>
**T133 · One set-up, one step a screen** · M · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** a short set-up that waits for "Later".
- Do: merge `SetupGateScreen` and `SetupScreen` in the steps shape; keep the key screen.
- Done when: "I finished it, or left it without harm."
- Proof: fresh install, half done, resumed. After: T132.

<a id="t134"></a>
**T134 · One Gemini page** · M · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** "Gemini is ready" or the one thing to do.
- Do: merge the hub, accounts, connector and skill pages; automation goes to Advanced; no circle between screens.
- Done when: "I never went round."
- Proof: not connected, out of date, ready, wrong account. After: T132.

<a id="t135"></a>
**T135 · Sorting, look-back and day plan use the shared shapes** · L · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** one question or step at a time, the same bar.
- Do: `InTrayPane`, the weekly stepper and `DayPlanPane` drawn with choice and steps shapes; Search shows dated lines; Help answers "how do I".
- Done when: "I did not feel I had homework."
- Proof: stop halfway, come back; offline help. After: T130.

<a id="t136"></a>
**T136 · One item view, one box, one Hand over** · M · owner: yes (a removal) · rest of app
- Status: not started.
- Human: not judged yet.
- **You notice:** tap anything and it looks the same.
- Do: merge `ItemSheet` with `ItemPane`, `CaptureSheet` into the bar box, `QueueSheet` into Hand over; remove `CodeDialog` (no caller found) and, only after you have converted, `ConvertScreen`.
- Done when: "Nothing I used went missing."
- Proof: each old action still there. After: T135.

---

## Parked

<a id="t53"></a>
**T53 · Remove the old inbox (`:Capture`)** · M · owner: yes, on evidence · parked until after the eight-door trial
- **You notice:** nothing, if done right.
- Do: first compare the shadow log with what Gemini filed on real talks, against an agreed mark (accuracy is not scored automatically;
  "edit" and "note" always count as rejected today). After: T11, T46, T47, weeks of use.
- Also: not before T62 and T66. Today the capture is the only lasting copy of what you said.

**Not in any wave:** freeing the domain's own types from storage and finishing the memory split (flaws A1–A4, A8–A10, A12, A13). The person
would notice nothing, so do only the piece another to-do needs.

## Still not served

| Asked for | Why not a to-do | Want |
|---|---|---|
| Your partner or family seeing or adding to your lists; Jarvis messaging them | The app sends nothing to others; sharing actions are proposed for removal. T24 and T55 only keep your side | W5 |
| Showing the shop list by itself when you are out | Needs location, a new permission and new scope; your call | W5 |

The judge's other misses are covered: names and Hinglish (T54); big payments in one week and changing amounts (T26); shopping run (T55);
maid salary, gas, medicine, car service (T27); this week's office deadlines (T29 names them, T10 reminds); hobby nudge (T56).

## Could not check

- Anything on a phone.
- The items marked (unchecked), and the earlier counts of 6 stalled copies, 3 routing layers, 3 model lists and 4 screen routers.
- Real spoken accuracy and token use of the eight doors.
