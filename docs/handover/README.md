# Jarvis: code handover

Written 2026-11-29. The work since release v1.0.2 (the central UI kit, themes, Essentials, Gemini links by email, keys and curated models, offload-first routing, the skill in parts, the edit lane, the code lock) is committed on `main` as `6431d5a`. Page 09 is the numbered plan being built on top of it (journal, Today actions, `show_screen`, the Wake button).

This folder says how the code is put together, so nobody has to read it all again. It is about the code. The *why* and the product decisions are in [`docs/v3`](../v3/README.md) (start with [00-spec](../v3/00-spec.md), [03-android-thin-client](../v3/03-android-thin-client.md) and [09-skill-parts-and-lanes](../v3/09-skill-parts-and-lanes.md)). Where this folder and the code disagree, the code wins; tell the next person.

## What it is, in six lines

- An Android voice assistant (J.A.R.V.I.S. persona) that is a **thin client** of a long-term memory in a **Neo4j Aura graph**. The same memory is used by a "Jarvis" skill in the Gemini app/web, which is where deep work is offloaded.
- The phone talks (Gemini Live voice, typed chat), reminds, asks, speaks up on its own (wake planner), and makes small changes to memory itself (the **edit lane**). It never holds the truth: memory does; the phone keeps caches.
- Free API limits are the scarce thing, so everything is built to spend few model requests: one cheap request per message, small per-purpose prompts, caches, offline queue, key rotation, curated models. Every model call goes through the `freellm` library module ([25](25-freellm-library.md)).
- Android only for now. `ios/` is on hold and must not be touched; `shared/` stays Kotlin Multiplatform and the iOS targets must keep compiling (see [AGENTS.md](../../AGENTS.md)).
- Language: Kotlin; UI: Jetpack Compose; storage: SharedPreferences, files, Android Keystore; HTTP: Ktor.
- Not verified on a phone or with a real model after the latest work: see [08-decisions-gaps-gotchas](08-decisions-gaps-gotchas.md).

## Read in this order

