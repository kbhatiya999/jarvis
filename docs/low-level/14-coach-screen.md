# 14 · The coach gets a home screen and subtitles

Back to [the overview](README.md). Written 2026-12-22 for discussion, from the code (an agy review of this timed out). Nothing is built.

## Today

- Both sides of a voice talk already arrive as they happen (`onUserText`, `onJarvisText`) and are written into a thread per talk
  (`Chats.Writer`).
- That thread is shown only on the Coach page (`CoachPane`). The app opens on Calendar. Elsewhere you see a status word at most.
- A line spoken with the Martin James voice through `Speaker.say` writes nothing to the thread.

## Proposed

One **conversation feed** in the domain that every voice publishes to, whoever started the talk. Screens only show it.

```text
state:   idle · listening · thinking · speaking · cannot (why)
line:    who (you, Jarvis) · text so far · final or still arriving · cut off
```

**The coach screen is home.** From top to bottom: the persona, large; two or three lines of subtitles, yours and Jarvis's, the current one
brightest; one thing Jarvis needs from you, if any; the orb. Swiping up shows the whole talk. On the unfolded phone, the coach is on the
left and what it is talking about (the task, the day) on the right.

**Subtitles elsewhere:** a single line above the orb on every screen while a talk is on.

**Not shown:** private items on a locked screen, anything during Payment mode, model names, token counts or tool calls.

## Order

| Step | Do |
|---|---|
| S1 | The feed: today's writer behind a domain port, and `Speaker.say` publishes to it too |
| S2 | The subtitle line above the orb |
| S3 | The coach screen, made the first screen |

## Open with you

Does the coach screen replace Calendar as the first screen, or only when a talk is on?
