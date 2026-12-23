# Voice coach: what voice does for every PARA and GTD action

Written 2026-12-23 by the voice coach architect. Design only: nothing here is built, and nothing was run or tried on a phone.
Action lists: [PARA](../para/actions.md) (36), [GTD](../gtd/actions.md) (110). Same names, so they can become code identifiers.

## Read this first: how voice works today

1. **Direct voice tools** act inside a live talk (`Tools.kt:16-107`).
2. **Everything structural** (rename, move, pause, end, merge, convert) has no voice tool. It is reached only through a long chain:
   `consult_mind` → `CaptureUseCase.kt:166` → `Memory.editFirst` (`Memory.kt:771`) → edit lane `reorganise` (`EditLane.kt`) →
   `NavigationUseCase.kt:72-99`. A second model has to choose it, and the request it gets says "nothing is saved during a talk"
   (`Whisper.kt:34-42`). Treat it as unreliable.
3. **Voice writes are mostly not held for review.** `set_item_field`, `set_horizon` (no time band) and `move_appointment` write straight to
   the database. `mark`, `remind` and `postpone` are sent without a review step. Only a finished talk whose changes are all the background
   mind's proposals is held (`OutboxReview.planHold`). The [outbox page](../low-level/16-outbox.md) says "voice guesses always go through
   review": the code does not do that yet.

### Faults found while checking (read from code, not tried)

| Fault | Where |
|---|---|
| `waiting_for` add becomes an inbox note with no target, not a Waiting For item; no date | `NowActionUseCase.kt:277-292` |
| `future_log` add only queues the words; no Someday item appears from it | `NowActionUseCase.kt:295-307` |
| `block_item` passes the spoken words as the item id | `Tools.kt` BLOCK_ITEM branch, `NowActionUseCase.kt:113` |
| Item matching takes the **first** title that contains the words, with no "which one?" (appointments do ask) | `NowActionUseCase.kt:150-188`, `LivingWorldUseCase.kt:496-505` |
| `set_item_field` matches the same way and, with no match, falls back to the item Jarvis last raised | `VoiceEditUseCase.kt` `voiceSetItemField` |
| `reorganise` queues at once, including ending a project, with no second yes | `NavigationUseCase.kt:66-98` |
| `reorganise` move only finds an Area as destination | `NavigationUseCase.kt` `area()` |
| Stalled rule differs: planning candidates counts open tasks only | `NowActionUseCase.kt:572` vs `:639-647` |
| A private fact can be read back without a headphone check in the question path (`includePrivate = true`) | `VoiceToolsUseCase.kt:333-369` |
| `save_journal` offers `vault`, which is then refused for voice | `Tools.kt:77`, `JournalUseCase.kt:81` |

## How to read the tables

- **Voice**: can voice support it in principle. **Y** yes, **P** partly (needs a screen or hands for part), **N** screen or physical act.
- **Today**: **yes**, **part**, **no**, with the path. Talking it over through `hand_to_gemini` is possible for anything and counts as **no**.
  Paths: `QC` quick_capture, `MARK` mark, `REM` remind, `PP` postpone / cancel_reminder, `NA` next_actions, `WF` waiting_for,
  `FL` future_log, `HZ` set_horizon, `FIELD` set_item_field, `APPT` move_appointment, `PLAN` planning_candidates / readiness_check,
  `ASK` consult_mind question, `RE` the indirect reorganise chain above, `SHOW` show_screen (opens a screen only), `RANT` set_rant_mode,
  `HAND` hand_to_gemini, `J` save_journal.
- **Who**: **J** Jarvis on the phone, **G** hand over to Gemini, **B** both, **U** you (Jarvis only reminds). **†** differs from the chart.
- **OK**: **–** none, **yes** spoken yes after Jarvis repeats it, **tap** a tap on screen (approving it in review counts).

## PARA actions (36)

