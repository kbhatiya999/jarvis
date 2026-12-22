# 16 · The outbox: temporary truth until reviewed

**Status (2026-12-23):** O1–O4 built (`138/1.1`–`141/1.1`), O5 recovery built (`142/1.1`), one review round fixed (`143/1.1`). Build, tests and the
iOS compile pass. Nothing has been tried on a phone.

**Still open:** removing `:Capture` waits for accuracy evidence from real talks; creating or editing projects, areas, resources and notes needs
new Gemini apply scripts; search and the voice's read-ahead do not see pending changes; the review fixes have not been reviewed again; the
`jarvis` skill must be pasted into Gemini again for withdrawals to work.

## The idea (owner)

The inbox (`:Capture` nodes that only Gemini files) goes. An outbox on the phone takes its place. It may change anything in PARA and GTD,
and screens, voice and reminders show the result at once, marked pending. A change becomes final only after review.

## The design

1. **Words first.** Every talk is saved on the phone as you said it, before any model reads it.
2. **Typed changes.** A model turns the words into changes. Code checks each one: the item exists, the date parses, the operation is allowed. Anything unsure stays a note and changes nothing.
3. **Shown at once.** Changes are laid over your confirmed records, marked pending. Creating, moving and editing all show.
4. **Side effects wait.** A pending drop, archive, merge or later date is shown (struck through or beside the old one), but the old reminder or deadline still fires until you approve. New reminders may ring, labelled unconfirmed.
5. **You review.** Approve, edit or reject. Calendar and deadline items the same day, the rest in the daily review. Rejecting a parent shows its children first. Nothing expires by itself.
6. **Then final.** Approval writes it to the database. At first Gemini applies it with the existing scripts, sent only after approval; later the phone can.

## What exists and what is missing

| Exists | Missing |
|---|---|
| A change log on the phone (`PhoneChanges.kt`) laid over the last read (`Overlay.kt`) | A "waiting for your review" state: changes are sent the moment they are made |
| Done, skip, later, remind, journal, some reorganisations | Move, rename, convert, undo show nothing; no create or edit of projects, areas, resources or notes |
| Screens and the reminder planner read the overlaid view | Search and the voice's read-ahead do not |
| Temporary ids for added tasks and reminders | The database gives the task a different id, so later pending changes lose it |

## Faults in today's code (worth fixing either way)

- A sent change nobody settles is deleted after 14 days (`PhoneChanges.kt`, `UNSETTLED_MAX_AGE_MS`).
- When the database reports no unsettled changes, every sent change is marked applied (`GraphSyncUseCase.kt`). A recreated database would report that too.
- A change Gemini has a question about disappears from the view (`Overlay.kt`, `NEEDS_ASKING`).
- A pending drop or terminate removes the planned reminder before anyone has checked it (`Overlay.kt`, `hideItem`).

## Risks

- **Free models may pick the wrong item or date.** This is the riskiest assumption, so it is measured before anything depends on it.
- **A lost or reinstalled phone loses the outbox.** App files are not backed up. A disposable copy in the database or an export is needed; that does not make the database core.
- **Changes the phone already writes directly** (ticks and other one-tap actions) stay final at once. Voice guesses always go through review.

## Order

| Step | What | The inbox |
|---|---|---|
| O1 | Fix the four faults above | stays |
| O2 | Turn real talks into typed changes, apply nothing, compare with what Gemini filed | stays |
| O3 | Outbox with words, pending state and review screen, for the operations the overlay already shows | stays beside it |
| O4 | One function that applies any change to the tree, with permanent ids and dependencies; then the missing operations | stays beside it |
| O5 | Backup of the outbox, then remove `:Capture` from the phone and the skill, after filing what is left | gone |

If O2 shows free models are not accurate enough, the raw words go to Gemini to interpret instead, and the rest of the design holds.
