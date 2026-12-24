# GTD actions charted (official GTD vs Jarvis, 2026-12-23)

110 actions (99 OFFICIAL, 11 DERIVED). Performer: JARVIS 57, GEMINI 14, BOTH 39. Status: SUPPORTED 49, PARTIAL 43, NOT YET 18.

Note: the cap of 8 active projects reported below as a conflict is the app owner's own rule, not an accident. GTD itself has no cap; whether to keep it is open question 2.

How far to trust this:
- Status comes from reading code (agy gtd-auditor, then spot checks). Nothing was built, run or tried on a phone. Only the key cited lines were re-checked, not all 110.
- SUPPORTED = a path exists by phone or by Gemini. Phone changes may still be pending (outbox, docs/low-level/16-outbox.md).
- Some Gemini paths exist only in the full skill, not the core kernel the newer setup screen offers (C/GeminiSkill.kt:111-126). Those are marked PARTIAL.
- Screens: the top bar, dock and strip are hidden (A/LivingShell.kt:541 BARE = true); the thumb orb is the way in (A/LivingShell.kt:212-226).
- Performer is a proposal, not a decision. Names are stable and domain-code ready.

Sources. Opened and checked by curl on 2026-12-23:
- WRC: https://gettingthingsdone.com/wp-content/uploads/2014/10/Weekly_Review_Checklist.pdf
- WMAP: https://gettingthingsdone.com/wp-content/uploads/2014/10/workflow_map.pdf
- WHAT: https://gettingthingsdone.com/what-is-gtd/
- P2: https://gettingthingsdone.com/2011/10/gtd-best-practices-process-part-2-of-5/
- IZ: https://gettingthingsdone.com/2018/10/getting-to-inbox-zero/
- H6: https://gettingthingsdone.com/2011/01/the-6-horizons-of-focus/

B3..B13 = chapter of the 2015 edition, cited FROM MEMORY (book not available here), so NOT VERIFIED. Rows with only B-sources are OFFICIAL on that basis only.
Chapters: 3 planning, 4 setup, 5 capture, 6 clarify, 7 organize, 8 reflect, 9 engage, 10 projects, 11 capture habit, 12 next action.

Paths: A/ = app/src/main/java/com/kbhatiya999/jarvis/living/ ; C/ = core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ ; C0/ = its parent core/ ; S/ = shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/ ; D/ = domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/

## Lists

| List / container | Holds | Source | Mark |
|---|---|---|---|
| In-tray(s): physical, notes, voice, email, messages | unclarified stuff | B5, WHAT, WMAP | OFFICIAL |
| Projects list (optional sub-lists: personal, work, delegated) | every outcome needing more than one step, about within a year | B7, WMAP, P2, H6 | OFFICIAL |
| Project support material / plans | notes and plans, no reminders | B7, B10, WMAP | OFFICIAL |
| Calendar: time actions | must happen at a time | B7, WMAP | OFFICIAL |
| Calendar: day actions | must happen on a day | B7, WMAP | OFFICIAL |
| Calendar: day information | know on that day | B7 | OFFICIAL |
| Next Actions lists | physical next steps, by context | B7, WMAP, P2 | OFFICIAL |
| Contexts: Calls, Computer, Errands, Office, Home, Anywhere | examples; user picks own set | B7 | OFFICIAL (examples) |
| Agendas (per person or meeting) | points to raise | B7 | OFFICIAL |
| Read/Review | reading to do | B7 | OFFICIAL |
| Action support | material for one action | B7 | OFFICIAL |
| Waiting For | what, who, date | B7, WMAP, WRC | OFFICIAL |
| Someday/Maybe (and themed sub-lists: books, travel, buy ...) | not committed | B7, WMAP, WRC | OFFICIAL |
| Projects on hold | paused commitments | B7 | DERIVED |
| Tickler (31 day + 12 month folders, or digital) | comes back on a date | B7, WMAP ("calendar / tickler") | OFFICIAL |
| Reference: A-Z, special sets, digital | information, no action | B4, B7, WMAP | OFFICIAL |
| Trash | no value | B6, WMAP | OFFICIAL |
| Checklists (incl. areas, travel, review) | reusable reminders | B7, B8, WRC | OFFICIAL |
| Weekly Review checklist (11 steps) | the review itself | WRC | OFFICIAL |
| Trigger list | mind-sweep prompts | B5 | OFFICIAL |
| Out-tray, pending / to-file trays | paper in motion | B4 | OFFICIAL (to-file: DERIVED) |
| Horizon 0 Ground: calendar and actions | current actions | H6 | OFFICIAL |
| Horizon 1: Projects | current outcomes | H6 | OFFICIAL |
| Horizon 2: Areas of focus and accountability | ongoing standards | H6 | OFFICIAL |
| Horizon 3: 1-2 year goals | goals | H6 | OFFICIAL |
| Horizon 4: 3-5 year vision | vision | H6 | OFFICIAL |
| Horizon 5: Purpose and principles | why and values | H6 | OFFICIAL |

## Actions

