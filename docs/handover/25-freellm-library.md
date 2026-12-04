# 25. One library for every LLM call: `freellm`, a light FreeLLMAPI for Kotlin Multiplatform

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `25/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)). It moves what [19](19-token-budget.md) and [20](20-free-tier-framework.md) built into a module of its own, so that it can be published later. Page 20's Step 5 draft 5.2F (a catalogue update without a release) is built here as 2.1 to 2.3.

## Findings (read 2026-12-02)

**The reference: [FreeLLMAPI](https://github.com/tashfeenahmed/freellmapi)** (a Node server that puts many free tiers behind one OpenAI-compatible endpoint with routing, failover and per-key rate tracking; the idea this module takes in Kotlin, for one app).

**There is no data file in its repository.** Its model facts live in TypeScript: a stack of migration functions (`server/src/db/migrations/20260101_000000_legacy_baseline.ts` holds `seedModels` and `migrateModelsV1` to `V25`, with later migrations on top), each a list of rows that a later function renames, prunes or patches, and the providers' base URLs are in `server/src/providers/*.ts`. Nothing there can be read as data without running the history. What the project publishes as data is its **catalogue feed**: `GET https://api.freellmapi.co/v1/latest`, which every free install of FreeLLMAPI pulls twice a day without a key (`server/src/services/catalog-sync.ts`; the description is FreeLLMAPI's docs/en/architecture/05-catalog-sync.md). Without a licence key it answers the **monthly** tier: public, JSON, signed (header `x-catalog-signature`, Ed25519 over the exact bytes, verified by FreeLLMAPI against the key pinned in its source) and lagging the paid live tier by 30 days. **Free FreeLLMAPI installs therefore get the monthly snapshot of their signed catalogue, which lags the live feed by 30 days; the live, same-day feed is their paid Premium.** The bundled feed (46 platforms, 478 models) is accordingly smaller than the 87 providers and 1,313 endpoints their README advertises: this module is not missing models, it is reading the free tier of the data. This module uses that file, byte for byte, as its catalogue. (The same data also appears as `freellmapi.co/assets/data.js`, a JavaScript wrapper; the feed is the strict-JSON original, so the module reads that.)

**The file** (2026-12-02): version `2026.11.30`, generated 2026-11-30T23:00:46Z, tier `monthly`, 744,713 bytes, 478 chat models of about 56 platforms (Gemini is platform `google`: 21 rows, Groq 7, NVIDIA 20, OpenRouter 6). Per model row: `platform`, `modelId`, `displayName`, `intelligenceRank` (1 is best, within the catalogue), `speedRank`, `sizeLabel` (`Frontier`, `Large`, `Medium`, `Small`; a few rows carry another label such as `Gateway` or `Preview`), `limits` (`rpm`, `rpd`, `tpm`, `tpd`, any null), `monthlyTokenBudget` (a text), `contextWindow` (null on some rows), `enabled`, `supportsVision`, `supportsTools`, `quirks[]` and, for image and audio rows, `modality`. Beside `models[]` it has `platforms[]`, embeddings, transcription, search engines and quirks, which the module ignores. It has **no base URLs**, no account-wide pools, no day boundary and no input-token limit: those the module keeps itself (`Provider`, `ProviderSpecs`, `overrides.json`).

**Licence.** The repository is **MIT**, © 2026 Tashfeen Ahmed (`LICENSE`); the README says "personal experimentation only" and its terms review advises one account per provider (see [20](20-free-tier-framework.md) findings). **The catalogue data is served by api.freellmapi.co and no licence for it is stated**; only the router's code is MIT. So: the module's own code is its own; the bundled catalogue is FreeLLMAPI's data, bundled as the public monthly feed every free install receives, with the MIT notice kept and the project credited (the source record, `freellmapi-source.json`, carries both, and the licence note says what is not stated). **Before this library is published with the file inside, the author should be asked**, or the file fetched at first use instead of bundled (2.4F). Attribution required by MIT: keep the copyright notice and the permission notice with any copy of FreeLLMAPI's code; the feed carries none, but the credit stays beside it. The paid live tier is never fetched (the sync script refuses any tier but `monthly`).

**The commit.** The feed is not a git file, so the version that pins it is the feed's own: `2026.11.30` (header `x-catalog-version`, ETag `monthly-2026.11.30`), with the SHA-256 of the file and its signature. The source record also holds FreeLLMAPI's repository commit **`3871379c4d419ce2b1e02c45c6ee14243e783bcf`** (HEAD of `main` at fetch, 2026-12-02), which is the code the licence and the docs above were read at.

**What the app had before** (pages 19 and 20): the provider client, the errors, the free-tier catalogue (ten hand-kept rows), the usage ledger, the router, the token budget and the model record, all in `shared/` in package `com.kbhatiya999.jarvis.core.memory`, tied to the app's settings, its roles and its log. Page 20 had read FreeLLMAPI's numbers by hand ("a source to check against, not a feed to import").

## Design

- **One module, `freellm/`, package `dev.freellm`.** Kotlin Multiplatform with an Android target and the iOS targets `shared` has (the iOS targets compile). It depends on coroutines, kotlinx-serialization-json and ktor-client-core only: **not on `shared/` or `app/`, no app names** (the one app name is `appTitle`, a parameter), **no secrets** (keys come in through a function), and it brings **no HTTP engine** (the caller passes an `HttpClient`). `shared` depends on it with `api(project(":freellm"))`.
- **FreeLLMAPI's file is the catalogue.** The module bundles it untouched, reads it with `Snapshot.parse` (kotlinx-serialization, unknown keys ignored, needed keys required) and maps its rows onto `TierModel`s. `scripts/freellm-sync.sh` (`mise run freellm:sync`) replaces the file and its source record. A change in their format fails loudly (2.1, 5.1).
- **Overrides on top, never inside.** What the module or an app knows better is an `Overrides` layer applied over the rows: the library's own `overrides.json` (corrections that are true for anyone: a real account's input-token limit for Qwen on Groq, NVIDIA's and OpenRouter's account-wide pools), then the app's (which models it uses, for which duty, with which label).
- **Providers are an enum with data beside it.** `Provider` (Gemini, Groq, OpenRouter, NVIDIA: the four with a tested adapter, all OpenAI-style chat completions) and `ProviderSpecs` (base URL, how limits count, headers, day boundary). The catalogue already knows 50 more platforms; calling them is 3.5F.
- **Duties, not app roles.** The router ranks for a `Duty` (`HEAVY`: needs a strong model; `LIGHT`: small jobs). An app maps its own roles onto duties.
- **What the module does not do:** streaming (the app does not stream), the Gemini Live voice transport (a WebSocket protocol, kept in `shared`'s `LiveSession`), embeddings, images, and any call that is not chat completions (3.6F).

### The public API (what an app uses)

| What | Where |
|---|---|
| `Provider`, `ModelRef`, `ProviderSpecs` | `Provider.kt` |
| `ChatClient`, `OpenAiCompatClient(http, appTitle) { provider -> key }`, `ChatMessage`, `ToolDef`, `ToolCall`, `ChatReply`, `TokenUse` | `Chat.kt`, `OpenAiCompatClient.kt` |
| `LlmException` with `quota`, `modelRejected`, `keyRejected`, `unavailable`, `tooLarge`, `daily`, `retryAfterMs`, `perMinute`, `limits`, `org`, `brief`; `OpenAiCompatClient.failure` / `parseReply` to build the same errors in a fake | `Chat.kt`, `OpenAiCompatClient.kt` |
| `ModelCatalogue.bundled(overrides…, select)`, `Snapshot`, `SnapshotSource`, `Overrides`, `ModelOverride`, `TierModel` | `ModelCatalogue.kt`, `Snapshot.kt` |
| `FreeLlm(catalogue, config, now, store, client, connection, decorate, log, warn)`: **`chat(request)`**, **`run(request) { choice -> }`**, **`walk(request, limit) { choice -> }`**, `plan`, `status`, `noteFailure`/`noteSuccess`, `whyNot`, `heldUntil`, `tokenLimit`, `routeLine`, `clientFor`, `listModels`, `.chatClient`, `.router`, `.ledger`, `.wrap(client)` (6) | `FreeLlm.kt` |
| `LlmRequest`, `Preferences`, `LlmAnswer`, `Choice`, `Plan`, `RunState`, `RunPolicy`, `LlmEvent`, **`LlmExhausted`**, `LlmStatus`, `AllowanceStatus`, `KeyStatus`, `ChoiceRecord` (6) | `Facade.kt` |
| `FitRequest.fit`, `FitStep`, `Fitted` (6.2) | `Fit.kt` |
| `FreeLlmConfig` (what the library asks the app and what it tells back: keys, rests, grades, key test verdicts, `useKey`, `restKey`, `rotateKey`, `holdProvider`, the owner's `allow`/`deny`/`pins`; it was `FreeWorld`), `Connection`, `KeyOption`, `Account` | `FreeRouter.kt`, `UsageLedger.kt` |
| `FreeRouter.rank(duty, estimate, needsTools, background, exclude)` → `Ranking(candidates, excluded)`, `.pick`, `.whyNot`, `.chooseKey`, `.served`, `.failed` | `FreeRouter.kt` |
| `UsageLedger` (`room`, `left`, `usage`, `lease`/`release`, `record`, `headers`, `learn`), `LedgerStore` | `UsageLedger.kt` |
| `ModelStats`, `ModelOutcome`, `PingKind` (rests after failures) | `ModelRecord.kt` |
| `TokenBudget.estimate/limit`, `ToolResults.compact/shorten` | `TokenBudget.kt`, `ToolResults.kt` |

### Using it (the README section a published library would carry)

```kotlin
val catalogue = ModelCatalogue.bundled(myOverrides, select = ModelCatalogue.Select.LISTED)   // FreeLLMAPI's snapshot + yours
val config = FreeLlmConfig(now = ::nowMillis, keys = { p -> myKeys(p) /* List<KeyOption> */ }, activeKey = { p -> inUse(p) }, useKey = { p, id -> use(p, id) },
    restKey = { p, id, until -> rest(p, id, until) }, rotateKey = { p -> next(p) }, holdProvider = { p, until -> hold(p, until) })
