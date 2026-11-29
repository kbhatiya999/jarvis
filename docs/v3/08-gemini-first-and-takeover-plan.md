# Gemini first, and Jarvis in charge of the phone: the restructuring plan

Status: **Draft, written 2026-11-29; the journal (a first part of M4) was built later that day: see section 8 and [handover 09](../handover/09-journal-today-screens.md).** Asked for by kb in two messages: (1) make Gemini Jarvis first, because the free API limits put the token bill on kb; keep a pinned way in the chat to copy and open Gemini
for whatever is pending, or upfront. (2) Let Jarvis take over the phone: no limit on how often it acts by default; any limit is temporary and comes from talking with it; it tracks mood and frustration and turns that into
temporary suggestions; a journal of moods and thoughts, kept in long-term memory and sorted by Gemini.
This file is the design. Where it says "today" it describes the code as of this date. Where it says **unverified** nobody has tried it.

## 0. What kb decided after reading this (2026-11-29), and what is built

> **2026-11-29, later:** offload-first now starts with the **edit lane** ([09](09-skill-parts-and-lanes.md)): small changes (postpone, mark, remind, cancel, quiet) are made on the phone in one cheap request; only deep work goes to the Gemini tray. "You handle it yourself" was removed, and "Everything on this phone" is locked behind a code.

**Offload-first routing.** Gemini (the Jarvis skill, on the web or in the app) is where work goes first. Jarvis keeps trying to offload: every request that needs memory waits in one tray and is offered as a card in the chat; the pinned bar and the Gemini button beside Send are always there; what still waits is put in front of kb again each time the app opens; and the next discussion happens with Gemini Jarvis, not on the thin app. The phone works a little less, always. **The one exception is kb's: "you handle it yourself"** (said in any language, or the "You handle it" button on a card, or the three dots) runs that request here and keeps everything here for an hour, and it ends by itself or with one tap.
**The phone stays on top.** Offloading does not make it absent: it chats (small talk never leaves it), reminds, asks questions, speaks up on its own and keeps the journal, and after every hand-off it reads memory and says what changed. A wake (Jarvis looking around on its own) is never offloaded: nobody is there to paste.

**Built (M1 and M2, first increment)**: the tray (`TrayItem`, one store for what waits), the bundle prompt, offload-first routing with the one-word classifier (a few tokens: NONE stays on the phone, SELF means you handle it, WORK is offloaded; no model or a failure means offload), the pinned Gemini bar in the chat band (count, "Copy and open Gemini", "Open Gemini" when nothing waits, a list with Drop), the Gemini button beside Send (the primary button while offload-first is on), the card ("Offload this to Gemini", "You handle it"), "You handle it yourself for an hour" and "Gemini first again" in the chat's three dots, the setting "Offload to Gemini first" (Essentials and the Gemini app page), the reminder when the app opens, the organise request through the tray.
**Not built yet**: the proactive nudge (a notification when something has waited too long), zero-model answers rendered from the working set, the skill's tray protocol and `handoff_done` markers (until then `checkHandOffs` reads memory as before), scheduled Gemini actions, and everything in Part B (leashes, mood, journal, capabilities).

## 1. The plan in one page

| | Today | After |
|---|---|---|
| Who does the thinking | the phone's models first (Gemini, Groq, OpenRouter, NVIDIA keys), Gemini when the toggle is off or the work is deep | **Gemini (skill + connector, on the web) first.** The phone senses, acts, captures, speaks and answers what it already knows. A local model is a fallback, never the default |
| Pending work for Gemini | three unrelated stores: `pendingHandOffs`, `deferred`, a "Sort in Gemini" button on Today | **one Gemini tray**: pinned in the chat, one tap copies everything pending as one bundle and opens Gemini; also an "Ask Gemini" button upfront in the composer |
| Limits on Jarvis | a pile of defaults (8 talks a day, 20 minutes apart, quiet hours, 30 minute cooldown, call budgets) | **none by default.** Behaviour limits become **leashes**: temporary, expiring, made in conversation or accepted from a proposal. A few technical **rails** stay, named as such |
| Mood and frustration | only "your last N talks got no answer" | readings kept as journal data; they produce **temporary leash proposals**, never permanent rules |
| Journal | none | entries of mood and thoughts, private, in long-term memory, sorted by Gemini through the tray |