| name | voice | today | who | split and hand-over moment | you say | OK |
|---|---|---|---|---|---|---|
| set_up_para | P | no | G | hand over at once; approve the plan on screen | "Give me a clean PARA start" | tap |
| capture_item | Y | yes `QC` | J | | "Note this: ask the plumber about the leak" | – |
| file_item | Y | no | B | J when you name an existing folder; G when unclear or new folder | "File that under Home" | yes |
| discard_item | Y | part `RE`, existing items only; not a raw tray entry | J | | "Throw away the printer note" | yes |
| delete_permanently | P | no | G | ask by voice, erase only on screen | "Delete that note for good" | tap |
| move_item | Y | part `RE`, to an Area only | B | J: one named item to a named folder; G: unclear, or many | "Move the grout note to Kitchen" | yes |
| rename_entry | Y | part `RE`; goes to Gemini as words | J | Jarvis reads the new title back | "Rename Tax 24 to Taxes 2024" | yes |
| create_project | Y | no | B | J: outcome stated; G: fuzzy, or possible duplicate | "New project: renew passport" | yes |
| create_area | P | no | G | Jarvis keeps the words, then hands over | "Add an area for my parents' care" | tap |
| create_resource | P | no | G | as above | "Make a resource for sourdough" | tap |
| set_project_outcome | Y | no | B | J: your words as said; G: you ask to sharpen | "The outcome is cabinets installed" | yes |
| set_project_deadline | Y | yes `FIELD` due_at (not tried on a project) | J | | "Passport is due 15 February" | yes |
| set_area_standard | Y | no | B | J: a decided line; G: drafting it | "For health: exercise three times a week" | yes |
| ~~order_projects~~ (dropped, decided by proxy, ADR-028) | P | no (no order field) | B | J: swap two named; G: weigh the whole list | "Put passport above kitchen" | yes |
| split_area_into_projects | P | no | G | hand over at once | "Break Home into projects" | tap |
| split_folder | P | no | G | hand over at once | "Split Work Notes in two" | tap |
| merge_folders | P | part `RE`, Areas only | G | hand over; preview on screen | "Merge Cooking into Recipes" | tap |
| extract_material | P | no | B | J: keep one or two named notes; G: a whole folder | "Keep the paint codes note" | yes |
| complete_project | Y | part `MARK` / `FIELD` marks done; no archive or extract | B | J: no open children; G: has tasks or notes | "Tax filing is done" | yes (tap if children) |
| pause_project | Y | part `RE` | B | J: record pause and date; G: sort child tasks | "Pause the garage until June" | yes |
| cancel_project | Y | part `RE`, queues with no yes | B | J: empty project; G: has tasks or notes | "Drop the blog redesign" | tap |
| add_status_note | Y | part `QC`, not attached to the folder | B | J: your words; G: summarise a long talk | "Status: waiting on quotes" | – |
| archive_area | P | no (end is refused for Areas) | G | hand over; preview on screen | "Archive Freelance" | tap |
| archive_resource | Y | no (end is refused for Resources) | B | J: empty; G: has contents | "Archive wedding planning" | yes (tap if contents) |
| revive_from_archive | Y | no (`RE` resume works for paused only) | B | J: one item back where it was; G: links and dates to fix | "Bring back the balcony garden" | yes |
| reclassify_folder | P | no for folders (`RE` converts Task, Routine, Project) | G | hand over | "Make Health Insurance a project" | tap |
| search_items | Y | part `ASK`; misses unsent changes | B† | J: a lookup; G: reading across many notes | "Anything on the car deductible?" | – |
| gather_project_material | P | no | G | hand over at once | "Pull my notes for the Japan trip" | – |
| ~~tag_item~~ (dropped, decided by proxy, ADR-028) | Y | no (no tag write) | J | | "Tag that weekend" | – |
| review_inbox | Y | part `SHOW`, `HAND` "process my queue" | B | J: one item at a time; G: unclear ones, batched | "Walk me through my inbox" | yes per change |
| review_project_list | P | part `PLAN` stalled only | G | Jarvis reads the stalled ones, then hands over | "Monthly project review" | tap |
| review_areas | Y | part `SHOW` | B | J: name each area, stamp, capture; G: judge standards | "Let's check my areas" | yes |
| ~~replicate_structure~~ (dropped, decided by proxy, ADR-028) | N | no | G | outside apps | "Match my Drive folders" | tap |
| share_folder | N | no | G | privacy: screen only | "Share the event folder" | tap |
| ~~write_team_guide~~ (dropped, decided by proxy, ADR-028) | N | no | G | long writing | "Draft a team PARA page" | – |
| point_ai_at_folder | Y | no (session only searches all) | B | J: resolve the folder name; G: reads it | "Talk to Gemini about Kitchen only" | yes if private |