val llm = FreeLlm(catalogue, config, ::nowMillis, store = myStore, connection = Connection(httpClient, "MyApp") { provider -> secretFor(provider) })
val a = llm.chat(LlmRequest(listOf(ChatMessage.System("…"), ChatMessage.User("…")), tools, duty = Duty.HEAVY))   // a.text, a.model, a.keyLabel
val r = llm.run(LlmRequest(duty = Duty.LIGHT)) { c -> doTheJobWith(c.model) }                                   // retried on the next model or key when a call in it is refused
```

The caller never names a provider, a model or a key: it states a duty and what it needs (tools, size, a preference). When every option is exhausted it gets one `LlmExhausted` (failures, why the others were not tried, when something may serve again); `llm.status()` says what each allowance has used and left. Inside, a refusal (`LlmException`: `quota`, `retryAfterMs`, `limits`…) is learned from (the limit, the organisation), the key is put aside and the next key or model is tried; the next request skips what is full and says why (`Plan.why()`). Keep the MIT notice of FreeLLMAPI and credit it where the bundled catalogue ships.

## Step 1: handover

### 1.1 Placeholders
Built. This page and its README row, created before any code, with every change below as a heading marked `> IN PROGRESS`.

## Step 2: FreeLLMAPI's data as the source of truth

### 2.1 The snapshot and its parser
Built. The bundled file is `freellm/src/androidMain/resources/dev/freellm/freellmapi-catalog.json`, the feed exactly as fetched (signature and SHA-256 are over those bytes); next to it `freellmapi-source.json` says where it came from: URL, `snapshotVersion`, `generatedAt`, `tier`, `fetchedAt`, `sha256`, `signature`, FreeLLMAPI's repository and commit, the licence and the licence note.
- **`Snapshot.parse(text)`** (`Snapshot.kt`) reads `version`, `generatedAt`, `platforms[]` and `models[]` (a model needs `platform`, `modelId`, `intelligenceRank`, `sizeLabel`, `limits`, `enabled`, `supportsTools`; `contextWindow` and `modality` may be missing). Keys it does not know are ignored; a key it needs that is missing or of another type is a `FormatException` that names the path (`$.models[12].limits`). A catalogue in which fewer than half of the supported providers' rows carry one of the four tier labels is also refused (the vocabulary changed). Rows that are not chat (`modality` image or audio) are skipped; a row with no context gets `Snapshot.UNKNOWN_CONTEXT` (32,768).
- **Loading** goes through one seam, `BundledData.text(name)` (`BundledData.kt`; Android reads a Java resource, iOS a file in the app bundle by name: the iOS app target must add the three bundled files when iOS work resumes, which is not done and not touched here).
- **Size:** 745 KB in the APK (stored compressed); read once, lazily, at the first use of the catalogue.

Tests: `SnapshotTest` (the bundled file reads; the source record matches it and its SHA-256; a renamed key, an empty or HTML answer, a value of the wrong type and a changed tier vocabulary each fail with the place named; new keys are ignored), `SignatureTest` (below).

### 2.2 The sync script and `mise run freellm:sync`
Built. `scripts/freellm-sync.sh`, run as **`mise run freellm:sync`** (a plain mise task, not a Tilt button; `mise run freellm:sync -- --check` only says whether a newer catalogue exists, `-- --no-test` skips the tests).
- **What it does:** fetches `https://api.freellmapi.co/v1/latest` (override with `FREELLM_CATALOG_URL`); refuses a response with no signature, with any tier but `monthly` (never the paid live feed), that is not JSON with `models[]`, or whose header and body versions differ; verifies the Ed25519 signature with `openssl` when this machine's can (pinned key copied from FreeLLMAPI's `catalog-sync.ts`); writes the file as fetched and the source record (SHA-256, signature, version, time, FreeLLMAPI's `HEAD` commit from `git ls-remote`); then runs `:freellm:testDebugUnitTest` against it. **If anything fails the previous files are put back** and the script says what to fix.
- **Pinned or latest:** the feed serves the latest only (it has no version in its URL); the pin is the committed copy and its source record. To go back, `git checkout` the two files.
- **After a sync:** `git diff --stat freellm/`, run `mise run test`, commit. A new model in the catalogue changes nothing in the app until an override lists it (2.3). A model the app lists that FreeLLMAPI dropped fails `ModelCatalogueTest` and `FreeTiersTest` with its name.

