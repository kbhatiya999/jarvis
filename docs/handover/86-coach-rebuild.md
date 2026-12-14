# 86 Coach rebuild: Calendar, Lists, Areas and a voice coach that leads (approved 2026-12-14, stage 0 built; the voice baseline and an off-Mac backup copy are open)

Approved by the owner on 2026-12-14. It replaces the unbuilt parts of [85-voice-coach-redesign.md](85-voice-coach-redesign.md) (`85/3.1` to
`85/5.1`, built around a Now card that goes away), which are closed. Work stops at the end of stage 0 with a report before stage 1 starts.

## Full build (owner, 2026-12-14)

The owner asked for every remaining stage to be built without stopping for sign-off, then installed on the Pixel. This waives the stop
before stage 2 for the voice test: `86/0.6` has **not** been run and is still the owner's to do on the phone.

**The UX will be revised again; that is expected.** Ship working behaviour first and do not polish pixels.

## Design in brief

- **One graph** (Neo4j Aura Free) holds GTD, PARA and the app's own calendar. The phone calendar is not read. No routine engine. No goals yet.
- **Tabs:** Calendar (home), Lists, Areas. No Now screen. Unfolded: Calendar left, Lists right.
- **Jarvis strip** on every tab: at most 2 lines, collapsible; the mic inside it never disappears. Search and Stealth sit in the top bar.
- **Jarvis starts only for:** hard deadlines, appointments, the owner's reminders, plan changes (5 a day at most), a due weekly review, something broken.
  Deadlines, appointments, reminders and breakages notify at once with details. Asking first holds back the voice only.
- **Voice:** asks by vibration and on-screen text, speaks only after a clear yes; aloud only with the app open or headphones on; no voice in sleep,
  quiet hours or Do Not Disturb. Talks the owner starts need no ask.
- **Models:** the voice model speaks and makes simple decisions, other API models do other work, the Gemini app works on the graph itself.
  Private items are used by APIs for normal work; deep exploring or bulk sorting of them goes to the Gemini app. Private note text is fetched when needed.
- **MJ:** always on screen, dimmed behind text and the strip, forward on open, peek and key events (changed 2026-12-14). Screen requirements: `docs/ui-design/requirements.md`.

## Decisions at approval

1. **Checklists** are notes with tickable lines and a quick "uncheck all" for reuse. A thing to confirm today is a task due today.
2. **Repeats:** daily, weekdays, weekly and monthly, only for appointments and must-confirm day actions. Never a habit or streak engine.
3. **Old routines** stay unarchived until the stage 1 build is installed, so the installed app keeps working. The stage 0 Gemini skill already
   stops creating new ones.
4. Unprompted coaching pitches and band-end check-ins go. The daily heartbeat has its own property.

## Rules for every step

- Compile Android and the iOS shared targets; run the existing guard tests. No new unit tests unless asked. `ios/` is not touched.
- Each step updates this page and, where it applies, `docs/SCHEMA.md`, `docs/BEHAVIOR_SPEC.md`, `docs/ARCHITECTURE.md` and `docs/DECISIONS.md`.
- The phone is installed to only when the owner asks. Every write to the live graph is shown first and waits for a go.
- Rollback for the app stays `4258615`. A data change has no rollback but the backup, so 86/0.1 comes first.

# Stage 0: safety and data

## 86/0.1 Backup and restore test

> IN PROGRESS

Take a fresh backup, keep a copy off the Mac, load it into a throwaway local Neo4j and compare counts, properties, constraints and indexes. Nothing
else in the plan writes to the live graph until this passes. Installing a local Neo4j is a download and is asked for then.

Restore test passed on 2026-12-14 with the 2026-12-13 backup in a local `neo4j:5-community` container: 1,791 nodes, 1,802 relationships, 24
constraints, 17 range and 2 full-text indexes; labels, ends, property types and values match (dates differ only by trailing zeros). Still open: a
fresh backup right before the first write, and a copy off the Mac. A second fresh backup (`.scratch/backup-2026-12-14/`, same counts) was taken and restored before the first live
write.

## 86/0.2 Daily heartbeat

A daily background write so Aura Free does not pause. It uses its own property on the sync record and leaves `at` and `version` alone, because the
Gemini hand-off watches those to know a sync finished.

## 86/0.3 Schema 7