| name | phase | what it does | precondition → result | source | performer | reason | status + evidence |
|---|---|---|---|---|---|---|---|
| set_up_workspace | setup | make a place with in-tray, files, calendar, list tool | no setup → ready setup | OFFICIAL: B4 | BOTH | Jarvis: create the digital store. Gemini: guide the setup talk | PARTIAL: Digital DB setup only (no physical desk): C/MemorySchema.kt:169 apply() (phone), C/SkillText.kt:105 geminiSetup() (Gemini) |
| choose_list_manager | setup | pick the paper or digital list tool | no tool → one trusted tool | OFFICIAL: B4, B7 | JARVIS | Human choice; Jarvis is the single list tool once installed | NOT YET: Real-world choice outside app; searched LivingSettingsSheet.kt, SkillParts.kt, Tools.kt |
| set_up_reference_files | setup | A-Z general reference within reach | scattered files → findable files | OFFICIAL: B4, B7 | BOTH | Jarvis: pick the PARA bucket. Gemini: design the folders | PARTIAL: Digital Resources/Areas only: C/SkillParts.kt:140 SHAPE_FILE_RESOURCE and :144 SHAPE_FILE_AREA (Gemini); no physical A-Z file setup |
| set_up_tickler_file | setup | 31 day + 12 month folders or digital equal | no bring-forward → tickler ready | OFFICIAL: B7 | JARVIS | Digital tickler needs no folder setup once field is supported | SUPPORTED: digital tickler needs no folders: C/V2Statements.kt:22,68 tickler_date (phone) |
| sweep_physical_environment | capture | put every loose physical item into in-tray | loose stuff → in-tray | OFFICIAL: B5 | JARVIS | Physical act outside any app | NOT YET: Real-world physical act; searched CaptureSheet.kt, ReviewStepper.kt, Tools.kt |
| capture_physical_item | capture | drop paper or object into in-tray | loose item → in-tray item | OFFICIAL: WHAT, B5 | JARVIS | Physical drop into tray is real-world; app cannot take physical items | NOT YET: Real-world physical act; searched CaptureSheet.kt, Tools.kt, SkillParts.kt |
| capture_placeholder_note | capture | note that stands for a bulky object | object → note in in-tray | OFFICIAL: B5 | JARVIS | Phone records a typed/spoken stand-in note in the In-Tray | SUPPORTED: A/CaptureSheet.kt:31 CaptureSheet calling host.actions.capture (phone); S/Tools.kt:16 QUICK_CAPTURE (phone) |
| capture_thought | capture | write or dictate an idea, task, commitment at once | in head → raw in-tray item | OFFICIAL: WHAT, B5 | JARVIS | Instant text/voice capture to In-Tray without latency | SUPPORTED: A/CaptureSheet.kt:31 CaptureSheet (phone); S/Tools.kt:16 QUICK_CAPTURE and :105 SET_RANT_MODE (phone) |
| date_capture_note | capture | put the date on a captured note | undated → dated | OFFICIAL: B5 | JARVIS | App should stamp capture timestamp automatically | PARTIAL: Backend stamps created_at/at/started_at on writes, not shown/editable as capture date in CaptureSheet or InTrayPane: C/SkillParts.kt:130 SHAPE_CAPTURE (Gemini), :58 GRAPH_CAPTURE (Gemini) |
| capture_message | capture | keep email, voicemail, text in a tracked inbox until processed | message → queued input | OFFICIAL: B5 | JARVIS | Track email/voicemail/text in inbox until processed | PARTIAL: No email/SMS/voicemail ingestion or tracked message inbox; only manual copy/capture or voice note: A/CaptureSheet.kt:31 CaptureSheet (phone); searched Tools.kt, LivingV2.kt, SkillParts.kt |
| capture_meeting_notes | capture | take raw notes in meeting or journal, to process later | talk → unclarified notes | OFFICIAL: WRC, B5 | BOTH | Jarvis: record words as said. Gemini: split them into items | SUPPORTED: A/CaptureSheet.kt:31 CaptureSheet & S/Tools.kt:105 SET_RANT_MODE (phone); C/SkillParts.kt:109 FILING_CAPTURES (Gemini) |
| run_mind_sweep | capture | walk the trigger list and write every open loop | head → raw list | OFFICIAL: WRC, B5 | JARVIS | Trigger list + rapid multi-line capture into In-Tray | SUPPORTED: A/ReviewStepper.kt:42 "Mind sweep" and :136 CaptureStep with trigger prompts "Promises · calls · emails..." (phone) |
| decline_commitment | capture | say no to a new agreement | request → nothing open | OFFICIAL: B11 | BOTH | Jarvis: note the no. Gemini: help word it and remember the boundary | PARTIAL: Human act of declining is external; Gemini logs declined + boundary principle (full skill only, not CORE_KERNEL_PART_IDS): C/SkillParts.kt:406 CHARTER_P "decline" (Gemini); no phone decline action in InTrayPane or ItemPane |
| consolidate_capture_tools | setup | drop an unneeded inbox | many inboxes → few | OFFICIAL: B5 | JARVIS | Human choice to drop unneeded external inboxes | NOT YET: Real-world workflow choice; searched LivingSettingsSheet.kt, SkillParts.kt, Tools.kt |
| pick_next_inbox_item | clarify | take the top item only | non-empty in-tray → one item | OFFICIAL: B6 | JARVIS | Deterministic top-item queue, no cherry-picking | SUPPORTED: A/HorizonsPane.kt:175 val item = left.firstOrNull() and :191 along = { _, _ -> null } forward-only (phone) |
| identify_item | clarify | answer What is it | raw → understood | OFFICIAL: WMAP, P2, B6 | BOTH | Jarvis: show the context. Gemini: interpret unclear ones | SUPPORTED: A/HorizonsPane.kt:188 TrayContextBlock & :350 "AI summary" (phone); C/SkillParts.kt:112 FILING_CAPTURES (Gemini) |
| decide_actionable | clarify | answer Is it actionable | understood → yes or no | OFFICIAL: WMAP, P2, B6 | JARVIS | Binary yes/no gate on the In-Tray card | SUPPORTED: A/HorizonsPane.kt:214-222 binary "Actionable" / "Not Actionable" toggle (phone) |
| trash_item | clarify | throw away what has no value | not actionable → gone | OFFICIAL: WMAP, WHAT, B6 | JARVIS | Quick confirmed discard from In-Tray | SUPPORTED: A/HorizonsPane.kt:295-301 TrayStep.TRASH -> C/V2Statements.kt:32-34 $trash moves to Archive with status = 'dropped' (phone) |
| incubate_someday | clarify | park a maybe-later idea | not actionable → someday/maybe | OFFICIAL: WMAP, B6 | JARVIS | One-tap park to Someday/Maybe during clarify | SUPPORTED: A/HorizonsPane.kt:235 ClarifyRoute.SOMEDAY -> C/V2Statements.kt:20 CLARIFY_NODE (phone) |
| incubate_tickler | clarify | set to come back on a date | not actionable → tickler date | OFFICIAL: WMAP, B6, B7 | JARVIS | Pick a real future trigger date during clarify | SUPPORTED: A/HorizonsPane.kt:269-274 -> C/V2Statements.kt:20-22 (phone) |
| file_as_reference | clarify | keep as information | not actionable → reference | OFFICIAL: WMAP, B6 | BOTH | Jarvis: pick the bucket. Gemini: pick or create the folder | PARTIAL: A/HorizonsPane.kt:241-258 TrayStep.REFERENCE sets file_to (phone); Gemini file_reference instruction exists only in geminiPart graph.v2 (SkillParts.kt:90), omitted from CORE_KERNEL_PART_IDS (GeminiSkill.kt:111-126), and has no SHAPE_APPLY_REORG_* script |
| define_desired_outcome | clarify | if multi-step, word the outcome as a project | actionable → outcome | OFFICIAL: WMAP, P2, B6 | BOTH | Jarvis: take a known outcome. Gemini: coach a vague one | SUPPORTED: A/HorizonsPane.kt:283-294 "Desired outcome" required (phone); C/SkillParts.kt:137 SHAPE_FILE_PROJECT §outcome (Gemini) |
| define_next_action | clarify | name the next physical visible step | actionable → next action | OFFICIAL: WMAP, P2, B6, B12 | BOTH | Jarvis: take a known step. Gemini: break down a vague item | SUPPORTED: A/HorizonsPane.kt:287-288 "First next action" (phone); C/SkillParts.kt:94 FILING & :133 SHAPE_FILE_TASK (Gemini) |
| do_now_two_minute | clarify | do it at once when under 2 minutes | action <=2 min → done | OFFICIAL: WMAP, P2, B6 | JARVIS | User does the quick act now; app records it resolved without filing a task | SUPPORTED: A/HorizonsPane.kt:226 "Do it now · under 2 min" -> DO_NOW sets the task done (C/V2Statements.kt:20-51) (phone) |
| delegate_action | clarify | hand it to the right person | not mine → handed off | OFFICIAL: WMAP, B6 | BOTH | Jarvis: log who and follow-up. Gemini: draft the ask | PARTIAL: A/HorizonsPane.kt:275-282 logs who (phone); no draft or send of the request; shape.waitFor only in full skill (Gemini) |
| defer_to_calendar | clarify | decide it belongs to a day or time | day-specific → calendar | OFFICIAL: WMAP, B6, B7 | JARVIS | Assign a specific day/time during clarify | PARTIAL: A/HorizonsPane.kt:264-268 TrayStep.CALENDAR -> V2Statements.kt:27-28 sets due_at with due_kind = 'soft' (phone); creates a dated Task, never an Appointment or hard deadline |
| defer_to_next_actions | clarify | decide to do it as soon as possible | no date → next actions | OFFICIAL: WMAP, B6, B7 | JARVIS | Pick context and send straight to Next Actions | SUPPORTED: A/HorizonsPane.kt:259-263 TrayStep.CONTEXT -> V2Statements.kt:24-25 sets :Task:Want, fit (phone) |
| add_project | organize | put the outcome on the Projects list | outcome → active project | OFFICIAL: WMAP, B7 | BOTH | Jarvis: name and first step. Gemini: link area, check duplicates | SUPPORTED: C/V2Statements.kt:54 CLARIFY_PROJECT (phone; omits SERVES Area and code!); C/SkillParts.kt:137 SHAPE_FILE_PROJECT (Gemini) |
| attach_project_support | organize | keep notes and plans for a project | project → support store | OFFICIAL: WMAP, B7 | BOTH | Jarvis: add a note or link. Gemini: organise the material | SUPPORTED: A/ThumbPages.kt:168-180 addToFolder & A/ParaPane.kt:151-165 -> V2Statements.kt:78 ADD_NOTE (phone); SkillParts.kt:251 SHAPE_BATCH_NOTES (Gemini) |
| group_projects | organize | sub-lists such as personal, work, delegated | flat list → grouped | OFFICIAL: B7 | GEMINI | Sub-list grouping by Area/status/focus needs structural view | PARTIAL: Grouping by Area (SERVES) and focus exists in data (LivingV2.kt:211-226, ThumbPages.kt:161-165), no custom sub-lists like "delegated" or user-defined project groups |
| link_item_to_project | organize | tie an action or reminder to its project | separate → linked | DERIVED: tool choice | BOTH | Jarvis: link when the project is named. Gemini: re-home unclear ones | SUPPORTED: C/V2Statements.kt:60 MERGE (t)-[:IN]->(p) & A/ItemFlow.kt:216 addProjectNextAction (phone); SkillParts.kt:177 SHAPE_MOVE_HOME & :379 SHAPE_APPLY_REORG_ADD_TASK (Gemini) |
| add_next_action | organize | put the step on a context list | next action → listed | OFFICIAL: B7 | JARVIS | Quick add to a context list | SUPPORTED: A/HorizonsPane.kt:259-263 TrayStep.CONTEXT & A/ItemFlow.kt:216 addProjectNextAction (phone); SkillParts.kt:133 SHAPE_FILE_TASK (Gemini) |
| add_agenda_item | organize | note a point for a person or meeting | talk point → agenda | OFFICIAL: B7 | BOTH | Jarvis: add a point under a named person. Gemini: collect points from talks | NOT YET: No Agenda list, UI, or edge for person/meeting agenda; searched EngagePane.kt, LivingV2.kt, HardRules.kt, SkillParts.kt, Tools.kt |
| add_read_review_item | organize | put reading on Read/Review | to read → read/review | OFFICIAL: B7 | JARVIS | Put reading material on a Read/Review list | NOT YET: No Read/Review list/kind (URLs only go to catch-all Resource Saved Links & Watchlist in SkillParts.kt:100, not a GTD Read/Review action list); searched EngagePane.kt, HardRules.kt, SkillParts.kt |
| add_action_support | organize | keep the paper or file an action needs | action → support at hand | OFFICIAL: B7 | BOTH | Jarvis: attach note or link. Gemini: write longer notes | PARTIAL: No file storage (docs/SCHEMA.md:123 notes/links only); ADD_NOTE (V2Statements.kt:78) attaches to folders (Project/Area/Resource), not directly to a Task except body via Gemini SHAPE_EDIT_ITEM (SkillParts.kt:282) |
| add_calendar_entry | organize | time action, day action or day information | hard landscape item → calendar | OFFICIAL: WMAP, B7 | JARVIS | Direct phone add for appointments/day-specific actions; read-only for day_info | PARTIAL: Appointments direct: TieredWall.kt:109 DIRECT_CREATE_APPOINTMENT_STATEMENT & CalendarPane.kt:369 "+ Appt" (phone); **no UI or write shape to create :Note {kind: 'day_info'}** (LivingV2.kt:250 only reads it; HardRules.kt:135 omits day_info) |
| add_waiting_for | organize | log who, what, date | handed off → tracked | OFFICIAL: WMAP, B7 | JARVIS | Quickly record who/what/date when waiting | SUPPORTED: A/HorizonsPane.kt:275-282 TrayStep.WAITING, ItemFlow.kt:107-122 waitForItem, Tools.kt:38 WAITING_FOR (phone); SkillParts.kt:180 SHAPE_WAIT_FOR (Gemini, full/not core kernel) |
| add_someday_item | organize | add to someday/maybe or a themed sub-list | idea → parked | OFFICIAL: WMAP, B7 | JARVIS | One-tap park to Someday/Maybe; themed sub-lists missing | PARTIAL: Parks to horizon = 'future': HorizonsPane.kt:235, ThumbPages.kt:104, Tools.kt:41 FUTURE_LOG (phone); no themed Someday/Maybe sub-lists |
| file_reference_item | organize | label and file in under a minute | reference → retrievable | OFFICIAL: B4, B7 | BOTH | Jarvis: pick the bucket. Gemini: file into the folder | PARTIAL: A/HorizonsPane.kt:241-258 sets file_to (phone); SkillParts.kt:99-100 FILING_CONSOLIDATION & :251 SHAPE_BATCH_NOTES (Gemini); file_reference has no SHAPE_APPLY_REORG_* script and graph.v2 is missing from CORE_KERNEL_PART_IDS |
| create_reference_folder | organize | new labelled folder | new topic → folder | OFFICIAL: B4 | GEMINI | Creating new PARA Resource/Area folders needs whole-graph view to avoid sprawl | SUPPORTED: C/SkillParts.kt:140 SHAPE_FILE_RESOURCE (Gemini core kernel) and :144 SHAPE_FILE_AREA (Gemini core kernel) |
| purge_reference | setup | remove outdated reference | bloated → lean | OFFICIAL: B4, B7 | GEMINI | Deciding outdated reference belongs to whole-graph audit/archive | PARTIAL: No hard delete by design (archives instead): SkillParts.kt:276 SHAPE_END_AND_ARCHIVE (Gemini auditInstructions), ParaPane.kt:120-126 MoveSheet -> Archive (phone queued); no dedicated stale-reference purge UI |
| add_tickler_item | organize | place item in a future day or month | dated deferral → tickler | OFFICIAL: B7 | JARVIS | Set future trigger date on phone so item vanishes until morning | SUPPORTED: A/ThumbPages.kt:89-95 GtdChoicesSheet "tickler" & HorizonsPane.kt:269-274 -> V2Statements.kt:68 SET_PROPS / :20 CLARIFY_NODE (phone) |
| resurface_tickler | reflect | each day open today's folder into in-tray | date arrives → in-tray | OFFICIAL: B7 | JARVIS | Daily bring-forward into In-Tray when date arrives | PARTIAL: A/LivingV2.kt:237-243 shows due ticklers in In-Tray (phone). A clarified item that is tickled again is left out of the working-set inbox (C/local/WorkingSet.kt:343-349, clarified_at IS NULL); next-action list A/LivingPhoneData.kt:1231-1240 does not hide future ticklers |
| maintain_checklist | organize | create or update a reusable checklist | recurring steps → checklist | OFFICIAL: B7, B8 | BOTH | Jarvis: tick and reset. Gemini: write and revise | SUPPORTED: tick/reset A/EngagePane.kt:155-165 (phone); create/tick/reset shape.fileChecklist, checklistTick, checklistReset in core kernel C/GeminiSkill.kt:111-126 (Gemini). Phone cannot create or edit lines |
| move_item_between_lists | organize | re-bucket an item when it changes | wrong list → right list | DERIVED: B7, B8 | JARVIS | Quick re-bucket between Next, Waiting, Calendar, Tickler, Someday | SUPPORTED: A/ThumbPages.kt:82-114 GtdChoicesSheet & ItemFlow.kt:100-192 (phone) |
| create_context_list | setup | add a new context | recurring tool or place → context | OFFICIAL: B7 | JARVIS | Add custom @context list | NOT YET: context list is fixed: A/LivingV2.kt:96,148; voice field write allows only desk/home/calls/anywhere C/TieredWall.kt:41; no create control |
| remove_context_list | setup | drop or merge a context | unused context → removed | OFFICIAL: B7 | JARVIS | Drop or merge an unused context | NOT YET: Hardcoded allowlist HardRules.kt:87, TieredWall.kt:41; searched EngagePane.kt, LivingSettingsSheet.kt, SkillParts.kt, Tools.kt |
| rename_item | organize | rewrite wording of a project or action | vague → clear | DERIVED: B7, B12 | BOTH | Jarvis: typo or clear new words. Gemini: sharpen wording | PARTIAL: Gemini: SkillParts.kt:282 SHAPE_EDIT_ITEM (Gemini); ReorgRequest.Op.RENAME exists (ReorgRequest.kt:29,54 scripted = false), Overlay.kt:320 handles it, **no phone UI exposes rename** (ItemFlow.kt has no title editor) |
| promote_action_to_project | clarify | action turns out to need more steps | action → project + next action | OFFICIAL: B6, B7 | BOTH | Jarvis: make it a project from a stated outcome. Gemini: shape outcome and steps | PARTIAL: In-Tray: HorizonsPane.kt:283-294 -> V2Statements.kt:54 CLARIFY_PROJECT (phone); Gemini: SkillParts.kt:270 SHAPE_CONVERT_WANT t2p & :354 SHAPE_APPLY_REORG_CONVERT (auditInstructions, not core kernel); **no phone button on ItemPane to promote a Task to a Project** |
| split_project | organize | break a big project into smaller ones | sprawl → several projects | OFFICIAL: B7, B10 | GEMINI | Breaking a sprawling project into multiple outcomes needs judgement | NOT YET: No split-project shape, op, or UI; searched SkillParts.kt, GeminiSkill.kt, ReorgRequest.kt, ThumbPages.kt, ItemFlow.kt |
| complete_next_action | engage | mark an action done | open → done | OFFICIAL: WRC, B8 | JARVIS | One-tap tick to mark done | SUPPORTED: A/EngagePane.kt:127,132, CalendarPane.kt:434,450, ItemFlow.kt:94, Tools.kt:18 MARK (phone); SkillParts.kt:183 SHAPE_RESULT (Gemini) |
| define_following_action | engage | record the next step after finishing one | project without step → step | OFFICIAL: B8, B10 | BOTH | Jarvis: ask and record the next step. Gemini: suggest it | PARTIAL: Manual add on ItemPane: ItemFlow.kt:204-220 addProjectNextAction (phone), ThumbPages.kt:155,187 + Next action captures to In-Tray; **no prompt on completing a project's last action** (LivingShell.kt:142-155) |
| delete_next_action | reflect | drop an action without doing it | stale → removed | DERIVED: B8 | JARVIS | Drop a stale action with confirmation | PARTIAL: only dated items: A/CalendarPane.kt:510 ConfirmDropDeadlineSheet (phone); shape.endWant only in full skill (Gemini). No Drop on the item screen (A/ItemFlow.kt:93-104) or A/ThumbPages.kt:82-114 |
| renegotiate_commitment | reflect | change terms or date of an agreement | not feasible → new terms | OFFICIAL: B11 | BOTH | Jarvis: change the date. Gemini: help with the new terms (you tell the person) | PARTIAL: Date change on phone: CalendarPane.kt:495-507 DeadlineNewDateSheet & ItemFlow.kt:162-192 (phone); SkillParts.kt:279 SHAPE_MOVE_TIME (Gemini); external renegotiation is manual |
| reschedule_calendar_entry | organize | move to a new date or time | entry → moved entry | OFFICIAL: B7 | JARVIS | Direct move of appointment date/time on phone or voice | SUPPORTED: A/CalendarPane.kt:417,535-551 -> TieredWall.kt:144 DIRECT_MOVE_APPOINTMENT_STATEMENT & Tools.kt:85 MOVE_APPOINTMENT (phone) |
| remove_calendar_entry | organize | cancel or delete an entry | invalid → removed | OFFICIAL: B7 | JARVIS | Direct cancel of appointment with confirmation | SUPPORTED: A/CalendarPane.kt:522-533 -> TieredWall.kt:170 DIRECT_CANCEL_APPOINTMENT_STATEMENT (phone) |
| close_past_calendar_entry | reflect | reconcile a past event and capture follow-ups | past entry → follow-ups captured | DERIVED: WRC, B8 | BOTH | Jarvis: list past events and capture. Gemini: draw out follow-ups | PARTIAL: Review step lists past 14 days with capture button: ReviewStepper.kt:44,168-190 CalendarStep(host, -14..-1) (phone); **no per-event "reconciled/closed" mark** and CalendarPane.kt:166 blocks selecting past days |
| receive_waiting_for | reflect | check off what arrived | pending → received | OFFICIAL: WRC, B8 | JARVIS | Check off arrived item as done | SUPPORTED: A/ReviewFlow.kt:150 "Received" & ItemFlow.kt:94 "Done" (phone) |
| follow_up_waiting_for | reflect | record or send a nudge | overdue → follow-up action | OFFICIAL: WRC, B8 | BOTH | Jarvis: remind and log the nudge. Gemini: draft the message | PARTIAL: EngagePane.kt:151 "Follow up" opens ItemFlow.kt:93-122 (phone), SkillParts.kt:583 Q_WAITING (Gemini audit only); **no nudge send or "nudged on <date>" log** |
| update_waiting_for | reflect | note partial news or new date | pending → updated | DERIVED: B7, B8 | JARVIS | Update partial news or follow-up date on existing Waiting For | PARTIAL: Can change waiting_on + wake_at via ItemFlow.kt:107-122 waitForItem (phone); **cannot append partial-news notes from phone** (Gemini SHAPE_EDIT_ITEM SkillParts.kt:282) |
| take_back_delegated_item | organize | waiting-for becomes my own action | waiting → next action | DERIVED: B7, B8 | JARVIS | Convert Waiting For back into own active Next Action | SUPPORTED: A/ItemFlow.kt:98 "Resume" -> resumeItem (phone); SkillParts.kt:351 SHAPE_APPLY_REORG_PAUSE handles paused only — **check:** no dedicated Gemini resume from external waiting_on except SHAPE_RESULT/edit |
| go_through_agenda | engage | raise the points with the person | meeting → items discussed | OFFICIAL: B7, B9 | BOTH | Jarvis: show the points. Gemini: turn the talk into actions | NOT YET: No Agenda list/view; searched EngagePane.kt, ReviewStepper.kt, LivingV2.kt, SkillParts.kt |
| clear_agenda_item | engage | check off a discussed point | discussed → cleared | OFFICIAL: B7 | JARVIS | Check off a discussed agenda point | NOT YET: No Agenda list/item; searched EngagePane.kt, LivingV2.kt, SkillParts.kt |
| complete_project | reflect | outcome met; take off list, file or trash support | outcome met → closed | OFFICIAL: WRC, B7, B8 | BOTH | Jarvis: mark done. Gemini: extract notes and archive | PARTIAL: Phone UI: ParaPane.kt:191-212 ExtractSheet -> LivingV2.kt:273 complete_extract (phone queued), ItemFlow.kt:94 "Done" (phone); Gemini complete_extract prose only in graph.v2 (SkillParts.kt:91), omitted from CORE_KERNEL_PART_IDS, no SHAPE_APPLY_REORG_* script |
| delete_project | reflect | drop an abandoned project and its actions | abandoned → removed | DERIVED: B8 | GEMINI | Abandoning a project and cascading its actions needs preview & safety | PARTIAL: Gemini: SkillParts.kt:276 SHAPE_END_AND_ARCHIVE & :348 SHAPE_APPLY_REORG_END (auditInstructions, not core kernel); ReorgRequest.Op.TERMINATE (ReorgRequest.kt:24); **no Delete/Abandon button on ProjectsPane or ItemPane** |
| deactivate_project | reflect | move project to someday/maybe or on hold | active → parked | OFFICIAL: B7, B8 | BOTH | Jarvis: park on request. Gemini: help choose what to park | PARTIAL: ItemFlow.kt:101,123-131 "Pause" & ItemFlow.kt:151 horizon "future" (phone); SkillParts.kt:273 SHAPE_PAUSE_RESUME (Gemini audit); ParaPane -> Archive goes through complete_extract (ParaPane.kt:123) |
| activate_someday_item | reflect | make a parked item a project or action | parked → active | OFFICIAL: WRC, B8 | JARVIS | Promote Someday/Maybe back to active/week/project | SUPPORTED: A/ThumbPages.kt:206 opens ItemFlow.kt:151 Horizon chips & ReviewFlow.kt:184-185 "+ Active" / "→ Week" (phone) |
| delete_someday_item | reflect | remove an idea no longer wanted | stale idea → removed | OFFICIAL: WRC, B8 | JARVIS | Drop stale Someday idea | PARTIAL: Gemini: SkillParts.kt:257 SHAPE_END_WANT / :276 SHAPE_END_AND_ARCHIVE (not core kernel); **no Delete/Drop button on SomedayPane or ItemPane** (ThumbPages.kt:197-213, ItemFlow.kt:93-104) |
| record_project_lessons | reflect | keep reusable learning from a finished project | finished → checklist or reference | DERIVED: B7, B10 | GEMINI | Extracting reusable learning into lesson Note/Checklist needs reflection | PARTIAL: Gemini creates Note {kind:'lesson'} / 'checklist' via SkillParts.kt:251 SHAPE_BATCH_NOTES & :156 SHAPE_FILE_CHECKLIST (Gemini); ExtractSheet (ParaPane.kt:191-212) promotes existing notes only, cannot write a new lesson on close |
| retrieve_reference | engage | look up stored information | need info → found | OFFICIAL: B4, B7 | BOTH | Jarvis: search. Gemini: read across and summarise | SUPPORTED: A/LivingSearchPane.kt:59-61 host.reads.search & ParaPane.kt:43-170 (phone); SkillParts.kt:101,533 FILING_CONSOLIDATION / Q_RECALL (Gemini jarvis-ledger / full skill) |
| retrieve_project_support | engage | open a project's notes and plans | working → notes read | OFFICIAL: B7, B10 | BOTH | Jarvis: open the folder. Gemini: summarise it | SUPPORTED: A/ParaPane.kt:140-150 FolderSheet & LivingV2.kt:202 folderItems (phone); SkillParts.kt:587 Q_PARA_ALL (Gemini audit/ledger) |
| process_read_review_item | engage | read it, capture follow-ups, file or trash | unread → read and cleared | OFFICIAL: B6, B7 | BOTH | Jarvis: mark read and capture. Gemini: pull out actions | NOT YET: No Read/Review list or dedicated flow; searched EngagePane.kt, LivingV2.kt, SkillParts.kt |
| complete_incubated_item | reflect | close a tickler or someday item in place (software shortcut) | parked → done | DERIVED: not standard | JARVIS | Software shortcut to tick a Tickler or Someday item done in place | SUPPORTED: A/ItemFlow.kt:94 "Done" works on any non-archived Want including horizon == 'future' or ticklerDate (phone) |
| review_calendar_daily | reflect | look at the calendar first each day | day start → fixed commitments known | OFFICIAL: B8 | JARVIS | Calendar opens with today's appointments, deadlines, gaps | SUPPORTED: A/CalendarPane.kt:149-478 CalendarPane Day view (phone) |
| review_next_actions_daily | reflect | then scan action lists | calendar seen → options known | OFFICIAL: B8 | JARVIS | Scan Next Actions by context | SUPPORTED: A/EngagePane.kt:103-142 EngageView.NEXT (phone) |
| wr_collect_loose_papers | weekly_review | step 1 gather loose material into in-tray | loose → in-tray | OFFICIAL: WRC | JARVIS | Physical gathering of loose desk papers | NOT YET: Real-world physical step; **skipped in ReviewStepper.kt:41-53 (starts at Mind sweep, no loose-papers checklist step)** |
| wr_get_in_to_zero | weekly_review | step 2 process all notes, voicemail, email | backlog → empty | OFFICIAL: WRC | JARVIS | Step 2: verify In-Tray count and launch Clarify | SUPPORTED: A/ReviewStepper.kt:43,156-165 InTrayStep -> LivingRoute.InTray (phone) |
| wr_empty_head | weekly_review | step 3 write and process uncaptured things | in head → clarified | OFFICIAL: WRC | JARVIS | Step 3: run Mind sweep with prompts into In-Tray | SUPPORTED: A/ReviewStepper.kt:42,136-153 CaptureStep(..., sweep = true) (phone) |
| wr_review_action_lists | weekly_review | step 4 mark done, find further steps | stale → current | OFFICIAL: WRC | JARVIS | Step 4: scan Next Actions by context, swipe done or re-bucket | SUPPORTED: A/ReviewStepper.kt:46,193-212 NextActionsStep (phone) |
| wr_review_past_calendar | weekly_review | step 5 pull leftovers from past calendar | past → captured | OFFICIAL: WRC | JARVIS | Step 5: inspect past 14 days and capture follow-ups | SUPPORTED: A/ReviewStepper.kt:44,168-190 CalendarStep(host, -14..-1) (phone) |
| wr_review_upcoming_calendar | weekly_review | step 6 capture preparation actions | future → actions | OFFICIAL: WRC | JARVIS | Step 6: inspect next 28 days and capture prep actions | SUPPORTED: A/ReviewStepper.kt:45,168-190 CalendarStep(host, 0..27) (phone) |
| wr_review_waiting_for | weekly_review | step 7 follow up and check off | unchecked → current | OFFICIAL: WRC | JARVIS | Step 7: scan Waiting For list and open items to follow up | SUPPORTED: A/ReviewStepper.kt:47,215-226 WaitingStep (phone) |
| wr_review_projects | weekly_review | step 8 each project and goal has a current action; browse support | stale → anchored | OFFICIAL: WRC | BOTH | Jarvis: list and flag stalled. Gemini: find steps for stalled ones | PARTIAL: A/ReviewStepper.kt:48,99 ProjectsPane(embedded = true) (phone); **stalled check in LivingV2.kt:223 misses repeating appointments**, and + Next action sends to In-Tray (ThumbPages.kt:187) rather than adding straight to the project |
| wr_review_checklists | weekly_review | step 9 use checklists as triggers | triggers unchecked → actions | OFFICIAL: WRC | JARVIS | Step 9: use checklists as triggers | PARTIAL: A/ReviewStepper.kt:50,257-265 ChecklistsStep lists titles only; tapping jumps away to Screens.LISTS ("Checklists") rather than viewing inline |
| wr_review_someday | weekly_review | step 10 activate or delete | dormant → refreshed | OFFICIAL: WRC | JARVIS | Step 10: review Someday/Maybe to activate or delete | PARTIAL: A/ReviewStepper.kt:51,102 SomedayPane(embedded = true) (phone); can activate via ItemPane, **cannot delete directly** |
| wr_be_creative | weekly_review | step 11 add new bold ideas | none → new ideas captured | OFFICIAL: WRC | BOTH | Jarvis: capture ideas. Gemini: brainstorm with you | SUPPORTED: A/ReviewStepper.kt:52,268-279 FinishStep (CaptureStep + startPlanWeek) (phone); SkillParts.kt:342 SHAPE_REVIEW (Gemini full skill) |
| review_areas | horizons | check areas of focus (H2) | unreviewed → new or dropped projects | OFFICIAL: H6, B8, B9 | BOTH | Jarvis: show and stamp reviewed. Gemini: judge standards and gaps | SUPPORTED: A/ReviewStepper.kt:49,229-254 AreasStep -> markAreaReviewed (TieredWall.kt:86) & HorizonsPane.kt:105-113 (phone) |
| review_goals | horizons | check 1-2 year goals (H3) | stale → aligned | OFFICIAL: H6, B8, B9 | BOTH | Jarvis: show. Gemini: run the reflection | PARTIAL: A/HorizonsPane.kt:90-104 shows/edits single level = 3 Note body (phone); no review timestamp or structured goals list; SkillParts.kt:89 graph.v2 omitted from CORE_KERNEL_PART_IDS |
| review_vision | horizons | check 3-5 year vision (H4) | fuzzy → refreshed | OFFICIAL: H6, B8, B9 | BOTH | Jarvis: show. Gemini: run the reflection | PARTIAL: A/HorizonsPane.kt:90-104 shows/edits single level = 4 Note body (phone); no review timestamp; graph.v2 omitted from CORE_KERNEL_PART_IDS |
| review_purpose | horizons | check purpose and principles (H5) | unexamined → clear | OFFICIAL: H6, B8, B9 | BOTH | Jarvis: show. Gemini: run the reflection | PARTIAL: A/HorizonsPane.kt:90-104 shows/edits single level = 5 Note body (phone); no review timestamp; principles are separate Note {kind:'principle'} not shown there |
| define_horizons | horizons | write down H1-H5 | implicit → written | OFFICIAL: H6, B9 | BOTH | Jarvis: store the text. Gemini: draw it out in conversation | SUPPORTED: A/HorizonsPane.kt:90-128 H5-H3 via V2Statements.kt:86 SET_HORIZON, H2 Areas, H1 Projects (phone) |
| align_horizons | horizons | check projects and actions serve higher levels | disconnected → aligned | OFFICIAL: H6, B9 | GEMINI | Checking projects/actions serve higher horizons needs synthesis | PARTIAL: Projects link SERVES Area (SkillParts.kt:137); H3-H5 have **no upward links from Projects** (V2Statements.kt:86 is a lone Note, Catalogue.kt:112 advances_ids hardcoded []) |
| record_area | horizons | add an area of focus | new role → listed | OFFICIAL: H6, B9 | GEMINI | Add a new H2 Area with standard & charter | SUPPORTED: C/SkillParts.kt:144 SHAPE_FILE_AREA (Gemini core kernel & ledger) |
| record_goal | horizons | add a goal | new target → listed | OFFICIAL: H6, B9 | BOTH | Jarvis: store a stated goal. Gemini: shape a vague one | PARTIAL: Free-text append into single level = 3 Note via HorizonsPane.kt:90-104 -> V2Statements.kt:86 SET_HORIZON (phone); no individual Goal entity (retired in Contract / ADR-003) |
| record_vision | horizons | add a vision element | new picture → written | OFFICIAL: H6, B9 | BOTH | Jarvis: store it. Gemini: shape it | PARTIAL: Free-text append into single level = 4 Note via HorizonsPane.kt:90-104 -> V2Statements.kt:86 SET_HORIZON (phone) |
| record_purpose_principle | horizons | add purpose or principle | new value → written | OFFICIAL: H6, B9 | BOTH | Jarvis: store it. Gemini: shape it | PARTIAL: H5 text via HorizonsPane.kt:90-104 -> V2Statements.kt:86 SET_HORIZON (phone); individual Note {kind:'principle'} via SkillParts.kt:251 SHAPE_BATCH_NOTES (Gemini full skill only) |
| retire_horizon_item | horizons | remove an area, goal, vision or principle that no longer applies | outdated → retired | DERIVED: B8 | GEMINI | Retiring an Area/goal/vision/principle needs impact preview & archiving | PARTIAL: Areas can be archived/merged (SkillParts.kt:360 SHAPE_APPLY_REORG_AREA, ParaPane.kt:120 MoveSheet); H3-H5 only overwrite text (V2Statements.kt:86), no archive history |
| filter_by_context | engage | keep what can be done here | all actions → possible here | OFFICIAL: B9 | JARVIS | Filter Next Actions by @context chip | SUPPORTED: A/EngagePane.kt:111-121 context chip row & D/NowPicker.kt:144 gtdMatches (phone) |
| filter_by_time | engage | keep what fits the time | possible → fits time | OFFICIAL: B9 | JARVIS | Filter Next Actions by minutes available | PARTIAL: UI filter exists (EngagePane.kt:184, maxMinutes keeps null items); **no phone UI or Gemini write shape sets Task.minutes** (read-only in Catalogue.kt:139) |
| filter_by_energy | engage | keep what fits energy | fits time → fits energy | OFFICIAL: B9 | JARVIS | Filter Next Actions by energy level | PARTIAL: UI filter exists (EngagePane.kt:186, energy keeps null items); **no phone UI or Gemini write shape sets Task.energy** (read-only in Catalogue.kt:139) |
| choose_by_priority | engage | pick the best one | options → one chosen | OFFICIAL: B9 | JARVIS | Highlight/filter high-priority options | PARTIAL: UI filter highOnly (priority >= 2) exists (EngagePane.kt:39,188) and NowPicker.kt:262 sorts by criticality; **no phone UI edits criticality** (Gemini SHAPE_FILE_PROJECT only sets it at create, SkillParts.kt:137) |
| do_predefined_work | engage | do what is already on calendar and lists | chosen → advanced | OFFICIAL: B9 | JARVIS | Human executes chosen action; app marks done | SUPPORTED: A/EngagePane.kt:127,132 & CalendarPane.kt:434,450 tick done (phone); execution itself is real-world |
| handle_unplanned_work | engage | take on what shows up, or capture it | interruption → handled or captured | OFFICIAL: B9 | JARVIS | Capture interruptions immediately without derailing current list | SUPPORTED: A/CaptureSheet.kt:31 CaptureSheet & Tools.kt:16 QUICK_CAPTURE (phone) |
| define_work_session | engage | spend time clarifying and organizing | raw → defined work | OFFICIAL: P2, B9 | JARVIS | Dedicated clarify/organize mode separated from doing | SUPPORTED: A/LivingShell.kt:219 orb "Clarify" -> In-Tray; A/HorizonsPane.kt:157 InTrayPane (phone) |
| plan_purpose_principles | natural_planning | why and boundaries | new project → purpose clear | OFFICIAL: B3 | GEMINI | Natural Planning Model step 1 needs open-ended thinking/conversation | NOT YET: No Natural Planning Model prompt, flow, or fields; searched SkillParts.kt, GeminiSkill.kt, Tools.kt, HorizonsPane.kt, ItemFlow.kt |
| plan_outcome_vision | natural_planning | picture success | purpose → success picture | OFFICIAL: B3 | GEMINI | NPM step 2 needs visioning dialogue | NOT YET: No NPM outcome-visioning step; SHAPE_FILE_PROJECT only stores one outcome line (SkillParts.kt:137); searched SkillParts.kt, GeminiSkill.kt, Tools.kt |
| plan_brainstorm | natural_planning | ideas without judgement | vision → idea pool | OFFICIAL: B3 | GEMINI | NPM step 3 needs judgement-free idea pool | NOT YET: No brainstorming flow/storage; searched SkillParts.kt, GeminiSkill.kt, Tools.kt, ParaPane.kt |
| plan_organize | natural_planning | parts, order, priority | idea pool → plan | OFFICIAL: B3 | GEMINI | NPM step 4 sequences components/dependencies/priorities | NOT YET: Only DEPENDS_ON edge exists in schema (SkillParts.kt:79), no NPM organize flow or dependency-editing UI; searched SkillParts.kt, GeminiSkill.kt, ItemFlow.kt |
| plan_next_actions | natural_planning | next step for each moving part | plan → actions listed | OFFICIAL: B3 | GEMINI | NPM step 5 derives next step for each moving part | NOT YET: No NPM step; SkillParts.kt:497 (ASK_AUDIT) only fixes stalled projects with 1 task; searched SkillParts.kt, GeminiSkill.kt, Tools.kt |
| plan_lightweight | natural_planning | quick back-of-envelope plan | project → enough plan | OFFICIAL: B10 | BOTH | Jarvis: outcome plus first step. Gemini: sketch the plan if unclear | PARTIAL: Phone In-Tray captures outcome + 1 step (HorizonsPane.kt:283-294 -> V2Statements.kt:54); no optional scratch-plan note created inline during clarify |

