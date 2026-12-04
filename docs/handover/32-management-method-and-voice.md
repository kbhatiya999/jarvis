# 32. One method for the management surfaces, and what voice may control: an audit and a design

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 1.1): the five doors of O2 are one, the Gemini tab.

> **Status (2026-12-03): design only.** Written from the Compose files, the voice and edit-lane tool definitions, the skill text ([gemini-skill.md](../v3/gemini-skill.md)) and pages [09](09-journal-today-screens.md), [16](16-inbox-wall-and-voice-router.md), [28](28-behaviour-audit.md), [30](30-speak-policy-and-graph-contract.md) and [31](31-routines-para-and-goal-horizons.md). No code, prompt, skill or test was changed, nothing was committed, the phone was not touched and nothing was written to the graph. The inventory and the matrix are current fact (by reading the code; nothing here was tried on a phone). Every numbered heading is a future draft (`32/x.yF`): the owner's word is needed before any is built, and a built one drops its `F` and gets a real number in a plan. Where this page and the code disagree, the code wins.

The owner's question (2026-12-03): the tabs grew one by one without a governing method; what is the method, which tab does what, what can and should be voice-controlled.

Verdict in five lines, with the evidence below:
- **The parts are good; the whole has no charter.** Each of Chat, Today, Structure, Journal and Plan ahead answers a real question, but nothing says so in code, and nothing stops a sixth surface from answering the same question again. Today alone has 15 labelled sections and about six more cards and lines.
- **The data model is already a method.** Capture (inbox), clarify (Gemini files, the only writer), organise (PARA), review (rituals), engage (Today) is exactly what the wall and page 31 built. What is missing is that the screens do not follow it: the *decide* step is scattered over five card types, the *review* step is a card that only hands a pack away, and housekeeping (briefs, sync, basics) sits among the actions.
- **Voice is strong at capturing and at the phone's own state, weak at the structure.** 15 of 72 actions are voice tools today, 20 more only through the mind's edit lane (unverified), 37 not at all. Nothing a voice talk says changes the graph during the talk (the wall); the app does not tell the difference between *instant* (phone state) and *deferred* (inbox).
- **Two screens have names that mislead:** "Memory" is a connection page and "Wake from a Home routine" is Google Home setup; neither is a life-management surface, yet both sound like one. "Calls" is the model-call log.
- **Wake stays in the bar** as the one action there, with a rule (below).

## Inventory

How to read it: **Source** is where the screen's data comes from (graph = read from Neo4j into the working set, the catalogue or the horizon read; local = a file or setting on the phone; inbox = the Captures and the change log the phone appends and Gemini applies). Overlaps are numbered O1 to O12 and listed after the table.

