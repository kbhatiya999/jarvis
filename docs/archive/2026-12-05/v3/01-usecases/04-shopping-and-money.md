# 04. Prices, a cafeteria lunch and the electricity bill

**Tuesday 24 to Thursday 26 Nov 2026.** A late lunch in the office cafeteria under a budget, a sold-out dish, spice
shopping where brand matters, the shopping list linked to the hurdles it fixes, a bill that turns out to be monthly
rather than one-off, which card to pay it with, and a friend repaying an EMI on kb's card. Shopping decisions were
the third-largest block in the real export.

## Extra seed

| id | Node | Fields |
|---|---|---|
| `t:cafe` | Thing (place) | "Office cafeteria" |
| `t:ctr1`, `t:ctr2`, `t:ctr3` | Thing (place), PART_OF `t:cafe` | "Counter 1 (big board)", "Counter 2", "Counter 3 (small board)" |
| items + Quotes (17 Nov) | Thing (item) + Quote at a counter | Egg bhurji + 2 roti ₹70 @ctr1 `tags [protein, light]` · Boiled eggs ×2 ₹30 @ctr1 `[protein, light]` · Paneer roll ₹90 @ctr2 `[protein, heavy]` · Chole bhature ₹110 @ctr2 `[heavy]` · Curd rice ₹50 @ctr3 `[light]`. All `category: food/meal` |
| `pr:lunch` | Principle (preference) | "At lunch, prefer light, easy-to-digest food", `scope_category: food/meal`, area `food` |
| `t:blend` | Thing (item), owned | "Brand K five-spice blend", `category: food/spice/blend` |
| `pr:taste` | Principle (preference) | "Spices with a regional home-style taste; Brand K's blend beat the big brands", `scope_category: food/spice`, strength 0.9 |
| `c:grocery` | Commitment (outcome) | "Next grocery order", area `supplies` |
| `c:garbage` | Commitment (habit) | "Take the garbage out", area `home`, `target_per_period: '4/week'` |
| `c:elec` | Commitment (action) | "Pay electricity bill", hard, `due_at: Wed 25 Nov 20:00`, area `cards` (captured a week ago) |

## Step 1 · Tue 14:30 · late lunch

> **kb:** I'm in the cafeteria and I'm late; everyone's done. What should I buy right now? Under ₹100, digestion-friendly,
> and as much protein as possible.

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | W01 | the message | `e:1` |
| 2 | W02 ×2 | `location=office`, `activity=eating` | |
| 3 | R23 | `place_id: t:cafe`, `budget: 100`, `want_tags: ['protein', 'light']` | ranked by fit, then price |
| 4 | R22 | `category: 'food/meal'` | `pr:lunch` (scope matches exactly) |

R23 returns:

| counter | item | price | fit |
|---|---|---|---|
| Counter 1 | Boiled eggs ×2 | 30 | 2 |
| Counter 1 | Egg bhurji + 2 roti | 70 | 2 |
| Counter 3 | Curd rice | 50 | 1 |
| Counter 2 | Paneer roll | 90 | 1 |

Chole bhature (₹110) is over budget. R23's `rules` column is empty, because `pr:lunch` applies by category, not by a
GOVERNS edge; R22 has to be run alongside it (G13).

**Jarvis says:** Counter 1, the big board: boiled eggs (₹30) plus curd rice from Counter 3 (₹50) makes ₹80, light and
high in protein. Or egg bhurji with roti for ₹70 if you want it hot.

## Step 2 · Tue 14:34 · sold out, and a price change

