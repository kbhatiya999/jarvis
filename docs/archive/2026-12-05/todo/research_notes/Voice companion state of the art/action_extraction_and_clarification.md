# Extracting, verifying and clarifying actions from long spoken monologues (2023–2026)

Context: Gemini Flash follows a 10–20 minute live transcript, keeps running notes, drafts proposed changes (reschedule, complete, add reminder, note) each with a guessed target node from the knowledge graph, reads the list back to the user every time, and a separate trusted assistant applies the changes later. Researched 2026-11-30. Some 2026 arXiv papers were read only as abstracts or excerpts; this is marked where it applies.

## 1. Action-item extraction from meetings and conversations: methods, accuracy, recall on long transcripts, "lost in the middle"

### Takeaway
No public LLM-era benchmark reports action-item *recall* against a gold list on long transcripts. The closest evidence comes from long-context studies, and it is clear: models miss material in the middle of long inputs, and they degrade sharply well before their advertised context length. A 10–20 minute monologue (roughly 1.5–3.5K words, about 2–5K tokens) is short enough to sit inside the "safe" zone, but only if the input is clean.

### Cited Findings
- Pre-LLM baseline: Liu et al. (2023) built a Chinese meeting corpus with action-item labels. They report positive-class F1 because positives are sparse. The AMI corpus has only 381 action items across 101 annotated meetings, so action items are rare events in talk. Models: BERT/StructBERT/Longformer, with StructBERT +3.08 positive F1 over BERT — [Liu et al., arXiv 2303.16763, 2023](https://arxiv.org/abs/2303.16763)
- Amazon's Nova evaluation of action-item extraction on 30 QMSum meetings reports only *faithfulness*, judged by an LLM (Nova Premier 0.83, Nova Pro 0.80). It does not report recall, so it says nothing about missed items — [AWS ML blog, 2025](https://aws.amazon.com/blogs/machine-learning/meeting-summarization-and-action-item-extraction-with-amazon-nova)
- A radiology IT study ran GPT-4 Turbo on transcripts of 16 group meetings and measured attendee-rated usefulness and accuracy, not recall against gold — [Mervak et al., SIIM 2024](https://siim.org/wp-content/uploads/2024/08/Large-Language-Models-Create-Useful_Mervak.pdf)
- Golia & Kalita used action-item extraction to improve AMI meeting summaries. They report BERTScore gains, not extraction recall — [arXiv 2312.17581, 2023/2024](https://arxiv.org/abs/2312.17581v2)
- Practitioner anecdote, not a controlled benchmark: extracting from a *summary* instead of the transcript dropped action-item recall to 71% — [KodeKloud blog](https://kodekloud.com/blog/extract-action-items-meeting-transcript/)
- "Lost in the middle": performance is highest when the relevant information sits at the start or end of the context, and drops significantly in the middle (a U-shaped curve) on multi-document QA and key-value retrieval — [Liu et al., TACL 2024 / arXiv 2307.03172 2023](https://aclanthology.org/2024.tacl-1.9/)
- The same U-shaped position bias holds for **summarization** (6 LLMs, 10 datasets, the MiddleSum benchmark). The authors test hierarchical and incremental summarization as mitigations — [Ravaut et al., ACL 2024](https://aclanthology.org/2024.acl-long.153)
- NoLiMa (questions without literal overlap with the "needle"): 11 of 13 models fall to half their short-context score by 32K tokens. GPT-4o drops from 99.3% to 69.7%, and its "effective length" (85% of base score) is only 8K despite a 128K window. Reasoning/CoT models also struggle — [Modarressi et al., ICML 2025 / arXiv 2502.05167](https://arxiv.org/abs/2502.05167)

### Inferences
- Rambling speech refers to things indirectly ("that thing with Priya", "the dentist bit"). That is NoLiMa's no-literal-match condition, the hard case. Expect worse recall than needle-in-a-haystack scores suggest.
- At 2–5K tokens, a 20-minute transcript sits below NoLiMa's 8K effective-length cliff. The bigger risk is the *prompt* around it: the knowledge-graph context, the skill text and the running notes can push the total past 8–16K. Keep the extraction prompt lean.
- Items mentioned once in passing in the middle of a monologue are the most likely misses.

### Gaps
- No published recall figures were found for LLM action-item extraction on long transcripts, for Gemini Flash or anyone else. A small home-made gold set (5–10 of the user's own recorded rambles, hand-labelled) is the only way to measure recall for this design.
- An EMNLP 2024 paper titled "Summaries, highlights, and action items" appeared only as a citation and could not be checked.

## 2. Running notes / incremental summarisation vs one-shot extraction at the end; chunking

### Takeaway
The evidence leans toward incremental, structured notes plus a final pass over the whole transcript, rather than either alone. Incremental summaries beat one long-context pass on recall in LoCoMo, and incremental/hierarchical methods are the standard mitigation for position bias. But summaries alone lose detail, so the final pass must also see the raw transcript, not just the notes.

### Cited Findings
- LoCoMo event summarization (incremental per-session summaries): GPT-3.5-turbo with incremental summarization reached recall 46.5 / F1 45.9. The **long-context** GPT-3.5-turbo-16K got recall 37.8 / F1 39.9, i.e. 8.7 recall points *lower* with the bigger context — [Maharana et al., LoCoMo, arXiv 2402.17753, 2024](https://arxiv.org/html/2402.17753)
- LoCoMo QA: retrieving top-5 extracted "observations" (assertive facts) gave 41.4 F1, against 31.7 for top-5 raw dialogue turns and 32.5 for session summaries. Retrieving more observations (top-10/25) *lowered* F1 because of noise. In long contexts, adversarial-question accuracy collapsed from 13.1 at 4K to 2.1 at 16K, with models "easily misled into generating hallucinations" — [LoCoMo, 2024](https://arxiv.org/html/2402.17753)
- Structured incremental updating (JSON-like knowledge representations) improved summarization by 40% and 14% on two datasets over unstructured approaches — [Findings of EMNLP 2024, pp. 3830–3842](https://aclanthology.org/2024.findings-emnlp.220.pdf) (seen only as a snippet)
- Recursively summarizing (memory = f(previous memory, new context)) improves long-dialogue consistency — [Wang et al., arXiv 2308.15022, 2023](https://arxiv.org/pdf/2308.15022)
- ProMem argues "one-off extraction" loses information. It extracts memory types separately, then checks for missing information and verifies suspicious facts against the original dialogue — [arXiv 2601.04463, 2026](https://arxiv.org/pdf/2601.04463) (abstract-level only)
- Incremental and hierarchical summarization are tested as mitigations for middle-position bias — [Ravaut et al., ACL 2024](https://aclanthology.org/2024.acl-long.153)
- An incremental summarization paper trained with RL ("MaxIM") exists — [arXiv 2611.12825, 2026](https://arxiv.org/pdf/2611.12825) (not read; title only)

### Inferences
- Recommended shape: (a) **running structured notes** updated every chunk (about 60–120 s, or at a pause), each entry carrying a transcript timestamp or span; then (b) a **final sweep over the raw transcript**, chunk by chunk, asking "anything actionable here that is not already in the list?", which turns the end-of-talk pass into a recall check rather than a fresh extraction.
- Chunk-wise sweeps put every chunk at the "start" of a short prompt, which avoids the middle-position penalty by construction.
- Notes should be typed (action / fact / feeling / open question). That mirrors LoCoMo's finding that typed observations retrieve better than summaries or raw turns.

### Gaps
- No direct head-to-head study was found of streaming notes vs end-of-talk extraction for *action items* on 10–20 minute monologues. The evidence is from neighbouring tasks (event summarization, memory QA).

## 3. Self-verification, grounding each item to a transcript span, preventing invented actions, resolving vague references

### Takeaway
Verification passes do remove invented items, but they also remove some true ones. Chain-of-Verification more than doubled list precision but cut correct entities by about a third. Verify each item *independently*, with open (not yes/no) questions, against its quoted span. Treat "verification failed" as "ask or flag", not "silently delete", because in this design recall matters as much as precision.

### Cited Findings
- CoVe (draft → plan verification questions → answer them → revise): Wikidata list precision 0.17 → 0.36 (Llama 65B). Hallucinated entities per answer fell 2.95 → 0.68, but **correct entities also fell 0.59 → 0.38**. MultiSpanQA F1 0.39 → 0.48. Longform FactScore 55.9 → 71.4 (factor+revise) — [Dhuliawala et al., Meta, arXiv 2309.11495 2023 / ACL Findings 2024](https://aclanthology.org/2024.findings-acl.212)
- CoVe: the **factored** variant (each verification question answered in a separate prompt that does not see the draft) consistently beats the joint variant (FactScore 60.8 → 63.7). Verifying while looking at the draft tends to *repeat its hallucinations* — [CoVe, 2023/2024](https://arxiv.org/abs/2309.11495)
- CoVe: only ~17% of baseline list entities were correct, yet ~70% of individual verification questions were answered correctly. Short, focused checks are far more accurate than long generations — [CoVe](https://arxiv.org/abs/2309.11495)
- CoVe: **open verification questions beat yes/no questions**. Models "tend to agree with facts in a yes/no question format whether they are right or wrong." LLM-generated questions beat templated "Does X answer the question" — [CoVe](https://arxiv.org/abs/2309.11495)
- CoVe: instruction tuning and plain chain-of-thought did *not* reduce hallucination on these tasks — [CoVe](https://arxiv.org/abs/2309.11495)
- Sentence-level citations: LongCite trains models to answer with sentence-level citations into contexts up to 128K tokens. Citation-aware training also improved answer correctness. The authors report beating GPT-4o on LongBench-Cite, and say current LLMs "have considerable room for improvement" in citation quality — [Zhang et al., arXiv 2409.02897 2024 / ACL Findings 2025](https://aclanthology.org/2025.findings-acl.264)
- Faithfulness (is each item supported by the transcript?) is the metric production systems actually report, e.g. Nova 0.80–0.83 judged by an LLM — [AWS, 2025](https://aws.amazon.com/blogs/machine-learning/meeting-summarization-and-action-item-extraction-with-amazon-nova)
- Ambiguous reference resolution as a clarification problem: a policy should ask only when the answer narrows the candidate set (candidate referents given to the policy) — [Khebour & Krishnaswamy, arXiv 2611.05517, Nov 2026](https://arxiv.org/html/2611.05517)

### Inferences
- **Grounding as a hard gate:** each proposed change should carry a verbatim quote (or timestamp range) from the transcript. An item without a quote that resolves to the transcript is, by construction, possibly invented. This is cheap to check in code (fuzzy substring match), with no model needed.
- **Factored verification per item:** for each item, a separate small call with just the quote, the proposed change and the candidate node, asking open questions ("What exactly does the user want done? To which thing? By when?"). Then compare its answer with the proposal. Avoid "Is this correct? yes/no".
- **Do not let verification silently drop items.** CoVe's lost positives (0.59 → 0.38) are the failure that matters most here. Route a failed or uncertain item into the read-back as "I'm not sure about this one" instead of deleting it.
- **Entity resolution:** for "the dentist thing", retrieve the top-k candidate nodes (lexical + embedding search on the graph), let the model pick one with a stated reason, and keep the runner-up. If the top two are close, or nothing matches, that is a clarification trigger (see section 5), not a guess. No 2023–2026 paper was found that measures this specifically on personal knowledge graphs.
- Self-consistency (sample the extraction 2–3 times and keep items that appear in several samples, or take the union for recall) is a plausible add-on. No action-extraction study was found to measure it, so it is speculative here. Taking the union raises recall but invites duplicates; taking the intersection raises precision but lowers recall.

### Gaps
- No study was found that measures entity linking of vague spoken references against a *personal* knowledge base.
- No study was found that measures CoVe-style verification specifically on action-item lists from speech.
- Self-consistency for extraction recall: no source found in scope.

## 4. Read-back / confirmation patterns in voice UX and their effect on errors

### Takeaway
The big platforms agree on a tiered rule. Implicit confirmation (restate the details while moving on) is the default. Explicit confirmation is for costly or irreversible actions. Users must be able to correct in one breath ("no, Thursday"). No published quantitative effect sizes from Google or Amazon were found.

### Cited Findings
- Google's tiers: implicit parameter confirmation "most of the time"; implicit action confirmation is common; no confirmation for simple high-confidence input (yes/no); **explicit confirmation is rare**, "only when the cost of misunderstanding the user is high" (names, addresses, messages sent for the user, deleting data, transactions) — [Google Assistant conversation design: Confirmations](https://developers.google.com/assistant/conversation-design/confirmations?hl=en)
- Google: rather than asking yes/no, let users change any parameter. Corrections should be possible in one step ("no" + the fix), and the design should give users the chance to change things even when nothing was wrong — [Google, Confirmations](https://developers.google.com/assistant/conversation-design/confirmations?hl=en)
- Google design team: implicit confirmations make a design "forgiving" by surfacing recognition errors. Many explicit confirmations make the dialog feel slow — [Google Design, "You Can Say That Again"](https://medium.com/google-design/you-can-say-that-again-the-role-of-repetition-in-conversation-design-55937ef0f0ba)
- Amazon Alexa: explicit confirmation "adds an additional step in the conversation but protects against high-consequence failures such as monetary impact, data or game progress lost". Prefer implicit or contextual confirmation otherwise — [Alexa Haus: Be trustworthy](https://developer.amazon.com/en-US/alexa/alexa-haus/design-principles/be-trustworthy); definitions in the [Alexa glossary](https://developer.amazon.com/en-US/alexa/alexa-haus/glossary)
- Third-party UX guidance suggests choosing the confirmation strategy by speech-recognition confidence. This is opinion, not Amazon or Google docs — [uxdesign.cc](https://uxdesign.cc/tips-on-designing-conversations-for-voice-interfaces-d4084178cfd2)

### Inferences
- Reading back the *whole* list every time is a heavy explicit pattern. With 10+ items it will be long and tiring by voice. Better: read back **grouped and short** (counts per type, then only the items that changed since the last read-back or are flagged uncertain), and show the full list on screen. Explicit spoken confirmation is worth it for destructive changes (complete, delete, move a deadline earlier) and uncertain targets.
- Because a trusted assistant applies the changes *later*, the changes can be reversed. That lowers the cost of a wrong item and argues for implicit confirmation of most items, with an easy "no, …" correction.

### Gaps
- No published measurements were found (2023–2026) of how much read-back reduces errors in voice assistants, nor of user fatigue with long read-backs. The platform guidance is design advice, not experimental results.

## 5. Clarifying questions under uncertainty: when to ask, and the cost of over-asking

### Takeaway
Off-the-shelf LLMs are poor at deciding *when* to ask. They ask on clear inputs and stay silent on ambiguous ones, sometimes doing worse than never asking. What works is a rule: ask only when the answer would change the action (narrow the candidates or flip the decision), weighed against a per-question cost and a budget. Uncertainty estimated by sampling likely intents roughly doubles the value of a limited clarification budget.

### Cited Findings
- CLAMBER (about 12K examples, ambiguity taxonomy): current LLMs have "limited practical utility" at identifying and clarifying ambiguous queries. CoT and few-shot prompting help only marginally and **may cause overconfidence**. The models generate poor clarifying questions — [Zhang et al., ACL 2024](https://aclanthology.org/2024.acl-long.578)
- Clarify When Necessary (IntentSim, entropy over simulated user intents): when clarification is allowed on only 10% of examples, it **doubles the gains** over choosing examples at random, and beats other uncertainty estimators. Tested on QA, MT and NLI — [Zhang & Choi, arXiv 2311.09469 2023 / Findings of NAACL 2025](https://aclanthology.org/2025.findings-naacl.306)
- Strategic clarification (SIMMC 2.1 reference game, each question costs 0.1, at most 3 questions): an untrained instruct model asked on **51.9% of unambiguous** episodes yet left **73.9% of ambiguous** episodes unasked. Its reward (0.486) was *below* never asking (0.584). "Ask once then answer" gave accuracy 0.892 but asked every time. A trained chooser over a belief about the remaining candidates (BACE) reached reward 0.940. The authors: "the instruct model can't tell when a question is needed." Limitations: text only, a scripted perfect user, candidates given — [Khebour & Krishnaswamy, arXiv 2611.05517, Nov 2026](https://arxiv.org/html/2611.05517)
- Training on preference data that only looks at prior context can push models to **over-ask on unambiguous inputs**. Simulating future turns teaches models to answer directly when clarification isn't needed — [arXiv 2410.13788, ICLR 2025](https://arxiv.org/pdf/2410.13788) (excerpt only)
- "Ask-when-Needed" prompting improved tool use under unclear instructions, at extra cost for some models — [Learning to Ask, arXiv 2409.00557, 2024](https://arxiv.org/html/2409.00557v3)
- QuestBench: strong models find missing information in simple algebra but struggle with logic and planning — [arXiv 2503.22674, 2025](https://arxiv.org/pdf/2503.22674) (excerpt only)
- AskBench penalizes both answering too early and questions that target no missing item — [arXiv 2602.11199, 2026](https://arxiv.org/pdf/2602.11199v1) (excerpt only)
- Decision-theoretic framing: defer or ask when expected loss from acting exceeds the cost of asking; ask when expected information gain exceeds the interaction cost — [UQ for LLM agents survey, arXiv 2609.07395, 2026](https://arxiv.org/pdf/2609.07395) (excerpt only); see also [Act or Clarify?, arXiv 2602.02843, 2026](https://arxiv.org/pdf/2602.02843) (title/excerpt only)

### Inferences
- Do **not** rely on the model's own "should I ask?" judgment in free form. That is exactly the behaviour shown to misfire (asking on clear cases, staying silent on ambiguous ones). Instead, compute ask-triggers from structure:
  1. the target node is unresolved, or the top two candidates are close;
  2. a required slot is missing for the change type (a reschedule with no new time; a reminder with no time);
  3. the item's quote conflicts with a later quote (the user changed their mind);
  4. factored verification disagrees with the proposal;
  5. the change is destructive or hard to undo.
- **Batch questions to the end or to natural pauses.** Never interrupt the monologue. Cap at about 3 questions per session (the reference-game setup also caps at 3), ranked by how much each answer changes the list. Everything else goes into the read-back as "best guess, flagged".
- Ask questions as **choices** ("the dentist on the 4th or the eye test on the 6th?"), since the candidates are known. That is cheaper for the user than open questions and matches the candidate-narrowing framing.
- An IntentSim-like signal is cheap: sample 3 extractions of an uncertain item. If they disagree on target or time, that item is a clarification candidate.

### Gaps
- No study was found of clarification by **voice**, with **real** users, on **personal tasks**. All the quantitative results are text, scripted users, or NLP benchmarks.
- No data was found on the user-side cost of over-asking (annoyance or drop-off) in voice assistants.

## 6. What is proven vs speculative, and ranked recommendations for this design

### Takeaway
Proven: long-context position bias and early degradation; incremental or structured processing beating one long pass on recall in neighbouring tasks; factored, open-question verification cutting hallucinations while costing some recall; untrained LLMs misjudging when to ask; platform guidance that explicit confirmation is for high-cost actions only. Speculative: everything specific to 10–20 minute spoken personal monologues, Gemini Flash's own recall, entity linking against a personal graph, and the effect of read-back on errors. None of it has been measured publicly.

### Cited Findings
- Position bias and degradation: [Liu et al., TACL 2024](https://aclanthology.org/2024.tacl-1.9/); [Ravaut et al., ACL 2024](https://aclanthology.org/2024.acl-long.153); [NoLiMa, ICML 2025](https://arxiv.org/abs/2502.05167)
- Incremental beats long-context on recall (event summarization): [LoCoMo, 2024](https://arxiv.org/html/2402.17753)
- Factored verification: precision up, positives down: [CoVe, 2023/2024](https://arxiv.org/abs/2309.11495)
- LLMs misjudge when to ask; a structured, budgeted policy wins: [CLAMBER 2024](https://aclanthology.org/2024.acl-long.578); [Clarify When Necessary 2025](https://aclanthology.org/2025.findings-naacl.306); [arXiv 2611.05517, 2026](https://arxiv.org/html/2611.05517)
- Confirmation tiers: [Google](https://developers.google.com/assistant/conversation-design/confirmations?hl=en); [Alexa Haus](https://developer.amazon.com/en-US/alexa/alexa-haus/design-principles/be-trustworthy)

### Inferences — recommendations ranked by impact (one user, phone, Gemini Flash)
1. **Every proposed change carries a verbatim transcript quote/timestamp, checked in code.** No quote that resolves to the transcript means the item is shown as "unsupported", never applied silently. This is the cheapest, strongest guard against invented actions (grounding; CoVe; LongCite).
2. **Two-pass extraction: running typed notes during the talk, plus a chunk-by-chunk recall sweep of the raw transcript at the end** ("what in this 2-minute chunk is actionable and not yet listed?"). This targets missed items in the middle and avoids relying on summaries alone (LoCoMo; Ravaut; the 71% anecdote).
3. **Keep the extraction prompt small.** Transcript chunk + current list + top-k candidate nodes only, not the whole graph or the whole skill. Stay well under about 8K tokens per call (NoLiMa effective length; LoCoMo hallucinations growing with context).
4. **Factored per-item verification with open questions, routed to "flag", not "delete".** One small call per uncertain item that does not see the draft list; disagreements become flags or clarification candidates (CoVe factored > joint; yes/no questions invite agreement; verification cuts true items too).
5. **Entity resolution with an explicit candidate list and margin.** Retrieve the top-3 nodes for each vague reference and store the chosen one plus the runner-up. A low margin or no match triggers a choice-style question (2611.05517 candidate narrowing). Unmeasured for personal graphs, so log the outcomes and check them.
6. **Rule-based ask triggers, batched at pauses or at the end, capped at about 3, phrased as choices.** Triggers: unresolved or close target, missing required slot, self-contradiction, destructive change. Do not let the model decide freely when to ask (CLAMBER; 2611.05517 natural behaviour is worse than never asking; IntentSim doubles value under a 10% budget).
7. **Tiered read-back, not the full list every time.** Spoken: counts, plus only new, changed or flagged items. Full list on screen. Explicit spoken confirmation only for destructive or uncertain items. One-breath correction ("no, Thursday") (Google/Alexa confirmation tiers). Since a trusted assistant applies the changes later and they can be reversed, implicit confirmation is enough for the rest.
8. **Build a tiny personal eval set.** 5–10 of the user's real rambles, hand-labelled with gold changes. Measure recall, precision and wrong-target rate per pipeline change. Nothing public measures this task, so this is the only way to know whether steps 2–6 help (gap in all sections).
9. *Optional, speculative:* sample the end-of-talk sweep 2–3 times and take the union for recall, deduplicated by quote span. Use disagreement between samples as an uncertainty signal for step 6 (IntentSim-like; no direct evidence for action extraction).

### Gaps
- No public benchmark for spoken personal-task extraction; no Gemini Flash-specific recall data; no measured effect of read-back on error rates; no voice-based study of clarification with real users. All rankings above rest on transfer from neighbouring tasks and should be checked with the personal eval set (recommendation 8).