## Rules

| Rule | Source | Mark |
|---|---|---|
| Capture everything that has your attention, into as few tools as practical | WHAT, B5 | OFFICIAL |
| Empty in-trays regularly; they are not storage | B5, IZ, WRC | OFFICIAL |
| Clarify top item first, one at a time, nothing goes back into "in" | B6 | OFFICIAL |
| Processing is deciding, not doing (except under 2 minutes) | P2 | OFFICIAL |
| Two-minute rule: under 2 minutes, do it now | WMAP, P2 | OFFICIAL |
| Next action is physical and visible | P2, B12 | OFFICIAL |
| More than one step = a project | WHAT, H6 | OFFICIAL |
| Next Actions hold only what can be chosen now; later sequential steps stay in the plan | P2 (David Allen Company coach, in comments), B7 | OFFICIAL |
| Hard landscape: calendar holds only time actions, day actions, day information | B7 | OFFICIAL |
| No daily to-do list on the calendar | B7 | OFFICIAL |
| Lists by context, not ABC priority codes | B7 | OFFICIAL |
| Waiting For records what, who, date | B7 | OFFICIAL |
| Reference filing takes under a minute | B4 | OFFICIAL |
| Tickler is opened daily and its items go back into the in-tray | B7 | OFFICIAL |
| Every project has at least one current action item (checked in the Weekly Review) | WRC | OFFICIAL |
| "Stalled = 0 next actions AND 0 waiting-for AND 0 upcoming calendar events" | the app's / auditor's formula; not found in any source opened. A tickler date or agenda point can also hold a project | DERIVED |
| No limit on the number of projects; most people have 30 to 100 | H6 (number); no-cap reading B7 | OFFICIAL number, DERIVED "no cap" |
| Weekly Review, all three parts: get clear, get current, get creative | WRC | OFFICIAL |
| If too big for one sitting, split the review across two days | IZ | OFFICIAL |
| Engage by context, then time, then energy, then priority | B9 | OFFICIAL |
| Three kinds of work: predefined, unplanned, defining | IZ, B9 | OFFICIAL |
| Natural planning order: purpose, vision, brainstorm, organise, next actions; plan only as much as needed | B3, B10 | OFFICIAL |

