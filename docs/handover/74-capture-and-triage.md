# Plan 74: Capture and triage

Make the queue for Gemini shorter and clearer. Written 2026-12-13 from a read of the code, not from a phone run: the kinds of the 8 items then waiting on the owner's phone were not checked. Built on 2026-12-13 after the owner's "Go"; not installed on a phone.

## What slows it today

1. **Sorting on a screen adds to the queue.** `ReviewScreen` and `DayPlanScreen` move an item's horizon through `Memory.setHorizon`, which behind the inbox wall records a `PhoneChange` that waits for Gemini. `TieredWall` already allows the phone to write a horizon itself, and the voice edit path does so. The "Future log" button on a Decide card (`CardsOps.kt`) queues a Gemini request for the same kind of move.
2. **A shared text can be reported as kept when it is not queued.** `Memory.keepShared` answers "Kept in your inbox" without looking at what `captureTalk` returned. When it returns false (memory graph not set up or not ready), the words stay in the phone's change log and no Capture is queued. The only confirmation is a toast, with no Undo.
3. **The queue sheet does not say what waits.** A talk reads "A talk to file" or gives only a count of changes, and has no action. A list of 8 such lines gives no way to decide whether to hand over now.

Also found: `QueueSheetPresenter`, `PensievePresenter` and `BroadsheetPresenter` are not used by any app screen (only `StagePresenter` is). The changes below go into the pure core logic and the screens that are in use; wiring those presenters is not part of this plan.

## 74/1.1 Horizon moves with no time band write directly

`setHorizon` with no band uses the Tier A write (`DirectKnob.Spec(newHorizon)`, `TieredWall.canApplyDirectNode`) when the item is eligible and the graph is ready, so "Week", "Future" and "+ Active" add nothing to the queue. A move with a band keeps the `PhoneChange` path, because the Tier A statement has no time-anchor property. So do an ineligible item, an unready graph, a failed write, and an item with an earlier move still waiting (Gemini would apply it later and undo this one). No new allowlist entry. Code: `writeHorizonDirect` in `NowActionOps.kt`. Tests: `CaptureAndTriagePlan74Test`.

## 74/1.2 "Future log" on a Decide card writes directly

The `FUTURE` choice goes through `setHorizon` (74/1.1) instead of a Gemini request, and only asks Gemini when the item cannot be found on the phone. "Let go" stays a Gemini request (dropping an item is not allowlisted). The direct write does not raise `migration_count`, so `decideCards` builds no pushed-back card for an item already in horizon `future`. Code: `decideMigrationImpl` and `decideCardsImpl` in `CardsOps.kt`. Tests: `CaptureAndTriagePlan74Test`.

## 74/2.1 The share confirmation is true, and what is not queued can be dropped

`keepShared` says "Kept in your inbox" only when the graph is set up and `captureTalk` queued a Capture. Otherwise the text goes to the tray (it shows on the queue sheet, with Drop), no capture entry is left in the change log, and the toast says it is kept on this phone only. A Capture that was queued still cannot be dropped from the phone. Code: `Memory.keepShared`. Tests: `CaptureAndTriagePlan74Test`.

## 74/3.1 The queue sheet says what waits

`QueueView` shows a waiting talk's first 60 characters where the phone still has them (its capture entry, else its chat thread), with the count of drafted changes, and every entry's age. A talk whose entries touch anything private shows no words. Actions and count are unchanged; nothing new is sent or deleted. Talks only the graph knows stay one "N more" line. Code: `QueueView`, `queueWords` in `CardsOps.kt`, `QueueSheet.kt`. Tests: `CaptureAndTriagePlan74Test`. Not looked at on a phone.

## Guards that must stay green

`HandOffOnlyInGeminiTabGuardTest` (no change hands anything over), `SpeakGateGuardTest`, `LivingDayGuardTest`, `HandoverGuardTest`, and the iOS compile of the shared modules. 74/1.1 and 74/1.2 also update [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md).

## 4.1F Later: swipe triage, batch actions, guessed context, cited as 74/4.1F

> FUTURE DRAFT

Swipe gestures on Decide cards, clearing several queue entries at once, and guessed `@context` or essential defaults at capture. Behind the wall the phone does not classify new captures, and a talk already captured cannot be dropped from the phone. Building any of this needs the owner's word.