Order of work: **M1** the tray and its pinned bar, **M2** Gemini-first routing, **M3** leashes and the removal of default caps, **M4** the journal, **M5** mood signals and proposals, **M6** Gemini sorts the journal and runs on a
schedule, **M7** the capability ladder for taking over the phone. Each ships alone. M1 and M2 solve the token pressure; M3 is the change of character; M4 to M6 are new memory; M7 is the longest road.

## 2. Principles

1. **The token bill moves to Gemini's own side.** kb's free API tiers are the scarce thing. Anything long, wide or slow (organising, planning, reviews, searching history, journal analysis) goes to Gemini by default. The phone spends no model tokens on what a rule or a read can do.
2. **Pending is never lost and never hidden.** What waits for Gemini is always visible, always one tap from being copied, and leaves only when the graph shows Gemini did it (or kb drops it).
3. **Unlimited by default; limited by conversation.** A cap exists only because kb or Jarvis said so, says why, and runs out. Nothing limits Jarvis silently.
4. **Rails are not caps.** A loop guard, a confirmation before a destructive write, the vault never leaving the phone, a provider's own rate limit: these protect kb and stay, but they are listed, named and visible in the log. They never decide how often Jarvis helps.
5. **Mood is kb's data, used for kb.** Private by default, readable and deletable in the app, never sent to a third-party model unless kb allowed that provider to see private notes, and only ever used to propose something temporary.
6. **One implementation per idea.** One tray (not three stores), one leash engine (not a setting per limit), one journal pipeline (the capture, then sort, pipeline that already exists).

## 3. What exists today (the starting point)

- **Routing**: `Router.route` picks local or hand-off; with "Run everything on this phone" off, light requests run here and heavy ones go to the Gemini app; on, every provider may answer. A refused or exhausted model falls through the ranked list; keys of a provider now rotate (up to five).
- **Hand-offs**: `Memory.openGemini` copies a prompt and opens Gemini (the browser, as the chosen Google user, by default). A hand-off card in the chat carries the button; a spoken request copies and offers a notification. `pendingHandOffs` remembers what was sent so `checkHandOffs` can read the graph afterwards. `deferred` holds requests that could not run (24 hours). `sortInGemini()` sends a fixed sort request. Three paths, three stores.
- **Capture and sort**: every request is first written as `Event {type: 'said'}` (raw words, never edited); filing happens from it; `sorted_at` marks what is filed. The night sort and the "Unsorted" count already exist. The journal rides on this.
- **Limits** (all in code today):

| Limit | Where | Default |
|---|---|---|
| talks a day | `Talkativeness.dailyCap`, `WakePlanner` | 8 (4 to 20) |
| minimum gap between talks, doubling after ignored talks | `minGapMs`, `gap()` | 20 min, up to 8x |
| cooldown between prompts | `ActiveMode.cooldownSeconds` | 30 min |
| quiet hours | `ActiveMode.quietHours/ranges` | on (a sleep range) |
| speak on calls / locked / without headphones, private things aloud | `ActiveMode` | on / on / on / headphones only |
| battery floor for the always-listening word | `wakeMinBattery` | 20% |
| tool calls in one run | `QUICK_CALLS / DEEP_CALLS / WAKE_CALLS` | 8 / 12 / 6 |
| model tries, timeouts, quota pause | `MAX_TRIES`, `*_TIMEOUT_MS`, `QUOTA_PAUSE_MS` | 8, 45 s / 90 s, 30 min |
| OpenRouter free allowance, reserve for background work | `FREE_DAILY_REQUESTS` | 50 a day, half kept |
| Do Not Disturb, silent mode, a ringing phone | `ActiveModeService.cantSpeak` | always hold it back (not a setting) |

## 4. Part A: Gemini first

### A1. Who does what

| The phone (always on, free of tokens where it can be) | Gemini Jarvis (skill + connector) |
|---|---|
| sense: notifications, calendar, location, battery, screen, calls, app in front | filing and organising what was said |
| capture: write the raw `Event` the moment kb speaks or types | planning, reviews, the morning plan, the evening look-back |
| answer what the **working set** already holds ("what is next", "what is due") with **no model call**, by rendering it | anything that reads wide or long: history, search, "how did the week go" |
| speak and listen (voice session), chimes, notifications | journal sorting and mood analysis |
| act on the phone (section 6) | deciding what Jarvis should raise next, written as plans the phone carries out |
| quick local answer when kb taps "Run here instead", or Gemini is unreachable | everything that needs judgement over the whole graph |