## Where the code breaks or bends a rule

| Finding | Evidence |
|---|---|
| Stalled rule is computed differently in different places: the phone list and voice check calendar and waiting; others check only open tasks | with calendar: A/LivingV2.kt:218-223, S/memory/NowActionUseCase.kt:638-647; without: S/memory/AreaHealth.kt:99, D/HardRules.kt:79 |
| The calendar check misses repeating appointments whose first start is past | A/LivingV2.kt:218 (startsMs > now) |
| 8-project cap is applied to ACTIVE projects and tells the user to archive the rest (GTD does not cap) | C/Methodology.kt:197-198, C/SkillParts.kt:137,442,497,591, D/HardRules.kt:14 |
| Generic snooze is still wired | A/ItemSheet.kt:166, A/LivingShell.kt:125 |
| Future ticklers not hidden from the main next-action list | A/LivingPhoneData.kt:1231-1240 |
| In-Tray "Calendar" makes a task with a soft due date, not an appointment or firm date | C/V2Statements.kt:27-28 |
| Soft-dated tasks show on the calendar; undated "today" picks are placed in day bands | A/CalendarPane.kt:440-448, A/DayPlanFlow.kt:218-232 |
| Contexts fixed in code; "errands" offered on screen but refused by the voice field write | A/LivingV2.kt:96,148 vs C/TieredWall.kt:41 |
| Weekly review has no "collect loose papers" step and adds an Areas step | A/ReviewStepper.kt:41-53 |

