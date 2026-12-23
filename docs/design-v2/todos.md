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
first screen, then the paths. Not judged yet by the `human` agent. Each screen change updates `docs/ui-design/requirements.md` in the same
commit. Proofs that need a test run or an install wait for T3.8.

**Build now:** T74, T75, T76, T79, T80, T82, T83. **Wait:** T77 after T76; T78 after T77; T81 after T74, T75 and T76; T84 after T82 and
your yes; T85 after T82 and your yes. T74, T75 and T81 touch the same screen, as do T76, T77 and T78: build each set one at a time.

<a id="t74"></a>
**T74 · Fixing the Gemini warning no longer goes in a circle** · S · F1
- **You notice:** the warning has one button that does the fix, then says it is waiting for Gemini.
- Cause (checked in code): the warning (`SkillUpdate.kt` ~102, "open Sync to update") shows on Hand over, which is the old Sync. Its button
  in `living/HandoverPane.kt` ~118 opens the Skill screen. After a recreate, `GeminiSetupScreens.kt` ~87 offers only "Open Sync to Verify",
  which `LivingShell.kt` ~172 sends back to Hand over, with the same warning on top. The real "Verify in Gemini" card (`HandoverPane.kt`
  ~310) sits below the review card and every waiting item. The warning clears only when Gemini writes the new version to memory and the
  phone reads it (`GraphSyncUseCase.kt` ~135), so recreating alone never clears it.
- Do: put the next step inside the warning itself: recreated and not confirmed gives "Check Gemini now" (`reconnectJarvisMemory`), otherwise
  "Update Gemini". The Skill screen calls the same action directly. No text says "open Sync". After the tap, say "Waiting for Gemini" and,
  if still old on return, "Gemini has not confirmed yet" with Try again. If accessibility is off, that one button comes first.
  `ParaTreeTest.kt` ~348 reads the warning text.
- Done when: "I tapped the one button, and I was never sent back to where I started."
- Proof: from recreated-but-not-confirmed, follow only the offered buttons; no screen repeats; the warning goes after Gemini confirms.

<a id="t75"></a>
**T75 · "Answer" shows the question** · M · F2
- **You notice:** you see the questions and can answer them.
- Cause (checked): the count (`CardsUseCase.kt` ~498) adds phone changes, ready changes and talks that need an answer; "Answer"
  (`CoachHomePane.kt` ~251) opens Hand over, which shows none of them as questions.
- Do: list each at the top of that screen with its words and answer buttons. Where the phone does not hold the question's words, say
  "Gemini has a question about ..." with "Answer in Gemini". Never count what cannot be shown.
- Done when: "It said two questions and there were two questions."
- Proof: one case from each of the three sources; count and list match.

<a id="t76"></a>
**T76 · The round buttons cover nothing** · M · F9, F16
- **You notice:** you can read and tap everything; "Hyper" reads "Always listening".
- Do: give the two circles their own strip at the bottom that screens and sheets end above (`living/LivingShell.kt`, `ThumbOrb.kt`,
  `ModeOrb.kt`, `LivingKit.kt`); gestures, subtitles and Undo keep working. Rename Hyper on screens and tiles. A circle you moved elsewhere
  keeps room around it or goes back to the strip. A plain "Put buttons back" in Settings. **Hiding or merging the second circle needs your
  yes.**
- Done when: "Nothing was hiding under a circle."
- Proof: folded and unfolded, long lists scrolled to the end, large text: no text or button under a circle.

<a id="t77"></a>
**T77 · The first screen has one clear next step** · M · F3, F15, F16
- **You notice:** one next thing, plainly the place to start, with its button.
- Do: a `NextStep` rule in `domain/` that picks one, in this order: a fix without which your own things cannot work, a question for you, a
  timed thing today, the `NowPicker` choice, else "Add something". `living/CoachHomePane.kt` shows it as the only bright card; other
  "Needs you" rows fold into one quiet "1 more".
- Done when: "I knew where to start without reading anything else."
- Proof: rule tests for each case, a locked screen and Payment mode (both show nothing new); iOS compiles; the `human` agent is asked "what
  would you do now?" and answers with the card. After: T76.

<a id="t78"></a>
**T78 · Opening the app says hello, shows today and gives one place to talk** · M · F12, F13, F14
- **You notice:** a written hello, today in three lines, and one box to talk or type to your coach.
- Do: same screen. The greeting already exists but is hidden on this screen (checked, `LivingShell.kt` ~329): show it, on screen only,
  never spoken (ADR-028), labelled as a Jarvis line. Three lines: the next timed thing, how many things are on your list, what you are
  waiting for; each opens its list. One box "Say or type here" with "Add" and the coach's last words above it; tapping them opens the whole
  conversation, so the coach is in front of you. "What did I say?" opens search. The coach picture stays. **Dropping the "Full talk" and
  "Calendar" buttons needs your yes.**
