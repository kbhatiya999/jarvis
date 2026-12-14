# 001 Clarify shows a bare item code with no context

**Status:** Partly fixed in 87/6.1 (items 1, 2 and the AI summary; 3 to 5 still open; compiled and tests pass after the merge) · **Found:** 2026-12-14, on the Pixel/Fold, In-Tray "2 of 2" · **Severity:** High
**Layer:** GTD · In-Tray (requirements section 8) · **Fix plan:** not numbered yet (needs a plan number in `docs/handover`)

## What the owner saw

The In-Tray card read: *"Regarding the overdue release testing task (TASK-32), remind/schedule for later in 30 minutes."*
under "Is it actionable? Yes / No". The owner does not know what `TASK-32` is, so cannot clarify the item. Nothing on the card says
which task it refers to, what else is linked to it, or where the capture came from.

## Why it happens (from the code)

- The card draws only `TrayItem(id, title, detail)` (`app/.../living/LivingV2.kt:41`; card at `HorizonsPane.kt:161`). The only extra
  line is `detail` ("Quick capture", "Inbox note", "Back from a tickler").
- The text is a raw capture that **mentions an item code** (a spoken or typed "remind me about TASK-32"). Nothing resolves the code
  to the item it names. The phone already holds the catalogue (`memory.livingCatalogue()`), so the title is available offline.
- The capture is a *request about another item* ("remind later in 30 minutes"), not a new thing. The In-Tray asks "Is it actionable?"
  as if it were a fresh thought, which is the wrong question for it.
- No link from the capture to nodes exists on the phone read path: `trayItems()` (`LivingV2.kt:196`) maps rows to title and detail
  only. `FROM` / `ABOUT` / `IN` relations (`docs/SCHEMA.md`) are not read for the tray.

## Wanted (owner, 2026-12-14)

1. **Resolve codes in the text.** Every item code in a capture (`TASK-32`, `ROUTINE-25`...) shows as its title, tappable, in the card.
2. **A readable "Attached" block** under the card: the nodes connected to this capture or to the items it mentions, each as
   title + kind + where it lives (Project / Area / Resource) + due date and status. No ids or Cypher words on screen.
3. **Where it came from:** voice or typed, when, and in which conversation, in plain words.
4. **Smarter question when the capture is about an existing item:** offer the item's own actions (reschedule, do now, drop) next to
   Yes / No, instead of only the generic clarify.
5. **Later, with embeddings:** a "Looks related" block of similar notes and items, shown beside the attached nodes and labelled as
   a guess. Leave room for it now: one list of `{title, kind, why}` rows, where `why` is "linked" or "similar".

## Done when

- A capture containing `TASK-32` shows the real title of `TASK-32` and its attached nodes on the In-Tray card, offline.
- A guard test fails if the In-Tray card is built from title text alone (no resolution step).
- `docs/ui-design/requirements.md` section 8 states the Attached block and the context rule; `docs/SCHEMA.md` is touched only if a
  new read of relations needs a new property (it should not).

## Related

- Requirements section 8 (In-Tray), section 1a (always know the layer).
- The Gemini prompt tells it about `TASK-32` by code (`GeminiPromptComposer.kt:34`), which is probably how the code got into the
  capture. Captures made by Gemini or the coach should write the item's **title** beside the code. Worth a prompt change and a hash bump.