Tests: `SignatureTest` (the bundled file verifies against FreeLLMAPI's pinned key on the JVM, so a hand edit or a rotated key fails and says so; an edited copy does not verify).

### 2.3 Local overrides and the catalogue
Built. `ModelCatalogue.build(snapshot, source, layers, select)` (`ModelCatalogue.kt`) maps each enabled chat row of a provider the library can call to a `TierModel` (tier from `sizeLabel`, `rank` from `intelligenceRank`, own `limits` from `rpm/rpd/tpm/tpd`, `tools`, `context`, the day boundary from the provider's `ProviderSpec`, `source` "FreeLLMAPI snapshot <version>") and applies the override layers in order, later over earlier.
- **An override** (`ModelOverride`, or a row of `overrides.json`) names a provider and a model id and may set: `limits` (a number sets a window, an explicit `null` clears it, a window left out stays), `pool` (limits shared by the provider's models on one account), `duties`, `label`, `note`, `source` (appended to the source text), `checked`, `context`, `tools`, `tier`, `rank`, `use` (list it without a duty), `disabled`. An unknown key, provider, window or duty is a `FormatException`; **an override for a model the snapshot does not list is an error naming it and the snapshot's version** (FreeLLMAPI dropped or renamed it), unless it says `disabled`.
- **The library's own `overrides.json`** (`freellm/src/androidMain/resources/dev/freellm/overrides.json`): Qwen 3.8 27B on Groq `tpm` cleared and `itpm` 7,000 (the catalogue says 70K tokens a minute; a real account was refused at 7,000 input tokens, page 19); NVIDIA's two Nemotron models' 40 requests a minute moved from the model to the account (`pool`); OpenRouter's Nemotron Lightning 50 requests a day moved to the account's pool; a note that Gemini 3.8 Flash has no listed limits (learned from refusals, per project and model). These never touch the snapshot file.
- **`Select`:** `ALL` is every row; `LISTED` is the models an override lists (gives a duty or says `use`), in the order the app listed them (the app's order of preference breaks ties between equal scores). `ModelCatalogue.all` always has every row; `.models` is what the router and ledger use.
- **The app's choices** are 4.2.

Tests: `ModelCatalogueTest` (a row as the snapshot has it; the library's overrides applied and what they leave alone; `LISTED` order and size; a dropped model is a clear error; layers and `disabled`; the overrides file format and its typos; small models and the request cap; the bundled source matches).

### 2.4F Refresh at run time
> FUTURE DRAFT

An optional fetch of the feed from `https://api.freellmapi.co/v1/latest` while the app runs, with the bundled file as the fallback: verify the signature (Ed25519 on the JVM, a library on iOS), parse with `Snapshot.parse`, apply only when its version is newer, keep it in the app's storage, and never let it override what the owner ticked or what a key test found. Off by default. Not built: it adds a network call to FreeLLMAPI from the phone and a crypto dependency for iOS, and the data's licence is not stated (see Findings).

## Step 3: the module

### 3.1 The Gradle module and the resource seam
Built. `freellm/build.gradle.kts` (Android library plus `iosArm64` and `iosSimulatorArm64`, static framework `FreeLlm`; dependencies: coroutines, serialization-json, ktor-client-core as `api`; tests: kotlin-test-junit and ktor-client-mock), `settings.gradle.kts` (`include(":freellm")`), `shared/build.gradle.kts` (`api(project(":freellm"))`). Layout:

| Path (under `freellm/src/`) | What |
|---|---|
| `commonMain/kotlin/dev/freellm/` | everything below, in one package |
| `androidMain/kotlin/dev/freellm/`, `iosMain/kotlin/dev/freellm/` | the resource seam: `BundledData.android.kt`, `BundledData.ios.kt` (`expect`/`actual`) |
| `androidMain/resources/dev/freellm/` | `freellmapi-catalog.json`, `freellmapi-source.json`, `overrides.json` |
| `androidUnitTest/kotlin/dev/freellm/` | the module's tests (same layout as `shared`: tests live in `androidUnitTest`; run `mise exec -- ./gradlew :freellm:testDebugUnitTest`) |

The files in `commonMain`: `Provider.kt` (providers, `ModelRef`, `Limits`, `Window`, `DayBoundary`, `TierClass`, `Grade`, `Duty`, `ProviderSpecs`), `Chat.kt`, `OpenAiCompatClient.kt`, `LimitText.kt` (`LearnedLimit`, `RateHeaders`, what a refusal's words say), `Snapshot.kt`, `ModelCatalogue.kt`, `UsageLedger.kt`, `FreeRouter.kt`, `FreeLlm.kt`, `ModelRecord.kt`, `TokenBudget.kt`, `ToolResults.kt`, `Hash.kt`, `BundledData.kt`.

### 3.2 Types, the HTTP client and the errors
Built. Moved out of `shared`'s `LlmProvider.kt` and `LimitText.kt` (page 19/20's code, unchanged in behaviour): `Provider`, `ModelRef`, `ChatMessage`, `ToolDef`, `ToolCall`, `TokenUse`, `ChatReply`, `DailyLimit`, `LlmException` (with `retryAfterMs`, `perMinute`, `limits`, `org`, `rate`), `ChatClient`, `OpenAiCompatClient` (Gemini's thought-signature handling, the `x-ratelimit-*` headers, the named wait, usage and cached tokens), `LearnedLimit`, `RateHeaders`, `LimitText`.
- **Changes in the move:** `X-Title: Jarvis` became `appTitle` (null sends none; `Memory` passes "Jarvis"); `Provider.thirdParty` (a privacy notion of the app) stayed in `shared` as an extension (`LlmProvider.kt`) and `Provider.optional` stayed in the enum as the generic "a spare, not a need"; `Provider` gained `snapshotId`; the helpers the app's fakes and tests use (`failure`, `parseReply`, `buildBody`, `toolJson`, `retryAfterOf`, `tokenLimits`) are public; `LimitText.orgHash` hashes with `Fnv` (`Hash.kt`), the same FNV-1a as before.
- **The only provider HTTP in the repository** is now `OpenAiCompatClient`. `grep -rn "generativelanguage\|api.groq\|openrouter.ai\|integrate.api.nvidia" shared/src app/src` finds, outside tests and comments, only the Gemini Live WebSocket URL in `LiveSession.kt` (3.6F) and the provider links shown in the settings.

Tests: `OpenAiCompatClientTest` (moved: bodies, endpoints and keys, tool calls and ids, Gemini signatures and its stand-in, every error kind, no key, the model list), `LimitTextTest`, `ProviderSpecsTest` (moved from page 20's tests).

### 3.3 Limits, the ledger and the router
Built. `UsageLedger` (usage per allowance per minute and day, leases, learned limits, Groq's headers) and `FreeRouter` with `FreeLlmConfig`, `KeyOption`, `Score`, `PickedModel`, `Excluded`, `Ranking` moved as they were (page 20, Steps 3 and 4), changed only in what they read:
- **`UsageLedger(now, store, catalogue)`:** the catalogue is a parameter (it was the global `FreeTiers`); the store is a `LedgerStore` (`get`/`set`), not the app's `KeyValueStore`.
- **`FreeRouter(world, ledger, catalogue.models)`:** ranks for a `Duty` (`MIND` is `HEAVY`); `FreeLlmConfig.providers` defaults to every provider; `FreeLlmConfig` gained `useKey`, `groupOf` and `noteOrg`, which the chat wrapper needs from the app.
- **Same gates, score and behaviour:** grade, then tier, times room, times reliability; sticky model (30 minutes) and key (5 minutes); background reserve of 30% of the day; one line per model that could not serve.

Tests: `UsageLedgerTest`, `FreeRouterTest` (moved; the models and duties come from `TestCatalogue`, the same ten models and duties the app lists).

### 3.4 The chat wrapper, the token budget and the model record
Built. **`FreeLlm`** (`FreeLlm.kt`) holds the catalogue, the ledger and the router and gives `wrap(client)`: the old `LedgerChat` made generic. Before a call it chooses the key (the account with the most room, staying on the one that served the model lately), makes it the key in use through `world.useKey`, takes a lease of the request's estimate and logs one line saying where the call goes and why; after it, it counts the usage, reads Groq's headers, and on a refusal learns the limit and the organisation (`world.noteOrg`), tells the router it failed, and always gives the lease back. `tokenLimit(model)` and `routeLine(model)` moved with it.
- **`TokenBudget`** (`TokenBudget.kt`: the size estimate and the default budget per provider), **`ToolResults`** (`compact` and `shorten`) and **`ModelStats`, `ModelOutcome`, `PingKind`** (`ModelRecord.kt`: rests after failures, `PingKind.of(exception)`) moved as they were. `FreeRouter.reliability` came with the router.
- **Stayed in `shared`** because they are about Jarvis: `RequestFit` (its steps know the talk history, the whisper and the working set), `ToolResults.small`/`resultCap` (now `FreeTiers.small`/`FreeTiers.resultCap`, since they read the app's catalogue), `RecordingChat` (writes the call log and the settings' outcomes), `CallLog`, `KeyPing` (the key test with the app's tool-calling ping; `KeyPing.kindOf` is `PingKind.of`), `MemorySettings` (keys, rests, grades, the key test's verdicts), `ModelCatalog`/`ModelRanker` (the owner's ticked lists with the wall off), `ModelPool`, and the skill lanes, prompts, Memory and Whisper.

Tests: `FreeLlmTest` (a call holds its room while out and is counted when it returns, the lease is given back, the line is kept; the account with room is chosen and made the key in use; a refusal teaches the limit and the organisation and the failed model does not stay; the token limit), `ModelStatsTest` (every rest, too large, encode and decode, kinds, reliability), `TokenBudgetTest`, `ToolResultsTest` (moved).

### 3.5F More providers
> FUTURE DRAFT

The catalogue lists 50 more platforms. Any of them that speaks OpenAI-style chat completions needs a `Provider` entry (base URL, `snapshotId`) and a `ProviderSpec`; FreeLLMAPI's `server/src/providers/*.ts` has their base URLs and quirks (browser-style User-Agent for some, `account_id:token` keys for Cloudflare, console autodetect for Zhipu), which would be read by hand, since they are code. Making `Provider` an open type instead of an enum is the larger design step this needs. Not built without the owner's word.

### 3.6F Streaming and the voice transport
> FUTURE DRAFT

Streaming replies (the app does not use them) and the Gemini Live WebSocket (`LiveSession`: audio in and out, tool calls over a socket) are LLM traffic that does not go through `OpenAiCompatClient`. The Live session is a different protocol with its own key use and limits; moving it behind the library means a second client type and the voice's limits in the ledger. Not built.

## Step 4: the app behind the library

### 4.1 Every call goes through it
Built. `shared` builds its one chat stack from the library: `Memory` makes `OpenAiCompatClient(http, appTitle = "Jarvis") { settings.key(it) }`, wraps it in `RecordingChat` (call log and the model record) and `FreeTierKit.wrap` (`FreeLlm.wrap`), and everything that talks to a model (the skill runs, the mind, the edit lane, the key test, briefs) uses that `ChatClient`; the key test and "list models" build their own `OpenAiCompatClient` for the key under test. `FreeTierKit` builds the `FreeLlmConfig` from `MemorySettings` and delegates to `FreeLlm`; the Memory calls `router.rank(role.duty(), …)`.
- **Imports:** every file of `shared` that used the moved names imports them from `dev.freellm`. Four aliases stayed in `LlmProvider.kt` (`Provider`, `ModelRef`, `Grade` and `PingKind`) so that the app's screens compiled unchanged; **6.8 removed them** and the screens import `dev.freellm`.
- **Behaviour is the same:** the same models, order, rests, token budget and wall behaviour; the existing tests of `Memory`, the rests, the request fit, the key groups, the key test and the three migration sequences pass unchanged (`FreeTierMigrationTest` and `KeyGroupsTest` changed only where they built the old `LedgerChat` or a ledger without a catalogue).

### 4.2 The app's own catalogue choices
Built. `JarvisCatalogue` (`FreeTiers.kt`) is the app's override layer over the library's catalogue: the ten models Jarvis uses, in its order of preference, with the duty each is trusted with before any grade and the label it shows (Gemini 3.8 Flash and 3.6 Flash, Groq gpt-oss-120b and Qwen 3.8 27B are `HEAVY`; the two Gemini Flash-Lites and Groq gpt-oss-20b, and the NVIDIA and OpenRouter rows, are `LIGHT`). `ModelCatalogue.bundled(JarvisCatalogue.overrides, select = LISTED)` is `JarvisCatalogue.catalogue`; `FreeTiers` (same file) keeps its old functions (`models`, `of`, `forRole`, `requestCap`, `small`, `resultCap`) over it, so callers did not change. `GradeRecord`, `Grades` and `MindPrompts` (the eval's grades and the hash of the prompts they were earned under) stay in `FreeTiers.kt`: they are the app's.
- **What changed in the numbers:** the limits, tiers and ranks of the ten rows now come from the 2026.11.30 snapshot and the library's overrides, and are equal to the hand-kept rows (Qwen's 7,000 input tokens, NVIDIA's and OpenRouter's pools, Gemini's day at midnight Pacific). The contexts are the catalogue's exact figures (1,048,576, 262,144, 131,072) in place of the rounded ones. The `checked` date of a row is the snapshot's (2026-11-30) unless an override says another; the source text starts "FreeLLMAPI snapshot 2026.11.30".
- **More models later** are one `ModelOverride` away; a new FreeLLMAPI model changes nothing until then.

Tests: `FreeTiersTest` (every listed model has tools, a source and a checked date; the limits, pools and day boundaries as before; small models; grades), `FreeTierMigrationTest`, `KeyGroupsTest`, `KeyCatalogueTest`, `ModelPoolTest` unchanged in what they assert.

## Step 5: tests and handover

### 5.1 Tests
Built. In `freellm/src/androidUnitTest/kotlin/dev/freellm/`: `SnapshotTest`, `SignatureTest`, `ModelCatalogueTest`, `FreeLlmTest`, `ModelStatsTest`, `TokenBudgetTest`, `OpenAiCompatClientTest`, `LimitTextTest`, `ProviderSpecsTest`, `ToolResultsTest`, `UsageLedgerTest`, `FreeRouterTest`, with `TestCatalogue` as the fixture. Run: `mise run test` (both modules) or `mise exec -- ./gradlew :freellm:testDebugUnitTest`. The full check of this plan: `mise exec -- ./gradlew -q :shared:testDebugUnitTest :freellm:testDebugUnitTest :shared:compileKotlinIosSimulatorArm64 :freellm:compileKotlinIosSimulatorArm64 :app:compileDebugKotlin --continue` (the kotlin-test suites of a KMP module with an Android target run as `testDebugUnitTest`; `:freellm:allTests` runs the same through the iOS simulator test task, which has no sources here).
- **Moved from `shared`:** the ledger, router, client, limit text, provider spec, tool results, token budget and model-record tests. **Stayed in `shared`** (they need `Memory` or `MemorySettings`): `RestsTest`, `RequestFitTest`, `ToolResultsTest` (the skill run on Groq against Gemini), `FreeTierMigrationTest`, `KeyGroupsTest`, `KeyCatalogueTest`, `ModelPoolTest`, `FreeTiersTest`, `MemoryTest` and the rest.
- **Not covered:** a real provider (no live call was made), the iOS bundle (`BundledData.ios.kt` compiles; the app target does not bundle the files yet), and the sync script against a changed feed beyond what the parser tests simulate.

### 5.2 The other handover pages
Built. [01](01-architecture.md) (the `freellm` module), [02](02-memory-and-routing.md) (where the models, providers and the free-tier code live now), [19](19-token-budget.md) and [20](20-free-tier-framework.md) (a "where the code lives now" note at the top, and the paths fixed), [07](07-build-test-release.md) (the `freellm:sync` task, the test command, the test locations), [08](08-decisions-gaps-gotchas.md) (the aliases, the snapshot's licence, the Live voice outside the library) and the README (this page's row, the quick start and a "where do I look" row).

## Step 6: one interface over every model (the facade)

Page 25's Steps 1 to 5 moved the parts into a module; the app still chose models, keys and rests itself. This step makes `freellm` hide them, the way [FreeLLMAPI](https://github.com/tashfeenahmed/freellmapi) hides its providers behind one `/v1` endpoint: a request says what it needs, a router picks the model and key, a fallback loop moves on when one is refused, usage is tracked so the caller stays under every cap. The ideas are read from its `server/src/services/router.ts` (`routeRequest(estimatedTokens, skipKeys, preferred, requireTools, skipModels)`, `routePinnedModel`, cooldowns and penalties, `summarizeExhaustion`) and `routes/proxy.ts` (the retry loop with `skipKeys`/`skipModels` and an attempt log); it is a library API here, not a server.

### 6.1 The request and the answer
Built. `Facade.kt` and `FreeLlm.kt` (all in `dev.freellm`). **One entry point:** `FreeLlm.chat(request)` for one call, `FreeLlm.run(request) { choice -> … }` for a whole job at one model (a skill run of several rounds) and `FreeLlm.walk(request, limit) { choice -> … }` for "this model, else the next".
- **`LlmRequest`** states what the caller *needs*, never which model: `duty` (`HEAVY` a strong model, `LIGHT` a small job), `needsTools` (default: the request offers `tools`), `estimate` (tokens; default counted from `messages` and `tools`, or the router's 3,000 for a request not built yet: a model whose context or room is smaller is not picked), `background` (leaves the day's reserve for what the person asks), `messages`, `tools`, `timeoutMs`.
- **`Preferences`** (`LlmRequest.prefer`) are preferences, not commands: `first` (models to try before the ranking, when they can serve), `providerFirst` ("Gemini first": that provider's models to the front, stable), `avoid`. **`LlmRequest.order`** is the owner's own list: exactly these models in this order, not ranked, read again after every failure (the app's ticked models without the wall); `providers` narrows a request to some providers; `start` is the model to try first when the caller already picked one.
- **`LlmAnswer`** is the reply plus **which model answered** (`model`) and on which key (`keyLabel`). `chat` also makes the request fit its model (`FitRequest`, 6.2).
- **`FreeLlm.plan(request)`** says which models could serve now, best first, and why the others cannot (`Plan.why()`), without calling anyone: the app's `poolOrder` and `poolBlocked` read it.
- **Picking** is the router of Step 3 (grade, then tier, times room, times reliability; sticky model and key; the background reserve), then `Preferences`, the owner's pins (`FreeLlmConfig.pins`), `allow` and `deny` lists and the request's providers. This is FreeLLMAPI's `routeRequest(estimatedTokens, skipKeys, preferred, requireTools, skipModels)` and `routePinnedModel`; its fusion, vision and response-format filters are 6.10F.

**One call site, before and after** (the mind's notes on a talk, `Memory.followTalkNow`): before, it asked `poolOrder(MIND)` for models, looped over them, called `chat.chat(model, …)`, and in its `catch` told the settings which key to rest (`noteKeyFailed`) and logged; after, it states the need and gets the first model that answers:
```kotlin
val noted = tryEach(LlmRequest(duty = Duty.HEAVY, needsTools = false), noteWorked = false, onFailed = { log(it) }) { model ->
    asRefusal { chat.chat(model, messages, emptyList(), Mind.TIMEOUT_MS) … Proposals.read(reply, talk) ?: throw … }
}
```
(`tryEach` is `Memory`'s small wrapper over `FreeLlm.walk`.) A caller with one plain call writes `val a = llm.chat(LlmRequest(messages, tools, duty = Duty.LIGHT)); a.text; a.model`.

### 6.2 `run` and `chat`: failover, key rotation, rests and the one wait
Built. **`FreeLlm.run`** is `Memory.attempt`'s failure ladder (page 19/7.4 and 20), moved into the library and made generic; **`FreeLlm.walk`** is its plain form; **`chat`** is `run` around one client call. Behaviour is the same as the app had:
- **A refused key or a used-up quota** puts the key aside (until the day's reset the provider named, a minute for a rate limit, a day for a refused key; every key of the same account for a used-up quota), makes the provider's next key of another account the key in use (`FreeLlmConfig.rotateKey`; the app also lifts what was held against the old key) and tries **the same model at once**. A limit per minute on a provider whose limits are per model (`Provider.perModelLimit`) is that model's: the key is not put aside, another account's key is tried if there is one. Switches are bounded (`MAX_KEY_SWITCHES` 10), because two accounts that both refuse a per-minute limit would otherwise hand the model back and forth for ever (the app's old loop had no bound).
- **Then, up to `MAX_TRIES` (8) failures**, each moves to the next model of the plan. A refused key, a request too big for the plan or a used-up daily limit **condemns the provider** for the rest of the request (`RunState.rejectedProviders`); a per-minute limit on a per-model provider does not.
- **A day's limit holds the provider** when `Provider.holdsOnDailyQuota` (Gemini's free tier): `FreeLlmConfig.holdProvider` keeps it for the wait the refusal named, else `QUOTA_PAUSE_MS` (30 minutes). `RunPolicy.reroute` makes the run stop instead, throwing `LlmExhausted` with `held` set, so that a caller whose router may hand the work elsewhere (`Memory.attempt` and the Gemini app) decides again; the default is that the library plans the next model without the held provider.
- **The one wait:** when nothing is free but a model is back within `MAX_WAIT_MS` (10 s) and nothing else holds it back, the run sleeps once (`FreeLlmConfig.sleep`, which tests move) and tries it again. In ranked mode the router's `waitable` exclusions say which; in a list the models' own rests do.
- **`RunState`** carries what a run has seen (tries, the models and providers set aside, the failures, whether it waited, the shortest wait named) across a caller's own decisions, like FreeLLMAPI's `newFallbackState` and `skipKeys`/`skipModels`. **`LlmEvent`** (`Failed`, `KeySwitched`, `ProviderHeld`, `Waiting`, `Trying`) tells the caller as it goes, so the app words them (a trace line, a note in the chat, a log line).
- **`RunPolicy.walk(limit)`** (the edit lane, the briefs, the wake, the mind's notes and sweep): the plan's models in order, a refused key put aside, no second try, no wait; `holdProvider` only for the wake (it always did); `noteWorked` (the key's health "answered a request") for all but the notes and the sweep (they never did). `FreeLlm.noteFailure` and `noteSuccess` are the same two steps for a caller that makes its own calls (the digest).
- **The fit** (`Fit.kt`, `FitRequest.fit`): the generic steps of the old `RequestFit` (19/5.5): the history oldest first, every earlier round's tool results, the caller's own `FitStep`s, the newest results. The app's `RequestFit` keeps the two steps that know Jarvis (the talk's whisper and the planned window) and passes them in; `chat` runs the generic steps for the model it picked, using `FreeLlm.tokenLimit`.

### 6.3 Configuration in one place
Built. **`FreeLlmConfig`** (it was `FreeWorld`; the rename is the only change to the old fields) holds everything the library asks the app and the few things the app tells it, and `Connection` how to reach the providers:
- **Reads:** `keys(provider)` (the accounts: each `KeyOption` has its `group`, so keys of one account count once) and `activeKey`; `modelRestUntil`, `providerHeldUntil`, `grade`, `reliability`, `unavailable` (what the key test found), `providers`, `describe`.
- **Writes back what the library decides:** `useKey`, `restKey`, `rotateKey`, `keyHealth`, `holdProvider`, `noteOrg`. The settings keep the state (`MemorySettings`: `keyRestUntil`, `rotateKey`, and the new generic `heldUntil` / `holdProvider`, in which Gemini's pause stays under its old key `gemini_quota_until`); the decisions are the library's.
- **The owner's lists:** `allow` (when not null only these), `deny`, `pins` (first, in order), as functions so they are read when a request is made. The app's ticked models without the wall reach the library as `LlmRequest.order`; behind the wall the owner's lists are not used (16/4.1), so the app passes none.
- **`Connection(http, appTitle) { provider -> key }`:** the library builds its own `OpenAiCompatClient` from the app's `HttpClient` (it brings no engine) and the key function: **it holds no secret**. `FreeLlm(…, decorate = { inner -> … })` lets the app put its own layer (the call log, the outcomes the settings keep) between the client and the ledger; `client` stands in for the connection in tests; `clientFor(provider, secret)` and `listModels(provider, secret)` give the key test a client for the key under test.
- **Overrides** stay what 2.3 says (the library's `overrides.json` under the app's `ModelOverride`s); overrides of the same model are applied later over earlier.

### 6.4 One error, only when every option is exhausted
Built. **`LlmExhausted`** is the one error `run`, `walk` and `chat` throw, and only when nothing is left: `failures` (one line per attempt, `Groq key "A" · model: why`), `why` (one line per model that could not even be tried: "no Groq key", "resting until 20:14", "denied by the owner"), `retryAfterMs` (the shortest wait: a rest or a refusal's named wait; null when no telling) and `held` (see 6.2). Its message is FreeLLMAPI's `summarizeExhaustion` in a line (how many were tried, why the others were not, when something may serve again) and carries no secret or organisation id. Anything that is not a refusal (`LlmException`) passes through unchanged: a graph error in a skill run is the caller's. The app words it for the person (`Memory.giveUp`, from `RunState.failures`).

### 6.5 Observability: usage, limits, rests and recent choices
Built. **`FreeLlm.status()`** returns an `LlmStatus`: `allowances` (per account and catalogue model: room in percent, what is left of each window and when it lifts, the model's rest, its grade, the last refusal's words this process saw), `keys` (per key: label, account, rest, whether it is in use), `held` (the providers held for the day and until when), `sharedAccounts` (a line for keys that are one account) and `recent` (the last 50 calls: when, which model on which key, whether it answered, and the router's line or the refusal). `FreeLlm.plan`, `whyNot`, `heldUntil`, `tokenLimit`, `routeLine` and `ledger.usage` are the finer reads. Nothing is called.
- **Read through it today:** the Free tiers screen (`FreeTierReports.build` builds its rows from `status()`, keeping the call log for the last refusal's words, which survive a restart) and the models a request could use (`poolOrder`, `poolBlocked`).
- **Not moved:** the Models screen still reads the per-model outcome record (`MemorySettings.modelStats`, the ranking's `ranked`) and the key cards read the key settings; both are the app's state, which the library reads through `FreeLlmConfig`. Moving the outcome record into the library is 6.10F. The Self-check screen does not read model state.

### 6.6 A new provider is a data entry
Built. `Provider` (`Provider.kt`) carries what the library needs to call and count for a provider: `label`, `baseUrl`, `snapshotId` (its id in FreeLLMAPI's catalogue), `authHeader`, how it counts its free limits (`perModelLimit`), whether its answers carry rate headers (`rateHeaders`), its refusals name the limit (`bodyNamesLimit`) or the organisation (`orgInErrors`), its cache is free of the token limits (`cachedFree`), where its day starts (`day`), the request budget until the ledger learns better (`requestBudget`), whether a day's refusal holds the whole provider (`holdsOnDailyQuota`) and which of its model ids share one account allowance (`sharedFreeAllowance`). `ProviderSpecs.all` and `TokenBudget.limit` are read from these entries; nothing else in the library or in an app names a provider (`ModelRef.isFreeLimited` replaced the app's OpenRouter-specific `ModelCatalog.isFreeLimited`).
- **To add an OpenAI-compatible provider** (do not do it without the owner's word: the task of this plan was to add none): add one `Provider` entry (base URL, `snapshotId`, how it counts), add its models as `ModelOverride`s in the app's catalogue (the snapshot already lists 50 more platforms, 3.5F) and give the app a key for it in `FreeLlmConfig.keys`. No client, no router and no retry code changes. What a provider needs beyond OpenAI-style chat completions (a browser User-Agent, `account:token` keys) is still 3.5F.
- Only Gemini, Groq, OpenRouter and NVIDIA are callable; none was added.

### 6.7 Jarvis behind the facade
Built. **Audit first** (what dealt with providers and models directly, and where it is now):
| Was | Now |
|---|---|
| `Memory.openAi` (an `OpenAiCompatClient`), `FreeTierKit.wrap`, the three `OpenAiCompatClient(…)` of the key test | `FreeTierKit` builds `FreeLlm` with a `Connection`; `Memory.chat` is `freeTiers.chat`; the key test uses `llm.clientFor` and `llm.listModels` |
| `Memory.attempt`'s ladder, `noteKeyFailed`, `noteKeyWorked`, `markGeminiQuota`, `soonBack`, `keyName`, `QUOTA_PAUSE_MS`, `KEY_LIMIT_REST_MS`, `KEY_REFUSED_REST_MS`, `MAX_TRIES` | `FreeLlm.run` with `RunPolicy(reroute = true)` and `runEvent` (the app's words); `Memory.MAX_WAIT_MS` is `FreeLlm.MAX_WAIT_MS` |
| the edit lane, the briefs, the wake: loops over models with `LlmException` handling | `tryEach` (`FreeLlm.walk`) |
| the mind's notes and the sweep: `poolOrder` loops | `tryEach` over `LlmRequest(duty = HEAVY)`; a model that fails in any way or answers nothing usable counts as refused (`asRefusal`), as before |
| the digest: one model, `noteKeyFailed` | `FreeLlm.noteFailure` |
| `Memory.poolOrder`, `poolBlocked` | `FreeLlm.plan`, `FreeLlm.whyNot` |
| `FreeTierKit` (world, ledger, router, wrap) | `FreeTierKit` builds the `FreeLlmConfig` from the settings and exposes `llm`, `chat`, `sleep`; `ledger`, `router`, `wrap`, `routeLine`, `tokenLimit` stay for the tests and the screens |
| `FreeTierReports.build` (ledger and settings per allowance) | reads `FreeLlm.status()` |
| `RequestFit` (all steps) | the generic steps are `FitRequest`; `RequestFit` keeps the whisper and the planned window |
| `ModelCatalog.isFreeLimited` (OpenRouter) | `ModelRef.isFreeLimited`, from `Provider.sharedFreeAllowance` |
| `MemorySettings.geminiQuotaUntil` read by the kit | `MemorySettings.heldUntil(provider)` / `holdProvider`; `geminiQuotaUntil` stays as the settings' own property (the router's input and the tests) |
- **What still names a provider, and why:** the key and account settings and the legacy-key migration (`MemorySettings`), the provider links and key-format hints (`ProviderLinks`, the key UI), `JarvisCatalogue` (which models Jarvis uses for which duty: data), `ModelCatalog` (the owner's ticked lists with paid and custom models, wall off) and `Router` plus `Memory.usableProviders` (Jarvis policy: with "Run everything on this phone" off, only Gemini). None builds a URL or a client or decides a retry or a rest; `FreeLlmGuardTest` fails if one does.
- **Behaviour is the same:** the same models, order, rests, token budget and wall behaviour; every existing test passes unchanged except where it built `FreeWorld` (renamed). Small differences, all in a path no test reaches: a model that fails the mind's notes in a way that is not a refusal logs "failed (…)" with the reason in place of "gave no JSON"; the Free tiers screen also lists a legacy single key with no entry; and key switching is bounded.
- **Gemini Live** (`LiveSession`'s WebSocket) stays outside the library (3.6F).

### 6.8 The four aliases are gone
Built. `LlmProvider.kt` no longer has `typealias Provider`, `ModelRef`, `Grade` and `PingKind`. The app's screens that used them (`ModelsScreen`, `SettingsScreen`, `FreeTiersScreen`, `CallsScreen`, `ChatScreen`, `KeyUi`, `MainActivity`, `MemoryScreen`, `SetupScreen`, `UiKit`, `JarvisViewModel`) now import `dev.freellm.Provider`, `ModelRef`, `Grade` and `PingKind`: **only imports changed in them, no layout** (the Settings redesign, [24](24-settings-redesign.md), is as it was left). `FreeLlmGuardTest.theFourAliasesAreGone` keeps them gone.

### 6.9 Tests and the other pages
Built. **Tests** (`freellm/src/androidUnitTest/kotlin/dev/freellm/`, fakes only, no live call): `FacadeTest` (25/6.1 picking by duty, keys, providers, preferences, pins, allow and deny, the owner's own list and a request too big for a model's room; 25/6.2 usage recorded, a failed model handing over, a limit on one key rotating to the next at once, a day's limit holding a provider and the next answering, `reroute`, a refused key condemning its provider, the one wait, the plain walk, the fit; 25/6.4 the one error with failures and wait, with no key at all and passing a non-refusal through; 25/6.5 `status()`; 25/6.6 the specs read from the entries) and `FitRequestTest` (the generic fit steps in their order). In `shared`: `FreeLlmGuardTest` (no provider URL or client outside the library, no aliases, no retry or rest policy in the app). **Where the old tests live:** `RestsTest`, `RequestFitTest`, `ToolResultsTest` (the skill run on Groq against Gemini), `ModelPoolTest`, `FreeTiersTest`, `FreeTierMigrationTest`, `KeyGroupsTest`, `KeyCatalogueTest`, `FreeTierReportTest` and `MemoryTest` need `Memory` or the settings and stay in `shared`, passing unchanged (they now exercise the library's failover through `Memory`); the moved ones are in `freellm` (5.1) with the facade's.
**Other pages:** [01](01-architecture.md), [02](02-memory-and-routing.md), [19](19-token-budget.md), [20](20-free-tier-framework.md), [04](04-android-app.md) (the Free tiers screen's data source), [07](07-build-test-release.md), [08](08-decisions-gaps-gotchas.md) and the README say where the failover, the fit and the status live now. Run: `mise exec -- ./gradlew -q :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest :freellm:allTests :shared:compileKotlinIosSimulatorArm64 :freellm:compileKotlinIosSimulatorArm64 :app:compileDebugKotlin --continue`; the four known failures (`CaptureFilingTest`, `GeminiSkillTest`, `PromptGoldenTest`, `HandoverGuardTest`'s link to the plan-17 Gemini skill setup page, which is not in the folder) are unrelated to this plan.

### 6.10F Ideas not built
> FUTURE DRAFT

Not built, for the owner's word: moving the per-model outcome record (`MemorySettings.modelStats`) and the key rests' storage into the library so that the Models and key screens read only `status()`; a JSON-mode need (the catalogue has no `response_format` fact; FreeLLMAPI keeps one per platform), FreeLLMAPI's bandit strategies (speed, reliability and intelligence weights with Thompson sampling) in place of this router's fixed grade-then-tier score, a round-robin or least-remaining key strategy, a vision need (the snapshot has `supportsVision`, nothing in Jarvis sends images), and streaming (3.6F).
