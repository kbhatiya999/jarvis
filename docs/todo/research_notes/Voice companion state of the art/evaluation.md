# Evaluating a personal voice companion: memory, action extraction, conversation, and a personal eval set (2023–2026)

Research notes, 2026-11-30. Every claim has a source link. Vendor numbers are labeled as vendor-reported.

## 1. Long-term memory benchmarks: what they measure and how systems score

### Takeaway
LongMemEval (ICLR 2025) is the most useful public memory benchmark for a personal companion. It tests information extraction, multi-session reasoning, temporal reasoning, knowledge updates and abstention over histories of about 115k tokens or more. LoCoMo (2024) is widely cited but weak: its conversations fit in a modern context window, a plain full-context baseline beats the memory products, and it has label problems. Published scores mostly come from vendors and disagree, so a public number says little about any one system on your own data.

### Cited Findings
**LoCoMo (Maharana et al., Feb 2024)**
- Very long-term dialogues of about 300 turns and 9K tokens on average, over up to 35 sessions. Tasks: QA, event summarization, multimodal dialogue generation. Long-context LLMs and RAG help but "still substantially lag behind human performance." — [arXiv 2402.17753 (2024)](https://arxiv.org/abs/2402.17753)
- In the Mem0 paper's own LoCoMo results, the full-context baseline (whole conversation in the prompt) scored a J (LLM-judge) score of about 72.9%, ahead of Mem0 at 66.9% and Mem0-graph at 68.4%. — [Mem0 paper, arXiv 2504.19413 (Apr 2025)](https://arxiv.org/abs/2504.19413); [Zep critique (May 2025)](https://www.getzep.com/blog/lies-damn-lies-statistics-is-mem0-really-sota-in-agent-memory/)
- Zep's critique of LoCoMo: category 5 has no ground-truth answers, so both vendors excluded it. Some questions are about images whose details the BLIP captions do not contain. Some attribute statements to the wrong speaker, and some are ambiguous. Conversations run about 16k–26k tokens, so they fit in context. There are no knowledge-update questions. Zep says Mem0 misconfigured Zep, giving it 65.99%; Zep's corrected score is 75.14% ± 0.17. — [Zep blog (May 2025, updated Jun 2026)](https://www.getzep.com/blog/lies-damn-lies-statistics-is-mem0-really-sota-in-agent-memory/)
- A third party (Hebb Mind) also argues that LoCoMo's ground truth is broken. — [Hebb Mind LoCoMo page (2025/26)](https://afx-team.github.io/hebb-mind/benchmarks/locomo/vs-mem0.html)
- Mem0 now reports 92.5 on LoCoMo and 93.4–94.4% on LongMemEval for a 2026 algorithm, at about 6,900 tokens per query. These are vendor-reported and not independently checked. — [Mem0 blog, State of AI Agent Memory 2026](https://mem0.ai/blog/ai-agent-memory-benchmark); [Mem0 benchmarks page](https://mem0.ai/blog/ai-memory-benchmarks)

**LongMemEval (Wu et al., Oct 2024, ICLR 2025)**
- 500 curated questions on five abilities: information extraction, multi-session reasoning, temporal reasoning, knowledge updates, abstention. Commercial chat assistants and long-context LLMs show about a 30% accuracy drop over sustained interactions. — [arXiv 2410.10813 (2024/2025)](https://arxiv.org/abs/2410.10813)
- Settings: LongMemEval_S is about 115k tokens (about 40 sessions); LongMemEval_M is about 500 sessions per history; the oracle setting includes only the evidence sessions. Question types: single-session-user, single-session-assistant, single-session-preference, temporal-reasoning, knowledge-update and multi-session, with abstention marked by `_abs`. Scoring uses a GPT-4o judge script. — [LongMemEval GitHub](https://github.com/xiaowu0162/LongMemEval)
- The paper splits memory design into indexing, retrieval and reading. It recommends session decomposition, fact-augmented key expansion, and time-aware query expansion for retrieval. — [arXiv 2410.10813](https://arxiv.org/abs/2410.10813)
- Zep on LongMemEval_S, gpt-4o, full context vs Zep: preference 20.0%→56.7%, temporal 45.1%→62.4%, multi-session 44.3%→57.9%, knowledge-update 78.2%→83.3%, single-session-user 81.4%→92.9%. Single-session-assistant fell from 94.6% to 80.4%. Median latency fell from 28.9 s (115k tokens) to 2.58 s (1.6k tokens). Overall gain up to 18.5%; the overall figure usually quoted is 71.2%. Vendor-reported. — [Zep blog (Jan 2025)](https://www.getzep.com/blog/state-of-the-art-agent-memory/); [Mem0 comparison page](https://mem0.ai/blog/zep-vs-mem0-which-ai-memory-layer-should-you-choose)
- Other self-reported LongMemEval scores: ByteRover 92.8% (S), Dakera 88.2%, Agent Zero Memory 95.6% (arXiv paper). — [Mem0 summary page](https://mem0.ai/blog/ai-memory-benchmarks); [Agent Zero Memory, arXiv 2608.29606 (2026)](https://arxiv.org/pdf/2608.29606)

**Personal-memory datasets (2023–2024)**
- PerLTQA (SIGHAN 2024): 8,593 questions about 30 characters. Its memory base holds 141 profiles, 1,339 social relationships, 4,501 events and 3,409 dialogues, covering both semantic and episodic memory. Subtasks are memory classification, retrieval and synthesis, evaluated with 5 LLMs and 3 retrievers. — [arXiv 2402.16288 / ACL Anthology (2024)](https://aclanthology.org/2024.sighan-1.18)
- MSC (Multi-Session Chat, Meta 2021/22) covers dialogue-level episodic memory only. MemoryBank (2023/24) is a bilingual dataset built with GPT-4 summaries of dialogues and personal data. Both are described here as PerLTQA characterizes them. — [PerLTQA paper](https://arxiv.org/abs/2402.16288)

**Newer benchmarks (2025–2026)**
- MemoryAgentBench (Jul 2025, revised Jun 2026) tests four competencies: accurate retrieval, test-time learning, long-range understanding and selective forgetting. It adds the EventQA and FactConsolidation datasets and finds that "current methods fall short of mastering all four competencies." — [arXiv 2507.05257](https://arxiv.org/abs/2507.05257)
- BEAM (Tavakoli et al., 2025) scales conversational probing to 10M tokens, described here second-hand. — [arXiv 2609.05441 (2026)](https://arxiv.org/pdf/2609.05441)
- Memora (ACL Findings 2026) covers user conversations over weeks to months. Its Forgetting-Aware Memory Accuracy metric penalizes answers that rely on obsolete memories. — [ACL Anthology 2026.findings-acl.1337](https://aclanthology.org/2026.findings-acl.1337.pdf)
- LongMemEval-V2 (May 2026) shifts toward agents becoming "experienced colleagues" in specialized environments. Not verified beyond the conclusion. — [arXiv 2605.12493](https://arxiv.org/pdf/2605.12493)
- EvolMem and EverMemBench (multi-party group chat), 2026. — [arXiv 2601.03543](https://arxiv.org/pdf/2601.03543); [arXiv 2602.01313](https://arxiv.org/html/2602.01313v3)

### Inferences
- The LongMemEval question types map directly onto a companion's real failures: a stale fact after a change (knowledge-update), "when did I…" (temporal), a fact spread over several talks (multi-session), and "I never told you that" (abstention). Use them as the categories of a personal set.
- Zep's per-category results show that a memory layer can lose to full context on recalling what the assistant itself said (94.6%→80.4%). Check retrieval per category, not only overall.
- On histories that fit in context (LoCoMo size, and probably the first months of one user's data), full context is a strong baseline. A personal eval should always include a "dump everything" baseline run.

### Gaps
- No independent, like-for-like leaderboard covers Mem0, Zep and other systems on LongMemEval. The vendor numbers (71.2% vs 93–94%) are not comparable.
- I found no benchmark built on spoken, rambling, single-user personal monologues. All the benchmarks are typed or synthetic dialogue.
- I did not get MemoryAgentBench's per-system numbers.

## 2. Action-item extraction, dialogue state tracking, precision/recall and hallucination metrics

### Takeaway
No standard 2023–2026 benchmark scores LLM extraction of proposed changes from long monologues for both precision (no invented actions) and recall (no missed details). The closest methods are older meeting action-item detection on AMI/ICSI, dialogue state tracking metrics (joint goal accuracy, slot F1), and claim-level hallucination checkers such as RefChecker. In practice you build a gold set and score item-level precision, recall and F1 with a validated matcher.

### Cited Findings
- AMI and ICSI are the usual corpora for action-item detection. Positives are dialogue acts linked to action-related summaries. The authors call both corpora "far from adequate" for modern models and build a Chinese corpus, AMC-A. — [Meeting Action Item Detection, arXiv 2303.16763 (2023)](https://arxiv.org/pdf/2303.16763)
- AMI has 137 scenario-driven meetings with summaries, used for action-item-driven summarization. — [arXiv 2312.17581 (2023)](https://arxiv.org/html/2312.17581v1)
- AWS's Nova write-up evaluates LLM action-item extraction on QMSum with an LLM judge for faithfulness: Nova Premier 0.83, Nova Pro 0.80. It says ROUGE, BLEU and METEOR measure surface similarity and miss actionability, and it chose Claude 3.5 Sonnet as judge because it was "most aligned with human judgment." — [AWS ML blog (2025)](https://aws.amazon.com/blogs/machine-learning/meeting-summarization-and-action-item-extraction-with-amazon-nova)
- RefChecker (2024) splits responses into claim triplets and scores precision, recall and F1 against a reference. Its LLM checker agreed with humans 93.7% on precision and 91.9% on recall. This is the closest method for "did the extractor invent or miss items." — [arXiv 2405.14486 (2024)](https://arxiv.org/pdf/2405.14486)
- Zero-shot vanilla LLMs are "still insufficient" as hallucination detectors in authentic LLM–human interactions, scored by precision, recall and F1. — [arXiv 2510.10539 (2025)](https://arxiv.org/pdf/2510.10539)
- Dialogue state tracking: joint goal accuracy (JGA) is the share of turns where the entire state is correct; slot F1 measures set overlap of slot values per turn. — [JMultiWOZ, arXiv 2403.17319 (2024)](https://arxiv.org/pdf/2403.17319)
- JGA is harsh because errors accumulate: in 642 of 999 MultiWOZ 2.1 test dialogues, the last turn's JGA was zero. Relative slot accuracy is proposed as a complement. — [Kim et al., ACL 2022, arXiv 2203.03123](https://arxiv.org/abs/2203.03123)
- LLM DST gains are reported on JGA, for example 47.38%→75.03% on MultiWOZ 2.0 (self-reported). Fine-tuned T5 still often matches or beats LLMs on JGA, and settings such as open vocabulary shift JGA by about 2 points. — [arXiv 2310.14970 (2023)](https://arxiv.org/pdf/2310.14970); [JMultiWOZ (2024)](https://arxiv.org/pdf/2403.17319); [arXiv 2409.15861 (2024)](https://arxiv.org/pdf/2409.15861v2)
- Newer meeting benchmarks MeetBench-XL (2026) and MeetMulti-X (2026, 19 open and 4 closed models on minuting) use LLM-judge rubrics. I did not see item-level precision/recall for action items in them. — [arXiv 2602.03285](https://arxiv.org/pdf/2602.03285); [Expert Systems with Applications (2026)](https://pure.ulster.ac.uk/ws/files/236745169/1-s2.0-S0957417425040436-main.pdf)
- OSynth (2026) evaluates meeting understanding longitudinally and in context. Seen as a title only. — [arXiv 2610.29319](https://arxiv.org/pdf/2610.29319)

### Inferences
- A rambling talk becomes a set of proposed changes, much like a dialogue state built across many turns. Score it at item level (precision, recall, F1) and at talk level ("all items exact", the JGA analogue). The JGA analogue will look harsh; track both.
- Hallucinated actions are false positives, so precision is the hallucination metric. Missed details are false negatives at item level, or missing fields inside a matched item (for example the date dropped from "move gym to Thursday 7am"). Score field-level accuracy within matched items separately.
- Matching extracted items to gold items needs an LLM matcher (paraphrases), and that matcher needs its own validation, as RefChecker did against humans.
- Talks where the user changes their mind ("actually, not Thursday, Friday") are the main trap. FDB-v3 found self-correction to be the most consistent failure across voice systems (section 3). Give these talks their own category.

### Gaps
- I found no public dataset of personal spoken monologues annotated with intended actions or edits.
- I found no published numbers on LLM recall for long (10+ minute) rambling transcripts.

## 3. Evaluating voice agents: latency, turn-taking, interruptions, naturalness; LLM-as-judge reliability

### Takeaway
Voice evaluation splits into (a) turn-taking and interruption behaviour (Full-Duplex-Bench v1–v3), (b) spoken understanding and reasoning (VoiceBench, URO-Bench, VocalBench), and (c) latency, measured as voice-to-voice time from end of user speech to first agent audio, reported at p50 and p95. LLM judges agree with humans about as often as humans agree with each other (over 80% in MT-Bench) but carry position, verbosity and self-preference biases. They must be checked against your own labels.

### Cited Findings
**Turn-taking and full duplex**
- Full-Duplex-Bench (Lin et al., Mar 2025, ASRU 2025) scores pause handling, backchanneling, smooth turn-taking and user interruption with automatic metrics, with no user study needed. — [arXiv 2503.04721](https://arxiv.org/abs/2503.04721)
- Full-Duplex-Bench-v3 (Apr 2026, work in progress) uses real human audio annotated for five disfluency types, with chained tool calls across four domains. Results:
  - GPT-Realtime: best Pass@1 (0.600) and best interruption avoidance (13.5% interruptions).
  - Gemini Live 3.1: fastest at 4.25 s but lowest turn-take rate (78.0%).
  - Cascaded Whisper→GPT-4o→TTS: perfect turn-take but 10.12 s latency.
  - Self-correction handling and multi-step reasoning are "the most consistent failure modes."
  - Ultravox interrupts users 47.9% of the time.

  — [arXiv 2604.04847](https://arxiv.org/abs/2604.04847)
- The D2 paper reports Full-Duplex-Bench take-over rates on the first 200 samples only: Qwen3-Omni-D2 99.2% turn-taking, Freeze-Omni 34.5%, Nemotron VoiceChat 91.6%. — [arXiv 2610.17124 (2026)](https://arxiv.org/pdf/2610.17124)

**Spoken assistant ability**
- URO-Bench (EMNLP Findings 2025) uses a taxonomy of Understanding, Reasoning and Oral conversation, covering multilingual, multi-round and paralinguistic tasks. Most spoken dialogue models do poorly on multilingual and paralinguistic tasks, and open models lag commercial ones. It addresses VoiceBench's text-only output scoring. — [ACL Anthology 2025.findings-emnlp.933](https://aclanthology.org/2025.findings-emnlp.933/); [arXiv 2502.17810](https://arxiv.org/abs/2502.17810)
- VoiceBench (2024) covers knowledge, instruction following, safety and robustness for voice assistants (described second-hand). VocalBench (2025) benchmarks vocal conversational abilities and lists VoiceAssistant-Eval, WildSpeech-Bench and VCB Bench as related 2025 benchmarks. — [VocalBench, arXiv 2505.15727](https://arxiv.org/html/2505.15727v3)

**Latency**
- The standard user-perceived metric is TTFAB (time to first audio byte): the gap between the user's end of speech and the start of agent audio. Turns with overlapping speech are discarded and the discard counts published. — [openbenchmarks voice-agent-latency (2026)](https://github.com/openbenchmarks-labs/voice-agent-latency)
- Perceived latency = end-of-utterance delay + LLM time to first token + TTS time to first byte. Instrument each stage. — [Hugging Face, Voice Agent Latency Playbook (2026)](https://huggingface.co/blog/dvalle08/voice-agent-latency-playbook)
- Component latency and voice-to-voice latency should not be compared, and endpointing settings (for example a fixed 0.1 s) dominate the results. — [Telnyx comparison (2026)](https://telnyx.com/resources/voice-ai-agents-compared-latency)
- Real-call figures:
  - Cekura production board (2026): median turn time 2.38–3.76 s over 9 live agents and 270 calls.
  - OpenBenchmarks caller-side test: lowest median 1,296 ms (Telnyx, vendor's own page).
  - Twilio internal: 491 ms p50 and 713 ms p95.
  - Retell: as low as 600 ms, measured server-side.
  - Methods differ, so these are not comparable.

  — [Telnyx latency benchmark (2026)](https://telnyx.com/resources/voice-ai-latency-benchmark)

**LLM-as-judge reliability**
- GPT-4 as judge agrees with humans over 80% of the time, the same level as human–human agreement. Position, verbosity and self-enhancement biases were documented. — [Zheng et al., NeurIPS 2023, arXiv 2306.05685](https://arxiv.org/abs/2306.05685)
- High test–retest reliability can coexist with severe position bias (over 0.10) in production judges ("reliability without validity"). — [arXiv 2606.19544 (2026)](https://arxiv.org/pdf/2606.19544)
- Anthropic: model graders "should be closely calibrated with human experts". Give the judge an "Unknown" option, and use one isolated judge per dimension. — [Anthropic, Demystifying evals for AI agents (Jan 2026)](https://www.anthropic.com/engineering/demystifying-evals-for-ai-agents)
- Husain and Shankar: validate each judge by its true positive rate and true negative rate on a held-out labelled split. Aim for 30–50 passes and 30–50 fails in the dev and test splits, and build one judge per failure mode. — [Hamel Husain and Shreya Shankar, AI Evals FAQ (Sep 2026)](https://hamel.dev/blog/posts/evals-faq/)

### Inferences
- For a phone companion, the cheapest high-value voice metrics are:
  - voice-to-voice latency p50/p95, logged on device for every turn;
  - false cut-ins (the agent talks over the user during a pause);
  - missed self-corrections.

  The first two can be counted automatically from logs. Naturalness is better judged by one binary human label per talk ("felt natural: yes/no", plus a free note) than by a Likert scale.
- Full-duplex benchmarks target speech-to-speech models. A push-to-talk or VAD-endpointed cascaded app should borrow their metric definitions, not their leaderboards.

### Gaps
- I did not get VoiceBench's leaderboard numbers.
- I found no validated automatic metric for the "naturalness" of a companion's personality or tone. Human or LLM-judge rubrics remain the norm.

## 4. Practical guidance for building a small personal eval set

### Takeaway
Practitioners agree on the method: read real traces first (error analysis), turn the failures you see into a taxonomy, keep 20–50 tasks from real failures, use binary pass/fail checks, grade with code where possible and with validated LLM judges otherwise, run several trials per item because outputs vary, and rerun the suite on every change. Synthetic data fills gaps in coverage but cannot tell you how often a failure happens in real use.

### Cited Findings
- Anthropic: start with "20-50 simple tasks drawn from real failures." Early changes have large effects, so small samples suffice. Graders are code-based (fast, cheap, objective, brittle), model-based (flexible, need calibration) or human (gold standard, slow). Capability evals start at a low pass rate; regression evals should have "a nearly 100% pass rate." Run multiple trials. pass@k means at least one success in k tries; pass^k means all k succeed (75% per trial gives about 42% pass^3). You "won't know if your graders are working well" without reading transcripts. Conversational evals often need a simulated user (a second LLM). — [Anthropic engineering (Jan 9, 2026)](https://www.anthropic.com/engineering/demystifying-evals-for-ai-agents)
- Husain and Shankar:
  - Minimum setup: a 30-minute manual review of 20–50 outputs after each significant change.
  - For error discovery, read about 100 diverse traces until new ones stop revealing failures ("theoretical saturation").
  - Method: open coding (free notes on the first failure in each trace), then axial coding (group the notes into a failure taxonomy and count). Do not write rubrics before reading data ("criteria drift").
  - Use binary labels over Likert. To track gradual progress, split into binary sub-checks, for example "4 of 5 expected facts included."
  - Synthetic data: define dimensions, hand-write about 20 tuples, have an LLM generate more tuples, then convert each tuple to natural language in a separate prompt.
  - Regression set: important workflows plus confirmed failures, run on every change. Retire evals that always pass.
  - The authors spend "60-80%" of development time on error analysis and evaluation. A 70% pass rate can mean a more useful eval than 100%.

  — [AI Evals FAQ (Sep 18, 2026)](https://hamel.dev/blog/posts/evals-faq/)
- Benchmark design lessons: LoCoMo's missing and wrong labels, and its too-short contexts, made vendor comparisons meaningless. — [Zep (2025)](https://www.getzep.com/blog/lies-damn-lies-statistics-is-mem0-really-sota-in-agent-memory/)
- LongMemEval builds tests by embedding evidence sessions inside filler sessions (the oracle, S and M settings). — [LongMemEval GitHub](https://github.com/xiaowu0162/LongMemEval)

### Inferences
- For one developer, make the gold set from their own recorded talks plus the memory graph state before and after each talk. Expected outputs are the edits they actually wanted, written once by hand.
- The needle-in-filler method can be reused: plant 1–3 facts in a synthetic or old real talk, add later contradicting talks, and test recall, update and abstention. This tests memory without waiting months for real history.

### Gaps
- I did not fetch OpenAI's eval guide (the OpenAI Evals docs and the graders API), so its specifics are not cited here.

## 5. Proven vs speculative

### Takeaway
Proven:
- LongMemEval's five-ability taxonomy, and that memory systems trail humans and full-context baselines on some categories.
- Full context is a strong baseline when the history fits.
- LLM judges reach about human-level agreement on general chat but are biased.
- JGA-style all-or-nothing metrics are harsh.
- Small evals built from real failures plus error analysis give the best return (consistent practitioner guidance, not controlled studies).

Speculative:
- Vendor memory leaderboard numbers (90%+ claims).
- That LoCoMo or LongMemEval scores predict quality on one user's spoken data.
- Any naturalness metric.

### Cited Findings
- Vendor memory scores conflict: Zep 71.2% vs a third-party 75.1%, against Mem0's self-reported 93–94% on LongMemEval. — [Mem0 summary page](https://mem0.ai/blog/ai-memory-benchmarks); [Zep (Jan 2025)](https://www.getzep.com/blog/state-of-the-art-agent-memory/)
- The full-context baseline beat Mem0 on LoCoMo (72.9% vs 68.4%). — [arXiv 2504.19413](https://arxiv.org/abs/2504.19413)
- Judge agreement is over 80%, with biases. — [arXiv 2306.05685](https://arxiv.org/abs/2306.05685); [arXiv 2606.19544](https://arxiv.org/pdf/2606.19544)
- Self-correction is the most consistent voice failure. — [FDB-v3, arXiv 2604.04847](https://arxiv.org/abs/2604.04847)

### Inferences
- Treat public benchmarks as a source of categories and construction methods, not as targets. The personal set is the only score that counts.

### Gaps
- I found no controlled study showing that small personal eval sets cause better product outcomes. The evidence is practitioner experience.

## 6. Recommendations, ranked by impact (one developer, one user, Android phone)

### Takeaway
Build a 30–50 item personal eval set in three lanes (memory, extraction, conversation) from your own talks. Score it with code first and with one validated LLM judge per failure mode. Run it as a JVM/CLI test on every prompt, skill or model change, and log latency and cut-ins on device continuously.

### Cited Findings
(The recommendations are inferences; the supporting sources are cited in sections 1–4: [Anthropic](https://www.anthropic.com/engineering/demystifying-evals-for-ai-agents), [Husain and Shankar](https://hamel.dev/blog/posts/evals-faq/), [LongMemEval](https://github.com/xiaowu0162/LongMemEval), [RefChecker](https://arxiv.org/pdf/2405.14486), [FDB-v3](https://arxiv.org/abs/2604.04847).)

### Inferences
**Ranked recommendations**
1. **Error analysis on 30–100 of your own real talks first (highest impact).** Write one line on the first failure in each talk, then group the lines into a taxonomy. Likely groups: missed item, invented item, wrong field (date/time/person), ignored self-correction, stale memory used, wrongly said "I don't know", invented memory, tone or length wrong, cut-in. This decides what the set must cover.
2. **Extraction lane, 15–25 items, scored by code.** Input: a transcript (ideally the real ASR output with its errors) plus the graph state before. Gold: the list of intended changes as structured items (operation, target node, fields). Metrics:
   - item precision (hallucination rate = 1 − precision);
   - item recall (miss rate);
   - F1;
   - field accuracy within matched items;
   - talk-level exact match.

   Match items deterministically on normalized structured fields where possible, with an LLM matcher only for free-text fields, checked against about 30 hand labels. Include at least 5 talks with self-corrections and 3 talks with no actionable change, to test that it invents nothing.
3. **Memory lane, 10–20 items, LongMemEval categories.** Cover single-fact recall, multi-talk aggregation, temporal ("when/how long ago"), knowledge update (the latest value wins), preference, and abstention (it must say it doesn't know). Build the items by planting facts in a fixture graph or old talks, then asking. Score retrieval (did the needed node come back: recall@k, by code) separately from the answer (binary judge with an "Unknown" option). Always run a full-context baseline beside the memory path while the history still fits.
4. **Run on every change, with repeats.** Run 3 trials per item. Report pass rate, pass^3 for the regression subset, and the diff against the last run. Graduate items that always pass into a fast regression subset; keep failing items as capability targets (Anthropic's split). Store each run's outputs so you can read transcripts when a score moves.
5. **Validate each LLM judge once.** Hand-label about 40–100 outputs per judged failure mode and measure the judge's TPR and TNR on a held-out split. Use binary verdicts only, with one judge per dimension and an "Unknown" option. Recheck when you change the judge model.
6. **Conversation lane, 5–10 items plus continuous on-device telemetry.** Log voice-to-voice latency per turn (end of speech to first audio; report p50/p95, split into endpointing + LLM TTFT + TTS TTFB), false cut-ins, and user barge-ins. For naturalness, record one binary label per real talk ("would I keep talking to this? y/n" plus a note) rather than a Likert score. Optional: a simulated-user LLM for multi-turn scripts.
7. **Synthetic expansion only for coverage gaps.** Use the dimensions-to-tuples-to-talk method (dimensions such as topic area, number of changes, self-correction yes/no, ramble length, ASR noise). Never use synthetic items to estimate how often a failure happens.
8. **Ignore public leaderboards when choosing an architecture.** If you want an external check, a one-off run on LongMemEval_S is the only public benchmark worth the effort.

**Proposed fields per eval item (JSON/YAML, one file per item, kept in the repo)**
- `id`, `lane` (extraction | memory | conversation), `category` (from the failure taxonomy or a LongMemEval type), `source` (real talk id + date, or synthetic + tuple), `added_because` (the failure or commit that motivated it)
- `input.transcript` (raw ASR text, optionally an audio path), `input.graph_fixture` (graph state before, or a seed file), `input.question` (memory lane), `input.now` (frozen timestamp, needed for temporal items)
- `expected.items[]` (op, target, fields{...}, must/should), `expected.must_not[]` (actions that must not appear), `expected.answer` + `expected.evidence_node_ids[]` (memory lane), `expected.abstain` (bool)
- `checks[]`: binary sub-checks, each with a grader type (code | judge:<name> | human)
- `tier` (regression | capability), `trials` (default 3), `notes`

**Metrics per run**
- Extraction: item precision, item recall, F1, field accuracy, talk exact-match rate, hallucinated-action count.
- Memory: retrieval recall@k, answer accuracy per category, abstention precision and recall, stale-fact rate (old value used after an update).
- Conversation: latency p50/p95 per stage, cut-in rate, self-correction handled (binary), naturalness yes-rate.
- Suite: pass rate, pass^3 on the regression tier, number of new failures against the last run, cost and tokens per item.

### Gaps
- Whether 30–50 items detect small regressions: Anthropic notes that small sets catch only large effects. Expect to grow the set toward 100 or more over time, as Husain and Shankar suggest.
