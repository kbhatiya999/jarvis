# What the owner has asked for

From this chat and the "Orb interaction tweaks (fork)" chat, 2026-12-24. Only instructions that were put to use are kept; every design is checked against them. Dropped and older ones are in this page's git history.

"Used" means built in code or carried into the design. It does **not** mean the owner has tried it and found it works.

| Asked | Where it is used |
|---|---|
| Revolutionise the whole app; deleting is allowed; experts bring needs, the designer designs. | design (`12-whole-app.md`) |
| The persona stays out of the app's look; full-screen views over other apps, surprise clips and songs. | code and design |
| Changes are the working truth but temporary until reviewed (outbox). | code; **missing from the new design** |
| Subtitles of what it hears and says; the coach has its own main place. | code; **missing from the new design** |
| Show visibly anything the person must do. | design (repair card) |
| One right hand: the thumb must not hide choices; no long hold while choosing. | code (Talk button) and design (bottom bar) |
| Removals need the owner's yes. Keep Google Home wake and both on-device voices until picked by ear. | followed |
| Free tiers only; say what works offline. | code and design |
| Hexagonal; protect the domain; nothing core in the database. | code; partly (see the flaws register) |
| One pattern for decisions that gate behaviour. | code |
| Every GTD and PARA action listed and marked Jarvis, Gemini or not yet. | `docs/gtd`, `docs/para`, domain code |
| The `human` agent is the owner's proxy. | followed |

## Asked and not used yet

Not dropped: it needs the owner's word.

- Settings are disliked: ship about a third of them. (Extra screens were removed; the settings themselves were not cut to a third.)
- Hand over is two-way in one temporary conversation, deleted once settled.
