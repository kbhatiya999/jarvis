# Product state

The product owner agent keeps this. Update it at the start and end of a work session and after any decision. Verify "built" and "installed" against git, the handover and the phone before writing them. Snapshot date is the first line below.

**Snapshot: 2026-12-16.** Android only (iOS on hold). Branch `main`, last commit `bb8aae1` (2026-12-14); about 80 files uncommitted; nothing pushed. Shared tests: 1,497 run, 2 fail (the button-colour guard tests, D-090). Phone: the 2026-12-15 build with plan 92 up to 3.31 and plan 72 up to 1.10 is installed; the PARA and Search fixes of 92/3.27 to 92/3.29 were seen on the phone, the 3.31 fixes were installed without a re-capture.

## Plans
| Plan | What | State |
|---|---|---|
| 72 | Accessibility service indicators (dot ladder, reminders, overlay permission, boot re-arm) `72/1.3`-`72/1.10` | Built and installed; the OFF ladder is not yet seen on the phone; banking-app overlay check is the owner's |
| 89 | Monolith style, icon tabs, top bar | Committed |
| 90 | Page switch without tab rows | Built, uncommitted |
| 91 | Bare day | Built, uncommitted |
| 92 | Thumb orb, orbit, arc, collage, review fixes `92/3.1`-`92/3.31` | Built and installed, uncommitted. Not verified on the phone: two-finger pinch and twist, arc spacing after the ring change, Capture new-line key, archived Move and the no-results Capture |
| 93 | Read-only screens | Not started; waiting on the owner's answers to three questions |
| 94 | Calm (one stress screen) `94/1.1F`-`94/1.11F` | Design agreed, future drafts only, nothing built |
| 97 | Persona studio: Fit and Loop tab, local Real-ESRGAN upscale, two upscaled stills (D-094) | Reported built by the caller, not checked in code; parked extension D-095 |
| 98 | Studio layers (core, studio, features), guard test `tests/test_layers.py` (D-097) | Folders and test exist in the tree, uncommitted; not run by me |
| 99 | Voice Lab (D-100) | Placeholders only, future work; the 700-clip dataset exists, the clone is rejected by the owner (D-099) |
| Settings restyle (`92/3.21`) | Settings in the Monolith style | In the tree, someone else's; its guard tests fail |

## Queue and sync (verified 2026-12-16 against code; plans 67 and 68)
Plans 67 (`67/1.1`-`67/1.4`, lock-screen media guard, Tier A actions, queue hygiene #22b) and 68 (`68/1.1`-`68/1.2`, escalating queue strip and voice hand-over) exist in `docs/handover` and were committed (`33bed5a`, `7bb5eca`). Status of the earlier chat's claims:
- **Verified in code:** `ChangeKind.RAISED` is bookkeeping, `forGemini` excludes it (`PhoneChanges.kt:83`); `PhoneChangeLog.prune` ages out RAISED (14 days), local (24 h), bookkeeping UNSENT (7 days) and sent-but-unsettled entries (14 days) (`PhoneChanges.kt:164-177`); `settleFromSync` settles only with `hasSyncEvidence` (`GraphSyncOps.kt:179-193`); `Spoke` no longer queues `spoke`, only `lapsed` (`Spoke.kt`); `changes_ready` and tray reconcile on sync (`GraphSyncOps.kt:165-212`); capture junk filter (lock-screen media with a 45 s cap, 0 or two-word-or-fewer transcripts, read-only Q&A) in `Talk.kt`, `CaptureOps.kt`, `Inbox.kt`, `ActiveModeService.kt`, described in `docs/BEHAVIOR_SPEC.md:115` and `67/1.1`, `67/1.4`.
- **Stale:** `QueueStrip.kt` is gone. The strip was retired by plan 76 (ADR-017, `docs/DECISIONS.md:143-148`); it is now a top-bar queue pill whose level follows `QueueView.AttentionLevel` with thresholds 5 and 10 items, 4 h and 12 h (`QueueView.kt:17-18,109-110`, Rule 26 in `BEHAVIOR_SPEC.md:116`), not the 1-2 / 3-5 / 6+ of `68/1.1`. Process is one tap only when the pill is red. Docs never use the label "Rule 23"; the behaviour lives under `67/1.1`, `67/1.4`.
- **Hand-off to Gemini:** built and wired (`HandOverBacklogOps.handOffBacklogImpl`, `Memory.copyWaiting`, `GeminiHandOff.kt`; voice path `QueueHandover` in `Talk.kt`). The queue sheet only lists and opens the Gemini tab. The `:core-coach` presenters `QueueSheetPresenter` and `GeminiMemoryPresenter` are built and tested but not wired to the Android UI (`76-...md:37`).
- **In-Tray:** built (capture write path, `InTrayPane`, `V2Phone.clarify`, attached context `87/6.1`). One count in the living UI; `WeeklyReviewStages` in shared still counts separately (risk 3).
- **PhoneSync:** built (`PhoneSync.kt`, `GraphSyncOps.sendPhoneChangesImpl`, `refreshWorkingSetImpl`).
- **Test gaps (agy found no test, I did not re-check each):** no dedicated test for `hasSyncEvidence == false`, for the prune ages, or for the capture-hygiene filler and Q&A rules (`LockScreenMediaAndTierAActionsTest` covers lock-screen media and Tier A only).
- **Not verified:** the paste's "versionCode 3651072, 1,486 tests green" (this repo's last count is 1,497 run, 2 fail); whether that build is on the phone; plan 67/68 behaviour on the device.

