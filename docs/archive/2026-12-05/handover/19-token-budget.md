# 19. A token budget per model: no request fails for being too large

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `19/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)).

> **Where the code lives now (25/5.2).** The size estimate, the model record's rests and the token budget this page built moved into the `freellm` module ([25](25-freellm-library.md)): `TokenBudget`, `ToolResults.compact`/`shorten`, `ModelStats`/`PingKind`, `OpenAiCompatClient` (`retryAfterOf`, `LlmException.retryAfterMs`/`perMinute`) and the `UsageLedger` are in package `dev.freellm` (`TokenBudget.kt`, `ToolResults.kt`, `ModelRecord.kt`, `OpenAiCompatClient.kt`, `UsageLedger.kt`). `RecordingChat` and `FreeTierKit.tokenLimit` stay in `shared`; `RequestFit` stays for the two steps that know Jarvis (the whisper and the planned window), its generic steps are `FitRequest` in the library (25/6.2); the failover this page's Step 7 built (`noteKeyFailed`, `rejectedProviders`, `markGeminiQuota`, `soonBack`) is `FreeLlm.run` (25/6.2) (`ToolResults.small`/`resultCap` are now `FreeTiers.small`/`resultCap`). Behaviour is unchanged. Below, "`TokenBudget`" and the like name those classes wherever they live.

Findings that drive it (2026-12-01, from the phone's log and a measurement of the code):
- **Requests fail for size.** The phone's log on 2026-12-01 18:37–18:39 shows Groq `openai/gpt-oss-120b` refusing three requests with HTTP 413: "tokens per minute (TPM): Limit 8000, Requested 10657" (10,525 and 10,661 the other two). Earlier days show the same for `gpt-oss-20b` and for `qwen/qwen3.8-27b` ("input tokens per minute").
- **The failing lane is the skill run, not the mind.** The mind's call went to the same Groq model a second later and was answered. What failed was `consult_mind` during a talk (the owner asked about a person; the whisper failed and the voice said it could not reach the information), and a run whose first step Gemini answered and whose second step moved to Groq after Gemini's 503.
- **Nothing keeps a request under a limit.** `OpenAiCompatClient.buildBody` sends the messages and tools as they are, with no `max_tokens` and no size estimate. The only answer to a 413 comes after it: `ModelStats.tooLargeUntil` holds the model back for `TOO_LARGE_DAYS` (7), `MemorySettings.noteModelOutcome` holds every other model of that provider back for a day, and `Memory` skips the whole provider for that request. So one big request takes Groq away from the small ones that fit.
- **What one consult carries** (measured with the code of 2026-12-01; tokens about characters ÷ 3.3 for this mix of English, JSON and Cypher, worse for Hinglish):
  - the whole ANSWER lane of the skill: **26,600 characters** (`SkillKit.staticChars(Lane.ANSWER)`; WAKE 14,300, EDIT 6,500), plus the read-only paragraph and `FastReads.PREFER` (about 600), though a read-only consult can never use the writing, filing or shape sections;
  - the tool definitions, sent on every round: 3 graph tools (1,100 characters), 4 fast reads (1,400), the phone tools (400 to 1,200);
  - the profile and the working set (capped at 8 items by `WorkingSetReader.render`);
  - the last 8 chat lines in full, with no size cap (`Memory.history`);
  - the request, with the last 3,000 characters of the talk (`Whisper.MAX_CONTEXT_CHARS`);
  - every earlier round again: the model's call and the whole tool result (up to 12,000 characters for a Cypher result, `GraphPolicy.maxResultChars`; 6,000 for a fast read), for up to 8 rounds.
  Together about 34,000 characters, about 10,500 tokens: what Groq reported.
- **The mind's call is next.** `Mind.SYSTEM` is 2,400 characters, but the transcript may be up to `Mind.MAX_TRANSCRIPT_CHARS` (24,000), so on the 10 to 20 minute talks the owner loves it reaches about 8,000 tokens and will hit the same limit.
- **A second test on the phone (2026-12-01 19:50–19:55, after 19/4.1, 5.1, 5.2 and 5.5):** no request was too large any more (four were shrunk to fit), but three of four memory checks failed. A consult and the mind's call in the same minute, or two rounds of one consult, add up past Groq's limit per minute (qwen: "input tokens per minute: Limit 7000, Used 4605, Requested 6078, try again in 31.6 s"). Each such 429 rests the model for 5 minutes (`ModelStats.REST_MINUTES` 5, 15, 60, 360) and the Groq key for 60 s (`KEY_LIMIT_REST_MS`), so when Gemini 3.8 Flash answered 503 "high demand" (twice in three minutes) nothing was left to answer. The estimate ran about 25% high (round 1: about 5,800 input tokens estimated, 4,605 counted).
- **Limits differ per model and come from the providers.** Groq sends `x-ratelimit-limit-tokens`, `x-ratelimit-remaining-tokens` and `x-ratelimit-reset-tokens` on its replies (tokens per minute; some models have separate input and output limits), and its 413 body states the limit and the size asked. OpenRouter lists each model's `context_length`. Gemini's free limits are far larger than any request the app makes. Whether Groq counts a request's `max_tokens` against the minute before the answer is written is not documented: 19/2.2 measures it.

Constraints: free tier only, but any mix of free tiers (owner, 2026-12-01): several models where a free limit is per model, several accounts where it is per account, several providers; the work is spread over them for the least disruption, with the most available and largest free tiers carrying most of it (Step 7); nothing here may make an answer worse on Gemini, which keeps the full lanes; the shared iOS targets must keep compiling.

## Step 1: handover

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: measure what is sent

### 2.1 Every call knows its size in tokens
> IN PROGRESS

Planned: each reply's `usage.prompt_tokens` and `completion_tokens` (sent by Gemini's OpenAI endpoint, Groq and OpenRouter) are kept beside the call in `CallLog`, with the app's own estimate (19/4.1), so the prompt inspector shows tokens and not only characters, and the estimate's ratio of characters to tokens can be checked per provider. The phone's log line for a 413 keeps "Limit N, Requested M".

### 2.2 How Groq counts the minute
> IN PROGRESS

Planned: an opt-in live test (like `MindEvalLiveTest`, the owner runs it with the Groq key from fnox) that sends the same small request with and without a large `max_tokens` and reads `x-ratelimit-remaining-tokens` after each, to settle whether the asked-for output is counted before it is written. Its answer decides 19/4.3.

## Step 3: know each model's budget

### 3.1 A budget per model, learned from the provider
Built as part of 19/7.1, at the grain the providers use, by [20](20-free-tier-framework.md) 3.1 and 3.3: the budget per model is the room left in its allowance's token windows (`FreeTierKit.tokenLimit`, behind `Memory.tokenLimit`), from the catalogue's limits (`FreeTiers`) tightened by what the provider said (Groq's `x-ratelimit-limit-tokens`, the "Limit N" of a 429 or 413), else `TokenBudget.limit`'s default for a model with no limit known. `ToolResults.small` is now `FreeTiers.small` (same models). The week-long "too small" mark (`ModelStats.tooLargeUntil`) and the provider-wide hold of 19/3.3 are unchanged.

### 3.2 The minute is shared
Built as part of 19/7.1 by [20](20-free-tier-framework.md) 3.1 and 3.2: `UsageLedger` counts each reply's usage per allowance in a sliding minute (cached tokens apart, Groq's headers overriding the local count), and `LedgerChat` leases a call's estimate while it is out, so the mind's call and a consult in the same minute are not sent together past the limit: the one that would not fit goes to another allowance (20/4.1), or fails to fit and moves on (19/4.2). The 2026-12-01 19:52 sequence is a test (`FreeTierMigrationTest`).

### 3.3 One too-large request no longer takes the provider away
> IN PROGRESS

Planned: a 413 records the size that failed on that model (feeding 19/3.1) instead of holding the provider's other models back for a day and skipping the provider for the request; the next model tried is one whose budget fits, whatever its provider.

## Step 4: fit before sending

### 4.1 One estimate of a request's size
`TokenBudget` (new) estimates a request's tokens and says how many a model may take.
- **`TokenBudget.estimate(model, messages, tools)`:** the whole JSON body as it goes over the wire (`OpenAiCompatClient.buildBody`: messages, tool definitions, escapes and all) at `CHARS_PER_TOKEN` (3.2), plus `ANSWER_TOKENS` (1,000) kept for the answer.
  - 3.2 is fewer characters per token than English needs, so Hinglish, JSON and Cypher aren't underestimated.
  - It errs on the large side: Groq counted 10,657 tokens for the 2026-12-01 consult, which this puts at about 12,000. 19/2.1 will check it against real usage.
- **`TokenBudget.limit(model)`:** the most one request may come to. Until 19/3.1 learns it per model, it's a fixed number per provider:
  - Groq `GROQ_LIMIT` 8,000: the free tokens per minute seen on gpt-oss-120b and -20b. qwen/qwen3.8-27b allows less, by input tokens, which 3.1 will learn.
  - OpenRouter and NVIDIA `OPEN_LIMIT` 32,000.
  - Gemini: none. Its free limits are far above any request the app makes, so nothing is estimated or shrunk for it.
- **The seam for 19/3.1:** the limit reaches the run through `SkillRuntime.limitOf`, which `Memory` sets to `Memory.tokenLimit` (`TokenBudget.limit` for now). 3.1 replaces that with the learned budget, and tests lift it to reach a provider's own 413.
- **What it changes, and why it's right:** the whole quick lane on free Groq comes to about 10,200 tokens. With the inbox wall off (`Lane.ANSWER`, `DEEP`, `BRIEF`), no shrinking can bring it under 8,000. Such a request is now refused before it's sent (19/5.5) and goes to the next model at once, instead of spending a call on a 413 and holding back every Groq model for a day. Groq's own answer was the same 413, so nothing is lost. Behind the wall the lean READ lane (19/5.1) fits.

Tests: `RequestFitTest.theEstimateCountsTheWholeBodyAndKeepsRoomForTheAnswer`, and `tooBigEvenAfterShrinkingIsNotSentAndTheRunSaysSo` (a full quick run on Groq never calls Groq; a read-only one answers). Three older tests were changed to keep testing what they test:
- `MemoryTest.theToggleRunsTheDeepSideHereOnTheChosenModel` and `aProviderWhosePlanCannotTakeTheRequestIsSkippedAndTheNextProviderAnswers` lift the limit (`tokenLimit = { null }`): the first stands for a model with room, the second reaches the provider's own 413.
- `SkillRuntimeTest.aThirdPartyModelGetsThePrivacyRule` uses an OpenRouter model.
- `MemoryTest`'s setup now counts chat lines that other tests left as already written (`talksWrittenUntil`). The shared conversation had made a hand-off record a talk from them, depending on the order the tests ran.

### 4.2 Only a model that fits is asked
> IN PROGRESS

Planned: the routing (`fallbackOrder`, the mind's `poolOrder`) asks only the models whose budget (19/3.1) and minute (19/3.2) take the estimate after shrinking (Step 5); when none fits, the request goes to the Gemini app as the heavy fallback (16/6.3) instead of failing.

### 4.3 Each lane asks for a set length of answer
> IN PROGRESS

Planned: an explicit `max_tokens` per lane (a short whisper answer, the mind's JSON, a deep answer) so the room for the answer is known and counted, sized by 19/2.2.

## Step 5: shrink to fit

### 5.1 A lean read-only lane for the voice
`Lane.READ` in `SkillKit`: a quick run that may only read reads about half of the skill. `SkillRuntime.run` picks it when `readOnly` is set, the run is `RunKind.QUICK` and the fast reads are offered (`SkillText.build(read = true)`). Behind the inbox wall that is every typed or spoken request, `consult_mind` and the whisper. Deep, wake and brief runs keep their lanes, and a read-only run without the fast reads keeps ANSWER, because it would lack the queries they stand in for.
- **What it reads:** persona; the whole graph vocabulary (it still writes Cypher reads); the charter's rules for answering (`charter.truth`, `a2a4` for one short question, `ugh` for never claiming a result); the playbook's reading answers; and the queries the fast reads do not stand in for: TODAY 1 to 3, SLIPPING, MISSED, CHECKIN, PLANNED, BELIEFS and WHY.
- **What it leaves out:** filing; every write shape; the charter rules that write (`a1`, `a1Guard`, `p`); `ask.result`, `ask.later` and `ask.recall`; and the RECALL, FRESH, RECENT TALKS, TALKS ABOUT, INBOX and UNSORTED COUNT queries. `find`, `what_was_said` and `timeline` answer those.
- **New host and tools paragraphs:** `SkillParts.HOST_PHONE_READ` (answer from memory, escalate for wide or long work, PLANNED is a window and not the truth, find first) and `TOOLS_PHONE_READ` (get-schema, read-cypher and the fast reads; no write tool). `SkillRuntime.READ_ONLY` and `FastReads.PREFER` are still appended.
- **Size:** 13,950 static characters (budget 14,500) against ANSWER's 26,597. A third-party voice consult's system prompt goes from 27,507 to 14,720 characters (`PromptGoldenTest` "phone read"), about 3,900 tokens saved on every consult and every round of it. The plan expected a third; it came to about half, because the CHECKIN, MISSED and SLIPPING queries stay. Today's ~10,600-token consult should come to about 6,700 tokens, under Groq's 8,000. That isn't measured on the phone yet (19/2.1, 19/6.2), and a run with several big tool results can still pass the limit until 19/5.2.
- **Unchanged:** the other lanes, byte for byte (their golden hashes are the same), and the Gemini skill (no part's text changed).

Tests: `ReadLaneTest` (`theReadLaneIsAboutHalfOfTheAnswerLaneAndCarriesNothingThatWrites`, `theReadLaneKeepsTheRulesForAnsweringAndEveryQueryItsPlaybookNames`, `aQuickRunBehindTheWallSendsTheReadLaneAndAnOpenRunTheFullOne`); `PlanVsTruthGuardTest` covers READ too; `SkillKitTest` holds it to its budget; `PromptGoldenTest` pins "phone read".

### 5.2 Old tool results become one line
`ToolResults` (new): a skill run sends every earlier round again on each call, so before each call to a small model the earlier rounds' tool results are shortened.
- **Shortening (`ToolResults.compact`):** oldest first, each earlier result becomes its first `HEAD_CHARS` (300) characters plus a line ("shortened to save room: this read-cypher result from round 1 had 40 rows and 6,012 characters; call it again if you need the rest"), until all the earlier results together fit in `EARLIER_CHARS` (4,000).
  - The newest round always stays whole, and so do the history and everything before the run's own messages.
  - A result already near 300 characters is left as it is.
  - The run keeps every full result; only what is sent is shorter. The call log (`RecordingChat`) records what was sent, so the prompt inspector shows the shortened text, and the phone's log says "shortened N earlier tool result(s)".
- **Smaller results (`ToolResults.resultCap`):** one result is capped at `SMALL_MODEL_RESULT_CHARS` (6,000) for a small model, for both read-cypher (`GraphPolicy.maxResultChars`, otherwise `DEFAULT_RESULT_CHARS` 12,000) and the fast reads (`FastReads.execute(maxChars)`, already 6,000).
- **Which models count as small:** until each model has a budget (19/3.1), every model that isn't Gemini (`ToolResults.small`). Gemini's free limits are far above any request the app makes, so its runs are unchanged. The plan's "a share of the model's budget" is left to 19/3.1, which will replace this proxy and the fixed numbers.
- **The worst case it left:** on Groq, a run full of big reads could still come to about 9,000 tokens. 19/4.1 and 19/5.5 now size every request and shrink it further or send it elsewhere.

Tests: `ToolResultsTest` (`earlierResultsAreShortenedOldestFirstUntilTheyFitAndTheNewestRoundStaysWhole`, `aRunThatFitsIsSentAsItIs`, `onGroqEarlierBigReadsAreShortenedAndResultsCappedWhileGeminiGetsThemWhole`).

### 5.3 History is capped by size
Done by [22](22-chats-and-threads.md) 4.1: `Memory.history` reads only the request's thread and at most 6,000 characters. Original plan: the chat history a run is given is capped by characters as well as by lines, newest first, so one long chat line (a pasted text, a voice turn) cannot fill the request.

### 5.4 The mind's transcript fits its model
> IN PROGRESS

Planned: the part of the talk the mind is shown is sized from the model's budget instead of the fixed 24,000 characters; its notes and the end-of-talk sweep (16/4.4) already carry what came before, so a smaller model sees the end of the talk and nothing is lost from the record.

### 5.5 A shrink ladder, in a set order
`RequestFit.fit` (new) runs before every call of a skill run (`SkillRuntime.run`, after 19/5.2's shortening). When the estimate (19/4.1) is over the model's limit, it shrinks the request in this order and stops as soon as it fits:
1. the chat history, oldest line first (the newest line goes last);
2. every earlier round's tool results shortened (`ToolResults.compact` with no room left), not just down to 4,000 characters;
3. the talk's context in a whisper: the part after `Whisper.CONTEXT_MARK` ("The talk so far, for context; …"). The owner's words stay;
4. the working set (PLANNED) left out of the system text, rebuilt without it only if this step is reached;
5. the newest round's tool results shortened too (`ToolResults.shorten`).

A lane's system text is never cut in the middle. Each step taken is logged ("made the request fit Groq openai/gpt-oss-120b: left out 3 history line(s); … (about 7,900 of 8,000 tokens)"), and the call log shows what was sent.
- **Too big even after the last step:** the request isn't sent. The run throws `LlmException(tooLarge)` ("too big for this model even after shrinking (about N of M tokens)"). `Memory`'s failover then skips that provider for this request and asks the next model, normally Gemini.
  - No call is spent, no key is rested (`noteKeyFailed` acts only on key and quota errors), and the model's stats aren't marked, because `RecordingChat` never saw a call.
  - This is the part of 19/4.2 that skill runs need now. Choosing only models that fit before routing is still 4.2.
- **In practice on Groq:** the READ lane with its tools is already about 6,000 estimated tokens, so a consult with long history or big reads takes a step or two of the ladder. It shrinks instead of failing.
- **Not covered here:** the mind's own call (`Memory.followTalkNow`), whose transcript is 19/5.4, and the edit lane and digest calls, which are small.

Tests: `RequestFitTest` (`aRequestThatFitsOrHasNoLimitIsSentAsItIs`, `itShrinksInTheSetOrderAndStopsAsSoonAsItFits`, `tooBigEvenAfterShrinkingIsNotSentAndTheRunSaysSo`).

## Step 6: check

### 6.1 A size test for every lane
> IN PROGRESS

Planned: a unit test that builds each lane's request in a typical and a worst case (long history, 8 rounds of big tool results, a 20-minute talk) and checks that after the ladder it fits an 8,000-token budget, and that on an unlimited budget nothing is shrunk (Gemini's answers do not change).

### 6.2 On the phone
> IN PROGRESS

Planned, with the owner's word and the phone's safety rules: a long talk with questions to `consult_mind` while Gemini is busy, then the phone's log read for a 413 (expected none) and the call log for the sizes.

## Step 7: spread the work across free tiers

Direction (owner, 2026-12-01): any mix of free tiers is allowed (several models where a free limit is per model, several accounts where it is per account, several providers); spread the work for the least disruption, with the models of highest availability and the largest free tiers as the main ones. Today the pool is a fixed failover list (`ModelPool.MIND`: two Gemini Flash models, then Groq gpt-oss-120b and qwen), behind the wall only Gemini and Groq (`ModelPool.PROVIDERS`), and a second key of a provider is used only after the first is refused (`MemorySettings.rotateKey`, up to `MAX_KEYS` 5).

Facts that shape it: a free limit belongs to an account and a model, not to a key. Groq counts per organisation and model; Gemini per project and model, and keys of one project share it (Google's forum also says it enforces against several projects made to get around the quota). Groq's prompt caching (gpt-oss-120b, possibly -20b) leaves cached tokens out of its rate limits. The terms of each provider about several free accounts are the owner's to check; this plan only makes the app use what it is given well.

### 7.1 Each allowance known, per account and model
Built by page 20: [20](20-free-tier-framework.md) 3.1 (the ledger: requests and tokens a minute, a day from the provider's boundary, cached tokens apart, Groq's headers as the truth), 3.2 (leases) and 3.3 (limits learned from the provider's words and headers, only tightened, stored per allowance), 3.4 (keys of one account are one allowance). OpenRouter's key and model info are not read (its day cap is the catalogue's 50, learned from its refusal).

### 7.2 A wider free pool, each model rated for its role
Built by page 20, except that no model has a grade yet: [20](20-free-tier-framework.md) 2.1 (the catalogue of ten free models with limits, tools, context and tier), 2.2 (providers as data; `ModelPool.PROVIDERS` is all four, OpenRouter's and NVIDIA's free models serving light work) and 2.3 (a grade per role tied to the mind's prompts; `Grades.shipped` is empty until the eval has run on a real model for each). Other models on Groq's and OpenRouter's lists are left to 20/2.4F.

### 7.3 Each call goes where there is most room
Built by page 20: [20](20-free-tier-framework.md) 4.1 (`FreeRouter`: grade first, times room, times recent answers, behind the wall), 4.2 (a model and a key stay put while they have room), 4.3 (the mind's call and a consult go to different allowances; background work keeps 30% of a day), 4.4 (one log line per model when nothing can serve). With the wall off the ticked lists still decide.

### 7.4 Rests that match the limit
A refusal now rests only what it is about, and only as long as the provider said.
- **The named wait:** `OpenAiCompatClient.retryAfterOf` reads "try again in 31.568571428s", "retry in 1m2.5s", "in 450ms" or a `Retry-After` header. `LlmException.retryAfterMs` carries it on a 429. `LlmException.perMinute` is a 429 with a named wait of up to `PER_MINUTE_MAX_MS` (2 minutes) and no day's limit; a longer wait is a day's limit (Groq: "tokens per day … try again in 3h0m5s").
- **The model's rest (`ModelStats.with`; `RecordingChat` passes the wait as `ModelOutcome.restMs`):**
  - a limit with a named wait rests exactly that long plus `RETRY_MARGIN_MS` (1 s), and isn't a step towards the long rests;
  - a limit with no named wait rests 1, 5, 15, 60 minutes (`QUOTA_REST_MS`);
  - busy (a 503 "high demand", a timeout) rests 30 s, 1, 2, 5 minutes (`BUSY_REST_MS`);
  - anything else as before, 5, 15, 60, 360 minutes (`REST_MINUTES`).
  - Before, all of these started at 5 minutes.
- **The key:** a limit per minute on a provider whose limits are per model (`Provider.perModelLimit`: Gemini, Groq) no longer puts the key aside for 60 s (`noteKeyFailed`). The key keeps serving its other models. If there's another key, it switches to it (another account may serve this very model at once) without resting the first.
- **The provider:** such a limit no longer skips every model of the provider for the request (`rejectedProviders`), so the next Groq model is tried. On Gemini it no longer pauses all of Gemini for 30 minutes (`markGeminiQuota`); only a day's limit does, for the wait Gemini named (`markGeminiQuota(wait)`) or `QUOTA_PAUSE_MS` when it named none. The wake path does the same.
- **Waiting instead of failing:** when no model is free for a request but one is back within `Memory.MAX_WAIT_MS` (10 s) and nothing else holds it back (its key, its provider), the request waits once for it (`Memory.soonBack`, `Memory.sleep`) and asks it. The log says "waiting N s for …", and so does the chat trace except on a wake.
- **What this changes from the 2026-12-01 test:** the qwen 429 ("try again in 31.6 s") would have rested qwen 32.6 s instead of 5 minutes. gpt-oss-120b's 429 would have rested it about a minute and not the key, so at 19:55, when Gemini was busy, both Groq models were free again. The minute itself still adds up (19/7.1) and the choice of model is still a fixed order (19/7.3).

Tests: `RestsTest` (`theWaitAProviderNamesIsRead`, `aModelRestsByTheKindOfLimit`, `aLimitPerMinuteOnOneGroqModelLeavesTheOtherModelsAndTheKey`, `aLimitPerMinuteOnGeminiDoesNotPauseGeminiForHalfAnHour`, `whenTheOnlyModelIsBackInSecondsTheRequestWaitsInsteadOfFailing`).

### 7.5 Several accounts as separate allowances
Built by page 20: [20](20-free-tier-framework.md) 3.4. Keys from separate accounts are used side by side (the router picks, per call, the key whose account has the most room, staying on the key that served the model lately), the key card's menu lets the owner say two keys are one account, the saved-keys list says which keys share an allowance, and the Free tiers screen shows each allowance's room today. Gemini's refusals name no project, so two keys of one Google project count as two allowances until the owner says they are one.

### 7.6 What was chosen and why, visible
Built by page 20: [20](20-free-tier-framework.md) 6.1 (one log line per call saying which account and model took it, how much room it had and why, also kept in the prompt inspector's call page as "Where it went") and 6.2 (Settings, Models, Free tiers: each allowance's room now and today, its rest, grade and last refusal, and where another account's key would help).

### 7.7 On the phone
> IN PROGRESS

Planned, with the owner's word: the same talk as 2026-12-01 19:52 (a few memory checks a minute apart while Gemini is busy) answered every time, read from the phone's log.
