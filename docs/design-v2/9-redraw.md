# One screen that redraws itself (round 3, 2026-12-24)

Pictures: [9-redraw-mockups.html](9-redraw-mockups.html), invented data. The redrawing screen is accepted by proxy (ADR-031); the persona moments (ADR-032) are not yet judged. Nothing is built. Follows [8-screens.md](8-screens.md).

## The screen

- **Top: reading.** One line saying why it changed, one sentence, then the content as type and space.
- **Bottom: thumb.** At most one green action, two or three ready replies, then the bar.
- **The bar never moves:** My day (always returns there), the box, the talk circle, and **Everything** (today's Show all).
- **Listening** is a word at the top, always visible; a tap stops it, another starts it. It replaces the second circle. Quiet and Payment mode stay in Settings and Everything.

| Shape | Used for |
|---|---|
| day | morning, after "swamped" |
| list | what you said, bills, hand over |
| choice | when to bring back, what to move, a question |
| steps | a plan, one step at a time (not drawn yet) |

## Catalogue (A2UI-shaped)

[A2UI 1.0](https://a2ui.org/specification/v1.0-a2ui/) message names (`createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`, `action`), our own catalogue `jarvis/1`, our own Compose code, no library yet.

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

**The model picks, the phone draws.** A model returns at most an intent and item ids. The phone fills the shape from its own data, so a bad answer cannot invent a button.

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

## Look and persona

One neutral look, light and dark, following the phone. Nothing behind text, no persona colours.

With one switch, **Fan extras** (off at first), a persona appears in three places:

- the reminder card: a small picture, sound only on Play;
- something done: tick, picture, one stored line, silent;
- **Fan corner**, opened from Everything: pictures, clips, sounds, sources.

Never needed, never over a button, no model call. Not on a locked screen, in Payment mode, a call, Do Not Disturb or quiet time, nor for private items. Packs, import, Sources and the Persona Studio stay; a pack's colours go unused.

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

## Open

- The talk circle's hold and slide gestures: keep?
- The Gemini persona skill changes how Gemini talks, not the app's look. Leave it?
- Other colour themes: retire (T117)?

## Build steps

T101–T117, with their order, are in [todos.md](todos.md#redraw).