| Surface | Where | Its job (the question it answers) | Source | What the person can do there | Overlaps |
|---|---|---|---|---|---|
| **Chat** | bar; `app/ChatScreen.kt` | "say or type anything": the conversation, with four tabs (Jarvis, Chats, Activity, People) | local chat files ([22](22-chats-and-threads.md)); typed threads become one Capture (inbox) | send, Talk, the Gemini button, Gemini Live, send what waits, refresh basics, check what the phone did, delete a chat, answer the journal question, drop a waiting item, message a friend | the message bar is also on Today (O1); "send what is waiting" and "check what the phone did" are also on Today and Structure (O2) |
| **Today** | bar; `app/TodayScreen.kt` | "what now?" (31/2.4: the Today rung): in practice also a control panel | working set (graph, read on triggers), local ledger and settings, the change log | tick, skip, later, cancel a reminder; Stuck exits; Start a review; suggestion offers; hand the pile to Gemini; undo or withdraw a phone change; run a brief; refresh basics; look around now; quiet for a while; type or talk a change | five decide-cards (O3); briefs and sync are not "now" (O4); Plan ahead button (O5); stuck twice (O6) |
| **Structure** | bar; `app/ParaScreen.kt` | "what is the shape of my life?": the goal ladder, goals, projects, areas with their routines, coming up, needs a home, archive | catalogue (graph, every 6 hours) plus the working set; the change log hides what is waiting | the row menu (rename, move, pause, resume, convert, terminate, retire, merge, achieve, re-parent), undo a change Gemini applied, hand the pile to Gemini, open Plan ahead | "Coming up" is a second list of deadlines (O7); no way to create anything (O8) |
| **Wake** | bar; `app/WakeButton.kt` | not a place: the master switch of the voice (wake, sleep) | local (service state) | wake, sleep, stop the chat talk | the chat bar's Talk and the voice's own "stop" (O9) |
| **Journal** | bar; `app/JournalScreen.kt` | "how am I, what happened?": a private record, sorted only by Gemini | graph (journal Events, read 200); writes go to the inbox | write, mood chips, private or vault, Talk, sort in Gemini, filter, delete (refused behind the wall) | a journal row on Today (O4) |
| **Settings** | bar; `app/SettingsScreen.kt` | "how should Jarvis behave?" ([24](24-settings-redesign.md)) | local settings | everything configurable, including "When Jarvis speaks up" (morning brief, evening look-back, quiet hours, a 7-day routine adherence list) | planning and review switches are not here (O10) |
| **Plan ahead** | page, no bar; `app/PlanScreen.kt` | "what is ahead, and can I carry it?": load per day or week, flags, a draft with a diff | horizon read (graph) plus the catalogue; the lookahead is pure | scale (3 days, 2 weeks, 2 months), open a day, draft a move or a rhythm, send the draft, load caps, suggestion and review switches | suggestions repeat the Stuck card (O6); routines listed again (O11) |
| **Goals ladder** | a group inside Structure (6.1 rungs, 6.2 stored goals) | "what am I for?": Direction, Year, Season, Month, Week, Today | catalogue (goals), pure `Ladder` | open a rung (Today or Plan ahead), the goal row menu | its Today rung is Today itself (by design, 31/2.4) |
| **Routines** | no screen of their own: Today "Routines today", Structure under each area, Plan ahead "Routines", Settings "Routines" adherence | "does it come back, and did I do it?" | working set (`routines`, `ruleRoutines`), `RoutineSchedule` | tick, skip, later (Today); pause, convert, retire (Structure); try other days (Plan ahead, a draft only) | the same routine in four places with four different action sets (O11); no tap edits a routine's rhythm for real |
| **Memory** (page) | Settings, Memory & Gemini; `app/MemoryPageScreen.kt` | not management: the Neo4j connection, convert, export, "Organise with Gemini" | local settings, the live connection | sign in, check, convert, export, organise | the name suggests it shows memory (O12) |
| **Calls** (page) | Settings, Advanced; `app/CallsScreen.kt` | not management: the log of model calls | local call log | read a call, copy the prompt | none |
| **Wake from a Home routine** (page) | Settings; `app/RoutineScreen.kt` | not management: Google Home automation that wakes the phone ([27](27-routine-wake.md)) | local wake log | follow the set-up steps, read the last attempts | the word "routine" means something else here (O12) |
| **Needs you** card | top of Today (30/4.2) | "what was raised and nobody answered" | ledger plus working set | tick, Later, open in Structure | one of five decide-cards (O3) |
| **Stuck** card | Today (31/1.2) | "a deadline that keeps coming back" | ledger plus working set | Done, Move to a date, Only a reminder, Drop, Keep | the same rule as the S1 suggestion (O6) |
| **Review** card | Today (31/6.4) | "the weekly, monthly, yearly look" | pure `Reviews` over the copies | Start (hands the pack to Gemini), Not now | no guided steps on the phone (O3) |
| **Digest** ("n things kept for later") | Today, and a line of the morning brief (30/4.3) | "what the gate kept aside instead of interrupting" | speak ledger | read only | a sixth way of saying "decide this later" (O3) |
| **Evening wrap** | a spoken look-back at the evening time (30/5.1) | "how did the day go?" | the wake's situation text (`memory/Wake.kt:243`), plus a line about a waiting review | listen, answer | it exists only as speech or a notification: there is no card to act on (O13) |

### Overlaps and gaps found

