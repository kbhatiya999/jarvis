# What the owner has asked for

Collected 2026-12-24 from this chat and the "Orb interaction tweaks (fork)" chat. Every design is checked against this page. Newer wins over older. Dates are month-day, 2026.

"Check" marks what the redesign (`12-whole-app.md`) does not yet clearly meet.

## Behaviour

| Asked | When | Check |
|---|---|---|
| Never make a date or structure decision nobody chose. Changes are the working truth but marked temporary until reviewed. | 12-05, 12-22 | check |
| Hand over is two-way, in one temporary conversation, deleted once settled; no pretend choices. | 12-22 | check |

## Voice

| Asked | When | Check |
|---|---|---|
| Subtitles of what it hears and says; the coach deserves its own main place. | 12-22 | check |

## Look and feel

| Asked | When | Check |
|---|---|---|
| Revolutionise the whole app; deleting is allowed; experts bring needs, the designer designs. | 12-24 | |
| Settings are disliked: ship about a third; frequent things fast; organised by what people need, not by technology. | 11-28 to 12-22 | check |
| Show visibly anything the person must do. | 12-22 | |
| One right hand: the thumb must not hide choices; no long hold while choosing. | 12-23 | |
| The persona stays out of the app's look; it may take full-screen views over other apps and give surprise clips and songs. | 12-23, 12-24 | |
| Removals need the owner's yes. Approved: dead code and extra settings screens. Keep Google Home wake and both on-device voices until picked by ear. | 12-22 | |
| Question whether an inbox should exist at all. | 12-22 | |

Reversed by later instructions: the persona stage behind screens; the orb, its arc and second orb as the main control; separate Today, Structure and Plan ahead pages.

## Building it

- Free tiers only; mix providers and keys to spread load.
- Hexagonal; the domain is protected and holds the GTD and PARA actions and skills. Nothing core lives in the database.
- One established pattern for decisions that gate behaviour; no scattered checks.
- Android first; shared code keeps compiling for iOS. Builds only through `mise` and `tilt` tasks.
- Build directly; tests and installs when the owner asks.
- The `human` agent is the owner's proxy for product choices.
- Every GTD and PARA action is listed, marked Jarvis, Gemini or not yet, and rated by the delay it may take; decisions are staged so no one call decides too much.
- Persona assets only: pictures, GIFs, audio, video, text and a voice model, as replaceable combinations.

## From older sessions

Said before these two chats. Not used to judge the design unless the owner says they still hold.

| Asked | When | Check |
|---|---|---|
| Active, not passive: for a reminder, gather context ahead and make sure the goal is met, not just ring at the time. | 11-18, 11-28 | check |
| It helps get past hurdles: what to prepare, when to start, flexible check-ins that move when something is missed. | 11-28, 11-29 | check |
| Show what it decided and what it did, including tools and failures. | 11-18, 11-28 | check |
| Intelligent about when to speak; no noisy or unplanned talk. | 12-02 | |
| No speaking limits or cooldown by default; quiet hours are several ranges, set by the person; speaking on calls is a setting. | 11-28, 11-29 | check |
| Offload heavy work to Gemini first, as a choice always offered; the phone still does what it can. | 11-29, 11-30 | check |
| Goals at many ranges, from today to a lifetime. | 12-02 | check |
| Routines are flexible and can be redone with the future in view. | 12-02 | check |
| A journal that can be private; ask before the AI reads it. | 11-29 | check |
| Very human and intelligent; long talks; never feel it will miss or mishear. | 11-30 | |
| Let me finish speaking; keep what was said if cut off; I can interrupt it; it must not interrupt itself. | 11-29, 11-30 | check |
| Works from the locked phone, by wake phrase. | 11-15, 11-30 | check |
| Change modes, quieten and switch to Gemini by voice or typing. | 11-29, 11-30 | |
| English and Hindi by default. | 11-18 | check |
| Low delay; the persona voice runs on the phone and sounds human. | 12-22 | |
| More interactive, more immersive, more spacious and modern. | 12-13 | check |
| No full-width buttons anywhere. | 12-03 | check |
| Buttons look like buttons, in one central style, with 3-4 colours by purpose. | 11-28 to 12-03 | check |
| Things grouped in blocks. No blue-outline-on-black cards. | 11-29, 12-03 | check |
| All text can be selected and copied. | 11-28 | check |
| Light by default was asked; later: light, dark or follow the phone. | 11-29, 12-24 | |
| Guided flows: one step at a time, little text, no long scrolling. | 12-03 | |
| Set-up is one flow, step by step, followed blindly; no dead ends or repeated steps. | 11-27, 12-22 | check |
| Never open links by itself; give the exact link or file to tap. | 11-16, 11-21 | |
| Must not break payment apps (no overlay over them). | 12-21 | |
| Several Gemini accounts are supported and the right one is checked. | 11-29, 12-21 | check |
| Never delete data without a backup first. | 11-28 | check |