### A2. The route table (the new default)

| Request | Route |
|---|---|
| greeting, thanks, the time | voice or chat only, no memory, no tool calls |
| "what is on today / next / due" | rendered from the working set on the phone: zero model calls |
| something kb tells Jarvis | the raw `Event` is written by the app (no model), and a tray item is made |
| filing, organising, planning, reviewing, searching history, journal | **tray** (Gemini) |
| anything else | tray, and the card always offers "Run here instead" |

"Run everything on this phone" stays as kb's own switch (Essentials), off by default. With it on the old behaviour returns. The local ranking, keys and rotation keep working underneath it.

### A3. The Gemini tray

**One store.** `TrayItem { id, kind, text, createdAt, state, bundleId?, eventIds[], expiresAt? }` with `kind` one of `REQUEST` (kb asked), `ORGANISE` (unsorted raw words), `JOURNAL` (entries to sort), `REVIEW` (a look-back kb or Jarvis wanted), `FOLLOW_UP`. `state`: `WAITING` -> `COPIED` (bundle copied, Gemini opened) -> `SEEN` (the graph shows Gemini started: its first write after the copy) -> `DONE` (the marker events below), or `DROPPED` by kb. Nothing leaves by age alone; an item that stays `COPIED` for 20 minutes goes back to `WAITING` with "did the paste happen?" (this is what `checkHandOffs` does today).
It replaces `pendingHandOffs`, `deferred` and the fixed `sortInGemini` request, and they become tray items.

**One bundle.** "Copy" builds a single prompt from every `WAITING` item: the situation line the skill already understands (now, source, why, what was saved), then a numbered list of items, each with its id. Limits: the bundle is capped to what the clipboard and the Gemini box take (aim for 12,000 characters; the oldest first; the rest stay `WAITING` and the bar says "2 more"). The skill is told to work through the list in order, write what it did, and write one marker per item: `Event {type: 'handoff_done', key: '<tray id>'}`. The phone reads those markers and marks the items `DONE`. **Unverified** whether Gemini honours a long numbered bundle in one go; the fallback is smaller bundles (a setting, default 5 items).

**Pinned in the chat.** The chat's top band keeps one more slim row, always there: `Gemini · 3 waiting` with one Primary button **Copy and open Gemini**. Tapping the row opens the tray (each item with its state; copy one, drop one, copy all). With nothing waiting the row still shows, as **Ask Gemini** (opens a new Gemini chat as the chosen Google user, copies nothing). The row is part of the chat band, so it is visible on both the Jarvis and People tabs and never scrolls away. The Today screen shows the same tray, and Essentials gets "Open Gemini on the web / in the app".

**Upfront.** The composer gets a second button, **Gemini**, beside Send and Talk: it writes the raw `Event`, makes a `REQUEST` item, copies the bundle and opens Gemini in one tap. Send keeps the cheap path (capture, a rendered answer if the working set has it, else a tray item and the line "Queued for Gemini"). A switch in Essentials, "Send goes to Gemini first" (default on), makes Send behave like the Gemini button for anything that is not answerable from the working set.

**Where Gemini opens.** The web, as the chosen Google user's email (done), or the app (a switch).

### A4. Gemini does more on its own

Google's skills help says a schedule can name the skill it runs; if a **scheduled Gemini action may run the Jarvis skill with the connector** (**unverified**: the help page does not mention connectors), then the night sort, the morning plan and the weekly journal review need no copy and paste at all: Gemini runs them, the phone reads the graph. Plan: try it with the sort first (a one-off experiment, no code). If it works, the tray's `ORGANISE` and `JOURNAL` items are created as "scheduled" and only show in the bar if they did not complete. If not, the tray carries them as above.

### A5. What changes in the skill (`SkillText`, bumps the skill version)

New commands, written in the existing style (no command words for kb; the model recognises the intent): *organise* (what `SORT_REQUEST` is today, but over the tray), *journal* (section 8), *plan* (morning and evening, writing `next_nudge_at` and `Move`s), *tray protocol* (the marker events). The skill also learns **leashes** (section 5): it reads the active ones from the graph and obeys them when it plans or writes a nudge. The Gemini skill text and the phone's `build()` stay generated from the same parts; the Gemini copy stays whole.

## 5. Part B1: unlimited, with leashes

### B1.1. Three kinds of limit

