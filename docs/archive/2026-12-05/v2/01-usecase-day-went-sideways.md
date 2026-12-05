# Use case 1: A day that went sideways

Source: [../usecases/01-day-went-sideways.md](../usecases/01-day-went-sideways.md) (the full dry run against D′.1).
This version says only what **kb needs**; it deliberately says nothing about nodes or queries.

**Who:** kb. **When:** a work-from-home Monday. He woke at 10:30, skipped breakfast, and at 2 PM hasn't started.

## What kb says, in order

| Time | kb says | What he needs back |
|---|---|---|
| 13:55 | One long message: woke 10:30, washed face, no breakfast, no water yet, timesheets 3 weeks behind, doesn't know release dates or which tickets are stuck, "office stuff is stopping me" | Everything he said kept; the facts sorted out; a first small step (water, food), then the one work item with a known blocker |
| 14:20 | "Releases are every Monday, UAT Thu-Fri before. Next is 7 Dec. Work out my dates." | Correct dates; his ticket gets a hard "done by"; a nudge before it is too late |
| 14:40 | "I want to always keep tickets updated with blockers and time. I always forget." | Notice he already has this; **don't create a duplicate**; read his ticket numbers back |
| 15:30 | "I want to scroll reels. I don't want to. The goal isn't to be productive, it's to skip this urge." | A swap that works; his stated goal respected (it is not "be productive"); the urge noted |
| 18:10 | `brief` | What matters now, ordered: urgent first, essentials, deadlines, then the rest |
| 19:30 | `check in`: two glasses of water, PR raised | A few questions, not all of them; not the same ones every time |

## What the system must be able to do (from this use case only)

1. **Keep what he said**, exactly, before interpreting it.
2. **Split one message into several things** and file each: a current state, a wake-up time, results of routines,
   obstacles, a new task.
3. **Know today's routines and their windows** (breakfast by 12:00, water until 21:00) and what has been done.
4. **Tell a result from a state.** "I haven't had water *yet*" is not a miss while the window is open.
5. **Record results as he reports them**: done, partly done, missed. A partly done routine stays on the list; a
   recorded miss still counts as missed.
6. **Place a late-reported time correctly.** "I woke around 10:30", said at 13:55, happened at 10:30.
7. **Hold goals with deadlines** (ticket by Wed 18:00) and what depends on them (UAT and the release break if the
   ticket slips).
8. **Hold what is in the way** (obstacles), link each to what it blocks, and link a task that would clear it.
9. **Avoid duplicates:** find the existing habit before creating one.
10. **Remember what Jarvis asked and when**, so the same three questions aren't asked each time, and a planned
    future reminder doesn't silence the item.
11. **Order a brief**: appointments today, essentials not yet done, hard deadlines inside their lead time, then the
    rest.
12. **Do date arithmetic in code**, never in the model ("next Monday" = 7 Dec).

## Questions the system must answer

- What is happening right now? (state, with expiry)
- What is due today, and what have I done?
- What did I miss?
- What is in the way of my work, and what could clear it?
- What breaks if this ticket slips?
- Which few things should Jarvis ask about right now?

## Not in this use case (deferred)

Predicting behaviour from patterns (the reels urge is only *noted*), step-by-step guidance, prices and cards,
other people's advice, saying "stop", private data. They belong to use cases 2 to 6.
