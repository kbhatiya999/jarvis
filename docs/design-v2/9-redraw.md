# One screen that redraws itself (round 2, 2026-12-24)

Pictures: [9-redraw-mockups.html](9-redraw-mockups.html), invented data. Accepted by the `human` agent (by proxy) to be built; nothing is built yet. Follows [8-screens.md](8-screens.md).

## The screen

- **Top: reading.** One line saying why it changed, one sentence, then the content as type and space.
- **Bottom: thumb.** At most one green action, two or three ready replies, then the bar.
- **The bar never moves:** My day (always returns there), the box, the talk circle, and **Everything** (today's Show all). No message can redraw it.
- **Listening** is a word at the top, always visible; a tap stops it, another starts it. It replaces the second circle. Quiet-for-a-while and Payment mode stay in Settings, Everything and the quick tile.

| Shape | Used for |
|---|---|
| day | morning, after "swamped" |
| list | what you said, bills, hand over |
| choice | when to bring back, what to move, a question |
| steps | a plan, one step at a time (not drawn yet) |

## Catalogue (A2UI-shaped)

Messages keep [A2UI 1.0](https://a2ui.org/specification/v1.0-a2ui/) names: `createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`, and `action` for a tap. A component is `{id, component, …}`; values bind with `{"@path": "/…"}`. Example: `{"id":"do","component":"Do","label":"I paid it"}` plus its action. Our own catalogue (`jarvis/1`), our own Compose code, no library yet.

| Component | Fields |
|---|---|
| `Why` | text |
| `Say` | text, carePart |
| `DayLine` | when, title, note, tone (plain, care, faint) |
| `Quote` | words, saidOn |
| `Choice` | label, detail, action |
| `Step` | number, of, title, state |
| `Do` | label, action (at most one; green) |
| `Quiet` | label, action |
| `Reply` | words, action (at most three) |
| `Did` | text, undoAction |

## Rules or model

**The model picks, the phone draws.** A model returns at most an intent and item ids. The phone fills the shape from its own data with fixed wording, so private text need not leave it and a bad answer cannot invent a button.

| By rule, no model | By model |
|---|---|
| Morning screen and its sentence (`NextStep`, templates) | Understanding free words that no rule matches |
| "I'm swamped today" (`NextStep.swamped`) | Picking which topic "that thing" means |
| "What did I say about X": phone search, exact words | A plan's steps |
| Ready replies, Undo, dates, why line | |

**When it redraws:** only on opening or after your own action, never under a finger about to tap. A late answer adds "Show" to the why line and waits. Anything big or outward is shown first.

## What a full morning shows

At most one card, three day lines and two quiet doors. The open total is never shown, and the card's thing is not repeated.

1. **Card**, the first that exists: a fix your own things cannot work without; something dated due today or late; a question; the next timed thing; the best to-do.
2. **Day lines:** timed things today, then other things due or late, then people who are late answering. More than three: "and 4 more today".
3. **Doors:** questions (if not the card), then things to hand over, when above zero.

Today's `NextStep` puts questions and timed things ahead of due to-dos; T101 changes that.

## Hand over, questions, Gemini warnings

- **Hand over** is a list on this screen, from its door or Everything: the fix, questions, changes to check, the count, Send to Gemini, More.
- **Questions** are a choice, one at a time: Answer in Gemini, Take it back where possible, Not sure.
- **Gemini warnings** become the card only when something of yours cannot work (**Update Gemini**, then **Check Gemini now**). Otherwise they sit at the top of Hand over.

## Cost, per redraw

Estimates.

| Case | Calls | Tokens |
|---|---|---|
| Open, tap, reply, swamped, search | 0 | 0 |
| Typed free words | 1 small call | about 1,500 in, 100 out |
| Spoken | 0 extra: the live talk's tool call names the shape | as today, plus about 200 |
| Plan as steps | 1 | about 2,000 in, 500 out |

One Groq model allows 8,000 tokens a minute and 200,000 a day ([limits seen 2026-12-01](../archive/2026-12-05/handover/20-free-tier-framework.md)): about 4 typed redraws a minute, about 120 a day. Gemini Flash (20 requests a day) is not used for redraws.

## Offline or out of quota

The zero-call row works. Free words are kept as said, with Undo: "Kept. I'll sort it when I'm back online."

## Decided by proxy

Talk circle beside the box. No second circle. "Swamped" asks first, then offers Undo. After keeping something, only Undo. Any quoted line opens; nothing found is said plainly.

## Open

Do the talk circle's hold and slide gestures stay as they are?

## Build steps

T101–T111, with their order, are in [todos.md](todos.md#redraw).