| Kind | What it is | Examples | Rule |
|---|---|---|---|
| **Rail** | protects kb or the system, not about how often Jarvis helps | loop guard (an action repeated N times in a minute stops itself), confirm before a destructive or bulk write, the vault and private notes never leave for a third party, provider rate limits, Android's own Do Not Disturb, silent mode and ringing phone, a battery floor kb can lower | stays, is listed on one screen ("What always holds"), shows in the log when it fires, is never a counter on helpfulness |
| **Leash** | a behaviour limit | max N talks today, quiet until 17:00, no talks about work this week, nothing out loud with others around, no speaking on calls today | temporary, has a reason and an end, made in conversation, or proposed by Jarvis and accepted |
| **Taste** | a preference about style, not a limit | how it is interrupted, how long it waits for an answer, chimes | stays in Settings, not a leash |

### B1.2. The new defaults (each current limit)

Talks a day, the gap, the cooldown and the doubling after ignored talks: **no default**; they exist only as leashes. A tiny anti-loop rail remains (never two spoken talks within 60 seconds of each other, by accident). Quiet hours: **off by default**; sleep is protected by Android's own Do Not Disturb and silence, which Jarvis already obeys. On the first day Jarvis **asks in the chat** whether kb wants it quiet at night, and if yes makes a leash that repeats nightly until kb ends it. Tool calls per run: raised (24 / 40 / 16) and, at the end of the budget, Jarvis says so in the chat and asks "carry on?" instead of silently stopping; this is a rail. Speak on calls, locked, without headphones: on (as now). Private things aloud: headphones only (a rail for privacy; kb may lift it with a leash for a day).

### B1.3. The leash object

`Leash { id, kind, scope, value, startsAt, until, source, reason, createdBy }`.
`kind`: `QUIET` (no speaking), `CAP` (at most N of a thing in a window), `TOPIC` (not about X), `PLACE_OR_AUDIENCE` (nothing out loud near others), `SPEAK_MODE` (notification only, no voice), `PAUSE_ALL`. `source`: `USER_SAID` (chat or voice), `ACCEPTED_PROPOSAL`, `QUICK_ACTION` (the Quiet menu). `until` is **required**; the longest a leash lives without being asked again is 14 days, and at the end Jarvis asks "keep this?" once.
**Stored in the graph** as `Leash` nodes (normal visibility) so Gemini reads them too, with the phone keeping a mirror for enforcement when offline. Created by a tool the model calls (`set_leash`, beside `quiet_until`, which becomes the first `QUIET` leash), by the Quiet menu, by tapping Accept on a proposal.
**Enforced in the places that already decide**: `WakePlanner.mustStayQuiet`, `ActiveModeService.cantSpeak`, the proactive speak path, and the skill's planning. One engine: `Leashes.active(now)` and `Leashes.blocks(action, now)`.
**Visible**: a chip in the chat band when any leash is active ("Quiet until 17:00 ›"), a "Leashes" list (what, why, until when, who asked, End now / Extend) reachable from Essentials and the chip, and each shows up once as a line in the chat when it begins and ends.
Precedence: a leash kb just spoke beats an older one; `PAUSE_ALL` beats everything; rails beat leashes only in the safe direction (a leash can never lift a rail).

## 6. Part B2: taking over the phone

Unlimited counts do not mean unlimited kinds of action: the first time Jarvis wants to do a new *kind* of thing, kb says how much trust it gets, once. Each class has an **autonomy dial**: *Ask first*, *Do it and tell me*, *Do it silently* (the last never for anything costly or hard to undo).

| Class | Examples | Today | First step |
|---|---|---|---|
| **Observe** | notifications, calendar, location, battery, screen state, which app is in front, calls | partly (App watcher, calls, battery) | one "Jarvis sees" page listing each with a switch; feeds the working set |
| **Act, safe and reversible** | set alarms, timers and reminders, open an app or a link, Do Not Disturb, volume, flashlight, media keys, speak, notify | speak and notify | tools with an **action log** (what, when, why, **Undo**) |
| **Act, confirmed** | send a message or an email, call someone, change a calendar event, post | `send_message` to other Jarvises | tools that always show the draft first until the dial is raised |
| **Never by itself** | spend money, delete data, change security settings, enter credentials | refused | stays refused (a rail) |

