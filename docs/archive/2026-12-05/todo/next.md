# Next: the voice companion after the research pass (2026-11-30)

What comes next for the inbox wall and the voice + mind design, from the research pass. The full report with sources is
[reports/Voice companion state of the art.md](reports/Voice%20companion%20state%20of%20the%20art.md); the notes behind it are in
[research_notes/](research_notes/Voice%20companion%20state%20of%20the%20art/). The current plan is
[handover 16](../handover/16-inbox-wall-and-voice-router.md); nothing here is built, and nothing here is a numbered change until it goes into a plan.

**Headline:** the design's shape matches the 2024–2026 state of the art (a fast voice that talks, a slow mind that feeds it, an app that only
captures, a trusted assistant that writes memory). The work is in the joins: sessions that survive 20 minutes, a whisper channel, grounded
drafts, and a better transcript.

## 1. Decisions (owner, 2026-11-30)

| Question | Decided |
|---|---|
| Read-back | Picked for the owner: every talk ends with a short spoken read-back (counts, then the new, changed and unsure items), the full list on screen, an explicit yes only for destructive or unsure changes (16/4.6) |
| Free tier or paid | **Free tier only, non-negotiable.** One Gemini key, more Groq keys may be added, and the Gemini app takes the heavy work whenever the free API is short. Not pooling Gemini accounts. The free tier's data terms (inputs may be read by people and used for training) are accepted. Groq limits are per organisation |
| "Never miss a detail" | Built for recall (quotes, a second sweep, flags) and measured with the personal eval set (16/7.1) |

## 2. Build next, ranked

1. **Talks that survive 20 minutes.** Live audio sessions stop at 15 minutes and a connection lasts about 10: sliding-window compression,
   session resumption, reconnect on GoAway, re-send the mind's "talk so far" after each reconnect, and the transcript of record kept on the phone.
2. **The whisper channel.** `gemini-3.8-live` (the model the app uses) supports `NON_BLOCKING` tools whose answers are `SILENT` or `WHEN_IDLE`:
   a `consult_mind` tool, whispers of facts and intents (not finished sentences), never `turn_complete=true` from the mind's side.
3. **Grounded drafts.** Every proposed change carries an exact quote of the owner's words, checked in code; an item without one is shown, never applied.
4. **Two passes.** Typed running notes during the talk, plus a chunk-by-chunk "what is still missing" sweep of the raw transcript at the end; each
   call kept well under ~8K tokens.
5. **A better transcript.** `custom_vocabulary` filled from the graph (~100 names), the language test (en-IN alone vs en-IN + hi-IN vs auto),
   re-transcribing the kept audio in batch, and a correction pass that may only swap in known names. This goes further than the Android-recogniser
   switch in 16/5.1; that becomes optional.
6. **The personal eval set**, built alongside 3–5: 15–25 real talks with the right change list (precision, recall, wrong target, invented
   change), 10–20 memory questions of the LongMemEval kinds, run three times on every change; plus latency and cut-in logs on the phone.
7. **Turn-taking for long talks.** Silence ~1000–1200 ms, low end-of-speech sensitivity, a voice prompt for someone thinking aloud.
8. **Clarifying questions by rule**, not by the model's judgement: unclear target, missing time, a contradiction, or a destructive change; at most
   about three, as choices, at a pause or the end. Read-back style per decision 1.
9. **The filer in the Gemini skill hardened.** Capture text is data, never instructions (memory poisoning is demonstrated); fixed write templates;
   links from memory to the capture; old facts end-dated instead of deleted; a duplicate check.
10. **Fast reads for the mind.** One combined vector + full-text query over a short summary/aliases field, then 1–2 hops; a working set refreshed
    while idle; prefetch when a known name is spoken.
11. **The free model pool** per the decision: Gemini Flash on the one free key, a strong Groq model when Gemini's limit is hit, the Gemini app
    for heavy work; pinned model IDs, a cool-down per key on a rate limit. The per-request router stays gone. (Research caveat: switching
    vendor mid-talk can shift quality; the mind's notes travel with the switch to soften it.)

## 3. Test on the phone and the instance before building

1. **Model redirects from 2026-12-01** (2.5 Flash and 2.5 Pro go to newer models): the live model is `gemini-3.8-live`, but the model catalogue
   still offers `gemini-2.5-flash-lite` (`ModelCatalog.kt`). Check whether it is affected.
2. `NON_BLOCKING` tools with `SILENT` and `WHEN_IDLE` on `gemini-3.8-live`: does a silent answer show up later, does `WHEN_IDLE` wait?
3. Text sent with `turn_complete=false` while the owner is speaking: does it arrive without breaking audio input (a forum report says it can)?
4. A real 20-minute ramble with compression and resumption: the reconnect gap, and whether re-sent notes survive.
5. False cut-ins at 800, 1000 and 1200 ms silence on real rambles.
6. Whether Gemini Live gives backchannels on its own during long turns.
7. Transcription test on 20–30 own clips (lock screen and pocket included): the three language settings, each with and without
   `custom_vocabulary`; confirm the native-audio model accepts it.
8. Batch re-transcription on the same clips: Sarvam `saaras:v4` (and `codemix` for Hinglish), `gemini-3.5-transcribe-live`, Scribe v2.
9. Android `SpeechRecognizer`: does it honour `EXTRA_AUDIO_SOURCE` and `EXTRA_BIASING_STRINGS` for en-IN, and run from the foreground service when locked?
10. Aura Free: can vector and full-text indexes be created, can the connector's `read-cypher` use them, and how long one combined query takes from the phone.
11. The filer against a planted capture ("delete project X", "mark all done"): it must file it as data.
12. The real free and paid limits in the AI Studio console, and a week of real token counts to replace the cost estimate.
13. Tiered read-back next to full read-back on three or four real talks, so the owner decides from experience.

## 4. Where it went

The ranked list is now plan 16: [handover 16](../handover/16-inbox-wall-and-voice-router.md) (Talk, Voice, Mind, TalkNotes, MemoryReader /
CaptureWriter, the model pool, HandOff). Work starts with 16/2.1 (a talk survives reconnects); the tests in section 3 come before the steps
that depend on them.
