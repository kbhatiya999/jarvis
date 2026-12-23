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

A proposal. Nothing is built, and nothing is removed without your yes. To-dos: [todos.md](todos.md), from T74, with the build order.

**The first screen** is the Coach screen you already open on. The coach picture there stays on by default (ADR-028 (11) is about the
full-screen one). Top to bottom: a written hello, **today in three lines** (what is timed, what is on your list, who you are waiting for),
a "3 notes to sort" line when there is something to sort, **one next thing**, and one place to talk. Each line opens its list, so your life
is seen and managed from here. Everything else stays hidden until you ask. Unfolded, today is shown once, not on both halves.

The next thing is the only bright box, so it is clear where to start. It has one bright button and at most one quiet one, chosen by what
the thing is: a to-do is **Done** or **Not now**; an appointment is **Move** or **Cancel**, never ticked. **Not now** on a to-do asks:
another day, waiting on someone, maybe later, or drop. Wherever Not now only puts a thing off, it says when it comes back. Your own day
comes first: a question Jarvis needs answered, then what is timed today, then the best thing on your list. Housekeeping comes after, in one
quiet line. A setup problem leads only when something of yours cannot work without fixing it.

```text
┌──────────────────────────────┐
│        (coach picture)       │
│  Good morning.               │
│                              │
│  10:00  Dentist              │
│  4 things on your list       │
│  Waiting for 1 person        │
│  3 notes to sort             │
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

**The places.** One list, used by every screen, button, arc and help page. The same place has one name everywhere.

| Place | What is there |
|---|---|
| Today | timed things; under them, on today only and set apart, the to-dos with no date; the day plan |
| To do | your next things, by where you are or how long you have; **Waiting for** (who, since when, nudge); **Lists** you reuse |
| To sort | notes not yet sorted |
| Things I'm working on | anything with no next step is marked; **Maybe later** kept apart; the weekly look-back |
| Parts of life | home, health, money, work, family, or whatever yours are |
| Kept | notes and links for later; journal; **Finished and old** |
| Ask | find what you said, or talk to the coach ("Search" and "Chat" become this) |
| Settings | five daily things, then setup and repair |

"Add" is a button, not a place. "Waiting" means only people you are waiting for; things still to go to Gemini are "to send". Plain names:
Someday is "Maybe later", Tickler "Bring back on a date", Archive "Finished and old", Resources "Things to keep", Areas "Parts of life",
Stalled "No next step".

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
│ 17 things to send  [ Show ]  │
│ [ Send to Gemini ]           │
│ More ›                       │
└──────────────────────────────┘
```

**Out of sight, not gone:** version numbers, "skill", "sync", "queue", character counts, accessibility, keys, models, diagnostics, database,
old talk and the account address. They sit under "Setup and repair" in Settings, or "More" on their own screen. A screen brings one up only
when it blocks you, in plain words, with the button that fixes it.

**Back** returns to the screen you came from, with your place kept. From the first screen it leaves the app, and only from there. Back closes
a sheet or panel before it leaves the screen. A fix never sends you to a screen that sends you back.

## The person's verdict on the to-dos

None rejected. Wanted first: **the one box** (add, ask and talk, by typing or voice); **today and the one next thing**; **no going in
circles, a clear hand over and "Answer" fixed**.

- The box says what it saved and where, shows "I didn't mean that", and answers in a sentence.
- The next thing says why, offers "Not this one", and "I'm swamped today" moves the rest without blame.
- Also wanted: who owes a reply, where a paper, price or promise is, and one plain sentence on what happens to what it hears.
- "Show all" is six rows understood without opening: Today, To do, To sort, Things I'm working on, Ask, More.

## After trying the first build: not enough

The `human` agent, on the new screens: still "boxes and buttons", a form to fill in; a to-do app with a talk button added, not an AI-first app. Not yet designed or decided.

- Opens with a sentence that talks to you, one button, other choices as quiet text. Your day as a spacious list or timeline.
- One place to say or type anything; the app files it. No sorting, hand over or sync for the person to do.
- It shows what it did, with one-tap undo, and brings the list or date into the talk. Menus are the backup.
- It gets quieter as it learns you: the few things that count, not 68.
- A tick or small movement when something is done.
- See two or three layouts before building.

**Shape the Human chose:** one flowing page, talk or type at the bottom, what is needed appears there. Not swiping in four directions between differently coloured screens (a hidden treasure hunt); a swipe is only ever a shortcut. One calm look, one colour for "do this", one for "careful". Two or three ready-written replies about the real situation, with room to say something else; nothing big is sent or changed without showing it first, with undo; unsure means ask; replies do not move as you reach for them. It wants a picture with its own day in it before saying it loves it.

**Refined: one main screen that redraws itself** for what is being talked about (my day, the bills, a plan as steps), with the ordinary screens still there for browsing. Conditions: the talk or type box and the way back to "my day" never move; one line says why it changed; it does not repaint while being read or tapped; Back restores the last view and typed words; a few familiar shapes (day, list, choice, step by step); one look; "not that" switches; anything kept or changed is also on its proper screen. To be judged on four moments: the morning, a thing suddenly remembered, "what did I say about…?", and being swamped.

## Research note (from a subagent's web search, not verified)

For the redrawing screen: Google's A2UI lets an assistant answer with a form, list or chart built only from components the app approves; its Compose support is reported as alpha. So draw the few shapes (day, list, choice, steps) with the app's own code first, in a way that could switch later, and keep confirm and undo. Android AppFunctions could later let Gemini add a note or read today. Apps targeting Android 17 cannot lock large screens to one shape, which matters unfolded. Check each claim before relying on it: [A2UI 1.0](https://developers.googleblog.com/en/a2ui-10-build-delightful-fast-reliable-agentic-experiences/), [Android Compose status](https://developer.android.com/blog/posts/build-it-your-way-a-next-era-of-android-development), [Android 17](https://developer.android.com/blog/posts/android-17-is-here).
