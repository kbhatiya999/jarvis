# Talk: stray remarks that matter later

Back to [the design points](README.md). **2026-12-23.** Proposal, revised after an expert round and judged once by the `human` agent; the
judged to-dos are in [todos.md](todos.md). Nothing is built, run or tried on a phone. **(checked)** means read in the code that day.

**The idea (the owner may add to it).** You chatter. Most remarks are only knowledge and never become tasks. Weeks later Jarvis can recall
them, planning takes them into account, and scattered remarks can add up to a goal or project, or change one you have. It is a review
without being one. No questions while you speak. Changes are suggested, never made silently.

**Old data (owner).** Nothing is migrated or backfilled: the new store is designed freely. You will later export, make one large document
in simple English, and have it absorbed (T66, T67).

## 1. What action is it

Seven steps, and only two are new.

| Step | What happens | Action | New? |
|---|---|---|---|
| Hear | you say it; Jarvis stays quiet or says a word | `session` door, "stay silent" ([5-voice.md](5-voice.md)) | no |
| Keep | your words go into the **talk log** with the date | `keep_remark`: automatic, the model does not choose it | rule new |
| Recall | "what did I say about the school?" | `retrieve_reference` / `search_items` (`find` door) | no |
| Use in a plan | a plan starts from what you said | context for `plan_lightweight`, `plan_brainstorm` | no |
| Notice | several remarks point one way | **`notice_pattern`**: nobody says it | yes |
| Suggest | one quiet proposal with your words as proof | **`suggest_change`**, shown in Weekly Review, Get Creative | yes |
| Accept | yes, edit, no | `approve_outbox` / `reject_outbox` | no |

- **GTD:** the talk log is **unclarified**. It is not the in-tray and nobody has to empty it, but it may hold things to do.
- **A clear thing to do or owed** ("gas is nearly out", "Ravi owes me 2000") goes to the review list right after the talk, with no question
  while you speak. So does a date change mentioned in passing. **Urgent or dated ones also come back by themselves as a private reminder,**
  even if you never open the list. A direct command ("move the dentist to Friday") still follows decision T3.1.
- **PARA:** remarks have no folder. One is filed only when you ask or accept a suggestion.
- **Keeping never depends on a tool call:** chatter calls nothing ([5-voice.md](5-voice.md) rule 14).
- **Only inside an open talk** (wake word, tap, typing). Nothing here listens to the room.

## 2. Where it goes: Jarvis or Gemini

"Jarvis" is the phone app. "Gemini" is Google's Gemini: the app running your skill, or its free API.

| Step | Who | Speed | Free-tier cost | Offline |
|---|---|---|---|---|
| Hear | Jarvis (live voice) | low | part of the talk | voice no; typing yes |
| Keep | Jarvis, to a file on the phone | zero | none to save | yes |
| Recall | Jarvis, searching single remarks on the phone | zero to low | none; one Gemini call if words do not match | words yes; meaning no |
| Use in a plan | the plan's own call, Jarvis or Gemini | med to high | **no extra call:** top matches, up to 1.5k tokens | no |
| Notice | Gemini | high | one batch, at most weekly: only remarks new since last time, about 5k tokens at most | waits |
| Suggest, Accept | Jarvis | zero | none | yes |

**Raw remarks go to no third-party provider by default:** Gemini only, unless you opt in. Be plain about it: your voice goes to Google to
become text. What Google's free tier may do with it, and which providers typed chat uses today, are **not checked**.

## 3. Domain fit

### What exists (checked)

- A talk becomes one `:Capture` with its transcript (`core-coach/.../memory/Inbox.kt:26-44`); typed threads too
  (`shared/.../CaptureUseCase.kt:212`). The inbox wall is on (`SettingsDefaults.kt:19`), so the phone writes no `:Talk` records (`Memory.kt:874`).
- Talk audio is kept 30 days (`TalkAudio.kt:34-37`). Chat threads older than 30 days are deleted once their words are a capture
  (`Chats.kt:443`, `:531`).
- The background model can search captured words (`FastReads.kt:72-81`, `SkillRuntime.kt:166`).
- Within one talk, proposals must quote your words and are held for review (`domain/.../TypedChange.kt:136-141`, `OutboxReview.kt:40`).
- **Export** writes the whole database to a JSON file, captures included (`MemoryScreen.kt:88-125`, `MemoryExport.kt:37-119`). Private
  things only if you switch them on. It leaves out phone chats, talks still waiting to be sent, and audio.

### What breaks the idea today (checked)