## GTD actions (110)

| name | voice | today | who | split and hand-over moment | you say | OK |
|---|---|---|---|---|---|---|
| set_up_workspace | P | no | B | J: digital store; G: guide the talk | "Help me set up GTD" | tap |
| choose_list_manager | N | no | U† | a life choice; G can discuss | "Paper or Jarvis?" | – |
| set_up_reference_files | P | no | B | J: open folders; G: design them | "Design my reference folders" | tap |
| set_up_tickler_file | Y | no (nothing to set up) | J | | "Is my tickler ready?" | – |
| sweep_physical_environment | N | no | U† | Jarvis may time or remind | "Remind me to clear the desk" | – |
| capture_physical_item | N | no | U† | | "Remind me about the form" | – |
| capture_placeholder_note | Y | yes `QC` | J | = capture_item | "Note: blue box in the hall" | – |
| capture_thought | Y | yes `QC`, `RANT` | J | = capture_item | "Capture: renew passport" | – |
| date_capture_note | Y | yes, stamped automatically; not changeable | J | | (nothing to say) | – |
| capture_message | P | part `QC` dictated only | J | | "Note Sam's message: invoice Friday" | – |
| capture_meeting_notes | Y | yes `RANT` | B | J: record; G: split after "done" | "Let me talk through the meeting" | – |
| run_mind_sweep | Y | part `RANT`; no trigger-list walk | J | Jarvis asks the prompts, one capture each | "Run a mind sweep" | – |
| decline_commitment | P | part `QC` | B | J: note the no; G: word it | "Help me say no to Friday" | – |
| consolidate_capture_tools | N | no | U† | G can advise | "Which inboxes can I drop?" | – |
| pick_next_inbox_item | Y | no (`SHOW` opens the tray, reads nothing) | J | | "What's next in my inbox?" | – |
| identify_item | Y | part `ASK` | B | J: read your original words; G: unclear ones | "What was this about?" | – |
| decide_actionable | Y | no | J | | "Yes, it needs doing" | – |
| trash_item | Y | part `RE`, not a raw tray entry | J | = discard_item | "Bin it" | yes |
| incubate_someday | Y | part `HZ` on existing, `FL` new | J | | "Someday" | – |
| incubate_tickler | Y | no | J | | "Bring this back 1 March" | yes |
| file_as_reference | Y | no | B | = file_item | "Keep that under Home" | yes |
| define_desired_outcome | Y | no | B | = set_project_outcome | "Done means flights booked" | yes |
| define_next_action | Y | part: a held talk can propose a task under a project | B | J: a named step; G: vague item | "First step: call the accountant" | yes |
| do_now_two_minute | Y | part `MARK` on existing | J | | "Did it already" | – |
| delegate_action | Y | part `WF` (see faults) | B | J: who and when; G: draft the ask | "Priya has the deck" | yes |
| defer_to_calendar | Y | part `FIELD` due_at; no appointment | J | | "That's for Thursday" | yes |
| defer_to_next_actions | Y | part `HZ`; no context | J | | "Next action, at desk" | – |
| add_project | Y | no | B | = create_project | "New project: car insurance" | yes |
| attach_project_support | Y | part `QC`, unlinked | B | J: attach; G: organise much material | "Add this to Kitchen" | – |
| group_projects | P | no | G | | "Group my delegated projects" | – |
| link_item_to_project | Y | no (`RE` move takes Areas only) | B | J: project named; G: unclear | "Buy paint is for Kitchen" | yes |
| add_next_action | Y | part `REM` (timed only) | J | | "Next at desk: update budget" | – |
| add_agenda_item | Y | no (no agendas) | J† | Gemini is not needed to add one point | "For Raj: Q1 timeline" | – |
| add_read_review_item | Y | no (no list) | J | | "Put that article in Read" | – |
| add_action_support | P | no | B | J: attach words or link; G: long write-up | "Attach the tracking number" | – |
| add_calendar_entry | Y | no (no create tool) | J | | "Dentist Tuesday 3 to 4" | yes |
| add_waiting_for | Y | part `WF` (see faults) | J | | "Waiting on Maya for the contract" | yes |
| add_someday_item | Y | part `FL` | J | | "Someday, learn pottery" | – |
| file_reference_item | Y | no | B | = file_item | "File it under Documents" | yes |
| create_reference_folder | P | no | G | = create_resource | "New folder for gardening" | tap |
| purge_reference | P | no (end is refused for Resources) | G | = delete_permanently or archive | "Clear the 2019 tax notes" | tap |
| add_tickler_item | Y | no | J | | "Show me the lease in April" | yes |
| resurface_tickler | Y | no | J | | "Anything back today?" | – |
| maintain_checklist | Y | part `SHOW` | B | J: tick, reset; G: write or revise | "Tick passports" | – (reset: yes) |
| move_item_between_lists | Y | part `HZ`, `FIELD` | J | | "Plumber goes back to next" | yes |
| create_context_list | Y | no (contexts fixed in code) | J | | "Add an errands list" | yes |
| remove_context_list | Y | no | J | | "Drop the home list" | tap |
| rename_item | Y | part `RE` | B | = rename_entry | "Call it 'Send tax papers'" | yes |
| promote_action_to_project | Y | part `RE` convert, no first step | B | J: outcome and step stated; G: shape them | "Make the roof a project" | yes |
| split_project | P | no | G | | "Split the house move" | tap |
| complete_next_action | Y | yes `MARK` | J | | "Bought the milk" | – |
| define_following_action | Y | no (not asked after a tick) | B | J: ask and record; G: suggest | "Next is book the service" | – |
| delete_next_action | Y | part `RE`; a held talk can propose a drop | J | | "Drop the brochure task" | yes |
| renegotiate_commitment | P | part `FIELD`, `PP` | B | J: move the date; G: draft terms; you send | "Push the report to Monday" | yes |
| reschedule_calendar_entry | Y | yes `APPT` | J | repeating: say "whole series" | "Move the dentist to Friday" | yes |
| remove_calendar_entry | Y | no | J | | "Cancel tomorrow's dentist" | tap |
| close_past_calendar_entry | Y | no | B | J: read and capture; G: long recap | "Go through yesterday" | – |
| receive_waiting_for | Y | yes `MARK` | J | | "The router arrived" | – |
| follow_up_waiting_for | Y | part `WF` list, `REM` | B | J: list and remind; G: draft the nudge | "Who do I chase?" | – |
| update_waiting_for | Y | no | J | | "Maya says Friday now" | yes |
| take_back_delegated_item | Y | part `FIELD` (name stays on it) | J | | "I'll do the deck myself" | yes |
| go_through_agenda | Y | no | B | J: read points; G: turn talk into actions | "What do I have for Sam?" | – |
| clear_agenda_item | Y | no | J | | "Covered the budget" | – |
| complete_project | Y | part `MARK` / `FIELD` | B | see PARA row | "Kitchen is finished" | yes (tap if children) |
| delete_project | P | part `RE`, no yes, no preview | B† | = cancel_project: J empty, G with children | "Abandon the podcast" | tap |
| deactivate_project | Y | part `HZ`, `RE` | B | = pause_project; G when choosing what to park | "Park the garage" | yes |
| activate_someday_item | Y | yes `HZ` | J | | "Bring guitar into this week" | – |
| delete_someday_item | Y | part `RE` | J | = discard_item | "Forget the drone" | yes |
| record_project_lessons | Y | part `J`, `QC` | B† | J: one said lesson; G: reflect on the project | "Lesson: freeze scope early" | – |
| retrieve_reference | Y | part `ASK` | B | = search_items | "What's my router model?" | – |
| retrieve_project_support | Y | part `ASK` | B | = search_items; G to summarise | "What's in the Kitchen notes?" | – |
| process_read_review_item | P | no | B | J: mark read, capture; G: pull actions | "Read that, one follow-up" | – |
| complete_incubated_item | Y | yes `MARK` | J | | "Done visiting aunt" | – |
| review_calendar_daily | Y | part `PLAN`, not every appointment | J | | "What's on today?" | – |
| review_next_actions_daily | Y | yes `NA` (top few) | J | | "What are my next actions?" | – |
| wr_collect_loose_papers | N | no | U† | Jarvis says the step and waits | "Done, papers are in" | – |
| wr_get_in_to_zero | Y | part `SHOW`, `HAND` | B† | = review_inbox: G for unclear ones | "Let's empty the inbox" | yes per change |
| wr_empty_head | Y | part `RANT` | J | | "Let me empty my head" | – |
| wr_review_action_lists | Y | part `NA` top few, `MARK` | J | | "Walk my calls list" | – |
| wr_review_past_calendar | Y | no | J | | "Last two weeks" | – |
| wr_review_upcoming_calendar | Y | part `PLAN` today only | J | | "What's coming this month?" | – |
| wr_review_waiting_for | Y | yes `WF`, `MARK` | J | | "Review waiting for" | – |
| wr_review_projects | Y | part `PLAN` stalled only | B | J: list and ask; G: unstick the stalled | "Which projects are stuck?" | – |
| wr_review_checklists | Y | part `SHOW` | J | | "Run my checklists" | – |
| wr_review_someday | Y | part `FL` list, `HZ` | J | | "Read my someday list" | yes to drop |
| wr_be_creative | Y | part `QC`, `HAND` | B | J: capture; G: brainstorm | "Brainstorm next quarter" | – |
| review_areas | Y | part `SHOW` | B | see PARA row | "How are my areas?" | yes to stamp |
| review_goals | Y | part `SHOW` | B | J: read them back; G: reflect | "Check my goals" | – |
| review_vision | Y | part `SHOW` | B | as above | "Review my vision" | – |
| review_purpose | Y | part `SHOW` | B | as above | "Talk about my principles" | – |
| define_horizons | Y | no | B | J: store your words; G: draw it out | "Write my three-year picture" | yes |
| align_horizons | Y | no | G | | "Do projects match goals?" | – |
| record_area | P | no | G | = create_area | "Add a writing area" | tap |
| record_goal | Y | no | B | J: a stated goal; G: a vague one | "Goal: half marathon" | yes |
| record_vision | Y | no | B | as above | "Vision: live near the sea" | yes |
| record_purpose_principle | Y | no | B | as above | "Principle: sleep first" | yes |
| retire_horizon_item | P | part `RE`, Area merge only | G | | "Drop the side hustle area" | tap |
| filter_by_context | Y | yes `NA` | J | | "What can I do at home?" | – |
| filter_by_time | Y | no (no minutes) | J | | "I have 15 minutes" | – |
| filter_by_energy | Y | no (no energy) | J | | "I'm tired, what's easy?" | – |
| choose_by_priority | Y | yes `NA` (ranked picks) | J | | "What matters most now?" | – |
| do_predefined_work | P | yes `NA`, `MARK` | J | the doing is yours | "Starting the first one" | – |
| handle_unplanned_work | Y | yes `QC` | J | | "Something came up: collect parcel" | – |
| define_work_session | Y | part `SHOW` | J | | "Let's clarify for ten minutes" | – |
| plan_purpose_principles | Y | no | G | one hand-over for all five planning steps | "Plan this project with me" | – |
| plan_outcome_vision | Y | no | G | as above | "Picture success" | – |
| plan_brainstorm | Y | no | G | as above | "Brainstorm the offsite" | – |
| plan_organize | Y | no | G | as above | "Put the pieces in order" | – |
| plan_next_actions | Y | no | G | as above; results come back as proposals | "What's the next step for each?" | yes per step |
| plan_lightweight | Y | part `RANT`, `QC` | B | J: outcome and first step; G: if unclear | "Porch: buy primer, paint Saturday" | yes |

