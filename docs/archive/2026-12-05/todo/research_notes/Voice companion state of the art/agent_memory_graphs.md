# Long-term memory architectures for personal AI agents over knowledge graphs (2023–2026)

Context for the reader: the target design is a single-user assistant whose long-term memory is a Neo4j (Aura Free) graph organised in PARA. A phone app may only append untrusted "capture" nodes to an inbox; a trusted assistant (Gemini app + skill via a Neo4j MCP connector) later files them and links each filed memory back to the capture it came from (provenance). A thinking model on the phone reads the graph read-only during conversations.

Source note: items marked "(not re-fetched)" are well-known papers cited from prior knowledge with their canonical arXiv link; everything else was read or searched in this session (2026-11-30).

## 1. The main systems: what each does, reported results, fit with Neo4j

### Takeaway
Graphiti/Zep (bi-temporal edges, episode provenance, hybrid search, Neo4j-native) is the closest published architecture to this design; Mem0 is the best-documented "extract then ADD/UPDATE/DELETE/NOOP" write loop; A-MEM, Letta and GraphRAG/LightRAG contribute single ideas (note linking, background "sleep-time" consolidation, community summaries) rather than a whole fit. Vendor benchmark numbers (LoCoMo especially) are disputed and should not drive the choice.

### Cited Findings

**Zep / Graphiti (paper Jan 2025, arXiv 2501.13956)**
- Three subgraphs: episodes (raw messages/text/JSON stored non-lossily, with bidirectional links to the entities and facts derived from them), semantic entities + fact edges, and communities (label propagation, summarised) — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Bi-temporal model: each fact edge carries t_valid / t_invalid (when it was true in the world) and t'_created / t'_expired (when the system recorded/retired it) — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Invalidation: an LLM compares a new edge with semantically related existing edges; on a temporally overlapping contradiction the old edge's t_invalid is set to the new edge's t_valid (old edge kept, not deleted) — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Entity resolution: names embedded (1024-d); candidates by cosine + full-text; an LLM decides duplicates. Graph writes use predefined Cypher, not LLM-generated Cypher, "to reduce hallucination and keep the schema consistent"; fact dedup only searches edges between the same entity pair — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Retrieval: cosine similarity + BM25 (both via Neo4j's Lucene) + n-hop BFS; rerank by RRF, MMR, episode-mentions, node distance, or cross-encoder; output is a text block of facts with validity dates — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Results: DMR 94.8% (gpt-4-turbo) vs MemGPT 93.4%; LongMemEval_s gpt-4o 71.2% vs full-context 60.2%, latency 2.58 s vs 28.9 s, context ~1.6k vs 115k tokens; gpt-4o-mini 63.8% vs 55.4%. Regressed on single-session-assistant questions (−17.7% gpt-4o). Authors note weaker models "struggled to use Zep's temporal data" — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Graphiti (open-source core) supports Neo4j 5.26, FalkorDB, Neptune; "typically sub-second" retrieval; Pydantic custom entity/edge types (prescribed ontology); reference MCP server explicitly "not production", with no auth or prompt-injection protection; needs structured-output LLMs (OpenAI, Anthropic, Gemini); very small models produce schema-breaking JSON — [Graphiti GitHub, 2026](https://github.com/getzep/graphiti)
- Storage cost: Mem0's paper measured Zep's stored footprint at >600k tokens per LOCOMO conversation vs ~26k raw (episodes + facts + summaries duplicate content) — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)

**Mem0 / Mem0g (paper Apr 2025, arXiv 2504.19413)**
- Write loop: per message pair, LLM extracts candidate facts using a running summary + last 10 messages; retrieves 10 most similar memories; LLM picks ADD / UPDATE / DELETE / NOOP via tool call — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Mem0g stores triplets in Neo4j; a conflict detector flags contradicting relations and an LLM resolver marks them invalid rather than deleting — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- LOCOMO overall J: full-context 72.90, Mem0g 68.44, Mem0 66.88, Zep 65.99, best RAG ~60.97, LangMem 58.10, OpenAI 52.90, A-Mem 48.38. Note full-context beat every memory system — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Latency p50/p95 search: Mem0 0.148/0.200 s; Mem0g 0.476/0.657 s; Zep 0.513/0.778 s; A-Mem 0.668/1.485 s; LangMem 17.99/59.82 s. Graph variant adds ~2% score for ~3x search latency and ~2x tokens (3.6k vs 1.8k) — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)

