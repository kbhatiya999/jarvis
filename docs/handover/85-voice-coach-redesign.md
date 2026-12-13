# 85 Voice Coach redesign (approved 2026-12-13; 5.1 waits for the owner's install go)

Persona is the Supercoach: one 2 to 4 second beat, then Jarvis acts. Jarvis never speaks as the persona.

## What the audit found (from reading the code, no live transcript yet)

- **Persona in every voice talk.** `Jarvis.systemPrompt` (`shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Jarvis.kt`) adds
  `Prompts.personaInjection` (`core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Prompts.kt`) whenever a persona is active: the style text,
  a 2 to 3 sentence opening in the persona's voice, a spoken "hand it over to Jarvis", then GTD steps. It covers talks Jarvis starts itself, and it
  ignores Stealth. Typed chat with memory on does not get it; typed chat with memory off goes to the voice session and does.
- **The voice is nearly blind.** Its live context is `voiceContext`, which renders the working set with `planOnly = true`: only "Talks you planned"
  (at most 8). No next action, routine, deadline, hurdle, free time, day mode or energy, although the phone holds them. The same prompt asks for
  "exact steps, cutoffs, schedules". Likely main cause of invented and vague replies.
- **Everything else waits on tools.** The prompt says to get how things stand from `consult_mind`, which answers later while the voice keeps talking.
- **Crowded instructions.** Every session carries the Gemini hand-over, attention coach, note taking, rant, day planning, language, addressed-speech
  and thinking-aloud rules, whether or not they apply.
- **Frozen and self-feeding.** The context is built once at the start of a session. The tail of the last typed thread is appended, old answers included.
- **No "Can't do it".** No such button exists, the living screens keep only a snooze end time (no count), and nothing classifies stall against miss.

## 85/1.1 The hard wall

Built. `Prompts.personaInjection` is gone and `Jarvis.systemPrompt` adds no persona text. `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/HandOffOnlyInGeminiTabGuardTest.kt` fails if prompt assembly names the persona again.

## 85/1.2 Persona chips on the Coach pane

Built. The "Stage coach" card and its three prompts are removed from `app/src/main/java/com/kbhatiya999/jarvis/living/CoachPane.kt`.

## 85/1.3 What an old talk carries forward

Built. `Chats.voiceContext` carries the person's own lines from the last typed thread, and Jarvis's last line only when it ends in a question.

## 85/2.1 One Now brief, built on the phone

> IN PROGRESS

One deterministic block, the same for voice, talks Jarvis starts and typed chat (they are separate models and must not contradict), within the existing 2500 character limit:
time, day mode and time band; minutes free until the next fixed thing; the Now pick with why it is first, its next open step and its project; up to
3 overdue or slipping items; open routines in this window; hurdles on any of these with ways through; energy and location when not expired, else
"unknown". An empty part says it is empty. In Stealth, titles are masked.

## 85/2.2 Keeping it current

> IN PROGRESS

Every tool that changes something returns the new brief, so a long talk does not act on the start of it.

## 85/2.3 The reply contract

> IN PROGRESS

Name one real item and one action, with a time box, in two sentences. Never state what is not in the brief or a tool result. When something needed is
missing, ask one question. Asked about something not in the brief, say it is not in today's brief and offer to capture it or look it up. Situational rules (attention pitch, rant, day planning) are added only to the sessions that need them.

## 85/3.1 When the Supercoach steps in

> IN PROGRESS

A "Can't do it" button on the Now card; a second snooze of the same item (the phone starts counting); a routine window or firm due time passed
unreported. Stall or miss is decided by rule, not by a model. At most one beat per item per day.

## 85/3.2 The beat

> IN PROGRESS

2 to 4 seconds, tap to skip, none in Stealth: `playful_push` or `honest_sting` for a stall, `warm_reset` or `steady_presence` for a miss.
`honest_sting` only from the third stall on a small item. Moods are an optional tag on the existing clip slots (Studio template, validator and pack
parser change together); a pack without tags uses its plain clip.

## 85/3.3 The hand-back to Jarvis

> IN PROGRESS

A card, spoken too if a talk is open, that works offline with no model: **Start 5 minutes** (the next open step, else ask for one), **Move to
tomorrow**, **Log what is blocking it**.

## 85/4.1 Data

> IN PROGRESS

No new Neo4j label or property planned: blockers, `nudge_snoozed` events, `State` slots and `DEPENDS_ON` steps exist. To confirm when built: that the
living snooze records its event. Phone only: a per item snooze count and last beat day. `docs/SCHEMA.md` changes only if that check fails.

## 85/4.2 Screens

> IN PROGRESS

Today: "Can't do it" and the first step under the Now card. The living settings sheet, not a main screen: a "What Jarvis sees" view of the brief, so a wrong answer can be traced to wrong
data or a wrong reply.

## 85/5.1 Checking it

> IN PROGRESS

Compile, iOS shared compile and source guards, then about ten fixed spoken questions on the Fold, each answer compared with the brief.
`docs/BEHAVIOR_SPEC.md` gets the reply contract and the beat rules; `docs/DECISIONS.md` gets the wall.

## Order

1 (the wall), then 2 (grounding), tried on the phone before 3 (the handoff). 4 lands with whichever step needs it.
