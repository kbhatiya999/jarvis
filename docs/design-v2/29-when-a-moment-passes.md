# When a thing's moment has passed

Proposed 2026-12-28. **Nothing is built or tried.** Code read, not run. From a real fault: just before 1 am the home screen offered last
evening's dinner as "Next", "Overdue", "today", greeted with "Morning. One thing today."

## The rule

**Only something still waiting on you stays. Something that was only for its moment goes quietly.** "Overdue" is said only of a firm date
(a bill, a form, anything someone else holds you to).

| Kind | Examples | After its moment |
|---|---|---|
| Owed | bill, form, a promise with a date | stays, said as late, until done or let go |
| For its moment | a dinner, a gym session, a class | gone from the screen and the voice; not done, not missed; kept in that day's history |
| Small grace (house rule) | birthday wish, a promised call with no date | offered once, late; then quiet |
| Unsure | anything else with a date you merely chose | on the To do list, no "Overdue", never the card, never spoken |
| Medicine | a dose | never moved, never doubled; "Taken / Not taken / Leave it"; silence is never "taken" |

Money and medicine are never let go by guesswork. Nothing moves to a new day without a yes. There is no "expired" list.

**A day ends** when you say you are going to bed, or at 3 am. A meal ends with its mealtime.

## The screen

```
Evening, while it can still happen
  Tonight: soup
  [ Made it ]  [ Another day ]  [ Not making it ]

Just before 1 am
  Late one. Nothing needs you now.                  (mic)

Next morning
  Morning. <that day's own first thing>             (mic)
```

Only if asked ("what about yesterday?"): "Soup was planned. I didn't hear either way. Another day?"

| Button or words | What changes | Then |
|---|---|---|
| Made it | done, that evening | "Marked. Undo" |
| Another day | asks which; the plan moves to that day | "Saturday. Undo". No day named: kept with recipes, no date |
| Not making it | the plan is dropped, the recipe stays | "Dropped. Undo" |
| "Bring back the soup" | it returns, no date | "Which day, or leave it?" |

Other kinds name their act: **Paid / Pick a time / Stop asking** (stays listed), **Went / Shorter one / Not today**, **Wished / Later today**,
**Called / New time**, **Taken / Skipped**. No bare "Done". "Too much today" is about the day, not a card: by voice always, on screen only when
several things are open.

## What happens today, and why

Paths are under `app/src/main/java/com/kbhatiya999/jarvis/` unless said.

| Seen | Cause |
|---|---|
| "Overdue" | any undone to-do whose due time is on an earlier calendar day (`living/TodayNext.kt:90`, `living/RedrawDay.kt:161`); it leads the card (`domain/.../NextStep.kt:21`). Firm or soft is not asked |
| "Morning. One thing today." | "Morning" is any hour before 12 (`domain/.../MorningScreen.kt:61`); overdue counts as today (next line); the day ends at midnight |
| "Done" | marks the task done (`TodayNext.kt:138`) |
| "Not now", then "Tomorrow" | hides it on this phone until midnight, date unchanged (`living/LivingPhoneData.kt:1268`): it comes back overdue |
| "Kept under Maybe later." | the line left after "Not now", "Maybe later" (`TodayNext.kt:115`); no Undo beside it. Which item it was cannot be told |
| "I'm swamped today" | moves only undated to-dos to tomorrow (`TodayNext.kt:90`, `movable`); the dated dinner stays |
| Older reminder, other buttons | a second card, for rung and unanswered reminders: Done / Later / Not needed (`living/NeedsYouCard.kt:953`) |

## The twelve questions

1. **Why "Overdue" and "today"?** The app only compares dates. Nothing records what happens when a moment passes.
2. **Who decides the kind?** Jarvis, at capture, from your words ("tonight", "for dinner"), and says so in the read-back ("just for tonight").
   Never asked again. Wrong guess: "bring it back", or "that one can wait"; it remembers for things clearly alike and says so once.