**Benchmark dispute (2025–2026)**
- Zep says Mem0 mis-configured Zep; Zep's corrected self-reported LoCoMo is 75.14% ±0.17; Mem0 re-ran Zep at 58.44%; unresolved — [Zep blog, 2025](https://blog.getzep.com/lies-damn-lies-statistics-is-mem0-really-sota-in-agent-memory/); [Atlan summary](https://atlan.com/know/zep-vs-mem0/)
- A vendor audit claims 99/1,540 LoCoMo answer-key items are wrong (6.4%) and the gpt-4o-mini judge accepted 62.81% of deliberately wrong but topically adjacent answers (self-reported by a competing vendor, 2026) — [Penfield Labs, 2026](https://dev.to/penfieldlabs/we-audited-locomo-64-of-the-answer-key-is-wrong-and-the-judge-accepts-up-to-63-of-intentionally-33lg)
- Event-centric baseline (EMem / EMem-G: sessions split into self-contained statements, dense retrieval + LLM filter + PPR graph propagation) matches or beats strong baselines on LoCoMo and LongMemEval_s with shorter contexts — [Zhou & Han, Nov 2025](https://arxiv.org/abs/2511.17208v2)

**A-MEM (Feb 2025, NeurIPS 2025)**
- Zettelkasten notes: each new memory gets context description, keywords, tags; embedding retrieval finds candidates and an LLM decides links; new links can rewrite older notes ("memory evolution") — [A-MEM, NeurIPS 2025](https://arxiv.org/abs/2502.12110)
- In Mem0's re-run A-Mem scored lowest on LOCOMO (48.38 J) — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1) (re-implementation by a competitor; A-MEM's own paper reports gains over its baselines)

**Letta / MemGPT**
- MemGPT (Oct 2023): OS-style tiers — in-context "core memory" blocks the agent edits by tool calls, plus archival/recall storage paged in by search — [MemGPT, 2023](https://arxiv.org/abs/2310.08560) (not re-fetched)
- Sleep-time compute (Apr 2025): pre-compute over context offline; ~5x less test-time compute for same accuracy on stateful GSM-Symbolic/AIME; benefit correlates with how predictable the user's query is. Letta ships "sleep-time agents" that share memory with the primary agent and rewrite it asynchronously (docs mark experimental) — [Lin et al., 2025](https://arxiv.org/html/2504.13171v1); [Letta blog, 2025](https://letta.com/blog/sleep-time-compute); [Letta docs](https://docs.letta.com/guides/agents/architectures/sleeptime/index.md)
- Zep could not get MemGPT to produce answers on LongMemEval — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)

**GraphRAG / LightRAG**
- Microsoft GraphRAG (Apr 2024): LLM extracts an entity graph from a corpus, Leiden communities, pre-written community summaries for "global" questions — [Edge et al., 2024](https://arxiv.org/abs/2404.16130) (not re-fetched)
- LightRAG (Oct 2024, rev. Apr 2025) claims incremental updates without rebuilding, unlike GraphRAG's community rebuild — [LightRAG, 2024/2025](https://arxiv.org/html/2410.05779v3). Independent benchmarks show comparable indexing cost (GraphRAG-Bench: 83.9M tokens LightRAG vs 79.9M GraphRAG) — [GraphRAG-Bench, 2025](https://arxiv.org/pdf/2506.02404); [When to use Graphs in RAG, 2025](https://arxiv.org/pdf/2506.05690)
- Graphiti's own comparison: GraphRAG is batch, "seconds to tens of seconds" query latency, no temporal handling — [Graphiti GitHub](https://github.com/getzep/graphiti)

**LangMem, Cognee**
- LangMem retrieval latency in Mem0's run: p95 ~60 s, unusable for live voice — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Cognee: Extract → Cognify → Load pipeline into a graph (Kuzu default; Neo4j opt-in) plus a later "memify" enrichment pass — [Cognee source notes](https://zby.github.io/commonplace/sources/cognee-knowledge-engine); [Cognee repo mirror](https://github.com/DeepMetis/cognee)

**Surveys (2026)**
- Graph-based agent memory survey (taxonomy: KGs, temporal graphs, hypergraphs) — [arXiv 2602.05665, Feb 2026](https://arxiv.org/html/2602.05665v1); broader memory survey covering 2025–2026 benchmarks (MemoryAgentBench, MemoryArena) — [arXiv 2603.07670, Mar 2026](https://arxiv.org/html/2603.07670)

### Inferences
- The proposed design is essentially "Graphiti with a human-shaped write gate": inbox captures ≈ Graphiti episodes; filed memories ≈ entities/facts; the capture→memory provenance link ≈ Graphiti's episode↔fact link. Adopting Graphiti's bi-temporal edge fields and invalidate-not-delete rule is the single most transferable idea.
- Graph structure buys modest accuracy (Mem0g +~2%) at a latency/token cost; the larger wins in these papers come from extraction + dedup + temporal invalidation, not from graph traversal per se.
- Because full-context beat all memory systems on LOCOMO and LoCoMo itself is contested, a one-user system should be judged on its own small eval set, not vendor numbers.

### Gaps
- No independent, reproducible head-to-head of Zep vs Mem0 vs Letta was found; all numbers are vendor or competitor runs.
- LangMem's own design docs (background memory manager) were not retrieved in this session.
- No 2026 Mem0/Zep paper with new methods was verified; newer 90%+ LoCoMo claims are marketing figures from blogs.

## 2. Hybrid graph + vector retrieval on Neo4j ("that thing about my back" → "physio appointment")

### Takeaway
The proven pattern is: vector index + full-text (BM25) index → fuse (RRF or normalised scores) → expand 1–2 hops in Cypher from the hit nodes. Vector catches paraphrase ("back" ↔ "physio", "lower back pain"); full-text catches exact names/dates; the hop expansion pulls in the appointment linked to the condition even if its own text never mentions "back".

### Cited Findings
- Zep/Graphiti run cosine + BM25 inside Neo4j (Lucene) plus BFS, then RRF/MMR/node-distance/cross-encoder reranking — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- neo4j-graphrag `HybridRetriever` queries `db.index.vector.queryNodes()` and `db.index.fulltext.queryNodes()`, normalises and merges scores; `HybridCypherRetriever` adds a user Cypher `retrieval_query` that fetches graph context per hit — [neo4j-graphrag source](https://neo4j.com/docs/neo4j-graphrag-python/current/_modules/neo4j_graphrag/retrievers/hybrid.html); [Neo4j developer blog](https://neo4j.com/blog/developer/enhancing-hybrid-retrieval-graphrag-python-package/)
- Neo4j's rationale: full-text covers exact strings (names, dates) that vector search misses — [Neo4j developer blog](https://neo4j.com/blog/developer/hybrid-retrieval-graphrag-python-package/)
- Graphiti's "node distance" reranker ranks results by graph distance from a centre node (e.g. the user or a focal entity) — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- EMem-G uses Personalized PageRank propagation from retrieved statements to reach related ones — [Zhou & Han, 2025](https://arxiv.org/abs/2511.17208v2)
- Aura Free: 200k nodes, 400k relationships, 1 GB storage, one database; deleted after 30 days of inactivity — [Neo4j quotas](https://neo4j.com/docs/aura/quotas-and-limits/); [Aura FAQ](https://neo4j.com/cloud/platform/aura-graph-database/faq/)

### Inferences
- Storage math: a 768-d float32 embedding is ~3 KB; 10k embedded nodes ≈ 30 MB, so 1 GB Aura Free comfortably holds a personal graph's embeddings for years. Node/relationship counts, not bytes, are the binding limit, which argues against Zep-style heavy duplication (episodes + per-fact edges + communities: >600k stored tokens per conversation in Mem0's measurement).
- Embedding must be computed somewhere trusted and consistent (one model, one dimension) — at filing time by the trusted assistant, not on the phone, so captures need no embedding and the phone needs only a query embedding.
- For the "back → physio" case, a short `summary`/`aliases` text on each filed node (written at filing time: "physio for lower back pain") gives both vector and BM25 something to hit; this is cheaper and more reliable than relying on hop expansion alone.

### Gaps
- No source found stating vector-index limits or performance on Aura Free specifically.
- Whether the Neo4j MCP connector's `read-cypher` can call vector procedures with a query embedding the phone supplies was not verified (needs a test on the real instance).

## 3. Memory write patterns: inbox/consolidation, reflection, conflicts, dedup, temporal validity, provenance, human approval

### Takeaway
Every strong system separates raw input (episode/capture, kept verbatim) from derived memory, and derives through a fixed loop: extract → retrieve similar → LLM decides add/update/invalidate/noop → write via fixed templates → keep link to source. Offline/background consolidation (Letta sleep-time, Generative Agents reflection) is the documented home for heavier synthesis. Human-in-the-loop approval is under-studied in the literature.

### Cited Findings
- Generative Agents (Apr 2023): memory stream of observations; retrieval scores recency + importance + relevance; periodic "reflection" writes higher-level insights that cite the memories they came from — [Park et al., 2023](https://arxiv.org/abs/2304.03442) (not re-fetched)
- Mem0 ADD/UPDATE/DELETE/NOOP against the 10 most similar memories; UPDATE only when the new fact carries richer information — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Zep: episodes stored non-lossily with bidirectional links to derived facts (provenance); contradiction → set t_invalid, keep old edge; fixed Cypher templates for writes — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Mem0g likewise marks conflicting relations invalid instead of deleting, to support temporal questions — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- A-MEM lets new notes rewrite older notes' context/tags (risk: drift of trusted memories from new input) — [A-MEM, 2025](https://arxiv.org/abs/2502.12110)
- Letta sleep-time agents consolidate memory asynchronously in the background; effectiveness tracks query predictability — [Lin et al., 2025](https://arxiv.org/html/2504.13171v1); [Letta docs](https://docs.letta.com/guides/agents/architectures/sleeptime/index.md)
- EMem argues against lossy compression: keep self-contained event statements rather than summaries or bare triples — [Zhou & Han, 2025](https://arxiv.org/abs/2511.17208v2)
- MemPoison (cited in MemoryDojo) shows write-time filters can admit records that become harmful later — [MemoryDojo, 2026](https://arxiv.org/pdf/2611.09721)

### Inferences
- The inbox → trusted filer split maps cleanly onto the proven episode → fact pipeline, and adds something the papers lack: a privilege boundary (untrusted writer cannot touch derived memory). This is stronger than any surveyed system's default, where the same agent both reads input and writes memory.
- Gemini-as-filer is effectively a human-supervised consolidation pass (the user is present in the Gemini app), which is a light form of HITL approval; the papers offer no measured design for this, so it is speculative but low-risk.
- Keep captures after filing (mark `filed`, link `PRODUCED`) rather than deleting: it is the provenance trail and the replay source if a filing was wrong.

### Gaps
- No peer-reviewed study of human approval queues for agent memory was found.
- No published measurement of dedup precision/recall for small personal graphs.

## 4. Retrieval during live conversation: latency budgets and entity-based prefetch

### Takeaway
Published memory search latencies are 0.15–0.8 s p95 for Mem0/Zep-class systems, with end-to-end 1.4–2.9 s p95; LangMem-style LLM-in-the-loop retrieval (tens of seconds) is unusable for voice. Pre-computation (sleep-time) and pre-assembled context beat per-turn graph agent loops.

### Cited Findings
- p95 search: Mem0 0.200 s, Mem0g 0.657 s, Zep 0.778 s, A-Mem 1.485 s, LangMem 59.82 s; p95 total incl. answer: Mem0 1.44 s, Mem0g 2.59 s, Zep 2.93 s, full-context 17.1 s — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Zep LongMemEval end-to-end 2.58 s (gpt-4o) vs 28.9 s full context, measured from a laptop to AWS us-west-2 (network included) — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Graphiti hybrid search runs without LLM calls at query time ("typically sub-second") — [Graphiti GitHub](https://github.com/getzep/graphiti)
- Sleep-time compute: ~5x less test-time compute at equal accuracy when queries are predictable — [Lin et al., 2025](https://arxiv.org/html/2504.13171v1)

### Inferences
- For a phone voice loop, keep query-time retrieval LLM-free: one embedding call + one Cypher round trip (hybrid + 1–2 hop expansion) ≈ a few hundred ms to Aura, well inside a voice turn. Avoid letting the thinking model issue many sequential Cypher queries mid-answer.
- Entity prefetch: when the transcript mentions a known entity/alias (string match against a small cached alias list on the phone), fire the graph fetch for that entity's 1-hop neighbourhood immediately, before the model finishes thinking. No paper measures this exactly; it follows from the latency numbers above (speculative but cheap).
- A nightly/idle "working set" (top active Projects/Areas, upcoming dates, recent filings) pre-assembled into a compact text block is the sleep-time idea applied to this design.

### Gaps
- No published latency figures for Aura Free specifically, nor for Gemini/mobile-side embedding calls.

## 5. Risks: memory poisoning, stale facts, hallucinated memories

### Takeaway
Memory poisoning is real and well-demonstrated: query-only injection reaches ~98% injection success in controlled settings, and prompt-injection defenses do not cover it. Privilege separation on writes, provenance, and invalidate-not-delete are the structural mitigations; content filters alone are documented as insufficient.

### Cited Findings
- MINJA (Mar 2025, ICLR 2026): attacker with query-only access injects malicious memory records — 98.2% injection success, 76.8% attack success; follow-up notes these are idealized settings (minimal initial memory, fixed retrieval) — [MINJA](https://arxiv.org/abs/2503.03704); [EHR follow-up, 2026](https://arxiv.org/html/2601.05504)
- Systematic study (Jun 2026, ICML 2026): 4 write channels, 9 structural vulnerabilities, 6 attack classes; agents that write/retrieve more aggressively are more exploitable; prompt-injection defenses don't fully cover memory poisoning; releases MPBench — [Dash et al., 2026](https://arxiv.org/abs/2606.04329)
- MemoryDojo (Nov 2026) benchmark for poisoning via memory; cites MemPoison: write-time filters admit records that turn harmful later — [MemoryDojo, 2026](https://arxiv.org/pdf/2611.09721)
- Long-term memory security survey: most work covers single sessions, not cross-session persistence; proposes governance framework — [arXiv 2604.16548, 2026](https://www.alphaxiv.org/abs/2604.16548.md)
- AgentPoison (2024) backdoors agent memory/RAG stores via a few poisoned entries — [Chen et al., 2024](https://arxiv.org/abs/2407.12784) (not re-fetched)
- Graphiti MCP server has no prompt-injection protection — [Graphiti GitHub](https://github.com/getzep/graphiti)
- Stale facts: bi-temporal invalidation exists precisely for this; Zep improves most on temporal reasoning and knowledge-update questions — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)
- Hallucinated memories: LoCoMo's own answer key reportedly contains hallucinated facts (6.4% errors) — LLM-extracted memory is error-prone even in curated datasets — [Penfield audit, 2026](https://dev.to/penfieldlabs/we-audited-locomo-64-of-the-answer-key-is-wrong-and-the-judge-accepts-up-to-63-of-intentionally-33lg)
- Zep/Graphiti avoid LLM-generated Cypher for writes to reduce hallucinated structure — [Zep paper, 2025](https://arxiv.org/html/2501.13956v1)

### Inferences
- The design's main poisoning surface is capture text: anything the phone hears/reads (notifications, web pages, other people speaking) can carry instructions that the trusted filer then acts on with write rights. The filer must treat capture text as data and must never execute instructions inside it; this is exactly MINJA's channel.
- The read-only phone model is the right call: it removes the "aggressive write" risk factor identified by Dash et al.
- Provenance links make poisoning recoverable: one bad capture → find and invalidate every memory it produced.

### Gaps
- No benchmark combining knowledge-graph memory with poisoning was found; MemoryDojo/MPBench detail not read in full.

## 6. Proven vs speculative; and ranked recommendations for this design

### Takeaway
Proven (published, measured): extract→compare→add/update/invalidate loops; bi-temporal invalidate-not-delete; hybrid vector+BM25+hop retrieval inside Neo4j; LLM-free query-time retrieval for sub-second latency; query-only memory poisoning as a real threat. Speculative/under-evidenced: HITL approval queues, entity prefetch for voice, community summaries for personal-scale graphs, any vendor's headline benchmark lead.

### Cited Findings
- Graph adds ~2% over flat memory at higher latency/tokens — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1)
- Full-context still beat memory systems on LOCOMO; benchmark validity contested — [Mem0 paper, 2025](https://arxiv.org/html/2504.19413v1); [Penfield audit, 2026](https://dev.to/penfieldlabs/we-audited-locomo-64-of-the-answer-key-is-wrong-and-the-judge-accepts-up-to-63-of-intentionally-33lg)
- Aura Free caps: 200k nodes / 400k rels / 1 GB; deleted after 30 days inactive — [Neo4j quotas](https://neo4j.com/docs/aura/quotas-and-limits/); [Aura FAQ](https://neo4j.com/cloud/platform/aura-graph-database/faq/)

### Inferences — recommendations ranked by impact (one user, phone, Aura Free)
1. **Keep the write privilege split and make the filer injection-safe.** Phone = append-only `Capture` in inbox; filer treats capture text strictly as data; filer writes only through fixed Cypher templates (Zep's practice), never free-form LLM Cypher. Highest impact: blocks the MINJA channel and hallucinated structure.
2. **Provenance on every derived node/edge** (`(:Capture)-[:PRODUCED]->(memory)`, keep captures after filing, mark `filed`). Enables audit, "why do you think that?", and one-shot rollback of a poisoned or mis-filed capture.
3. **Invalidate, don't delete: add `valid_from` / `valid_to` (world time) and `recorded_at` / `retired_at` (system time) to facts that can change** (appointments, habits, preferences, statuses). Phone queries filter `valid_to IS NULL` by default. Directly addresses stale facts; proven in Zep/Mem0g.
4. **Hybrid retrieval in one Cypher call:** vector index + full-text index on a short `summary`/`aliases` field of filed nodes, fuse by RRF, expand 1–2 hops (PARA parent, linked people/dates). Embeddings written by the filer with a single fixed model. Solves "my back → physio".
5. **Filer dedup step (Mem0 loop):** before creating a node, retrieve top-k similar by vector + full-text and decide ADD / UPDATE / LINK / NOOP. Keeps node counts low (Aura Free cap) and the graph clean.
6. **LLM-free query path on the phone + precomputed working set:** one embedding + one Cypher per turn; refresh a compact "current context" block (active Projects/Areas, upcoming dated items, recent filings) at idle/filing time (sleep-time idea). Keeps voice latency sub-second.
7. **Entity/alias prefetch:** cache entity names + aliases on the phone; on a match in the live transcript, prefetch that node's neighbourhood. Cheap; unmeasured in literature.
8. **Lean graph, no Zep-style duplication or GraphRAG communities:** store events as self-contained statements (EMem) rather than many tiny triples; skip community summaries at personal scale (PARA Areas already play that role). Protects the 200k/400k caps.
9. **Own tiny eval set (20–50 real questions with expected nodes)** instead of trusting LoCoMo/LongMemEval numbers; re-run after prompt/skill changes.
10. **Operational:** regular export/backup of the single Aura Free instance and a scheduled light read/write so it is never idle 30 days.

### Gaps
- No evidence found on how well Gemini-app skills follow fixed write templates under adversarial capture text; needs project-level testing.
- Aura Free pause behaviour (short-inactivity pause vs 30-day deletion) and vector index availability on Free were not confirmed from primary docs in this session.