> **kb:** No boiled eggs today. And egg bhurji is ₹75 now.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:2` |
| 2 | W16 | `item_id: t:eggs`, `place_id: t:ctr1`, `available: false` (no price) | outage Quote: `price null`, `unit_price null` (division guarded) |
| 3 | W16 | `item_id: t:bhurji`, `place_id: t:ctr1`, `price: 75`, `qty: 1`, `unit: 'plate'`, `base_unit: '1pc'`, `qty_in_base: 1` | new price |
| 4 | R23 | same as before | **boiled eggs gone** (today's outage); **bhurji at 75** (latest priced Quote) |

Tomorrow the eggs come back automatically: the outage counts only for `$today`, and their price comes from the last
priced Quote (₹30).

**Jarvis says:** Then egg bhurji at ₹75: still under budget and the best protein here today.

## Step 3 · Tue 20:30 · does the brand matter?

> **kb:** For the five-spice blend the brand mattered a lot; Brand K was miles better than the big one. Now I need Kashmiri red chilli.
> Does the brand matter here too? I found two on the apps. [photos: Brand A 200 g ₹120 on QuickApp, Brand B 100 g ₹95
> on BigApp]

| # | Template | Parameters | Effect / result |
|---|---|---|---|
| 1 | W01 | the message | `e:3` |
| 2 | R22 | `category: 'food/spice/chilli'` | **`pr:taste`**: its scope `food/spice` is a parent of `food/spice/chilli`. Holder: kb |
| 3 | R40 | `q: 'Kashmiri chilli'`, `label: 'Thing'` | none |
| 4 | W15 ×2 | `'Brand A Kashmiri chilli powder'`, `'Brand B Kashmiri chilli powder'`, `kind: 'item'`, `props: {category: 'food/spice/chilli'}` | `t:chA`, `t:chB` |
| 5 | W15 ×2 | `'QuickApp'`, `'BigApp'`, `kind: 'place'` | stores |
| 6 | W16 | `item: t:chA`, `place: QuickApp`, `price: 120`, `qty: 200`, `unit: 'g'`, `base_unit: '100g'`, `qty_in_base: 2` | `unit_price` 60 per 100 g |
| 7 | W16 | `item: t:chB`, `place: BigApp`, `price: 95`, `qty: 100`, `unit: 'g'`, `base_unit: '100g'`, `qty_in_base: 1` | `unit_price` 95 per 100 g |
| 8 | R20 | `category: 'food/spice/chilli'` | both, with their quotes |

**Jarvis says:** For Kashmiri chilli, brand matters less than for blends: it's mostly colour and mild heat. Your
regional-taste rule is about blends and tempering. Brand A is ₹60 per 100 g against ₹95, so take A unless B's photo
shows deeper colour.

## Step 4 · Tue 20:40 · onto the list, with the reason

> **kb:** Add chilli A to the next grocery order, one pack. And rubber bands for the garbage bags; they spill
> otherwise. Not a note, the next grocery order.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | W17 | `item_id: t:chA`, `area: 'supplies'`, `list_id: c:grocery`, `qty: '1 pack'` | `c:buy-chA` SERVES `c:grocery` |
| 3 | W05 | `title: 'Garbage bags spill without a band'`, `area: 'home'`, `blocks_ids: [c:garbage]` | `o:spill` |
| 4 | W15 | `'Rubber bands (for bin bags)'`, `kind: 'item'`, `props: {category: 'home/cleaning'}` | `t:bands` |
| 5 | W17 | `item_id: t:bands`, `area: 'supplies'`, `list_id: c:grocery`, `resolves_ids: [o:spill]` | `c:buy-bands` |
| 6 | R19 | — | see below |

R19 returns, under "Next grocery order":
- Buy Brand A Kashmiri chilli powder: qty 1 pack, best ₹60/100 g at QuickApp
- Buy Rubber bands: no quotes yet; **solves:** "Garbage bags spill without a band"

## Step 5 · Thu 10:00 · the bill isn't really due; which card?

> **kb:** check in. Electricity bill isn't exactly due; that's just the date I usually pay it, around the 27th every
> month. But I want maximum benefit. I have BoB Eterna, HDFC Millennia, ICICI Coral, an Axis rewards card, a Yes
> Bank card, an IDFC card and an IndusInd card. Which gives the most in rupee terms?

**Jarvis thinks.** Four things:
- **the bill is monthly and soft**, not a one-off hard deadline: change its shape
- **the cards** kb owns: Things
- **a hurdle:** kb doesn't know which card maximises value
- **the answer** needs each card's rules. Jarvis researches them, saves them as Facts `ABOUT` each card at
  confidence 0.6, and asks kb to confirm.

The date helper gives `next_occurrence('FREQ=MONTHLY;BYMONTHDAY=27', after: now)` = Fri 27 Nov 2026.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:5` |
| 2 | W27 | `node_id: c:elec`, `changes: {scale: 'habit', rrule: 'FREQ=MONTHLY;BYMONTHDAY=27', next_due_at: Fri 27 Nov 10:00, due_kind: 'soft', due_at: null, lead_days: null}` | the action becomes a monthly habit; `due_at` is removed (setting a property to null deletes it) |
| 3 | W15 ×7 | `kind: 'card'`, `owned: true`, `props: {issuer: …}` | `t:card-*` |
| 4 | W13 ×7 | `'<card>: <benefit on utility bills>'`, `source: 'jarvis'`, `confidence: 0.6`, `about_ids: [t:card-*]`, `area: 'cards'` | the rules, as Facts |
| 5 | W05 | `title: 'Unsure which card maximises value on bills'`, `area: 'cards'`, `blocks_ids: [c:elec]` | `o:card` |
| 6 | R27 | — | each card with its Facts and obligations |
| 7 | W06 | `title: 'Pay utilities'`, `steps: ['Use <best card> via its app', 'Check the monthly cap first', 'Fall back to <second card>']`, `guides_ids: [c:elec]`, `resolves_ids: [o:card]`, `area: 'cards'` | `pr:bills` |
| 8 | W21 | `target_id: c:elec`, `action: 'seek-context'`, `origin: 'noticed'`, `reason: 'confirm card rules before 27th'`, `ask_at: Fri 27 Nov 09:00` | the open question goes in the queue |