## Same act, one shared name

Proposed: the shared name is the identifier and the chart names are aliases. Every other action keeps its chart name.
This makes 146 rows in the two charts 144 distinct names, and fewer identifiers once aliases are folded in.

| shared name | PARA | GTD |
|---|---|---|
| capture_item | capture_item | capture_thought, capture_placeholder_note |
| file_item | file_item | file_as_reference, file_reference_item |
| discard_item | discard_item | trash_item, delete_someday_item |
| delete_permanently | delete_permanently | purge_reference |
| rename_entry | rename_entry | rename_item |
| create_project | create_project | add_project |
| create_area | create_area | record_area |
| create_resource | create_resource | create_reference_folder |
| set_project_outcome | set_project_outcome | define_desired_outcome |
| complete_project | complete_project | complete_project |
| pause_project | pause_project | deactivate_project |
| cancel_project | cancel_project | delete_project |
| attach_note | add_status_note | attach_project_support, add_action_support |
| search_items | search_items | retrieve_reference, retrieve_project_support |
| review_inbox | review_inbox | wr_get_in_to_zero |
| review_project_list | review_project_list | wr_review_projects |
| review_areas | review_areas | review_areas |

Look alike, keep apart: `move_item` (folder) and `move_item_between_lists` (state); `set_project_deadline` and `defer_to_calendar`;
`reclassify_folder` and `promote_action_to_project`; `split_area_into_projects` and `split_project`; `order_projects` and
`choose_by_priority`; `archive_area` and `retire_horizon_item` (which also covers goals, vision and principles).