## Docs that disagree with code (reported by agy, not all re-checked)
- docs/low-level/12-handover.md says "Nothing is built"; A/HandoverPane.kt:266 already uses a GeminiHandoverSession (checked).
- docs/low-level/16-outbox.md still lists four faults as open although it says the steps are built.
- docs/ARCHITECTURE.md and BEHAVIOR_SPEC.md: old version numbers, "Calendar opens first", retired screens.
- docs/ui-design/requirements.md describes dock and strip that BARE hides, and "any number" of contexts.
- docs/SCHEMA.md: Note kinds day_info and horizon missing from the main list; minutes and energy listed with no write path.

## NOT YET (18)
- choose_list_manager: pick the paper or digital list tool
- sweep_physical_environment: put every loose physical item into in-tray
- capture_physical_item: drop paper or object into in-tray
- consolidate_capture_tools: drop an unneeded inbox
- add_agenda_item: note a point for a person or meeting
- add_read_review_item: put reading on Read/Review
- create_context_list: add a new context
- remove_context_list: drop or merge a context
- split_project: break a big project into smaller ones
- go_through_agenda: raise the points with the person
- clear_agenda_item: check off a discussed point
- process_read_review_item: read it, capture follow-ups, file or trash
- wr_collect_loose_papers: step 1 gather loose material into in-tray
- plan_purpose_principles: why and boundaries
- plan_outcome_vision: picture success
- plan_brainstorm: ideas without judgement
- plan_organize: parts, order, priority
- plan_next_actions: next step for each moving part

