# PARA and GTD: 38 hard questions, answered

All names, dates and examples are invented. Written 2026-12-27 from the code and the Gemini skill text. Nothing was run, built or tried for
this page. Claims about Forte (PARA) and Allen (GTD) are from the advisors' own knowledge, not looked up.

## Read this first

- **The methods are not done properly yet.** The store can hold most of it. The paths you would use do not keep the rules.
- **Nothing is marked built and tried.** There is no record of anyone taking a PARA or GTD flow through on a phone.
- **Today Jarvis sends notifications and does not start talking.** It should speak first (ADR-043, ADR-044); that is being built as the first
  slice and is not yet proven on a locked phone.
- **Every talk quoted below is a proposal**, unless it says "today".
- **Decisions for the first iteration are made**: see "Decisions" at the end. Where an answer and a decision differ, the decision wins.

One mark ends each answer:

| Mark | Means |
|---|---|
| BUILT AND TRIED | In the app and seen working on a phone |
| BUILT NOT TRIED | In the app or the Gemini skill, read in code, not seen working; often with gaps |
| DESIGNED ONLY | Worked out in [27-living-the-day.md](27-living-the-day.md), not built |
| MISSING | Not in the app and not worked out before this page; the proposal here is new and untested |
| OWNER'S CHOICE | Needed a choice when asked; see "Decisions" |

## The words used

```
Area      a standard you keep; never "done"                     Health
Project   an outcome with a finish line                         "Passport renewed"
Task      one thing you can physically do                       "Find last year's form"
Routine   the old repeating kind; existing ones work, no new ones can be made
Rhythm    proposed: the repeating kind that replaces it
Note      nothing to do, something to know
Resource  a topic you may use later                             Recipes
Archive   finished or dropped; kept, searchable
```

---

## 1. What holds what

### 1. Take "gym". What is under it?

You say: "Gym six days a week, a different workout each day. Gym fee on the 3rd. I want to lose some weight by summer."

```
Health (area; never ticked)
 |- Lose some weight, by summer       closed only by you: reached / changed / let go
 |- Gym (rhythm, six days, 07:00)     never ticked; only paused or ended
 |    |- order: push, pull, legs, push, pull, legs
 |    |- each session: its exercises
 |    |- steps: pack bag (night before), leave 06:40
 |    `- turns: one per day: which session, done or not, your words        <- ticked
 |- Gym fee (bill, monthly)           each month ticked
 `- Buy gym shoes (task)              ticked once
Bag contents: a checklist attached to Gym (ticks reset)
```

Can be ticked: a day's turn, a month's fee, the shoes, a bag line. Can never be finished: Health, and Gym itself. Later, on Wednesday you
hear "Legs. Bag packed?" and only Wednesday's turn changes.

Today: an area, a checklist note for bag or exercises, a repeating bill, and, if one already exists, an old routine with "so many a week". The
workouts cannot hang from it, a new one cannot be made, and old routines do not show in To do or on the area page. A weight goal can only be a
note or a dated project. Neither method has a box called habit; the rhythm is this app's own idea.

**MISSING**

### 2. Can an area have tasks of its own?

Yes. GTD allows single actions with no project.

| You say | Kept as | Where |
|---|---|---|
| "Buy new gym shoes" | task | straight in Health |
| "Renew the membership by the 3rd" | repeating bill or dated task | Health |
| "Go on Tuesday" | one turn of the gym rhythm (today: a repeating appointment) | Health |

"Buy gym shoes." It is filed under Health. Saturday you ask "anything to buy?", it is read back; "got them" ticks and archives it.

Who decided: the Gemini skill. It files a task in a project, else an area, else a **resource**. The last is wrong: a resource is reference, so
an action can hide in a recipes folder. The phone's own To sort screen never picks a home, and Gemini is told not to file those again, so they
stay homeless.

**BUILT NOT TRIED**

### 3. If you never say "area" or "project", how does it decide?

GTD's order: is there anything to do? One action or more? Does it end?

| You say | Should become | Today's likely result |
|---|---|---|
| "I need to get fit" | a wish kept as a note, offered later | a value note |
| "Gym six days a week" | a rhythm | a repeating item that cannot express six chosen days |
| "Run 5 km by March" | a project with a first action | a project |
| "Sort out my knee" | a project, first "book the physio" | project or task, nothing decides |

