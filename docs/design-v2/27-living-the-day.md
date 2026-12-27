# Living the day: what is kept, how it moves, how it is asked

A proposal at design level. **Nothing here is built or tried on a phone.** All names and examples are invented.

Corrected 2026-12-27 by [28-para-gtd-answers.md](28-para-gtd-answers.md); where the two differ, that page and its decisions win.

Marks: **Exists** (in the app or its store today), **Half** (part of it), **Proposed**.

Already decided and relied on: the coach speaks first on a locked phone (ADR-043, ADR-044), one gate decides voice or not (ADR-045), the app
writes its own changes (ADR-048) and the phone is the home of the memory (ADR-049). Today the online graph is still the home. "The graph"
below means the shape of the memory: on the phone first, with the online graph as an optional copy.

## The idea in four lines

- You say things. You never name a folder, a method or a type.
- A **thing** is what you care about. A **turn** is one chance to do it, on one day.
- The coach asks about turns, never about things.
- A missed turn is not a debt. Ending a thing for good needs your word.

## Hierarchy

```
Area (a standard you keep, never "done"; optional)   e.g. Health, Home
 |- Goal (a year or more; optional)                  "swim 1 km without stopping"
 |- Project (has a finish line)                      "renew the passport by March"
 |    |- Part (a project of its own, one level only)   "the school transfer" inside "the move"
 |    `- Action (one-off, in order)
 |- Rhythm (repeats, never finishes)                 "swim twice a week", "class day"
 |    `- Steps (reset every turn, each may have its own time)
 |- Action on its own                                "pay the water bill by the 5th"
 `- Fixed time (appointment)                         "dentist, Tuesday 4 pm"

Beside these: unsorted (just said), waiting for someone, someday, comes back on a date, checklists, archive
Resource (its own PARA bucket, holds no actions): a topic to use later   "Recipes"
Links, not levels:  TOWARD a Goal ; NEEDS-FIRST ; a Snag BLOCKS something (with "what helps")
A view, not storage: the day is heard as stretches (morning, evening) built from turns
```

Test, in GTD's order: is there anything to do (if not: note, resource or bin)? Under two minutes (do it)? Someone else's (waiting)? One action
or more (project, with an outcome and a next physical action)? Does it repeat (rhythm)? Nothing counts as sorted without your verdict, and a
project is not sorted without a next action. A task may sit straight in an area, never in a resource.

A plan and its repeat are **one** thing. A turn is the **second** record. A ring or notification is made from a turn and is not a record.

## What is kept

| Kind | Plain fields | Links | Today |
|---|---|---|---|
| Unsorted | your words, when, to be sorted later | none | Exists |
| Area | name, the standard, quiet is fine | | Exists |
| Goal | words, by when, state (active, reached, changed, let go), dated progress you reported | area; projects and rhythms feed it | Half: free-text note only; goals were retired |
| Project | outcome, date, firm or soft, last moved | area | Exists |
| Action | words, date, firm or soft, how long; or waiting (who, since); or someday; or comes back on a date | project or area | Half: "since" is lost when waiting is set by voice or Gemini |
| Fixed time | start, end, get-ready lead, repeat | area | Exists |
| Rhythm | how often (days, N a week or month, every N days), an order of sessions that moves on, time per kind of day, must-do, smallest version, other ways, paused until, ends on | area; toward a goal | Half: old routines have much of this, new ones cannot be made |
| Step | own number, order, words, when (morning, evening before, before the fixed time, by a time), needed first, may be skipped if late | part of its rhythm | Half: checklists hold words and ticks, no times |
| Lists, reference, archive | words; archived with the reason | area or project | Exists |
| You | wake time by kind of day, sleep wanted, meal times, when the week and day start, asking times | | Half |
| **Turn** | thing, day, number that day, time, state, session, your note, way chosen, each step's state, each time it was voiced, moved from and to, private or not | of one thing | Half: a result per thing and day; no asking state |
| Week | the number wanted that week | of a rhythm | Proposed |
| Snag | words, what helps | blocks a thing or a step | Half: cannot block a step |
| Change | before, after, why, who, your words, when, undone, private or not | about anything | Half: phone changes keep a reason |

Goal and Step are names the schema has retired. Bringing them back, under these or new names, needs a written decision.

### In data form (invented)

```
Area   { id: A1, name: "Health" }
Goal   { id: G1, words: "Swim 1 km without stopping", by: 2028-06, state: active,
         progress: [ {on: 2027-04-02, said: "400 metres"} ] }                        in A1