## Where this differs from the charts

| action | chart | here | why |
|---|---|---|---|
| sweep_physical_environment, capture_physical_item, choose_list_manager, consolidate_capture_tools, wr_collect_loose_papers | JARVIS | U | the person does it; calling it Jarvis overstates support |
| search_items | JARVIS (Gemini also reads) | B | name the split, so one rule covers it |
| delete_project | GEMINI | B | it is the same act as PARA cancel_project (B) |
| add_agenda_item | BOTH | J | adding one point needs no judgement |
| record_project_lessons | GEMINI | B | a lesson said in one sentence is just a note |
| wr_get_in_to_zero | JARVIS | B | it is review_inbox (B) |

## Jarvis or Gemini: the rules

One pure function in `domain/`. It reads facts about the request, not words, settings or screens. First match wins:

| # | if | then |
|---|---|---|
| 1 | the act is physical or outside the app | **U** |
| 2 | the action is marked *needs judgement* (planning, a new top folder, reading across many items, long writing) | **G** |
| 3 | the target is not exactly one, or a needed value is missing | **J asks once**; still unclear: keep the words for Gemini |
| 4 | it would change children too (tasks, notes, sub-folders) | **G** proposes |
| 5 | otherwise | **J** |

A **B** action is one that trips rule 2 or 4 only sometimes ("sharpen this", "it has open tasks"). Nothing else is special-cased.

