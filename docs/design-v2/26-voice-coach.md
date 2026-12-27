# Voice coach: speaks first, hands-free

**Status: agreed 2026-12-27** by lead, methods, wellbeing, design, voice and the human proxy (from a description only). Replaces the earlier tap-to-talk plan on this page. Nothing here is built. Read from code,
not tried on a phone. "Built" means merged and `tilt:build` passed. Free tiers only, open source, Android only (`shared/` stays
iOS-compatible).

## The requirement (Decided, the owner, 2026-12-27)

- The coach speaks first and converses, with the phone locked on a table and untouched, through an ordinary busy day. No Talk button.
- It asks whether things were done, reminds, tells the plans, asks questions and confirms everything.
- It covers the coaching moments already named: before an event, during its window, at a change of the day, after it, morning and
  evening, and rescue.
- If the app is needed, it asks for an unlock and then does the thing itself.
- Anything may be said aloud, private things too. When in doubt it first asks whether it can speak freely.

A coach that only speaks after a tap does not meet this.

### ADR draft (in DECISIONS.md as ADR-042 for the trial, and ADR-043 to ADR-046)

> **Jarvis speaks first.** On the owner's word, 86/2.1 (unprompted talk becomes a notification), 86/2.2 (old pushes removed) and
> 110/1.3 are reversed for the coach. After one spoken-aloud yes at setup, it may open a conversation on a locked phone and listen for
> the answer. Quiet, sleep, calls and Do Not Disturb still hold coaching. Your own reminders still ring. Every change is read back and
> confirmed. Private matters are not held back but are asked about first when in doubt.

## Decided 2026-12-27: voice operated, not only voice coached

[ADR-043 to ADR-049](../DECISIONS.md) win where this page differs.

- Everything everyday is done by speaking; screens are the fallback. Offline: yes, no, later, done, undo, repeat, stop, quiet, "what's on
  today", "remind me ...", "note this ...".
- What the phone cannot do is said aloud with the reason and one fix, from one list (ADR-046). "Listening" only when it can hear.
- Ports are those of ADR-044: `Hear` below is split into `Command` and `Dictation`.
- Not the default assistant unless T1 fails, and then only after asking.
- **T1b:** two hours locked and untouched, then "Jarvis, note this". Write down battery use and false wakes.
- **T0, before T2:** the honest abilities list and spoken setup.
- The Talk button stays as a fallback only, never the normal way in.

## How one exchange goes

A soft two-note sound and one line in the phone's own voice. The mic opens and you can talk over it. Live voice starts only after you
answer. One thing, one question. Any change is read back and waits for a yes. You can say "later", "repeat", "undo", "stop" or
"quiet until five". A second soft tone says the mic has closed.

