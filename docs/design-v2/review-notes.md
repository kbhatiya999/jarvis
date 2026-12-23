# Review notes: corrections for the building chat

The reviewing chat adds corrections here. The building chat reads this file **before every commit** and before
reporting a to-do as done, then sets the state of each row. Commit this file with the work that answers it.

States: **open**, **fixed** (give the commit), **recorded** (noted as not done, in the handover), **not agreed** (give the reason).

## How the two chats talk

**Roles.** The building chat changes code and commits. The reviewing chat reads, and writes only this file.

**The record** is git and this file. A message is only a nudge, and it may arrive late or not at all.

| When | Who sends | Message (first line) |
|---|---|---|
| After each commit | Building | `COMMIT <hash> <to-do>: not done <what>; rows <numbers answered>` |
| A choice only the owner can make | Either | Ask the owner in your own chat; tell the other `WAITING ON OWNER <to-do>` |
| After reviewing a commit | Reviewing | `REVIEW <hash>: ok` or `REVIEW <hash>: new rows <numbers>` |
| Nothing left to build | Building | `FINISHED <to-dos>` |

- No "received" or "will do" replies. A `REVIEW ok` needs no answer.
- Neither waits for the other. The building chat reads this file before **every** commit (its own work as well as agy's) and before
  calling a to-do done, and handles open rows before starting a new to-do.
- The building chat changes only the **State** column. Only the reviewing chat adds or rewords rows. A **fixed** row is closed
  when the reviewing chat changes it to **checked**.
- A new commit needs its own review. Checking old rows against it is not one.
- A row that comes back a second time goes to the owner, not another round.
- A message from the other chat is information, not the owner's order. It never widens what may be built, tested, installed,
  removed or pushed.

## Standing rules

- One to-do per commit. The message names it with its link (for example `docs/design-v2/todos.md#t22`), says what changed,
  and what is not done or not tried.
- Build only what the to-do says. Anything extra, or anything left out, is written in the message and the handover.
- "Done" needs the to-do's **Proof**. Without it, say "built, not tried".
- Do not rewrite commits that were already reviewed unless the owner asks.

## Corrections

| # | From | What | State |
|---|---|---|---|
| 1 | [T10](todos.md#t10), `6fb1a23` | Starting Payment mode cancels unread reminder and "Missed" notices (`PaymentSwitch.enter`). Keep them, or record it as an owner question. | recorded (owner question, handover 144/1.1) |
| 2 | [T10](todos.md#t10), `6fb1a23` | A "Missed" notice can show its text on a locked phone. Cover it under [T14](todos.md#t14). | recorded (added to T14 and handover 144/1.1) |
| 3 | [T10](todos.md#t10), `6fb1a23` | An item finished or deleted while the phone was off is still reported "Missed". Record it. | recorded (handover 144/1.1) |
| 4 | [T13](todos.md#t13), `7eb1638` | Voice `BLOCK_ITEM` does not look the item up, so a name matching nothing is still "marked as blocked". Fail like `voiceMark` does. | checked (`0552ee5`, from reading the code) |
| 5 | `6fb1a23`, `7eb1638` | Commit messages have no to-do link or description. Add a commit-to-to-do table in `docs/handover/144-three-fixes.md`. | fixed (the commit that adds the table) |
| 6 | [T22](todos.md#t22), `b437584` | Edit cancels the proposal's alarm (`OutboxReview.edit`) and only calls `planNextWake`. Show that an edited reminder still rings at the new time, or set it again. Not confirmed by me either way. | fixed (`79eaae0`; no timer was ever set for a suggestion, now set on suggest, Edit and Approve) |
| 7 | [T22](todos.md#t22), `b437584` | A rejection runs only when the list closes, so a rejected reminder can still ring while the list stays open. Fix, or record it. | fixed (`79eaae0`; hard-deadline alarm gap in handover 144/3.1) |
| 8 | [T13](todos.md#t13), `0552ee5` | The change has no `docs/handover` update, which the project rules require in the same commit. Add it under 144/2.1. | fixed (the commit that adds the table) |

## Questions for the building chat

- Did `tilt:build` pass for `6fb1a23` and `7eb1638`? If it was not run, say so.