A wrong guess today is noticed only by looking: Gemini says a few lines of what it filed; the phone shows no "this went here, undo". Proposed:

> "Sort out my knee."
> "Sounds like more than one step: a project called Knee, under Health. First, book someone to look at it?"
> "No, it's just booking the physio."
> "A task then, under Health."

It asks only when the kinds would behave differently ("Is there a finish line?").

**BUILT NOT TRIED**

### 4. Does an area ever create a project by itself?

No, and it should not (ADR-028). What is missing is the offer: GTD expects areas to produce projects, mostly at the review.

| Area | A project should appear when | It asks | If you say nothing |
|---|---|---|---|
| Health | you name a date ("a 5 km run in March") | "A project? What is the first step?" | nothing is made; words kept unsorted |
| House | a repair needs a second step | "The leak is two steps now. Project?" | stays a task |
| Parents | a hospital date | "Get ready for the visit as a project?" | the appointment stays alone |
| Work | a deliverable ("report by Friday") | "What does finished look like?" | a dated task |

**MISSING**

### 5. Can a project sit inside a project?

Today: no. A project only serves an area, tasks have no subtasks, areas nest two levels. Allen lists each outcome as its own project; PARA is
flat. Proposed: **one level, by a "part of" link.** A part is a real project (own finish line, next action, state) shown inside its parent.
Below it, only tasks and checklist lines. You say "the school bit of the move".

```
House move (project, by 1 May)
 |- Packing (part)            next: get boxes for the kitchen
 |     checklist: kitchen, bedroom, books
 |- Children's school (part)  next: ask for the transfer letter
 |- Electricity (task)        apply for the new connection
 `- Old deposit (waiting)     landlord, since 3 April
