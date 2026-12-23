> **Proposal, 2026-12-23.** Drafted by agy from the three action charts; not reviewed line by line and not agreed.
> Read [the design points](README.md) first: section 5 (staged routing) is replaced by
> [the one-call doors](5-voice.md). The ratings and families still stand.

# Action Latency Ratings, Decision Families & Staged Routing

Read-only design analysis derived from `docs/para/actions.md` (36 actions), `docs/gtd/actions.md` (110 actions), and `docs/voice-coach/actions.md` (voice rules, alias table, and assistant controls). Two names appear verbatim in both PARA and GTD (`complete_project`, `review_areas`), giving **144 distinct PARA+GTD action names** plus **32 voice-coach/assistant control actions** = **176 distinct action names** (178 table rows total).

## Rating Rubric

Rated on **what the user needs when saying or tapping it** — not on what today's code does.

- **ZERO** (`<200ms`, no network, no LLM; on-device rules/state/UI taps only)
- **LOW** (`<1.5s`; at most one small fast model call for intent/slot extraction or short phrasing)
- **MED** (`<5s`; one larger call, may read cross-item memory or draft brief text)
- **HIGH** (`seconds–minutes`, async; multi-step or handed to Gemini; user must not wait)

Columns:
- **who**: `Jarvis` | `Gemini` | `both` | `user` (Jarvis only reminds/acks physical acts)
- **freq**: `many-a-day` | `daily` | `weekly` | `rare`
- **risk** (of wrong choice): `harmless` | `reversible` | `destructive`
- **confirm** (needs review or confirm): `no` | `yes` (spoken yes / preview) | `tap` (screen tap required)
- **stage**: primary execution stage (`0`, `2-LOW`, `2-MED`, `3-HIGH`) — see Staged Routing below

---

## 1. PARA Actions (36)

| action | latency | who | freq | risk | confirm | stage | note |
|---|---|---|---|---|---|---|---|
| set_up_para | HIGH | Gemini | rare | destructive | tap | 3-HIGH | Whole-library clean start; sweeps old files to dated Archive |
| capture_item | ZERO | Jarvis | many-a-day | harmless | no | 0 | Raw capture must never wait for network or LLM |
| file_item | LOW | both | daily | reversible | yes | 2-LOW | Named folder is LOW; ambiguous/new folder escalates to MED/HIGH |
| discard_item | LOW | Jarvis | daily | reversible | yes | 2-LOW | Moves to Archive; tap is ZERO, voice needs target match |
| delete_permanently | MED | Gemini | rare | destructive | tap | 2-MED | Impact check before mandatory screen-tap confirm |
| move_item | LOW | both | daily | reversible | yes | 2-LOW | Single named item→folder; unclear/multi escalates to HIGH |
| rename_entry | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Reads back new title before applying |
| create_project | LOW | both | weekly | reversible | yes | 2-LOW | Clear outcome is LOW; fuzzy/duplicate check escalates to MED |
| create_area | MED | Gemini | rare | reversible | tap | 2-MED | Needs duplicate check & scope reasoning |
| create_resource | MED | Gemini | rare | reversible | tap | 2-MED | Avoid one-note folder sprawl |
| set_project_outcome | LOW | both | weekly | reversible | yes | 2-LOW | Dictated line is LOW; sharpening vague words escalates to MED |
| set_project_deadline | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Parse date + target match |
| set_area_standard | LOW | both | rare | reversible | yes | 2-LOW | Save decided line; drafting escalates to MED |
| order_projects | LOW | both | weekly | reversible | yes | 2-LOW | Swap two named projects is LOW; full re-rank is MED/HIGH |
| split_area_into_projects | HIGH | Gemini | rare | reversible | tap | 3-HIGH | Multi-project planning & re-homing |
| split_folder | HIGH | Gemini | rare | reversible | tap | 3-HIGH | Re-homes every note across two folders |
| merge_folders | HIGH | Gemini | rare | destructive | tap | 3-HIGH | Single-home & link integrity at risk |
| extract_material | LOW | both | weekly | reversible | yes | 2-LOW | Pull 1–2 named notes; whole-folder extraction escalates to HIGH |
| complete_project | LOW | both | weekly | reversible | yes | 2-LOW | Empty project is LOW (yes); open children escalates to HIGH (tap) |
| pause_project | LOW | both | weekly | reversible | yes | 2-LOW | Record pause + date; tidying children escalates to MED |
| cancel_project | LOW | both | rare | destructive | tap | 2-LOW | Mandatory tap confirm; child cleanup escalates to HIGH |
| add_status_note | LOW | both | weekly | harmless | no | 2-LOW | Append note to named folder; summarizing talk is HIGH |
| archive_area | MED | Gemini | rare | destructive | tap | 2-MED | Checks child projects/notes before tap preview |
| archive_resource | LOW | both | rare | reversible | yes | 2-LOW | Empty is LOW (yes); with contents escalates to MED (tap) |
| revive_from_archive | LOW | both | rare | reversible | yes | 2-LOW | Restore single item; restoring links escalates to MED |
| reclassify_folder | MED | Gemini | rare | destructive | tap | 2-MED | Swaps P/A/R kind, labels, and edges |
| search_items | LOW | both | many-a-day | harmless | no | 2-LOW | Keyword tap search is ZERO; natural-language lookup is LOW/MED |
| gather_project_material | HIGH | Gemini | rare | harmless | no | 3-HIGH | Broad search & relevance curation at kickoff |
| tag_item | ZERO | Jarvis | daily | harmless | no | 0 | Optional tag; deterministic on tap/named rule |
| review_inbox | MED | both | weekly | reversible | yes | 2-MED | Facilitates batch triage; unclear items may escalate to HIGH |
| review_project_list | HIGH | Gemini | weekly | reversible | tap | 3-HIGH | Monthly wide-context audit across all projects |
| review_areas | MED | both | weekly | harmless | yes | 2-MED | Check health/standards across areas; capture follow-ups |
| replicate_structure | HIGH | Gemini | rare | reversible | tap | 3-HIGH | Mirrors folder names across external tools |
| share_folder | HIGH | Gemini | rare | destructive | tap | 3-HIGH | Privacy boundary; screen-only confirmation |
| write_team_guide | HIGH | Gemini | rare | harmless | no | 3-HIGH | Long-form writing |
| point_ai_at_folder | LOW | both | weekly | harmless | yes | 2-LOW | Folder resolution is LOW (yes if private); session itself is MED/HIGH |

