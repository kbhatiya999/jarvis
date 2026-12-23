# Review notes: corrections for the building chat

The reviewing chat adds corrections here. The building chat reads this file **before every commit** and before
reporting a to-do as done, then sets the state of each row. Commit this file with the work that answers it.

States: **open**, **fixed** (give the commit), **recorded** (noted as not done, in the handover), **not agreed** (give the reason).

## Standing rules

- One to-do per commit. The message names it with its link (for example `docs/design-v2/todos.md#t22`), says what changed,
  and what is not done or not tried.
- Build only what the to-do says. Anything extra, or anything left out, is written in the message and the handover.
- "Done" needs the to-do's **Proof**. Without it, say "built, not tried".
- Do not rewrite commits that were already reviewed unless the owner asks.

## Corrections

| # | From | What | State |
|---|---|---|---|
| 1 | [T10](todos.md#t10), `6fb1a23` | Starting Payment mode cancels unread reminder and "Missed" notices (`PaymentSwitch.enter`). Keep them, or record it as an owner question. | open |
| 2 | [T10](todos.md#t10), `6fb1a23` | A "Missed" notice can show its text on a locked phone. Cover it under [T14](todos.md#t14). | open |
| 3 | [T10](todos.md#t10), `6fb1a23` | An item finished or deleted while the phone was off is still reported "Missed". Record it. | open |
| 4 | [T13](todos.md#t13), `7eb1638` | Voice `BLOCK_ITEM` does not look the item up, so a name matching nothing is still "marked as blocked". Fail like `voiceMark` does. | open |
| 5 | `6fb1a23`, `7eb1638` | Commit messages have no to-do link or description. Add a commit-to-to-do table in `docs/handover/144-three-fixes.md`. | open |

## Questions for the building chat

- Did `tilt:build` pass for these commits? If it was not run, say so.
- Offline, can a voice edit claim more than "kept on your phone"?