## Sync mechanism (traced 2026-12-16 by me in code; agy ran out of quota, so no second reading)
```
 capture / edit on phone
   -> local stores: change log (PhoneChange, phone_changes.json), WriteQueue (kinds inbox, phone-change, tier-a), settings queues (changes_ready, tray/waiting)
   -> screens read the local overlay at once (copy of Aura + log), so the phone answers offline
   -> wall on: send log (2 min after last change, or each 15 min tick) as :PhoneChange nodes in Aura (status 'new'); offline -> stays queued
   -> Gemini (skill, in Chrome/Gemini Web) reads nodes, applies to real records, settles each, bumps PhoneSync.version
   <- phone reads working set + PhoneSync info (refreshIfStale 30 min, after writes, on open) -> settleFromSync marks applied/rejected, clears queues, re-reads catalogue
 direct lane: TieredWall (tier-a) writes bounded scalar updates to Aura itself (done, horizon, waiting, window, day_mode) + audit node + version bump
```
| Flow | Direction | Trigger | Store | Failure behaviour |
|---|---|---|---|---|
| Capture and clarify to Gemini | phone to Aura | 2 min after last change (`GraphSyncOps.kt:127-135`); every 15 min (`Background.kt:25-30`); network back (`QueueOps.kt:191`) | change log, then queue | Not configured or not ready: nothing sent, rows stay UNSENT. Write fails: queued, retried on next tick |
| Tier A direct write | phone to Aura | user action (done, move horizon, waiting, day mode) when `livingCanWriteDirect` | queue kind `tier-a` | Offline: queued, flushed later |
| RAISED, SPOKE | none | bookkeeping | local log only | Never sent (`GraphSyncOps.kt:149`); aged out by `prune` |
| LAPSED | phone to Aura | on refresh, wall and contract flag `F_LAPSED` (`GraphSyncOps.kt:95-99`) | log, `lapsedSent` | Sent once per key |
| Settle | Aura to phone | refresh after Gemini bump, 15 min tick, app use | working set, `PhoneSyncInfo` | Unreachable: old copy kept, banner says offline |
| Keep-awake heartbeat | phone to Aura | about daily on the tick (`QueueOps.kt:172-175`) | settings | Fails: due again next tick |

**Banner "Sync paused · ...":** `syncBlocked()` (`LivingPorts.kt:242-262`) returns the reason: auth issue text, signed out ("sign in via Settings"), skill-version warning, or N failed writes. Calendar shows it (`CalendarPane.kt:600`). Signed out means memory is not set up and Neo4j not configured (`LivingPhoneData.kt:1112-1118`); offline is shown separately as "Offline · N waiting to sync". Fix for sign-in: Settings, Memory, Sign in to Aura (`SetupRegistry.kt:29`); for skill mismatch: paste the current skill into Gemini; for failed writes: open the queue sheet.

**Findings that differ from the earlier paste:** (1) LAPSED does go to Gemini; only RAISED and SPOKE are local. (2) `hasSyncEvidence` guards `changes_ready` and the waiting lists, but the SENT-to-APPLIED settle at `GraphSyncOps.kt:187` fires on `unsettledChanges == 0` alone (D-055). (3) "Outbound IGNORED telemetry cut" not found by me; unconfirmed.

## Layers (owner's paste, checked 2026-12-16 by my own greps)
- Modules exist: `core-memory`, `core-coach`, `core-persona`, `core-voice`, `tools/persona_studio`; presenters in `core-coach/.../core/presenter/Presenter.kt`. `XState`/`XIntent` naming: only that one file matches, not checked further.
- Stage cues map from `CoachStageEvent` in `core-coach/.../stage/StageKit.kt`; the one-way rule is a draft (`96/1.3F`, `1.4F`), not built.
- Layer badges exist: `LivingKit.kt:116-119` (for example "GTD · NEXT ACTION", "PARA · PROJECT"). Whether every sheet header uses them is not checked.
- Bleed still in code: `AreasPane` shows health dot and next actions (`AreasPane.kt:151,224`); `ParaHealth.ACTIVE_PROJECT_CAP = 8` is a health signal; `ClarifyRoute.REFERENCE` exists (`LivingV2.kt:50`). Someday is in Horizons (`HorizonsPane.kt:130`), Engage says never Someday (`EngagePane.kt:44`); the Review stepper embeds `SomedayPane`.
- `MotionTier.effective` forces STILL for Reduced Motion and for Battery Saver (`StageKit.kt:38-39`), so the owner's "keep event reactions on Battery Saver" is not built. `LivingWorld.kt:53` throttles frames under Battery Saver separately.
- Plan 70 `windowEndMs`: carried through local intentions (`Overlay.kt:89-90,308`, `70-...md:10-17`); treated as fixed, not tested by me.
- Stealth: state-level flag (`LocalStealth`, `safe()`), not a blur; the Folder sheet leak stays (risk 4).

