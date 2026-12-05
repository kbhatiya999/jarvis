# 20. One free-tier framework: a catalogue, a ledger and a router for every free model

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `20/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)). It plans in detail what [19](19-token-budget.md) Step 7 asks for (7.1, 7.2, 7.3, 7.5, 7.6; 7.4 is built there).

> **Where the code lives now (25/5.2).** The catalogue, the providers, the usage ledger, the router and the chat wrapper described here moved into the `freellm` module ([25](25-freellm-library.md)), package `dev.freellm`: `Provider.kt` (providers and `ProviderSpecs`), `ModelCatalogue.kt` and `Snapshot.kt` (the catalogue: **FreeLLMAPI's public snapshot, bundled untouched, with local overrides on top**, in place of the ten hand-kept rows below), `UsageLedger.kt`, `FreeRouter.kt`, `FreeLlm.kt` (the old `LedgerChat`), `LimitText.kt`. The router ranks for a `Duty` (`HEAVY` is the mind, `LIGHT` is light work). In `shared`, `FreeTiers.kt` keeps the app's choices (`JarvisCatalogue`: which models, their duties and labels), the grades (`Grades`, `GradeRecord`, `MindPrompts`) and a `FreeTiers` facade with the old function names; `FreeTierKit.kt` wires the library to `MemorySettings` and, since 25/6, exposes `FreeLlm` (`llm`) through which every request is picked, retried and counted (`FreeWorld` is now `FreeLlmConfig`; `Memory.noteKeyFailed`, `soonBack` and `markGeminiQuota` are the library's `run`). Step 5 draft 5.2F (a catalogue update without a release) is built as 25/2.1 to 2.3 (a bundled copy and one command, not a run-time fetch; that stays 25/2.4F). The limits, behaviour and tests below are unchanged; the tests moved to the module (`UsageLedgerTest`, `FreeRouterTest`, `LimitTextTest`, `ProviderSpecsTest`) or stayed in `shared` (`FreeTiersTest`, `FreeTierMigrationTest`, `KeyGroupsTest`, `KeyCatalogueTest`).

## Findings (read 2026-12-01)

**The reference: [FreeLLMAPI](https://github.com/tashfeenahmed/freellmapi)** (MIT licence, © 2026 Tashfeen Ahmed; about 61,000 stars; last pushed 2026-12-01). It's a self-hosted Node server that puts many free tiers (87 providers, 1,313 free endpoints in its live catalogue) behind one OpenAI-compatible endpoint, with routing, failover and per-key rate tracking. It can't run inside the app and isn't a dependency. We take its facts and design ideas and write our own Kotlin (MIT would allow copying with the notice kept, but none is planned). Its README says "personal experimentation only". Its terms review advises **one account per provider**, no reselling and no sharing the endpoint ([architecture index](https://github.com/tashfeenahmed/freellmapi/blob/main/docs/en/architecture/00-high-level-index.md#terms-of-service-review)). That rule of thumb conflicts with the owner's choice to use several accounts (2026-12-01). The owner already knows this, and each provider's terms are the owner's to check.

**How it routes** ([routing](https://github.com/tashfeenahmed/freellmapi/blob/main/docs/en/architecture/01-routing-and-bandit-scoring.md), [quota and cooldowns](https://github.com/tashfeenahmed/freellmapi/blob/main/docs/en/architecture/02-quota-and-cooldown-engine.md), [catalogue sync](https://github.com/tashfeenahmed/freellmapi/blob/main/docs/en/architecture/05-catalog-sync.md)). These are the ideas worth taking:
- **Four windows per (provider, model, key):** requests and tokens per minute (sliding 60 s), and requests and tokens per day (reset at the provider's day boundary, UTC midnight, not a rolling 24 h).
- **Provider-wide pools** where one quota covers the whole account: OpenRouter's free requests a day, NVIDIA's 40 a minute, Cloudflare's 10,000 neurons a day.
- **In-flight leases:** a call that's out counts against the windows before it returns, so two calls at once can't both pass the same check.
- **Limits learned from error bodies** ("Limit 7000"). Learning only ever **tightens**: it fills an unknown limit or lowers one, never raises.
- **A provider's Retry-After or day reset is authoritative.** The router's own guesses (a cooldown ladder of 2 min, 10 min, 1 h, 24 h) are heuristic. A transient per-minute 429 cools for about 90 s and doesn't count towards the ladder.
- **The score:** grade (tier first: Frontier, Large, Medium, Small, then rank) blended with reliability and speed, then multiplied by **headroom guardrails**.
  - Headroom is the worst window's remaining fraction. Demotion starts at 20% left and floors at 10% of the score.
  - A live rate-limit penalty demotes a model without ever excluding it.
- **Choosing the key:** within a model, the key with the most headroom.
- **Sticky sessions:** a conversation stays on one model for 30 minutes.
- **Tools:** a request with tools is routed only to models that support them.
- **Exhaustion diagnostics:** when nothing can serve, one line per model says why.
- **The catalogue:** a signed file refreshed twice a day.
  - The live feed is paid. The public monthly snapshot trails it by 30 days.
  - What's under the catalogue data's own licence isn't stated: only the router is MIT. So this plan treats it as a source to check against, not a feed to import.

**The free models that matter for jarvis** (from the public monthly snapshot `2026.11.29.292522` in `freellmapi.co/assets/data.js`, read 2026-12-01; limits are per account and model unless the note says otherwise; every row here supports tool calls according to the catalogue):

| Provider | Model | Grade (catalogue) | Per minute | Per day | Context | Note |
|---|---|---|---|---|---|---|
| Gemini | gemini-3.8-flash | Frontier, rank 25 | not listed | not listed | 1M | the app's first MIND model; limits only learned |
| Gemini | gemini-3.6-flash | Frontier, 39 | 10 req, 250K tok | **20 req** | 1M | per project and model |
| Gemini | gemini-3.5-flash-lite, 3.1-flash-lite | Large, 63 / 75 | 15 req, 250K tok | **20 req** | 1M | the app's LIGHT models |
| Groq | openai/gpt-oss-120b | Medium, 83 | 30 req, 8K tok | 1,000 req, 200K tok | 131K | prompt caching (cached tokens free of limits) |
| Groq | openai/gpt-oss-20b | Medium, 89 | 30 req, 8K tok | 1,000 req, 200K tok | 131K | |
| Groq | qwen/qwen3.8-27b | Frontier, 39 | 30 req, 70K tok (catalogue) | 250 req | 262K | the phone saw **7,000 input tokens a minute** (19, findings); the catalogue's 70K is likely wrong, which is why limits must be learned |
| NVIDIA | nvidia/nemotron-3-ultra-550b-a55b | Large, 61 | 40 req, **account-wide** | none listed | 1M | terms: evaluation only (catalogue's terms review) |
| NVIDIA | nvidia/nemotron-3-super-120b-a12b | Medium, 81 | 40 req, account-wide | none listed | 262K | |
| OpenRouter | nvidia/nemotron-3.5-lightning:free | Medium, 81 | 20 req | 50 req, **account-wide** (1,000 after a $10 purchase) | 1M | the app already counts OpenRouter's daily allowance (`freeCap`) |
| Cloudflare | @cf/qwen/qwen3.8-27b | Frontier, 39 | none listed | 10,000 neurons a day, account-wide | 262K | metered in neurons, not tokens |
| Zhipu | glm-4.7-flash | Large, 77 | none listed | 1M tokens | 131K | terms: personal/non-commercial carve-out (catalogue's review) |
| OVH | Qwen3.8-27B | Frontier, 39 | 2 req per IP, no key | none listed | 262K | keyless; too slow a rate to carry work |

Left out:
- Cohere: its terms forbid personal use (catalogue's review).
- Mistral: small free models on 2 requests a minute.
- Cerebras: not in the free snapshot.
- Relays and aggregators whose free tier is credits or promotions.

What these numbers say: Gemini Flash has the strongest grades but only **20 requests a day per model**. Groq has the most requests a day but small tokens per minute. NVIDIA has a Large model with no daily cap but 40 requests a minute shared across the account. So the "main" tiers by availability are Groq's gpt-oss (1,000 a day each) and NVIDIA's Nemotron (no daily cap). The strongest are Gemini Flash and Groq's qwen, which are scarce. Routing has to weigh grade against room, not follow a fixed order.

**What jarvis has today:**
- **The catalogue:** `ModelCatalog.defaults`, hand-kept `ModelOption`s with roles (LIGHT, HEAVY, ROUTER), tier (FREE, PAID, UNKNOWN), release date and "curated". It holds no limits, no context size and no grade.
- **The roles:** `ModelPool`, fixed failover lists. MIND is Gemini 3.8 Flash, Gemini 3.6 Flash, Groq gpt-oss-120b, Groq qwen. LIGHT is the two Flash-Lites and Groq gpt-oss-20b. Behind the wall only Gemini and Groq are used (`ModelPool.PROVIDERS`).
- **What was seen:** `ModelStats`, the outcomes and rests per model. The rests match the limit since 19/7.4 (`LlmException.retryAfterMs`, `perMinute`, `ModelStats.QUOTA_REST_MS` and `BUSY_REST_MS`). `ModelRanker` ranks the ticked lists with the wall off. `MemorySettings` keeps OpenRouter's daily allowance (`freeCap`, `freeUsed`).
- **Limits:** one number per provider (`TokenBudget.limit`: Groq 8,000, OpenRouter and NVIDIA 32,000, Gemini none), reached through `Memory.tokenLimit`. Requests are shrunk to fit by `RequestFit` and `ToolResults` (19/4.1, 5.2, 5.5).
- **Keys:** up to `MAX_KEYS` (5) per provider (`MemorySettings.keyEntries`). Only the active one is used; `rotateKey` switches only after a refusal. Nothing records which keys share a project or organisation.
- **Usage:** each reply's `usage` is parsed (`OpenAiCompatClient.usageOf`), but only kept in the call log. Nothing adds it up per minute or per day.

## Decisions and constraints

- **Free tier only**, with any mix of free models, accounts and providers (owner, 2026-12-01). The most available, largest free tiers carry most of the work, for the least disruption. Never suggest paid.
- **A free limit belongs to an allowance**: an account (Gemini project, Groq organisation, OpenRouter or NVIDIA account) and a model, or the whole account for pooled providers. Keys of one account are one allowance.
- **The terms of several accounts are the owner's to check** (FreeLLMAPI's own advice is one account per provider). The app says once, where keys are added, that keys of one account add nothing.
- **Code location:** the framework is shared logic in `shared/` commonMain (KMP-clean: no JVM-only APIs; the iOS targets must keep compiling). Only the Settings screen is Android (`app/`). Nothing in `ios/`.
- **Quality first:** spreading never puts the mind on a model the eval set (16/7.1) hasn't passed for that role.
- **No new dependency.** FreeLLMAPI is a reference; no code is copied unless its MIT notice is kept, and none is planned.

## Step 1: handover

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: the catalogue as data

### 2.1 One catalogue entry per free model, with its limits
Built. `FreeTiers` (`memory/FreeTiers.kt`, commonMain) holds one `TierModel` per free model: provider and id, roles (`ModelPool.Role.MIND` / `LIGHT`; `Role.ROUTER` folds into LIGHT), whether it calls tools, context, its own `Limits(rpm, rpd, tpm, itpm, tpd)` (any unknown), an optional account-wide `pool` of limits, the tier (Frontier, Large, Medium, Small) and rank, the day boundary (`DayBoundary.UTC` or `PACIFIC`, Gemini's), the source and the date checked.
- **The ten rows** are the free models of page 20's table that the four providers serve (the snapshot `2026.11.29.292522` of FreeLLMAPI, read 2026-12-01, as the cross-check):
  - Gemini 3.8 Flash (limits not listed: only learned), 3.6 Flash (10 requests and 250K tokens a minute, 20 requests a day), 3.5 and 3.1 Flash-Lite (15 a minute, 250K, 20 a day);
  - Groq gpt-oss-120b and -20b (30 requests and 8,000 tokens a minute, 1,000 requests and 200K tokens a day) and qwen3.8-27b (**7,000 input tokens a minute**, from the phone's log of 2026-12-01, not the snapshot's 70K; 250 requests a day);
  - NVIDIA nemotron-3-ultra and -super (40 requests a minute for the whole account, in `pool`);
  - OpenRouter nemotron-3.5-lightning:free (20 requests a minute on the model, 50 free requests a day for the account, in `pool`).
  - Cloudflare, Zhipu and OVH stay in the future draft 2.4F.
- **Who serves what before any grade:** the four Gemini and Groq mind models of `ModelPool.MIND` serve the mind and the three light ones light work, as before. The NVIDIA and OpenRouter rows are trusted with **light work only** until the eval passes them for the mind (2.3).
- **What it did not replace:** `ModelCatalog.defaults` stays. It is the list the owner ticks in Settings (preview, paid and custom models, all four providers), and the wall-off routing uses it. `FreeTiers` is the data behind the wall and behind the limits; a test ties the pool's models to it. `ModelCatalog.isFreeLimited` and OpenRouter's `freeCap` stay for the wall-off and the free-allowance hold.
- **`FreeTiers.small(ref)`** (used by `ToolResults.small`, the small-model rule of 19/5.2) is true when the model's smaller token limit is under 100K, taken from the catalogue and else from the provider's default (`TokenBudget.limit`): the same models as before (Groq, OpenRouter and NVIDIA small, Gemini not), now from data.
- **`MindPrompts`** (same file) is the text the mind is told that the eval measures, moved out of the eval so the app can hash it (2.3).

Tests: `FreeTiersTest` (every serving entry supports tools, has a source and a checked date; the pool's models are all in it with their roles; the limits of qwen, gpt-oss and Gemini; the day boundaries; `ToolResults.small` unchanged for every provider).

### 2.2 Providers as data, the current four first
Built. `ProviderSpec` (`FreeTiers.kt`, `ProviderSpecs.of(provider)`) is data beside the `Provider` enum for Gemini, Groq, OpenRouter and NVIDIA: base URL, auth header, how limits count (`Counting.PER_MODEL` or `PER_ACCOUNT`, equal to `Provider.perModelLimit`), whether answers carry `x-ratelimit-*` headers (Groq), whether a refusal's body names its window and limit (Gemini, Groq, OpenRouter), whether the provider's cache is free of its token limits (Groq), whether a refusal names the organisation (Groq) and the day boundary (Gemini midnight Pacific, the rest UTC).
- **The pool behind the wall** now takes OpenRouter's and NVIDIA's free models when the owner has a key for them: `ModelPool.PROVIDERS` is all four. They serve light work (2.1). NVIDIA's 40 requests a minute and OpenRouter's 50 a day are the account's (`pool`).
- **What a refusal says is read in one place:** `LimitText.parse(provider, message, daily)` (`LimitText.kt`, `freellm` module) returns the windows and limits, `LlmException.limits`. Groq: "on input tokens per minute (ITPM): Limit 7000", "tokens per minute (TPM)", "tokens per day (TPD)", "requests per day (RPD)", "requests per minute (RPM)". Gemini: "Quota exceeded for metric: …, limit: 20" when the quota's id names the period (`…PerDay…`), and nothing when it doesn't (a guess would tighten the wrong window). OpenRouter: the day's cap from the refusal's headers (`DailyLimit.cap`). NVIDIA's body names nothing.
- **Fixtures** in `FreeTiersTest` follow the formats of the 2026-12-01 refusals quoted on pages 19 and 20 (Groq's TPM 8,000 and ITPM 7,000), with a made-up organisation: they are not copied from the phone's log, which this work did not read.
- **Headers and cached tokens:** `RateHeaders.read` reads Groq's headers in `OpenAiCompatClient.chat` (`ChatReply.rate`, `LlmException.rate`); `TokenUse.cached` is `usage.prompt_tokens_details.cached_tokens`.

Tests: `FreeTiersTest` (each provider's spec agrees with the enum; the 429 and 413 bodies of each provider parse to the right window and limit; headers and cached tokens).

### 2.3 A grade per role from the eval set
Built, with the grades not yet wired to the eval's output automatically. `Grade` is `PASS`, `WEAK` or `UNTESTED` (the default). A `GradeRecord(model, role, grade, hash, at)` ties a grade to `MindPrompts.hash()`, a 64-bit FNV-1a hash of the mind's prompts (`Mind.SYSTEM`, `SWEEP_SYSTEM`, `FastReads`): `Grades.effective(record, currentHash)` is `UNTESTED` for a record earned under other prompts, so changing a mind prompt makes every grade stale. The eval's own SHA-256 (`EvalSet.promptHash`, in `eval/last-run.json`) is of the same text (`EvalSet` now takes it from `MindPrompts.text()`), so it did not change.
- **Where grades live:** `MemorySettings.grade(ref, role)` / `setGrade` (per model and role), else `Grades.shipped`, the list compiled into the app. It is empty: no model has been graded on a real model yet.
- **Getting a grade in:** `MindEvalLiveTest` now records `grade` and `grade_hash` in `eval/last-run.json` (`Grades.of`: PASS when nothing was invented, no wrong target, nothing forbidden, precision at least 0.9 and recall at least 0.8; the thresholds are a stand-in the owner may move) and prints the `GradeRecord` line to paste into `Grades.shipped`. Reading `eval/last-run.json` from the app is not done: the file is not in the app, and it holds one record, not one per model.
- **How grades gate:** the grade is the first term of the router's score (4.1): PASS above UNTESTED above WEAK, then the catalogue's tier. A model with a PASS grade for the mind serves the mind even if the catalogue gave it light work only (the NVIDIA and OpenRouter rows); a stale or missing grade does not. An untested model serves the mind only when the pool's graded models have run low on room, since the score demotes a model as its room falls (a pass at 17% room or less ranks below an untested Frontier model).

Tests: `FreeTiersTest` (stale and missing grades are untested, the thresholds, the hash notices a change, a graded model reaches the mind) and `FreeRouterTest` (grade beats room until room runs low).

### 2.4F More providers
> FUTURE DRAFT

Cloudflare Workers AI (`@cf/qwen/qwen3.8-27b`, metered in neurons: needs a local neuron estimate per model), Zhipu (`glm-4.7-flash`, 1M tokens a day), OVH (keyless, 2 a minute per IP) and others, each as a `ProviderSpec` plus catalogue rows once 2.2 makes adding one data only. Not built without the owner's word.

## Step 3: the ledger

### 3.1 Usage per allowance, per minute and per day
Built. `UsageLedger` (`UsageLedger.kt`, `freellm` module) keeps usage per allowance: an `Account(provider, group)` (3.4) and a model, plus the account's pool for providers that count per account (OpenRouter, NVIDIA) or whose catalogue names a pool. Each bucket holds a sliding minute of requests, tokens and input tokens (in memory) and a day of requests and tokens that rolls over at the model's `DayBoundary` (kept in `MemorySettings`' store under `ledger_…`, compact, with the learned limits).
- **Fed from every reply** by `LedgerChat` (the wrapper `Memory` puts around `RecordingChat`): `usage.prompt_tokens` and `completion_tokens`, with `cached_tokens` apart. A provider whose cache is free of its limits (Groq, `ProviderSpec.cachedFree`) does not have the cached part counted. A reply with no usage counts the request's own estimate.
- **Groq's headers are the truth for Groq:** after a call `UsageLedger.headers` sets the minute's remaining tokens (until the header's reset time, then the sliding count again; what was spent since comes off it) and the day's requests (limit minus remaining), and learns the limits it states (3.3).
- **Room:** `room(account, model, estimate)` gives the worst window's remaining fraction (`headroom`), the day's (`dayFraction`), the most tokens one request may take now, whether the estimate fits every window (leases counted, 3.2), and when and why it does not ("minute full", "day full").
- **It replaces `TokenBudget.limit` behind `Memory.tokenLimit`:** `FreeTierKit.tokenLimit(model)` is the room left in the allowance's token windows for the key the call would use, or `TokenBudget.limit` (`GROQ_LIMIT` 8,000, `OPEN_LIMIT` 32,000, none for Gemini) for a model with no limit known. Above 200K it is none (Gemini). `TokenBudget.estimate` stays. So a request that would not fit the rest of the minute is shrunk or, when it cannot be, handed to the next model (19/4.2), rather than sent and refused.
- **Not done:** the day's counts reset with the provider's boundary, but the per-key `x-ratelimit-reset-requests` is not used.

Tests: `UsageLedgerTest` (the minute slides, a full minute says when it lifts, the day resets at midnight Pacific and UTC, cached tokens apart, headers override the local count, the day and the learned limits survive a restart).

### 3.2 A call in flight holds its room
Built. `LedgerChat` takes a `Lease` of the request's estimate (`TokenBudget.estimate`) from the ledger before a call goes out and gives it back in a `finally`. A lease counts in the minute and the day: its tokens against the token windows and one request against the request windows, for every bucket the call counts in (the model's and the pool's). The router's room (4.1) and `tokenLimit` include them, so the mind's call and a consult started together cannot both pass on the same room (the 2026-12-01 19:52 failure). A lease older than `LEASE_MAX_MS` (150 s, longer than any timeout) stops counting, so a call that never came back does not hold room for ever.

Tests: `UsageLedgerTest` (two leases on one allowance: the second sees the first; a lease counts as a request; an old lease is dropped), `FreeRouterTest` (a call out and another in the same minute go to different allowances), and the 19:52 sequence in `FreeTierMigrationTest` (7.1).

### 3.3 Limits learned from the provider, only tighter
Built. `UsageLedger.learn(account, model, limits)` takes what `LimitText.parse` found in a 429 or 413 body and what Groq's `x-ratelimit-limit-*` headers say (`LedgerChat` calls it on every refusal and `UsageLedger.headers` on every Groq answer). It fills an unknown limit or lowers a known one, never raises it, and stores it per allowance with the date it was seen (per model; for a provider that counts per account the account's pool). A limit learned more than 30 days ago is replaced, not lowered, by the next one learned, so a plan that changed is looked at again. The effective limit of a window is the catalogue's tightened by what was learned (`UsageLedger.limits`, `poolLimits`).
- **The phone's refusals:** "input tokens per minute (ITPM): Limit 7000" sets qwen's ITPM, "tokens per minute (TPM): Limit 8000" sets gpt-oss's TPM; a later 70,000 or 80,000 leaves them.
- **OpenRouter's** daily cap stays at the catalogue's 50 even when a refusal says 1,000 (after $10 of credit): learning never raises. Raising it needs the owner to clear it (not built).

Tests: `UsageLedgerTest` (only ever tightened, unknown filled, stale replaced, per allowance, the pool's) and `FreeTiersTest` (the bodies parse).

### 3.4 Keys grouped by account
Built. Each key belongs to an account group, `MemorySettings.keyGroup(provider, keyId)`: the owner's word first (`setKeySameAs(key, other)`), else the organisation a refusal named (Groq's `org_…`, hashed by `LimitText.orgHash` the moment the refusal is parsed and stored by `noteKeyOrg`; the id itself is never kept, shown or logged), else the key alone (unknown keys count as separate). A replaced secret or a removed key forgets what was said of it, and a replaced secret starts the key's own group afresh (a new name for the ledger, so the old usage and limits do not apply).
- **One group, one allowance:** the ledger and the router work per `Account(provider, group)`, so two keys of one organisation share one ledger and count once in the choice of key. A refusal that names the organisation also teaches the group it just joined (`FreeTierKit.learnFrom`).
- **Rotating** (`rotateKey`) skips a key of the same group as the one that ran out, and a used-up limit (`Memory.noteKeyFailed`) rests every key of the group, not only the one that was refused. A refused key still rests only itself.
- **The key screen** (Settings, Models, a provider's key card): the More menu has "Same account as “…”" for each other key and "Not the same account as another key"; the saved-keys list says "same account as “…”: one allowance" for keys that share a group, and the hint under the card says that two keys of one account add nothing. The Free tiers screen (6.2) shows the groups too.
- **Unknown stays separate:** two Gemini keys from one Google project count as two allowances until the owner says otherwise (Gemini names no project in its refusals).

Tests: `KeyGroupsTest` (two Groq keys whose refusals name one organisation share a ledger, two that name different ones don't, the id is stored as a hash, the owner's word and its undoing, rotation skips the same account). The key screen's menu is not covered by a test (no UI test for it exists).

## Step 4: the router

### 4.1 Each call picks the best graded allowance with room
Built. `FreeRouter` (`FreeRouter.kt`, `freellm` module) ranks the catalogue for a role: `rank(role, estimate, needsTools, background, exclude)` returns the candidates best first and, for each model left out, why; `pick` is the first.
- **The hard gates**, in this order: the provider is in the pool; tools when the request has them; a context larger than the estimate; not excluded for this request; the provider's free limit not holding it (Gemini's day pause, OpenRouter's day); the model not resting (`ModelStats.restUntil`, 19/7.4); a key, not resting and not marked "cannot call it" by the key test (5.1); room in every window of the account's allowance for the estimate plus the calls out (3.1, 3.2); and for background work the reserve (4.3).
- **The score:** `base × headroomFactor × reliability`. `base` is the grade first (PASS 3, UNTESTED 2, WEAK 0.5), plus the catalogue tier (Frontier 0.75, Large 0.5, Medium 0.25, Small 0) minus rank/10,000. `headroomFactor` is 1 down to 20% of the worst window left, then falls to a floor of 0.1. `reliability` is 0.5 to 1.0 from the last day's answers against failures, newer counting more (a refused key is not the model's fault).
- **The key** within a model is the one whose account has the most room (keys of one account count once, the key in use wins a tie). The chosen key is made the key in use (`MemorySettings.useKey`) just before the call, because the client reads the key in use; for Gemini that is also the app's own key (the voice's), so with several Gemini keys the voice follows the last text call. With one key per provider nothing changes.
- **Behind the wall** `Memory.poolOrder` is `FreeRouter.rank` (the old fixed `ModelPool.order` is no longer used there), `Memory.fallbackOrder` and `soonBack` call it (`soonBack` waits for a model that is only resting, within `MAX_WAIT_MS`), `poolBlocked` is `whyNot`, and the mind's follow-up (`followTalkNow`) asks without tools. **With the wall off** the ticked lists and `ModelRanker` stay as they were; only the ledger, leases and key choice apply to them.
- **A behaviour change:** without grades the mind's order is by tier, so Groq's qwen3.8-27b (Frontier 39) now comes before gpt-oss-120b (Medium 83) (Gemini's two Flash models stay first). Qwen's 7,000 input tokens a minute keep it out of a large request by the room gate. `ModelPoolTest` was changed for this and for OpenRouter and NVIDIA joining `ModelPool.PROVIDERS`.
- **The size** used when the request is not built yet is `DEFAULT_ESTIMATE` (3,000 tokens); the run checks the real one (`RequestFit`) and moves to the next model when it does not fit.

Tests: `FreeRouterTest` (the tier order, grade beating room until room runs low, a graded model serving the mind, the tools, context, room and rest gates, the key with the most room, the key test's veto, a simulated day).

### 4.2 A run and a talk stay on one allowance
Built. The router remembers what served: `served(model, key)` after an answer, `failed(model, why)` after a refusal.
- **The model:** the model that served a role last is first again for 30 minutes while its headroom is above the demotion line (20%). A failure drops it from the memory, so the next pick moves, once; the attempt loop then excludes the failed model for that request.
- **The key:** within a model, the key that served it last stays for 5 minutes while its account fits the request and has more than 20% left, even if another account has more room (Groq's prompt cache then serves a skill run's second and third rounds almost free of limits). A refusal moves it, and the new key stays.
- **A skill run's rounds** already stay on one model (the run is bound to it); this makes them stay on one key.

Tests: `FreeRouterTest` (a model and a key stay put while they have room and a failure moves them once; a three-round run stays on one key and a refusal in round two moves it once).

### 4.3 The work spread over the free tiers
Built.
- **Spread by room:** the ledger and the leases (3.1, 3.2) send the mind's call and a consult in the same minute to different allowances when one cannot take both: a lease makes the first allowance look fuller, to the gate and to the headroom factor.
- **A reserve for the owner:** background work (`background = true`: wakes and `Source.WAKE`; the LIGHT role) uses an allowance only while more than 30% of its day is left (`FreeRouter.RESERVE`), applied to the request and token windows per day. The owner's own requests may use it to the last request. Gemini's Flash models serve the mind only, so the mind keeps them.
- **A day's spread:** models are demoted from 20% of their room left, so a strong tier gives way before it runs out. Not measured in a test: the simulated day shows the work spreading, not that the strongest tiers last until the evening.

Tests: `FreeRouterTest` (a call out and another go to different allowances; the reserve; a simulated day of 200 mixed calls across the four providers with the provider enforcing the real limits: every call served, one refusal at most (Gemini 3.8 Flash's unlisted limit, learned from it), the lites' background use stops at 14 of 20, the work spread over three providers or more).

### 4.4 When nothing can serve, say why
Built. `Ranking.why()` gives one line per catalogue model of the role that could not serve, in the owner's words: "no Groq key", "every Groq key is resting until 20:14", "resting until 20:14", "Gemini's free limit holds it until …", "minute full until 20:14" (waitable), "day full until 05:30" (not), "too large for its context", "no tools", "failed for this request", "kept for what you ask (28% of the day left; …)", "the key test says this key's account cannot call it (…)". `Memory.poolOrder` writes them to the log (`no mind model can serve: …`) when nothing can serve, then the existing fallback (the Gemini app, 16/6.3) follows; within `Memory.MAX_WAIT_MS` the short wait of 19/7.4 applies first. The chat trace is not changed: the log carries the lines.

Tests: `FreeRouterTest` (the lines for each reason, every model either served or explained).

### 4.5F Exploring untested models
> FUTURE DRAFT

A small share of LIGHT calls (about 5%) tried on an untested model with room, so new free models earn a grade without the owner running the eval by hand (FreeLLMAPI's exploration floor). Not built without the owner's word.

## Step 5: keeping the catalogue current

### 5.1 The key test fills in what a key can really use
Built. The key test (`Memory.testKey`) now checks **every catalogue model of the provider** as well as the ticked ones (`Memory.modelsToTest` adds `FreeTiers.of(provider)`), through `KeyPing.keyTest`, the old loop moved into `KeyPing.kt` so it can be tested with a fake client: for each model the existing ping (a tool call, its result sent back, the answer) on the key under test, a refused key stopping the test.
- **What it records for the account:** `settings.setPingResults(provider, key, results)` (as before). The router reads it as a gate: a model whose last result for this key is a failure of kind `MODEL` (gone, refused, not offered to this account) within 7 days is "cannot call it" for that key (`FreeTierKit.unavailableOn`; the other keys of the provider are still tried). Other failures (a limit, busy) are not read as the account's: the model's rest handles them.
- **A catalogue model the provider no longer lists** (the provider's own model list does not have it, and the ping failed for no reason of its own) is marked `PingKind.MODEL` with "not in this provider's model list", so Settings shows it as gone and the router passes it over. (A test with a fake model list; the real list is read as before, and not at all with a test double.)
- **The limits and organisation a test's refusals named** go to the ledger (`UsageLedger.learn`, tighter only) and the key's group (`noteKeyOrg`): `PingResult.limits` and `.org`.
- **Cost:** a person's test of Gemini now also pings catalogue models that were not ticked, at two requests each (Gemini 3.6 Flash and the Flash-Lites have 20 requests a day). OpenRouter's free models are still capped by `testable` (two requests of the account's 50 a day each).

Tests: `KeyCatalogueTest` (the test covers every catalogue model of every provider; a model the list lacks is gone for the account; a refused key stops the test; the result per model reaches the router's gates, and the refusal's limit and organisation are kept).

### 5.2F A catalogue update without a new release
> FUTURE DRAFT

A catalogue file fetched now and then (from the owner's own repository, or FreeLLMAPI's public monthly snapshot if its terms allow reuse; its data licence is not stated), checked and applied only when newer, never overriding what the owner ticked or what the key test found. Not built without the owner's word.

## Step 6: visible

### 6.1 Each call says where it went and why
Built. `LedgerChat` writes one log line per call, before it goes out (`JarvisLog` tag `Memory`, "call: …"): the allowance (provider, key label and model), its room before the call (the worst window's percent and about how many tokens the request may take now), the score's parts (grade, tier base, room factor, reliability), and "sticky", "moved after <model>: <why>" or "new pick". For a model outside the catalogue it says so and gives the size. The same line is kept beside the call in the call log (`CallRecord.route`, written through `RecordingChat`'s `route`, encoded as `rt`) and the prompt inspector's call page shows it as "Where it went". The line does not carry the key itself, only its label.

Tests: `FreeTierMigrationTest.each call writes one line of where it went and why and the call log keeps it`.

### 6.2 A "Free tiers" screen
Built (Android, `app/FreeTiersScreen.kt`; Settings, Models, "Free tiers"; screen id `free-tiers`). The report is built in shared code (`FreeTierReports.build`, `FreeTierReport.kt`) from the ledger, the settings and the call log, and the screen only lays it out with the UI kit (`Page`, `Group`, `PrefRow`, `Chip`, `Hint`).
- **One row per allowance** (an account and a free model of a provider that has a key): what is left of each known window now (a minute) and today, "resting until …", the grade ("passed the eval", "weak in the eval", "not graded"), the last refusal's words (from the call log, the organisation already removed), and a chip with the room left (red under 10% or resting, amber under 30%). A model whose limits are not known yet says so.
- **Where another key would help:** a model that ran out at least twice in the week (`ModelStats` outcomes of kind quota, of the 40 kept) gets one line saying a key from another account of that provider would add room.
- **Keys that share an allowance:** one line per group of two or more keys.
- **Not shown:** per-key rooms inside a group (a group is one allowance), and a history beyond the 40 outcomes `ModelStats` keeps.

Tests: `FreeTierReportTest` (the rows with their room, day, rest, grade and last refusal; the shared-account line; the help line). The screen itself has no test; it compiles with the app (`:app:compileDebugKotlin`).

## Step 7: move over and check

### 7.1 From the old lists to the framework
Built.
- **What moved:** `ModelPool`'s roles became catalogue roles (`FreeTiers`; a test keeps them equal); `TokenBudget.limit` became the ledger's room behind `Memory.tokenLimit` (`TokenBudget.limit` is the default for a model with no limit known, `estimate` stays); `Memory.poolOrder`, `fallbackOrder` and `soonBack` behind the wall call `FreeRouter`; every call goes through `LedgerChat`; the key chosen per call is the one with the most room (`FreeRouter.chooseKey`, made the key in use with `useKey`). **`ModelCatalog.defaults` was not replaced** (see 2.1).
- **What stays:** `ModelStats` rests are one of the router's gates; `ModelCatalog` and `ModelRanker` order the ticked lists with the wall off; `ModelPool.blocked` and `order` stay (their tests too) but nothing calls them behind the wall; OpenRouter's `freeCap`/`freeUsed` and Gemini's quota pause stay as the provider-level holds the router reads.
- **Changed tests:** `ModelPoolTest` (two assertions): OpenRouter and NVIDIA are in `ModelPool.PROVIDERS` (20/2.2), and behind the wall the mind's order is by tier (qwen before gpt-oss-120b), checked as Gemini's two first and Groq's two after (20/4.1). `EvalSet.promptHash` takes its text from `MindPrompts.text()` and `MindEvalLiveTest` writes `grade` and `grade_hash` (20/2.3). Every other existing test passes unchanged (`MemoryTest`, `RestsTest`, `RequestFitTest`, `ToolResultsTest`, `OffloadTest`, `KeysTest` and the pool tests).
- **The 2026-12-01 19:52 sequence as a test** (`FreeTierMigrationTest`, a fake provider that enforces Groq's real limits on its own count, Gemini busy with 503): the consult (the owner's question, counted as 6,500 tokens like the real 10,657) falls from Gemini to Groq; ten seconds later the mind's call (`followTalkNow`) is not sent to the full allowance: it goes to the other Groq model, and the provider saw no refusal. Two more tests: a per-minute 429 (a limit the app could not foresee) rests that model only as long as Groq named and not the key, and the next Groq model answers, with the refusal's limit learned; a busy Gemini (503 on both mind models) falls to Groq, the busy models resting seconds.
- **What is not covered:** the real providers, the phone (7.2), and Gemini keys of one Google project (the owner's word is needed to group them).

Tests: `FreeTierMigrationTest` (the three sequences, the limits behind `tokenLimit`, the log line).

### 7.2 On the phone
> IN PROGRESS

Planned, with the owner's word and the phone's safety rules (read the log, no taps): a long talk with several memory checks a minute apart while Gemini is busy, then the log read for refusals (expected: none that another allowance could have taken), where each call went, and the room left at the day's end.