```

"We are moving in May." It asks what finished looks like and the first step. Later: "the school thing is its own job." It becomes a part. All
packing lines ticked: "Is the packing actually done?" The move closes only on your word. A third level becomes "this needs that first".

**MISSING**

### 6. Step, task, project or note? "Get the passport renewed"

| What | Kind | Why |
|---|---|---|
| Passport renewed | project | more than one action |
| Get the photo | task | one action |
| Fill in the form | task | one action |
| Appointment, 14 May 11:00 | appointment | happens at that time |
| Passport in the post | waiting, on the office, since 14 May | someone else's move |
| "They said four weeks" | note | nothing to do |

A step or checklist line has no date of its own and matters only inside something. It changes kind when it grows ("the photo needs a haircut
first"): the app should say "that is more than one step now".

Today: Gemini turns a task into a project only if it is not already in one, and a project back into a task only if empty. Convert also exists by
voice, applied at the next hand-over.

**BUILT NOT TRIED**

### 7. Things that belong to two places

**One record, one home, never copied.** "Pay Mira's college fee by the 10th" is a bill under Money. Asking "what's going on with Mira?" should
show it too, through an "also about" link; ticked once, done in both. The office gym's home is Health; "work" is where and when.

Today: one home, never copied, which is right. The second view is only a name in the title or a link to a person.

**BUILT NOT TRIED**

### 8. Done, stalled, paused, dropped

| | Done | Stalled | Paused | Dropped |
|---|---|---|---|---|
| Area | never | neglected for weeks | "leave it for now" (not possible today) | retired or merged, on your word |
| Project | you say the outcome is true | no next action, wait or date | hidden until a date | archived with why |
| Task | it happened | keeps being put off | hidden until a date | archived |
| Step | ticked for this time | no such state | skipped this time | line removed |

All steps ticked but not achieved: the form is posted, no passport.

> "Everything is ticked. Is the passport in your hand?" "No." "Waiting on the passport office, from today. I'll ask in two weeks."

Today: it shows "All steps are done" and offers Coach; nobody asks about the outcome. The button labelled "Next step" marks the step done.

**BUILT NOT TRIED**

---

## 2. Gym six days a week: schedules and coaching

### 9. One thing, six things or a weekly pattern?

One thing with a pattern. Six rhythms would mean six counts and six things to pause.

| Day | Stored as | You hear |
|---|---|---|
| Mon | turn: push | "Push day." |
| Tue | turn: pull | "Pull day." |
| Wed | turn: legs | "Legs. Bag packed?" |
| Thu | turn: push | "Push day." |
| Fri | turn: pull | "Pull day." |
| Sat | turn: legs | "Legs." |
| Sun | nothing | silence |

The order is "next in line", not tied to a weekday. The workouts are yours, said once; it does not make up a programme. Changing three to six:

> "Gym six days a week now."
> "Which day off, and what time?" "Sunday, seven." "Six days, Monday to Saturday at seven. Past days stay as they were."

Today: no such view and no workout names. New repeats are daily, weekdays, weekly, monthly, yearly or every N, so "Monday to Saturday" cannot be
one new item (two would do it: weekdays, plus Saturdays). An existing old routine can have its days changed through Gemini.

**MISSING**

### 10. Office day, college run, Sunday, holiday, late night

**One gym rhythm, a usual time per kind of day, and dated exceptions.** Not a schedule per day, not a copy per office day.

```
Usual 07:00 | college-run day 18:30 | Sunday off
Exceptions: 10 March off (holiday) | 11 March 08:00 (late night, this once)
```

- Tuesday: "College run, so gym at half six."
- Wednesday "holiday today": "Gym as usual, or off?" Off is cancelled, not missed; the next workout stays next.
- Late Wednesday: "Eight instead of seven tomorrow?" It never moves it itself.
- Any time change: "Just this once, or from now?"

Today: fixed times can differ by weekday. "Office / home / weekend" is set for today only, and office items are hidden by matching words in
titles. No holiday, no late night.

**DESIGNED ONLY**

### 11. You miss Monday and Tuesday

Nothing piles up and nothing is owed. **Wednesday is the next workout in line**, so leg day is not lost.

| Gap | What happens |
|---|---|
| Two days | Carries on at the next workout. It may offer the day off once ("use Sunday?"). Never two in a day. |
| A week of fever | "I'm ill" pauses optional things, "Still resting?" once. After "I'm better": "Short version, the usual, or not yet?" |
| A fortnight away | A dated pause; bills raised before you go. On return: "Carry on where you were, or start the order again?" |

No answer is recorded as unknown, never missed. Today: an unreported day is "unreported", counts carry no debt, there is no order, and illness
means pausing items one by one. The coaching wording in the code says "slipped again" and "slipped N times", which counts your failures and
should go.

**DESIGNED ONLY**

### 12. The talk before

Only for things you said yes to. It starts at your get-ready time and knows today's workout, your short version, what you once said helps, and
what you said last time. It does not guess your mood.

> "Gym at seven. Legs. Bag ready?" "Yes." "Good. I'll be quiet now."

A day you do not want to:

> "Gym at seven. Bag ready?" "I really don't want to."
> "Okay. The short one, move it, or not today?" "Not today."
> "Left. Nothing carries over."

No "you'll feel better", no second push. Today: at most one get-ready notification (45 minutes before by default) with a saved obstacle and
what helps. No talk.

**DESIGNED ONLY**

### 13. The talk after

> "How did gym go?" "Did half." "Part done. Anything to remember?" "Ran out of time."
> Next time: "Last time ran short. Full one, or the short one?"

> "Skipped it." "Okay. Want to say why? No need." "Work." (Next session starts plain.)

> "My shoulder hurts." "Sorry. I can't judge a shoulder; someone who can look at it is the one to ask. I've noted it."
> Before next time: "You said your shoulder hurt. As planned, your short one, or leave it?"

Kept: your words and date, private. No advice on rest or exercises. Chest pain, fainting or "can't breathe" get "stop and get help" and the
emergency screen, never gym talk; today's distress check covers self-harm phrases only, no medical emergency or abuse, which the requirements
ask for.

Today: done, partly, skipped or missed can be reported. Nothing changes what you hear next unless an obstacle with a remedy was saved.

**MISSING**

### 14. A month of "too tired on Fridays"

Offered once, at the weekly talk, not on a tired Friday:

> "You've said you were tired on several Fridays. Move it, make Fridays short, rest on Fridays, or leave it?" "Short."
> "Short on Fridays from now. Say undo any time."

It differs from nagging: it offers to change the plan, not you; once; "leave it" is a real answer (not raised for six weeks); only reasons you
said. Today: nothing notices weekdays; after repeated put-offs there is a "stuck" card.

**MISSING**

### 15. Before and after, for things that are not gym

Coaching belongs to **the thing you said yes to** (task, project or rhythm). An area only sets a default tone. Time of day decides when it
speaks. "Never for this one" wins.

| Thing | Before | After |
|---|---|---|
| Hard talk with the boss | "Want to set down the one thing you need to say?" | "Done? Anything to keep, or let it rest?" |
| Child's exam week | "Exam week. Want home jobs thinned?" | "Anything to note?" It never asks for marks. |
| Hospital with a parent | "Papers and questions ready?" | "Anything to write down or someone to tell? Or nothing." |

Today: obstacles, asking times and "don't ask" attach to single items. The talks do not exist.

**MISSING**

---

## 3. Change something at the top

### 16. "Gym is off for two months, my back"

Everything under it is sorted into stops, stays and ask, read back, and written as one change.

> "Sorry about your back. Gym off till late February: days, reminders and coaching stop. History and the shoes on your list stay. The fee
> reminder stays, stop that too? The summer goal: keep the date, move it, or park it?"
> "Keep it. Park it." "Gym off, fee reminder stays, goal parked. Yes?"

On return: "Back to gym? Start light, longer off, or change it?" No answer leaves it paused. With no date given, it stays off until you say.

Today: the gym routine can be paused to a date, also by voice. Its tasks keep their own state; bills and medicine keep ringing, which is right.
No goal to stop, nothing asks about fee or shoes. **An area cannot be paused:** from reading the code, "pause Health" may be answered as queued
while the script that applies it only matches items. Not run.

**MISSING**

### 17. The house move shifts by three weeks

Neither method moves dates. Proposed: each date is **follows the move** or **fixed by someone else**; unmarked ones are asked.

| Item | Date | Kind |
|---|---|---|
| Start packing | 24 April | follows |
| Change of address | 2 May | follows |
| Van booked | 1 May | fixed: you must rebook |
| Notice to landlord | 1 April | fixed: may already be binding |

> "Move is now 22 May. Packing and address move three weeks. The van and the notice do not; you'd change those with them. Yes to the two?"

Today: only the date you name moves.

**MISSING**

### 18. Finish, drop or merge a project with open things

> "Three are still open: get the deposit back, return the router, cancel the paper. Close them, or keep any?" "Keep the deposit."
> "Deposit moves to Home, the other two are archived with the project. Yes?"

A drop archives, never deletes. A merge keeps both histories and asks only about duplicates.

Today: ending a project (voice needs a tap) closes and archives everything inside and lists what depended on it. "Finish" offers to keep notes
only; to keep an open task you move it first. Areas merge and are not ended. A project with no notes has no folder page, so no Finish there.

**BUILT NOT TRIED**

### 19. Move, make real, or turn into a forever habit

The thing keeps its identity; history, notes and obstacles travel with it.

| You say | Should happen | Today |
|---|---|---|
| "Guitar is under Fun, not Work" | home changes | move exists, also by voice |
| "Let's really do the pottery idea" | someday becomes a project; asks outcome and first action | only the someday flag changes |
| "Course done, keep practising twice a week" | project closes as achieved; a linked rhythm starts counting from zero | not possible |

The last keeps two records, so "when did I finish the course?" stays answerable.

**BUILT NOT TRIED**

### 20. Six missed steps: what changes upward?

Nothing above changes by itself. You hear it **once**, at the lowest level that can act, at the weekly talk:

> "Swimming has been hard to fit lately. Keep it, make it smaller, pause it, or look at the goal?"

Project, area and goal show plain facts if you open them and raise nothing about the same cause. It never says "six". Today: a project with no
next action, or an area with two quiet weeks, turns amber; old routine misses show as a number in review. No yearly goal link, and nothing stops
several places raising one trouble.

**MISSING**

### 21. What can be undone?

Today: a reorganisation (move, rename, merge, convert, pause, end) applied by Gemini can be taken back for **30 days**, by voice too. An unsent
change can be withdrawn. Captured words are never removed by undo. Ending by voice needs a tap. I found no undo for To sort decisions or other
edits Gemini makes in free talk.

Proposed: a sentence that touches many things is **one** change group; "undo that" reverses all of it, and says which items were edited since.
Anything touching several things or a firm date is read back and needs a yes naming the thing. Cannot be undone: words already spoken aloud,
payments or calls made outside the app, a missed ring, a confirmed erase, anything already sent to an AI provider.

**BUILT NOT TRIED**

---

## 4. Emptying your head and sorting it

### 22. A two-minute ramble

"The water bill's due Friday. I'm worried about Mum, she sounded tired. We should repaint. Oh, I posted the parcel. Actually don't repaint,
just the door."

| Heard | Kept as | Asked back |
|---|---|---|
| Water bill | bill, Friday | nothing |
| Worry about Mum | your words, private; no task | "Ring her, or just note it?" if you want |
| Repaint | replaced | nothing |
| Just the door | someday | "Someday, or this month?" |
| Parcel posted | done, matched to the open task | "Ticked 'post parcel'. Right?" |

Today: the whole talk is kept with draft changes, a later line is linked as replacing the earlier, nothing is filed without review or Gemini, and
a worry is not made a task. How well a changed mind is understood is untested.

**BUILT NOT TRIED**

### 23. Is there a tray? Who empties it?

Yes, **To sort**: you, one item at a time: do now, later with a place, date, waiting, bigger thing, reference, bring back later, someday, bin,
skip. It is the best piece of GTD in the app. Gaps: a second tray (spoken talks only Gemini files, and it files what it is sure of without your
verdict); unsent typed notes are missing from To sort; ignored for a month, items wait and nothing calls you. Proposed: one tray, offered at the
weekly talk, spoken one at a time.

**BUILT NOT TRIED**

### 24. "Do the taxes"

In GTD it is a project and needs a next physical action.

> "Do the taxes." "What's the first thing you'd actually do?" "Find last year's form."
> "Project Taxes, first: find last year's form."

No answer: it stays unsorted, visibly. Today: the "bigger thing" path in To sort requires outcome and first action; "Do it later" and Gemini let
"do the taxes" through.

**BUILT NOT TRIED**

### 25. Things that are not to-dos

| You say | Goes to |
|---|---|
| A soup recipe | resource: Recipes |
| Washer warranty till 2029 | note under Home (should offer a reminder before it ends) |
| What the doctor said | private note under Health |
| Children's clothes sizes | one running note under Family |

"What did I say about the washer?" finds it, offline too, by matching words. It becomes a to-do only when you say there is something to do;
there is no one-step "make this a to-do". From To sort you choose only the bucket; the folder waits for Gemini.

**BUILT NOT TRIED**

---

## 5. Choosing what to do now

### 26. Twenty minutes, tired, at home

Should be: "Ring the plumber, about five minutes. I left out two desk things and the long cupboard sort. Another?"

Today: To do lists by place, ordered by today's picks, essential and date. Time and energy filters appear only if items have values, and items
without them always pass, so "5 minutes" lets a two-hour task through. It shows nothing about what it left out. A spoken "what's pending?"
returns up to three, favouring money, deadlines and promises.

**BUILT NOT TRIED**

### 27. Four kinds of time

| Kind | Example | Kept as |
|---|---|---|
| Fixed to a time | dentist Tuesday 4 pm | appointment |
| Must be done by | school fee by the 5th | firm due date |
| When you can | buy shoes | task with a place |
| Maybe one day | learn guitar | someday |

"Gym at 7" is on the calendar only if it truly must happen at seven; otherwise seven is a rhythm's usual time. Pretend deadlines do appear: "On a
date" in To sort, or a date with no consequence, becomes a "soft" due date, and actions added on the phone default to "today".

**BUILT NOT TRIED**

### 28. Waiting on someone, to three weeks of silence

> Day 1: "Waiting on the shop for my refund." Kept: waiting, on the shop, since today, look again in a week.
> Day 8: "Refund, a week. Chase, wait, or drop?" "Wait."
> Day 22: "Three weeks on the refund. Put 'ring the shop' on your list?" It messages nobody.

Today: who and an optional follow-up date are kept and it returns that day. **"Since when" is lost when set by voice or through Gemini** (To sort
keeps it). Nothing escalates.

**BUILT NOT TRIED**

### 29. Where you are and what you have

Today: five fixed places (desk, home, calls, errands, anywhere), picked by tapping. No "at Mum's", no location. Proposed: your own places said
aloud, no tracking; if unknown, it shows everything. Speaking when you arrive would need location all the time, costing privacy and battery.

**BUILT NOT TRIED**

---

## 6. Looking back, goals and putting away

### 30. The weekly look-over

About five minutes, resumable: "Five minutes, the full one, or not today?"

Good week:

> "Passport form and both swims done. Anything new on your mind?" "Repaint the door sometime."
> "Someday. One wait: the refund, ten days. Chase?" "Monday."
> "Next week's firm date is the water bill. The move has no next step. What is it?" "Ring the van people." "Saved. That's it."

A week you did nothing:

> "Quiet week. Only what can't wait: the water bill, Thursday. Keep it there?" "Yes."
> "Nothing carries over. Anything on your mind, or stop?" "Stop."

Three skipped: "A two-minute version, another day, or no weekly talk?" Then quiet; dated things still ring. It never says how long it has been.

Today: eleven tapped steps that follow Allen well. A card from Sunday evening to Monday noon, never a voice or notification; finishing hands to
Gemini. Length not measured.

**BUILT NOT TRIED**

### 31. A yearly goal

```
Goal  "Save for the trip", by December      area: Money
 fed by  Rhythm: move a set sum on the 2nd
         Project: book the tickets (from September)