- **O1. One message bar, two places** (Chat and Today): by design (09/3.1), the same bar, but the answer shows in different places.
- **O2. The hand-off to Gemini has five doors:** Chat menu "Send what is waiting", Today backlog card, Today "Check what the phone did", Today Unsorted and Journal "Sort in Gemini", Structure "Waiting for Gemini". Page [26](26-handoff-audit.md) audits the paths; this page only notes that the screens offer them wherever there is room.
- **O3. Five card types ask the same thing, "decide this":** Needs you (a tick and Later), Stuck (five exits), Review (Start, Not now), Suggestion (rule offers, then a preview), and the digest (read only). They differ in layout, in their exit words and in what "later" means (Needs you comes back after `Climb.LATER_MS`; Stuck's Keep hides 7 days; a suggestion twice "Not now" is muted 30 days; a review rolls to the next Sunday).
- **O4. Today carries housekeeping:** Briefs (three Run now buttons and three cooldown settings), Changes on this phone, Basics and "Refresh from Gemini", Unsorted, the Journal row, the version hint and "Everything it knows". None answers "what now".
- **O5. Plan ahead is a page behind a button** (`app/TodayScreen.kt:91`, `app/ParaScreen.kt:64`), with no bar, yet it is the weekly review's working instrument.
- **O6. The stuck deadline is shown twice with different exits:** the Stuck card on Today (`app/TodayScreen.kt:111`) and the S1 suggestion on Plan ahead (`memory/Memory.kt:2047` filters it from Today's cards but `suggestionsAll` still lists it on Plan ahead).
- **O7. Two lists of deadlines:** "Due today" on Today and "Coming up" on Structure (`app/ParaScreen.kt:166`); both are working-set deadlines split by the end of today. That split is deliberate (31/2.4), but nothing says where "this week" lives: it is only in Plan ahead.
- **O8. Nothing can be created by tap.** Structure rows can be changed, never added; a new goal, project, routine or area exists only as words that Gemini files. That is the wall working as designed, but the screens give no sign of it (no "Add" row that opens the message bar with a prompt).
- **O9. Wake and Talk:** Wake is a round action in the bar; the chat bar has Talk; the voice has its own "end the conversation" tool. Three controls for one switch, which is fine as long as each is labelled by state (it is: Wake or Sleep).
- **O10. Planning switches live only on Plan ahead** (`app/PlanScreen.kt:127`: load caps, one switch per suggestion rule, one per review kind). They are not in the Settings catalog, so `SettingsLayoutGuardTest` cannot see them and page [31](31-routines-para-and-goal-horizons.md)'s design (a "Reviews and planning" group in Settings) is not what was built.
- **O11. A routine in four places, four action sets:** Today (tick, skip, later), Structure (rename, move, pause, convert, retire), Plan ahead (try days, try without it: a draft only) and the Settings page "When Jarvis speaks up" (adherence text, `app/JarvisScreen.kt:79`). No place edits a rhythm for real; that is a request to Gemini through the draft.
- **O12. Misleading names:** "Memory" (a connection page), "Wake from a Home routine" (Google Home), "Calls" (model calls). The bar also highlights Today for every non-top-level screen (`app/MainActivity.kt:152`), so Plan ahead, Memory and the rest all read as "Today".
- **O13. The evening wrap is a voice, not a surface.** The morning has a brief and a card; the evening has only a look-back that Jarvis may speak or stay quiet about (`memory/Wake.kt:243`).
- **O14. Settings spread:** adherence (Settings), review switches (Plan ahead), brief cooldowns (Today), quiet (Today and Settings).

## The method

One loop, five steps, three clocks, and two axes of screens. Nothing here needs a new model request: the steps are the ones the code already has, put in order.

### The loop (GTD on top of PARA, with the wall as the capture rule)

| Step | What happens | Who does it | Surface that owns it | Existing machinery |
|---|---|---|---|---|
| **Capture** | anything goes in as words, with no sorting | the person (voice, typed, journal); the phone only **appends** Captures and change-log entries | Chat and Wake (talk), the message bar, Journal | `Inbox`, `PhoneChange`, the wall ([16](16-inbox-wall-and-voice-router.md) 3.1 to 3.4) |
| **Clarify** | decide what each thing is and what it needs: kind (Goal, Project, Task, Routine, reminder), a date or "open", an Area | **Gemini only** (the one writer); the person answers what it cannot guess | one **Decide** stack on Today (today: five card types) | skill rules R1 to R5, `needs-asking` ([31](31-routines-para-and-goal-horizons.md) design) |
| **Organise** | give it a home, change the shape, end what is over | the person asks, Gemini applies | **Structure** (PARA plus the goal ladder) | the reorg sheet, `ParaTree`, undo (31/5) |
| **Reflect** | look back and ahead, rebalance | the person with Gemini; the phone prepares the pack | **Plan ahead** and the reviews (evening wrap, weekly, monthly, yearly) | `Lookahead`, `Reviews`, `Benchmarks` (31/3, 6.3, 6.4) |
| **Engage** | do the next thing | the person | **Today** | rows, ticks, planned talks, routines today |

### The three clocks (how often, how long, what it feeds)

| Clock | Rhythm | The surface | The question | Review ritual (31/6.4) |
|---|---|---|---|---|
| **Daily** | morning brief at first unlock; the day; evening close | Today (and the evening close, see 2.2F) | what now, what slipped | evening wrap, one line "5 of 6" |
| **Weekly** | Sunday 18:00 slot | Plan ahead at 2 weeks plus the Decide stack | what is ahead, can I carry it, what are my 3 focus outcomes | weekly review, about 10 minutes |
| **Horizon** | monthly, yearly, Season | Structure (the goal ladder, Areas) plus Plan ahead at 2 months | what is the shape, what am I for, is it still true | monthly (first Sunday), yearly (last week of December), Season goal at its midpoint |

### Two axes and what each tab answers

Time axis (when) and shape axis (what). Every screen sits on one axis, so a new feature has an obvious home:

| Screen | Axis | The one question | Never answers |
|---|---|---|---|
| **Today** | time, now | "what now?" | housekeeping, the shape of life |
| **Plan ahead** (Today's second segment, 1.3F) | time, ahead | "what is ahead, and can I carry it?" | what a thing *is* |
| **Structure** | shape | "what is the shape of my life?" | what to do this minute |
| **Chat** | capture and record | "say anything; what did we say?" | status of items |
| **Journal** | reflection record | "how am I?" | tasks |
| **Settings** | behaviour | "how should Jarvis behave?" | life items |

### Which surface merges, splits or goes

- **Merge: the five decide-cards become one Decide stack** (1.2F): one card layout, one exit vocabulary (Done, Later, Move, Only a reminder, Drop, Keep), ranked by urgency, three visible and "n more", and one meaning of "later". The S1 duplicate on Plan ahead goes.
- **Split: Today into "Now" and "Jarvis's desk"** (1.1F). Now keeps what is tied to time. The desk (briefs, the change log, basics, unsorted, the journal row, "everything it knows") moves under Settings, Memory & Gemini, where the connection already is; Today keeps one line "3 things wait for Gemini" that opens it.
- **Merge: Plan ahead becomes the second segment of Today** (1.3F: "Now | Ahead"), because both are the time axis and the weekly review needs them together. Structure keeps a "what is ahead for this project" link into it. The bar stays at six slots; no guard test is touched.
- **Go: the Briefs panel on Today** (voice and the Settings page already run them; the three cooldowns are Settings rows already: `SettingRow("brief-cooldown-*")`), and **"Everything it knows"** moves to Advanced.
- **Rename:** "Memory" becomes "Connection", "Wake from a Home routine" becomes "Google Home wake", "Calls" stays but sits only under Advanced (1.4F). The bar highlights the parent of a sub-screen, not Today.
- **Journal stays a tab for now.** It is the only place a feeling is recorded, and the weekly review is better with it; a merge into Chat is a decision for after the owner has used the new loop for a month (not drafted).
- **Wake stays in the bar, as an action and not a destination.** It is the one control that must be reachable from every top-level screen, because voice is the primary capture; the rule is that **the bar has five destinations (Chat, Today, Structure, Journal, Settings) and one action (Wake), and no other action is ever added to it** (`BottomBarGuardTest` already pins that Wake is not a tab; 5.1F adds the rule to the charter). Putting it elsewhere would hide the voice behind a tap.

## Voice control

### Principles

1. **The phone appends; only Gemini writes the graph** ([16](16-inbox-wall-and-voice-router.md) 3.3 and 3.4, `docs/v3/gemini-skill.md:71` and `:77`). So a voice action is one of three kinds: **instant** (phone state: screens, timers, modes, quiet, the Gemini target), **deferred** (words appended to the inbox or the change log, applied later by Gemini) or **a proposal** (a sheet the person confirms).
2. **Irreversible, bulk or external changes are proposed by voice and confirmed by a tap.** The existing precedent: the bulk-change confirmation refuses for any source but typed text (`memory/Memory.kt:1120`: `if (source == Source.TEXT) confirmer else false`), and `reorganise` only opens the sheet (`memory/Memory.kt:2961`).
3. **Reversible, small, phone-local actions are done by voice at once** (a tick can be undone, a mute can be lifted), and the answer says only what the result says.
4. **Sensitive stays typed:** vault entries, keys, the memory connection, export, erase.
5. **Voice reads facts, not lists.** A spoken answer carries at most three items and says "it is on screen"; dense lists stay on screen.
6. **Say which kind it was:** every spoken confirmation says *instant*, *kept for Gemini* or *ready for you to confirm*. The voice already must not say "saved" (`core/Tools.kt:16`); 2.1F adds the pending count.

### How a voice action reaches the code (so the matrix can be read)

- **Direct:** a function the Live voice calls (`core/Tools.kt`, 15 declared: 6 when memory is on, 9 always).
- **Indirect (unverified):** `consult_mind` sends the words to `Memory.ask` (`memory/Memory.kt:3189`) with `Source.VOICE`; behind the wall `askNow` runs the edit lane for any source but a wake (`memory/Memory.kt:341`, `memory/Offload.kt`), and the lane has 14 tools (`memory/EditLane.kt:138`: postpone, mark, remind, working_on_it, cancel_talk, quiet_until, journal, show_screen, reorganise, brief, truth, plan, note, offload). So a spoken "mark that done" *can* become an edit-lane call. For a `note` the request is wrapped as "check it against memory and answer in short facts" (`core/memory/Whisper.kt`), which steers the lane to a reply, not a call, so whether the call happens is **not verified**; the words are always in the talk's Capture, and Gemini files them afterwards. The matrix marks these `I`.
- **None:** no voice route at all.

### The matrix

Columns: **Today** is `D` (direct voice tool), `I` (indirect through the mind, unverified) or `N` (none), with the file and line. **Should** is `V` (by voice, at once), `C` (by voice as a proposal, tap to confirm), `T` (tap only) or `R` (read aloud, at most three facts, then "on screen"). Line numbers are of the files as of 2026-12-03.

| # | Action (where it is by tap) | Today | Should | Why |
|---|---|---|---|---|
| M1 | Say something to keep (any talk) | D `core/Tools.kt:16` (consult_mind, kind note); the whole talk is a Capture (`memory/Inbox.kt`) | V | append-only: the wall's one door |
| M2 | Journal entry, private or normal (Journal) | D `core/Tools.kt:37` | V | asks visibility first; honest result |
| M3 | Journal entry as vault | N (typed only, `app/JournalScreen.kt`) | T | keep the most private words off the voice model |
| M4 | Delete a journal entry (Journal menu) | N; `app/JournalScreen.kt:125` has the dialog, behind the wall it is refused ("ask Gemini") | C | irreversible; voice names it, a tap confirms (the refusal needs its own fix) |
| M5 | Sort the journal or the inbox in Gemini (Today, Journal) | N (`memory/Memory.kt:2928`, `:2800`) | V | prepares a bundle, changes nothing; Gemini still opens by a tap |
| M6 | Hand a topic to Gemini | D `core/Tools.kt:29` | V | reversible; the notification tap is the human step |
| M7 | Create a goal, project, routine or area (no tap exists) | D as a capture only (`core/Tools.kt:16`); Gemini files and asks what is missing | V | deferred by design; the answer to "which date?" is the owner's |
| M8 | Tick done (Today row, Needs you) | I `memory/EditLane.kt:43` | V | reversible (Undo in Changes on this phone); the change log carries it |
| M9 | Skipped today (row menu) | I `memory/EditLane.kt:43` | V | same |
| M10 | Later: 1 hour, evening, tomorrow (row menu) | I `memory/EditLane.kt:34` | V | same |
| M11 | Later on a Needs-you card | N (`memory/Memory.kt:2249` only sets a climb delay) | V | tiny, reversible |
| M12 | Set a timed reminder | D `core/Tools.kt:52` (also I `memory/EditLane.kt:54`) | V | phone timer plus a change-log entry (21/3.7) |
| M13 | Move a timed reminder | D `core/Tools.kt:55` | V | reversible |
| M14 | Cancel a timed reminder | D `core/Tools.kt:58` | V | reversible (set again) |
| M15 | List timed reminders | D `core/Tools.kt:60` | R | a list: three, then "on screen" |
| M16 | Cancel a planned reminder (Today "Cancel reminder") | I `memory/EditLane.kt:73` | V | reversible |
| M17 | "Working on it" (no tap equivalent) | I `memory/EditLane.kt:65` | V | voice-only, cheap |
| M18 | Stuck: Done | I `memory/EditLane.kt:43` | V | reversible |
| M19 | Stuck: Move to a date | N (`MOVE_DATE` is not in `VOICE_OPS`, `memory/Memory.kt:2933`) | C | changes a deadline Gemini owns |
| M20 | Stuck: Only a reminder (convert) | N (not in `VOICE_OPS`) | C | changes the kind of an item |
| M21 | Stuck: Drop | N (`DROP` is not in `VOICE_OPS`) | C | ends an item; cascade |
| M22 | Stuck: Keep (hide 7 days) | N (`memory/Memory.kt:1968`) | V | a mute, reversible |
| M23 | Review: Start (hands the pack to Gemini) | N (`memory/Memory.kt:2135`) | V | a hand-off, nothing changes |
| M24 | Review: Not now | N (`memory/Memory.kt:2142`) | V | hides for a day |
| M25 | Suggestion: an offer, the preview, Send (`app/SuggestionCards.kt:31`) | N | C | each offer is a reorg; the preview shows the cascade |
| M26 | Suggestion: Not now | N (`memory/Memory.kt:2078`) | V | a mute, reversible |
| M27 | Hand the waiting pile to Gemini | N (`memory/Memory.kt:2267`) | V | a hand-off |
| M28 | Undo my last unsent change (Changes on this phone) | N (`memory/Memory.kt:743`) | V | local and reversible; "undo that" is the natural word |
| M29 | Withdraw a change already sent | N (`app/TodayScreen.kt:253`) | C | Gemini may have started on it |
| M30 | Check what the phone did | N (`memory/Memory.kt:674`) | V | a hand-off |
| M31 | Clean my phone copy | N (dialog at `app/TodayScreen.kt:267`) | T | drops unsent changes: bulk |
| M32 | Refresh basics from Gemini | N (`memory/Memory.kt:1315`) | V | a hand-off |
| M33 | Read again (refresh the read) | I `memory/EditLane.kt:91` (brief with force) | V | read-only |
| M34 | Look around now | N (`memory/Memory.kt:2767`) | V | phone-local |
| M35 | Quiet for a while | D `core/Tools.kt:33` | V | reversible |
| M36 | End the quiet | N (`app/UiKit.kt:709`) | V | reversible |
| M37 | Run a brief: today, check-in, full | I `memory/EditLane.kt:91` | R | spoken as three facts, the rest on screen |
| M38 | Ask what is on today or what needs me | I `memory/EditLane.kt:85` | R | same |
| M39 | Ask what is planned (talks, reminders) | I `memory/EditLane.kt:100` | R | a list |
| M40 | Brief cooldown settings | N | T | configuration, rare |
| M41 | Open Chat, Today, Structure, Journal or Settings | D `core/Tools.kt:43` | V | instant, no risk |
| M42 | Open Plan ahead | N: `core/Screens.kt:17` has no such screen and `"plan"` means Today (`core/Screens.kt:21`) | V | the screen of the weekly clock |
| M43 | Open one item in Structure (a project, an area) | N (`app/TodayScreen.kt` ParaLink is a tap) | V | "show me the garden project" |
| M44 | Rename | I `memory/EditLane.kt:127` (opens the sheet) | C | already a proposal |
| M45 | Move to another area | I `memory/EditLane.kt:127` | C | same |
| M46 | Pause until a date | I `memory/EditLane.kt:127` | C | same |
| M47 | Resume | I `memory/EditLane.kt:127` | C | same |
| M48 | Convert (Task, Routine, Project) | I `memory/EditLane.kt:127` | C | same |
| M49 | Terminate a project or task | I `memory/EditLane.kt:127` | C | cascade, always shown |
| M50 | Retire a routine | I `memory/EditLane.kt:127` | C | same |
| M51 | Merge an area into another | I `memory/EditLane.kt:127` | C | bulk, a second confirm |
| M52 | Undo a change Gemini applied | I `memory/EditLane.kt:127` | C | same |
| M53 | Mark a goal achieved | N (`ACHIEVE` is not in `VOICE_OPS`) | C | a milestone, rarely wrong |
| M54 | Re-parent a goal | N (`REPARENT` is not in `VOICE_OPS`) | C | needs a picker |
| M55 | Send to Gemini (the sheet's confirm button) | N, by design | T | this tap is the guard |
| M56 | Ask how the goals ladder stands | I `memory/EditLane.kt:85` | R | one line per rung, at most three |
| M57 | Plan ahead: change the scale | N | V | a view |
| M58 | Plan ahead: open a day | N | V | a view |
| M59 | Draft: move a deadline or a step +N days | N (`app/PlanScreen.kt:182`) | C | a what-if; the send is the tap |
| M60 | Draft: a routine's days | N (`app/PlanScreen.kt:119`) | C | same |
| M61 | Draft: a routine off | N (`app/PlanScreen.kt:120`) | C | same |
| M62 | Send the what-if to Gemini | N (`memory/Memory.kt:2028`) | T | the confirm |
| M63 | Ask how loaded the weeks are | N (`plan` lists planned talks, not the lookahead: `memory/EditLane.kt:100`) | R | the most useful spoken read, and missing |
| M64 | Load caps, suggestion and review switches | N (`app/PlanScreen.kt:127`) | T | configuration, rare |
| M65 | Change the listening mode (off, active, hyper) | D `core/Tools.kt:61` | V | reversible |
| M66 | Sleep (end the talk) | D `core/Tools.kt:70` | V | session-level |
| M67 | Gemini app or web | D `core/Tools.kt:65` | V | a setting, reversible |
| M68 | Message a friend's Jarvis | D `core/Tools.kt:49` | C for a new message, V for a reply | external and not recallable; the prompt tells it to send replies "without asking to confirm" (`core/Prompts.kt:128`), a decision to revisit |
| M69 | Read back what was kept | D `core/Tools.kt:24` | R | the voice's own receipt |
| M70 | Delete a chat, drop a waiting item | N | T | destructive, has a dialog |
| M71 | Morning and evening rhythm, quiet hours | N | T | configuration, rare |
| M72 | Contacts, models and keys, the memory connection, export, erase | N | T | secrets and bulk |

### Counts

72 actions listed: **15 direct voice** (`D`), **20 indirect through the mind and unverified** (`I`), **37 with no voice route** (`N`). Of the 37 with none, 17 should be by voice (`V` or `R`), 11 as a proposal (`C`), 9 tap only (`T`). Today voice can *propose* a structural change only through the typed edit lane's `reorganise` (9 of the 12 sheet operations: `memory/Memory.kt:2933`); the Live voice has no `reorganise` function of its own, so "terminate the garden project" works only if the mind turns it into a call (unverified).

### What voice cannot express well

- **Dense lists:** "what is due this week" with eight items, the 60-day weeks, 17 projects, the archive. Say the count and the top three, and show the screen (`R`).
- **Dates and numbers by ear:** "move it to the 14th", load caps, a cooldown of 90 minutes. A misheard digit is a silent wrong date. Dates go through the sheet's chips (as Stuck's date choices do: `ReorgRequest.dateChoices`), never through free speech alone.
- **Choosing among near names:** "the DKB call" with three matches. The phone resolves by catalogue title and asks "which one?" with the options on screen.
- **A cascade:** "terminate Project A" ends 4 tasks, 3 planned talks and a nudge; the person must *see* that (the sheet), not hear it.
- **Privacy:** vault, keys, the connection; a speaker in a room is not a safe place for them.
- **Undo by ear:** "undo" needs to say what is undone; the answer reads back the one item.

## Ranked gaps

1. **No charter, so tabs grow by accident** (all of O1 to O14). A guard test for the shape of the surfaces is the only way the next feature gets a home before it gets a screen. (5.1F)
2. **Five decide-cards and a duplicate stuck rule** (O3, O6): the person meets "decide this" in five dialects. (1.2F)
3. **Today mixes "now" with housekeeping** (O4): 15 labelled sections and more; the actions are buried. (1.1F)
4. **The voice cannot open Plan ahead or answer "how loaded is next week"** (M42, M63), and voice proposals cover 9 of the 12 sheet operations only through a model hop. (3.1F, 3.2F, 3.3F)
5. **A message to a friend is sent without a read-back** (M68). A small fix for the one external, unrecallable action. (3.4F)
6. **The evening is a voice, not a card** (O13), so the day has no close and the weekly review starts without its inputs. (2.2F)
7. **Review is a hand-off, not a method** (31/6.4: "Start" only copies a pack away). (2.3F)
8. **Plan ahead is hidden behind a button and its switches are outside Settings** (O5, O10). (1.3F, 1.4F)
9. **Misleading names and the bar's highlight** (O12). (1.4F)
10. **Instant and deferred are not distinguished in the screens or the spoken receipt**, which hides the wall from the person. (2.1F)

## The plan (all future drafts)

Order and size: 5.1F first (small, no UI), then 1.2F and 1.1F (UI only, no model, no skill), then 3.1F to 3.4F (voice, one more declaration each: mind the token budget of [19](19-token-budget.md), `core/Tools.kt` is read at session start), then 2.x. None needs a skill change, a new model request or a graph write; every one uses the phone's own copies. No iOS work is implied: all logic goes in `commonMain`, the screens are Android only ([AGENTS.md](../../AGENTS.md)).

## Step 1: put each thing where its question lives

### 1.1F Today becomes "Now"; the housekeeping moves to one desk
> FUTURE DRAFT

Today keeps: Next look around, the Decide stack (1.2F), Appointments, Routines today, Due today, Planned talks, In the way, For a goal, and one line "3 things wait for Gemini" (the backlog card, shortened). It loses Briefs, Changes on this phone, Basics and Refresh from Gemini, Unsorted, the Journal row, the version hint and "Everything it knows". They move to one page, "Jarvis's desk", under Settings, Memory & Gemini, next to the connection. The row on Today opens it. The actions are unchanged (same `Memory` calls); only their home moves. `TodayGuardTest` (new, small) pins the list of Today's section labels, so it cannot grow back. Phone only, no model.

### 1.2F One Decide stack
> FUTURE DRAFT

Needs you, Stuck, Review, Suggestion and the digest become one card type, `DecideCard(item, why, exits)`, in one list ranked by urgency (the speak gate's own order), three visible and "n more". One exit vocabulary: **Done, Later, Move, Only a reminder, Drop, Keep**, and a card shows only those that fit its item. One meaning of Later (the owner's choice of 3 times, as `LaterChoices`) and one of Keep (hide 7 days). Drop and Only a reminder open the reorg sheet's preview, as Stuck does today; Done and Later write to the change log as today. The S1 suggestion on Plan ahead is removed (the Stuck rule shows once). A review is a card in the same stack with its own exit (Start). Pure `Decide.build(...)` over what exists; no model, no skill.

### 1.3F Plan ahead is Today's second segment
> FUTURE DRAFT

Today gets a two-segment header, **Now | Ahead**. Ahead is the content of `PlanScreen` (3 days, 2 weeks, 2 months, the draft and its diff); the route `plan` stays so `show_screen` and the buttons on Structure keep working. The planning switches (load caps, one per suggestion rule, one per review kind) move to Settings, "When Jarvis speaks up", as `SettingCatalog` rows, which brings them under `SettingsLayoutGuardTest` (O10). Structure keeps "Plan ahead" as a link.

### 1.4F Names and the bar's highlight
> FUTURE DRAFT

"Memory" becomes "Connection"; "Wake from a Home routine" becomes "Google Home wake"; the Memory & Gemini page keeps its name. The bar's `selected` (`app/MainActivity.kt:152`) is derived from a parent table (`plan` and `mind` to Today, `calls` and `memory` to Settings) and not from `else -> "today"`. The names appear in `Screens` labels so voice and screen agree.

## Step 2: the loop gets its reflect step

### 2.1F A receipt that says instant or deferred
> FUTURE DRAFT

After a voice or typed capture the screen and the spoken read-back (`read_back`, `core/Tools.kt:24`) say which kind it was: "instant: quiet until 6", "kept for Gemini: 2 changes waiting, the last filing was at 18:10", "ready for you: tap Send on Structure". The pending count is the one the backlog card already has (`memory.backlog()`). Pure text over existing state; the voice contract grows by one sentence, which the budget table of [19](19-token-budget.md) must absorb.

### 2.2F A daily close as a card
> FUTURE DRAFT

At the evening time (the existing `eveningHour`, `memory/Wake.kt:42`) Today shows a **Day close** card with no model: routines done of expected (`Adherence`), what slipped (a hard deadline passed, a planned step that lapsed), and for each slipped item the Decide exits (Later, Drop, Keep). The evening wrap's speech stays what it is (a look-back that Jarvis may stay quiet about) and points to the card. Tomorrow's three things are the morning brief's input (30/5.1). Through the speak gate with urgency 0, so never an interruption.

### 2.3F The weekly review as a guided sheet
> FUTURE DRAFT

"Start" on the weekly review card opens a sheet with five steps that map the loop to what exists, each a pure read with one action: **Capture** (the inbox: "4 captures wait for Gemini": Hand to Gemini), **Clarify** (the Decide stack: how many are open), **Organise** (Structure's "Needs a home or a look": how many), **Reflect** (Plan ahead at 2 weeks: the flagged days and any hard deadline without a step), **Engage** (choose at most three focus outcomes from the Season goals' Projects: written as a Capture, a `note`). The deep thinking stays in Gemini, which the last step hands the pack to as today (`Reviews.request`). The steps' counts are pure; the sheet is built from existing screens' functions.

## Step 3: voice that follows the method

### 3.1F Screens by voice: Plan ahead and an item
> FUTURE DRAFT

`Screens.ALL` gains `ahead` (Today's second segment, 1.3F, route `plan`); its words are "plan ahead", "next week", "the week ahead", "coming weeks", "what is ahead", and `"plan"` alone stays Today (it already means that). `show_screen` takes an optional `item` (a title, resolved on the catalogue like `reorganiseByVoice`): "show me the garden project" opens Structure at that row (the anchor `vm.openPara` already supports). Both the voice function (`core/Tools.kt:43`) and the edit-lane tool (`memory/EditLane.kt:120`) change; `ScreensTest` pins the words.

### 3.2F Spoken short reads from the pure engines
> FUTURE DRAFT

One voice function, `read_view(view)`, with `view` one of `ahead`, `ladder`, `decide`, `today`, answered from the existing pure engines with no model (`Lookahead`, `Ladder`, the Decide stack, the working set): at most three facts and "it is on screen" ("Thursday is the heaviest, 10 of 8; the Friday deadline has no step; two cards need you"). It is non-blocking like `consult_mind`, so the talk goes on. It closes M38, M56 and M63. Private items are left out for a spoken surface, as `goalFocus(privateAllowed = false)` already does.

### 3.3F Voice proposals for every sheet
> FUTURE DRAFT

`propose_change(op, about, to)` is a voice function (the edit lane's `reorganise` is not offered to the Live voice today, which has no CANDIDATES). The phone resolves `about` by catalogue title (ambiguous: it says which and shows them, as `refusal` does for a wrong kind), then does what `reorganiseByVoice` does: opens the sheet preselected and says "ready for you to confirm", never writes and never sends (`memory/Memory.kt:2961`). It extends `VOICE_OPS` with `DROP`, `ONLY_REMINDER`, `MOVE_DATE` (the Stuck exits; the date is chosen on the sheet's chips, never from free speech), `ACHIEVE` and `REPARENT`, and adds Plan ahead drafts (move a deadline or step, a routine's days, a routine off) opened as a draft with its diff. The send stays a tap (M55, M62). Closes M19 to M21, M25, M53, M54 and M59 to M61.

### 3.4F A read-back before a message to a friend
> FUTURE DRAFT

`send_message` (`core/Tools.kt:49`) takes `confirmed`: without it the result is "read it back and ask for a yes" and nothing is sent; the model passes `confirmed: true` only after the person said yes. A reply to a message that just arrived stays immediate (the rule of `core/Prompts.kt:128`), so the common case costs nothing. The send is external and cannot be recalled, which is why it is the one `D` action marked `C`. One argument, no new function.

### 3.5F "Undo that" and the reversible one-taps
> FUTURE DRAFT

One voice function, `quick(action)`, with an enum of reversible one-tap actions: `undo_last` (Today's Undo on the newest unsent change, `memory/Memory.kt:743`), `look_around`, `hand_to_gemini` (the backlog), `sort_in_gemini`, `check_phone_changes`, `refresh_basics`, `keep_card`, `not_now`, `end_quiet`. Each answers with what it did (instant or deferred, 2.1F). Closes M5, M11, M22 to M24, M26 to M28, M30, M32, M34 and M36 in one declaration rather than ten, which matters for the voice's token budget. Destructive ones (withdraw, clean the copy) are not in the enum.

## Step 4: creating things and clearing questions

### 4.1F "Add" rows that open the message bar with a prompt
> FUTURE DRAFT

Structure has no way to add anything (O8). Each group header (Goals, Projects, Areas, Routines) gets a quiet "Add" that opens the message bar on its screen with a starting phrase ("A new project: ") and a line "Gemini files it and asks what is missing". Nothing is written on the phone; it is the existing capture path, labelled. By voice the same words already work (M7).

### 4.2F A question Gemini asked is a card
> FUTURE DRAFT

A Capture or change with `needs-asking` shows as a Decide card (1.2F) with the question, answerable by tap (the options the skill gave) or by voice (the answer goes in as a new capture quoting the question's id). Today the state is a sentence in "Changes on this phone" (`app/TodayScreen.kt:247`). Closes the loop of the *clarify* step for the one thing only the person knows.

## Step 5: governing the surfaces

### 5.1F A surface charter, pinned by a test
> FUTURE DRAFT

One table in this page (the two axes above) becomes a file the build reads: `SurfaceCharter` lists every screen with its **axis** (time, shape, capture, record, behaviour), its **one question**, its **loop step**, its **data source** (graph, local or inbox) and its **voice route** (a `Screens` word, or "none: tap only, because ..."). `SurfaceCharterTest` fails the build when a route in `MainActivity` has no row, when two top-level screens give the same question, when an action is added to the bottom bar besides Wake (the rule of the bar above), or when a card type is added outside the Decide stack. It reads like `BottomBarGuardTest` and `SettingsLayoutGuardTest`. This is the governing method in code: the next feature needs a row (and so an answer to "which question?") before it gets a screen. The table is edited only with the owner's word.

### 5.2F A voice matrix that cannot rot
> FUTURE DRAFT

A test lists every voice function (`Tools.declarations`) and every edit-lane tool (`EditTools.all`) and fails when one is missing from the matrix's machine-readable twin (a list in the test, mirroring the table above by tool name). So a new voice tool must say, in the same commit, whether it is `V`, `C`, `T` or `R`, and why. The twin is not the table itself; the handover table is regenerated by hand from it.

## What could not be determined

- Whether a spoken request really becomes an edit-lane call through `consult_mind` (the `I` rows). It needs a recorded voice run with a real model; the code path exists, and the note's wrapper text may steer it to a reply instead.
- How the person uses the screens: no counts of taps per surface exist on the phone (page [24](24-settings-redesign.md) estimated frequency by hand). The method above rests on the code and the owner's stated pain, not on use.
- Whether Today's 15 labelled sections are all shown at once on a real day: most are conditional on data (`if (x.isNotEmpty())`), so the worst case is higher than a typical day.
- The size of the voice token cost of 3.2F to 3.5F: the budget tables of [19](19-token-budget.md) must be re-run (`SkillKitTest` covers the skill lanes; the voice declarations are not measured there).