- Done when: "It said hello, I saw my day, and I knew where to talk to it."
- Proof: folded, morning and evening, empty day; nothing spoken on open; private words hidden when locked. After: T77.

<a id="t79"></a>
**T79 · Back returns where you came from** · M · F11, F1
- **You notice:** Back goes one step, every time, and ends at the first screen.
- Cause (checked): `MainActivity.kt` ~119 swaps the living screens and the settings forms with no saved state, so returning starts again at
  the first screen; `LivingShell.kt` ~198 empties the Back list when a screen is asked for by name.
- Do: one Back history for both kinds of screen, keeping place and scroll; sheets and panels close first; only the first screen leaves the
  app. The trial's "left the app from settings" was not found by reading; reproduce it first.
- Done when: "I pressed Back and I was where I had just been."
- Proof: Hand over, Skill, Back; Settings two levels deep and back; Back from a notification's screen.

<a id="t80"></a>
**T80 · Today never looks empty when you have things to do** · S · F3, F13
- **You notice:** with nothing timed, Today shows the next few things from your list.
- Do: in `living/CalendarPane.kt` ~524, when no appointment or deadline exists, show up to three `NowPicker` items and "See all"; say
  "Nothing scheduled" only when the list is empty too.
- Done when: "My to-do list was right there."
- Proof: empty day with and without next actions, today and another day.

<a id="t81"></a>
**T81 · Hand over fits one glance** · M · F4
- **You notice:** what to check, one "Send to Gemini", and "More".
- Do: `HandoverPane.kt`: order is problem with its fix, questions, things to check, waiting count (tap to open), "Send to Gemini" (today's
  `handOffBacklog`). Under "More": the temporary chat, queue-a-request buttons, reconnect, accessibility, account, test, snapshot. One
  bright button at a time. Moving is not removing; **removing any of these needs your yes**.
- Done when: "I saw what was going and pressed send."
- Proof: folded screen with 17 waiting items: the send button is visible or one short scroll away; every old control is still reachable.
  After: T74, T75, T76.

<a id="t82"></a>
**T82 · Everyday words on every screen** · M · F6, F10
- **You notice:** no word you have to look up.
- Do: screen labels only, following ADR-028 (13). Proposed: Engage "To do", Clarify and In-Tray "To sort", Horizons "Goals", Drift "Off
  track", Actionable "Something to do?". Drop "Contract v27", "Core Kernel" and character counts from what you read (kept in Diagnostics).
  Replace every "Gemini tab" and "Sync tab" with the real screen's name (`HelpGuide.kt`, `GeminiHandOff.kt`, `AndroidProactive.kt`,
  `GeminiSteps.kt`, `Whisper.kt`, `NavigationUseCase.kt`, `SkillUpdate.kt`). Spoken old names keep working.
- Done when: "Every button said what it would do."
- Proof: a word list checked on each screen; Help names only places that exist.

<a id="t83"></a>
**T83 · Nothing alarms or nags** · S · F7, F8, F15
- **You notice:** old changes read "Waiting since Tuesday. Nothing is lost." in a calm colour; the weekly look-back is one question,
  "Want to look at your week?", with "Start" and "Not now".
- Do: `QueueView.kt` ~177 turns age over 12 hours or 10 items into urgent; keep red for a failed save or a deadline at risk, and give every
  warning its fix button. Reword the look-back offer and first step (`living/ReviewStepper.kt`, `ReviewFlow.kt`, the Today banner), with no
  counts. All steps stay; **dropping a step needs your yes**.
- Done when: "I did not think I had lost anything, and nothing told me off."
- Proof: table test on age, count, failed write and deadline; "Not now" hides the offer until next week; iOS compiles.

<a id="t84"></a>
**T84 · "Show all" is one short list** · M · owner: yes (changes what you asked for) · F5, F13
- **You notice:** about six rows that look different, and "More".
- Do: `living/OrbPanel.kt`: Add, Today, To do, Search, Quiet, Settings; Listening, Speak aloud, how much Jarvis starts, My day, Setup and
  Stop everything under "More"; "Now" and "Calendar" become one "Today". The slide-up arc uses the same names. **Removing a row or bubble
  needs your yes.**
- Done when: "I found it without opening every row."
- Proof: every place reachable today is still reachable; no two entries open the same screen. After: T82.

<a id="t85"></a>
**T85 · Settings shows five daily things** · M · owner: yes (which five; every removal) · F4, F6 · the screen half of T50
- **You notice:** five choices, then "Setup and repair".
- Do: ADR-028 (3) says five. Proposed: Quiet, Listening, Speak aloud, My day, Stop everything. Versions, skill, sync, queue, accessibility,
  keys, models, diagnostics and database move under "Setup and repair", which shows a mark only when something needs you. Files:
  `SettingsScreen.kt`, `SettingsHubs.kt`, `living/LivingSettingsSheet.kt`.
- Done when: "I did not meet anything I was afraid to touch."
- Proof: the first Settings screen has no word from the "never wants to see" list; every setting is still reachable. After: T82.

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