| File | What it gives you |
|---|---|
| [01-architecture.md](01-architecture.md) | modules, the one `Jarvis` object, the platform seam, the four ways in, the request flows |
| [02-memory-and-routing.md](02-memory-and-routing.md) | `Memory.kt` map, router, models and keys, graph access, caches and refresh, the Gemini tray, wake planner |
| [03-skill-and-prompts.md](03-skill-and-prompts.md) | `SkillParts`, `SkillKit` lanes, `Templates`, the edit lane, the Gemini skill, how to change a prompt safely |
| [04-android-app.md](04-android-app.md) | screens and navigation, the UI kit and its guard tests, services, audio, Essentials, themes |
| [05-voice-agent-proactive.md](05-voice-agent-proactive.md) | Live voice, voice tools, active mode, the agent framework (alarms), quiet, reminders |
| [06-state-and-storage.md](06-state-and-storage.md) | every store, file, secret, setting family and what refreshes when |
| [07-build-test-release.md](07-build-test-release.md) | mise/Tilt tasks, versions, signing, CI, the test suites and how to run the live ones |
| [08-decisions-gaps-gotchas.md](08-decisions-gaps-gotchas.md) | decisions with dates, what is not done, what is not verified, traps |
| [09-journal-today-screens.md](09-journal-today-screens.md) | the numbered plan for the Journal tab, Today actions, `show_screen` and the Wake button; one heading per change number `09/x.y` |
| [10-gemini-account-hyper-wake.md](10-gemini-account-hyper-wake.md) | the numbered plan for the Gemini account (email), the two Gemini buttons, hyper mic mode, hand-over by voice and the hurdle `note` tool; one heading per change number `10/x.y` |
| [11-accounts-and-hyper-fix.md](11-accounts-and-hyper-fix.md) | the numbered plan for the hyper wake fix, the Accounts area and a smoother Gemini app hand-off; one heading per change number `11/x.y` |
| [13-gemini-experiments.md](13-gemini-experiments.md) | the numbered plan for the Gemini helper on the web first (type, send, bring the answer back), then the Gemini app (account check first, switch, speak); one heading per change number `13/x.y` |
| [14-conversation-and-context.md](14-conversation-and-context.md) | the numbered plan for planned talks vs the truth (routing, the skill), the Gemini-refreshed basics, a safe "done", reminders that follow up and repeat, briefs with cooldowns, talks and Gemini sessions in memory, the Gemini buttons and a safe account; `14/x.y`, and `14/x.yF` for future drafts |
| [15-speak-freely-and-voice-switches.md](15-speak-freely-and-voice-switches.md) | the numbered plan for a talk that waits for you to finish speaking, words kept when a talk is cut, and the listening mode (off, active, hyper) and the Gemini target (app or web) changed by voice; one heading per change number `15/x.y` |
| [16-inbox-wall-and-voice-router.md](16-inbox-wall-and-voice-router.md) | the numbered plan for the voice and the mind behind an inbox wall: talks that survive 20 minutes, the app only adding Captures (audio kept on the phone) while only Gemini through the skill writes memory, the old memory paths switched off, a mind that follows the talk, whispers, grounded proposals and a short read-back, a free model pool, a better transcript, and a personal eval set; `16/x.y`, and `16/x.yF` for future drafts |
| [12-speaking-limits.md](12-speaking-limits.md) | the numbered plan for speaking limits off by default, the wait between talks as its own setting, and reminders that fire on time; one heading per change number `12/x.y` |
| [17-gemini-skill-setup.md](17-gemini-skill-setup.md) | the numbered plan for the Gemini skill setting its own database up (and repairing it when forced), so it works without the app; one heading per change number `17/x.y` |
| [18-connector-and-skill-sections.md](18-connector-and-skill-sections.md) | the numbered plan for giving the Gemini connector and the Gemini skill each its own section in Settings, instead of being inside the Gemini app page; `18/x.y` |
| [19-token-budget.md](19-token-budget.md) | the numbered plan for keeping every model request under that model's limit: a token budget per model learned from the provider, a size estimate before sending, a lean read-only lane for the voice, old tool results and history shrunk to fit, and no provider taken away by one too-large request; `19/x.y` |
| [20-free-tier-framework.md](20-free-tier-framework.md) | the numbered plan for one free-tier framework (detail of 19 Step 7): a catalogue of free models with their limits, tools and grades, a usage ledger per account and model (minute and day, leases, learned limits), keys grouped by account, a router that picks by grade and room and keeps a run on one model, the catalogue kept current by the key test, and a Free tiers screen; informed by FreeLLMAPI (MIT); `20/x.y`, and `20/x.yF` for future drafts |
| [21-phone-copy-and-change-log.md](21-phone-copy-and-change-log.md) | the numbered plan for the phone working on its own copy behind the inbox wall: a change log instead of writes, Gemini applying it on request, then the copy replaced from the real records; `21/x.y`, and `21/x.yF` for future drafts |
| [22-chats-and-threads.md](22-chats-and-threads.md) | the numbered plan for one file per conversation instead of one endless chat: voice, typed, friend, Gemini and activity threads, migration, retention, a voice prompt without the whole chat, a Chats list and New chat; `22/x.y`, and `22/x.yF` for future drafts |
| [23-privacy.md](23-privacy.md) | the numbered plan for what the phone keeps and shares staying private: cloud backup and device-transfer rules, a setting to keep or delete talk recordings, log lines that hold a length instead of the words, and sensitive-flagged clipboard; one heading per change number `23/x.y` |
| [24-settings-redesign.md](24-settings-redesign.md) | the numbered plan for Settings and the chat's three-dots menu organised by what the person needs often: the audit (where every item lived, taps, how often), the new tree, "Every day" and "Right now" at the top, pages by task (Talking & voice, When Jarvis speaks up, Memory & Gemini, Privacy & data, Accounts & free tiers, Advanced & diagnostics); `24/x.y`, and `24/x.yF` for future drafts |
| [25-freellm-library.md](25-freellm-library.md) | the numbered plan for the `freellm` module: one Kotlin Multiplatform library behind every LLM call (providers, client, errors, token budget, usage ledger, free-tier router), its catalogue read from FreeLLMAPI's public snapshot with local overrides on top and a one-command sync, and the app calling it only through that; `25/x.y`, and `25/x.yF` for future drafts |
| [26-handoff-audit.md](26-handoff-audit.md) | the audit of every way the app hands work to Gemini (21 paths: trigger, payload, mechanism, account, feedback, failure, steps, tests), the inconsistencies ranked, and the design of one hand-off layer (one request, one outbox, one payload builder, one route choice, four states); the design is `26/x.yF` future drafts only |
| [27-routine-wake.md](27-routine-wake.md) | the investigation into waking active mode from a routine or automation (what the app supports, why it fails, the phone's state) the built wake log and "Wake from a Home routine" page (3.1, 4.x), and the future drafts `27/x.yF` that fix it |
| [28-behaviour-audit.md](28-behaviour-audit.md) | the audit of when Jarvis speaks and why: every trigger with its guards (file and line), the defaults that leave it unguarded, a 7-day dry run (interruptions, helpful ratio, missed), the diagnosis, and the proposed single speak policy; the proposals are `28/x.yF` future drafts only |
| [29-graph-data-flow.md](29-graph-data-flow.md) | the map of the data between the Gemini skill (the writer) and the app (the client), from the live graph and the code: every label and relationship with real counts, a writer and reader matrix, the loop with its trust boundaries and latency per hop, the feedback loops (records exist, control does not), the static versus agentic map, how plans, reminders and routines collide, the problems, and one proposed contract (plan, schedule, ledger; urgency in code, routines as schedules, ignored is not dropped, the apply step as a script); the proposals are `29/x.yF` future drafts only |
| [30-speak-policy-and-graph-contract.md](30-speak-policy-and-graph-contract.md) | the numbered plan that builds pages 28 and 29: inputs right on the phone (urgency, a contract check, routine slots, one reminder identity), one speak-policy gate before any model request with a ledger, batching and no idle looks, channels by the person's state and a ladder for ignored urgent items, a rhythm of the day (owner's word), a loop that is measured and tunes itself, and the skill side of the contract (owner's word); `30/x.y` |
| [31-routines-para-and-goal-horizons.md](31-routines-para-and-goal-horizons.md) | the findings and design for routines, PARA and goal horizons: how flexible a routine is and what happens to a missed or early slot, routine versus task versus project and the "call DKB" root cause (a reminder written as a hard deadline), whether planning uses PARA (0 uses), what reorganising and terminating cost today (0 one-step operations, no cascade), and the design of one clean model, five flexible rhythms, one-step reorganise with cascade through the inbox, a Plan ahead and rebalance flow, a PARA screen, and a goal ladder (14 levels as 6 rungs and 3 stored kinds) with review rituals; the plan is being built: 31/1.1, 1.2, 2.1 to 2.4, 3.1 to 3.4 and 6.1 are built (kind checks, the Stuck card, `ParaTree`, the Structure tab, reorganise in exact words, Today as the "Today" rung, the lookahead engine and Plan ahead, the what-if, suggestions by rule through the speak gate, the goal ladder as a view); the rest are `31/x.yF` future drafts, with the skill changes marked (skill 13 and 14) |
| [32-management-method-and-voice.md](32-management-method-and-voice.md) | the audit and design of how the management surfaces work together: an inventory of every screen, tab and card that manages life or work (job, data source, actions, 14 overlaps), one method (capture, clarify, organise, reflect, engage over three clocks and two axes, with Decide stack, Today split, Plan ahead as Today's second segment, Wake kept as the bar's one action), a 72-action voice control matrix (15 direct, 20 indirect and unverified, 37 none; what should be voice, proposal with a tap, tap only, or read aloud), ranked gaps, and a surface charter pinned by a test; the proposals are `32/x.yF` future drafts only |
| [33-inbox-and-cache-refresh-audit.md](33-inbox-and-cache-refresh-audit.md) | the audit of whether the loop closes once Gemini applies the inbox: who settles a PhoneChange and a Capture, what the phone reads back and when (5, 10, 30 minutes, 6 h, 1 h), the gaps with file and line (applied entries with no `settled_at` never settle on the phone, no Contract or PhoneSync node, talk Captures not tracked, no read on return from Gemini, entries that never expire), what the live graph showed, and the eight fixes, built on the owner's word as 33/4.1 to 6.1 (settled entries read by status, stale entries flagged then dropped, the graph's waiting talks on the card, a read on return from Gemini, the sync raised by every apply script, apply-twice safety, batch order, and the Memory loop check) |
| [34-gemini-tab-skill-update-and-reconnect.md](34-gemini-tab-skill-update-and-reconnect.md) | the numbered plan for the Gemini tab in the bottom bar: a dot when a newer skill is waiting (the version the app bundles against the one the graph's Contract reports), the screen with the status, numbered update instructions and links, and a Reconnect Jarvis memory button that has Gemini on the web type and send `@jarvis brief` through the existing helper; `34/x.y` |
| [35-playbooks-compact-design.md](35-playbooks-compact-design.md) | the numbered plan for one compact playbook pattern (a guided step-by-step flow): a progress line, only the current step with one short sentence, detail behind a tap, done steps as ticks, actions as buttons sized to their content, one screen with no scroll; every playbook moved to the `Playbook` kit piece and no full-width button anywhere, pinned by a guard test; `35/x.y`; and buttons coloured by purpose (35/4.1–4.2): blue do it, slate another action, violet go somewhere, red remove, green done |
| [36-gemini-handoff-only-in-gemini-tab.md](36-gemini-handoff-only-in-gemini-tab.md) | the numbered plan that removes every way of opening Gemini or handing work to it from all screens but the Gemini tab (buttons, the Waiting card, hand-off chat cards, tray reminders, links, notifications routed to the tab), requests from other screens only queue, and a guard test; `36/x.y` |
| [37-blocks-and-green-buttons.md](37-blocks-and-green-buttons.md) | the numbered plan that puts every screen into titled blocks (the `Block` kit piece, related things together, no loose rows) and gives green a common purpose (confirm, save, turn on, connect, start) beside blue (the one main thing): the rule, per-screen grouping and a guard test; `37/x.y` |
| [38-hand-over-everything-and-queue.md](38-hand-over-everything-and-queue.md) | the numbered plan for the Gemini tab's "?" help, Hand over taking everything that needs sorting in one go (named talks, the phone's changes counted one way and written to the graph first, the unsorted, the journal, the basics, the tray), skill 14 filing several talks in one request, and each Queue button idempotent; `38/x.y` |

