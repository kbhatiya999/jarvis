# Plan 79: Wake and proactive nudges

Make unprompted talk follow one set of limits, and do not lose a nudge that was never shown. Written 2026-12-13 from a read of the code, not from a phone run or wake logs, so how often each of these happens is not known. No code yet: it waits for the owner's "Go". (The number 75 asked for is taken by [75](75-persona-engine-foundation.md).)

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

> IN PROGRESS

When the last wait try gives up, the "raised" mark is removed, so the planner may bring the step back. The "drop it" setting is left as it is: that is what the person chose.

Tests to add: after the last wait try the step is back in the phone's view; a shown notification keeps the mark; the drop setting keeps it.

## Guards that must stay green

`SpeakGateGuardTest`, `LimitsGuardTest`, `LivingDayGuardTest`, `HandoverGuardTest`, the wake and speak-policy tests, and the iOS compile of the shared modules. Short wake replies ([73](73-short-wake-shutdown-replies.md)) are not touched. Each change updates [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md).