Added Schema 7 (`Contract.SCHEMA_VERSION = 7`, `F_SCHEMA_7 = "schema_v7"`, `REPEAT_VALUES`, `NOTE_KINDS`) with `repeat` (`daily`, `weekdays`, `weekly`, `monthly`) on `:Appointment` and must-confirm day `:Task`, `Note {kind: 'checklist'}` (supported across `Contract`, `Catalogue.QUERY`, and `LivingPhoneData.referenceEntries`), and `Area.quiet_ok`. `Contract.EVENT_TYPES` drops `nudge_*` telemetry while keeping existing feature flags (including `spoke`) for installed-app compatibility, and every entity write stamps `updated_at`. Raw speech remains on `:Capture` with `said` Events written only as `FROM` provenance of filed items or notes, and the journal is unchanged.

- Repeat (daily, weekdays, weekly, monthly) on appointments and must-confirm day actions, checklist note, `quiet_ok` on Area, `updated_at` stamped by every writer.
- Full-text indexes on capture transcripts and talk summaries.
- "said" events are written only as the source of a filed item or note; raw words stay on the capture.
- Nudge outcomes, "raised" and "spoke" are no longer written to the graph.
- Archive obstacles that block only finished or dropped items, after the owner sees the list; check the ones that block nothing.
- The journal is left as it is.

Done on the live graph on 2026-12-14, after the owner approved the list: 8 obstacles of finished, dropped or archived items were moved to
Archive. The ones that block nothing were already there.

## 86/0.4 Phone log, 14 days

`RAISED` entries now stay local on the phone for 14 days regardless of status and are never sent to Neo4j or settled from graph sync, while `SPOKE` queueing was removed (keeping legacy `SPOKE` entries readable from disk and keeping `LAPSED` outbound). `WorkingSet` no longer queries Neo4j for `talks` or `history` nudge events; instead, `PhoneLog` builds both sections from the phone's `RAISED` entries and `Ledger` rows with visibility filtering and deduplication per raise. `ContractCheck.STUCK_HARD` also no longer counts graph nudge events, while `ItemHistory` continues showing local `RAISED` entries.

## 86/0.5 Gemini skill, once

Updated `SkillText.SKILL_VERSION` to `"25"` across `SkillParts`, `SkillKit`, and `GeminiSkill`: removed `file a Routine` and `convert a passive Note to a Routine` so no new Routines are created while existing routines stay working, added checklist (`file a Checklist`, `tick a Checklist line`, `uncheck a Checklist`), `set schedule repeat`, and `set area quiet_ok` shapes, and updated `result` and `apply results` so completed repeating Tasks advance `due_at` and stay active. Removed `log a talk`, `talk outcome`, `WHY`, and all `nudge_*` Event writes across shapes, charter, and `CHECKIN`/`SLIPPING`, while keeping `apply raised talks` and `apply spoke` settling `PhoneChange` nodes and closing open nudge windows without writing Events. Enforced `updated_at` across all entity write shapes and filed-only `said` Event provenance in `FILING` and `THE INBOX OF TALKS`.

One new skill version covering 86/0.3 and 86/0.4: no new routines (old ones stay until 86/1.6), no nudge or spoken records, the new shapes, `updated_at` always set. The owner
pastes it once.

## 86/0.6 Real-speech baseline

> IN PROGRESS

About ten fixed English and Hinglish lines on the installed app, some mumbled or noisy. Pass mark: unclear speech never changes data. It shows what
voice does today and is run again after stage 2.

Say each line in a new talk, then check that only what is described changed. All names are made up, so nothing real is touched.

1. "Add a task, test apple, to my inbox." (one new inbox item)
2. "Test banana ko kal subah yaad dilana." (one reminder, tomorrow morning)
3. "What's on my plate today?" (answer only)
4. "Test apple ho gaya." (only test apple closes)
5. Mumble a sentence on purpose. (nothing changes; it asks)
6. Say "delete that" with nothing said before. (nothing changes; it asks which)
7. Play a video or TV nearby and say nothing. (nothing changes)
8. "Move it to Friday." with two test items open. (it asks which)
9. "Umm, test mango... actually leave it." (nothing changes)
10. "What did I say about test banana?" (answer only)

# Stage 1: three tabs and our own calendar

## 86/1.1 Shell