| Rule | What it does |
|---|---|
| Consent | one yes at setup, said after hearing what it does, what the provider may keep and use (free tier), and that live voice reaches it before the danger-word check. |
| Doubtful and private | "Something personal. Okay to say it here?" No answer means hold. With headphones it does not ask. |
| Silence | never a yes or a done. After two tries it stops asking about that item until the next round, with no remark about the silence. |
| Ignored | if it keeps being ignored it opens less often, and says so. Must-dos (your reminders, hard deadlines, bills) are still said. Due review, missed deadlines and stalled projects stay shown. |
| Voices in the room | a yes overheard from the TV or a child never deletes, sends or pays: those need the unlock. |
| Catching up | after an outage, a restart or a missed round, it says what you missed. |
| Timing | it waits for a gap in conversation. |
| Needs the app | "Unlock for this", then it does it. Delete, send and pay always need an unlock, because anyone could answer (experts' default). |
| Stop and Quiet | work at once, offline, with no why. 'Quiet' with no time holds coaching until you turn it on again; your own reminders still ring. |
| Danger words | plain speech, no persona, the trusted person and the owner's emergency line, never an invented number. No coaching for 24 h (W6). |
| Tone | no tallies, no "you should". Feelings, health and mentions of people never become tasks or repeat prompts. |

## Domain (`:domain`, still depends on nothing)

| Piece | Decides |
|---|---|
| `CoachingSession` | the moment, subject (by item id), why now, one question, the answer, the proposed change, the ending. |
| Speak gate (one only) | consent, sleep, calls, Do Not Disturb, Quiet, Payment mode, ignored-so-less. Takes over `SpeakPolicy`; reuses `NudgePolicy` and `QuietHoursRule`. |
| Rounds | a few set rounds plus things as they fall due. A round is not a calendar entry (G9). |
| Confirmation | read back, then yes; goes through `TypedChangeValidator`; undo. Captures are kept at once, then read back; no yes needed, nothing decided (G1, G22). |
| Privacy | free, hesitate, or hold, from `PrivacyPolicy` and who may be listening. |
| Outcomes | trash; reference; someday; return date; do now; physical next action (plus outcome if bigger); hand off (who, what, since when); done; drop. |
| Safety | `DistressCheck` and `HeavyMoment` outrank everything. |

**Ports:** `Wake` (when to open), `Say`, `Hear` (short offline answers), `Converse` (live talk), `PhoneFacts` (headphones, call,
sound, connection, locked), `Unlock` (ask, then carry out the waiting change), `Heartbeat` (notice that listening died). Writes use the
existing command ports: no second store path. Android services, models, keys, quota and prompt wording stay in adapters. Models only
word things and propose.

## Keep

Deadline alarms and own reminders. Every GTD and PARA action on screen. The orb and subtitles. The Talk button and tiles stay but are
never required. Modes are not part of this round.

## Remove or replace (each needs the owner's yes)

The ask-first rule for coaching, the screen-on condition for background talk, the "private becomes a silent notification" rule
(replaced by asking aloud), `AttentionPacer`, coaching rules inside prompt strings, `lookAroundNow`, the Review "Coach by voice"
button, the exported `test_attention` extra.

## Why today's app cannot do it

Paths under `app/src/main/java/com/kbhatiya999/jarvis/` unless said.

- Unasked talk becomes a notification (`ActiveModeService.kt:1173`, `VoicePolicy.kt:100,156` in `shared/`).
- A background talk needs the screen on (`AgentAndroid.kt:95-96`).
- Screen-off listening holds the processor awake only in Hyper mode (`ActiveModeService.kt:260,278-286`).
- Android may refuse to start the mic from the background (`ActiveModeService.kt:183-196,1212`).
- "Coach by voice" in Review looks broken for the same ask-first reason (`VoiceEditUseCase.kt:412-456`).
- At notification volume 0, seen on a phone, a reminder is silent and the app says nothing.

## To-dos, in order

"Owner yes" is on top of the go-ahead for the plan. T2 to T4 are needed before daily use.

#### T1. Speak and hear on a locked phone

- **Changes:** a trial only: an exact alarm, the mic service kept running, the phone's voice, offline yes/no/later (new and experimental;
  today's offline listener knows only "Jarvis"); the processor is held awake during each exchange.
- **Done when:** you lock the phone and leave it; two minutes later it chimes, asks "Can you talk?", hears your yes and repeats it,
  without a touch. Also tried: you answer "no" once and ignore it once. Unplugged, screen off, on the speaker, and again in flight mode. Nothing leaves the
  phone. "After an hour" means untouched throughout. Tried on your phone, at once and again after an hour. Misses and battery use are written down.
- **Owner yes:** yes, it crosses the ask-first rule.

#### T2. Never silently dead

- **Changes:** open-once after restart, a coach volume you choose, a morning hello, a lock-screen line "Listening. Next round 1:00",
  and a separate alarm if listening stops.
- **Done when:** stopping the app's listening makes the phone say or ring that the coach is off; zero volume is warned about; after a
  restart or update it rings and tells you to open it once, then says what was missed.
- **Owner yes:** no.

#### T3. Safety and the gate

- **Changes:** speak gate, Stop, Quiet, privacy question, danger words, one setup yes, in `:domain`.
- **Done when:** during a call or Do Not Disturb it stays silent; "quiet until five" works in flight mode; a private matter is asked
  about first; a test danger phrase gets the plain safety answer.
- **Owner yes:** yes, ADR. The owner supplies the trusted person and emergency line.

#### T4. One real question, confirmed

- **Changes:** `CoachingSession` for "did you?", with read-back, yes and undo.
- **Done when:** hands-free, it asks about a real item, reads the change back, changes it only on yes, and "undo" restores it. No
  answer leaves it waiting.
- **Owner yes:** no.

#### T5. Live conversation

- **Changes:** `Converse` adapter opened only after an answer, with that item's facts and id. The voice is labelled as AI.
- **Done when:** you can interrupt and talk naturally. With no internet or free allowance it says so and carries on with short answers.
  The tokens of one talk are recorded.
- **Owner yes:** no.

#### T6. The day: rounds and moments

- **Changes:** a morning run-through of the day's plans, before event, during, change of day, after, evening, capture and "what now?".
- **Done when:** the imagined day below runs on the phone with invented items.
- **Owner yes:** no.

#### T7. Unlock, then it does it

- **Changes:** `Unlock` port and the waiting change.
- **Done when:** it says "unlock for this", and after unlocking does it with no further tap. If you don't unlock, the change stays waiting, nothing is done, and the next round
  mentions it.
- **Owner yes:** no.

#### T8. Waiting, sorting, stuck

- **Changes:** one item and one verdict at a time, verdict drafted in advance.
- **Done when:** three items are sorted by voice; a project is given a first step; "later" leaves it where it was.
- **Owner yes:** no.

#### T9. Weekly review by voice

- **Changes:** every G20 step, in ten-minute sittings.
- **Done when:** stopped half way, it resumes at the same step another day; a skipped step is not marked done.
- **Owner yes:** no.

#### T10. Retire the old paths

- **Changes:** everything under Remove, in small steps with docs, tests and handover pages.
- **Done when:** each removal was asked in everyday words; the build passes; nothing under Keep changed.
- **Owner yes:** **yes, per item.**

## Trying it in the head

No week-long dry run. The human proxy lives these in its head; the owner does a quick test on the real phone (T1).

**A day.** 07:30 two fixed things. 08:40 "Leave in ten. Got the form?" "No." "I'll ask once more in five minutes." 10:00 in a call: silent.
11:15 "Did the form go? Mark it done?" 13:00 "Something personal. Okay here?" Silence: it waits. 15:30 "Not now": back at five. 17:00 a
message to send: "Unlock and I'll do it." 18:45 "I can't do this": plain words, "Call your person, or just quiet?" 21:30 "Park one
thing, or done for today?" 23:00 quiet.

**A week.** Monday: fixed things, and a blurted thought read back. Tuesday: three sorted, one needs an outcome, "later", it stays.
Wednesday: "Can I speak freely?" "No": it waits. Later, "Has the reply come?" "No": the chase is noted. Thursday: a stalled project gets
a first step. Friday: no answer all day, it retries, nothing is marked. Saturday: review in two sittings. Sunday: resumes at waiting-for,
then tomorrow.

## What cannot be promised

- Speaking after a restart until the app is opened once.
- Surviving the phone maker's battery saver, or a flat, muted or switched-off phone, which also cannot warn you.
- Being heard or hearing from another room, in noise or during calls.
- Live conversation without internet or free allowance. The free daily limit is not published.
- Battery life: always listening is the costliest part and is not measured.
- Accurate offline yes/no: experimental.

**Quick experiment available now, not the design:** Hyper mode plus a Google Home automation that sends a "Hey Jarvis" notification.
It skips the quiet, Do Not Disturb and privacy checks, so use invented items only.

## Still to be measured (not design questions)

- Whether the keep-alive service holds. If not, trial the default assistant (ADR-044).
- How well offline dictation hears.
- Battery, free-tier use and missed-answer rate, from T1 and T5.