## Path prefixes used below

| Short | Full path |
|---|---|
| `core/` | `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/` |
| `memory/` | `core/memory/` (the v3 memory, router, skill, models) |
| `local/` | `core/memory/local/` (the phone's caches and direct writes) |
| `app/` | `app/src/main/java/com/kbhatiya999/jarvis/` (Android UI, services) |
| `tests/` | `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` (the app's unit tests live here, in `shared`) |
| `freellm/` | `freellm/src/commonMain/kotlin/dev/freellm/` (the LLM library, [25](25-freellm-library.md); its tests are in `freellm/src/androidUnitTest/kotlin/dev/freellm/`) |

## Quick start

```bash
mise run test            # all unit tests of freellm and shared (about 20 s warm)
mise run freellm:sync    # update the bundled FreeLLMAPI model catalogue (25/2.2)
mise run lint            # Android lint (release)
mise run tilt:build      # signed APK -> app/build/outputs/apk/release/
mise run tilt:install    # build + adb install on the paired phone
```

Use `mise` tasks, never raw `tilt` or a bare `gradlew` (mise provides the tools; `scripts/run.sh` adds the secrets). Details and the live-database tests: [07](07-build-test-release.md).

## "Where do I look when..."

| Question | Start at |
|---|---|
| Jarvis answers a status question from the plan, or marks the wrong thing done | `Memory.editFirst` routes (`truth`, `plan`, `brief`, `mark what=reminder`), `PlanAnswer`, `EditCandidates.build(justRaised)`; [14](14-conversation-and-context.md) 2 and 4 |
| a talk ends while I am still speaking, my words are lost when it is cut, or I want to switch mode or Gemini by voice | `SpeechHold`, `LiveSession.activityDetection`/`onSpeechKept`, `Memory.keepSaid`, `Tools.SET_LISTEN_MODE`/`SET_GEMINI_TARGET`, `AndroidListenMode`; [15](15-speak-freely-and-voice-switches.md) |
| a reminder says nothing about what it is for, does not come back, or "working on it" does nothing | `EditWrites.remind`/`workingOnIt`/`followUp`, `ReminderFollowUp`, `Memory.followUpUnanswered`, `PlanCheck`; [14](14-conversation-and-context.md) 5 |
| a brief does not run, runs too often or is stale | `Briefs`, `Memory.briefNow`, the settings `brief_cooldown_*`; [14](14-conversation-and-context.md) 7 |
| Gemini does not know what we were talking about | with the wall off: `Memory.recordTalks`, `Talks`, `talk=` in `HandOff`, the Talk parts of the skill, [14](14-conversation-and-context.md) 8; with the wall on (the default) the talk and the typed chats reach Gemini as Captures (`captureTypedThreads`, `captureTalk`, `capture=` in the prompt), [22](22-chats-and-threads.md) 3.6 |
| a hand-off went nowhere, differs by button, or the notification does the wrong thing | `Memory.copyWaiting`, `HandOffHost`/`GeminiHandOff.kt`, `GeminiAccountWatcher.kt`; the audit of every path and the proposed single layer: [26](26-handoff-audit.md) |
| a typed message does the wrong thing | `Memory.askNow` -> `editFirst` (offload-first) or `attempt` (otherwise), then [02](02-memory-and-routing.md) |
| a prompt is too big or wrong | `core/memory/SkillParts.kt`, `SkillKit.kt`; run `SkillKitTest` for the size table; [03](03-skill-and-prompts.md) |
| something writes the wrong thing to memory | `core/memory/Templates.kt` (the statements) and `EditLane.kt` (`EditWrites`); `SkillParts.SHAPES` |
| the phone shows something it changed that memory does not have, a tap on Today is lost, an answered check-in comes back every 5 minutes, or Gemini should apply what the phone did | `Overlay`, `PhoneChangeLog`, `PhoneEdits`, `PhoneSync`, `Memory.recomputeView`/`sendPhoneChanges`/`settleFromSync`; [21](21-phone-copy-and-change-log.md) |
| Today shows stale data | `Memory.refreshWorkingSet`, triggers in [02](02-memory-and-routing.md) section 6 |
| a model is skipped or a key rests | `MemorySettings` (key rest, ranking), `ModelRanker.kt`, and the library's `FreeLlm.run` (`noteKeyFailed` is in it, 25/6.2) |
| a call went to an odd model or key behind the wall, a request was refused for a free limit, or Settings, Models, Free tiers looks wrong | the `freellm` module: `FreeRouter.kt`, `UsageLedger.kt`, `FreeLlm.kt` (`chat`, `run`, `walk`, `plan`, `status`; `wrap` and the per-call log line), `Facade.kt`, `LimitText.kt`; in `shared`: `FreeTierKit.kt`, `FreeTiers.kt` (`JarvisCatalogue`); [20](20-free-tier-framework.md), [25](25-freellm-library.md) |
| a model is missing from the free catalogue, its limits are wrong, or FreeLLMAPI changed something | `ModelCatalogue.kt`, `Snapshot.kt`, `overrides.json` and `JarvisCatalogue`; `mise run freellm:sync`; [25](25-freellm-library.md) |
| Jarvis speaks (or does not) at a time | `memory/Wake.kt` (`WakePlanner`), `Memory.wake`, `app/AgentAndroid.kt` |
| the voice cuts itself off | `app/CallPath.kt`, `app/AndroidAudio.kt`, `app/MicHub.kt` |
| a button or card looks different | `app/UiKit.kt` only; the guard tests in [04](04-android-app.md) |
| a setting appears in two places | `app/SettingControls.kt` (`SettingCatalog`) |
| the Gemini skill changed | `SkillText.SKILL_VERSION`, `docs/v3/gemini-skill.md` (generated), [03](03-skill-and-prompts.md) |
