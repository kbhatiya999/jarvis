# Speech recognition for Indian English and Hinglish on Android (2024–2026)

Scope: one user with an Indian accent who speaks mostly English and sometimes Hinglish, often from the lock screen (pocket or far-field noise). Today the app uses a Gemini Live native-audio model with `inputAudioTranscription` set to `languageCodes` en-IN and hi-IN, and stores that transcript. The transcript mishears words. Research date: 2026-11-30.

## Gemini Live API input transcription: how it works, accuracy, language codes, 2025–2026 changes

### Takeaway
The Live API now has a dedicated transcription model, `gemini-3.5-transcribe-live`. Input transcription also supports `custom_vocabulary`: up to 1,000 terms, best at about 100, with documented support on the `gemini-3.8-live` conversational model. Setting `language_codes` biases recognition toward those languages, while an empty list turns on automatic detection, which the docs say handles code-switching. Google publishes no WER figures for Live transcription, Indian English or otherwise.

### Cited Findings
- The Live API docs describe low-latency, real-time speech-to-text with the `gemini-3.5-transcribe-live` model over WebSockets or the Gen AI SDK, with `response_modalities=["TEXT"]` — [Live transcription docs, ai.google.dev (2026)](https://ai.google.dev/gemini-api/docs/live-api/live-transcribe), which now redirects to [aistudio.google.com/docs/live-api/live-transcribe](https://aistudio.google.com/docs/live-api/live-transcribe)
- `language_codes` in `input_audio_transcription` takes BCP-47 codes. An empty or omitted list turns on automatic language identification, which the docs say re-detects the language across utterances, including code-switching. Specific codes bias recognition toward those languages. About 80 languages are listed. — [Live transcription docs (2026)](https://aistudio.google.com/docs/live-api/live-transcribe)
- `custom_vocabulary` (`customVocabulary` in JS/WebSocket) inside `input_audio_transcription` takes up to 1,000 terms, with best results typically at up to about 100. The page says this speech biasing is available for input transcription on `gemini-3.8-live`, a conversational model. — [Live transcription docs (2026)](https://aistudio.google.com/docs/live-api/live-transcribe)
- The model emits two fields:
  - `interim_input_transcription` is speculative and changes while the user speaks.
  - `input_transcription` is final, emitted on a pause or turn end.
  - In VERBATIM mode (the default) final segments append. SMART mode removes fillers and returns a cumulative transcript, optionally seeded with `source_text` of up to 64 KiB.
  - Sessions stream for up to 10 minutes. There is no diarization and no word timestamps.

  — [Live transcription docs (2026)](https://aistudio.google.com/docs/live-api/live-transcribe)
- Input audio is 16-bit PCM, 16 kHz, mono, little-endian (`audio/pcm;rate=16000`), sent in chunks of about 100 ms — [Live transcription docs (2026)](https://aistudio.google.com/docs/live-api/live-transcribe)
- A developer reported that `gemini-2.5-flash-native-audio-preview-12-2025` transcribed short English phrases in the wrong language, and asked how to force English. The thread showed no resolution. — [Google AI developer forum thread (2025–2026)](https://discuss.ai.google.dev/t/gemini-live-api-gemini-2-5-flash-native-audio-preview-12-2025/119862/3)

### Inferences
- The forum report and the docs' language-biasing wording suggest that listing both en-IN and hi-IN lets short or noisy English utterances get decoded as Hindi, or romanized oddly. Two experiments are worth running: (a) `["en-IN"]` alone, and (b) `custom_vocabulary` filled with the user's names, projects and places from the knowledge graph, keeping the top ~100 terms.
- The docs do not say whether a native-audio conversation model's `inputAudioTranscription` uses a separate ASR from the model's own understanding. Practitioners widely assume it is a side-channel transcriber, so the stored transcript can be worse than what the model actually "heard". This is unconfirmed, so treat it as speculative.
- If the stored transcript matters more than the live conversation, a dedicated pass is the stronger option. That could be `gemini-3.5-transcribe-live` on the same audio, or re-transcribing the saved audio afterwards with a batch model.

### Gaps
- I found no published WER for Gemini Live transcription on Svarah, Vistaar or any Hinglish set.
- Live API transcription pricing is not on the transcription page; it defers to the pricing page, which I did not fetch.
- I could not confirm whether `custom_vocabulary` works with the native-audio dialog models or only with `gemini-3.8-live` and the transcribe model.
- I could not confirm the release dates of `gemini-3.5-transcribe-live` and `gemini-3.8-live`.

## Android SpeechRecognizer and ML Kit GenAI speech recognition (on-device vs cloud, audio source, en-IN, lock screen)

### Takeaway
Since API 33, the platform `SpeechRecognizer` can take the app's own audio through `EXTRA_AUDIO_SOURCE`. The app can then capture the mic once and feed both Gemini and a local recognizer. API 33 also added `EXTRA_BIASING_STRINGS` (phrase hints), segmented sessions for long-running recognition, and on-device model checks and downloads. The newer ML Kit GenAI Speech Recognition API is alpha and does not list en-IN in either mode, so it is a weak fit today.

### Cited Findings
- Apps create a recognizer with `createSpeechRecognizer` or `createOnDeviceSpeechRecognizer`. The on-device variant is gated by `isOnDeviceRecognitionAvailable(Context)`. `checkRecognitionSupport(Intent, Executor, RecognitionSupportCallback)` reports whether an intent's language is supported, and `triggerModelDownload(...)` fetches support for it. Methods must run on the main thread, and `destroy()` is required when done. — [SpeechRecognizer reference, developer.android.com](https://developer.android.com/reference/android/speech/SpeechRecognizer)
- `EXTRA_AUDIO_SOURCE` (API 33) is an optional `ParcelFileDescriptor` pointing to an already opened audio source. The caller closes the audio. If the extra is not set, or the recognizer does not support it, the recognizer opens the mic itself. — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- `EXTRA_SEGMENTED_SESSION` (API 33) turns on segmented session mode, keyed to `EXTRA_AUDIO_SOURCE` or to the minimum-length or silence-length extras. This is the mechanism for long or continuous recognition, instead of restarting after each utterance. — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- `EXTRA_BIASING_STRINGS` (API 33) is an optional list of strings that biases recognition results, separate from device context — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- `EXTRA_ENABLE_FORMATTING` (API 33) adds punctuation and capitalization, and each result list then holds the formatted text and the raw text — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- API 34 added two extras, both reported through `RecognitionListener.onLanguageDetection`:
  - `EXTRA_ENABLE_LANGUAGE_DETECTION` reports the language of each utterance.
  - `EXTRA_ENABLE_LANGUAGE_SWITCH` switches automatically to the spoken language. It needs the corresponding models downloaded, or it reports an error on a failed switch.

  — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- `EXTRA_PREFER_OFFLINE` (API 23) asks for an offline engine only — [RecognizerIntent reference](https://developer.android.com/reference/android/speech/RecognizerIntent)
- ML Kit GenAI Speech Recognition is at 1.0.0-alpha2, with no SLA and possible breaking changes:
  - Basic mode is the traditional on-device model and needs API 31+.
  - Advanced mode uses Gemini Nano, and runs only on Pixel 10/11 and some Qualcomm, MediaTek and Exynos flagships.
  - **en-IN is not listed in either mode.** hi-IN is listed for Basic only, as beta.
  - Audio can come from the mic, a file, a URI, or a `ParcelFileDescriptor` streaming 16 kHz mono PCM at real-time pace.

  — [ML Kit GenAI Speech Recognition docs (2026)](https://developers.google.com/ml-kit/genai/speech-recognition/android)

### Inferences
- **Mic sharing.** Android usually gives the mic to one capture, so a second `SpeechRecognizer` opening the mic while Gemini Live captures would fail or starve one side. `EXTRA_AUDIO_SOURCE` avoids this: the app's existing `AudioRecord` writes into a pipe, and the same PCM goes to Gemini and to the recognizer. This works only if the device's recognition service (usually Google's) honours the extra, so test on the user's phone.
- **Lock screen.** Recognition behind the lock screen depends on the foreground service holding the mic-type foreground permission, not on the recognizer. The recognizer service itself is bound by the app process. Not verified in docs fetched here.
- **On-device en-IN quality.** I found no measured WER for Google's on-device en-IN model. Use it as a second opinion and as an offline fallback, not as the primary transcript.

### Gaps
- I found no official statement on whether Google's recognition service supports `EXTRA_AUDIO_SOURCE` and `EXTRA_BIASING_STRINGS` for en-IN, on-device or in the cloud.
- I found no documented time limits for segmented sessions.
- I could not confirm that `SpeechRecognizer` can run from a foreground service while the screen is locked. It needs a device test.

## Cloud and open ASR options: reported WER on Indian English and Hinglish, pricing, streaming, latency

### Takeaway
Independent Indian-English evidence is thin, and most numbers are vendor-run.
- **Svarah (2023)** is the standard Indian-accent English benchmark. On it, Whisper medium and large reached single-digit WER and beat the two commercial systems tested then.
- **Sarvam** (Saaras v3 in February 2026, v4 now the default) claims the lowest WER on Svarah and IndicVoices. It supports `en-IN`, a `codemix` output mode, `keyterms` biasing for up to 50 terms, and WebSocket streaming.
- **ElevenLabs Scribe v2 Realtime** reports about 150 ms latency at about $0.39/hour, with up to 50 keyterms.
- **Deepgram Nova-3** offers `language=multi` code-switching plus up to 100 keyterms.
- **Hinglish:** one cited range shows WER of 27–70% across models on identical Hinglish audio, so Hinglish remains hard for everyone.

### Cited Findings
**Benchmarks**
- **Svarah:** 9.6 hours of English from 117 speakers across 65 locations in 19 states, read and spontaneous speech. Across models the WER gap between Svarah and LibriSpeech ranged from 4.5 to 30.3 points. Whisper had the best results and the smallest gap. Whisper medium and large gave single-digit WER. The two commercial systems tested were beaten by open Whisper and NVIDIA Conformer. — [Javed et al., Svarah, Interspeech 2023 / arXiv 2305.15760](https://arxiv.org/abs/2305.15760); [GitHub](https://github.com/AI4Bharat/Svarah)
- **Vistaar:** an MIT-licensed benchmark collection (Kathbath, FLEURS, CommonVoice, IndicTTS, MUCS, GramVaani) across 12 languages. IndicWhisper had the lowest WER on 6 of 7 Hindi benchmarks, with a Hindi average WER of 13.6. — [Bhogale et al., Vistaar, Interspeech 2023 / arXiv 2305.15386](https://arxiv.org/abs/2305.15386); [GitHub](https://github.com/AI4Bharat/vistaar)

**Sarvam**
- **Saaras V3** was released 2026-02-11:
  - WER is about 19% on IndicVoices (19.31% across its 10 most popular languages), down from about 22% for v2.5.
  - Comparison models named: GPT-4o Transcribe, Gemini 3 Pro, Deepgram Nova 3, Scribe v2. The page text gives no competitor numbers.
  - Streaming is "simulated" (VAD plus model over WebSocket). The Realtime Accurate, Balanced and Fast modes, with a sub-150 ms Fast target, were "coming soon".

  — [Sarvam blog, Introducing Saaras V3 (2026)](https://sarvam.ai/blogs/asr)
- Sarvam says Saaras V3 had the lowest WER among compared systems on Svarah, but the exact figure is not in the coverage — [Business Standard (2026-02-12)](https://business-standard.com/technology/tech-news/saaras-v3-beats-gemini-gpt-4o-on-indian-speech-benchmarks-says-sarvam-ai-126021200384_1.html); [Sarvam, evaluating Indian-language ASR](https://www.sarvam.ai/blogs/evaluating-indian-language-asr)
- **Saarika v2.5** (now deprecated) reported VISTAAR WER of 8.26% for English, 11.81% for Hindi and 18.32% averaged over 11 languages. The docs say "Saarika v2.5 is deprecated. Do not use it." — [Sarvam docs, Saarika](https://docs.sarvam.ai/api-reference-docs/getting-started/models/saarika.md)
- **Saaras v4** (`saaras:v4`) is the current default:
  - It adds Global English alongside `en-IN`.
  - Modes: `transcribe`, `translate`, `verbatim`, `translit` (romanized), and `codemix` (English words in English, Indic words in native script).
  - Access: REST up to 30 s, Batch up to 2 h, and realtime WebSocket.
  - `keyterms` biasing takes up to 50 terms, on v4 only.
  - Raw PCM must be 16 kHz.
  - The docs page shows no v4 WER figures and no price.

  — [Sarvam docs, Saaras (2026)](https://docs.sarvam.ai/api-reference-docs/getting-started/models/saaras)

**AI4Bharat open models**
- **IndicConformer** (NeMo) supports 22 languages. I found no official Hindi WER table. Community figures:
  - A 600M Hindi Conformer reports 12.09% average WER on 7 Hindi Vistaar subsets with a 5-gram LM, and 14.14% with greedy decoding.
  - A GGUF conversion reports 13.5% WER on Kathbath and 15.2% on FLEURS, both self-reported.

  — [ai4bharat.iitm.ac.in ASR](https://ai4bharat.iitm.ac.in/areas/asr); [HF community 600M model](https://huggingface.co/Abhay-Verma031/indic-conformer-600m); [HF GGUF](https://huggingface.co/Singla0009/IndicConformer-GGUF)

**Google Chirp 3**
- Chirp 3 (Speech-to-Text V2 only) lists en-IN as GA, with model adaptation (phrase biasing), punctuation and diarization, and supports streaming recognition. It launched in preview in asia-south1 (Mumbai). — [Chirp 3 docs](https://docs.cloud.google.com/speech-to-text/docs/models/chirp-3); [Speech-to-Text release notes](https://docs.cloud.google.com/speech-to-text/docs/release-notes)
- Billing is per second of processed audio. I found no published Chirp 3 streaming rate. A third-party tracker lists only $0.003/min for V2 dynamic-batch Standard models, dated 2026-10-18. — [Google pricing page](https://cloud.google.com/speech-to-text/pricing/); [developersdigest tracker](https://www.developersdigest.tech/models/speech/google-cloud)

**ElevenLabs Scribe v2 Realtime**
- Latency is about 150 ms across 90+ languages including Hindi — [ElevenLabs realtime STT](https://elevenlabs.io/realtime-speech-to-text)
- Keyterms: up to 50 terms of 20 characters each in realtime, and up to 1,000 terms of 50 characters each in batch — [ElevenLabs Hindi insights page](https://elevenlabs.io/hi/insights/speech-to-text-api-integration)
- Price is $0.39 per audio hour — [Vercel AI Gateway listing](https://vercel.com/ai-gateway/models/scribe-v2-realtime). ElevenLabs also lists $0.22/hour for a newer "Scribe v3 Live" — [ElevenLabs realtime API page](https://elevenlabs.io/realtime-speech-to-text-api)
- Soniox claims 1.25% WER against 3.16% for Scribe v2 on accented, noisy Hindi. This is competitor marketing. — [Soniox comparison](https://soniox.com/compare-stt/soniox-vs-elevenlabs/hindi)

**Deepgram Nova-3**
- `language=multi` turns on code-switching within an utterance (streaming via `wss://api.deepgram.com/v1/listen?language=multi&model=nova-3`). Keyterm Prompting takes up to 100 terms at inference and combines with `multi`. — [Deepgram blog, Hinglish (2026-05-28)](https://deepgram.com/learn/hinglish-voice-ai-speech-recognition)
- The same blog says "Hinglish WER ranges from 26.97% to 69.53% on identical test audio" across models, citing the SwitchLingua benchmark, but does not name the models. Vendor source. — [Deepgram blog (2026)](https://deepgram.com/learn/hinglish-voice-ai-speech-recognition)

**Code-switching benchmarks (none cover Hindi–English)**
- On Arabic, Persian and German code-switching, Scribe v2 had the lowest mean WER (13.2%) and gpt-4o-transcribe averaged 38.6%. Not Hindi. — [arXiv 2605.19069 (2026)](https://arxiv.org/pdf/2605.19069)
- The ServiceNow benchmark (2026-06-09) covers only Spanish, French, Canadian French and German with English, on synthetic TTS audio. Scribe V2, Gemini 3 Flash and AssemblyAI Universal 3-Pro come out on top. gpt-4o-transcribe and Sarvam are not tested. — [HF blog, ServiceNow-AI (2026)](https://huggingface.co/blog/ServiceNow-AI/code-switching)

### Inferences
- **Indian-accented English** (the user's main case): Sarvam Saaras v4 is the only vendor that targets it explicitly (en-IN, Svarah claims, keyterms, codemix). The claims are vendor-run, though. Whisper-class and Gemini-class models are strong general baselines.
- **Hinglish:** WER of 27–70% means no option is reliable. Sarvam `codemix` or `translit`, Deepgram `multi`, and Scribe are the candidates, and only a test on the user's own recordings can rank them.
- **Pocket and far-field audio:** none of the benchmarks above measure this. Svarah is fairly clean speech. Expect real-world WER well above benchmark numbers.

### Gaps
- I did not verify OpenAI gpt-4o-transcribe or gpt-4o-mini-transcribe for Indian English, its `prompt` biasing, its pricing, or Realtime API transcription in this session. The one sourced number (38.6% mean code-switching WER) is for Arabic, Persian and German.
- I found no AssemblyAI numbers on Indian English or Hinglish.
- I could not recover exact per-model Svarah WERs (Table 1 of the paper) or Sarvam's Svarah figure.
- I found no published Sarvam v4 pricing on the pages fetched. The only general figure is voice-agent pricing "as low as ₹3 a minute" on the Saaras V3 blog.
- I found no MUCS 2021 Hinglish leaderboard results for current commercial models.

## Techniques: phrase biasing, dual ASR, LLM post-correction

### Takeaway
Most current engines now offer biasing (Gemini Live `custom_vocabulary`, Android `EXTRA_BIASING_STRINGS`, Sarvam `keyterms`, Deepgram keyterms, Scribe keyterms, Chirp model adaptation). It is the cheapest proven fix for names and project terms. LLM post-correction works best when constrained: retrieve candidate entities with phonetic and fuzzy matching, then allow only find-and-replace edits. Papers report 8–46% relative reductions in entity-phrase WER this way. Dual ASR with hypothesis selection is supported by research (RECOVER uses multiple hypotheses), but I found no product-level evidence for it.

### Cited Findings
- Biasing limits by engine:
  - Gemini Live: `custom_vocabulary` up to 1,000 terms, best at about 100 — [Live transcription docs (2026)](https://aistudio.google.com/docs/live-api/live-transcribe)
  - Android: `EXTRA_BIASING_STRINGS` (API 33) — [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent)
  - Sarvam: `keyterms` up to 50 — [Sarvam docs](https://docs.sarvam.ai/api-reference-docs/getting-started/models/saaras)
  - Deepgram: keyterms up to 100 — [Deepgram blog](https://deepgram.com/learn/hinglish-voice-ai-speech-recognition)
  - ElevenLabs Scribe: 50 terms realtime, 1,000 batch — [ElevenLabs](https://elevenlabs.io/hi/insights/speech-to-text-api-integration)
  - Chirp 3: model adaptation for en-IN — [Chirp 3 docs](https://docs.cloud.google.com/speech-to-text/docs/models/chirp-3)
- RECOVER (2026) is an agentic correction method. It takes multiple ASR hypotheses, retrieves candidate entities by exact, fuzzy and phonetic matching, and limits the LLM to find-and-replace edits from that list. It reports 8–46% relative reductions in entity-phrase WER across five datasets. — [arXiv 2603.16411](https://arxiv.org/abs/2603.16411)
- An LLM revised wrongly transcribed named entities using phonetically similar candidates and their sentences from local context, such as lecture notes — [arXiv 2506.10779 (2025)](https://arxiv.org/html/2506.10779v1)
- "Failing Forward" combines retrieval-augmented generative error correction with a named-entity datastore and reports 8–33% ASR improvement — [Ghosh et al., arXiv 2410.13198 (2024)](https://arxiv.org/pdf/2410.13198)
- On Hindi post-ASR correction, fine-tuned small models (mT5, ByT5) and mid-sized LLMs can beat larger LLMs (an "inverse scaling" trend). GPT-4o-mini and LLaMA variants were compared, with similar patterns in Marathi and Telugu. — [Kumar et al., EACL 2026 short](https://aclanthology.org/2026.eacl-short.45/)
- Error-aware TF-IDF retrieval-augmented generation for ASR error correction (2026) — [arXiv 2606.24915](https://arxiv.org/pdf/2606.24915)

### Inferences
- The knowledge graph (people, projects, places) is a ready-made entity list. Feed its top ~50–100 terms as biasing to the ASR, and give the full list to a constrained LLM correction pass that may only substitute known entities. This is the RECOVER pattern and fits the existing architecture.
- An unconstrained "fix this transcript" prompt risks rewriting what the user actually said. The papers stress constrained edits, and the Hindi study shows bigger LLMs are not automatically better.
- **Dual ASR, speculative but cheap:** feed the same PCM, via `EXTRA_AUDIO_SOURCE`, to on-device SpeechRecognizer alongside Gemini Live, and keep both hypotheses for the correction pass. Multiple hypotheses are an input RECOVER relies on.

### Gaps
- I found no study of LLM post-correction on Indian-English or Hinglish conversational speech specifically.
- I found no measured gain from phrase biasing on Indian-accented speech for any vendor.

## Proven vs speculative (summary)

- **Proven** (documented APIs or peer-reviewed results):
  - Svarah and Vistaar exist, and Whisper-class models were strongest on Svarah in 2023.
  - Gemini Live `custom_vocabulary` and `language_codes` behave as documented.
  - The Android API 33 extras (`EXTRA_AUDIO_SOURCE`, `EXTRA_BIASING_STRINGS`, segmented sessions) exist.
  - Sarvam v4 offers modes, keyterms and en-IN.
  - Entity-constrained LLM correction gains are reported in papers.
- **Vendor claims, unverified independently:**
  - Sarvam leading on Svarah and IndicVoices.
  - Scribe at 150 ms latency.
  - Soniox beating Scribe on Hindi.
  - The Deepgram Hinglish range.
- **Speculative:**
  - That the native-audio model's input transcript comes from a weaker side ASR.
  - That restricting to en-IN alone reduces mishearing.
  - That Google's recognition service honours `EXTRA_AUDIO_SOURCE` on this phone.
  - Dual-ASR gains for this user.

## Recommendations, ranked by impact (one user, Android phone)

1. **Add `custom_vocabulary` from the knowledge graph** (top ~100 names, projects, places) to `inputAudioTranscription`. Also try `language_codes: ["en-IN"]` alone against `["en-IN","hi-IN"]` and against auto-detect, on 20–30 of the user's real recordings. This is the cheapest change with the strongest documented basis. Check the model supports it ([docs](https://aistudio.google.com/docs/live-api/live-transcribe)).
2. **Save the raw audio, then re-transcribe it in batch for the stored record**, keeping the live transcript only for the conversation. Candidates are Sarvam `saaras:v4` (en-IN, `keyterms`, `codemix` for Hinglish), `gemini-3.5-transcribe-live`, and Scribe v2 batch (1,000 keyterms). Choose by WER on the user's own clips, since benchmarks don't cover pocket or far-field audio.
3. **Add a constrained LLM correction pass** before storing: entity list from the graph, phonetic and fuzzy candidate retrieval, find-and-replace only, original kept alongside. This follows RECOVER and Failing Forward ([arXiv 2603.16411](https://arxiv.org/abs/2603.16411)).
4. **Add a second hypothesis on-device:** pipe the same PCM into `SpeechRecognizer` (`createOnDeviceSpeechRecognizer` or cloud) with `EXTRA_AUDIO_SOURCE`, `EXTRA_SEGMENTED_SESSION` and `EXTRA_BIASING_STRINGS`, and feed both transcripts to step 3. Medium effort, and the gain is unproven. Check device support first with `checkRecognitionSupport` and `triggerModelDownload`.
5. **Improve the audio before ASR on lock-screen captures.** Prefer the `VOICE_RECOGNITION` audio source and avoid pocket capture where possible. No benchmark measures this, but every ASR degrades on noisy audio.
6. **Skip for now:**
   - ML Kit GenAI Speech Recognition: alpha, no en-IN.
   - Self-hosting IndicConformer or IndicWhisper: Hindi-focused, little gain for mostly-English speech, and on-phone deployment effort.
   - Switching the whole live stack to another vendor before recommendation 2's bake-off shows a clear winner.
