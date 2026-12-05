# 02. From the bed trap to a clean kitchen

**Tuesday 1 Dec 2026, an office day.** kb gets home, ends up in bed on a long call, knows he's stuck, then gets up
and washes a full double sink with Jarvis guiding every move. Along the way he measures the sink, decides he needs a
stool, and learns that slowing down on purpose takes the stress away. In the real export this evening ran to about
60 messages ("now what?", "which side on steel?"), the largest single block of use.

## Extra seed

| id | Node | Fields |
|---|---|---|
| `t:kitchen` | Thing (place) | "Kitchen" |
| `t:sink-l`, `t:sink-r` | Thing (place), PART_OF `t:kitchen` | "Left sink", "Right sink" |
| `t:rack` | Thing (tool), PART_OF `t:kitchen` | "Black drying rack" |
| `t:scrub` | Thing (tool) | "Scrub sponge", `spec_sides: 'soft, green abrasive'` |
| `o:sequence` | Obstacle | "No sequence for dishwashing; it takes too long", BLOCKS `c:dishes`, area `kitchen` |
| `pr:dish` | Protocol | "Dishwashing", `status: trying`, `version: 1`, GUIDES `c:dishes`, RESOLVES `o:sequence`, USES `t:sink-l`, `t:sink-r`, `t:rack`, `t:scrub`. Steps: 1 clear the slab and make a landing area · 2 empty the right sink into the left · 3 scrape food from everything into the bin · 4 soak sticky pots in the left sink · 5 wash glass first, then steel, then pots · 6 rinse and rack |
| `c:reset` | Commitment (habit) | "Return-home reset", area `clothes`, `anchor: return_home`, `offset_min: 0`, `window_end: 21:00`, guided by `pr:reset` (bag on hook → shoes on rack → outerwear: repeat-wear chair or laundry basket → socks to basket) |
| `m:old` | Move | `action: rescue`, `outcome: acted`, `snapshot_slots: ['activity=in_bed']`, reason "Feet on the floor first, then one glass of water", 9 days ago |

## Step 1 · 18:50 · home