Android's limits are real and bound this: a service may not start a microphone from the background without a visible foreground service; Android 14 limits background activity starts; driving other apps needs the Accessibility service (App watcher already holds it) and is fragile. Plan: M7 starts with the safe class (alarms, timers, links, volume, Do Not Disturb), because they need only normal permissions, then the action log and Undo, then the confirmed class. **Unverified** which actions work from the background on the Pixel; each is tried on the phone before it is promised.

## 7. Part B3: mood and frustration

**Signals** (cheap first; nothing is read off the microphone beyond what kb says to Jarvis):
- *explicit*: words ("ugh", "stop", "you are annoying", "good", "thanks"), a thumbs up or down on a talk, the Quiet menu used, a leash ended early;
- *behavioural*: talks ignored in a row (exists), notifications dismissed unread, being cut off while speaking, the same request repeated, an answer corrected, long gaps after talks, time of day;
- *self-report*: the journal entry's own mood fields.
**A reading**: `MoodReading { at, valence (-2..2), energy (-2..2), frustration (0..3), why, source }`, written as `Event {type: 'observation', kind: 'mood'}` with the reading in its fields, **private** visibility. The phone computes a light reading from rules after each interaction (no tokens); Gemini produces the careful one when it sorts the journal (section 8). Frustration is a **running level** with a half-life of a few hours, not a label stuck on kb.
**What it is for**: it feeds only **proposals**. Jarvis offers a temporary leash, once, in the chat or by voice; kb answers yes, no or "for longer"; no answer means no leash. Examples:

| What Jarvis sees | The proposal (temporary) |
|---|---|
| frustration high after three ignored talks | "You seem done with me for now. Quiet for two hours?" -> `QUIET` 2 h |
| frustration after a failed or wrong action | "That was my mistake. I will ask before acting for the rest of today." -> every act class to *Ask first* until midnight |
| low energy, late evening, a long day of calendar | "Heavy day. Want only the one thing that matters tomorrow, no more tonight?" -> `CAP` 1 talk until morning |
| good mood after talks about X | no leash: Jarvis may do more of X (it writes a `Dynamic` only after three pieces of evidence, as the skill already requires) |
| kb says "leave me alone till five" | no proposal needed: a `QUIET` leash made at once |

Every proposal says what it saw in one plain line, and kb can turn mood tracking **off** (Settings, Journal) and **delete** the readings.

## 8. Part B4: the journal

> **Built 2026-11-29 (a first part, see [handover 09](../handover/09-journal-today-screens.md)).** An entry is `Event {type 'journal', title (their words), at, created_at, mood [words], source app|voice|chat|gemini, visibility private|vault, by 'phone'}`, written by the phone with no model (`shape.journal`, the phone's clock, the outbox when memory is unreachable). Captured by typing in the **Journal tab** (with a Talk button), by typing "journal ..." in the chat (the edit lane's `journal` tool) and by voice (`save_journal`). **Sorted only by the Gemini Jarvis skill** (version 6: Gemini-only parts; no phone lane carries them): it derives Lessons, Dynamics, Principles, Wants and Obstacles FROM an entry, writes a mood reading as a **new** `observation` Event, and marks it sorted. The Journal tab lists entries by day with "Filed as" and the reading; Today shows "Last entry" and "Unsorted: n" with a Sort in Gemini button; delete asks first. Vault entries are typed in the tab only and are never counted or sorted. **Not built:** valence, energy and frustration on the entry and the signals behind them (M5), `tags`, the evening prompted entry, a `JOURNAL` tray kind (the sort request is an ordinary tray item), the weekly review, a mood line over the weeks, search beyond a word filter, and a Journal button in the three dots (the bottom bar has the tab).