Rhythm { id: R1, words: "Swim", often: {count: 2, per: week}, time: evening,
         must_do: false, smallest: "10 minutes" }                                    in A1, toward G1
Rhythm { id: R2, words: "Class day", often: {days: [Tue, Thu]}, fixed: "leave 08:00",
         must_do: true, steps: [
           {s1, "pack the bag",        when: evening before},
           {s2, "get dressed",         when: before leaving, after: s1},
           {s3, "water the plant",     when: before leaving, skip_if_late: true},
           {s4, "book the ride home",  when: by 15:00} ] }                           in A2
Week   { thing: R1, week: 2027-W10, wanted: 2 }
Turn   { thing: R1, day: 2027-03-09, n: 1, state: moved, to: 2027-03-12 }
Turn   { thing: R1, day: 2027-03-12, n: 1, state: planned, at: "18:30", from: 2027-03-09 }
Turn   { thing: R2, day: 2027-03-11, n: 1, state: asked, steps: {s1: done, s2: open},
         voiced: [ {at: "07:10", how: voice} ] }
Change { about: "R1|2027-03-09|1", from: planned, to: moved, by: you, said: "Friday instead",
         why: "you asked", undone: false }
```

## How a turn moves

```
planned --> asked --> done | partly done | skipped
                  --> later (same turn, new time today)          --> asked
                  --> moved (another free day)
                  --> not today --> let go (told to you once)
                  --> no answer --> unknown (never done, never missed)
                  --> held (quiet, call, private)                 --> told afterwards
