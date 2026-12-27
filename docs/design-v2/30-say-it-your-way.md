# Say it your way

Proposed 2026-12-28. **Nothing here is built or tried.** Code read, not run. Asked for by the owner: "not today, but let's try this week" has no
button, and should be understood, acted on, and talked through until settled. Follows [29](29-when-a-moment-passes.md).

## The loop

**Any card or coach question can be answered with a sentence, spoken or typed.** A mic and a keyboard sit beside its buttons. No new screen to
clear.

1. **Keep the words** on the phone first, tied to the thing they answer.
2. **Settle what is plain** at once, read it back, offer Undo.
3. **Think** only if something is left open. In the background, on the phone's own Gemini key.
4. **Come back** on the same card as one question, a short summary, or a proposed change. Spoken unasked when speaking is allowed.
5. Repeat until settled, or let it end quietly.

**Gemini web cannot do step 3 by itself.** It needs the phone unlocked and Gemini on screen. The same strength of model can be called in the
background with the key, while locked. So: key by default, "Open in Gemini" only when you tap it. Proof that it is good enough is slice 2.

## Walk-throughs

**Soup.** "Couldn't make it today, let's try this week."
Heard and settled on the phone or in the talk. "Okay, soup stays for this week. I'll mention it one free evening." `[Undo]`
No deep thinking, no date, no deadline. It goes quietly after Sunday. "Which evening, and what do I buy?" is what starts thinking.

**Gym, odd knee, packed Thursday.** "Noted, odd knee. I can't judge it. Is it pain, or just stiff?" Then a proposal: "Thursday's full. Friday,
Saturday, Sunday? Or your short version, or leave it." Nothing changes without yes. Alarming words (can't stand, chest pain, can't breathe): coaching
stops; "This may be urgent. Get help now", with the emergency contact if one is set.

**Bill, maybe paid by a partner.** "Keeping it open. Shall I remind you to check tonight?" Waiting for: partner. Never marked paid on a guess.

## The proxy's questions

**1. Who understands it?**

| Words | Who | What it is given |
|---|---|---|
| stop, done, yes, a plain time | phone rules | nothing leaves the phone |
| said during a live talk | the live voice model, through its tools | the talk and the thing |
| typed or one-off | a free text model (`:freellm`) | the sentence and the thing: act, ask one question, or pass on |
| needs weighing (a week, a plan, a conflict) | a stronger Gemini model by key | the thread and a small slice of the week |
| only on your tap | Gemini web | the copied request; it reads the graph itself |

**2. What is written.** One **thread** per thing:

```
Thread   id, about (item), state: open | thinking | asking | proposed | settled | ended, opened, ends
Turn     who (you | Jarvis), words, when, how (voice | typed | deep)
Question at most one open: text, choices
Proposal id, what, new values, said by you | suggested, needs yes | needs unlock, item as it was,
         pending | applied | refused | stale | undone
```

It lives on the phone's store, behind a port. The graph gets what it has today: your words as a `Capture`, changes as `PhoneChange`, Gemini web's
open question in `Capture.asking`. No new graph label.

**3. Locked.** Rules, the live talk the coach started, and background thinking can work (needs the running coach service; not tried). The answer is
spoken if speaking is allowed, else a notification. Private: "A question about something private." Gemini web: a notification to open it.

**4. No key, quota gone, offline.** Words are saved. Plain things still settle. "Saved. I can't think that through yet. I'll try when I can." Said
once, and it does retry. The phone's own voice speaks it.

**5. Waiting.** At once: "Got it. Let me think; carry on." After two minutes, only if you are still there: "Still working. No need to wait." Walked
off: silence, then "About the soup: ..." at the next allowed moment.

**6. What needs your yes.**

| Change | Rule |
|---|---|
| what you plainly said about this thing (not today, move its reminder to your time, a note) | done, read back, Undo |
| anything thought up: a new task, a day you did not name, another item, a goal's number | proposed, needs yes |
| delete, send, pay | needs yes and unlock |

One Undo reverses everything one answer changed. "What did you change?" reads it back.

**7. Your week, without retelling.** The phone builds a small slice on each call: the thing, its goal, this week's fixed times and reminders.
Private items stay out. Each proposal remembers the item as it was; if it has changed, the proposal is stale and is asked again. Each has one id,
so it cannot apply twice.

**8. How it ends.** When nothing is asked and nothing pends. Unanswered: at most one more try at a natural moment, then it ends at the week's end,
changing nothing. A new subject halfway opens its own thread; "leave it" ends one.

**9. Where your sentence gets in today, and where it is lost**

