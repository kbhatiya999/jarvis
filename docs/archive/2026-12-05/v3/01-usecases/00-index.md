# Use cases: start here

Six long scenarios told from kb's side, each dry-run step by step through the query templates in
[../schema/02-queries.md](../../schema/02-queries.md), against the model in [../schema/01-model.md](../../schema/01-model.md).

They are built from how kb actually used Jarvis over ten days (466 messages): venting about a day that went wrong,
lying in bed instead of doing the dishes, guided chores at the sink one question at a time, office tickets with
blockers and release dates, price hunting, friends' advice, and saying "stop" to a reminder. **People, tickets,
employers, places and family details are fictional**; the patterns are real.

| # | Scenario | What it stresses |
|---|---|---|
| 01 | [A day that went sideways](01-day-went-sideways.md) | capture-and-split, attempts, essentials, `brief` / `today` / `check in`, "what did I miss" |
| 02 | [From the bed trap to a clean kitchen](02-bed-trap-to-clean-kitchen.md) | Situation, self Dynamics, speak-or-hold, guided execution with the `focus` slot, measurements, purchases that resolve hurdles, Lessons |
| 03 | [A critical ticket, from assignment to release](03-critical-ticket.md) | hard deadlines, backward planning, appointments, world rules on a calendar, blockers, waiting with probes, lapse |
| 04 | [Prices, a cafeteria lunch and the electricity bill](04-shopping-and-money.md) | Things, Quotes, categories and preferences, availability, monthly recurrence, cards, the phase-2 ledger |
| 05 | [A friend's dilemma and a senior's advice](05-people-and-views.md) | people, views held by others, stances, the "brain filter", private-by-default areas |
| 06 | [No, not like that](06-saying-no-and-corrections.md) | decline with topic boundaries, beliefs, corrections, pronouns, vault, secrets, duplicate people |

Each scenario ends with **what the dry run proved** and **gaps found**. The gaps are collected in
[99-gaps.md](99-gaps.md).

## How to read a dry run

Every step has:
- **kb:** what kb says, in his voice
- **Jarvis thinks:** how it splits the message and which role each idea plays
- **Queries:** a table of templates in execution order, with parameters and what each returns or changes
- **Jarvis says:** the reply

Conventions:
- **Symbolic ids** (`c:breakfast`, `e:1`) stand in for UUIDs.
- **`e:n` is the capture Event** written by W01 in that step. Every derived write passes it as `$event_id`.
- **Parameters left out are null.** `$now`, `$today` and `$local_time` come from the step's clock time
  (Asia/Kolkata).
- **"Dry run" means traced by hand** against the template text. Nothing here was executed against a database.
  The templates themselves compile on Neo4j 5 (`EXPLAIN`).

## The seed graph

The state every scenario starts from: the result of earlier weeks of use. Each scenario adds its own extra seed.

**Person:** `p:me` (kb). `pronouns: 'he/him'`, `timezone: 'Asia/Kolkata'`, `language: 'en-IN, hi-IN'`.

**Situation:** seven slots, all idle (`value: null`): activity, location, energy, day_mode, window, focus, company.

**Life areas** (standard Commitments; `slug` in brackets, parent after the arrow):

| Area | Slug | Notes |
|---|---|---|
| Work goes well | `work` | |
| Office → Work | `office` | |
| Health is looked after | `health` | |
| Food & digestion → Health | `food` | |
| Body & posture → Health | `body` | |
| Home runs smoothly | `home` | |
| Kitchen → Home | `kitchen` | |
| Supplies → Home | `supplies` | |
| Clothes & laundry → Home | `clothes` | |
| Relationships are cared for | `relationships` | |
| Family → Relationships | `family` | `default_visibility: private` |
| Friends → Relationships | `friends` | |
| Marriage → Relationships | `marriage` | `default_visibility: private` |
| Money is under control | `money` | |
| Cards & bills → Money | `cards` | |
| Learning keeps moving | `learning` | |
| Self: habits and mind | `self` | |
| Jarvis improves | `jarvis` | |

**Habits already in place:**

| id | Title | Area | Key fields |
|---|---|---|---|
| `c:morning` | Morning routine | `self` | essential, `anchor: wake`, `offset_min: 0`, `window_end: 11:30`, guided by `pr:morning` (wash face → brush → massage ball on stomach → water) |
| `c:breakfast` | Breakfast | `food` | essential, `anchor: wake`, `offset_min: 60`, `window_end: 12:00` |
| `c:water` | Drink 2 L of water | `health` | essential, `window_start: 09:00`, `window_end: 21:00` |
| `c:khichdi` | Khichdi dinner | `food` | essential, `window_start: 20:00`, `window_end: 22:00` |
| `c:dishes` | Wash dishes nightly | `kitchen` | `window_start: 21:00`, `window_end: 23:30` |
| `c:office-days` | Go to office | `office` | `days: [2,3,4]`, `window_start: 09:40` (leave by), `window_end: 10:30` |
| `c:timesheet` | Submit weekly timesheet | `office` | `rrule: FREQ=WEEKLY;BYDAY=FR`, `window_end: 18:00` |

Every habit's `next_due_at` is today unless a scenario says otherwise.

**Other seed nodes:**
- `o:bed-trap`: Obstacle "Lying in bed delays everything", severity 3, area `self`. BLOCKS `c:dishes` and
  `c:khichdi`.
- `d:bed-trap`: self Dynamic, active (4 FROM links): `when_slots: ['activity=in_bed']`, `when_after: 21:00`,
  `when_before: 02:00`; then: "kb stays in bed until 2–3 AM and skips what's left".