3. **GTD and PARA.** Before and on the day: an action tied to a day (calendar, no clock time); buying tomatoes is a next action. After: history.
   The recipe is reference (a PARA Resource) and never expires. "Soup some time" is someday, only if you say so.
4. **Day end.** Bed or 3 am. No "Morning" before that.
5. **Done.** "Made it": you cooked it. Not eaten, not "hide this". Hiding is "Not making it".
6. **Swamped.** A statement about the day. Not on a single or passed item. At 1 am "today" is still the evening's day.
7. **Next morning.** Nothing about the dinner: no card, no voice, no question. It may appear once in the weekly talk's look back, or when you ask
   what to cook.
8. **"Maybe later".** See above. Proposed: every such move shows Undo, and nothing that was only for its moment is put there.
9. **Yesterday's reminder.** It obeys the same rule: gone if it was only for last evening; if something is still owed it shows under its own name.
10. **Past its time:** gym: that turn closes unreported, only the week's count shows it. Bill: stays, "due yesterday". Call: stays if promised;
    "wish luck today" goes. Birthday: one late offer. Medicine: one "did you take it?", record the answer, no advice. Office "due today": if the
    date was real it is overdue; if "today" was your wish it goes back to next actions with no date.
11. **Could the locked phone have spoken it?** **It cannot be proved that it cannot.** No alarm path was found for a soft-dated to-do; a firm
    deadline arms a morning alert (`CalendarAlarms.kt:121`). But (a) a timed
    reminder about it speaks at its time, and its one retry checks no day or age (`CoachVoice.kt:282`); (b) during a talk about something else,
    any rung and unanswered reminder is given to the model as "still open from" (`CoachVoice.kt:926`); (c) deadlines are given to it too
    (`CoachVoice.kt:904`). The rule must cover all three.
12. **Already stored.** Nothing is rewritten or closed. The rule is applied when reading, so stale things stop leading at once and stay findable.
    Old day plans are offered once, in a small group, at the weekly talk: "let them go?" No answer changes nothing.

## Where it lives

One pure rule in `:domain`: given an item's facts, the time and the day-end hour, it answers **live, owed, quiet or passed**, and which buttons
fit. The card, greeting, reminder cards, alarms, the coach's context and the weekly talk all ask it. No screen compares dates itself. "For its
moment / grace / owed" is one optional mark on the item, kept by the phone's store; adding it needs a `SCHEMA.md` line and a decision record. A
passed item is derived, not written: never recorded as done, skipped or missed without your word.

GTD names the calendar "the hard landscape" and a weekly look back over it. Grace offers, 3 am and the button words are this app's own rules.

This also corrects [27](27-living-the-day.md), which lets every one-off wait on a list: only owed ones should.

## Build order

1. **The rule, no new data.** A to-do whose soft date is on an earlier day: not "Overdue", not the card, not counted in the greeting, not given to
   the coach; still on To do. Day ends at 3 am; "Late one." before it. Proof: the invented soup at 00:45 shows nothing; a firm bill shows.
2. **Reminders obey it.** Retry, the older-reminder card and "still open from" ask the same rule. Proof: a talk next morning never names the soup.
3. **The mark.** Set at capture, buttons name the act, "Another day", "bring it back", Undo on every move. Medicine and money never guessed.
4. **Looking back.** Weekly talk's past week, the one late offer, old day plans.

## Where the advisors differed

| Point | Views | Taken |
|---|---|---|
| A line about the soup next morning | designer: one small "not marked" line; wellbeing and proxy: nothing | nothing |
| Unsure items | methods: ask once "still want this?"; designer and proxy: no question | no question; weekly talk only |
| When a day ends | methods: bed or 3 am; designer: a dinner card leaves at mealtime or 11 pm | both, as above |

## For the owner

- Is 3 am right for the end of your day?
- A thing with a date you only chose (not firm) leaves the card after that day and waits on To do. Right?
- One late offer for a birthday wish, or none?
