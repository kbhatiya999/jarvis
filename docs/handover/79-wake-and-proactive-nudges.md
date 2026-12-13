# Plan 79: Wake and proactive nudges

Make unprompted talk follow one set of limits, and do not lose a nudge that was never shown. Written 2026-12-13 from a read of the code, not from a phone run or wake logs, so how often each of these happens is not known. Built on 2026-12-13 after the owner's "Go"; not installed on a phone. (The number 75 asked for is taken by [75](75-persona-engine-foundation.md).)

## What is wrong today

A wake has two sources of things to say. Planned steps and deadlines go through `SpeakPolicy.decide`. Coaching pitches (`selectAttentionPick` in `AttentionOps.kt`, paced by `AttentionPacer`) do not.

1. **Coaching pitches are outside the day's budget.** A pitch writes no ledger row, so it is neither counted against `Budget.perDay` nor held by it. The other holds (quiet hours, the wait between talks, today's cap) do apply.
2. **Coaching pitches skip two of the gate's rules.** An item the person said "not today" to can still be pitched, and a pitch is not held when the phone is locked with no headphones or the battery is low (`SpeakPolicy.voiceBlock`). What Android then does with such a talk was not checked.
3. **With "cannot speak: wait", a step can be lost unseen.** When the gate picks a quiet notification, `wakeNow` marks the step raised before `undelivered` runs. Under the wait setting nothing is shown; it is tried again up to `MAX_WAIT_TRIES` times, and when the tries end the step stays marked raised.

## 79/1.1 A coaching pitch counts in the day's budget

A pitch is not chosen once the budget is spent (a rescue may use the urgent reserve), a spoken one is a ledger row of origin `LOOK` that the talk's end settles, and the planner arms no attention wake for a pitch the budget would refuse. `AttentionPacer` keeps its own spacing. The person's manual "pitch now" is not held. Code: `pitchAllowed` in `AttentionOps.kt`, `WakeLifecycleOps.kt`. Tests: `WakeNudgesPlan79Test`.

## 79/1.2 A coaching pitch respects "not today" and the voice block

`selectAttentionPick` leaves out items in `state.notToday` and returns nothing when `SpeakPolicy.voiceBlock` names a reason (a rescue passes the low battery, as urgency 3 does). A pitch held that way is looked at again after `AttentionPacer.SHORT_RETRY_MS`, not at once. A manual "pitch now" is not held. Code: `AttentionOps.kt`. Tests: `WakeNudgesPlan79Test`.

## 79/2.1 A step that was never shown is raised again later

The local "raised" marks of a talk not yet shown are kept in `MemorySettings.waitingRaised`. They are removed when the wait tries end, or when a new talk overtakes one still waiting. A talk that ended, a shown notification and the "drop it" setting keep the mark. Code: `releaseWaitingRaised` in `WakeLifecycleOps.kt`. Tests: `WakeNudgesPlan79Test`, `WakeTest`.

## Fixes from a review of the three changes

A read-only review found four faults, fixed on 2026-12-13: a voice-blocked top item hid a rescue item; the planner could arm a wake every few minutes for a pitch that would be refused; raised marks stayed when a waiting talk expired or ended in silence; and a pitch's ledger key could mark a planned step at the same minute as handled. Not changed: a pitch replayed after it could not be spoken is tracked as an ordinary retry, so it can count twice in the budget.

## Guards that must stay green

`SpeakGateGuardTest`, `LimitsGuardTest`, `LivingDayGuardTest`, `HandoverGuardTest`, the wake and speak-policy tests, and the iOS compile of the shared modules. Short wake replies ([73](73-short-wake-shutdown-replies.md)) are not touched. Each change updates [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md).
