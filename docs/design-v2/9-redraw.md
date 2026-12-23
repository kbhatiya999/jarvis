# One screen that redraws itself (round 1, 2026-12-24)

Pictures: [9-redraw-mockups.html](9-redraw-mockups.html), invented data. A proposal: nothing is built or removed. Follows [8-screens.md](8-screens.md).

## The screen

- **Top: reading.** One line saying why it changed, one sentence, then the content as type and space.
- **Bottom: thumb.** At most one green action, two or three ready replies, then the bar.
- **The bar never moves:** My day, the box, the talk circle, and **Everything** (today's Show all). It belongs to the app, so no message can redraw it.

| Shape | Used for |
|---|---|
| day | morning, after "swamped" |
| list | what you said, bills |
| choice | when to bring back, what to move |
| steps | a plan, one step at a time (not drawn yet) |

## Catalogue (A2UI-shaped)

Messages keep [A2UI 1.0](https://a2ui.org/specification/v1.0-a2ui/) names: `createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`, and `action` for a tap. A component is `{id, component, …}`; values bind with `{"@path": "/…"}`. It is our own catalogue (`jarvis/1`), drawn by our Compose code. No A2UI library yet.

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
| `Did` | text, undoAction, notThatAction |

```json
{"updateComponents":{"surfaceId":"main","components":[
  {"id":"why","component":"Why","text":{"@path":"/why"}},
  {"id":"do","component":"Do","label":"I paid it","action":{"event":{"name":"done","context":{"id":"b1"}}}}
]}}
```

## Rules or model

**The model picks, the phone draws.** A model returns at most an intent and item ids. The phone fills the shape from its own data with fixed wording, so private text need not leave it and a bad answer cannot invent a button.

| By rule, no model | By model |
|---|---|
| Morning screen and its sentence (`NextStep`, templates) | Understanding free words that no rule matches |
| "I'm swamped today" (`NextStep.swamped`) | Picking which topic "that thing" means |
| "What did I say about X": phone search, exact words | A plan's steps |
| Ready replies, Undo, dates, why line | |

The "Last: get a second price first" sentence is the newest matching quote shortened by rule; else quote it whole.

**When it may redraw:** only after you act or on opening. A late answer waits while you touch, scroll or type; the why line then offers "Show". Back restores the last shape and your typed words. Anything big or outward is shown before it happens.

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

Everything in the zero-call row works. Free words are kept as said, with Undo, and the screen says "Kept. I'll sort it when I'm back online." Choices to date it still work.

## Open for the judge

- The talk circle sits in the bar instead of floating. Do its hold and slide gestures stay as they are?
- Where does the second circle (quiet, listening) live? Drawn nowhere here; not removed.
- "Swamped" asks first here; today it moves at once with Undo. Which?

## Build steps

- **T101** Screen model in `domain`: shape, lines, actions, why. No UI types. Done when tests give the four moments from invented data.
- **T102** Draw the day shape and the fixed bar in Compose behind a switch. Done when folded and unfolded match the pictures.
- **T103** Morning rule: new day returns to My day, sentence from templates. After T101, T102.
- **T104** Kept-it: choice shape, dated buttons, Undo, Not that. After T102.
- **T105** What-I-said: quotes from phone search, privacy rules kept. After T102.
- **T106** Swamped: propose, move, tick, Undo. After T102.
- **T107** Redraw guard and Back history. Done when nothing repaints under a finger.
- **T108** Intent-and-ids reply for free words; rules first, offline fallback. After T103–T106.
- **T109** Steps shape for a plan. After T108.
- **T110** JSON form of the catalogue, checked against A2UI 1.0; switch libraries only when its Compose renderer is stable.