also: cancelled (thing paused or ended), replaced (merge), corrected ("I did do it")
```

| Who | May do |
|---|---|
| You | any move, by voice, screen or notification |
| The coach by itself | plan, ask, hold, close a day's turn as unknown or let go, and it says so once |
| The coach with your yes | end a thing, change a number, move a firm date, merge two things |
| Gemini (optional) | propose; its changes are spoken with undo; it can no longer create the old shapes |

## How it speaks first, with the phone locked and untouched (unproven)

1. While the app is open it starts a listening service that stays. An exact alarm wakes it at the next turn.
2. The gate checks quiet, calls, Do Not Disturb and who might hear. Private: "Is it okay to say it here?"
3. It speaks one turn in the phone's own voice and listens offline for: done, later, not today, drop it, what's next, quiet.
4. It repeats back what it heard, writes it, and offers undo.
5. If the mic or speech model fails, or volume is zero, it rings or notifies with the same choices as buttons, keeps the turn open and says
   later what it could not say. It never shows "listening" when it cannot.

It needs microphone, notification and alarm permission and a battery exemption; it costs battery and shows the mic dot; after a restart it
needs one tap. **This has to be proven on the real phone before anything else is built on it** (right away, after one hour, after two). The test built today offers 2 minutes and 1 hour only.

## Other flows, mouth to memory and back

Every flow has the same spine: your words are kept at once; the rules decide what they mean; you hear it read back; a record and its Change
are written; the answer comes from what was written.

**Say it.** "I want to swim twice a week." It is saved as unsorted the moment you say it, then read back: "Swim, twice a week, evenings?" On
yes: a rhythm and its first turns. If unclear whether it ends: "Is there a finish line, or is it ongoing?" No answer: it stays unsorted,
visibly, and is offered at the weekly talk, one at a time.

**Said twice.** "Go swimming two times a week." It asks: "That sounds like Swim, twice a week. Same one?" Very different wording can slip
through, so you can also say "those two are the same"; it reads both back and merges on yes, keeping the dates and steps of both.

**Later / tomorrow.** Later: same turn, new time, and it rings then. Tomorrow: if tomorrow is free, the turn moves there. If tomorrow
already has this rhythm, it says so: a daily one is "already on tomorrow, so just once"; a counted one is offered another free day, or told
that one fewer will fit. One-offs are never merged into anything.

**Drop it.** It asks: "Just today, or for good?" For good ends the thing, keeps the reason in the archive, and can be undone.

**A day with steps.** The evening before: "Class tomorrow. Bag packed?" Morning: steps one at a time. If you are late, the class time stays,
timed steps stay, skippable steps are offered for skipping, and the leave time moves only on your word.

**Sleep.** "I get up at seven and want seven hours." A wind-down turn is timed back from the next wake time. If you do not answer, one more
nudge, then silence. "Going to bed" marks it done. Nothing is asked of you in the morning. No score, no sensing.

**A meal with a need.** "Soup" is the usual way of the rhythm "Dinner"; "clean pot" is a step asked in the morning; "eggs on toast" is
another way. If the pot is not clean the coach offers the other way. The pot is never chased on its own.

**Starting.** After two "laters" it offers the smallest first move: "Just put your swim things in the bag?" After three "not today" in a row,
once: "What gets in the way?" The answer is kept as a snag with what helps. "Not now" or "stop" always ends it, with no reason needed.

**Big things.** It proposes steps and saves them on your yes. **Before** a step: "First is finding the old passport. Two minutes now?"
**After**: "Did it happen? What got in the way? What is next?" A firm date with nothing planned is raised when the first step has to start. A
project that has not moved is named at the weekly talk.

**Ignored.** A turn is voiced at most twice a day; the second may be "did it happen?". Then it closes as unknown. A **must-do** is different:
you mark it, by voice, and it rings until you answer or it can no longer be done, then waits on a list and is told once. One-offs and firm
dates wait on the same list, which raises at most one a day. What was let go is told once, in one line.

**A counted week.** need = times still wanted; d = usable days after today.

| Moment | It does | It says, once |
|---|---|---|
| One spare day left | nothing | "Two swims left and three days, if you want to plan them" |
| "Not today" and need is d or fewer | lets today go | "Fine, it still fits" |
| "Not today" and need is more than d | offers later today; if no, the week aims at d | "One fits this week" |
| Last day, still no | closes the week | one neutral line |

One turn per rhythm per day unless you ask for two.

**A new week.** The number you chose stays and counts start at zero. Nothing is owed; a rhythm with an order keeps only your place in it. "New week: two swims. Which evenings?" No answer: the
usual days are offered as suggestions, not set. After two weeks where you reported fewer (unknown does not count): "Shall we make it once?" Last week's
count is there if you ask. A move into the next week counts where it is done; a late "done" counts on the day it happened.

**Goals.** A week or month goal is a number on a rhythm or a project with a date. A year or multi-year goal is linked from what feeds it.
Weekly talk, optional, one question: "Two swims move you toward the kilometre." Half way it offers: "Want to look at the kilometre goal? Keep,
change or let go." Ending part way is a fact, not a failure.

**Weekly talk.** The whole GTD walk, five minutes by default: empty your head, sort the unsorted, past and coming weeks, next actions,
waiting, every project, areas, checklists, someday, new ideas, goals. It resumes where you stopped. One question, then "more?".

**What now.** It offers one thing that fits the place, the time and your energy, says what it left out, and you choose.

**Coaching.** Before and after talks happen only for things you said yes to. The short version is offered at the first "I don't want to". Pain
words are kept as your note; no advice; chest pain, fainting or "can't breathe" get "stop and get help". A pattern you named (tired on Fridays)
is offered once at the weekly talk as a change to the plan. One trouble is raised once, at the lowest level.

**A change at the top.** Pausing, ending or moving something sorts everything under it into stops, stays and ask, reads it back, and writes one
change group that one "undo" reverses. Money is never cancelled by pausing. An area can be paused. Dates follow the parent or are fixed by
someone else. Finishing with open items asks whether to keep any.

**Too much.** "Today is too much" pauses everything optional, with no catch-up. Signs of crisis stop all coaching asks and give the safety
path; that rule is not changed by anything here.

**Offline.** Answers are written on the phone at once. Each Change has its own number, so the online copy applies it once even if sent twice.
If both sides changed, the phone wins for turns and answers; an outside change to your things is spoken and needs a yes.

**Undo, why, forget.** "Undo" reverses the last Change. "Why did you say that?" reads the reason kept with that ask. "Forget that" erases it,
history included.

## Edges of the day and unusual days (all proposed)

Added records and fields:

| Kind | Plain fields | Today |
|---|---|---|
| Day | date, kind (usual, off, away, ill, visitors, driving), until when, what you chose to keep | Half: office, home or weekend for today only |
| Rhythm (more) | day of the month, amount, give-up time for a must-do ring, speech rank | Half: repeats and changed amounts exist on appointments |
| Turn (more) | may stay open over several days until its last step or give-up time | Proposed |
| You (more) | weekend days, when a day ends | Proposed |

**Morning.** At the usual wake time for that kind of day: "Morning. Class day, leave at eight. Shall we start?" Sleep cannot be sensed: no
answer gets one retry, and your first reply re-times the morning: "It is 07:45. Just bag and clothes?"

**Alarms and night.** An ordinary ring follows the two-voicings rule. A wake or must-do ring repeats until answered or its give-up time.
After wind-down, or "quiet", it does not talk; only rings you asked for sound. The day ends at "going to bed" or a set hour, not midnight.

**Kinds of day.** "Holiday today": work and leaving turns are cancelled, not missed, and it asks what to keep. "Away till Friday": home
things pause, dated bills are raised before you go, counted weeks are reduced, nothing is carried. "I am ill": optional things pause,
must-dos and dates stay, one "Still resting?" asked once; "I am better" restarts at the smallest version. "People are over": silent, shows only,
until you say or a set time. "I am driving": only must-dos and time to leave, no question that needs a second answer, then "Two held".

**"I cannot today", bill due.** "Fine. The water bill is due today: two minutes now, or late?" It goes on the waiting list, never dropped.

**Bills.** A monthly rhythm with a day and an amount. "Paid" closes this month. A new amount or date asks "Just this month, or from now?" It
never pays and cannot check that you did.

**Over several days.** Washing: wash, dry, fold is one turn left open. Next morning: "Still wet. Hang it now?" Once more later: "Wash again,
or leave it?"

**Waiting on someone.** Kept with who and since. After the gap you agree: "A week with no forms. Remind them, or wait?" It messages nobody.

**Changing a rhythm.** "Only twice now", "Mondays too" (it asks: as well as, or instead?), "pause it a month" (it says the return date).

**Too many at once.** Must-do, then fixed time, then firm date, in one line: "Two at nine: tablets first, then the call." What is held is shown.

**Wrong or foreign answers.** It repeats what it marked every time. "I did not do the bill yesterday" reopens that turn and recounts. It
cannot tell voices apart reliably: it listens for an answer only just after its own question, and bills, endings and must-dos need a second
yes naming the thing, or a tap. That reduces the harm and does not prevent it.

**Start over, forget.** "Start over" asks: today, this week, one thing, or everything? The first two only close open turns. Everything goes to
the archive after a second yes, with one undo. "Forget it" erases history too, and says so if an online copy is not yet cleared.

**It stopped working.** A stopped app cannot report itself. On its next wake or opening it says from when it was off and what you missed.
Early detection cannot be promised.

## Harder cases (all proposed; these replace anything vaguer above)

**Late morning.** Fixed times stay. In one line: "Late start. Keep the bus and breakfast, skip watering?" A step is skipped only on your
yes. Silence is never a yes: it stays open and closes as unknown.

**Hushing without lying.** "Not now" silences the ringing and leaves the thing open, with a new time or its end time. Before a must-do's last
moment it rings once more, even after giving up. A must-do you cannot do (ill): "Can it wait, can someone else, or can it be done from here?"

**Words kept offline.** Unclear words are saved and read back at the next connection or the next round, whichever is first. A time you asked
for that was not understood is never assumed: "Say ring at two, or in an hour."

**Unlock and interruptions.** What you asked for is done as soon as you unlock; it asks again only if its moment has passed. Unlocking is
not the yes for private things. If a call cuts a read-back, a simple answer already heard is kept and repeated afterwards; anything needing a
yes is asked once more. Talking over it stops it; "wait" holds the question.

**A wrong guess** is read back before anything is saved; "no" discards it. Mixed languages and accents are untested.

**Rounds, not a daily number.** It speaks in a morning, midday and evening round, bundling what is due ("Three things: ... Bag first?").
Timed must-dos and leaving time stand apart. "Quiet" replaces a limit setting; what is held is shown.

**Many must-dos.** It says once that this is a lot of ringing, groups those due together and offers to pick. It never refuses.

**Goal pace.** Once a month, only from progress you reported: "You told me 400 metres. Keep, change or close?" No straight-line comparison.

**Monthly and multi-year.** A monthly count uses the weekly rule, with days left in the month. A goal of several years keeps one "this year"
line you confirm each year.

**Evening read-back** covers what was marked done, above all must-dos. Private items follow the ask-first rule. Silence confirms nothing.

**Free allowance used up.** Rings, turns and offline words go on. "Free talk is used up for today. Done, later and reminders still work."

**Private things (owner's decision).** Sending your things to AI providers, private ones included, is not treated as a leak. The only care is
when speaking or showing: it hesitates, asks "Okay to show this here?", and on yes says or shows all of it. This holds for voice,
notifications, the lock screen and subtitles; before the yes they carry only "Something private is due". The yes covers that item for that
talk.

**Must-do ringing and giving up.** It rings at its time, then 10 and 30 minutes later, then half-hourly, until you answer, its own end time,
wind-down, or two hours, whichever comes first. In a call or meeting it only vibrates, then rings once afterwards. At night it rings only if
you set that hour or marked "ring even then". After giving up it stays open and is the first thing said next. A silent notice never closes it.

**Weekends** are days you name once. Each rhythm has its own days, so weekend chores are simply rhythms on those days. Nothing is hidden by
guessing from its title (today's app does that).

**Away, corrected.** "I'm back" ends it early. If you forgot to say you were leaving, "I was away since Monday" marks those turns cancelled,
not unknown, and recounts the week.

**Ill, no "better".** Optional things stay paused, with no catch-up and no automatic restart. It asks once, then waits. Must-dos and dated items continue.

**Unpaid bill.** Due day: "Water bill is due today." Two days later: "Paid already, pick a time, or stop asking?" Day ten: "I can't check
payments. Keep it listed, or close it?" After that it stays listed without voice.

**Evening read-back** (optional): "Today I marked: tablets, bag, swim. All right?" This is how a wrong "done" is caught.

**Offline words:** done, later (and how long), not today, tomorrow, drop it, undo, what's my day, what's next, repeat, quiet, stop. Anything
else: "I can't do that offline. I've kept your words." Times beyond a fixed set may not be heard reliably.

**Weekly count, long shortfall.** After two reported short weeks offer a lower number once: "Keep three, try two, or pause?" If declined, not
again for six weeks.

**Refusals.** Mood is never guessed. Any two refusals in a row end optional asking for the day.

**Talking less.** After four weeks mostly done without "later", offered once: "Stop asking and just keep it on screen?" You decide.

**A birthday** is a yearly date. The first time: "A gift too? When should I remind you?" The answer is an action with its own lead time.

**Never cared about.** After three months with no answer it is offered once at the weekly talk: keep, someday or archive. Never auto-removed.

**Travel.** When the time zone changes it asks once: "Local time now, or home time?" Day rhythms follow your choice; appointments stay at
their real moment; due dates stay calendar dates. A day lost in flight is cancelled, a day repeated makes no second turn.

**Day one.** Say the week in one go; it reads back in groups and asks only what is missing, one group at a time. How long this takes is unknown
until tried.

**New phone.** With phone-first storage an off-phone copy is required before this is safe (step V7). It should restore things, turns and
history; keys are entered again.

**Who is near** cannot be known. With the loudspeaker, private things are not named: "Something private is due. Okay to say it here?"

**Dead phone or killed app.** A force-stopped app cannot warn at the time. A calendar reminder pushed forward while alive might; it needs
calendar access, is experimental, and may sync elsewhere.

## Everyday talk (proposed)

**Saying nothing on the steps.** "Teeth, shower, clothes. I'll check at ten to eight." Then "Where are you?", then "Time to leave." Steps
stay unknown.

**Praise.** Usually "Marked." At a real finish one fact: "That's both swims this week." No mention of misses.

**Stopping.** "Stop", "quiet" and "shush" all stop speech; rings stay. "For today" extends it to the morning. It says which it did.

**A topic left out.** "No work talk this weekend." A firm date inside it is named once with a choice; silence means no reminder talk and it is
raised on Monday.

**Learning a time.** Only from "leaving now", never sensed. "Three times you left at quarter past. Get ready for then, or keep eight?"

**Lists.** "Add milk." At the shop: "I'm at the shop" reads the list. Speaking on arrival would need location at all times and is untried.

**Offline words** also include "not now" and "wait".

## Rounds, sleep, errands and restarts (proposed)

**Answering.** Just say "yes". It listens for a few seconds after its own question; no tap is needed.

**Mornings** are timed backward from the leave time: each step has its own moment, and silence moves to the next moment, never past leaving.

**Silent steps** that do not matter for leaving are not raised again that day.

**Rounds.** A missed round's items join the next; must-dos ring. In a meeting you told it about, the round waits, and after two hours folds
into the next. A long round gives three items, then asks "Three more, now or leave them?" Two unanswered questions end it; items stay open.

**Seven hours.** Wind-down is counted back from tomorrow's wake time. If it is past that: "Bed now gives about six hours." Said once.

**Errands in other apps.** It does not book or pay. It opens the app as far as it can, you press confirm, and on your return it asks "Booked?"
No answer keeps it open.

**After a restart or update** listening needs one tap. It must ring and say so.

## More cases (proposed)

**Morning hello** is at the wake time of that kind of day, after the wake alarm if you set one; it does not wake you by itself. A repeating
ring kept by the phone's alarm system says "If you did not hear me, tap here" unless the app cancels it after a heard hello. It survives an
ordinary app death, not a forced stop.

**Silent step for weeks.** After two weeks of no answer it is offered once: keep asking, keep it quietly in the list, or remove.

**Lists without a phrase.** A list can be given a time ("remind me at six") or read in the evening round: "Milk is still on the list."

**Battery low.** Before listening rests, it says once what stops. Rings stay.

**Cannot hear well.** After two unclear tries: "I can't make that out. Tap, or I'll ask later." Nothing is guessed.

## Safety and second yes (proposed)

**Help.** "Help" and "calm" are offline words. They lead to the safety path, the trusted contact and the emergency line you supplied, never to
"I've kept your words".

**Second yes.** A TV can repeat a name. For bills, endings and must-dos it asks for a fresh word ("To close the water bill, say maple"). A
child can still repeat it; erasing needs a tap. An ordinary "done" needs only undo.

**Listening time.** Eight seconds, stretching to fifteen, one repeat, then the thing stays open. Untested.

**Weakest assumption.** That you will welcome a phone that starts talking and keep answering it. One spoken choice of which rounds speak is
advised; the owner's decision that the coach speaks first stands.

## Moving what is there now

Nothing is deleted without your yes. The coach drafts a few groups (morning, a class day, dinner, winding down) and offers one at a time, at
your pace. Old routines and repeating items become rhythms or steps, asking times carry over, past results become past turns. Until you
accept a group, only the old reminders ask; after, only the new ones. One undo takes a group back and re-arms the old. What fits no group
stays as it is and is offered at the weekly talk.

## What makes each irritation impossible

"By design" means the rule rules it out; none of it is proven.

| Irritation | Rule | Holds? |
|---|---|---|
| Asked twice after postponing | Two voicings a turn a day (must-dos and timed steps excepted); one owner per item | By design, once old reminders are off for it |
| Two copies of one thing | Close match asked; "those two are the same" | No guarantee |
| Misses piling up | Turns close; rhythms carry nothing; one waiting list, one a day | By design; one-offs do wait |
| "Later" and then nothing | Every new time arms a ring, whatever the kind | Unless the phone is off or stops the app; then it says so after |
| Vanished without a word | Anything closed or merged is told once and can be asked for | By design |
| Nagging | Rounds, not a stream; "quiet" stops talk | Rings you asked for still sound |
| Guilt | No streaks, no debt, unknown is not missed, neutral words | By design |
| It decided for me | Ends, numbers, merges and firm dates need your yes; undo for the rest | By design |

These rules belong in `:domain`: one book of turns that voice, screen, ring and Gemini all read and write. No adapter may ask without it.

## What cannot be promised

Making you do it, or that it turns into habit. Hearing you through noise, calls, a flat battery or a phone that stops the app. Judging which
commitment matters to you. Talk as free and clever as a paid assistant without internet.

## Order of building

0. Prove it speaks first and hears on your locked phone.
1. The rules everything stands on: the phone store for turns, one ask, every new time rings, Changes with undo.
2. The spoken loop: done, later, not today, drop.
3. Rhythms with counts and steps, and the counted week.
4. Moving old items, then big things, then goals.

Each is judged on the phone before the next.

## The first build (proposed, not agreed)

**In:** speaking first on a locked phone about reminders you already have; "done", "later", "not today", "drop it" (asks "just today, or for
good?"), "undo", "help", "coach off" and "coach on"; a spoken warning after a restart; the old ring for an item replaced, not doubled.

**Not in:** repeats and weekly counts, steps, goals, moving old items, the phone as the home of the memory.

**Before building:** the locked test on the real phone, including with battery saver on. If speaking first cannot survive, the loop is
redesigned around one tap first.

## Decisions for the owner

1. **Repeating things by voice, with "so many a week".** Reverses ADR-019. Recommended: yes.
2. **Goals return** as their own kind. Reverses their retirement. Recommended: yes, after the loop works.
3. **The counted week table.** Is this what you want, above all when every day left is needed?
4. **Must-dos:** only what you mark, ringing until answered. Do firm dates count without marking? Recommended: yes.
5. **Two voicings a turn a day, then closed** for ordinary things. Recommended: yes.
6. **One turn a day** of a rhythm unless you ask? Recommended: yes.
7. **Moving old items** a group at a time? Recommended: yes.
8. **Order of building** as above, locked-phone proof first.