| Way in | What happens now | Lost |
|---|---|---|
| Typed (`JarvisViewModel.sendText:545`) | words saved first; reminder parsing; then a router: run, hand to Gemini, or talk | not tied to the card it answers |
| Coach talk (`CoachVoice.kt:2934` on) | tools: done, partly, move reminder, skip to tomorrow, drop, add note, list today | no "this week"; `add_note` saves loose text, "Note (soup): ..." (`:728`) |
| Offline answer (`CoachTurn.kt:295`) | exact phrases only | **any other sentence is logged as unmatched and not kept** |
| Card buttons | fixed choices | no place to say anything |
| Gemini web's question | `needs-asking` shows "Gemini has a question about one of your talks" (`CardsUseCase.kt:511`) | **the question itself was not found read anywhere on the phone** |

## Goals that are slipping

The owner's rule: a miss on an area's goal raises urgency, and the coach pushes harder, even when the full goal can no longer be met.

**"Harder" means:** raised earlier, at a better time, with a concrete slot and a smaller version. It never means guilt, counts of misses, louder,
more than two voicings, doubled sessions, or pushing through pain, illness or quiet hours (W8 and W10 are Musts).

| State | Words |
|---|---|
| tight | "Three gym days wanted, three days left. Pick times?" |
| out of reach | "Two still fit this week. Both, one, or leave it?" |
| after no | "Okay. Leaving it." |

A goal gets this only after you switch it on ("push me on this"). One domain rule: wanted, done, days left gives on track, tight or out of reach.

## Hexagonal shape

`:domain` owns the thread, its states and one rule that sorts each change into do, ask or unlock. The same gate judges every source.

| Port | Adapters |
|---|---|
| understand a sentence | phone rules; live voice tools; free text model |
| think (`HandoverSession`, exists) | `GeminiHandoverSession`; later another provider; a tap-only web opener |
| keep threads | phone store; graph mirror |
| apply and undo | the phone actions and `PhoneChange` path that exist |
| tell the user | speech, notification, card |

## What is built already

- `domain/.../HandoverSession.kt`: states `QUEUED, SENT, ANSWERED, SETTLED` and follow-ups.
- `shared/.../GeminiHandoverSession.kt`: two-way, by key, strips secrets and private lines. Read-only search plus capture. History in memory only,
  so it is gone if the app is killed. Reached only from `HandoverPane.kt`, by hand; nothing calls it in the background or speaks its answer.
- Copy-and-open hand-over to Gemini web: one way; the phone learns the outcome from the database.
- `HandoverPane.kt` question card: answers a question and keeps it for the next hand-over.
- `docs/low-level/12-handover.md` still says nothing is built; it is out of date.

## Build order

Each ends in something you can try. Each needs `human`'s judgement and your yes before merge.

1. **Say it on the card, and nothing is lost.** Mic and type on the card and in the coach talk; words kept on the thing; plain ones settled with
   read-back and Undo; "this week" added to the talk's tools. Offline unmatched words are kept. Proof: the soup sentence, locked and unlocked.
2. **Think in the background.** A thread stored on the phone, the existing session with "propose a change" and "ask one question", no write without
   yes. Proof: the gym sentence while locked ends in one spoken question; app restarted, thread still there.
3. **Come back and finish.** Speak or notify, answer by voice, follow-ups, one Undo, stale check, ending rule, no-quota retry.
4. **Gemini web round trip.** Read `Capture.asking`, show and speak it, send the answer back. Needs a skill update.
5. **Slipping goals.** Needs weekly counts for the goal; whether they exist was not checked.

## Only you can do

- Give a Gemini key; check your project's real limits in AI Studio. Official pages gave no free numbers for the strong models (`ai-voice`, not
  checked by me). A second key from the same project adds nothing.
- Know that free-tier words may be used by Google to improve its models and read by people, and that its terms say not to send personal data
  there. This app already does. Is that still acceptable for this?
- Slice 4 only: paste the updated skill into Gemini, and tap to open it.
- Decide: "push me" as a per-goal switch, and its limit. Background answers by default, web only on tap.

## Where the advisors differed

| Point | Views | Taken |
|---|---|---|
| Deep thinking | designer: a "Go" tap to open the web assistant; ai-voice: background by key | key by default, web on tap |
| Urgency | methods: GTD renegotiates, it does not add pressure; designer: clashes with "no debt" | owner's rule, opt-in per goal, within W8 and W10 |
| "This week" | methods: stays an undated next action, never a deadline | taken; it only ends the quiet mention after Sunday |

Today's inbox wall lets the thinking session only search and capture. Proposals that you confirm keep the wall; letting it write by itself is not
proposed.