1. **Pure chatter may never be saved.** A voice talk with no tool call, proposal or note is treated as general question-and-answer and
   not captured (`Jarvis.kt:107`, `Talk.kt:204-208`).
2. **Filing hides it.** A talk that "holds nothing for memory" is marked `discarded` (`SkillParts.kt:114`), and search skips it
   (`FastReads.kt:77`). Removing that filter would also bring back things you wanted gone.
3. **Long talks are cut when filed.** The filing query returns the first 1,200 characters (`SkillParts.kt:564`), and no other skill query
   reads the rest. What Gemini then does is not tried.
4. **Search is weak.** It returns 300 characters of a whole talk, from the start unless the exact phrase matches (`FastReads.kt:78-79`). The
   quick voice lookup searches filed items only and stops there (`VoiceToolsUseCase.kt:316-368`). Offline search misses waiting talks
   (`WordIndex.kt:157-164`).
5. **Privacy:** every capture is `normal` (`Inbox.kt:43`), including a journal entry you marked private or vault
   (`JournalUseCase.kt:53-64`; its mark is only words inside the text).

**Not checked:** Hindi against English in search; whether anything prunes captures in the database.

### Missing, in hexagonal terms

| Piece | Layer | Content |
|---|---|---|
| `Remark` | domain type | one line of yours: id, said at, words, items mentioned, sensitivity, source talk, forgotten |
| `Suggestion` | domain type | kind (new goal, new project, change, outdated assumption, **keep as note**), quoted evidence with dates, proposed change, state |
| Remark rules | domain | never a task by itself; later overrides earlier; private by default |
| Suggestion rules | domain | quotes verbatim; 3 remarks on 2 days; at most 3 open; rejected ones are listed and can be restored; nothing applied without yes |
| `RemarkLog` | port | append, search, forget, erase |
| Phone file, database copy, search index, Gemini prompts | adapters | the phone file is the store; the database copy is replaceable |

- **The store is a file on the phone** holding your own lines only, append-only, outside the 30-day chat pruning. The database may be
  deleted without losing it. A lost phone must not lose years, so a copy is made off the phone by itself (T66).
- **No `PatternFinder` port yet:** one caller and one model; add it when there is a second.

## 4. Privacy, forgetting, wellbeing

- **All talk captures are private by default;** a journal entry keeps its mark. Never in a notification or read aloud without headphones.
- Tell you once what is kept and for how long. "Don't keep this" drops the talk in hand.
- **Never volunteered or suggested:** mood, health, money trouble, drinking, conflict, how others behave. When you ask for a plan, health
  and money are read (Papa's knee, a budget); quarrels and venting only if you raise them.
- No "you said this four times". Suggestions are off until offered once, in the weekly look-back; never spoken, notified or nudged.
- **Forget:** hidden from recall and suggestions at once, and Jarvis says plainly what it cannot reach and why (a file already saved or given
  to Gemini stays there). Erasing needs a tap and keeps only the IDs, so it cannot come back.
- **Later wins:** recall says both with dates. A "maybe" does not override a firm statement.
- **Distress:** no persona, one tap to help. The helper and line are yours to supply. This extends T36, not a new to-do.

## 5. To-dos

T57 to T67 are in [todos.md](todos.md), with the judge's answers and the changes to T14, T28, T36, T46, T47 and T53.

| Order | To-do | Judge |
|---|---|---|
| 1 | T59 Chatter makes no work; nothing that matters is lost | yes |
| 2 | T60 Talk is private and tagged | yes |
| 3 | T57 Every remark kept and reachable | yes |
| 4 | T62 Talk log on the phone | yes |
| 5 | T66 A copy made without you | yes |
| 6 | T58 "What did I say about X?" | yes |
| 7 | T61 Don't keep, forget, changed | yes |
| 8 | T64 Try noticing by hand | yes |
| 9 | T63 Plans use what you said | yes |
| 10 | T65 One plain offer in the weekly look-back | yes, after a rewrite; "leave it" must not come back |
| 11 | T67 Take in your large document | **no**, kept as your request |

After a month: "maybe, closer to yes"; deleted after one dropped bill or one creepy lecture.

## 6. Questions for you (recommended answer first; still your decision)

1. **How long is it kept?** Facts and where papers are until you say, chatter 6 to 12 months; or everything until you say. Letting chatter go
   is a removal and needs your yes.
2. **What private things may Gemini read?** Health and money when you ask for a plan, quarrels and venting only if you raise them; or never.
3. **Suggestions?** Offered once in the weekly look-back after T64 works; or never.
4. **Where does the automatic copy go?** A complete database copy plus a file in a place off the phone that you pick; or the database only.