**An entry**: `Event {type: 'journal', title: <the words>, at, mood (a few chosen words), valence, energy, frustration, tags[], source: voice|chat|prompted, visibility: 'private'}`. kb can mark an entry **vault** (then it never leaves the phone or Gemini's own session).
**Capture paths**: a Journal button in the chat's three dots and on Today; "Jarvis, journal ..." by voice (no command word: the skill recognises the intent, the app also offers a quick "Add to journal"); the evening look-back (exists as a setting) opens one prompted entry; a mood chip row (a handful of words and one tap) under the entry. The raw event is written **by the app at once**, no model.
**Where it lives**: the graph, as `Event` nodes (the acting layer, never edited), so the journal is long-term memory the moment it is saved. A phone-side queue holds it if the database is unreachable (the same outbox that exists for writes).
**Sorting by Gemini**: a `JOURNAL` tray item per batch (default: the entries since the last sort, or a pile of 10). The skill reads the raw entries and writes, **from** them (the FROM edge, as every filed note has): a `Lesson` (an episode and what it taught), a `Dynamic` (a when-then, only with three pieces of evidence or kb's confirmation), a `Principle` (what kb says is good or off limits), a `Want` or `Obstacle` (what kb wants or what is in the way), and a **mood summary** per entry (the careful reading, which updates the entry's `valence/energy/frustration` as a *new* observation, since events are not edited). It marks the entries `sorted_at`. A **weekly review** (a scheduled Gemini action if A4 works, else a Sunday tray item) writes a `Resource` note: the week's mood curve, recurring themes, what helped, what to try.
**Seeing it**: a Journal page (a list by day with mood chips, a small mood line over the weeks, search by word or tag), and the Today screen shows "Last entry" and "Unsorted: n" with the tray button.

## 9. Data model changes

| Where | New |
|---|---|
| graph | `Leash` node; `Event.type` values `journal`, `handoff_done`, and `observation` with `kind: 'mood'`; `Event` properties `mood`, `valence`, `energy`, `frustration`, `tags`; `Resource` kind `weekly_review` |
| skill | commands *organise*, *journal*, *plan*, the tray protocol, leash awareness; skill version bump |
| phone (shared) | `GeminiTray` (replaces `pendingHandOffs`, `deferred`), `Leashes` engine, `Mood` rules, `Journal` capture; `Talkativeness`, `minGap`, `cooldown` and the other caps removed as defaults |
| phone (app) | the tray row in the chat band, the composer Gemini button, the Leashes and Journal pages, the "What always holds" page, the action log, Essentials entries (Send goes to Gemini first; Mood tracking) |
| migration | existing `pendingHandOffs` and `deferred` become tray items on first run; existing Talkativeness and cooldown settings become, once, a leash of the same size lasting 14 days, so nobody is surprised |

## 10. Milestones

| M | Delivers | Tests | Risk |
|---|---|---|---|
| **M1 tray** | `GeminiTray`, migrate the three stores, the pinned bar in the chat band, the bundle prompt, the Gemini composer button, state tracking by the markers | bundle building and the size cap, the state machine, migration, the marker read | Gemini may ignore a long bundle (smaller bundles) |
| **M2 Gemini first** | the route table, working-set answers with no model call, "Send goes to Gemini first" in Essentials, the skill's tray protocol | route table, zero-call answers, no local model asked for organising or planning | kb feels slower on small things (the working-set answers cover most) |
| **M3 leashes** | the engine, `set_leash`, the Quiet menu as a leash, the chip and list, default caps removed, rails page, the first-day question | engine, precedence, expiry, enforcement in the wake planner and `cantSpeak`, migration | too chatty with nothing to stop it: M5 supplies the judgement, and the anti-loop rail holds meanwhile |
| **M4 journal** | capture paths, the Journal page, privacy and vault, the phone outbox | capture, privacy, vault never leaves | low |
| **M5 mood** | signals, the running frustration level, proposals through the leash engine, the opt-out and delete | signal rules, half-life, a proposal is always temporary and needs a yes | feeling watched: plain wording, a visible switch, private by default |
| **M6 Gemini sorts** | `JOURNAL` tray items, the skill's journal sort and weekly review, the scheduled-action experiment | the sort's output shape on the lab database | scheduled actions may not take connectors |
| **M7 capabilities** | the safe class with an action log and Undo, the dial, then the confirmed class | each tool, the log, Undo, the refusal rails | Android limits (section 6) |

## 11. Questions for kb

1. **Send in the chat**: should it go to Gemini first by default (recommended), or stay local with the Gemini button beside it?
2. **Quiet at night**: off by default and asked about on day one (recommended), or a sleep leash from the start?
3. **Mood tracking**: on by default with a visible switch (recommended), or opt-in at the first journal entry?
4. **Autonomy**: is *Ask first* for every new kind of action right as the start, with the dial raised class by class?
5. **Anything Jarvis must never do on its own**, to go in the rails list now (spending, messaging certain people, deleting)?

## 12. What this plan does not do

It does not remove the local models (they are the fallback and kb's switch). It does not give Jarvis the vault or a way to spend money. It does not make mood a permanent label: every use of it is a temporary proposal that needs kb's yes. It does not promise the scheduled Gemini actions or the background phone actions until each has been tried.