A second small function gives the confirmation. First match wins:

| # | if | then |
|---|---|---|
| 1 | permanent; touches children; cancels a project or an appointment; a new top folder, split or merge; or sends something to another person | **tap** |
| 2 | changes an existing item's date, status, home or name, drops one single item, or creates a dated or named record | **yes** |
| 3 | only reads, or adds a capture or a pending item you can reject | **–** |

- **Opening a hand-over** to Gemini takes a spoken yes, as `hand_to_gemini` does today. That is separate from approving what comes back.
- **Public place:** a private item is not said aloud without headphones unless you allowed it: show it, say "it's on screen". Vault is never
  said or written by voice. A tap or a short "yes" never requires repeating the private title.
- **Mishearing:** the "yes" prompt says the matched title and the parsed date, not your words back.
- **Outbox:** a yes means "this is what I meant"; it goes to the outbox. It becomes final at review. A pending drop or later date never
  silences the old reminder before approval.
- **Never say "saved"** unless it was written or is in the outbox.
- **No hand-over possible** (no network, payment mode, no Gemini): keep the words and say so.
- Whether Jarvis may *start* talking stays with the [speaking gates](../low-level/10-speaking-gates.md), not here.

## Action list in the domain layer (sketch)

```kotlin
enum class Performer { YOU, JARVIS, GEMINI, BOTH }
enum class Confirm { NONE, SPOKEN_YES, TAP }

enum class Action(
    val performer: Performer,
    val needsJudgement: Boolean = false,
    val effect: Effect,                 // READ, ADD, CHANGE, HIDE_OR_END, ERASE, SEND
    val aliases: Set<String> = emptySet(),  // chart names, e.g. "add_project"
) { CAPTURE_ITEM(Performer.JARVIS, effect = Effect.ADD, aliases = setOf("capture_thought", "capture_placeholder_note")), /* ... */ }

data class Facts(val matches: Int, val missing: Set<String>, val children: Int, val askedOnce: Boolean, val canHandOver: Boolean)

sealed interface Route {
    data class Local(val confirm: Confirm) : Route
    data class Ask(val question: Missing) : Route
    data class HandOver(val why: Reason) : Route
    data class KeepWords(val why: Reason) : Route
    data object YouDoIt : Route
}

fun route(action: Action, facts: Facts): Route   // the two tables above, nothing else
```

