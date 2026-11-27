# TEMP: strict PARA experiment (tentative, delete or promote later)

Status: **scratch, 2026-11-27.** Not a proposal. The question: how far does a *strictly* PARA schema get on
[use case 1](01-usecase-day-went-sideways.md), and what is the least we must add to make it work?

Method: Part 1 states strict PARA as a schema. Part 2 files use case 1's messages (writes) and asks its questions
(reads). Part 3 adds the minimum, one fix at a time, each tied to the failure that forced it. Hand-traced only; no
database.

---

## Part 1. Strict PARA as a schema

Strict = Tiago Forte's method as written: four top-level folders, notes inside them, **one place per note**,
ordered by actionability. PARA organises notes. It has no tasks, no routines, no people, no state, no events
(Forte keeps tasks in a separate app).

### Nodes (2)

| Label | Properties |
|---|---|
| `Folder` | `kind` (project / area / resource / archive), `name`, `created_at`. Projects only: `goal`, `due_at` (Forte defines a project by goal and deadline) |
| `Note` | `title`, `body`, `created_at`, `updated_at` |

The four top-level folders `Projects`, `Areas`, `Resources`, `Archives` are `Folder` nodes with no parent. Each
active project, area, resource and archived item is a child folder.

### Edges (2)

| Edge | Meaning |
|---|---|
| `IN` | Note to Folder: **exactly one**, the note's place |
| `CHILD_OF` | Folder to Folder: the tree |

### Rules

1. **Exactly one `IN` per note.** No cross-links, no tags.
2. **Organise by actionability, not topic:** a note goes in the Project it will be used for, else the Area it
   supports, else a Resource, else (when finished) the Archive.
3. **Moving is the only lifecycle.** Done project: move its folder under `Archives`. Resource turned Project: move
   the notes.
4. **Area vs Resource:** if ignored for a month would a standard slip? Yes: Area. No: Resource.
5. **Just-in-time organisation:** capture notes, sort them when needed.
6. **Shallow:** four top-level folders, few levels below.

That is the whole schema. Everything below is use case 1 tested against it.

---

## Part 2. Fitting use case 1

### 2a. Writes: what each message becomes

