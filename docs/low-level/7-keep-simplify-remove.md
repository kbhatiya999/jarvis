# 7 · What to deepen, simplify and remove

Back to [the overview](README.md). Written 2026-12-22 from the code, from one point of view: **you hate settings, and you want the core
job done very well.** It is a proposal. Nothing is removed until you say so. Usage was not measured, so "rarely needed" is judgement.

**Core job:** catch what is on your mind, tell you the one thing to do now, remind you at the right time, and show what it needs from you.

## Make more sophisticated

| Part | Today | Better |
|---|---|---|
| Capture | Orb, voice, sheet and share each arrive their own way | One move, works offline, always shows "saved" and where it went |
| What now | `NowPicker` ranks; the reason is easy to miss | One card: the thing, why now, Done / Not now / Smaller step |
| Reminders | Several voice paths with different rules ("Headphones only" does not hold reminders) | One gate that every sound passes, and catch-up after Payment mode |
| What Jarvis needs from you | Spread over the setup gate, queue, preflight and settings | One "Needs you" list by the orb: permission off, text to paste, limit reached, a question |
| Talking | Model choice and voice are yours to manage | Jarvis picks the fastest model that works; answers start sooner |

## Simplify (the feature stays, the choice goes)

| Part | Today | Proposal |
|---|---|---|
| Settings | 132 stored properties; 18 rows on one settings page alone | Five daily controls on the orb, one "Setup" checklist, the rest decided for you |
| Daily controls | Spread over two orbs and several screens | Quiet, Listening, Speak aloud, How much Jarvis starts, My day; plus Stop everything |
| Models and keys | Models, allowed models, pins, own model name, free tiers | "Add a key". Jarvis picks and shows only trouble |
| Gemini | Accounts, connector, skill, automation, fill mode, browser switch | One "Connect Gemini" checklist |
| Voice | Voice, engine mode, language screens | "Phone voice" or "Martin James" |
| Privacy | Recordings, private notes per provider, private out loud | Safe defaults; "Delete recordings" stays |
| Looks | Theme, motion, persona, stage, essentials list | Persona only; motion follows the phone |
| Diagnostics | Usage, Logs, Advanced, Glossary as ordinary rows | Behind a long press on the version number |

## Remove (needs your yes)

| Candidate | Why | What you lose | Sure? |
|---|---|---|---|
| `SearchPane`, `AreasPane`, `ExplorePane` screen functions | No caller in the app; search, PARA and lists use other screens. Their files also hold code that is used, and a guard test reads them | Nothing you can see | High |
| Persona line sound path (`stageSound` is always off) | It never plays | Nothing today | High |
| One of the two on-device voices (`DirectVoice`, `MartinVoice`; about 1,850 lines with `RvcDsp`; 80 MB of voice files) | Two ways to do one thing | The one you like less | Pick by ear first |
| Glossary, essentials editor, free-tiers screen | Explains or arranges settings that would be gone | Little | Medium |
| Google Home wake automation (about 460 lines) | Taps another app's screens, so it breaks when that app changes | "Hey Google" wake | Only if you don't use it |
| Source-reading guard tests (41 files, about 2,600 of 27,800 test lines) | They pin how code is written, so they resist simplifying | Early warning on rules such as quiet mode | Go through them one by one |

**Keep:** the persona. It is why the app is yours. The Gemini hand-off also stays; it is how your memory gets written.

## The orb panel

A switch under the orb, **Show all**. Off: the orb works as now. On: it stays open so you can look without holding.

```
   left: the choices of the row you are on      straight vertical list, above the orb
                                                  Capture
                                                  Now
        [1 hour] [Till 6 pm] [Till 7 am]  ◀──     Quiet            Off
                                                  Listening        Active
                                                  Speak aloud      Headphones
                                                  Jarvis starts    Rarely
                                                  My day           23:00–07:00
                                                  Stop everything
                                                  Setup            2 need you
                                                        (orb)
                                                     [ Show all ]
```

Every row shows its current value, so you can read everything without opening anything. The second orb could then fold into this panel.

## Order of work

1. The panel, with current values (nothing removed).
2. "Needs you" list and one voice gate.
3. Settings down to the five and a Setup checklist.
4. Removals, one commit each, after your yes.