Of these, sweep_physical_environment, capture_physical_item, consolidate_capture_tools, choose_list_manager and wr_collect_loose_papers are real-world acts; at most the app can remind you.
The real feature gaps: agendas, read/review, own contexts, split a project, natural planning (5 steps).

## PARTIAL (43)
set_up_workspace, set_up_reference_files, date_capture_note, capture_message, decline_commitment, file_as_reference, delegate_action, defer_to_calendar, group_projects, add_action_support, add_calendar_entry, add_someday_item, file_reference_item, purge_reference, resurface_tickler, rename_item, promote_action_to_project, define_following_action, delete_next_action, renegotiate_commitment, close_past_calendar_entry, follow_up_waiting_for, update_waiting_for, complete_project, delete_project, deactivate_project, delete_someday_item, record_project_lessons, wr_review_projects, wr_review_checklists, wr_review_someday, review_goals, review_vision, review_purpose, align_horizons, record_goal, record_vision, record_purpose_principle, retire_horizon_item, filter_by_time, filter_by_energy, choose_by_priority, plan_lightweight

## Not part of GTD (the app does these; keep them out of the GTD domain)
- PARA buckets, single home, Archive, complete-and-extract (PARA rules: ask the methods agent). A/ParaPane.kt
- BuJo horizons today/week/month/future and push-back counting. D/HardRules.kt:84
- Day-time bands and day planning; day mode office/WFH/weekend. A/DayPlanFlow.kt, C/TieredWall.kt:67
- Routines and habit windows. C/local/WorkingSet.kt
- Eisenhower criticality. C/SkillParts.kt:444
- WOOP obstacles, protocols, experiments; boundary overrun. C/GeminiSkill.kt:179-235
- Journal and mood. A/JournalFlow.kt
- Area health lights. S/memory/AreaHealth.kt
- 8-focus coaching guideline and focus star. A/HorizonsPane.kt:115
- Coach nudges, quiet windows, personas. C/GeminiSkill.kt
- Outbox review and sync queue. A/HandoverPane.kt, D/HardRules.kt
- Stuck card and NowPicker ranking. C/Stuck.kt, D/NowPicker.kt

## Open questions for the owner
1. Which skill text is the real one, core kernel or full? Both are offered (app GeminiSetupScreens.kt:73-74, SetupScreen.kt:265). It decides whether waiting-for, drop and review paths work in Gemini.
2. Should the 8 cap count only focused projects, never active ones?
3. Do you want Agendas and Read/Review lists?
4. Own contexts (any name), or keep the fixed set?
5. Calendar: only appointments, firm dates and day information, or also soft-dated tasks?
6. One stalled rule in the domain: should a tickler date or agenda point also count as holding a project?
7. Should the phone get rename, drop/delete and make-it-a-project on the item screen?
8. Natural planning: a Gemini-only guided talk, or also stored project plan fields?
9. Real-world acts (paper sweep, desk setup): list them in the domain as "you do, Jarvis reminds", or leave out? That needs a third performer value (USER).