---

## 2. GTD Actions (110)

`*` denotes the two names shared verbatim with the PARA table (`complete_project`, `review_areas`). Distinct counts at the end deduplicate these two.

| action | latency | who | freq | risk | confirm | stage | note |
|---|---|---|---|---|---|---|---|
| set_up_workspace | HIGH | both | rare | reversible | tap | 3-HIGH | Guided workspace setup talk + store init |
| choose_list_manager | MED | user | rare | harmless | no | 2-MED | Human choice; MED only when asking for advice |
| set_up_reference_files | HIGH | both | rare | reversible | tap | 3-HIGH | Designs folder layout with Gemini |
| set_up_tickler_file | ZERO | Jarvis | rare | harmless | no | 0 | Digital tickler readiness check / rule |
| sweep_physical_environment | ZERO | user | weekly | harmless | no | 0 | Physical act; instant ack/timer stub only |
| capture_physical_item | ZERO | user | daily | harmless | no | 0 | Physical act; instant ack/remind stub only |
| capture_placeholder_note | ZERO | Jarvis | daily | harmless | no | 0 | Alias of `capture_item`; instant raw capture |
| capture_thought | ZERO | Jarvis | many-a-day | harmless | no | 0 | Alias of `capture_item`; instant raw capture |
| date_capture_note | ZERO | Jarvis | many-a-day | harmless | no | 0 | Auto-stamped timestamp on write; never LLM |
| capture_message | LOW | Jarvis | daily | harmless | no | 2-LOW | Dictated message needs light sender/body extraction |
| capture_meeting_notes | HIGH | both | weekly | harmless | no | 3-HIGH | Recording starts ZERO; splitting notes runs async |
| run_mind_sweep | LOW | Jarvis | weekly | harmless | no | 2-LOW | Walks trigger prompts; each captured line is ZERO |
| decline_commitment | MED | both | rare | harmless | no | 2-MED | Uses boundary principles to help word a "no" |
| consolidate_capture_tools | MED | user | rare | harmless | no | 2-MED | Human choice; MED only when asking advice |
| pick_next_inbox_item | ZERO | Jarvis | many-a-day | harmless | no | 0 | Deterministic top-of-queue read |
| identify_item | LOW | both | daily | harmless | no | 2-LOW | Reads original words; unclear meaning escalates to MED |
| decide_actionable | ZERO | Jarvis | many-a-day | harmless | no | 0 | Binary yes/no clarify gate |
| trash_item | LOW | Jarvis | daily | reversible | yes | 2-LOW | Alias of `discard_item`; tap is ZERO |
| incubate_someday | ZERO | Jarvis | daily | reversible | no | 0 | One-tap / single-word clarify route |
| incubate_tickler | LOW | Jarvis | daily | reversible | yes | 2-LOW | Parses return date; tap date-picker is ZERO |
| file_as_reference | LOW | both | daily | reversible | yes | 2-LOW | Alias of `file_item`; bucket tap is ZERO |
| define_desired_outcome | LOW | both | weekly | reversible | yes | 2-LOW | Alias of `set_project_outcome`; coaching escalates to MED |
| define_next_action | LOW | both | daily | reversible | yes | 2-LOW | Named step is LOW; breaking down vague item is MED |
| do_now_two_minute | ZERO | Jarvis | many-a-day | harmless | no | 0 | Marks done immediately after <=2 min action |
| delegate_action | LOW | both | daily | reversible | yes | 2-LOW | Logs who/when; drafting the ask escalates to MED |
| defer_to_calendar | LOW | Jarvis | daily | reversible | yes | 2-LOW | Parses specific day/time; tap picker is ZERO |
| defer_to_next_actions | ZERO | Jarvis | many-a-day | reversible | no | 0 | Context route straight to Next Actions |
| add_project | LOW | both | weekly | reversible | yes | 2-LOW | Alias of `create_project` |
| attach_project_support | LOW | both | daily | harmless | no | 2-LOW | Attach note/link to named project |
| group_projects | MED | Gemini | rare | reversible | no | 2-MED | Suggests sub-list groupings across project list |
| link_item_to_project | LOW | both | daily | reversible | yes | 2-LOW | Named link is LOW; unclear match escalates to MED |
| add_next_action | LOW | Jarvis | many-a-day | harmless | no | 2-LOW | Voice extracts title/context; tap form is ZERO |
| add_agenda_item | LOW | Jarvis | daily | harmless | no | 2-LOW | Voice extracts person/point; tap under person is ZERO |
| add_read_review_item | LOW | Jarvis | daily | harmless | no | 2-LOW | Captures link/title to Read/Review |
| add_action_support | LOW | both | daily | harmless | no | 2-LOW | Attaches note/link; long write-up escalates to HIGH |
| add_calendar_entry | LOW | Jarvis | daily | reversible | yes | 2-LOW | Extracts title, date, start/end |
| add_waiting_for | LOW | Jarvis | daily | reversible | yes | 2-LOW | Extracts who, what, follow-up date |
| add_someday_item | ZERO | Jarvis | daily | harmless | no | 0 | One-tap/prefixed capture straight to Someday |
| file_reference_item | LOW | both | daily | reversible | yes | 2-LOW | Alias of `file_item` |
| create_reference_folder | MED | Gemini | rare | reversible | tap | 2-MED | Alias of `create_resource` |
| purge_reference | MED | Gemini | rare | destructive | tap | 2-MED | Alias of `delete_permanently` / stale archive check |
| add_tickler_item | LOW | Jarvis | daily | reversible | yes | 2-LOW | Extracts title + future trigger date |
| resurface_tickler | ZERO | Jarvis | daily | harmless | no | 0 | Deterministic date check into In-Tray |
| maintain_checklist | LOW | both | weekly | reversible | no | 2-LOW | Tick/reset is ZERO/LOW (reset: yes); edit lines is MED |
| move_item_between_lists | LOW | Jarvis | daily | reversible | yes | 2-LOW | Re-bucket Next/Waiting/Calendar/Tickler/Someday |
| create_context_list | LOW | Jarvis | rare | reversible | yes | 2-LOW | Add custom @context |
| remove_context_list | LOW | Jarvis | rare | destructive | tap | 2-LOW | Drop/merge @context; impacts existing items |
| rename_item | LOW | both | weekly | reversible | yes | 2-LOW | Alias of `rename_entry` |
| promote_action_to_project | LOW | both | weekly | reversible | yes | 2-LOW | Stated outcome is LOW; shaping escalates to MED |
| split_project | HIGH | Gemini | rare | reversible | tap | 3-HIGH | Splits outcome + tasks into multiple projects |
| complete_next_action | ZERO | Jarvis | many-a-day | reversible | no | 0 | One-tap tick or fast voice "done" |
| define_following_action | LOW | both | daily | harmless | no | 2-LOW | Prompt & capture next step; suggestion is MED |
| delete_next_action | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Drop stale action with confirm |
| renegotiate_commitment | LOW | both | weekly | reversible | yes | 2-LOW | Date move is LOW; drafting terms is MED |
| reschedule_calendar_entry | LOW | Jarvis | daily | reversible | yes | 2-LOW | Match appointment + new date/time |
| remove_calendar_entry | LOW | Jarvis | weekly | destructive | tap | 2-LOW | Cancels commitment; mandatory tap confirm |
| close_past_calendar_entry | LOW | both | daily | harmless | no | 2-LOW | Reconcile past event; long recap escalates to MED |
| receive_waiting_for | ZERO | Jarvis | daily | reversible | no | 0 | One-tap check off as arrived |
| follow_up_waiting_for | LOW | both | daily | harmless | no | 2-LOW | List/remind is LOW; drafting message escalates to MED |
| update_waiting_for | LOW | Jarvis | daily | reversible | yes | 2-LOW | Partial news or new follow-up date |
| take_back_delegated_item | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Converts Waiting For back to own Next Action |
| go_through_agenda | LOW | both | daily | harmless | no | 2-LOW | Read points for person; talk→actions is HIGH |
| clear_agenda_item | ZERO | Jarvis | daily | reversible | no | 0 | Check off discussed point |
| complete_project* | LOW | both | weekly | reversible | yes | 2-LOW | Shared with PARA; empty LOW (yes), children HIGH (tap) |
| delete_project | LOW | both | rare | destructive | tap | 2-LOW | Alias of `cancel_project` |
| deactivate_project | LOW | both | weekly | reversible | yes | 2-LOW | Alias of `pause_project` |
| activate_someday_item | ZERO | Jarvis | weekly | reversible | no | 0 | One-tap promote from Someday to active/week |
| delete_someday_item | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Alias of `discard_item` |
| record_project_lessons | LOW | both | rare | harmless | no | 2-LOW | Single spoken lesson is LOW; full retro is HIGH |
| retrieve_reference | LOW | both | daily | harmless | no | 2-LOW | Alias of `search_items` |
| retrieve_project_support | LOW | both | daily | harmless | no | 2-LOW | Open folder is ZERO/LOW; summarize is MED |
| process_read_review_item | LOW | both | weekly | reversible | no | 2-LOW | Mark read + capture; extracting actions is MED |
| complete_incubated_item | ZERO | Jarvis | weekly | reversible | no | 0 | Tick parked Tickler/Someday done in place |
| review_calendar_daily | ZERO | Jarvis | daily | harmless | no | 0 | Deterministic local day-view read |
| review_next_actions_daily | ZERO | Jarvis | many-a-day | harmless | no | 0 | Deterministic context-list read |
| wr_collect_loose_papers | ZERO | user | weekly | harmless | no | 0 | Physical step; instant ack/checkbox |
| wr_get_in_to_zero | MED | both | weekly | reversible | yes | 2-MED | Alias of `review_inbox` |
| wr_empty_head | LOW | Jarvis | weekly | harmless | no | 2-LOW | Starts guided sweep/rant step |
| wr_review_action_lists | LOW | Jarvis | weekly | harmless | no | 2-LOW | Voice-guided scan; tap view is ZERO |
| wr_review_past_calendar | LOW | Jarvis | weekly | harmless | no | 2-LOW | Past 14d scan + capture prompt |
| wr_review_upcoming_calendar | LOW | Jarvis | weekly | harmless | no | 2-LOW | Next 28d scan + prep prompt |
| wr_review_waiting_for | LOW | Jarvis | weekly | harmless | no | 2-LOW | Waiting list scan + follow-up prompt |
| wr_review_projects | MED | both | weekly | reversible | no | 2-MED | Checks stalled projects & proposes next steps |
| wr_review_checklists | LOW | Jarvis | weekly | harmless | no | 2-LOW | Checklist trigger walk; tap view is ZERO |
| wr_review_someday | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Read Someday list; yes required to drop |
| wr_be_creative | HIGH | both | weekly | harmless | no | 3-HIGH | Open-ended brainstorming / bold ideas |
| review_areas* | MED | both | weekly | harmless | yes | 2-MED | Shared with PARA; review + stamp |
| review_goals | MED | both | weekly | harmless | no | 2-MED | Read H3 goals + reflective prompt |
| review_vision | MED | both | rare | harmless | no | 2-MED | Read H4 vision + reflective prompt |
| review_purpose | MED | both | rare | harmless | no | 2-MED | Read H5 principles + reflective prompt |
| define_horizons | MED | both | rare | reversible | yes | 2-MED | Structure H1–H5 text from talk |
| align_horizons | HIGH | Gemini | rare | harmless | no | 3-HIGH | Cross-graph alignment synthesis |
| record_area | MED | Gemini | rare | reversible | tap | 2-MED | Alias of `create_area` |
| record_goal | LOW | both | rare | reversible | yes | 2-LOW | Store stated goal; shaping vague one is MED |
| record_vision | LOW | both | rare | reversible | yes | 2-LOW | Store stated vision; shaping is MED |
| record_purpose_principle | LOW | both | rare | reversible | yes | 2-LOW | Store stated principle; shaping is MED |
| retire_horizon_item | MED | Gemini | rare | destructive | tap | 2-MED | Impact preview before retiring H2–H5 item |
| filter_by_context | ZERO | Jarvis | many-a-day | harmless | no | 0 | Deterministic filter chip / local predicate |
| filter_by_time | ZERO | Jarvis | many-a-day | harmless | no | 0 | Deterministic minutes predicate |
| filter_by_energy | ZERO | Jarvis | daily | harmless | no | 0 | Deterministic energy predicate |
| choose_by_priority | ZERO | Jarvis | many-a-day | harmless | no | 0 | Deterministic `NowPicker` / criticality sort |
| do_predefined_work | ZERO | Jarvis | many-a-day | harmless | no | 0 | Start chosen item; user does work |
| handle_unplanned_work | ZERO | Jarvis | many-a-day | harmless | no | 0 | Capture interruption at once without losing place |
| define_work_session | ZERO | Jarvis | daily | harmless | no | 0 | Opens dedicated Clarify mode/view |
| plan_purpose_principles | HIGH | Gemini | rare | harmless | no | 3-HIGH | NPM step 1; conversational dialogue |
| plan_outcome_vision | HIGH | Gemini | rare | harmless | no | 3-HIGH | NPM step 2; conversational visioning |
| plan_brainstorm | HIGH | Gemini | rare | harmless | no | 3-HIGH | NPM step 3; open-ended idea pool |
| plan_organize | HIGH | Gemini | rare | reversible | no | 3-HIGH | NPM step 4; dependencies & sequencing |
| plan_next_actions | HIGH | Gemini | rare | reversible | yes | 3-HIGH | NPM step 5; returns proposed tasks for approval |
| plan_lightweight | LOW | both | weekly | reversible | yes | 2-LOW | Outcome + first step; unclear escalates to MED |