> **kb:** Just got back from the office. Bag, shoes, hoodie, jeans still on, the bed's a mess. I don't know what goes
> where. Drona box, cupboard, laundry basket… what repeats, what goes to laundry?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:1` |
| 2 | W01 | `type: 'transition'`, `value: 'return_home'`, `text: 'got home'` | `e:2`, `at` 18:50 (reported live, so the anchor time is right) |
| 3 | W02 ×2 | `location=home`, `activity=free` | slots set |
| 4 | R02 | — | `c:reset` resolves: anchor 18:50 + 0 → window 18:50–21:00, tier 4 |
| 5 | R17 | `cid: c:reset` | protocol `pr:reset` with 4 steps; setup includes the Drona box and the laundry basket |
| 6 | W02 | `slot: 'focus'`, `value: 'Return-home reset'`, `protocol_id: pr:reset`, `commitment_id: c:reset`, `step: 1` | focus set, expiry 30 min |

**Jarvis says:** Four moves, two minutes:
1. Bag on the hook by the door.
2. Shoes on the rack.
3. Hoodie and jeans: worn once and dry, so they go on the repeat-wear chair.
4. Socks go straight into the laundry basket.

Tell me when you're on step 4.

> **kb:** done

| # | Template | Parameters | Effect |
|---|---|---|---|
| 7 | W18 | `cid: c:reset`, `outcome: 'done'` | key `c:reset\|2026-12-01` |
| 8 | W02 | `slot: 'focus'`, `value: null` | step 1 archived as an observation, `at` 18:50, `ended_at` 18:56; focus idle |

## Step 2 · 21:40 · the bed trap

> **kb:** I'm lying in bed on a call with a friend, neck on the headboard, phone in hand, so cozy. I don't want to
> move at all. I know I'll lie here till 2 or 3 and skip dinner and everything. This is the biggest problem.

**Jarvis thinks.** kb is in bed on a call. The bed-trap Dynamic predicts failure right now. The dishes and dinner are
both due. Speak or hold?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `about_ids: [o:bed-trap]` | `e:3` |
| 2 | W02 | `slot: 'activity'`, `value: 'in_bed'` | `activity=free` archived |
| 2b | W02 | `slot: 'company'`, `value: 'on_call'`, `note: 'with a friend'` | was idle, so nothing archived. Before the G6 fix, "on a call" fit only in `note` |
| 3 | W02 | `slot: 'energy'`, `value: 'tired'` | |
| 4 | W11 | `did: d:bed-trap`, `evidence_id: e:3` | 5 FROM links; already active |
| 5 | R06 (J3) | `cid: c:dishes` | `now_slots`: activity=in_bed, company=on_call, energy=tired (`location=home` expired at 20:20). **Dynamic `d:bed-trap` matches**: slot matches, and 21:40 is inside the midnight-crossing window 21:00–02:00. The call is a second hold reason on its own: dishes are criticality 0 and not due within the hour |
| 6 | W21 | `target_id: c:dishes`, `action: 'hold'`, `origin: 'noticed'`, `reason: 'bed trap active; on a call'` | Move `m:1`; `last_nudged_at` not touched (hold) |
| 7 | R07 (J4) | — | `m:old` (rescue, acted, overlap 1): "Feet on the floor first, then one glass of water" |
| 8 | W21 | `target_id: o:bed-trap`, `action: 'rescue'`, `origin: 'prompted'`, `reason: 'last time feet-first worked'` | `m:2` |

The rescue counts as `prompted`: kb raised the problem himself.

**Jarvis says:** Got it, and I'm not going to push dishes at you mid-call. One thing that worked last time: when the
call ends, feet on the floor before anything else, then one glass of water. Just that.

## Step 3 · 22:15 · up

> **kb:** Call's over, I got up. No clean utensils left, I have to wash. What now?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | W22 | `move_id: m:2`, `outcome: 'acted'` | the rescue worked: J4 evidence |
| 3 | W02 | `activity=chores`; `company=alone` ("call's over"); `energy=stressed` ("this always stresses me") | `company=on_call` archived as an observation: the call ran 21:40–22:15 |
| 4 | R17 | `cid: c:dishes` | `pr:dish` v1, 6 steps; setup: sinks, rack, scrub; hurdles: no sequence, bed trap; rules: none yet; lessons: none |
| 5 | W02 | `slot: 'focus'`, `value: 'Dishwashing'`, `protocol_id: pr:dish`, `commitment_id: c:dishes`, `step: 1` | |

**Jarvis says:** Step 1: clear the counter to the right of the sinks, so you have a landing spot for clean things. Tell
me when it's clear.

## Step 4 · 22:20 · fixing the setup first

> **kb:** Before we start, should I change anything? [3 photos] Also, do I trap water in a sink? The left one doesn't
> hold water; the plug is broken.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:5` |
| 2 | W15 | `thing_id: t:sink-l`, `props: {spec_holds_water: false}` | flat scalar spec |
| 3 | R40 | `q: 'left sink plug water'`, `label: 'Obstacle'`, `area: 'kitchen'` | none |
| 4 | W05 | `title: "Left sink can't hold water (broken plug)"`, `area: 'kitchen'`, `severity: 1`, `blocks_ids: [c:dishes]` | `o:plug` |
| 5 | W15 | `title: 'Sink stopper (universal, 8 cm drain)'`, `kind: 'item'`, `props: {category: 'home/kitchen/sink'}` | `t:stopper` |
| 6 | W17 | `item_id: t:stopper`, `area: 'supplies'`, `why: 'left sink cannot soak pots'`, `resolves_ids: [o:plug]` | `c:buy-stopper` |
| 7 | W07 | `pid: pr:dish`, `replace_steps: [ … step 4 becomes "soak sticky pots in a bowl of hot soapy water on the left side" … ]` | same approach, refined in place |

