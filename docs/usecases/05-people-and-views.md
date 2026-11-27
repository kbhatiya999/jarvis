# 05. A friend's dilemma and a senior's advice

**Monday 23 and Tuesday 24 Nov 2026.** kb talks a friend through a big decision on the phone and uses Jarvis
alongside: noting the friend's views as *the friend's*, asking whether he himself agrees ("run it through my brain
filter"), and saving what he agrees with as his own. The next day a senior gives him marriage advice and a favour to
do. This exercises whose view is whose, stances, and private-by-default areas.

## Extra seed

| id | Node | Fields |
|---|---|---|
| `pr:gut` | Principle (value), kb's own | "Trust the gut first, then check it against facts", area `self`, strength 0.7 |
| `pr:commit` | Principle (value), kb's own | "A real commitment beats keeping every option open", area `self`, strength 0.6 |

Areas `marriage` and `family` have `default_visibility: private` (from the seed graph).

## Step 1 · Mon 21:00 · who Arjun is

> **kb:** I have a friend and senior, Arjun. When I talk about him, note things in the relevant area, OK?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:1` |
| 2 | R39 | `name: 'Arjun'` | none |
| 3 | W14 | `name: 'Arjun'`, `relation: 'friend; senior at work'`, `event_id: e:1` | `p:arjun` |

## Step 2 · Mon 21:05 · his dilemma, his method

> **kb:** This is what Arjun said: in real life he can't get to a result. Rolling a die gives you one number, which
> means not getting five others, and he can't accept that. He calls it a serious anti-pattern in himself. He also
> proposed an algorithm for big decisions: 1) get calm, 2) get an answer from your subconscious, 3) think logically
> about it, 4) check it against reality, 5) commit, 6) stick to it no matter what. Is that right?

**Jarvis thinks.** These are Arjun's statements, not kb's. Two ideas:
- **a Fact about Arjun:** he struggles to commit, because choosing one option means losing the others
- **a Protocol held by Arjun:** his six-step method

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `about_ids: [p:arjun]` | `e:2` |
| 2 | W13 | `title: 'Arjun struggles to commit on big decisions: choosing one option feels like losing the rest'`, `area: 'friends'`, `about_ids: [p:arjun]` | `f:arjun-stuck` |
| 3 | W06 | `title: "Arjun's 6-step method for big decisions"`, `steps: [6 steps]`, `status: 'idea'`, `area: 'friends'`, `from_id: e:2` | `pr:arjun-method` |
| 4 | W28 | `from: pr:arjun-method`, `to: p:arjun`, `type: 'INVOLVES'`, `props: {role: 'holder'}` | W06 has no `people` parameter (G16) |

**Jarvis says:** The steps are sound, but step 6 ("no matter what") fights step 4 (checking against reality). A
commitment should survive normal doubts, not new facts. Want me to explain that in plain words?

## Step 3 · Mon 21:15 · the brain filter

> **kb:** Run it through my brain filter. You know how I think. Would I approve of Arjun's words? And these are
> Arjun's, not my decisions; I hope you saved them that way.

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R26b | `person_id: p:arjun` | `their_views`: **empty** · `my_views`: `pr:gut`, `pr:commit` |

R26b only reads **Principles** held by the person. Arjun's views were stored as a Fact (about him) and a Protocol
(held by him), so the filter sees nothing of his. The answer has to come from kb's views alone, plus the turn's own
context (G17). With G17 fixed, R26b would also return Protocols and Facts linked to the person.

**Jarvis says** (from kb's `pr:gut` and `pr:commit`, plus Arjun's words in this turn): You'd agree with most of it.
You also trust the gut first and then check facts. Where you'd differ is "stick to it no matter what": you believe in
committing for real, but you'd reopen a decision if something big and real changed. And yes, these are saved as
Arjun's.

## Step 4 · Mon 21:30 · what kb wants to tell him

> **kb:** Here's what I want to tell Arjun: make real commitments and push through. There are two kinds of doubt:
> normal ones you push through, and ones big enough to re-evaluate everything. Separate them, and spend effort on real
> data only for the second kind. Should I tell him?

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | W09 | `kind: 'value'`, `title: 'Two kinds of doubt: push through normal ones; re-evaluate only on big, real ones'`, `area: 'self'`, `strength: 0.8` | `pr:doubts` (kb's own; no holder) |
| 3 | W03 (W03a) | `title: 'Tell Arjun about the two kinds of doubt'`, `scale: 'action'`, `area: 'friends'`, `people: [{id: p:arjun, role: 'with'}]` | `c:tell-arjun` |

## Step 5 · Mon 21:50 · "one real is better than five imaginary"

> **kb:** Arjun loved this line: one real is better than five imaginary. His closing statement: in imagination
> everything is possible, but reality's hard constraints separate the one real outcome from the five imaginary ones;
> accept the real one and reflect later. I really agree with this. This is how I'd think. Save it, as my way of
> thinking.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:5` |
| 2 | W18 | `cid: c:tell-arjun`, `outcome: 'done'` | action done |
| 3 | W09 | `kind: 'value'`, `title: "Reality's constraints pick the one real outcome; accept it, reflect later"`, `holder_id: p:arjun`, `area: 'friends'` | `pr:arjun-real` (Arjun's) |
| 4 | W09 | `kind: 'value'`, `title: 'One real is better than five imaginary'`, `area: 'self'`, `strength: 0.85`, `stances: [{id: pr:arjun-real, stance: 'agree'}]` | `pr:one-real` (kb's), ABOUT{agree} → Arjun's |
| 5 | R26b | `person_id: p:arjun` | `their_views`: `pr:arjun-real` (with what was said) · `my_views`: `pr:gut`, `pr:commit`, `pr:doubts`, `pr:one-real` (stance agree, about "Reality's constraints…") |

Ownership is clean. Arjun's view carries `INVOLVES{holder} → Arjun`; kb's has no holder and an explicit stance link.
A later "what do I believe about decisions?" (R32b) lists kb's four, never Arjun's.

## Step 6 · Tue 19:00 · a senior's advice, and a favour

> **kb:** Note down my conversation with my senior, Meera, today. I have a task for her: check whether a job at my
> company's other office fits her résumé, and refer her. Her marriage advice: whoever you marry shouldn't become
> another problem to solve; they should take care of some of yours. If it feels like they'd pull you down, don't go
> ahead. Remember that for evaluation.

**Jarvis thinks.** Three ideas in two areas:
- **a favour:** an action in `friends`, which is normal visibility
- **Meera's advice:** a Principle held by her, in `marriage`, which is private by default
- **kb's agreement** with that advice ("remember that for evaluation" means he's adopting it): his own Principle,
  also in `marriage`

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:6`, `visibility: normal` |
| 2 | R39, W14 | `name: 'Meera'`, `relation: 'senior at work'` | `p:meera` |
| 3 | W03 (W03a) | `title: 'Check the open role against Meera's résumé and refer her'`, `scale: 'action'`, `area: 'friends'`, `people: [{id: p:meera, role: 'about'}]` | `c:refer`, normal |
| 4 | W09 | `kind: 'value'`, `title: "A partner shouldn't be another problem to solve"`, `holder_id: p:meera`, `area: 'marriage'` | `pr:meera-partner`: **`visibility: private`** (area default). **`e:6` is tightened to private** |
| 5 | W09 | `kind: 'value'`, `title: 'Look for a partner who takes some problems off my plate'`, `area: 'marriage'`, `stances: [{id: pr:meera-partner, stance: 'agree'}]` | `pr:partner`, private |

> **What went wrong:** `e:6` now holds the normal favour **and** the private advice, so it's private as a whole.
> "What happened yesterday?" (R33) won't show the job referral either, even though it's normal (G18).

## Step 7 · Wed 10:00 · recall, normal and explicit

> **kb:** What do I know about Meera?

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R26 | `name: 'Meera'` | person: senior at work · linked: **action "Check the open role…" (about)** · the marriage Principle is filtered out (private) · recent events: none (`e:6` is private) |

> **kb:** Run my brain filter on Meera's views.

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R26b | `person_id: p:meera` | `their_views`: **`pr:meera-partner`, the private marriage advice**. R26b has no visibility filter on the other person's views (G19) |

In a normal turn this surfaces private content. The fix is to filter `theirs.visibility = 'normal'` and show private
views only on an explicit private ask.

> **kb:** What did Meera say about marriage?

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R31 | `q: 'Meera partner marriage'` | `pr:meera-partner` (private), `pr:partner` (private): kb asked explicitly, so private recall is allowed |

**Jarvis says:** She said a partner shouldn't become another problem to solve, and you agreed: look for someone who
takes some problems off your plate.

## What the dry run proved

- **Ownership of views works:** `INVOLVES{holder}` marks someone else's view, and `ABOUT{stance}` links kb's
  agreement, so "these are Arjun's, not mine" holds in the data.
- **A private-by-default area tightens new nodes and their source Event automatically,** and R26 and R33 respect it.
- **Explicit private recall (R31)** is separate from normal recall.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G16** | W06 | No `people` parameter, so a Protocol held by someone needs a separate W28 |
| **G17** | R26b | Only reads Principles held by the person. Their methods (Protocols) and situations (Facts about them) are invisible to the brain filter |
| **G18** | W01, privacy | One capture Event that mixes normal and private ideas becomes private as a whole, hiding the normal part from date recall |
| **G19** | R26b | **Privacy bug:** the other person's views aren't filtered by visibility |

Fixes are in [99-gaps.md](99-gaps.md).