| kb says | Strict PARA write | What is lost |
|---|---|---|
| 13:55 vent (7 ideas) | One `Note` "Mon 30 Nov log" `IN` Area `Self`; plus separate Notes split out: "Timesheets 3 weeks behind" `IN` Area `Office`, "No overview of release dates" `IN` Area `Office`, "Local setup not run" `IN` Area `Office` | The original words are only in the log note, nothing links the split notes back to it. **Types are gone**: a blocker, a missed routine and a state are all just notes |
| "woke ~10:30, face and teeth, no breakfast, no water yet" | Text inside the log note | No wake event, no time anchor, no result per routine, "no water yet" (state) and "no breakfast" (miss) are the same sentence |
| "Backfill timesheets by Friday" | Folder `Timesheet backfill` under `Projects`, `due_at` Fri 4 Dec, `goal` "3 weeks filed"; a Note inside | Works as a project. Needs a folder for a 1-step job. No link to the obstacle it clears |
| Release rhythm (Mon release, Thu-Fri UAT) | Note "Release process" `IN` Area `Office`; UAT and release dates as text in the PROJ-4151 folder's note; folder `due_at` Wed 2 Dec | Dates are text, not data. UAT and the release can't be "things that break if 4151 slips". No weekly recurrence |
| "keep tickets updated daily" | Note in Area `Office`: "Keep tickets updated before 18:30" | Dedupe works (search the Area's notes). No repeat, no window, no results |
| Water, breakfast, khichdi, dishes (the habits) | Notes in Areas `Health`, `Home`: "Drink 2 L water" | Notes that describe a standard. Nothing can say "due now" or "done today" |
| Reels urge, "goal is to skip it" | Note `IN` Area `Self` | Which ticket it blocks is only in the text |
| "2 glasses of water; 4151 PR raised" | Append to the log note; edit the 4151 note | No result record, no "asked about" record |

### 2b. Reads: the six questions

| Question | Strict PARA can | Verdict |
|---|---|---|
| What is happening right now? (state, expiring) | Nothing: there is no state. Latest log note, read by a person | **fails** |
| What is due today, and what have I done? | Projects ordered by `due_at`. Nothing for routines or windows | **fails** for routines, partial for projects |
| What did I miss? | Nothing recorded as a miss; would mean reading notes | **fails** |
| What is in the way, and what could clear it? | Full-text search "blocker" inside a folder. No link from blocker to what it blocks | **partial** |
| What breaks if this ticket slips? | Open the folder and read the note | **fails** (no dependency) |
| Which few things to ask about? | Projects by `due_at` | **fails** (no cooldown, no memory of asking, no criticality) |
| *Strengths* | list a container, load one project or area, search, recently changed, archive on finish | **works** |

### 2c. The twelve "must do" items from the use case

| # | Must do | Strict PARA |
|---|---|---|
| 1 | Keep what he said | **yes** (a note) |
| 2 | Split a message and file each part | **partial** (notes, but types lost) |
| 3 | Know today's routines and windows | no |
| 4 | Tell a result from a state | no |
| 5 | Record results (done / partial / missed) | no |
| 6 | Place a late-reported time correctly | no |
| 7 | Goals with deadlines, and what depends on them | **partial** (project `due_at`; no dependency) |
| 8 | Obstacles linked to what they block | **partial** (a note in the same folder) |
| 9 | Avoid duplicates | **yes** (search the area) |
| 10 | Remember what Jarvis asked and when | no |
| 11 | Order a brief | **partial** (projects by `due_at` only) |
| 12 | Date arithmetic in code | no (no recurrence or date fields) |

**Tally: 2 yes, 4 partial, 6 no, out of 12.** Strict PARA is a good filing cabinet and cannot run Jarvis's day.

---

## Part 3. The minimum additions, in the order failures force them

Each row is one departure from strict PARA, added only when a failure above needs it. Marked **S** if it breaks
strictness, **-** if it is just a new kind of node alongside.

| # | Add | Forced by (2c) | Breaks strict PARA? |
|---|---|---|---|
| A1 | `Event` node: raw `said`, `transition`, results; `when_from` for late times; `FROM` edge to what it produced | 1, 2, 4, 5, 6 | - (extra node, but raw capture is the first rule of agent memory) |
| A2 | Typed content instead of one `Note`: `Task`, `Routine`, `Appointment`, `Obstacle` (labels say what it is) | 2, 3, 8 | **S**: PARA has one kind of note |
| A3 | `Routine` fields: `window_start/end`, `days`, `anchor`, `next_due_at` | 3, 12 | **S** |
| A4 | `State` slots with expiry | 4 (and "now") | - |
| A5 | `Want` fields: `status`, `criticality`, `due_at`, `lead_days`, `last_asked_at`, `next_nudge_at` | 7, 10, 11 | **S** |
| A6 | `Move` node (what Jarvis asked, when, outcome) | 10 | - |
| A7 | `BLOCKS`, `RESOLVES`, `DEPENDS_ON` edges | 7, 8 | **S**: cross-links beyond the one home |
| A8 | `INVOLVES` edge and `Person` | people in use case 1 (Kabir) | **S** |
| A9 | Archive as `archived_at`, not a folder | Part 2 (events, states and moves can't be moved into a folder; restoring needs the old home) | **S**: Archive stops being a place |
| A10 | Project/Area/Resource as typed nodes with their own properties, `kind` on `Folder` dropped | filing rules ask "is this a Project?" many times a day | mild |

After A1 to A10 the result is, label for label, the schema in [02-schema-basic.md](02-schema-basic.md):

- strict part that survives: three containers + the one `IN` home + the filing rules + the Area/Resource test +
  archive-with-contents + "areas emerge"
- everything else: events, state, moves, typed wants, dependency edges

### Rough size of each side (use case 1 only)

| | Strict core | Added by the fit |
|---|---|---|
| Labels | `Folder` (3 kinds), `Note` | `Task`, `Routine`, `Appointment`, `Obstacle`, `Event`, `State`, `Person`, `Move` |
| Edges | `IN`, `CHILD_OF` | `BLOCKS`, `RESOLVES`, `DEPENDS_ON`, `INVOLVES`, `FROM`, `SERVES` |
| Requirements met (of 12) | 6 of 12 fully or partly | 12 of 12 |

---

## What the experiment says

1. **Strict PARA alone fails use case 1** on half the requirements (6 of 12 not met at all). The failures are not
   edge cases: they are today, missed, state, and "what to ask".
2. **The minimum fix is large.** Ten additions, four of them breaking strictness (typed content, dependency
   links, Archive as a flag, routine and want fields).
3. **The schema in [02-schema-basic.md](02-schema-basic.md) is therefore close to the smallest workable PARA-based one.** Moving
   toward 100% PARA means removing A2, A3, A5, A7, A9 and losing the requirements they serve.
4. **If strictness matters**, the honest option is two layers: a *strict* PARA layer for **notes and reference
   material** (what Forte designed it for), and a separate **acting layer** (routines, state, obstacles, moves) that
   *links into* PARA containers, not one schema pretending to be both.

### Two-layer variant, one line each

- **Layer 1, strict PARA:** `Folder`, `Note`, `IN`, `CHILD_OF`. Reference notes: how-tos, advice, measurements,
  research. One home each.
- **Layer 2, acting:** `Routine`, `Task`, `Obstacle`, `Event`, `State`, `Move`. Each may carry an optional
  `REFERS_TO` edge to a Note or Folder. Not folders. Never `IN`.

This keeps Layer 1 100% strict and puts Layer 2's behaviour where it belongs. Not designed further here: it is a
direction to test, not yet a schema.