```

January: you say it; it asks the first action. Bad April: "You told me two months saved. Keep, change the date, or let it go?" December: what
happened, in your words. No "you are behind". Today: a free-text goals note linked to nothing; goal records were retired on purpose.

**OWNER'S CHOICE** (decided below)

### 32. Where finished and dropped things go

The Archive, linked with the date, searchable and marked; nothing is deleted. A year on, "when did we last service the car?" is answerable only
if someone marked or noted it then; unreported completions are barely recorded. "What did we do about the school move?" returns that project's
tasks, notes and talks if they were kept in it. How far back the offline copy reaches was not checked.

**BUILT NOT TRIED**

### 33. Noticing neglect without making you feel bad

One per weekly talk, at most.

| What | Noticed today? | Said |
|---|---|---|
| Project with no next step | yes | "The shelf has no next step. Name one, park it, or leave it?" |
| Area untouched | amber after two quiet weeks unless "quiet is fine" | only if you ask: "Friends has had nothing lately. Fine as it is?" |
| Last year's someday | no | "A year ago you said pottery. Still a maybe, or let it go?" |

Nothing is archived by itself; "fine as it is" is remembered for months.

**BUILT NOT TRIED**

### 34. Is there a ceiling?

Today: a soft limit of **8 active projects**; the Gemini skill asks which goes on hold before adding a ninth. No limit on areas. It comes from
the app, not the methods (Forte speaks of roughly 10 to 15, Allen of 30 to 100, neither caps), and this app's requirements say no cap.

**OWNER'S CHOICE** (decided below)

---

## 7. The grilling

### 35. PARA, bucket by bucket

| Bucket | The book | The app | The gap in your week | On purpose? |
|---|---|---|---|---|
| Projects | short effort with a goal, usually a deadline | outcome; area and deadline optional; cap 8 | a parked project can show as "working on" and "maybe later" | cap and optional parts: yes |
| Areas | a standard to keep up | has a standard; holds tasks and old routines | your gym does not show in To do or on its area page | tasks: yes |
| Resources | topics of interest | also allowed to hold tasks | an action can hide in a recipe folder | no, a mistake |
| Archive | anything inactive | one archive; "on hold" goes there per the skill, pause is a separate state | "on hold" means two things | partly |

PARA files information by how actionable it is. Using it as the task database too is a house choice.

**BUILT NOT TRIED**

### 36. GTD, stage by stage

| Stage | State |
|---|---|
| Capture | Good. Kept at once, even when unsure. |
| **Clarify** | **Weakest.** Two sorters: one files without your verdict, the other gives no home, time or energy; "do the taxes" gets through. |
| Organise | Fair. Waiting loses "since"; places are fixed; wishes get soft dates. |
| Review | A good checklist that never calls you and has no spoken form. |
| Do | A sorted list, not a choice by place, time, energy and priority. |

A practitioner would call fake: a "To do" that hides recurring work, "5 minutes" that includes anything, a review that waits to be found.

**BUILT NOT TRIED**

### 37. Where the two methods clash

| Clash | Who wins today | When you feel it |
|---|---|---|
| PARA likes deadlines; GTD invents none | GTD: open-ended allowed | a project drifts undated |
| A cap on active work vs GTD's complete list | the cap, as a question | the ninth real thing |
| "Someday" list vs PARA's archive | both | "park it" can land in either |
| Reference files vs PARA's four boxes | PARA | filing asks for a box before a place |
| Areas as folders vs GTD's areas of focus | they agree | no clash |

Rule: **GTD decides what you do; PARA decides where information lives.**

**OWNER'S CHOICE** (decided below)

### 38. A fortnight, and where there is no answer

Gym six days a week, office, a house move, a parent in hospital, a child's exams.

| Day | Happens | No answer today for |
|---|---|---|
| 1 | gym, office | the six-day order and today's workout |
| 2 | move booked | which dates follow the move |
| 3 | hard talk with the boss | coaching that starts by itself |
| 4 | parent admitted | "everything changes today" |
| 5 | hospital | pausing a whole area; several office things at once |
| 6 | exam dates | asking less in exam week |
| 7 | review | it does not call you and cannot be spoken |
| 8 | holiday | holiday |
| 9 | late night | late night |
| 10 | shoulder hurts | changing the next session |
| 11 | move shifts | moving the right dates with a read-back |
| 12 | refund silent | "since when", and chasing |
| 13 | gym off two months | goal, shoes, fee and coaching together |
| 14 | "what changed?" | one history of changes with undo |

**MISSING**

---

## Missing pieces, biggest first

1. A repeating thing you can make by voice: chosen days, a count, a rotating order, steps.
2. One way to sort where every item gets your verdict, a next action and a home.
3. A coach that starts by itself (first slice being built) and a weekly review that does.
4. Old routines shown where you look.
5. Before and after talks: a yes per thing, a note per turn, a safe path for pain and emergencies.
6. Kinds of day and dated exceptions.
7. A change at the top with a read-back: pausing an area, dates that follow or do not.
8. One change history with "undo" for everything, not only reorganisations.
9. An honest "what now": time, energy, what was left out.
10. Goals linked to what feeds them; parts of a project; "also about" a second area.

Small faults fixable on their own (none fixed yet): "slipped N times" wording; "since when" lost on waiting; "Next step" meaning "done";
"5 minutes" passing long tasks; tasks allowed in resources; "pause" offered for an area.

## Decisions (decided by lead and proxy on the owner's instruction, 2026-12-27)

The owner can overturn any of these. None is built.

**Slice 2, "gym six days a week"**

1. Repeating things are made by voice, with "so many a week", read back once and saved on a yes (ADR-050, reverses part of ADR-019).
2. One question in one breath: "Which day off, and what time?" "It varies" is a fine answer to either.
3. Workouts are never required. Named ones go in order; a missed day does not skip one. "What's today?" and "do legs instead" work.
4. One line before and one "how did it go?" after. The one extra try goes into the next talk, not a new ring. "I went", early or next day,
   closes it and silences the rest. No answer is unknown, never "missed".
5. The week runs Monday to Sunday; done and half both count; no streaks. After a miss, the day off is offered once; never two in a day; next
   week is six again with nothing to catch up. A mid-week start counts only the days left.
6. After saving, "What's it for?" once, skippable. Said back when asked, or with the week's last count. No separate goal kind yet.
7. Setup asks once "May I say gym out loud?" A yes covers the word and the workout name. Anything about pain or your body that Jarvis raises
   asks each time; if you bring it up, it answers. This narrows "ask before saying private things" for this one thing only.
8. "I don't want to": the short version (if you named one), move, or not today. No second push.
9. Pain words are kept as your note; next time: as planned, short, or leave it. Chest pain, fainting or "can't breathe" get "stop and get help".
10. "Gym off": talk stops. "Fee reminder stays, stop that too?" With a date it asks before restarting; without one it stays off until you say.
11. Done, half, later (with a time), not today, stop and undo work by voice without Gemini. Time and day off change by voice. It offers to
    switch off old gym reminders. If it cannot speak or hear, it says so and opens the exact screen.

**Later, not in slices 1 or 2**

Goals become their own kind (needs its own ADR); parts of a project, one level, as linked projects (the weakest choice: a house move may need
more); remove the cap of 8; no tasks inside resources; Gemini may file but shows each with undo; coaching is per thing after a yes; GTD decides
actions and PARA decides where information lives; "park it" means someday.

Who answered: the methods advisor (PARA and GTD), the wellbeing advisor (talks and wording), the designer (shapes and changes), the proxy (the
decisions). The voice advisor was not asked. A few of the advisors' code claims were re-read; most "today" details rest on reading code, none
on running it.
