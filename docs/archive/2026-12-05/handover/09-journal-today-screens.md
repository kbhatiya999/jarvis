# 9. Journal, Today actions, show_screen and the Wake button

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.2, 2.3): Today's Waiting for Gemini card and Sort in Gemini buttons, the Journal's sort card button and the message bar's Gemini button are gone; the Gemini tab holds the hand-over and the queue buttons. Today's Unsorted and Journal rows only count.

This page is the handover for one numbered plan (journal tab, actions on Today, `show_screen`, the Wake button). Every change in the plan has a number **x.y** (x the step, y the change) and a heading below. A change is cited as `09/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.** The marker is removed only when the section describes what the code does. Someone working in parallel claims their own numbers, adds their headings here (or on their own page), and fills them in.

Plan: journal entries live in the Neo4j graph as `Event {type:'journal'}`, written by the phone with no model; captured by typing and by voice; **sorted only by the Gemini Jarvis skill**. The design reasons are in [docs/v3/08](../v3/08-gemini-first-and-takeover-plan.md) section 8 (the direction) and in the approved plan; this page says what the code does.

## Step 1: skill and data

### 1.1 The Gemini-only flag
`SkillPart` has a fourth field, `geminiOnly` (default false); `SkillParts.geminiPart(id, raw)` makes such a part. `SkillKit.Spec.include` is now `!it.geminiOnly && (ids == null || it.id in ids)`, so **no phone lane carries a Gemini-only part, even `ANSWER` and `DEEP`, which otherwise read every part**. `SkillText.gemini()` builds from `SkillParts.body()` with its default include, so the Gemini text carries them. Why: the journal is sorted by the Gemini skill alone (owner's decision), and keeping the parts out of the phone lanes keeps the four phone prompts byte-identical (the hashes in `PromptGoldenTest` did not move). `SkillKitTest.noPhoneLaneCarriesAGeminiOnlyPart` pins both the exact set of Gemini-only parts and their absence from every lane.

### 1.2 The Gemini-only parts (graph.journal, filing.journal, ask.journal, query.journal1, query.journal2)
All in `SkillParts.kt`, placed in the existing groups so the reading order is unchanged for everything else (`SkillPartsTest` checks the body reads in list order):
- `graph.journal` (after `graph.acting`): what a journal `Event` and a mood reading are (fields in 1.3).
- `filing.journal` (a new list `FILING_MORE`, right after `filing`): the sort rule. Take unsorted entries oldest first; derive Lesson / Dynamic (three entries as evidence or the owner's confirmation) / Principle / Want / Obstacle FROM the entry as `filing` says; write one mood reading; mark sorted; what comes from a private entry is private; never edit or delete an entry; vault entries only if asked; no advice unasked; say in two lines what was made.
- `ask.journal` (in the playbook after `ask.later`): "journal: ..." means write the entry with their exact words and add nothing else; "how have I been" means run `JOURNAL 2` and describe, no diagnosis.
- `query.journal1` ("JOURNAL 1", entries still to sort: not vault, no `sorted_at`, nothing FROM them) and `query.journal2` ("JOURNAL 2", recent entries each with its mood reading). Both read normal and private only.

### 1.3 The journal write shapes (shape.journal, shape.moodReading, shape.markJournalSorted, shape.deleteJournal)
| Shape | Parameters | Written by | What it does |
|---|---|---|---|
| `shape.journal` | `text`, `mood` (list), `source` (app, voice, chat, gemini), `visibility` (private; vault only when asked) | the phone via `Templates` (and Gemini, from the same line) | `CREATE (e:Event {type:'journal', title, at, created_at, mood, source, visibility, by})`; `<the time>` is now, so the phone passes its own clock (`atMs`) and a queued entry keeps the time it was written, not the time it arrived |
| `shape.moodReading` | `entry`, `reading`, `valence`, `energy` (-2..2) | Gemini only | a **new** `Event {type:'observation', kind:'mood'}` ABOUT the entry, with the entry's visibility (events are never edited) |
| `shape.markJournalSorted` | `ids` | Gemini only | sets `sorted_at` on `type = 'journal'` events only (the older `shape.markSorted` stays for `said`) |
| `shape.deleteJournal` | `id` | the phone (the owner deletes), or Gemini when asked to forget | removes the entry and its mood readings; what was derived FROM it stays, its link goes |

Run for real on a disposable Neo4j for both the phone's and Gemini's text in `LiveNeo4jTest.journalCases` (entry with the phone's time, second send refused by the unique id, vault not counted, Gemini's own line writing `by 'gemini:6'`, reading, mark sorted, delete with a derived Lesson kept). `runAll` in that test is close to the JVM's method-size limit: new live cases go in a method of their own, as this one does.

### 1.4 Skill version 6 and the golden hashes
`SkillText.SKILL_VERSION` is "6" and `PromptGoldenTest.geminiVersion` with it. The Gemini skill went from 23,595 to **27,317** characters and the convert variant from 37,043 to **40,765**; `docs/v3/gemini-skill.md` was regenerated. The proof that no phone prompt changed: the table lines for phone quick (all three), phone deep, phone wake, the digest and the wake rules kept their exact length and SHA-256. Gemini's copy has to be pasted again (Today and Settings, Gemini app, say so when `geminiSkillVersion` differs). Not verified: Gemini accepting a skill this long (23.6k was itself never confirmed).

### 1.5 The working set's journal counts
`WorkingSetReader.QUERY` has two more `CALL` blocks: `unsorted_journal` (type `journal`, no `sorted_at`, nothing FROM it, **vault excluded**) and `last_journal_ms` (the newest entry's time, vault included, it is only a time). `WorkingSet` gets `unsortedJournal` and `lastJournalMs` as defaulted fields, so a row saved by an older build loads as 0 and null. **Entry words are never selected** and `render()` does not mention the journal, so nothing of it reaches a prompt; `WorkingSetTest.theJournalIsOnlyCountedAndNeverRendered` asserts that (including that no journal line of the query selects a title). Not added to `nightSortAt`'s pile: the phone's night sort never touches the journal.

## Step 2: phone core

### 2.1 Journal entries, reader and store
`memory/local/Journal.kt`.
- `JournalEntry(id, text, atMs, mood, visibility, sorted, filedAs, reading, pending)`: the row the screen shows. `sorted` is true once Gemini sorted it (then `filedAs` lists up to three things made FROM it and `reading` is its mood reading); `pending` is true while it waits in the outbox.
- `JournalReader.QUERY`: one read-only Cypher (no write keyword; asserted), `LIMIT $limit` (200), datetimes as epoch milliseconds like the working set. `read(graph)` throws `GraphException`; `parse` turns rows into entries and skips a row with no id or words.
- `pending(queued)` and `merge(read, queued)`: the outbox's `journal` writes (id = the entry's id; params `text`, `atMs`, `mood`, `visibility`) become rows shown first, newest first; an entry that already landed is not shown twice; an entry whose deletion waits (kind `journal-delete`, param `id`) is hidden.
- `JournalStore` keeps `journal.json` (the entries read, last 200, `readAt`, the connection they came from; the outbox's entries are not stored: they live in the outbox). Another database's file reads as empty. The screen therefore opens at once, offline too.
Tests: `JournalReaderTest`.

### 2.2 Memory.journal, refreshJournal, deleteJournal, sortJournalInGemini
All in `Memory.kt` (section "the journal and the screens"); `journalEntries` is the `Watchable` the screen reads.
- `journal(text, mood, visibility, source)`: no model. Refuses at once when the memory is not connected (`journalBlocker()`, so a voice call can answer without waiting). Secret-shaped words become `[secret withheld]`. The same words (trimmed, case-insensitive) within two minutes are one entry. Mood is cleaned (lower case, no repeats, 24 characters, at most five); `visibility` is `vault` or else `private`; `source` is `app`, `voice` or `chat`. It binds `shape.journal` with the phone's clock (`atMs = now`) and sends it with `TemplateSender`: written, or waiting in the outbox (`queued`), or refused (nothing saved, nothing shown). The result text is honest in all three cases. On success the screen's list, the `journal.json` copy and the cached working set's `unsortedJournal` / `lastJournalMs` are updated at once (a vault entry is not counted).
- `refreshJournal()` reads again (one read); a failed read keeps what is shown. `journalOpened()` does it when the copy is more than five minutes old.
- `deleteJournal(id)`: an entry still in the outbox is only taken out of it (`WriteQueue.remove`); otherwise `shape.deleteJournal` is sent (the entry and its mood readings go; what Gemini made from it stays, its link goes), or kept waiting as `journal-delete` while offline; the screen hides it either way.
- `sortJournalInGemini()`: adds `JOURNAL_SORT_REQUEST` to the Gemini tray and copies the bundle (as `sortInGemini`). **The phone never sorts the journal**: no phone lane carries the sort rule (1.1) and the night sort does not count it (1.5).
- `flushQueue()` now also flips a waiting entry's `pending` flag once it has been sent.
- `TemplateSender` (in `Templates.kt`) is the one way the phone sends a bound template: sent now, or queued when the graph is unreachable (the ids are fixed, so a copy that landed is refused by the unique id and counts as sent), or `Refused`. The edit lane's `EditWrites` uses it too, so "sent", "waiting" and "refused" mean the same everywhere.
Tests: `JournalTest` (entry, secret, duplicate, mood, vault count, waiting then sent, refused, not connected, read + restart, delete in three ways, sorting goes to the tray, words never in a prompt or the word search).

### 2.3 Screens and the screen request
`core/Screens.kt`: `Screens.ALL = chat, today, para, journal, settings` (31/2.4 added `para`, shown as "Structure"); `parse(name)` reads a name the way a person says it ("the Journal tab", "show me Today", "back to the chat"; a few synonyms) or gives null; `label(screen)` is how a reply says it; `route(screen)` is the app's route (null for the chat, its home). `ScreenRequest(screen, id)`: the id is new each time so asking twice is seen twice. `Memory.screenRequest` is a `Watchable<ScreenRequest?>`; `showScreen(name)` sets it (false when the name is no screen); the app calls `screenRequestHandled(request)` when it has gone there (3.5). Tests: `ScreensTest`.

### 2.4 Edit lane tools: journal and show_screen
`EditTools.all` is now `postpone, mark, remind, cancel_talk, quiet_until, journal, show_screen, offload`. `journal(text, mood?)`: the model passes the words to keep (never the word "journal"); `show_screen(screen)`: chat, today, structure, journal or settings. `Memory.applyCalls` handles both itself (like `quiet_until`), not through `EditWrites`: the journal call writes **no `said` event** (the words are the entry) with source `chat`, or `voice` when the request came by voice. `HOST_EDIT` gained one bullet for them; the EDIT lane's static text is **4,857 characters** (budget 5,000; was 4,616). Typing "journal ..." in the chat works with offload-first on (the default); with it off the ANSWER lane has no journal part and the words are filed as an ordinary message. Tests: `EditLaneTest` (journal written once with the words as given and no raw copy, a screen request, an unknown screen, no connection).

### 2.5 Voice tools: save_journal and show_screen
`core/Tools.kt`, offered only when memory is on, free calls with no model behind them. `save_journal(text, mood)`: the description tells the model to pass their own words as they said them, never a summary, and never to say it is kept unless the result says so; `mood` may be an empty string. It answers at once with an error when the memory is not connected (`journalBlocker()`), otherwise writes asynchronously (`jarvis.scope.launch`, so a unit test cannot reach that branch: `Jarvis.scope` is the Main dispatcher) and replies with the honest result; always private, source `voice`. `show_screen(screen)`: replies "Asked the app to open ...; it is there when they look at the app" (it does not pull the app to the front), or an error naming the four screens. Tests: `VoiceJournalTest`.

### 2.6 act split, editNow, a done item ends its planned step
- `Memory.applyCalls(calls, candidates, text, source, ws)` is the one place changes are made: `act` (a model's tool calls, then `replied`) and `editNow` (a tap, no model, no chat reply, under the same `runLock`) both call it. `editNow` accepts only `postpone`, `mark` and `cancel_talk` ("That change needs a model" for anything else) and refuses when the memory is not connected. `tick(item, outcome)`, `later(item, atMs)` and `cancelReminder(item)` build the calls for Today; `later` passes `until_ms` (an argument `EditWrites.postpone` reads before `until`, **never in the tool schema a model sees**).
- `EditWrites.mark`: for `done` or `skipped` on an item that has a planned step it also binds `shape.cancelTalk`, so a reminder about something already done is not raised later (before this, marking done left the pending step). The reply says "and ended its reminder"; if the memory refuses only that second write the result stands and the text does not claim the reminder ended. `partial` and `missed` leave the step. `Applied` gained `reported` (item, outcome).
- `patchReported`: a routine row's `reported` becomes the outcome, a done deadline leaves the cached list; the next read confirms. The existing `patchPlanned` / `dropPlanned` still run.
Tests: `TodayActionsTest` (tick, done ends the reminder, skipped, later, a passed time refused, cancel, offline waits, refused is not done, no connection, model-only calls refused) and `EditLaneTest`.

### 2.7 LaterChoices
`memory/LaterChoices.kt`: `choices(clock)` gives "In 1 hour"; "This evening" (today 18:00) only if it is at least an hour and a half away; "Tomorrow morning" (09:00 on the next date, found with `localDate(now + 24h)`, or +48 h if that is still today). All in the future and increasing. The labels carry no time: the screen adds `clock.describe(atMs)`. Tests: `LaterChoicesTest`.

### 2.8 WakeAction
`core/WakeAction.kt`: `WakeAction.next(activeOn, awake, chatListening)`: chat Talk listening -> `STOP_CHAT`; a conversation going -> `SLEEP`; active mode on and idle -> `WAKE`; else `ENABLE_AND_WAKE`. `isAwake(awake, chatListening)` is what makes the button blue and read "Sleep". Pure, so tested (`WakeActionTest`); the Android half is 3.6.

## Step 3: app

### 3.1 The bottom bar (Chat, Today, Wake, Journal, Settings), TickBox, shared message bar
All in `app/UiKit.kt`.
- `BottomBar(selected, awake, onSelect, onWake)`: one row of six slots since 31/2.4, left to right **Chat, Today, Structure, Wake, Journal, Settings** (it was five, with Wake in the middle). Five are tabs (`BarTab`, `selected` is `chat`, `today`, `para`, `journal` or `settings`); **Wake is a round button (`WakeButton`, private), not a tab**: it navigates nowhere. Asleep it is a grey (`Ui.Quiet`) circle labelled "Wake"; awake it is the accent circle labelled "Sleep". Colours only from `Ui` roles. New icons `JournalIcon`, `WakeIcon`, `CheckIcon` (vector paths like the others; not seen on a screen yet, see 4.4).
- `TickBox(checked, label, enabled, onToggle)`: a 48 dp touch area around a 28 dp circle, grey when empty, `Ui.Ok` with a check when done; a done box cannot be pressed again. No Material checkbox (the guard tests forbid it).
- `MessageBar(vm, placeholder, onSend, onGemini)`: the chat's old message bar (text box; Send and Gemini while there is text, Talk or Stop while there is not), now drawn once and used by the Chat and Today; defaults are the chat's `sendText` and `askGeminiNow`.
- `Page(..., bottom)`: an optional slot that stays under the scrolling content (Today puts its message bar there).
- The plan named a "row menu": none was added, the existing `OverflowMenu` and `MenuItem` serve (a row's trailing menu).
Guard: `BottomBarGuardTest` (the order and that Wake is not a tab; the top-level screens and the bar's wiring in `MainActivity`; the message bar is one piece shared by Chat and Today).

### 3.2 The Journal screen
`app/JournalScreen.kt`, route `journal`, calls `memory.journalOpened()` when it appears.
- **Write card**: a text box, eight mood chips (`calm, happy, grateful, tired, anxious, sad, frustrated, stressed`, toggles), a Private / Vault choice with a line saying what each means, **Save** and **Talk**. Save calls `memory.journal(words, moods, visibility, "app")` (no model); the text and moods are cleared **only when it was saved or is waiting**, so a refused entry keeps its words; the answer line says which it was. Talk is 3.3.
- **Waiting for Gemini** card (only when the cached working set says `unsortedJournal > 0`): "Sort in Gemini" calls `sortJournalInGemini()`. The card says the phone does not sort.
- A word filter (client side, over the loaded 200, words or moods) appears with more than five entries.
- **Entries by day** (`clock.localDate`; today is labelled "Today"): each row shows the words, then time, mood, "vault", "waiting to be sent" or "sorted", and, once Gemini sorted it, "Filed as: ..." and "Mood: ...". The row's menu deletes it after a confirm dialog (`deleteJournal`). "Read again" in the bar reads the graph again.

### 3.3 Journal-mode voice talk
`JarvisViewModel.startJournalTalk()`: while a talk is going it stops it; otherwise it starts the ordinary voice talk, and when that creates a new session `ensureSession` adds `Prompts.JOURNAL_MODE` to the prompt once (flag `journalPrompt`); if a session is already open (the mic was paused) the same text goes in as a context turn (`Prompts.JOURNAL_NUDGE`). The model keeps what is said with `save_journal` (2.5), their own words, private, and says it is kept only when the result says so. The screen has Talk only; the chat's own Talk and the Wake button start an ordinary talk, in which the model also uses `save_journal` when someone says "journal ...". Privacy: spoken words go to the Gemini voice model like any talk; vault is typed in the Journal screen only.

### 3.4 Today: rows, actions, composer, unsorted counts
app/TodayScreen.kt, with typed lists added to `WorkingSet` (`routines`, `deadlines`, `appointments`; the app has no JSON of its own; `WorkingSetTest.routinesDeadlinesAndAppointmentsComeOutTyped`).
- Sections, in order: Next look around (card), **Appointments** (read-only), **Routines today**, **Due soon**, Planned talks, In the way, Unsorted, **Journal**, then the version hint, the status line and "Everything it knows".
- `TodayRow`: a `TickBox` (done) and a menu: **Skipped today** (not once done or skipped), **Later** with three times from `LaterChoices` ("Later: In 1 hour, Sat 10:40 am", ...), **Cancel reminder** (only when the item has a planned step). Each runs `memory.tick / later / cancelReminder` (2.6): the same writes as a typed request, no model; the row follows at once and the answer line says what happened (including "saved on the phone" when offline, or why not).
- **Bottom bar**: the shared `MessageBar` with the line "Change anything: move, done, remind...": Send goes to `vm.sendFromToday` (one cheap request, the answer shown above the bar, the chat keeps the line), Talk is the ordinary talk, Gemini copies the words for Gemini (`askGeminiNow`).
- **Journal row**: "n unsorted" or "All sorted" with the last entry's time, a tap opens the Journal, and "Sort in Gemini" when some wait.
- Appointments cannot be ticked or moved: moving one means changing its start and no template does that.

### 3.5 show_screen in the app
`JarvisViewModel.screenRequests` watches `memory.screenRequest` (a `Subscription`, cancelled in `onCleared`): on a request it calls `go(Screens.route(screen))` and then `screenRequestHandled(request)`. `MainActivity` maps `journal` to `JournalScreen`, counts it as a top-level screen (the bar shows) and selects the Journal tab on it. It does not bring the app to the front from the background (Android 14): the ViewModel applies the request, so the screen is simply there when the app is next in front.

### 3.6 The Wake button
`app/WakeButton.kt`: `rememberWakeButton(vm)` gives `WakeButtonState(awake, onTap)` to the bar. `awake` is `WakeAction.isAwake(ActiveModeService.awake, vm.listening)`, with the service read twice a second (as `rememberActiveSwitch` reads its own). A tap does `WakeAction.next(...)`: `STOP_CHAT` -> `vm.toggleVoice()`; `SLEEP` -> `ActiveModeService.sleep(context)`; `WAKE` -> `ActiveModeService.wake(context)`; `ENABLE_AND_WAKE` -> `activeSwitch.set(true)` (the microphone and notification permission path of the chat bar's person icon) and then, once the service is running, `wake` (waits up to 20 seconds, then gives up if the permission was refused). In `ActiveModeService`: `awake` (a conversation is going: `instance?.session != null`), `sleep(context)` (an `ACTION_SLEEP` handled by `onStartCommand` as `powerDown()`, the same as "Jarvis power down"). **The plan named a `startAndWake`; it is not needed**: the existing start path runs first and the button wakes after it. Not seen on a phone yet (4.4).

## Step 4: close-out

### 4.1 docs/v3 updates
`docs/v3/08` (the status line, and a "Built 2026-11-29" paragraph at the head of section 8: what an entry is as built, the capture paths, the Gemini-only sort, what is not built), `docs/v3/09-skill-parts-and-lanes` (the `geminiOnly` note under "How to add a purpose"; the `show_screen`/Journal/Today bullet now points here), `docs/v3/README` (the row for 08), `docs/v3/03-android-thin-client` (the five-slot bar and a paragraph on this work), and `docs/v3/gemini-skill.md` (regenerated at version 6, step 1).

### 4.2 Handover pages brought up to date
Pages 02 (Memory map: journal, screen request, `applyCalls`, `editNow`), 03 (parts, Gemini-only, lane size, edit lane tools and the ended reminder), 04 (the bar, UI kit pieces, screens), 05 (voice tools, Wake), 06 (`journal.json`, queue kinds, graph vocabulary), 07 (test inventory, the stale `Fakes.kt` path), 08 (decisions, what is and is not built, not seen working, traps), the README (page 09 row, counts, the stale "uncommitted" line). Each page's "Changed by page 09" section lists the numbers it carries. `grep -rn "^> IN PROGRESS" docs/handover` (a marker is a line that starts so) finds nothing.

### 4.3 HandoverGuardTest
`tests/memory/HandoverGuardTest.kt`, in the family of the other guards (it reads the sources): every relative link and every backticked `.kt` or `.md` path in `docs/handover` must resolve (a path with a slash is tried from the repo root, from the page, and with the README's short prefixes `core/ memory/ local/ app/ tests/`; a bare name must exist somewhere in the repo outside build output), every page must be linked from the README, and `AGENTS.md` must hold the rule while `CLAUDE.md` imports it. It does **not** require every source file to be named (the pages explain classes by name) and does **not** check the `IN PROGRESS` markers (they exist while a plan is built; closing it greps once). On its first run it found one stale path in page 07.

### 4.4 Verification and what was not verified
Done, 2026-11-29:
- `mise run test`: **565 tests, 0 failing**, run clean (`cleanTestDebugUnitTest`) more than once. `mise run lint` passes.
- `LiveNeo4jTest` on the disposable Neo4j (container `jarvis-neo4j-test`, never Aura) for **both** the phone's text and the Gemini text: the journal write, the second send refused, the vault not counted, Gemini's own `shape.journal` line, a mood reading, mark sorted, delete with a derived Lesson kept, and the working-set counts. Testcase times were in seconds (not skipped).
- Installed on the owner's phone (`mise run tilt:install`) and seen on its outer display: the five-slot bar (Wake in the middle), **Today** (routine rows with their tick circles and menus, the message bar with Talk) and the **Journal** screen (write card, mood chips, Private/Vault, Save, Talk, the empty state). Only tab taps were made, with the foreground app checked first.

**Not done, not verified** (each writes the owner's real memory, uses the microphone, or needs a real model):
- Save a journal entry, Talk, Sort in Gemini, delete: on the phone.
- Tick, Skipped, Later and Cancel reminder on a real routine or planned talk; the Today message bar's answer line.
- The Wake button's taps (permission path, wake, sleep, the chat Talk case) and `show_screen` by voice or typing.
- The voice model actually calling `save_journal`; the edit lane's `journal` tool with a real model; Gemini sorting an entry with the version 6 skill (27,317 characters; the owner pastes it first).
- Looks to check: the Wake circle and its label sit a little lower than the other four labels; the empty tick circle is faint on a row; the three new vector icons were seen small only.
- The iOS targets were not compiled (no iOS code was touched; `shared` stays `commonMain`-clean by construction, not by a build).
- Reading the phone: it is a foldable; `adb exec-out screencap -p` without `-d <display id>` returns text before the PNG and the inner display is black while folded (see [07](07-build-test-release.md) section 6).


## 31/2.4 Today is the "Today" rung

> **Changed by 40/2.1 to 40/2.3 (2026-12-05):** Today decides nothing beyond today. The Stuck block ("Keeps coming back") has only Done and Keep and says what to say; Suggestions say sentences, not buttons; "Later" stays within today; every row has a kind and home chip and, where known, "Needs first" / "In the way"; "N things kept for later" is "Waiting for a good moment (N)". See [40/2.x](40-view-only-screens-queue-and-ask-windows.md).

Since 31/6.4 and 6.5 Today also shows at most one **review** card (heaviest kind first, one a day, never spoken) and one **For a goal** row (the one item of today that advances a goal), after the Stuck cards. Since 2026-12-02 Today holds only what is tied to time: the brief and next look, Needs you and **Stuck** (31/1.2), appointments, today's routine slots, **Due today** (the deadlines due today or past, was "Due soon"), planned talks, what is in the way, the unsorted and the journal, the Gemini backlog card, the digest, the changes on this phone and the briefs. The memory health line and the list of deadlines that are not due today moved to the **Structure** tab (`ParaScreen`, [31](31-routines-para-and-goal-horizons.md) 2.2 and 2.4), and each row links to its home there (`ParaLink`). Today is the "Today" rung of the goal ladder; 31/6.1 put the ladder on top of Structure (six rungs, Today last, a tap on it opens Today). Since 31/3 Today also has a **Plan ahead** button on its first card (it opens the weeks ahead, `PlanScreen`) and, after the Stuck cards, a **Suggestions** section of at most three cards by rule (31/3.4; they are cards and digest lines, never interruptions). Guards: `StructureScreenGuardTest`.