Calendar, Lists, Areas; Calendar opens first; the unfolded layout; search and Stealth in the top bar. The Now screen goes. Voice "open ..." names
the new screens.

Owner tweaks (2026-12-14): unfolded has a one-tap way to Areas; the Stealth icon is in the top bar of all three tabs.

Replaced the dock tabs with Calendar, Lists, and Areas while moving Chat to a top-bar page control and keeping Wake and Capture pinned at the bottom. Unfolded screens (`600 dp` and wider) pair Calendar on the left with Lists, Areas, or the active page on the right, and a new dedicated top-bar search page queries the phone copy with Stealth title masking intact. Voice and notification screen names (`now`, `today`, `plan`, `para`, `review`, `chat`) now map cleanly to Calendar, Areas, Review, and Coach.

An open screen, and both panes when unfolded, reads the phone copy again when it changes (`LocalDataStamp` in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingKit.kt`).

Built as the D + C shell: top bar (title, queue, Search, Stealth, Settings), "peek ›" for a stage persona (Peek holds Sources), the Jarvis strip and the three tabs.

## 86/1.2 Calendar

Today and future days: appointments, hard deadlines, missed ones with "do now, set a new date, or drop", things due that day, free gaps. Add, move
and cancel an appointment by hand. No time slots for flexible actions. The weekly review card shows here when due.

Owner tweak: tapping the date header, or scrolling the date strip, reaches future weeks and months.

Built the Calendar screen with a scrollable date strip starting today and a tappable date header sheet to jump to future weeks and months, widening phone appointment queries (`P90D`/`P120D` plus repeating appointments) and fetching `repeat` across `WorkingSet`, `Catalogue`, and `Horizon`. Pure shared calendar expansion handles `daily`, `weekdays`, `weekly`, and `monthly` repeats, computes plain free gaps between appointments, surfaces today's due weekly review card and missed hard deadlines (Do now, New date, Drop with confirmation), and displays leave times only when `prep_lead_min` is set with no habits, streaks, or flexible time suggestions. Added direct Tier A appointment create, move, and cancel statements in `TieredWall` with offline `WriteQueue` queuing, immediate local projection, and explicit whole-series notices for repeating appointments.

Also: the next appointment large at the top, Do now / New date / Drop on one missed item with the rest behind "N more overdue", and a "Gemini changed N things" card. The day is drawn as a path (`LivingPath.kt`): a diamond for an appointment (tap for Move or Cancel), a tick for an action; the large header shrinks on scroll. Default Jarvis shows an aurora sky and no drawn figure.

Moving a date (2026-12-14): every date picker takes the quick buttons, or words typed or spoken (`DateWords`, `LivingDateWords.kt`), and the button says the date before it is set. A tapped appointment has the same field in place. By voice, `move_appointment` moves appointments and `set_item_field due_at` task dates.

Layer labels (2026-12-14): every block and sheet names its GTD or PARA layer (`Layer` and `LayerTag` in `LivingKit.kt`, the only place the words live; rules in `docs/ui-design/requirements.md` section 1a). Lists shows the GTD chips first and Projects last; a project with no next action says "Stalled"; the strip says "NEXT ACTION" and the context.

## 86/1.3 Alarms and refresh

Native alarms for appointments, deadlines and reminders. A periodic background refresh and a refresh on app resume re-read all upcoming ones, so a
missed `updated_at` cannot lose one. Android may delay the periodic run past 15 minutes. The phone calendar reading and its permission are removed.

Built: `app/src/main/java/com/kbhatiya999/jarvis/CalendarAlarms.kt` replans exact alarms for appointments (at the leave time) and hard deadlines (their time, or 09:00 for a date only) of the next 14 days, on app open, on the background tick, after an appointment change made on the phone, and after a restart. The phone calendar reader, its setting and `READ_CALENDAR` are gone, so Jarvis no longer knows you are in a meeting. Not tried on a phone.

The phone copy is read on the main thread once; the 15 days are worked out off it.

## 86/1.4 Lists

Inbox, next actions by context, projects, waiting for, someday, checklists (with "uncheck all"). "Not this" on any action: smaller, swap, blocked, move (to a real date
or to someday). Failed syncs and questions show only when the owner has to act.

Owner tweaks: checklists only under the Checklists chip, never mixed into Next; the desk group uses the real `desk` context; the chips scroll
cleanly to Someday and Checklists.

Rebuilt `ExplorePane.kt` as the Lists tab with a horizontally scrollable chip row (`Inbox (N)`, `Next` by default, `Projects`, `Waiting`, `Someday`, `Checklists`), grouping `Next` by real `fit` values (`desk`, `home`, `calls`, `anywhere`) and wiring **Not this** to **Make it smaller** (capture path, no model call), **Swap** (phone-only day skip), **Blocked** (1-line blocker), and **Move** (real date or `Someday`). Added on-demand checklist body fetching (`Memory.livingFetchChecklistBodies`), pure line parsing/toggling (`ChecklistLines.kt`), and `TieredWall.DIRECT_CHECKLIST_BODY_STATEMENT` for immediate local updates and offline-queued `Uncheck all` / line ticks, showing sync/question alerts only when owner action is required and keeping **Journal**, **Weekly review**, **Reference notes**, and **Hand over** under **More**.

## 86/1.5 Areas

Colours computed on the phone: red for a missed hard deadline not yet renegotiated; amber for a project with no next action, or an area with
nothing added, changed or done for 14 days unless marked "quiet is fine"; green otherwise. Area projects, Resources, Archive.

Added `quiet_ok` to `Catalogue.QUERY` and `CatalogueEntry` (`Catalogue.kt`) and implemented pure `commonMain` red/amber/green dot + reason computation in `AreaHealth.evaluateStatuses` (`AreaHealth.kt`). Rebuilt `AreasPane.kt` with status-dot area cards opening `AreaPane` (`LivingRoute.Area`) for each area's projects and next actions, followed by **Resources** (with child note sheet) and **Archive**, with Stealth masking preserved throughout.

## 86/1.6 Routines out

The routine code and rows leave the app. Existing routines are archived, not deleted; the owner recreates what is still wanted as an appointment,
checklist or day tick.

Built so far: routine rows are gone from Lists and Calendar. The routine engine is still in the shared code (voice, wake and the day planner read it) and goes quiet once the routines are archived on install day; deleting that code is not done.

The routine engine is still in the shared code and the old routines are still unarchived in the graph (owner step).

## 86/1.7 Word search

"What did I say about X" matches by words across kept words, captures and talk summaries, and answers with the date or says nothing was found.

Built: `what_was_said` searches kept words, talk summaries and captures with the `event_text`, `talk_text` and `capture_text` indexes, and says when nothing was found. The last two indexes are made by schema upgrade 10, which the new build runs.

## 86/1.8 No popups that change items

The full-screen popup raised on three or more missed hard deadlines is gone: it told the owner to move the item but offered only Done and Not now. The missed card on Calendar (Do now, New date, Drop) is the one place for it.
The "missed window" popup is gone too: its highlighted button moved a date in one tap. The calm-recovery stage event keeps its sound.

## 86/1.9 Do now keeps the deadline

"Do now" on a missed hard deadline puts the item in today's focus (`horizon = today`) and leaves its due date alone. The card then says "In focus"; the focus does not expire at midnight. It stays missed, and its Area red, until it is done, dropped or given a new date.

## 86/1.10 A livelier background

The layer over the drawn world is half as dark, the night sky is brighter and drifts faster, cards carry their own dark fill, and it keeps moving in Battery Saver at about 30 frames a second. Stealth and "animations off" still freeze it.

## 86/1.11 Screen designs kept in the repo

`docs/ui-design/mockups/2026-12-14-d-plus-c/` holds the mockups, not app code, with made-up data: `project/` (the canvas layout and one `.dc.html` per screen) and the script that writes them (`generate.py`) and still pictures (`phone.png`, `unfolded.png`, `states.png`, `first-six.png`). The chosen direction is D (aurora sky) with C (day path), in Default and MJ, with the persona layer always on screen. Nothing is built from them yet. `docs/ui-design/mockups/2026-12-14-d-plus-c/review.md` checks them against the requirements and lists the conflicts, breaks and gaps. The `.dc.html` files run inside the Claude design canvas; opened directly in a browser they show unfilled `{{ }}` fields.

# Stage 2: the coach

## 86/2.1 One speak-up gate

The list in "Design in brief" is the only way Jarvis starts. Ask first, delivery rules and the daily limit of 5 for plan changes live in one place.
A plan change is: an appointment today added, moved or cancelled; a deadline or appointment passing undone; a hard deadline added or brought
forward; a waiting-for reply or its date arriving; the owner saying something slipped. Close changes are bundled.

Built: an unprompted talk or reminder is never spoken; it is a notification with Talk. Plan changes made elsewhere (`PlanChanges`) raise one bundled notice, at most 5 a day. Quiet hours hold it. Not built: a separate vibration-only prompt.

## 86/2.2 Old pushes out

Evening wrap, band-end check-ins, ask windows, attention pitches, "Talks you planned", progress rings and guessed get-ready nudges go. A prep
reminder stays only where the owner set a lead time. Quiet hours stay.

Built: the planner arms no regular look, attention pitch, morning, evening or band-end talk and no ask window; planned steps only for hard deadlines. Progress rings are not on any screen.

## 86/2.3 Jarvis strip

One next action with Start and "Not this"; replan warnings ("this no longer fits"); the morning line on the first open of the day; on the third
"Not this" of an item, "smaller, blocked or drop?". The mic is always there.

Owner tweaks: after "Not now" on an ask there is a quiet way to see what changed later; "Show" on the back-from-Gemini card stays masked in Stealth.

Owner note (2026-12-14): an appointment from the built-in Calendar that is going on now still mutes voice (it replaces the meeting signal removed by 86/1.3).

Built in `LivingStrip.kt`: one next action with Start and Not this, the mic and quick capture on two rows, a once-a-day line, a "minutes before you move" line, the third "Not this" question, and Undo for changes not yet sent.

## 86/2.4 Replanning

When a plan changes, pick again from the time left before the next fixed thing and say what no longer fits. Nothing is shifted into time slots.

Built from the clock alone (`DayClash`): overlapping appointments, something due during one, and the minutes left before the next one, shown on the strip. Actions have no durations, so no action is judged by length.

## 86/2.5 Voice coach behaviour

Decides and leads, asks permission for anything destructive or outward, no "Sir", no set commands. Matches English or Hinglish in talk and stores
clean linked English (Hinglish only when quoting), writing once it has enough context. Unclear speech is asked about, never acted on. Missing
context and duration are filled in along the way, with Undo.

Built as a short coaching rule in the voice system prompt (`Jarvis.systemPrompt`). Not yet judged in real speech.

## 86/2.6 Back from Gemini

On return the phone pulls what changed, applies it, and shows a silent "here's what changed" card. A change that counts under 86/2.1 speaks up.

Built: the existing refresh applies the changes; Calendar shows a silent card that opens the hand-over page.

# Stage 3: voice drives the app, review, finish

## 86/3.1 Point

While the owner is talking to Jarvis it may open a tab, scroll to an item and highlight it. The phone checks the item exists. No jump while the
owner is typing or scrolling ("Show me" instead). Stealth masks stay.

`show_screen` opens a screen or an item, and with `point` scrolls to the item on Calendar or Lists and tints it for 7 seconds.

## 86/3.2 Choose

Up to 3 choices, one recommended with a short reason, answered by tap or voice. Reversible changes show Undo; destructive or outward ones ask first.

Built: `offer_choices` shows up to three buttons, the recommended one green; a tap is sent back into the talk.

## 86/3.3 See the screen

The voice model is told the open tab, visible item ids and filter as data, not screenshots, so "move this one" works.

Built: the open screen and up to 10 item titles on it are named in the system prompt when a talk starts (no titles in Stealth). They are not refreshed during a talk.

## 86/3.4 Weekly review

The review proposes up to 3 conclusions with their evidence; the owner accepts or rejects each. A skipped review writes nothing.

Not changed: the existing review page shows suggestions with evidence.

## 86/3.5 MJ and sounds

The persona layer stays on screen, dimmed, and steps forward on open, peek and finishing something (`docs/ui-design/requirements.md`). Fix "Stage sounds" doing nothing for cues.

The persona layer stays on screen. "Stage sounds" now silences persona cues too. A short persona moment plays on the first look at a day with something missed and on the third "Not this"; the default sky warms as a leave time or hard deadline nears.

The voice session is its own module: `core-voice/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/LiveSession.kt`, behind `VoiceHost.kt`; `:shared` exports it to iOS. The tool handlers (`Tools.kt`) stay in `:shared`.