- **Domain:** the catalogue, `route`, the confirm rule, and the typed change (`TypedChange.kt` already has the operations; map them to actions).
- **Ports:** `CommandPorts` to propose a change, `ReadPorts` to find candidates, `HandoverSession` for Gemini.
- **Adapters:** the voice tool turns model arguments into `Action` + `Facts`; the outbox stores the proposal; the screen shows it. Text and
  screens use the same catalogue.
- **Whether something is built** is not a domain fact. Keep it in the adapter as the list of actions it can execute, with a test that fails
  when an action marked supported has no executor or no Gemini apply script.

## NOT YET SUPPORTED

**Not built anywhere (charts' NOT YET)**
- PARA: order_projects, gather_project_material, tag_item, replicate_structure, share_folder, write_team_guide, point_ai_at_folder.
- GTD: choose_list_manager, sweep_physical_environment, capture_physical_item, consolidate_capture_tools, add_agenda_item,
  add_read_review_item, create_context_list, remove_context_list, split_project, go_through_agenda, clear_agenda_item,
  process_read_review_item, wr_collect_loose_papers, plan_purpose_principles, plan_outcome_vision, plan_brainstorm, plan_organize,
  plan_next_actions.

**Built somewhere but not by voice**: every row above with Today = no that is not in the two lists. The ones people will miss first:
add_calendar_entry, remove_calendar_entry, create_project, file_item, pick_next_inbox_item, add_tickler_item, resurface_tickler,
update_waiting_for, revive_from_archive, define_following_action.

**Also missing**: the in-app Gemini session can only search and capture (`GeminiHandoverSession.kt`), so a hand-over today cannot apply a
change there. The PARA chart reports that the modular skill has no apply scripts for queued changes; check that before relying on **G**.

## Suggested build order

1. **Fix the faults listed at the top**, so voice does what it says: waiting for, someday, blocker id, "which one?" on two matches, yes before
   ending, truthful "saved".
2. **Domain catalogue, `route`, confirm rule, with tests.** No new behaviour.
3. **One way out for voice writes:** every voice change becomes an outbox proposal (today's direct writes included, if the owner agrees).
4. **Daily direct tools:** add and cancel appointment, add next action (context, project), real waiting for and update, tickler, drop.
5. **Read-aloud tools:** next inbox item, calendar range, whole lists, search that sees pending changes.
6. **Structure by voice as a direct tool** (replaces the indirect chain): create project, file, move, rename, complete, pause.
7. **Hand-over that applies:** Gemini returns proposals into the outbox; then planning, new folders, horizons.
8. **Guided talks:** clarify inbox, weekly review.
9. **Later:** agendas, Read/Review, own contexts, tags, project order. Team actions last or never.

## Open questions for the owner

1. Should **every** voice change wait in the outbox, or do ticks and clear date moves stay final at once? Code and the outbox page disagree.
2. Is a spoken yes plus later review too much? A lighter option: no spoken yes for anything that waits for review.
3. May Jarvis create a project by itself, or always through Gemini?
4. In public without headphones, should private titles ever be said?
5. Is paused a kind of Archive (PARA) or a badge in Projects? It decides what "pause" says and shows.
6. Should the active-project cap of 8 stop a voice "new project", or only mention it?
7. Do you want agendas and Read/Review, or leave them out of the catalogue?
8. Are team actions (replicate, share, team guide) dropped for good?