**Jarvis says:** Move the green tray off the right sink. Soak in a bowl instead of the left sink until the stopper
arrives (it's on your shopping list). The rest of the setup is fine.

## Step 5 · 22:30–23:00 · one step at a time

The middle of the evening is a loop. kb reports, asks the next small question, and Jarvis advances the focus step.
Each W02 archives the previous step with its real duration.

| Time | kb | Focus step | Other writes |
|---|---|---|---|
| 22:30 | "Clear. Now?" | 1 → 2 (archived: 22:15–22:30) | — |
| 22:34 | "Right sink's empty. There's dried idli batter in the glass containers; won't it ruin the scrub?" | 2 → 3 | W07 `add_steps`: "Soak dried batter for 5 min; scrape with a spatula, not the scrub" |
| 22:41 | "Scrape everything first, or just the glass?" | stays at 3 | — |
| 22:48 | "Do I wet the scrub first, then soap?" | 3 → 5 (step 4, soaking, runs in parallel) | — |
| 22:52 | "Which side on steel?" | 5 | W15 `t:scrub` `props: {spec_steel_side: 'green abrasive'}` |
| 22:58 | "This is slow. Alternatives?" | 5 | W07 `replace_steps`: wash in batches (all glass, rinse together, then steel) |

At 23:00 kb pushes back:

> **kb:** Note down for Jarvis design: I have to keep exaggerating ("I'll hold everything in one hand like a
> superhero") to get step-by-step answers. You never say pick it up, put it down. I'm tired of exaggerating.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:6` |
| 2 | W09 | `kind: 'preference'`, `title: 'Guide chores hand by hand: one physical move per step'`, `governs_ids: [c:dishes]`, `area: 'self'`, `strength: 0.9` | `pr:handbyhand`. From now on R17 returns it under `rules` |
| 3 | W03 (W03a) | `title: 'Make guided steps atomic by default'`, `scale: 'action'`, `area: 'jarvis'` | design follow-up |

## Step 6 · 23:05 · measuring for a stool

> **kb:** My reach is limited; the back of the sink is far. Floor to counter is about 85 cm. Floor to my bent elbow
> is about 104 cm. The right sink is 38 wide, 40 deep, 24 high inside. The drain opening is 8 by 8. Do I need a
> stool, and what size?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:7` |
| 2 | W15 | `thing_id: t:sink-r`, `props: {spec_width_cm: 38, spec_depth_cm: 40, spec_inner_height_cm: 24, spec_drain_cm: '8x8'}` | flat specs on the sink |
| 3 | W15 | `title: 'Kitchen counter'`, `kind: 'place'`, `part_of_id: t:kitchen`, `props: {spec_height_cm: 85}` | `t:counter` |
| 4 | W24 | `props: {spec_elbow_height_cm: 104}` | on `p:me` |
| 5 | W05 | `title: 'Reach to the back of the sink is limited'`, `area: 'kitchen'`, `blocks_ids: [c:dishes]` | `o:reach` |
| 6 | W15 ×2 | `'IKEA one-step stool'` and `'Folding step stool, 23 cm'`, `kind: 'item'`, `props: {category: 'home/furniture/stool', spec_height_cm: …}` | `t:stool-a`, `t:stool-b` |
| 7 | W16 ×2 | quotes: ₹1,290 at IKEA; ₹899 at a marketplace (`url` with tracking stripped) | |
| 8 | W17 | `item_id: t:stool-b`, `area: 'supplies'`, `resolves_ids: [o:reach]` | `c:buy-stool` |
| 9 | R20 | `item_ids: [t:stool-a, t:stool-b]` | both stools with quotes, latest first |
| 10 | R18 | `item_id: t:stool-b` | **solves:** "Reach to the back of the sink is limited" · **unblocks:** "Wash dishes nightly" |

The working: the counter is 85 cm and kb's elbow is 104 cm, so the work surface already sits about 19 cm below his
elbow. The issue is reach, not height. A 20–25 cm step brings his chest closer to the back of the sink.

**Jarvis says:** You don't need height so much as reach: a 20–25 cm step lets you lean in. The folding one is ₹899 and
folds flat beside the fridge. It's on the list, linked to the reach hurdle.

## Step 7 · 23:25 · done, and what it taught

> **kb:** All done! Once I knew the process I slowed down on purpose, every step slowly, and the stress just went
> away. I want to remember this as an experience.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:8` |
| 2 | W18 | `cid: c:dishes`, `outcome: 'done'` | key `c:dishes\|2026-12-01` |
| 3 | W02 | `slot: 'focus'`, `value: null` | the last step archived; focus idle |
| 4 | W02 | `slot: 'activity'`, `value: 'free'`; `energy=ok` | |
| 5 | W12 | `insight: 'Slowing down on purpose makes a stressful chore calm'`, `story: <kb's words>`, `happened_at: now`, `feeling: 'calm'`, `context_slots: ['activity=chores', 'energy=stressed']`, `area: 'self'`, `about_ids: [c:dishes]` | `l:slow` |
| 6 | W10 | `scope: 'self'`, `when: 'kb deliberately slows down during a chore'`, `then: 'stress drops and he finishes'`, `when_slots: ['activity=chores']`, `from_id: l:slow`, `area: 'self'` | `d:slow`, hypothesis |
| 7 | W07 | `pid: pr:dish`, `status: 'working'` | the refined steps stay; the approach didn't change, so no supersede |
| 8 | R30 | `ids: [pr:dish, l:slow, c:buy-stool, o:reach]` | shows kb what was stored and how it's linked |

R30 returns, for example:
- Protocol "Dishwashing": GUIDES → Wash dishes nightly; RESOLVES → No sequence; USES → Left sink, Right sink, Rack,
  Scrub
- Lesson "Slowing down…": ABOUT → Wash dishes nightly; FROM ← Dynamic "kb deliberately slows down…"

**Jarvis says:** Saved as an experience, linked to the dishes. I'll offer it the next time a chore feels stressful.
The dishwashing steps are now "working", and the stopper and stool are on your list.

## Step 8 · next evening, 21:30 · it pays off

> **kb:** Ugh, laundry's piled up and I'm already stressed about it.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01, W02 | `activity=chores`, `energy=stressed` | |
| 2 | R25 | `q: 'laundry'` | `l:slow`, overlap **2** (activity=chores, energy=stressed) |

**Jarvis says:** Remember last night: once you slowed down on purpose, the dishes stopped being stressful. Same move
here. One load, slowly, nothing else.

## What the dry run proved

- **Speak-or-hold works on the real bed-trap case:** the midnight-crossing window matches at 21:40, and the hold is
  logged without starting the cooldown.
- **The focus slot carries the guided session:** each step's start and end is archived, so the "now what?" loop
  needs no re-reasoning. kb's preference for hand-by-hand steps reaches every later R17 call.
- **Measurements are flat specs on the right Things.** The stool purchase is linked to the exact hurdle it solves,
  which was kb's explicit ask.
- **A Lesson with `context_slots` comes back by situation**, not only by keyword.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G6** | Situation | `activity` holds one value. "In bed **and** on a call" keeps only one; `on_call` is lost to the note and can't be matched by a Dynamic. **Fixed:** 7th slot `company` |
| **G7** | queries | Step durations are archived but no template reads them. "Which steps are slow?" (the data that would improve the Protocol) has no query |
| **G8** | Situation, W02 | The `focus` step is a single index. Step 4 (soaking) ran in parallel with step 5, which one index can't represent; this is minor |

Fixes are in [99-gaps.md](99-gaps.md).
