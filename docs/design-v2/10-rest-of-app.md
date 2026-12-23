# The rest of the app (round 6, 2026-12-24)

The redrawing work covered My day, the persona views, clips, songs and step plans. Most other screens only changed colour. This is the audit of the rest. [Pictures](10-rest-mockups.html), invented data. A proposal: **nothing is removed without a yes**.

**65 screens and sheets:** Fold into the screen 15, Merge 16, Advanced 13, Restyle 13, Remove 8. Remove is only a proposal.

- *Fold*: no page of its own; you say or type it and the screen draws it.
- *Merge*: joins another page. *Advanced*: behind one door in Settings. *Restyle*: stays, in the new look.

**Worst three for an ordinary person:** (1) set-up and repair, spread over three screens; (2) the Gemini screens with Hand over, where the trial found a circle and a wall of buttons; (3) the Working-on family (PARA, projects, parts of life, horizons), the same things on four pages in unfamiliar words.

| Screen or sheet | Verdict | Note |
|---|---|---|
| First key screen (`KeyScreen`) | Restyle | Only wall left; say what a key is and how to get one. |
| Finish setup (`SetupGateScreen`) | Merge | One **Set up**, one step a screen. |
| Set up Jarvis (`SetupScreen`) | Merge | Same **Set up**. |
| Setup and repair | Fold into the screen | Say what is wrong; four plain choices. |
| Settings | Restyle | Five rows. |
| Permissions | Fold into the screen | Ask one when needed; full list in Advanced. |
| Phone & privacy (hub) | Remove? | Two rows; no page needed. |
| Privacy | Restyle | Becomes **Your data**. |
| Memory & data (hub) | Merge | Into Your data. |
| Export memory | Merge | Into Your data. |
| Memory | Advanced | Connection and database tools. |
| Memory login | Advanced | Also a set-up step. |
| Phone copy snapshot (`AdvancedScreen`) | Advanced | For repair only. |
| Convert earlier memory | Remove? | One-time move; keep until you have done it. |
| Gemini & accounts (hub) | Merge | One **Gemini** page: ready or not. |
| Google accounts | Merge | Into Gemini. |
| Connector | Fold into the screen | A set-up step. |
| Skill | Fold into the screen | The **Update Gemini** card. |
| Gemini automation (experimental) | Advanced |  |
| Hand over | Fold into the screen | List shape (drawn in 9-redraw, part 5). |
| Queue sheet | Merge | Into Hand over. |
| Change-before-sending dialog | Fold into the screen | The **Change** choice. |
| Google Home wake (`RoutineScreen`) | Advanced |  |
| Quiet & voice (My day) | Restyle | Day start, quiet hours, speak aloud. |
| Voice (`TalkingScreen`) | Merge | Into Quiet & voice. |
| Limits and last 7 days | Advanced |  |
| Languages | Restyle | A row under Voice. |
| Look (hub) | Remove? | Two rows. |
| Appearance | Merge | Three choices in Settings. |
| Persona plugins | Merge | Into Fan corner. |
| More (hub) | Remove? | Becomes **Advanced**. |
| Models & keys (hub) | Remove? | Into Advanced. |
| Models, with model and key panels | Advanced | Out of keys must show a card. |
| Allowed models | Advanced |  |
| API keys | Advanced |  |
| Usage (`CallsScreen`) | Advanced |  |
| Diagnostics | Advanced |  |
| Logs | Advanced |  |
| Self-check | Fold into the screen | Runs when you say something is broken. |
| Help | Fold into the screen | Ask "how do I"; short answers stay offline. |
| Ready check dialog (`PreflightDialog`) | Fold into the screen | A card with the fix. |
| Payment mode dialog | Restyle |  |
| Code dialog (`CodeDialog`) | Remove? | No caller found. |
| Everything panel (`OrbPanel`) | Restyle | One page, six rows. |
| Orb arc (`ThumbOrb`) | Remove? | Bar plus Everything replace it; hold-to-add needs a home. |
| Orb help sheet (`LivingSettingsSheet`) | Remove? | Still mentions the second circle. |
| Calendar | Restyle | **Coming up**: days as lines. |
| Calendar sheets (jump, new date, drop, cancel, edit) | Fold into the screen | Choice shape. |
| To do (`EngagePane`) and its filter | Restyle | Four chips, one list. |
| GTD choices sheet | Fold into the screen | Choice shape. |
| List, and "Not this" sheet | Restyle | Sheet becomes choices. |
| PARA pillars and folder, move, extract sheets | Merge | **Working on**. |
| Projects | Merge | Into Working on. |
| Project | Restyle | Next step first. |
| Part of life (`AreaPane`) | Merge | Into Working on. |
| Maybe later (`SomedayPane`) | Merge | Into Working on. |
| Horizons | Advanced | Goals; reached from Working on. |
| To sort (`InTrayPane`) | Fold into the screen | One question at a time. |
| Weekly look-back (stepper and review) | Fold into the screen | Steps shape. |
| Day plan | Fold into the screen | Steps shape: "plan my day". |
| Journal | Restyle |  |
| Item sheet and item page | Merge | One item view. |
| Capture sheet | Merge | The box in the bar. |
| Search / Ask | Fold into the screen | Dated lines on the screen. |
| Talk (`CoachPane`) | Restyle | The same bar at the bottom. |

Already redrawn, not counted: My day, Fan corner, Sources, songs, clip view, step plan, reminder card, full-screen alert.

## Could not check

- Nothing run or seen on a phone; no screenshots. Judged from code names, titles and partly read files, plus the 2026-12-24 trial in [8-screens.md](8-screens.md), which predates the recent builds.
- "No caller found" and reachability come from text search.
- Sheets inside large files (calendar 1,441 lines, Hand over 575) may be missed.
- Whether each restyled screen reads well in light and dark.
- Quick tiles, notifications and system permission pages are not audited.

To-dos: [todos.md](todos.md#rest), T127–T136.
