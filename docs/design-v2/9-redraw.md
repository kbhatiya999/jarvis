# One screen that redraws itself (round 5, 2026-12-24)

[Pictures](9-redraw-mockups.html), invented data. Screen accepted by proxy (ADR-031); persona moments and the plan steps not yet judged. Build status is in the to-dos.

## The screen

- **Top: reading.** One line saying why it changed, one sentence, then the content as type and space.
- **Bottom: thumb.** At most one green action, two or three ready replies, then the bar.
- **The bar never moves:** My day (always returns there), the box, the talk circle, and **Everything** (today's Show all).
- **Listening**, a word at the top: tap to stop or start. It replaces the second circle.

| Shape | Used for |
|---|---|
| day | morning, after "swamped" |
| list | what you said, bills, hand over |
| choice | when to bring back, what to move, a question |
| steps | a plan, one step at a time (part 9, not yet judged) |

## Catalogue (A2UI-shaped)

[A2UI 1.0](https://a2ui.org/specification/v1.0-a2ui/) message names (`createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`, `action`), our own catalogue `jarvis/1`, our own Compose code, no library yet.

`Why`, `Say`, `DayLine`, `Quote`, `Choice`, `Step`, `Do` (at most one, green), `Quiet`, `Reply` (at most three), `Did` (with Undo).

## Rules or model

**The model picks, the phone draws:** at most an intent and item ids, so it cannot invent a button. Rules draw the morning, "swamped", "what did I say" (phone search), replies, Undo and dates; a model only reads unmatched free words, topics and plans.

**When it redraws:** only on opening or after your own action, never under a finger about to tap. A late answer adds "Show" to the why line and waits. Anything big or outward is shown first.

## What a full morning shows

At most one card, three day lines and two quiet doors. The open total is never shown, and the card's thing is not repeated.

1. **Card**, the first that exists: a fix your own things cannot work without; something dated due today or late; a question; the next timed thing; the best to-do.
2. **Day lines:** timed things today, then other things due or late, then people who are late answering. More than three: "and 4 more today".
3. **Doors:** questions (if not the card), then things to hand over, when above zero.

## Hand over, questions, Gemini warnings

Hand over is a list on this screen; questions are a choice, one at a time (Answer in Gemini, Take it back, Not sure). A Gemini warning becomes the card only when something of yours cannot work.

## Look and persona

One neutral look, light and dark, following the phone. Nothing behind text, no persona colours.

With one switch, **Fan extras** (off at first), a persona appears in three places:

- the reminder card (Done beside Open): a small picture, sound only on Play;
- something done: tick, picture, one stored line, silent;
- **Fan corner**, opened from Everything: pictures, clips, sounds, sources.

No model call. Not on a locked screen, in Payment mode, a call, Do Not Disturb or quiet time, nor for private items. Packs, import, Sources and Persona Studio stay.

## Full-screen views (ADR-034, ADR-035)

Due reminder on a locked phone: full screen. Urgent while in use: small card and buzz, full screen after you finish, ringing if time is nearly up. Finished: full screen for big things only. At most two take-overs a day (three at the very most), not counting asked-for ones; then plain reminders. Never over a call, driving, paying, or an unknown front app.

Locked uses a full-screen notification ([limits](https://source.android.com/docs/core/permissions/fsi-limits)); in use Android shows only a heads-up ([guide](https://developer.android.com/develop/ui/views/notifications/time-sensitive)), so we draw an overlay. Close and Back always leave.

## Clips and songs

**Clips** surprise at a big finish (1 in 2) or the day's first open (1 in 4), once a day at most, inside the limit above; also when asked. Each plays once before any repeats. Never after bad news or anything you just said, when something is urgent, on a locked screen or over another app. **Not today** ends them for the day. Muted with captions until tapped, unless you allow sound.

**Songs**: Relax and Motivate, from two folders you choose; offered when swamped; never start alone; play on with the screen off.

**Today:** packs take `.mp4` clips (40 MB) and `.ogg` sound, with source and licence, no captions; folders also take mp3, m4a, wav; no background player. Your own media never goes into a release (T121).

## Cost and offline

Estimates: taps and search cost no call; typed free words one call (about 1,500 tokens in, 100 out); speech no extra call; a plan one (2,000 in, 500 out). One Groq model's [limits seen 2026-12-01](../archive/2026-12-05/handover/20-free-tier-framework.md) allow about 120 typed redraws a day. Offline or out of quota, words are kept, with Undo.

## Open

- The talk circle's hold and slide gestures: keep?
- The Gemini persona skill changes how Gemini talks. Leave it?

## Build steps

T101–T126, with their order, are in [todos.md](todos.md#redraw).
