# LLM routing, cascades and multi-account free-tier policy (for a personal voice companion)

Research date: 2026-11-30. Prices, limits and terms change often; every price and limit below is flagged with the date it was read. Several Google pages were read through a summarising fetch tool, so recheck the exact figures on the live page before you build on them.

## 1. Routers and cascades (2023–2026): methods, measured trade-offs, failure modes

### Takeaway
Classic routers (FrugalGPT, Hybrid LLM, AutoMix, RouteLLM) report large savings in their own papers, roughly 2x to "up to 98%" cheaper at near-equal quality. Those results come from single-turn benchmarks. Independent 2026 benchmarks shrink the savings and find that several routers, binary ones especially, fail to beat simply using the best single model. Commercial auto-routers (OpenRouter Auto, which is or was powered by Not Diamond) optimise for general traffic, not for one person's long conversation.

### Cited Findings
- **RouteLLM** (Ong et al., LMSYS; arXiv June 2024, revised Feb 2025): routers trained on human preference data, plus data augmentation, choose between a strong and a weak model. They cut cost "by over 2 times in certain cases" without hurting quality, and they kept working when the strong/weak model pair was swapped at test time. It is an arXiv preprint with no listed peer-reviewed venue. — [arXiv 2406.18665 (2024)](https://arxiv.org/abs/2406.18665)
- **FrugalGPT** (2023) is a cascade: it calls cheap models first, a scorer decides whether to stop, and otherwise it escalates. Its reported headline is matching the flagship model at "up to 98%" lower cost (secondary summary; I did not recheck the primary paper). — [IntuitionLabs guide (2025/26)](https://intuitionlabs.ai/articles/ai-model-routing-cost-quality); original: [arXiv 2305.05176 (2023)](https://arxiv.org/abs/2305.05176)
- **Hybrid LLM** (2024): a difficulty-aware router that reports 40% fewer large-model calls at comparable quality (secondary summary). — [IntuitionLabs](https://intuitionlabs.ai/articles/ai-model-routing-cost-quality); original: [arXiv 2404.14618 (2024)](https://arxiv.org/abs/2404.14618)
- **AutoMix** (2023/24): the small model answers, then checks its own answer (few-shot self-verification). A POMDP meta-verifier decides whether to escalate. The authors report more than 50% cost reduction and claim it beats FrugalGPT and HybridLLM; that comparison is their own. — [arXiv 2310.12963 (2023)](https://arxiv.org/pdf/2310.12963)
- **RouterBench** (2024): a dataset of about 405k inference outcomes for evaluating routers (figure from a secondary source; I did not fetch the results). — [IntuitionLabs](https://intuitionlabs.ai/articles/ai-model-routing-cost-quality); original: [arXiv 2403.12031 (2024)](https://arxiv.org/abs/2403.12031)
- **Independent re-measurement** (RouteNLP preprint, 2026): FrugalGPT, Hybrid LLM and AutoMix reach quality ratios of about 0.967 / 0.972 / 0.958 at cost ratios of about 0.284 / 0.312 / 0.231. Each gives up about 3–4% of quality for roughly 70–77% savings. Not peer-reviewed. — [arXiv 2604.23577 (2026)](https://arxiv.org/html/2604.23577)
- **LLMRouterBench** (2026): the best routers gain at most about 4% average accuracy over the best single model, and cut cost by at most 31.7% while matching it. Several routers fail to beat the best single model, and binary routers "such as HybridLLM and FrugalGPT" struggle to trade cost for savings. — [arXiv 2601.07206 (2026)](https://arxiv.org/pdf/2601.07206)
- **OpenRouter Auto**: the original `openrouter/auto` is powered by Not Diamond's meta-model. A newer `openrouter/auto-beta` routes by which models the OpenRouter community spent on for each task type over the past 7 days. The docs disagree on whether the Not Diamond version is deprecated. — [OpenRouter auto-router docs (2026)](https://openrouter.ai/docs/guides/routing/routers/auto-router); [OpenRouter announcement (2025)](https://openrouter.ai/blog/happy-new-year-introducing-a-new-auto-router)
- **Cascade quality checks are shallow in practice**: one open-source cascade implementation says its heuristic mode detects "degenerate outputs, NOT semantic quality". Its LLM-judge mode is more accurate but adds latency and cost. — [zeph-llm cascade.rs (2026)](https://docs.rs/crate/zeph-llm/0.20.1/source/src/router/cascade.rs)

### Inferences
- The published savings are largest when a big share of traffic is easy and stateless: FAQ-style or single-turn benchmark queries. A companion's traffic is mostly stateful follow-ups that depend on memory, which is the regime these papers do not measure.
- For one user, the money a router saves is small in absolute terms (see section 4). The 3–4% quality loss, and the occasional large miss, cost more than they save.

### Gaps
- I found nothing on how Martian's router works or how well it does.
- I did not verify the FrugalGPT, Hybrid LLM or RouterBench numbers against the primary papers; they come from a secondary guide.

## 2. When routing hurts quality (multi-turn, long context, tools, detail recall); confidence escalation vs fixed roles

### Takeaway
There is direct 2025–2026 evidence that changing models in the middle of a conversation shifts quality by itself (by about −8 to +13 points on instruction following). Multi-turn use already degrades every model, and routers that ignore history misroute short follow-ups such as "yes, go ahead". This matches the old design's "careless, missed details" symptom. Giving each model a fixed role, so the same model owns the conversation, avoids handoff drift.

### Cited Findings
- **Model-switch drift** (Khraishi et al., NatWest; ICLR 2026 workshop poster): one model handles the early turns and another writes the last turn. Even a single handoff gives statistically significant effects: Multi-IF strict success changes by about −8 to +13 percentage points, and CoQA F1 by about ±4. These swings are as large as the gap between model tiers (GPT-5-nano vs GPT-5-mini). Some models degrade under almost any history they did not write; others improve. — [ICLR 2026 workshop](https://www.iclr.cc/virtual/2026/10016951)
- **Multi-turn degradation in general**: every top open and closed model tested scored lower in multi-turn than in single-turn conversation, with an average drop of 39% across six generation tasks. The authors attribute most of it to unreliability rather than lost ability. — [Laban et al., "LLMs Get Lost in Multi-Turn Conversation", arXiv 2505.06120 (2025)](https://arxiv.org/pdf/2505.06120)
- **Self-conditioning**: models over-condition on their own earlier responses, so errors and hallucinations cascade across turns. — [arXiv 2602.24287 (2026)](https://arxiv.org/pdf/2602.24287)
- **History-blind routers misroute follow-ups**: LiteLLM changed its auto-router so the classifier reads prior turns. Without them, "yes, go ahead" can go to a cheap model even when it authorises substantial work. On short follow-ups, agreement with the reference tier rose from about 50% to 85% when the window grew from 0 to 3 turns. — [LiteLLM blog (2026)](https://docs.litellm.ai/blog/auto-router-context-and-benchmarks)
- **Switching breaks prompt caching**: a different model has to reprocess the whole history at full price, which can wipe out the savings. — [Towards Data Science (2026)](https://towardsdatascience.com/the-hidden-cost-of-llm-routing-why-switching-models-costs-more/)
- **Router quality is entangled with context building**: final quality depends both on how the context is assembled and on which model is chosen. — [SWRouter (2026)](https://www.alphaxiv.org/abs/2609.11414.md)
- Multi-turn routing is now its own research area (the MultiTurnRoute platform, Nov 2026), which implies single-turn routers do not carry over. I could not read the PDF body. — [arXiv 2611.10848 (2026)](https://arxiv.org/abs/2611.10848v1)

### Inferences
- The old light/heavy design hit three of these failure modes together: a history-blind per-request decision, a handoff between models with different context handling, and weak free models on stateful turns. "Missed details" is what the literature predicts.
- Confidence-based escalation (AutoMix-style self-verification) catches bad answers that look wrong. It does not catch omitted details, which look fluent. Detail recall is exactly what a companion needs, so self-verification is a poor safety net here (inference; there is no direct study on companion recall).
- A fixed role per model keeps one model as author of the conversation, which avoids handoff drift. Failover between providers should therefore stay inside the same model family: another Google project serving the same Gemini model, not a different vendor.

### Gaps
- I found no study of routing in tool-using voice agents specifically, or of recall of personal facts.

## 3. Provider failover, key pools and quota handling

### Takeaway
LiteLLM Router is the reference pattern. Deployments that share a model name form a group; the router balances across them by declared rpm/tpm/rpd, cools a deployment down immediately on HTTP 429, retries with exponential backoff, and keeps separate fallback chains for context-window and content-policy errors. For Gemini, quota is per project, not per key, so extra keys in one project add nothing.

### Cited Findings
- LiteLLM: the default `simple-shuffle` strategy picks deployments by rpm/tpm or weight. Latency-, least-busy- and cost-based strategies also exist. Usage-based routing is not recommended for production because of Redis overhead. — [LiteLLM routing docs (2026)](https://docs.litellm.ai/docs/routing)
- LiteLLM cools a deployment down right away on a 429 (5 s by default). It also cools down on a high failure rate or on 401/404/408. Rate-limit errors are retried with exponential backoff, and `RetryPolicy` sets retries per error type. — [LiteLLM routing docs](https://docs.litellm.ai/docs/routing)
- LiteLLM has `context_window_fallbacks` and separate content-policy fallbacks, plus daily `rpd`/`tpd` limits per deployment. Deployments can sit on different keys, regions or providers. — [LiteLLM routing docs](https://docs.litellm.ai/docs/routing)
- Gemini: "Rate limits are applied per project, not per API key." Requests-per-day quotas reset at midnight Pacific time, and "Specified rate limits are not guaranteed and actual capacity may vary." — [Gemini API rate limits (read 2026-11-30)](https://aistudio.google.com/docs/rate-limits)
- Groq: rate limits apply per organisation, not per user, and separately for each model (community forum). — [Groq community (2025/26)](https://community.groq.com/t/how-are-rate-limits-related-to-my-billing-tier/65)

### Inferences
- On a phone, a small in-app pool is enough: an ordered list of (provider, project, model) entries, each with its own counters, a cooldown on 429, a daily reset at midnight Pacific, and failover to the next entry that serves the same model. A proxy server is not needed.

### Gaps
- I found no published data on how often the Gemini free tier returns 429 below its documented limits. Forum reports suggest it happens.

## 4. Gemini API free tier and paid prices (read 2026-11-30); monthly cost for one person

### Takeaway
Most current Flash, Flash-Lite and Live models have a free tier. The current Pro preview does not. Free use lets Google train on, and humans review, your inputs and outputs, which matters for a personal-life companion. On the paid tier, about one hour of conversation a day through a Flash-class thinking model is likely to cost a few dollars to roughly $30 a month. Live audio adds about $20 a month. **Several prices double on 2027-01-01.**

### Cited Findings (prices per 1M tokens, USD, paid tier; read 2026-11-30 through a summarising fetch, so verify)
- Gemini 3.8 Flash / 3.6 Flash: free tier available. Input $0.75 (through 2026-12-31, then $1.50), output including thinking $3.75 (then $7.50), cached input $0.075 (then $0.15), plus $0.50 per hour of storage (then $1.00). — [Gemini API pricing](https://aistudio.google.com/docs/pricing)
- Gemini 3 Flash Preview: free tier; $0.50 in / $1.00 audio in / $3.00 out. Gemini 2.5 Flash (deprecated): $0.30 / $2.50. — [pricing](https://aistudio.google.com/docs/pricing)
- Flash-Lite: 3.5 Flash-Lite $0.30 in / $2.50 out; 3.1 Flash-Lite $0.25 / $1.50; 2.5 Flash-Lite $0.10 / $0.40. All have a free tier. — [pricing](https://aistudio.google.com/docs/pricing)
- Pro: 3.1 Pro Preview has **no free tier**; $2 / $12 (≤200k-token prompts). 2.5 Pro (deprecated): free tier, $1.25 / $10. — [pricing](https://aistudio.google.com/docs/pricing)
- Live: Gemini 3.8 Live (also 3.1 Flash Live Preview): free tier. Audio in costs $3.00 per 1M tokens or $0.005/min; audio out $12.00 per 1M or $0.018/min; text in $0.75, text out $4.50. Gemini 2.5 Flash Native Audio: $3 audio in / $12 audio out. — [pricing](https://aistudio.google.com/docs/pricing)
- Deprecation: from **2026-12-01**, requests to 2.5 Pro and 2.5 Flash are routed to 3.8 Flash and 3.5 Flash-Lite respectively. — [pricing](https://aistudio.google.com/docs/pricing)
- Only one model had concrete per-model rate-limit numbers on the docs page: Gemini Omni Flash, which is not available free and has 8 RPM / 40 RPD on Tier 1. The page points to the per-account AI Studio view (https://aistudio.google.com/rate-limit) for live values. — [rate limits](https://aistudio.google.com/docs/rate-limits)
- Terms for unpaid use: Google uses submitted content and responses "to provide, improve, and develop" its products; "human reviewers may read, annotate, and process your API input and output"; "Do not submit sensitive, confidential, or personal information to the Unpaid Services." For paid use, "Google doesn't use your prompts" (for product improvement). Users must be 18 or older. Only Paid Services may be used when serving users in the EEA, Switzerland and the UK. Effective 2026-03-23. — [Gemini API Additional Terms](https://aistudio.google.com/docs/terms)

### Rough monthly cost (my estimate; assumptions stated)
- Assumptions for the "mind" model: about 60 calls per hour of conversation, about 8k input tokens per call (memory plus history), about 800 output tokens including thinking, 30 days. That is about 14.4M input and 1.44M output tokens a month.
  - Gemini 3.8 Flash at the Dec-2026 price: 14.4 × $0.75 + 1.44 × $3.75 ≈ **$16/month**. After 2027-01-01: ≈ **$32/month**.
  - With about 80% of input served from the context cache: ≈ **$8.50/month** now, ≈ $17 after Jan 2027. Cache storage for a few thousand tokens is negligible.
  - Flash-Lite (3.1) for the same load: ≈ $5.80/month.
- Live voice: about 30 minutes of user audio plus 30 minutes of model audio a day at the per-minute prices ≈ $0.69/day ≈ **$21/month**. The per-minute figures may not include context re-billing within a long session, so treat this as a lower bound.
- Total paid estimate: about **$30–55/month** for heavy daily use; much less if real usage is under an hour.

### Gaps
- I could not get the free-tier RPM/TPM/RPD for each Flash and Live model from the public docs; they now appear only in the per-account AI Studio console. The fetch tool did not show page dates.
- The model names and prices above (3.6/3.8 Flash, 3.8 Live) are what the page returned on 2026-11-30. Confirm them by eye.

## 5. Policy: multiple accounts or projects to get around free-tier quotas

### Takeaway
Google's API terms forbid trying to get around documented API limits, but no clause says "multiple accounts". OpenRouter explicitly forbids creating multiple accounts to get around use limits. Groq's Acceptable Use Policy reportedly forbids it too (only a third-party quote; not verified at the source). Running 10–20 Google accounts to pool free quota is very likely a breach of the Google APIs Terms (circumvention), even though it is not named. Forum reports show Google restricting accounts and zeroing free-tier quota through automated abuse detection.

### Cited Findings
- **Google APIs Terms of Service**, §2(d) (last modified 2021-11-09): "Google sets and enforces limits on your use of the APIs … in our sole discretion. You agree to, and will not attempt to circumvent, such limitations documented with each API. If you would like to use any API beyond these limits, you must obtain Google's express consent". §2(c): "You will not misrepresent or mask either your identity or your API Client's identity". §3(a): Google "may suspend access to the APIs by you or your API Client without notice" if it reasonably believes you are in violation. — [Google APIs ToS](https://developers.google.com/terms)
- **Gemini API Additional Terms** (effective 2026-03-23): no clause on circumventing quotas or on multiple accounts or projects. They sit on top of the Google APIs ToS, so §2(d) applies. — [Gemini API Additional Terms](https://aistudio.google.com/docs/terms)
- **OpenRouter Terms** §7(3) (last updated 2026-08-31): users may not "create multiple accounts as a single user, for purposes of bypassing or circumventing use limits on the Site or Service". §9: OpenRouter may suspend or terminate "at any time for any reason or no reason"; on violation, unused credits are not refunded. — [OpenRouter Terms](https://openrouter.ai/terms)
- **Groq**: a third-party policy tracker quotes Groq's Acceptable Use Policy as barring going past published limits by registering several accounts or spreading usage across organisations, even when each account stays within its own limit. Unverified: Groq's own policy page returned 403 to my fetch. — [ConductAtlas (2026)](https://conductatlas.com/platform/groq/groq-acceptable-use-policy/rate-limit-and-account-registration-restrictions/). Groq's website Terms of Use (effective 2025-10-15) forbid circumventing blocks "including by masking your IP address or using a proxy IP address". — [Groq Terms of Use](https://groq.com/terms-of-use)
- **Enforcement (anecdotal, Google)**: many 2026 forum threads report every project on an account becoming "Restricted" with "Billing Tier: Unavailable", free-tier quota stuck at `limit: 0`, or 403 "ToS disabled". One user suspects that creating several keys in quick succession triggered it. A moderator said enabling billing usually clears the flag. Google publishes no detection criteria. — [forum: restricted / billing unavailable](https://discuss.ai.google.dev/t/request-for-manual-review-account-restricted-billing-unavailable-free-tier/183445); [forum: free tier quota 0 on all projects](https://discuss.ai.google.dev/t/aq-api-key-free-tier-quota-limit-0-on-all-projects/169482); [forum: multiple projects restricted](https://discuss.ai.google.dev/t/request-for-manual-review-gemini-api-403-permission-denied-multiple-projects-restricted/182163); [forum: ToS disabled appeal](https://discuss.ai.google.dev/t/appeal-403-tos-disabled-for-gemini-api-google-ai-studio/130540)

### Inferences
- A pool of 10–20 Google accounts used by one person to stay on free quota fits "attempt to circumvent such limitations" and identity masking. The risk is not only losing the extra accounts: restrictions are reported to spread to every project on an account, which could take out the user's main Google account's API access.
- Several projects inside one paid account, for separate apps or separate billing, is ordinary use. The line is crossed when the purpose is to pool free quota.
- Even if it were allowed, the free tier is a poor fit for a life companion: free inputs may be read by humans and used for training, and Google itself says not to send personal information.

### Gaps
- I found no official Google statement or confirmed enforcement case that names "multiple accounts for free quota" as the reason for a ban. The evidence is ToS text plus anecdotes.
- I did not read Groq's Services Agreement and Acceptable Use Policy text directly.

## 6. Proven vs speculative

### Takeaway
Proven: per-project quotas, the ToS clauses quoted above, multi-turn degradation, and measured handoff drift. Self-reported or not shown: headline router savings, and any claim that routing helps a stateful one-user companion.

### Cited Findings
- Proven (peer-reviewed workshop paper or primary docs): handoff drift — [ICLR 2026](https://www.iclr.cc/virtual/2026/10016951); per-project limits — [Gemini docs](https://aistudio.google.com/docs/rate-limits); the circumvention clause — [Google APIs ToS](https://developers.google.com/terms); the OpenRouter multi-account ban — [OpenRouter Terms](https://openrouter.ai/terms).
- Strong but preprint: multi-turn drop of 39% — [arXiv 2505.06120](https://arxiv.org/pdf/2505.06120); routers often fail to beat the best single model — [LLMRouterBench](https://arxiv.org/pdf/2601.07206).
- Self-reported: FrugalGPT, AutoMix and RouteLLM savings — [RouteLLM](https://arxiv.org/abs/2406.18665), [AutoMix](https://arxiv.org/pdf/2310.12963).
- Anecdotal: Google account restrictions — [forum](https://discuss.ai.google.dev/t/request-for-manual-review-account-restricted-billing-unavailable-free-tier/183445).

### Inferences — recommendations for this design, ranked by impact (one user, on a phone)
1. **Keep fixed roles; drop per-request routing.** One "mind" model (Gemini Flash-class with thinking) owns every turn that needs memory or detail. The literature predicts the old design's misses: history-blind routing, handoff drift, and weak models on follow-ups. The money saved by routing is a few dollars a month for one user.
2. **Pay for the mind model (Tier 1 billing on one project) instead of pooling free accounts.** It costs about $8–32/month with caching, depending on the 2027 price rise. It removes the ToS risk (Google APIs ToS §2(d)), the risk of a cascading account restriction, and the free tier's human-review and training clause on personal data. Set a budget alert.
3. **Do not build a 10–20-account key pool.** It is very likely a breach for Google and explicitly a breach for OpenRouter (and reportedly Groq). Quotas are per project, and restrictions reportedly spread across an account's projects.
4. **Failover stays within the model family.** On a 429 or 5xx, retry with backoff, then fail over to the same model on a paid project, then to a sibling Gemini model (for example a Flash-Lite with the full context). Do not fail over to a different vendor's free model in the middle of a conversation. If a vendor switch is unavoidable, tell the user, or limit it to stateless jobs. Use LiteLLM-style cooldowns and rpm/rpd counters on the phone.
5. **Use context caching for the stable prefix** (skill, memory summary). Cached input costs 10% of the normal price, and caching only works if the model never changes. This is the main cost lever, not routing.
6. **Give the light model stateless jobs only** (classification, titles, extraction from one message, summaries handed back to the mind). It should never write a user-facing reply in an ongoing conversation.
7. **Treat Live as the voice and not the brain.** Gemini Live (about $21/month for an hour a day) handles turn-taking and hands substantive turns to the mind model with the full context, so Live's answer never replaces the mind's.
8. **Check before 2027-01-01**: Flash prices double then, and 2.5-series model names start redirecting on 2026-12-01. Pin model IDs and recheck the pricing and AI Studio rate-limit pages.
