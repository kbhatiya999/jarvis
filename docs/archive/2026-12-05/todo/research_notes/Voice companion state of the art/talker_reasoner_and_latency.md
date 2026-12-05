# Talker–Reasoner (fast/slow) voice agents, anticipatory processing and full-duplex voice (2024–2026)

Scope: how voice agents split a fast conversational model from a slow reasoning model, how the slow side steers the fast side, how latency is hidden, and what the Gemini Live / OpenAI Realtime platforms actually let a client do. Researched 2026-11-30. Most 2026 arXiv items were read at abstract level only (noted where so). Platform facts come from the vendor docs as served today.

## 1. Talker–Reasoner and other dual-process voice agents: what they do, results, limits

### Takeaway
The dual-process split is now a common research pattern (DeepMind Talker–Reasoner 2024, ConvFill 2025, VoiceAgentRAG 2026, SALMONN-duo 2026). The best measured evidence is that a fast talker that works in a slow reasoner's streamed knowledge gets near-frontier accuracy at millisecond time-to-first-response, and users rate it as more responsive. Most results come from small user studies or benchmarks. None tests a 10–20 minute companion talk.

### Cited Findings
- **Talker–Reasoner (Google DeepMind, Oct 2024, NeurIPS 2024 workshop).** Christakopoulou, Mourad, Matarić. A fast "Talker" (System 1) handles the conversation. A slow "Reasoner" (System 2) does multi-step planning, tool calls and belief formation. — [arXiv 2410.08328](https://arxiv.org/abs/2410.08328)
- In Talker–Reasoner the Reasoner writes structured beliefs (a user model) to memory and the Talker reads them. The Talker can keep talking with possibly stale beliefs while the Reasoner works, or wait for it when a question needs deep reasoning. — [VentureBeat summary](https://venturebeat.com/ai/deepminds-talker-reasoner-framework-brings-system-2-thinking-to-ai-agents); [arXiv PDF](https://arxiv.org/pdf/2410.08328)
- Talker–Reasoner's testbed was a **sleep-coaching agent**, close to the "coach" use case here. The claimed benefits are modularity and lower latency, shown qualitatively rather than with a large quantitative evaluation. — [NeurIPS 2024 page](https://nips.cc/virtual/2024/100894)
- Limits stated by the authors: the Reasoner may need to override the Talker in some cases (when to wait and when to talk is left open), and the agent has no beliefs about beliefs or world models. Both are future work. — [arXiv HTML](https://arxiv.org/html/2410.08328v1)
- **ConvFill / "Thinking While Speaking" (Nov 2025, rev. Jul 2026).** Srinivas, Englhardt, Iyer, Patel (UW). A small on-device "talker" (135M–1.7B SLMs) answers at once and works the larger reasoner's streamed knowledge into its replies ("conversational infill"). It was trained on 290,571 synthetic examples. Results: millisecond time-to-first-response, accuracy within 6.3% of the frontier reasoner. In a live study (n=18, Apple M2) users ranked it on par with frontier models overall, preferred it for retrieval-heavy tasks, and rated it significantly more responsive. — [arXiv 2511.07397](https://arxiv.org/abs/2511.07397)
- **VoiceAgentRAG (Salesforce AI Research, Mar 2026).** A background "Slow Thinker" watches the talk, predicts likely follow-up topics with an LLM, and prefetches document chunks into a FAISS semantic cache. A "Fast Talker" answers from the cache and skips the vector DB on a hit. The abstract claims only "sub-millisecond" cache access; end-to-end latency and hit-rate numbers are not in the abstract. — [arXiv 2603.02206](https://arxiv.org/abs/2603.02206)
- **SALMONN-duo (Sep 2026).** An always-on full-duplex speech LLM (System 1) plus an asynchronous slow LLM agent (System 2). System 1 *learns when to answer directly versus delegate*, stays responsive while the backend runs, and works returned info into the dialogue "without exposing tool traces". Training is knowledge-boundary-aware to avoid unnecessary delegation, with cost-aware RL on the delegation rate. The abstract reports gains on knowledge-intensive and multi-hop spoken QA and on a custom τ-Voice benchmark, but no numbers. Search snippets say the ~2 s backend latency was *simulated*. — [arXiv 2609.34247](https://arxiv.org/abs/2609.34247)
- **Context Spanning (Sep 2026, ICASSP 2027 submission).** Injects retrieved text from an external LLM backend into a full-duplex speech model by real-time chunked prefill within the frame budget. Raw text is passed unchanged to avoid the information loss of compressed latent hand-offs. Claims strong Full-Duplex-bench and QA results, but no numbers in the abstract. — [arXiv 2609.33443](https://arxiv.org/abs/2609.33443)
- **Moshi-CoT** (text reasoning in Moshi's inner-monologue stream, "thinking while listening") and **Moshi-RAG** (asynchronous knowledge retrieval for full-duplex models, listed for ICML 2026) put the same split inside a single duplex model. Seen only as references in search results; I did not read them. — [search result: backchannel paper reference list](https://arxiv.org/pdf/2609.29418)
- **AsyncVoice Agent (Oct 2025).** Streams a spoken explanation of an LLM's ongoing reasoning and plan, with sub-100 ms interruption handling claimed. — [arXiv 2510.16156](https://arxiv.org/abs/2510.16156)
- **Counter-evidence: the voice reasoning gap (Sep 2025).** The fastest voice systems plateau at low reasoning accuracy. A cascade that separates reasoning from narration helps but still trails text-mode performance. — [arXiv 2509.26542](https://arxiv.org/html/2509.26542)

### Inferences
- The proven part of the pattern is "fast talker plus streamed knowledge from a slow reasoner": ConvFill measured a near-frontier accuracy gap and better perceived responsiveness. "The fast model learns when to delegate" (SALMONN-duo) is promising but needs training the fast model, which is impossible with a hosted Gemini Live model. Delegation therefore has to be driven by the prompt plus tools, or by the reasoner pushing proactively.
- Talker–Reasoner's "Reasoner writes beliefs to memory, Talker reads them" maps directly to the design under consideration: Flash keeps running notes, and the Live model reads them as injected context.
- The open problem every paper names is arbitration: when the talker should wait for the reasoner, and when the reasoner should override something the talker already said.

### Gaps
- I found no published production post-mortem (Google, OpenAI, Sesame and others) describing a talker/reasoner split with measured user outcomes over long sessions.
- I could not get the numeric results of VoiceAgentRAG (cache hit rate, latency), SALMONN-duo or Context Spanning. Only the abstracts were reachable within budget.

## 2. Mechanisms for the slow model to steer the fast one (platform support)

### Takeaway
Gemini Live now has a near-native "whisper" channel. Asynchronous (`NON_BLOCKING`) function calls take a `FunctionResponse` scheduling of `SILENT` (the model absorbs the result and uses it later), `WHEN_IDLE` (it mentions the result after its current utterance) or `INTERRUPT`. `send_client_content` also adds ordered text to context, but `turn_complete=true` unconditionally interrupts generation. OpenAI Realtime offers `conversation.item.create` (adds context, no reply) and out-of-band responses.

### Cited Findings
**Gemini Live API (docs as of 2026-11-30)**
- Current Live models listed: `gemini-3.8-live`, `gemini-3.8-live-extended-thinking`, Gemini 3.1 Flash Live Preview, and Gemini 2.5 Flash Live Preview (`gemini-2.5-flash-native-audio-preview-12-2025`). — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- "send_client_content adds messages to the model context in order", while "send_realtime_input is optimized for responsiveness at the expense of deterministic ordering". — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- On 3.8 Live and 3.1 Flash Live, "turn_complete=true unconditionally interrupts generation". Incremental updates (`turn_complete=false`) are documented for sending text, setting session context, or restoring it. For longer contexts the docs recommend "a single message summary". — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- Older doc snapshots disagreed: one said `send_client_content` was only for seeding initial history, another that it is supported throughout the conversation. A developer forum thread reported that a `turnComplete:false` client message interfered with later realtime input. — [Live guide (older snapshot, via search)](https://ai.google.dev/gemini-api/docs/live-guide?hl=en); [Google AI forum](https://discuss.ai.google.dev/t/turncomplete-flag-set-to-false-in-clientcontentmessage-of-multimodal-live-api-prevents-processing-of-subsequent-realtimeinputmessage/62949)
- **Asynchronous function calling:** by default "execution pauses until the results of each function call are available". With `behavior: NON_BLOCKING` the function runs asynchronously "while you can continue interacting with the model". `FunctionResponse.scheduling`: **INTERRUPT** ("tell you about the response it got right away"), **WHEN_IDLE** ("wait until it's finished with what it's currently doing"), **SILENT** ("do nothing and use that knowledge later on in the discussion"). Async is supported on `gemini-3.8-live`, *required* on `gemini-3.8-live-extended-thinking`, also listed for 2.5 Flash Live, and **not supported** on `gemini-3.1-flash-live-preview`. — [Live API tools](https://aistudio.google.com/docs/live-api/tools)
- **Proactive audio:** permanently on in 3.8 Live (setting it to false errors). "Gemini can proactively decide not to respond if the content is not relevant." It is configurable on 2.5 Flash Live and not supported on 3.1 Flash Live. — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- **Affective dialog** (adapting style to the user's tone) is only on 2.5 Flash Live, "Removed in Gemini 3.8 Live". **Thinking:** 3.8 Live does not support `thinkingLevel`; 3.8 Live Extended Thinking and 3.1 use `thinkingLevel`; 2.5 uses `thinkingBudget`. — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- **Barge-in:** "When VAD detects an interruption, the ongoing generation is canceled and discarded. Only the information already sent to the client is retained in the session history." The client should stop playback and clear queued audio. — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)

**OpenAI Realtime API**
- `conversation.item.create` adds an item; a separate `response.create` triggers a reply. With VAD on, `create_response:false` and `interrupt_response:false` keep VAD but stop automatic replies. — [OpenAI Realtime conversations guide](https://developers.openai.com/api/docs/guides/realtime-conversations.md)
- Out-of-band responses: `response.conversation:"none"` keeps the output out of the default conversation. `input` sets the context explicitly (by `item_reference` or new items), and an empty `input` means no context. `metadata` tags the response. — [OpenAI Realtime conversations guide](https://developers.openai.com/api/docs/guides/realtime-conversations.md)
- Forum reports conflict on whether an out-of-band response with `input` omitted sees the default conversation. — [OpenAI community thread](https://community.openai.com/t/realtime-out-of-band-response/1388025)
- Interruption: over WebRTC/SIP the server truncates unplayed audio automatically. Over WebSocket the client sends `conversation.item.truncate` with `audio_end_ms`, and the transcript of the unplayed part is dropped. — [OpenAI Realtime conversations guide](https://developers.openai.com/api/docs/guides/realtime-conversations.md)

### Inferences
- For this design the cleanest whisper is: declare a `NON_BLOCKING` tool such as `consult_notes` / `ask_reasoner` on `gemini-3.8-live`, and answer it with `scheduling: SILENT` for background knowledge or `WHEN_IDLE` for "say this next". Proactive pushes the Live model never asked for need a channel the client starts. `send_client_content` with `turn_complete=false` is the documented way, but test whether it disturbs the open audio turn (forum report).
- Never send `turn_complete=true` from the reasoner path unless you *want* to cut the voice off.
- Persona consistency: put persona and style in the Live system instruction only. Have the reasoner whisper *facts and intents* ("she hasn't mentioned the exam; ask how prep is going"), never finished sentences in a different voice. This follows SALMONN-duo's "integrate without exposing tool traces".
- Model choice is a trade-off. 3.8 Live has async tools and always-on proactive audio but no affective dialog and no thinking control. 3.1 Flash Live has no async tools. 2.5 Flash Live has async tools, affective dialog and configurable proactivity, but is older.

### Gaps
- No doc says whether `turn_complete=false` client content injected mid-audio-turn reliably reaches the model before its next utterance, or how it interacts with compression and resumption. This needs an experiment.
- Not verified: whether a SILENT function response can be sent with no pending function call. As documented, it answers a call the model made.
- I did not research Pipecat's or LiveKit's specific APIs for context injection (beyond turn detection) within budget.

## 3. Incremental / anticipatory processing and latency hiding

### Takeaway
Semantic and acoustic end-of-turn models are production-ready and measurably cut false interruptions (LiveKit reports −85% versus VAD alone). Prefetching retrieval in the background (VoiceAgentRAG) and speaking immediately while the reasoner works (ConvFill, Talker–Reasoner) are the proven latency-hiding tools. Speculative reasoning on partial speech is mostly a framework feature or research, with few published measurements.

### Cited Findings
- **LiveKit Turn Detector:** the earlier text-only 135M transformer reduced unintentional interruptions by 85% versus VAD alone (LiveKit's own test). The current v1 fuses semantic and acoustic branches, supports 14 languages, and LiveKit claims the best results among models it evaluated. — [LiveKit blog](https://livekit.com/blog/using-a-transformer-to-improve-end-of-turn-detection); [LiveKit docs](https://docs.livekit.io/agents/logic-structure/turns/turn-detector/); [LiveKit community](https://community.livekit.io/t/solving-end-of-turn-detection-livekit-turn-detector-v1-0/1453)
- **Pipecat Smart Turn v3:** open-source (BSD-2), audio-only, a Whisper-Tiny encoder plus linear head, ~8 MB ONNX, so it can run on-device. — [HF model card](https://huggingface.co/pipecat-ai/smart-turn-v3)
- One secondhand number: Smart Turn v3 at 58.9% recall / 68.4% precision versus 87.7% / 57.2% for a hierarchical end-of-turn model (conference talk summary, not verified against the primary source). — [AI Engineer World's Fair 2026 talk](https://www.ai.engineer/talks/hMlLw1LeIK8-designing-voice-agents-real-conversations)
- Gemini Live VAD: `silence_duration_ms` recommended at 500–800 ms, with a server default of ~800 ms. Also configurable: `start_of_speech_sensitivity`, `end_of_speech_sensitivity` and `prefix_padding_ms`. — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- OpenAI Realtime supports `turn_detection: semantic_vad`. — [OpenAI Realtime conversations guide](https://developers.openai.com/api/docs/guides/realtime-conversations.md)
- Predictive prefetching: VoiceAgentRAG's Slow Thinker predicts follow-up topics and pre-loads a cache, and the talker skips retrieval on a hit. — [arXiv 2603.02206](https://arxiv.org/abs/2603.02206)
- "Respond now, refine later": ConvFill's talker starts at millisecond latency and folds in the reasoner's stream as it arrives. — [arXiv 2511.07397](https://arxiv.org/abs/2511.07397)

### Inferences
- For a rambler, false end-of-turn (the agent jumping in during a pause) is the biggest felt failure. Lower end-of-speech sensitivity / longer silence (~1000 ms+) plus Gemini's proactive "decide not to respond" is the cheapest fix on a hosted model. You cannot plug in LiveKit's or Pipecat's detector without running your own turn handling.
- The reasoner should run continuously on the partial transcript (Live input transcription), not wait for end of turn. It should update notes and prefetch graph neighbourhoods of entities as they are mentioned, so the whisper is ready *before* the user stops. This is VoiceAgentRAG's idea applied to Neo4j.

### Gaps
- I found no rigorous published measurements of speculative tool calls on partial ASR (cost versus latency win) in production systems.
- Pipecat's / LiveKit's preemptive generation features were not verified within budget.

## 4. Backchanneling and full-duplex speech models: production-ready or research

### Takeaway
True full-duplex models (Moshi 2024, NVIDIA PersonaPlex Jan 2026, J-Moshi, many 2026 papers) are open research or demo grade: natural overlaps and backchannels, but weak reasoning. Hosted "realtime" APIs (Gemini Live, OpenAI Realtime) are half-duplex with barge-in. That is why 2026 research couples duplex front ends to LLM back ends.

### Cited Findings
- **Moshi (Kyutai, Sep 2024):** a speech-text foundation model with parallel user and system audio streams and an "inner monologue" text stream. Kyutai reported ~160 ms theoretical / ~200 ms practical latency. — [arXiv 2410.00037](https://arxiv.org/abs/2410.00037) (figures from the paper abstract as I recall it; not re-fetched this session)
- **NVIDIA PersonaPlex-7B-v1 (Jan 15 2026):** a Moshi architecture with a Helium backbone that adds voice and role control. MIT code, NVIDIA Open Model License weights. Claims SOTA on Full-Duplex-Bench and Service-Duplex-Bench. — [NVIDIA research page](https://research.nvidia.com/labs/adlr/personaplex); [arXiv 2602.06053](https://arxiv.org/html/2602.06053v1)
- PersonaPlex latency claims vary across secondary sources (0.17–0.24 s turn-taking; one table says 70 ms versus 1,260 ms for Gemini Live). A commentary headline calls it an "incredible achievement but dumb", meaning weak reasoning. — [MarkTechPost](https://www.marktechpost.com/2026/01/17/nvidia-releases-personaplex-7b-v1-a-real-time-speech-to-speech-model-designed-for-natural-and-full-duplex-conversations/); [Towards AI](https://pub.towardsai.net/nvidia-personaplex-incredible-achievement-but-dumb-as-f-278384ac1bbe)
- **J-Moshi (2025):** the first public Japanese full-duplex model, built on Moshi. — [arXiv 2506.02979](https://arxiv.org/abs/2506.02979)
- Benchmarks: Full-Duplex-Bench (ASRU 2025) and v2 (multi-turn) for turn-taking. The ICASSP 2026 HumDial challenge studied full-duplex interaction. — [HumDial study, arXiv 2604.21406](https://arxiv.org/pdf/2604.21406)
- 2026 duplex research on control: "Controlling Backchannels in Streamable Full-duplex Models" (arXiv 2609.29418), proactive style-aware turns (2608.28630), AdaptDuplex (2609.29217), and a plug-in streaming state predictor, SoulX-Duplug (2603.14877). Titles only; not read. — [2609.29418](https://arxiv.org/pdf/2609.29418); [2608.28630](https://arxiv.org/pdf/2608.28630); [2609.29217](https://arxiv.org/pdf/2609.29217); [2603.14877](https://arxiv.org/pdf/2603.14877)
- Sesame CSM-1B is an expressive TTS (it needs an external LLM), not a duplex dialogue model, per a vendor blog. — [Spheron blog](https://www.spheron.network/blog/speech-to-speech-gpu-cloud-moshi-sesame-csm-hertz-dev/)

### Inferences
- For a phone app with one user, self-hosting a 7B duplex model is impractical: it needs a GPU server, and reasoning is weak. Gemini Live is the realistic choice. Backchannels then have to come from Gemini's own proactive behaviour or be faked client-side (short "mm-hm" clips during long user turns), which is risky because they can sound robotic and trip VAD.

### Gaps
- Kyutai's later production work (e.g. "Unmute", cascaded STT/TTS around a text LLM) did not appear in search, so its status is unverified.
- No source says whether Gemini Live itself produces backchannels during long user turns.

## 5. Very long sessions (10–20+ min)

### Takeaway
Gemini Live audio sessions hard-stop at 15 min without compression, and each WebSocket connection lasts ~10 min. A 20-minute talk therefore *requires* context-window compression plus session resumption (and handling GoAway). OpenAI Realtime caps a session at 60 min. In both cases durable state must live outside the live session.

### Cited Findings
- Gemini Live without compression: audio-only sessions are limited to 15 min, audio+video to 2 min. A connection lasts "around 10 minutes". The server sends **GoAway** with `timeLeft` before closing with ABORTED. — [Gemini session management](https://aistudio.google.com/docs/live-api/session-management)
- Compression (`contextWindowCompression` with `slidingWindow`) extends sessions to unlimited length. Firebase docs give the defaults: `triggerTokens` = 80% of the context limit, `targetTokens` = 50% of trigger. — [Gemini session management](https://aistudio.google.com/docs/live-api/session-management); [Firebase Live sessions](https://firebase.google.com/docs/ai-logic/live-api/sessions?api=dev)
- Session resumption: `SessionResumptionUpdate` handles, valid for 2 h after the last termination. — [Gemini session management](https://aistudio.google.com/docs/live-api/session-management)
- Context windows: 128k tokens for native-audio models, 32k for others. — [Live API capabilities](https://aistudio.google.com/docs/live-api/capabilities)
- OpenAI Realtime: "The maximum duration of a Realtime session is 60 minutes." — [OpenAI Realtime conversations guide](https://developers.openai.com/api/docs/guides/realtime-conversations.md)

### Inferences
- A sliding window *drops the oldest turns*, so after ~10+ minutes the Live model forgets the talk's start. This is exactly where the reasoner's running notes matter. After each reconnect or compression, re-inject a compact "session so far" summary (the "single message summary" the docs recommend) that the reasoner maintains.
- The transcript of record should be built client-side from input and output transcriptions, not read back from the Live session.

### Gaps
- No doc says whether text injected with `turn_complete=false` survives compression preferentially, or when compression fires relative to the injected notes.

## Proven vs speculative (summary)
- **Proven / measured:** ConvFill's talker-plus-reasoner (−6.3% accuracy gap, preferred responsiveness, n=18); semantic turn detection (−85% false interruptions, vendor-measured); Gemini/OpenAI session limits and injection APIs (documented).
- **Plausible, weakly measured:** prefetch caches (VoiceAgentRAG, numbers not seen), learned delegation (SALMONN-duo, simulated backend), Talker–Reasoner (qualitative, sleep coach).
- **Speculative for this use:** client-side fake backchannels, speculative reasoning on partial ASR for 10–20 minute rambles, full-duplex models on phones.

## Recommendations for this design (ranked by impact for one user on a phone)
1. **Solve session length first.** Enable `contextWindowCompression` (sliding window) plus `sessionResumption`, handle GoAway by reconnecting with the handle, and re-inject the reasoner's "session so far" summary after every reconnect. Without this a 20-minute talk dies at ~10–15 min ([session management](https://aistudio.google.com/docs/live-api/session-management)).
2. **Use async tools as the whisper channel.** Use `gemini-3.8-live` (or 2.5 Flash Live) and declare `NON_BLOCKING` tools. Answer reasoner output with `scheduling: SILENT` for background facts and `WHEN_IDLE` for "say this next". Avoid 3.1 Flash Live, which has no async tools ([tools](https://aistudio.google.com/docs/live-api/tools)).
3. **Tune turn-taking for rambling.** Set a long `silence_duration_ms` (start near 1000–1200 ms) and low end-of-speech sensitivity, and rely on proactive audio to stay quiet when nothing is needed. Persona prompt: "the user thinks aloud; prefer brief acknowledgements and do not take the floor mid-thought" ([capabilities](https://aistudio.google.com/docs/live-api/capabilities)).
4. **Run the reasoner continuously on the streaming transcript, not per turn.** Update running notes and prefetch Neo4j neighbourhoods of entities as they appear (the VoiceAgentRAG pattern), so whispers are ready at end of turn.
5. **Whisper intents and facts, not scripts.** Keep persona only in the Live system instruction. Never send `turn_complete=true` from the reasoner path, because it cuts the voice off.
6. **Keep durable state outside the session.** Build the transcript of record client-side from transcriptions; store the reasoner's notes in the app or the graph; treat the Live session as disposable.
7. **Let the talker cover latency explicitly.** Prompt the Live model to acknowledge and keep the talk going when it calls `ask_reasoner` ("hmm, let me think about that"), as in ConvFill and Talker–Reasoner.
8. **Skip full-duplex models and fake backchannels for now.** They are research grade or need a server GPU. Revisit if Gemini Live adds native backchannels.
