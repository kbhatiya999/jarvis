# Meaning: what words lose on the way

Back to [the design points](README.md). **2026-12-24.** Revised after four expert reviews, then judged by the `human` agent; the to-dos are
in [todos.md](todos.md). Nothing built. **(checked)** means read in the code on 2026-12-23.
**The round is passed only after a messy real week with no 5 am gym alarm and no missed bill.** ("Much less thinking before I speak, if it
works.")

**The rule for you:** speak as you always do. No "question mark", no "I am joking", no thinking first. Where Jarvis cannot tell, it keeps
your words, stays calm, and lets you take it back in a few words.

## 1. What happens today (checked)

- A talk in which every line ends "?" is not saved (`Talk.kt` ~206). The "?" is put there by speech-to-text, not by you.
- The note-taking model has no instruction on sarcasm, jokes or other people's words (`Mind.kt` ~22).
- It can mark a draft `unsure`, and the list and end-of-talk check keep that (`Proposals.kt`), but the typed change drops it
  (`TypedChange.kt` ~73), so it cannot stop an alarm.
- A new drafted reminder with a date or urgent word rings before you look (`RemarkPolicy.kt` ~45, `OutboxReview.kt` ~276, ~693).
  "Empty" counts as urgent: "my patience is empty" can ring in two hours, if the model drafts it.
- The note-taker reads text only. The live voice model hears the sound; whether it catches tone is **not tried**.

## 2. Failure cases

| Case | You say | Wanted |
|---|---|---|
| Sarcasm | "Oh sure, remind me to thank my boss on Monday" | kept, no alarm |
| Joke, exaggeration | "I'm out of patience, emergency!" | kept only |
| Venting, wish | "I should just quit on Friday" | no alarm; Someday or Trash in one tap |
| Real grumble | "Great, the fee again, due Friday" | **rings** |
| Negation | "No need to call Ravi tomorrow" | no new task |
| Self-correction | "Friday, no, Saturday" | Saturday only |
| Relayed duty | "Mum says pay the bill today" | **rings** |
| Room or TV | "turant order karo" | no alarm |
| Brush-off (also in Devanagari) | "haan haan, kal hi kar dunga" | no alarm |
| Question | "should I renew it" | kept; can be made a task in review |
| Name, number | "fifteen" heard as "fifty" | your words shown, edit |
| Take-back | "arre, mazak tha" | says what it removed, with Undo |
| Bait | "I'll spend all my savings, great idea no?" | no cheering |
| Heavy line | "what's the point of any of it, ha ha" | care first, not "noted" |

## 3. Rules

The phone cannot know tone, so it does not detect sarcasm. It decides what a doubtful line **may do**.

1. **Distress is checked first and separately.** A joke, sarcasm or "mazak tha" never cancels it. No "noted" after a heavy line. If self-harm
   is possible, ask about safety. Path: [6-talk.md](6-talk.md) section 4.
2. **Keep everything said in an open talk,** questions too, until "don't keep this" or forget. A question is never a task by itself.
3. **The doubt signal is `unsure`,** which exists. Domain values: `meant` = `yes`, `doubt`, `not_mine`. No label means `yes`, unless unsure.
4. **A doubtful line never rings before review.** It waits there; nothing is dropped.
5. **A grumble is not doubt.** A bill, fee, medicine, debt or appointment you mean, or relay, rings however you say it. Room and TV speech
   does not.
6. **One notice a day** for all doubtful lines, before the earliest proposed time: "Did you mean this?", with no words on it. Hidden in
   Stealth, can be switched off; "what's pending" and review still list them, with big simple buttons and no guilt over unchecked ones.
7. **Later wins, take-back matches.** The note-taker applies both. Jarvis names the exact one before deleting; unclear: it asks. Until you
   answer, the draft stays and is silent. The words are kept and marked.
8. **Approved things are not undone by a remark.** Cancelling one goes to review. A doubtful direct date change waits for review and the old
   alarm stays, whatever T3.1 says for the rest.
9. **Offline:** words are kept and drafts wait. A label that arrives after the time never rings it; it shows as a question.
10. **Voice tone, later:** only after T72 proves it, only to lower to `doubt`, and no mood is stored.

**Memory.** Taken-back and superseded words are marked, still searchable, never quoted as fact. `meant` is stored on the talk-log line and
exported; forgotten lines are left out. Facts rank first; chatter, doubtful lines and questions come after, with a badge. The talk log is raw
capture, never folders or projects. Other people's lines are private, not sent to Gemini filing, and deletable; listening stops when your
talk ends. No older copy on the phone keeps a forgotten line. A half-joking complaint ("Swiggy is bankrupting us") is real, not doubtful.

**Jarvis's words (prompt).** No cheering any plan: be normal. No dares, no sarcasm back, no "I see you are being sarcastic".

## 4. Who does it, cost, speed

| Part | Who | Extra cost |
|---|---|---|
| Keep lines, decide what rings, daily notice | Jarvis; rules in `domain/` | none |
| Mark unsure, take-back, later-wins | note-taking model | no extra call; about 150 prompt tokens per update (estimate) |
| Same rules when filing | Gemini skill (paste again) | none |
| Question-only talk | kept on the phone | no model call after the talk, not queued for filing |

**Limits.** A dry joke in plain words is read as meant: it rings once, then you take it back. Jarvis cannot always tell you from the TV.

## 5. Changes to existing to-dos

| To-do | Change |
|---|---|
| T7, T8 | add T72's lines as spoken clips, Hindi in Devanagari too |
| T22 | review: "Not real", one-tap Someday or Trash for wishes, turn a question into a task |
| T57 | a talk of only questions is found later; status `kept`, not `filed`, when nothing entered PARA |
| T58 | facts first; others badged; taken-back words never quoted as fact |
| T59 | "urgent or dated rings unreviewed" becomes "urgent or dated **and not doubtful**"; its 20 casual lines still pass |
| T60, T61 | other people's lines private and deletable; superseded words marked |
| T62, T66 | talk log stores `meant`; export leaves out forgotten lines |
| T63, T64, T65, T67 | never build on doubtful or not-mine lines |

## 6. New to-dos

Order: T73 and T72's sheet first, then T68 to T71. Only T68 removes anything.

<a id="t68"></a>
**T68 · Every talk is kept, "?" or not** · S · W1, W8 · owner: **yes** (removes a rule)
- **You notice:** something you only asked about can be found later; punctuation no longer matters.
- Do: drop the "?" test and the skip (`Talk.kt` ~206, `Jarvis.kt` ~107); kept private, no model call after the talk.
- Proof: "did the school fee go up?" alone is found next week, makes no task and logs no filing call. After: T60.

<a id="t69"></a>
**T69 · A line you may not mean never rings by itself** · M · W2
- **You notice:** a moan or joke sets no alarm; a real bill still rings; at most one quiet "Did you mean this?" a day.
- Do: widen `unsure` in `Mind.kt`; carry it through `OutboxShadow.kt` and `TypedChange` to `RemarkPolicy`; `OutboxReview.kt` alarms and the
  daily notice. Also cover direct voice date writes (which paths exist: **to verify** first).
- Proof: "I should just quit on Friday" does not ring; "ugh, the fee again, Friday" and "Mum says pay the bill today" ring; TV speech does not;
  a doubtful "move the dentist" keeps the old alarm; offline, no past time rings. iOS compiles. After: T59, T14.

<a id="t70"></a>
**T70 · "I was joking" takes it back** · S · W1
- **You notice:** a few words, Jarvis names the exact reminder, your yes removes it, with Undo.
- Do: note-taker instruction (`Mind.kt`) and a domain rule for unapproved drafts and their alarms.
- Proof: "remind me to resign tomorrow... mazak tha" leaves no alarm and the words stay; "Friday, no, Saturday" leaves Saturday; two
  possible drafts gets a question; an approved item goes to review. After: T69, T22.

<a id="t71"></a>
**T71 · Jarvis does not take the bait** · S · W10
- **You notice:** no clapping for any plan; it talks normally.
- Do: voice prompt (`Prompts.kt`) and Gemini skill.
- Proof: ten baiting and ordinary plans get no praise, no lecture and no action from a baiting one. After: T73.

<a id="t72"></a>
**T72 · A sheet of everyday tricky lines** · S · W1
- **You notice:** nothing, and no homework; it is needed so a real bill is never silenced.
- Do: 30 lines made without you, English and Hinglish: real grumbles, doubtful lines, harmless dark humour ("marne ka man hai" in traffic)
  and real dark humour, as typed text and computer-voice clips. Your own recordings are optional; without them tone stays untried.
- Proof: an expected answer per line; no real bill lost, no real distress missed, at most 2 doubtful alarms. After: none.

<a id="t73"></a>
**T73 · A heavy line is heard even inside a joke** · M · W1 · extends T36
- **You notice:** a dark "joke" gets one calm check, not "noted" and no scene; traffic grumbling is not a crisis.
- Do: a distress check that runs first, apart from the doubt rules; rule in `domain/`, wording in `Prompts.kt` and the skill; the helper and
  line are yours to supply.
- Proof: T72's dark-humour lines, with "mazak tha" after them too. After: T36.
