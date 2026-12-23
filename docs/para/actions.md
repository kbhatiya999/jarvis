# PARA actions: what official PARA allows, and who does it in Jarvis

Checked by the coordinating session: the core `jarvis` skill's part list (`core-coach/.../GeminiSkill.kt:111-127`) holds no apply statement, although its text tells Gemini to run them. Only the coach skill holds one (`shape.applyReorgHorizon`). Not tried in Gemini.

2026-12-23. Read-only. Phase 1 was done blind (empty folder, no app named), then fixed. Phase 2 mapped that fixed list to the code.

How to read
- OFFICIAL = stated on a Forte Labs page fetched and quote-checked today. DERIVED = our reading.
- "book, unverified" = from The PARA Method or Building a Second Brain, which nobody could open. Do not treat as proven.
- Status is read from code, not run. SUPPORTED = a path exists end to end (phone or Gemini skill). Gemini paths were not tried live.
- S = shared/src/commonMain/kotlin/com/kbhatiya999/jarvis, C = core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory, A = app/src/main/java/com/kbhatiya999/jarvis/living

Sources (all under https://fortelabs.com/blog/)
- [1] para/
- [2] basboverview/
- [3] project-people-vs-area-people-are-you-running-a-sprint-or-a-marathon/
- [4] the-monthly-review-is-a-systems-check/
- [5] team-knowledge-management-how-to-use-para-in-your-organization/
- [6] the-weekly-review-is-an-operating-system/
- [7] why-para-is-the-key-to-the-ai-era/
- [8] a-complete-guide-to-tagging-for-personal-knowledge-management/
- [9] organize-your-bookmarks-with-the-para-method-for-lightning-fast-web-browsing/ (staff author)

## 1. Entities and lists

| Name | Criteria | Fields | Source |
|---|---|---|---|
| Project | Short-term effort, an outcome that lets you mark it complete, a deadline or timeframe | name, outcome, deadline; global priority order [4] | OFFICIAL [1][3] |
| Area | Ongoing responsibility, a standard, no end | name, standard (may stay unwritten [4]) | OFFICIAL [1][3][4] |
| Resource | Topic of ongoing interest or future use | name, contents | OFFICIAL [1][2] |
| Archive | Anything inactive from the other three: completed, on hold, no longer relevant | former folder and contents | OFFICIAL [1] |
| Folder (subfolder) | One per active project, area, resource, archived thing; "a small number" | name | OFFICIAL [1] |
| Item | Note, file, link, bookmark inside a folder | title, content | DERIVED |
| Inbox | Temporary holding area, outside the four | none | OFFICIAL [2] |
| Project List | Dashboard of all active projects | name, goal, priority order | OFFICIAL [4] |
| Areas list | Active areas, same names across tools | name | DERIVED [4] |
| Dated Archive folder | Old files swept there at clean start | date | OFFICIAL [2] |
| Intermediate Packet | Reusable piece of work (Second Brain idea, not core PARA) | content | book, unverified |
| Status note | Where a stopped project stood | text | book, unverified |
| Tag | Optional, functional, never the main structure | label | OFFICIAL [8] |
| Team PARA Guide, PARA Champion | Teams only | one page, one owner | OFFICIAL [5] |

Next to PARA in Forte's reviews, but not PARA categories: Life Goals list and Completed heading [4], Someday/Maybe [4], Waiting For [6].

## 2. Actions

Performer and status are Phase 2. "Voice sheet" = the voice tool `reorganise` (S/core/memory/EditLane.kt, ReorgRequest queued for Gemini; S/core/memory/NavigationUseCase.kt:72-112).

| # | name | what it does | precondition -> result | source | performer | reason | status + evidence |
|---|---|---|---|---|---|---|---|
| 01 | set_up_para | Clean start or reset | messy files -> old stuff in dated Archive, Projects made, rest only as needed | OFFICIAL [2] | GEMINI | one-off judgement over everything | PARTIAL: only database setup (C/SkillText.kt:105) and conversion of earlier memory (C/SkillParts.kt:762, S/core/memory/SetupUseCase.kt:372), neither is a PARA clean start. No dated-Archive flow |
| 02 | capture_item | Keep a new note or link | something worth keeping -> in Inbox or its folder | OFFICIAL [2] | JARVIS | fast, no judgement | SUPPORTED: voice S/core/Tools.kt quick_capture; folder add note/link A/ParaPane.kt:151-168; S/core/memory/V2GtdUseCase.kt:167. No files |
| 03 | file_item | Route an inbox item | item in Inbox -> Project, else Area, else Resource, else Archive or not saved | OFFICIAL [2] | BOTH: phone picks the obvious category; Gemini picks the folder when unclear | folder choice needs context | PARTIAL: phone picks category only and queues `file_reference` (S/core/memory/V2GtdUseCase.kt:141-144); no apply script |
| 04 | discard_item | Drop a worthless item | item -> gone from view | OFFICIAL [2][6] | JARVIS | one clear tap | SUPPORTED: In-Tray trash A/HorizonsPane.kt:295, C/V2Statements.kt:31-34 (goes to Archive); skill settle 'discarded' C/SkillParts.kt:241 |
| 05 | delete_permanently | Purge | you decided it has no value -> erased | OFFICIAL [4] | GEMINI, with a confirm | cannot be undone | PARTIAL: journal entry only, C/SkillParts.kt:234; whole-memory wipe C/MemoryErase.kt:49. No purge of one note or folder; skill says never delete to retire (C/SkillParts.kt:82) |
| 06 | move_item | Move to another folder or category | item exists -> one new home | OFFICIAL [5] | BOTH: phone does a named move; Gemini picks when unclear | | PARTIAL: skill C/SkillParts.kt:177; phone Move on folders only (A/ParaPane.kt:120-126), none on a single note; voice sheet moves to an Area only; phone category move has no script |
| 07 | rename_entry | Retitle | entry exists -> new title | OFFICIAL [5] | JARVIS | one field | PARTIAL: skill edits `:Note` only (C/SkillParts.kt:282); voice sheet rename goes to Gemini as words (no apply script); no screen control |
| 08 | create_project | Start a project | outcome and timeframe -> on list; folder only when it has material | OFFICIAL [1][3] | BOTH: phone for a clear one; Gemini shapes a fuzzy one | | SUPPORTED: In-Tray A/HorizonsPane.kt:283; C/V2Statements.kt:54; skill C/SkillParts.kt:137. Phone path asks no deadline or area |
| 09 | create_area | New responsibility | a standard to hold -> area exists | OFFICIAL [1][3] | GEMINI | needs thought, duplicate check | SUPPORTED: skill C/SkillParts.kt:144. No phone or voice path |
| 10 | create_resource | New topic | real material to put in -> resource exists | OFFICIAL [1] | GEMINI | avoid one-note folders | SUPPORTED: skill C/SkillParts.kt:140. No phone or voice path |
| 11 | set_project_outcome | Write or change the outcome | project exists -> outcome stored | OFFICIAL [4] | BOTH: phone takes dictated words; Gemini sharpens vague ones | | PARTIAL: set only at creation (C/V2Statements.kt:56, C/SkillParts.kt:137); no edit of an existing project found |
| 12 | set_project_deadline | Set or change date | project exists -> date stored | DERIVED [3] | JARVIS | one date | SUPPORTED: voice set_item_field due_at (S/core/Tools.kt:54-66); skill move-a-time C/SkillParts.kt:279. No editor on A/ProjectPane.kt. Not tried live on a project |
| 13 | set_area_standard | Describe the standard | area exists -> standard stored | DERIVED (Forte leaves it unwritten [4]) | BOTH: Gemini drafts; phone saves a decided line | | SUPPORTED: Gemini only, C/SkillParts.kt:144 |
| 14 | ~~order_projects~~ (dropped, decided by proxy, ADR-028) | Global priority order | several projects -> ordered list | OFFICIAL [4] | BOTH: Gemini weighs; phone reorders | | NOT YET: no order or rank field (grep); list sorted by title, A/LivingV2.kt:197 |
| 15 | split_area_into_projects | Break a responsibility into projects | area hides work -> bounded projects | OFFICIAL [1] | GEMINI | planning | PARTIAL: only by hand, with create-project statements (C/SkillParts.kt:137); no flow |
| 16 | split_folder | Divide a crowded folder | too crowded -> two folders | DERIVED | GEMINI | re-home every note | PARTIAL: only by hand, create plus moves (C/SkillParts.kt:140,177); no flow |
| 17 | merge_folders | Combine two folders | overlap -> one | DERIVED | GEMINI | links and single home at risk | SUPPORTED: audit skill merge duplicates C/SkillParts.kt:266; area merge C/SkillParts.kt:360; voice sheet merge_area. No button |
| 18 | extract_material | Keep reusable notes before archiving | project ending -> notes moved to other homes | OFFICIAL [4] | BOTH: phone taps per note; Gemini spots what is reusable | | PARTIAL: A/ParaPane.kt:190-215 queues `complete_extract`; only Areas and Resources offered, not Projects; no apply script; Gemini's end-and-archive skips it (C/SkillParts.kt:276) |
| 19 | complete_project | Finish | outcome reached -> off list, folder in Archive | OFFICIAL [4][1] | BOTH: phone confirms; Gemini settles leftovers | | PARTIAL: phone Complete and extract (A/LivingV2.kt:273-276, queued, no script); skill C/SkillParts.kt:276 |
| 20 | pause_project | Put on hold | active -> in Archive | OFFICIAL [1] | BOTH: phone records; Gemini tidies children | | PARTIAL: sets status waiting/paused and stays out of Archive (C/SkillParts.kt:273, A/ItemFlow.kt:127). A/LivingV2.kt:195 then hides it from Projects, and Archive needs `archived`, so it vanishes from PARA. Voice sheet pause |
| 21 | cancel_project | Drop | active -> in Archive | OFFICIAL [5] | BOTH: phone confirms; Gemini checks what to keep | | PARTIAL: skill end as dropped C/SkillParts.kt:276,348; voice sheet terminate; phone livingDrop (A/LivingPhoneData.kt:1015). No Drop button on project or folder |
| 22 | add_status_note | Record where it stood | pausing or dropping -> note in folder | book, unverified | BOTH: phone dictates; Gemini summarises | | PARTIAL: Add note on any folder (A/ParaPane.kt:166); pause and end flows never ask for one |
| 23 | archive_area | Retire an area | no longer relevant -> in Archive | OFFICIAL [1] | GEMINI | hits projects and notes under it | PARTIAL: phone Move to Archive queued (no script); end-and-archive excludes Area (C/SkillParts.kt:276); only area merge archives one (C/SkillParts.kt:360) |
| 24 | archive_resource | Retire a resource | no longer of interest -> in Archive | OFFICIAL [1] | BOTH: phone taps; Gemini handles contents | | PARTIAL: skill C/SkillParts.kt:276 (also marks child Wants dropped); phone move queued, no script |
| 25 | revive_from_archive | Bring back | archived -> active in P, A or R | OFFICIAL [2] | BOTH: phone taps; Gemini restores links and status | | PARTIAL: phone Move from Archive or search queued (A/LivingSearchPane.kt:189); move, convert, pause statements refuse archived items (C/SkillParts.kt:177,273); only undo of an applied change restores (C/SkillParts.kt:381) |
| 26 | reclassify_folder | Project, Area or Resource swap | role changed -> new kind | DERIVED (book, unverified) | GEMINI | changes labels and links | PARTIAL: phone queues para_move, no script; convert covers Task/Routine/Project only (C/SkillParts.kt:270) |
| 27 | search_items | Find anything, Archive included | a need -> hits | OFFICIAL [2] | JARVIS (Gemini also reads for deep recall) | must be instant | PARTIAL: phone search includes Archive and puts it last (A/LivingPhoneData.kt:883); it ignores unsent changes (S/core/memory/LocalSearchUseCase.kt:56); Gemini recall and same queries exclude Archive (C/SkillParts.kt:533,579) |
| 28 | gather_project_material | Collect related notes at kickoff | new project -> relevant notes in its folder | book, unverified | GEMINI | broad search and judgement | NOT YET (grep: gather, kickoff) |
| 29 | ~~tag_item~~ (dropped, decided by proxy, ADR-028) | Optional tag | note exists -> tagged | OFFICIAL [8] | JARVIS | trivial | NOT YET: no way to add a tag (grep) |
| 30 | review_inbox | Batch process, about weekly | items waiting -> inbox empty | OFFICIAL [2] | BOTH: phone one by one; Gemini batches talk and unclear ones | | SUPPORTED: A/HorizonsPane.kt In-Tray; skill filing C/SkillParts.kt:108 |
| 31 | review_project_list | Monthly check | month passed -> finished archived, outcomes and order current | OFFICIAL [4] | GEMINI | wide context | PARTIAL: audit C/SkillParts.kt:591; A/ReviewStepper.kt:99 (weekly). No ordering, no outcome edit |
| 32 | review_areas | Monthly check of areas | -> new projects and tasks captured | OFFICIAL [4] | BOTH: phone shows and captures; Gemini facilitates | | PARTIAL: weekly stepper stamps reviewed (A/ReviewStepper.kt:229); no monthly rhythm, no capture from an area |
| 33 | ~~replicate_structure~~ (dropped, decided by proxy, ADR-028) | Same names in every tool | list changed -> other tools match | OFFICIAL [4] | GEMINI | spans outside tools | NOT YET |
| 34 | share_folder | Team sharing | work became shared -> moved to shared space | OFFICIAL [5] | GEMINI | privacy | NOT YET |
| 35 | ~~write_team_guide~~ (dropped, decided by proxy, ADR-028) | Team agreement | team rollout -> one page | OFFICIAL [5] | GEMINI | long writing | NOT YET |
| 36 | point_ai_at_folder | Give an AI one folder | folder exists -> AI has that context | OFFICIAL [7] | BOTH: phone picks the folder; Gemini reads it | | NOT YET: the in-app Gemini session only has general search (S/core/memory/GeminiHandoverSession.kt) |

Totals. Performer: JARVIS 6, GEMINI 14, BOTH 16. Status: SUPPORTED 9, PARTIAL 20, NOT YET 7.

## 3. Rules and prohibitions

| Rule | Source |
|---|---|
| Organise by actionability (projects and goals), not by school-style subject | OFFICIAL [1] |
| Four top folders, each with a small number of subfolders | OFFICIAL [1] |
| Do not sort old files first: move them to a dated Archive | OFFICIAL [2] |
| Do not overthink placement; search will find it | OFFICIAL [2] |
| Archive rather than delete; deleting is allowed for what you decided has no value | OFFICIAL [7][4] |
| Tags never replace folders; untagged is fine | OFFICIAL [8] |
| Do not over-organise or build rigid systems | OFFICIAL [2], tagging-is-broken/ |
| No empty folders | staff article only [9]; book, unverified |
| Teams: share only shared projects; it needs training | OFFICIAL [5] |
| No numeric maximum folder depth on the fetched pages. "Four levels" is book, unverified. A guest post nests Areas (para-for-teams/) | absence, DERIVED |
| No cap on active projects on the fetched pages. "10-15" is a book-era rule of thumb, unverified | absence, DERIVED |
| No mandatory review schedule in core PARA; the weekly, monthly, annual reviews are Forte's own habits | DERIVED [4][6] |
| Not prescribed: app, naming or date format, area catalogue, written standards, tags, metadata | OFFICIAL [4][8], else absence |
| Not found on the fetched pages: a required Area link on a project, search ranking P>A>R>A, archive badges | absence |

## 4. NOT YET
14 order_projects, 28 gather_project_material, 29 tag_item, 33 replicate_structure, 34 share_folder, 35 write_team_guide, 36 point_ai_at_folder.

Biggest gaps inside PARTIAL
- Phone PARA changes (`para_move`, `complete_extract`, `file_reference`) have no apply script and no on-phone projection (they are not in ReorgRequest.Op). Gemini is told about them in one prose part, `graph.v2` (C/SkillParts.kt:88-91), which only the old single skill includes, not the modular ones (C/GeminiSkill.kt:111-157).
- The modular `jarvis` skill tells Gemini to run the "apply ..." statements (C/SkillParts.kt:121) but its part list includes none of them (C/GeminiSkill.kt:111-127; only coach has apply-reorg-horizon). So queued voice and phone changes may only work with the old full skill. Found while checking; not tried live. Check this first.
- A paused project disappears from PARA (row 20).

## 5. In the app but not part of PARA
- GTD: next actions, contexts, waiting for, someday, tickler, checklists, calendar, weekly review, horizons above Areas.
- BuJo: today/week/month/future, migration and neglect triage.
- Coach: routines, obstacles and protocols, experiences, state, journal, talks, personas, reminders.
- Privacy and sync: visibility levels, InboxWall/TieredWall, PhoneChange outbox and review, Basics snapshot, item codes.

## 6. Where today's code differs from our own PARA rules
The first two are project rules; official pages do not forbid them.
- Areas can nest (PART_OF), C/SkillParts.kt:144.
- Cap of 8 active projects in the graph rules and audit: docs/SCHEMA.md:95, domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HardRules.kt:14, C/GeminiSkill.kt audit addendum. docs/ui-design/requirements.md:172 says at most 8 is a Focus-star guideline only.
- Audit flags a project with no Area (`project_no_serves`, C/SkillParts.kt:591).
- Area screen shows health dot and next actions: A/AreaPane.kt, opened from A/HorizonsPane.kt:108 and A/ReviewStepper.kt:241.
- Phone trash writes an IN Archive edge without `at`/`from` (C/V2Statements.kt:33).
- A generic Reference list kind remains (A/LivingPhoneData.kt:715).
- Principle, protocol, lesson, dynamic, price and checklist notes are not shown in PARA folders (A/LivingV2.kt:144, C/local/Catalogue.kt:91).

Doc fixes (code wins)
- docs/ARCHITECTURE.md:3 says schema 6, skill "24"; code has 7 and "26".
- docs/low-level/12-handover.md says "Nothing is built"; GeminiHandoverSession.kt and HandoverPane.kt exist.

## 7. Open questions for the owner
1. Today the design says the phone writes GTD and Gemini owns PARA. Do the JARVIS rows (rename, deadline, tag, capture to folder, discard) move PARA writes to the phone?
2. Should a paused project go to Archive (official), or stay in Projects with a paused badge?
3. Keep area nesting and the cap of 8 audit, or remove them?
4. Is project ordering wanted, or are the Focus star and dates enough?
5. Are team actions (33-35) permanently out of scope?
6. Should a permanent purge exist beyond journal entries?
7. Do you want the book checked (someone with a copy) for rows 22, 26, 28 and the depth and empty-folder rules?
