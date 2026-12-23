# Screens: what an ordinary person met (2026-12-24)

The `human` agent used build 1.0.28-dev+64213e4 on the folded phone: about 33 screenshots, nothing saved, sent or changed. Voice and the orb were not tried. Screenshots stay outside the repo (private content).

## What this person wants

To know what to do today, to note things before forgetting, and to ask later "what did I say about that?" without digging.

In short: the app feels like a treasure hunt. It reports numbers and problems but takes you nowhere. Only the Coach screen felt like help: a few things to say and one box.

**The one wish it put first:** the first screen always offers one clear next step, in everyday words, and takes you there. Without it: "left on an island with no boat"; it stopped reading unknown words and only looked for a button it recognised.

## Frustrations, worst first

| # | What happened |
|---|---|
| F1 | Fixing the warning goes in a circle: Hand over says "Open Skill", the Skill screen says "Open Sync to Verify", which returns to the same warning. The real "Verify in Gemini" button is below all 17 waiting items. |
| F2 | "2 questions waiting… Answer" opens Hand over, where no question shows. |
| F3 | Today says "Nothing scheduled" although there is a long to-do list, found only via Show all, Engage, Next, All Next. |
| F4 | Hand over is a wall: old bits of own talk, many buttons, service and accessibility controls, the email address, several primary buttons. |
| F5 | "Show all" is a second app: about 14 rows and side bubbles that cannot be told apart. "Now" and "Calendar" open the same screen. |
| F6 | Unknown words: Engage, Clarify, In-Tray, Horizons, Drift, Actionable, Contract v27, Core Kernel, Cue the Stage. |
| F7 | Weekly review reads as homework and nagging. |
| F8 | Red warnings about days-old changes look like data loss. |
| F9 | Floating circles cover text and buttons; "Hyper" means nothing; moving them needs hold, pinch and twist. |
| F10 | Help points to a "Gemini tab" that does not exist. |
| F11 | Back is unpredictable, and once left the app from settings. |

## Wanted and not found

Here is your day; an obvious "add" button; the two questions themselves; "ask what I said" on the first screen; "just fix it" on a warning; the one next thing to do.

## Never wants to see

Version numbers, "skill", "sync", "queue", character counts, accessibility, API keys, models, diagnostics, database, a list of raw talk, speaking modes mixed into the menu.

What worked: Capture ("What's on your mind?" and Save), search (says what it looks through), Coach.

## More from the same trial: it did not feel welcoming

The person expected to open the app, see their life in one place, manage it and be coached, and was disappointed.

| # | Why it is unwelcoming |
|---|---|
| F12 | Nobody greets or speaks first. |
| F13 | Life is split across places, most of them behind "Show all". |
| F14 | The coach hides behind "Full talk". |
| F15 | It mostly says what is wrong: waiting, paused, out of date. |
| F16 | Dark boxes of equal weight, with circles over the text, so nothing says "start here". |

**Wanted on opening:** a hello, today in three lines, one next thing, one place to talk, and everything else hidden until asked.

The app speaks only when asked (ADR-028), so the hello is written on the screen, never spoken.

The verdict in your own words to the person: the UI and UX are sub-standard.

## The new shape

A redesign of the first screen and every path from it (hello, today, one next step, one place to talk to the coach), not a patch per screen.
The two things that look broken are still fixed first: the hand-over circle and "Answer" showing no question.

**The visual bar.** Every screen on these paths must meet it:

- One clear focal point: one bright card or button, everything else quieter.
- Nothing floats over content. The round buttons get their own strip at the bottom, and text ends above it.
- Dark boxes are not all equal: what is not the next step is plain text or a quiet row.
- Words about what is wrong never come first, unless it stops something of yours.

A proposal. Nothing is built, and nothing is removed without your yes. To-dos: [todos.md](todos.md), T74 to T85.

**The first screen** is the Coach screen you already open on, with the coach picture. Top to bottom: a written hello, **today in three lines**
(what is timed, what is on your list, what you are waiting for), **one next thing**, and one place to talk. Each line opens its list, so
your life is seen and managed from here. Everything else stays hidden until you ask.

The next thing is the only bright box, with one button that does it or takes you there, so it is clear where to start. Your own day comes
first: a question Jarvis needs answered, then what is timed today, then the best thing on your list. Housekeeping comes after, in one quiet
line. A setup problem leads only when something of yours cannot work without fixing it.

```text
┌──────────────────────────────┐
│        (coach picture)       │
│  Good morning.               │
│                              │
│  10:00  Dentist              │
│  4 things on your list       │
│  Waiting on 1 reply          │
│                              │
│ ┌ Next ────────────────────┐ │
│ │ Call the school for fees │ │
│ │ [ Done ]  [ Not now ]    │ │
│ └──────────────────────────┘ │
│  Say or type here...   [Add] │
│  What did I say? · 1 more    │
├──────────────────────────────┤
│  (quiet)              (talk) │
└──────────────────────────────┘
```

**The few places.** Today (timed things, and your to-do list under them), To sort (what you noted), Ask (search and talk), Goals (projects,
someday, weekly look-back), Settings. The same place has one name everywhere.

**Hand over** is one job: see what goes, send it. If something is in the way, the fix is on the same screen.

```text
┌──────────────────────────────┐
│ Hand over            [ Back ]│
│                              │
│ Gemini is not ready yet.     │
│ [ Check Gemini now ]         │
│                              │
│ 3 things to check            │
│  Dentist moves to Friday     │
│  [ Yes ]  [ Change ]  [ No ] │
│                              │
│ 17 things waiting  [ Show ]  │
│ [ Send to Gemini ]           │
│ More ›                       │
└──────────────────────────────┘
```

**Out of sight, not gone:** version numbers, "skill", "sync", "queue", character counts, accessibility, keys, models, diagnostics, database,
old talk and the account address. They sit under "Setup and repair" in Settings, or "More" on their own screen. A screen brings one up only
when it blocks you, in plain words, with the button that fixes it.

**Back** returns to the screen you came from, with your place kept. From the first screen it leaves the app, and only from there. Back closes
a sheet or panel before it leaves the screen. A fix never sends you to a screen that sends you back.