> **Shape-change caution:** turning an action into a habit with W27 skips W03b's checks. A cleaner path is W03b (a
> new habit) plus W08 (supersede the action); this is still an open judgement (G14).

**Jarvis says:** Moved the bill to a monthly habit around the 27th. Based on the published rules, the best is likely
<card X> via its app (about 5% back, up to a cap), with <card Y> as fallback. I've saved those as unconfirmed; I'll
check with you Friday morning before you pay.

## Step 6 · Thu 10:20 · a minimum-spend condition

> **kb:** Some cards need a minimum spend a year or they get cancelled. ICICI Coral needs ₹1.5 lakh by its renewal in
> March.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:6` |
| 2 | W03 (W03a) | `title: 'Spend ₹1.5 L on ICICI Coral before renewal'`, `scale: 'outcome'`, `area: 'cards'`, `due_at: 15 Mar 2027`, `due_kind: 'hard'`, `lead_days: 30`, `progress_unit: 'INR'`, `progress_target: 150000` | `c:coral-min` |
| 3 | W28 | `from: c:coral-min`, `to: t:card-coral`, `type: 'USES'`, `props: {role: 'tool'}` | R27 lists it as the card's obligation |

## Step 7 · Thu 21:00 · a friend's EMI on kb's card (phase 2)

> **kb:** Dev bought a phone on my card: ₹24,000 on a 6-month EMI. He pays me ₹4,000 a month; got the first one
> today. What's pending this month, and who owes me in total?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:7` |
| 2 | R39, W14 | `name: 'Dev'`, `relation: 'friend'` | `p:dev` |
| 3 | W33 | `title: 'Phone on my card for Dev'`, `amount: 24000`, `direction: 'owed_to_me'`, `at: today`, `counterparty_id: p:dev`, `card_id: t:card-hdfc` | `x:1` |
| 4 | W33 | `title: 'EMI share 1/6 from Dev'`, `amount: 4000`, `direction: 'received'`, `at: today`, `settled: true`, `counterparty_id: p:dev` | `x:2` |
| 5 | W03 (W03b) | `title: 'Collect EMI share from Dev'`, `scale: 'habit'`, `rrule: 'FREQ=MONTHLY;BYMONTHDAY=26;COUNT=5'`, `next_due_at: 26 Dec`, `area: 'money'`, `people: [{id: p:dev, role: 'with'}]` | `c:emi` |
| 6 | R28 | `from: 1 Nov`, `to: 1 Dec` | Dev: owed to me 24,000 − 4,000 = **20,000**; pending in period: **0** |

"Pending this month" should be the next ₹4,000. R28 can't see it, because future instalments aren't rows, only the
total and the payments are (G15).

**Jarvis says:** Dev owes you ₹20,000 in total. The next ₹4,000 is due on the 26th of December. I'll remind you then.

## What the dry run proved

- **Availability and price changes are just Quotes,** and the fixed R23 handles both: today's outage hides the dish
  only today, and the latest priced line wins.
- **Category-scoped preferences answer "does brand matter here?"** through the parent path, with the slash guard.
- **The shopping list is a query, not a list:** buy-actions from any area, each with its best known price and the
  hurdle it solves.
- **Monthly recurrence and an obligation tied to a card** fit without new types.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G13** | R23, R20 | Rules come only from GOVERNS edges. Category-scoped Principles (the usual case for preferences) need a separate R22 call; fold them in |
| **G14** | W27 | Changing a Commitment's `scale` is allowed and skips the shape rules. Either forbid `scale` in W27 (convert via a new node + W08) or re-run the shape check after it |
| **G15** | R28 (phase 2) | Instalment schedules aren't materialised, so "pending this month" can't be answered. Each EMI period needs an expected `Transaction{direction: 'owed_to_me', due_at}`, created by the habit's writer, so R28 can sum unsettled rows in the window |

Fixes are in [99-gaps.md](99-gaps.md).