---

## 3. Voice-Coach & Assistant Control Actions (32)

Covers all assistant/coach examples (stop, repeat, quiet, mode change, undo, confirm, what's next, coaching nudges) plus the control/tool paths cited in `docs/voice-coach/actions.md`.

| action | latency | who | freq | risk | confirm | stage | note |
|---|---|---|---|---|---|---|---|
| stop_speaking | ZERO | Jarvis | many-a-day | harmless | no | 0 | Barge-in / cut TTS immediately; highest priority |
| repeat_last | ZERO | Jarvis | many-a-day | harmless | no | 0 | Replays last spoken buffer; no model |
| quiet_mode | ZERO | Jarvis | daily | harmless | no | 0 | Mutes proactive speech / quiet window toggle |
| pause_listening | ZERO | Jarvis | daily | harmless | no | 0 | Sleeps mic immediately; privacy-critical |
| undo_last | ZERO | Jarvis | daily | reversible | no | 0 | Reverts last local/outbox action in stack |
| confirm_yes | ZERO | Jarvis | many-a-day | reversible | no | 0 | Active only when `awaiting_confirm = true` |
| confirm_no | ZERO | Jarvis | many-a-day | harmless | no | 0 | Cancels pending prompt immediately |
| disambiguate_pick | ZERO | Jarvis | daily | reversible | no | 0 | Picks 1/2/3 from active candidate list |
| set_day_mode | ZERO | Jarvis | daily | harmless | no | 0 | Switch office/WFH/weekend context rule |
| set_rant_mode | ZERO | Jarvis | daily | harmless | no | 0 | Enter/exit raw voice-dump mode without delay |
| set_persona_mode | ZERO | Jarvis | rare | harmless | no | 0 | Switch active coach persona / tone preset |
| show_screen | ZERO | Jarvis | many-a-day | harmless | no | 0 | Opens named screen immediately |
| ask_context_check | ZERO | Jarvis | many-a-day | harmless | no | 0 | Automatic headphone/public-place privacy gate |
| approve_outbox | ZERO | Jarvis | daily | reversible | tap | 0 | Tap approval of held proposal(s) |
| reject_outbox | ZERO | Jarvis | daily | harmless | no | 0 | Discards held proposal(s) immediately |
| check_outbox_status | ZERO | Jarvis | daily | harmless | no | 0 | Deterministic read: pending/saved/failed count |
| whats_next | ZERO | Jarvis | many-a-day | harmless | no | 0 | On-device `NowPicker` recommendation |
| dismiss_nudge | ZERO | Jarvis | daily | harmless | no | 0 | Dismisses active coaching nudge at once |
| snooze_nudge | ZERO | Jarvis | daily | harmless | no | 0 | Defers active nudge by fixed preset window |
| deliver_coaching_nudge | LOW | Jarvis | daily | harmless | no | 2-LOW | Speaks pre-computed nudge with fast slot check |
| set_reminder | LOW | Jarvis | daily | reversible | yes | 2-LOW | Parses time + text (`remind`) |
| postpone_reminder | LOW | Jarvis | daily | reversible | no | 2-LOW | Parses new time (`PP`) |
| cancel_reminder | LOW | Jarvis | daily | reversible | yes | 2-LOW | Matches active reminder (`PP`) |
| save_journal | LOW | Jarvis | daily | harmless | no | 2-LOW | Appends journal entry; blocks `vault` by voice |
| block_item | LOW | Jarvis | weekly | reversible | yes | 2-LOW | Matches real item ID + blocker reason |
| readiness_check | LOW | Jarvis | daily | harmless | no | 2-LOW | Fast deterministic + phrasing check (`PLAN`) |
| planning_candidates | MED | Jarvis | weekly | harmless | no | 2-MED | Reads stalled/ready candidates using unified rule |
| consult_mind | MED | Gemini | daily | harmless | no | 2-MED | Cross-memory Q&A (`ASK`); deep queries escalate |
| coaching_check_in | MED | both | daily | harmless | no | 2-MED | Context-aware check-in reading mood/state |
| hand_to_gemini | HIGH | Gemini | daily | harmless | yes | 3-HIGH | Opens live Gemini handover after spoken yes |
| prepare_coaching_nudge | HIGH | Gemini | daily | harmless | no | 3-HIGH | Async background synthesis of coaching nudges |
| process_rant_to_proposals | HIGH | Gemini | daily | harmless | yes | 3-HIGH | Async transcript→structured proposals after rant |

---

## 4. Decision Families (27 families, strictly ≤8 siblings each)

Grouped under **7 top-level groups** (plus `G8: Fallback / Chit-chat / Ask mind` = **8 options total** at Stage 1A).
Every Stage 1A call chooses among **8 options**; every Stage 1B call chooses among **3–5 families**; every Stage 2 call chooses among **3–8 actions**. **No model call ever chooses among more than 8 options.**

| group | family | count | actions (folded alias count in parens) |
|---|---|---|---|
| G1 Assistant & Modes | F01 Floor & Playback | 6 | `stop_speaking`, `repeat_last`, `quiet_mode`, `pause_listening`, `undo_last`, `disambiguate_pick` (6) |
| G1 Assistant & Modes | F02 Confirmation & Outbox | 6 | `confirm_yes`, `confirm_no`, `approve_outbox`, `reject_outbox`, `check_outbox_status`, `ask_context_check` (6) |
| G1 Assistant & Modes | F03 Modes, Screen & Journal | 6 | `set_day_mode`, `set_rant_mode`, `set_persona_mode`, `show_screen`, `save_journal`, `hand_to_gemini` (6) |
| G1 Assistant & Modes | F04 Reminders & Coaching | 8 | `set_reminder`, `postpone_reminder`, `cancel_reminder`, `deliver_coaching_nudge`, `dismiss_nudge`, `snooze_nudge`, `coaching_check_in`, `prepare_coaching_nudge` (8) |
| G2 Capture & Quick Add | F05 Raw Capture | 8 | `capture_item`, `capture_thought`, `capture_placeholder_note`, `capture_message`, `capture_meeting_notes`, `handle_unplanned_work`, `run_mind_sweep`, `date_capture_note` (6) |
| G2 Capture & Quick Add | F06 Add Action & Calendar | 6 | `add_next_action`, `add_calendar_entry`, `add_agenda_item`, `add_read_review_item`, `add_tickler_item`, `resurface_tickler` (6) |
| G2 Capture & Quick Add | F07 Add Waiting, Someday & Notes | 6 | `add_waiting_for`, `add_someday_item`, `add_status_note`, `attach_project_support`, `add_action_support`, `tag_item` (4) |
| G2 Capture & Quick Add | F08 Capture Async & Physical | 4 | `process_rant_to_proposals`, `capture_physical_item`, `sweep_physical_environment`, `decline_commitment` (4) |
| G3 Clarify & Item Lifecycle | F09 Clarify Gate | 7 | `pick_next_inbox_item`, `identify_item`, `decide_actionable`, `define_next_action`, `do_now_two_minute`, `define_work_session`, `block_item` (7) |
| G3 Clarify & Item Lifecycle | F10 Clarify Routing | 8 | `defer_to_next_actions`, `defer_to_calendar`, `delegate_action`, `incubate_someday`, `incubate_tickler`, `file_item`, `file_as_reference`, `file_reference_item` (6) |
| G3 Clarify & Item Lifecycle | F11 Move, Rename, Link & Promote | 7 | `move_item`, `move_item_between_lists`, `rename_entry`, `rename_item`, `link_item_to_project`, `promote_action_to_project`, `activate_someday_item` (6) |
| G3 Clarify & Item Lifecycle | F12 Complete, Drop & Delete | 7 | `complete_next_action`, `complete_incubated_item`, `discard_item`, `trash_item`, `delete_next_action`, `delete_someday_item`, `delete_permanently` (5) |
| G3 Clarify & Item Lifecycle | F13 Waiting & Calendar Updates | 8 | `receive_waiting_for`, `follow_up_waiting_for`, `update_waiting_for`, `take_back_delegated_item`, `reschedule_calendar_entry`, `remove_calendar_entry`, `close_past_calendar_entry`, `renegotiate_commitment` (8) |
| G4 Projects, Areas & Folders | F14 Create & Define Containers | 8 | `create_project`, `add_project`, `create_area`, `record_area`, `create_resource`, `create_reference_folder`, `set_project_outcome`, `define_desired_outcome` (4) |
| G4 Projects, Areas & Folders | F15 Tune Metadata & Links | 7 | `set_project_deadline`, `set_area_standard`, `order_projects`, `group_projects`, `define_following_action`, `maintain_checklist`, `record_project_lessons` (7) |
| G4 Projects, Areas & Folders | F16 End, Pause & Revive | 8 | `complete_project`, `pause_project`, `deactivate_project`, `cancel_project`, `delete_project`, `archive_area`, `archive_resource`, `revive_from_archive` (6) |
| G4 Projects, Areas & Folders | F17 Restructure & Reorg | 8 | `split_area_into_projects`, `split_project`, `split_folder`, `merge_folders`, `extract_material`, `reclassify_folder`, `gather_project_material`, `purge_reference` (8) |
| G5 Read, Search & Engage | F18 What's Next & Filters | 7 | `whats_next`, `do_predefined_work`, `filter_by_context`, `filter_by_time`, `filter_by_energy`, `choose_by_priority`, `readiness_check` (7) |
| G5 Read, Search & Engage | F19 Lookup & Recall | 5 | `search_items`, `retrieve_reference`, `retrieve_project_support`, `consult_mind`, `planning_candidates` (3) |
| G5 Read, Search & Engage | F20 Daily Scans & Agenda | 5 | `review_calendar_daily`, `review_next_actions_daily`, `go_through_agenda`, `clear_agenda_item`, `process_read_review_item` (5) |
| G6 Reviews & Horizons | F21 Weekly Review — Get Clear | 5 | `wr_collect_loose_papers`, `wr_get_in_to_zero`, `review_inbox`, `wr_empty_head`, `wr_be_creative` (4) |
| G6 Reviews & Horizons | F22 Weekly Review — Get Current | 8 | `wr_review_action_lists`, `wr_review_past_calendar`, `wr_review_upcoming_calendar`, `wr_review_waiting_for`, `wr_review_projects`, `wr_review_checklists`, `wr_review_someday`, `review_project_list` (8) |
| G6 Reviews & Horizons | F23 Review Higher Horizons | 4 | `review_areas`, `review_goals`, `review_vision`, `review_purpose` (4) |
| G6 Reviews & Horizons | F24 Edit & Align Horizons | 6 | `define_horizons`, `align_horizons`, `record_goal`, `record_vision`, `record_purpose_principle`, `retire_horizon_item` (6) |
| G7 Planning, Setup & Team | F25 Project Planning (NPM) | 6 | `plan_purpose_principles`, `plan_outcome_vision`, `plan_brainstorm`, `plan_organize`, `plan_next_actions`, `plan_lightweight` (6) |
| G7 Planning, Setup & Team | F26 System Setup & Config | 8 | `set_up_para`, `set_up_workspace`, `set_up_reference_files`, `set_up_tickler_file`, `choose_list_manager`, `consolidate_capture_tools`, `create_context_list`, `remove_context_list` (8) |
| G7 Planning, Setup & Team | F27 Team & External AI | 4 | `replicate_structure`, `share_folder`, `write_team_guide`, `point_ai_at_folder` (4) |

Note: Folding the 17 cross-chart alias sets from `docs/voice-coach/actions.md` shrinks Stage 2 menus even further (for example F14 drops from 8 options to 4 canonical targets). Keeping every chart name in its family guarantees both strict ≤8 branching AND full traceability to the three source docs.

---

## 5. Staged Routing Architecture

```text
Utterance / Tap / Clock Event
  │
  ▼
Stage 0 — On-device rules (NO model, <200ms)
  ├─ Intercepts: UI taps, barge-in (stop/quiet/repeat/pause), dialog state (yes/no/disambig),
  │  prefixed captures ("note:", "capture:"), deterministic reads (whats_next, filters, day view),
  │  auto triggers (date_capture_note, ask_context_check, resurface_tickler).
  └─ If matched -> execute locally & respond (<200ms). Else -> Stage 1A.
  │
  ▼
Stage 1A — Top-level Group Picker (small fast model, EXACTLY 8 options)
  ├─ Options: G1 Assistant & Modes | G2 Capture & Quick Add | G3 Clarify & Item Lifecycle |
  │           G4 Projects, Areas & Folders | G5 Read, Search & Engage | G6 Reviews & Horizons |
  │           G7 Planning, Setup & Team | G8 Fallback (chit-chat / consult_mind / hand_to_gemini)
  └─ Picks 1 group. (G8 skips 1B.)
  │
  ▼
Stage 1B — Family Picker inside chosen Group (small fast model, 3–5 options, always ≤8)
  └─ Picks 1 decision family (F01..F27).
  │
  ▼
Stage 2 — Action & Argument Picker inside chosen Family (≤8 options)
  ├─ LOW families: small fast model extracts action + slots (title, date, person, folder, context).
  ├─ MED families: larger model (or escalated from LOW when ambiguous/multi-item/needs judgement).
  └─ Enforces confirm/privacy gate (`no` / `yes` / `tap`, headphone check before speaking private items).
  │
  ▼
Stage 3 — Async Execution / Gemini Handover (seconds–minutes, non-blocking)
  └─ Multi-step, whole-graph, NPM, rant splitting, async nudge prep, external tools.
     Returns proposals into the Outbox for review; never says "saved" before write/outbox.
```

### Context Needed Per Stage

| stage | max options | latency budget | model | required context |
|---|---|---|---|---|
| **Stage 0** (on-device rules) | N/A (deterministic) | `<200ms` | None | Raw utterance/tap event, active dialog state (`awaiting_confirm`, `awaiting_disambig`, `rant_active`), current screen, `headphones_connected`, last spoken TTS buffer, undo stack, local DB index (items/calendars/ticklers/filters), outbox count |
| **Stage 1A** (group picker) | **8** | `~200–350ms` | Tiny/fast classifier | Transcript, active screen / current review step, `last_intent_group` (1 turn), whether an item is currently focused (title-free ID flag) |
| **Stage 1B** (family picker) | **3–5** (≤8) | `~200–350ms` | Tiny/fast classifier | Transcript, chosen `Gx` group, short descriptions of that group's 3–5 families, `last_family` (1 turn), active mode (`clarify` / `weekly_review` / `day_mode`) |
| **Stage 2 — LOW** | **3–8** (≤8) | `~350–750ms` | Small fast model | Transcript, chosen family's ≤8 action schemas, compact candidate names (titles/IDs only, no private bodies if public), known contexts/folders/people list, current date/timezone, `last_raised_item` (explicitly marked for confirm, never silent fallback) |
| **Stage 2 — MED** | **3–8** (≤8) | `~1–4s` | Larger model | Stage 2 LOW context + relevant memory slice (item body, project children count, Area health/standards, H2–H5 text, boundary principles, active stalled rule, privacy level + headphone flag) |
| **Stage 3 — HIGH** (async) | multi-step | `s–min` (async) | Gemini / multi-step agent | Full allowed graph/PARA slice or full rant transcript, `Outbox` proposal schema, privacy tier exclusions (`vault` excluded), confirm policy (`tap` for destructive/children/external), user notification handle when ready |

**Latency note for chained Stage 1A → 1B → 2:** For LOW voice requests, keeping Stage 1A and 1B on a tiny fast router (~200–350ms each, or pipelined/speculative on partial ASR transcripts before end-of-speech!) preserves the `<1.5s` end-to-end target. Stage 2 LOW uses the remaining ~500–750ms. Tap interactions skip Stages 1A and 1B entirely and run at Stage 0 (`<200ms`).

---

## 6. Actions That Are Hard to Place (and Why)

| action(s) | why hard to place |
|---|---|
| `capture_item` / `capture_thought` / `add_next_action` / `add_someday_item` | **Dual-mode latency:** Tap or prefixed phrase ("note: ...") needs **ZERO**, while natural speech ("remind me to email Sam Tuesday about invoices") needs slot extraction (**LOW**). Also overlaps between F05 Raw Capture and F06 Add Action. |
| `complete_project`, `archive_resource`, `cancel_project`, `delete_project` | **Child-dependent escalation:** Empty container is a single-item **LOW** action, but a project/resource with open tasks or notes needs impact analysis (**MED/HIGH** + mandatory `tap`). Rating reflects the common fast trigger; routing must inspect `children > 0`. |
| `file_item`, `move_item`, `extract_material`, `link_item_to_project`, `create_project` | **Ambiguity-dependent escalation:** Naming an existing target is **LOW**; vague intent, missing outcome, or duplicate detection escalates to **MED/HIGH** (Gemini). Same action spans two latency tiers depending on `Facts`. |
| `search_items`, `retrieve_reference`, `retrieve_project_support` | **Depth-dependent:** Title/keyword lookup is **ZERO** on-device; natural-language recall is **LOW**; cross-note synthesis/summary is **MED/HIGH**. Must also see unsent outbox changes. |
| `capture_meeting_notes` vs `process_rant_to_proposals` | **Two distinct phases:** Starting/recording audio is **ZERO** (`set_rant_mode`), while splitting a finished meeting transcript into structured items is **HIGH** async. Placed in F05 (user entry) and F08 (async worker). |
| `deliver_coaching_nudge` vs `prepare_coaching_nudge` | **Split generation from delivery:** Generating a thoughtful nudge reads longitudinal state (**HIGH** async); surfacing a pre-baked nudge in-ear must be crisp (**LOW**); dismissing/snoozing it is **ZERO**. |
| `review_inbox`, `wr_get_in_to_zero`, `review_areas`, `wr_review_projects` | **Session vs turn:** The *session* feels conversational (**MED** overall), yet individual turns inside it ("bin it", "next item", "actionable") are **ZERO/LOW** and must execute fast. |
| `point_ai_at_folder` | **Handshake vs session:** Resolving the folder name and enforcing the privacy check is **LOW**; the ensuing Gemini Q&A over that folder is **MED/HIGH**. |
| `sweep_physical_environment`, `capture_physical_item`, `wr_collect_loose_papers` | **Real-world physical acts:** Cannot be executed by software. Placed at **ZERO** for the only app actions (acknowledge "done" / start timer / remind), though they aren't true app mutations. |
| `choose_list_manager`, `consolidate_capture_tools` | **Real-world decisions with optional advice:** Physical/life choice (`who = user`), rated **MED** because the only voice/app request is asking for tailored advice. |
| `decline_commitment` | **Mixed external act:** Logging "declined" is **LOW**, yet the user prompt ("help me say no to Friday") usually expects boundary-aware wording (**MED**). |
| `date_capture_note`, `ask_context_check`, `resurface_tickler` | **System/auto actions, not spoken intents:** Included in tables and families for completeness, but in practice Stage 0 runs them automatically without user utterance routing. |
| `discard_item` / `trash_item` / `delete_someday_item` / `delete_next_action` vs `delete_permanently` / `purge_reference` | **Risk gap between soft and hard delete:** Soft-drop goes to Archive (**LOW**, reversible, `yes`), while hard erase is **MED** + destructive + mandatory `tap`. Putting both in one family works only if Stage 2 clearly separates reversible vs irreversible. |
| `plan_lightweight` vs `plan_purpose_principles..plan_next_actions` | **Same phase, opposite latency:** Back-of-envelope outcome+step is **LOW** inline; full 5-step Natural Planning Model is a **HIGH** Gemini dialogue. |
| `follow_up_waiting_for`, `delegate_action`, `renegotiate_commitment` | **Record vs draft:** Updating the DB date/person is **LOW**; drafting a message to send externally is **MED** (and actually sending is out of scope / requires `tap`). |
| `wr_review_action_lists`, `wr_review_past_calendar`, `wr_review_upcoming_calendar`, `wr_review_waiting_for`, `wr_review_checklists`, `wr_review_someday` | **Tap ZERO vs voice LOW:** Tapping the weekly review step is a deterministic local read (**ZERO**); asking by voice ("walk my calls list") goes through Stage 1–2 routing and spoken framing (**LOW**). |
| `maintain_checklist` | **Three verbs under one name:** Tick item (**ZERO**), reset checklist (**LOW** with `yes`), edit/write checklist lines (**MED**). Candidate to split in domain code later. |
| `tag_item` | **Zero when named, low if suggested:** If the user names the tag or taps a chip, **ZERO**; if asking Jarvis to auto-tag from note contents, **LOW/MED**. |
| `group_projects` vs `order_projects` | **Subtle boundary:** Swapping two project ranks is **LOW**; inventing new sub-list groupings (e.g., personal/work/delegated) reads the whole list (**MED**). |
| `activate_someday_item` | **Cross-group placement:** Triggered during Weekly Review (G6), Clarify (G3), or Daily Engage (G5). Placed in F11 (Move, Rename, Link & Promote) so Stage 2 treats it as a list promotion. |

---

## 7. Counts per Latency Class

Reconciled across all three tables (**178 table rows**, **176 unique action names** after deduplicating the 2 shared PARA/GTD names `complete_project` and `review_areas`, both rated identically).

### Distinct Action Names (176 total — authoritative)

| latency class | count | share |
|---|---|---|
| **ZERO** (`<200ms`, no network, no LLM) | 49 | 27.8% |
| **LOW** (`<1.5s`, ≤1 small fast model call) | 80 | 45.5% |
| **MED** (`<5s`, 1 larger call / memory read) | 24 | 13.6% |
| **HIGH** (`s–min`, async / Gemini) | 23 | 13.1% |
| **Total distinct** | **176** | **100.0%** |

### Breakdown by Source Table (rows, before deduplicating the 2 shared names)

| table | ZERO | LOW | MED | HIGH | total |
|---|---|---|---|---|---|
| PARA (`docs/para/actions.md`) | 2 | 18 | 7 | 9 | 36 |
| GTD (`docs/gtd/actions.md`) | 28 | 56 | 15 | 11 | 110 |
| Voice-coach / assistant | 19 | 7 | 3 | 3 | 32 |
| **Minus 2 shared (`complete_project`: LOW, `review_areas`: MED)** | 0 | −1 | −1 | 0 | −2 |
| **Net distinct** | **49** | **80** | **24** | **23** | **176** |