## Stale in the earlier chat's footer
Baseline `21e5f35` (86/1.2) is 27 commits back; head is `bb8aae1`. The "4 tabs (Calendar, Engage, PARA, Horizons)" still exist in code (`LivingShell.kt` Dock) but `BARE = true` (`LivingShell.kt:486`) hides the dock, top bar and strip, so the live shell is the thumb orb (plan 92) with sectors Engage, Clarify, Reflect, PARA, Jarvis. The locked "2-row strip" and "no UX change" notes predate plans 88 to 92. Plans 86, 87 are built and committed; 89 committed; 90, 91, 92 uncommitted.

## Next release scope ("useful app soon", owner 2026-12-16)
Finish: settle D-090 (tests follow the Settings restyle) and D-091 (commit in chunks); re-capture the unverified plan 92 items on the phone; fix the Stealth leak `94/1.10F` (the only Calm item pulled forward); persona as static stills with code motion (D-046).
Defer: Calm `94/1.1F`-`94/1.9F`, `94/1.11F` stay future drafts; plan 93 read-only screens; D-092 expert-review changes; full-screen Lift notification (D-045); AI live clips; iOS.
Recommendations to the owner, not decisions: see the list under "Decisions waiting for the owner".

## Built but not verified on the device
Two-finger pinch and twist of the orbit; the arc after the ring-1 radius change; archived hit Move; the Search no-results Capture; the OFF ladder and reminders; the listening ring on the orb.

## Decisions waiting for the owner (oldest first)
1. D-090 button colour rule (blocks a clean commit). Recommended: update the two tests.
2. D-091 commit plan for about 80 mixed files. Recommended: commit by plan in chunks, after D-090.
3. D-092 expert-review calls that contradict earlier choices. Recommended: defer all.
4. D-093 Calm needs: emergency number and wording, data access, worry-text processing, danger at home. Recommended: park; not in this release.
5. Plan 93 answers. Recommended: park until after this release.
6. D-055, D-064, D-068 (first seen 2026-12-16): SENT-row settle without evidence, Battery Saver motion, write-authority split. Also confirm Leaning D-061, D-065, D-066.
7. D-054 (first seen 2026-12-16) confirm the earlier chat's v2 tab and strip notes are stale given the orb.
8. D-096 (first seen 2026-12-16) is generative animation of the real person's likeness wanted at all? Non-generative loops stay meanwhile.
9. D-102 (first seen 2026-12-16) hosted studio with a Mac worker: choose host, queue tool and budget. Recommended: park until the Voice Lab gives a voice the owner accepts.

10. D-108 (first seen 2026-12-22): confirm the builder's default values for Speak aloud (Headphones only) and "How much may Jarvis start" (Rarely). The rest of the declutter was decided under D-110.

## Settings declutter (2026-12-22)
D-107 Decided, not built: about 30 visible options, down from 48 entries; pacing, day, speak-aloud and listening each merge into one choice; many rows fixed. Reduce motion keeps its toggle. D-110 (owner, 2026-12-22): nothing is protected from unmaking; screen list and D-109/D-105 items decided, Reduce motion mirrors the OS (reverses part of D-107), Stealth removed (D-063 Superseded). Still to confirm: the D-108 default values (Leaning, builder's call). All unbuilt.

## Risks
1. Large uncommitted tree: one bad reset loses weeks of work. The `4258615` rollback tag is the only safety net.
2. Docs drift: `ARCHITECTURE.md` and `SCHEMA.md` carry stale version numbers; `AreasPane` still shows GTD health on an Area page (breaks the PARA rule).
3. Weekly Review shared code still computes its own In-Tray and overdue counts; the 2/6/16 mismatch can return there.
4. The Folder sheet shows an Area's Standard and note bodies even in Stealth. Fix before any private note ships (`94/1.10F`).
5. Fan media rights are unverified; keep it out of the public repo.

## Next three
1. Owner decides D-090 and D-091, then commit in chunks.
2. Fix the Stealth leak (`94/1.10F`), then start Calm with Help now and worry mode once the owner supplies the emergency number and answers D-093.
3. Re-run the full 51-screen capture after the open fixes and have the PARA, GTD and UX auditors sign off.
