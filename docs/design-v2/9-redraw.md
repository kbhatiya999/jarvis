# One screen that redraws itself (round 4, 2026-12-24)

[Pictures](9-redraw-mockups.html), invented data. The redrawing screen is accepted by proxy (ADR-031); the persona moments (ADR-032, ADR-034) are not yet judged. Nothing is built.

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

Components: `Why`, `Say`, `DayLine`, `Quote`, `Choice`, `Step`, `Do` (at most one, green), `Quiet`, `Reply` (at most three), `Did` (with Undo).

## Rules or model

**The model picks, the phone draws:** at most an intent and item ids, so it cannot invent a button. Rules draw the morning, "swamped", "what did I say" (phone search), replies, Undo and dates; a model only reads unmatched free words, topics and plans.

**When it redraws:** only on opening or after your own action, never under a finger about to tap. A late answer adds "Show" to the why line and waits. Anything big or outward is shown first.

## What a full morning shows

At most one card, three day lines and two quiet doors. The open total is never shown, and the card's thing is not repeated.

1. **Card**, the first that exists: a fix your own things cannot work without; something dated due today or late; a question; the next timed thing; the best to-do.
2. **Day lines:** timed things today, then other things due or late, then people who are late answering. More than three: "and 4 more today".
3. **Doors:** questions (if not the card), then things to hand over, when above zero.

T101 changes `NextStep` to this order.

## Hand over, questions, Gemini warnings

Hand over is a list on this screen; questions are a choice, one at a time (Answer in Gemini, Take it back, Not sure). A Gemini warning becomes the card only when something of yours cannot work.

## Look and persona

One neutral look, light and dark, following the phone. Nothing behind text, no persona colours.

With one switch, **Fan extras** (off at first), a persona appears in three places:

- the reminder card (Done beside Open): a small picture, sound only on Play;
- something done: tick, picture, one stored line, silent;
- **Fan corner**, opened from Everything: pictures, clips, sounds, sources.

No model call. Not on a locked screen, in Payment mode, a call, Do Not Disturb or quiet time, nor for private items. Packs, import, Sources and the Persona Studio stay; a pack's colours go unused.

## Full-screen views (ADR-034)

| View | When | How often |
|---|---|---|
| Due reminder | its time comes | once each; 3 a day, 30 minutes apart |
| Urgent | important, bill or medicine, due | once, again after 10 minutes; uncapped |
| Finished | you finish a project or a full-screen reminder | once a day |
| Asked for | voice or Fan corner | whenever you ask |

Over the cap or blocked: the plain card or notification.

- **Locked:** a full-screen notification opens our own screen. It needs Android's permission, on by default since Android 14 outside Play's rules, and you can revoke it; then Android shows a heads-up ([limits](https://source.android.com/docs/core/permissions/fsi-limits)).
- **In use:** Android shows only a heads-up for such a notice ([guide](https://developer.android.com/develop/ui/views/notifications/time-sensitive)), so we draw an overlay ("Show over other apps"). Apps can [hide overlays](https://developer.android.com/privacy-and-security/risks/tapjacking).
- **Leaving:** Close, Back, or by itself after 20 seconds (60 locked). Nothing is completed by closing.
- **Blocked:** Fan extras off, permission missing, Payment mode, call, Do Not Disturb, car mode, media playing, payment app in front, front app unknown, private item. Locked and private reads "Important reminder".
- **Limits:** the front app is known only with accessibility on. Driving without car mode cannot be detected.

## Cost and offline

Estimates: taps and search cost no call; typed free words one call (about 1,500 tokens in, 100 out); speech no extra call; a plan one (2,000 in, 500 out). One Groq model's [limits seen 2026-12-01](../archive/2026-12-05/handover/20-free-tier-framework.md) allow about 120 typed redraws a day. Offline or out of quota, words are kept, with Undo.

## Open

- The talk circle's hold and slide gestures: keep?
- The Gemini persona skill changes how Gemini talks. Leave it?

## Build steps

T101–T120, with their order, are in [todos.md](todos.md#redraw).
