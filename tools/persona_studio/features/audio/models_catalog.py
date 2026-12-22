"""Plain-data catalog of audio model purposes for the Audio -> Models page (plan 111/1.18).

No downloads happen here. Facts were lightly checked against Hugging Face/GitHub search
results on 2026-12-22 where marked `known`; everything else is marked `unverified` so the
owner verifies exact file sizes, checkpoints, and licence terms on each model card.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class ModelOption:
    name: str
    architecture: str
    rough_size: str
    runs_where: str
    licence: str
    search_for: str


@dataclass(frozen=True)
class Purpose:
    slug: str
    title: str
    what_it_does: str
    use_it_for: str
    ear_check: str
    search_hint: str
    options: tuple[ModelOption, ...]


PURPOSES: tuple[Purpose, ...] = (
    Purpose(
        slug="expressive-tts",
        title="Expressive text-to-speech",
        what_it_does="Turns written text into natural, human-sounding speech with emphasis, pauses, and emotion.",
        use_it_for="Make the human-sounding input audio for your voice model (since a voice converter only changes timbre, not delivery).",
        ear_check="Listen for natural emphasis, varied pacing, and gentle breaths instead of a flat, even rhythm or robotic pitch.",
        search_hint=(
            'Search `huggingface.co` with task tag `"text-to-speech"` and `github.com` (or paperswithcode-style leaderboards for TTS / MOS benchmarks) '
            "using the exact repo and model strings in the table below."
        ),
        options=(
            ModelOption(
                name="Kokoro-82M",
                architecture="StyleTTS2-based (decoder-only style TTS)",
                rough_size="about 82M params; ~300–350 MB weights (known)",
                runs_where="Mac CPU/MPS, phone (via ONNX, unverified speed), cloud",
                licence="Apache-2.0 (known; check voice-pack cards)",
                search_for='huggingface.co: "hexgrad/Kokoro-82M", tag "text-to-speech"',
            ),
            ModelOption(
                name="StyleTTS2",
                architecture="Style diffusion + adversarial TTS",
                rough_size="about 0.3B–0.5B params; ~0.8–1.0 GB checkpoint (known)",
                runs_where="Mac MPS (slow on CPU, unverified), cloud GPU",
                licence="MIT core code; check phonemizer/SLM deps (known; mixed GPL notes)",
                search_for='huggingface.co: "yl4579/StyleTTS2-LibriTTS", "yl4579/StyleTTS2-LJSpeech"; github.com: "StyleTTS2"',
            ),
            ModelOption(
                name="XTTS-v2 (Coqui)",
                architecture="Autoregressive GPT-style Transformer + HiFi-GAN-like decoder",
                rough_size="about 0.7B–1B params; ~2.1 GB core weights (known)",
                runs_where="Mac MPS/CPU (slow, unverified), cloud GPU",
                licence="CPML — non-commercial by default; check licence before shipping (known)",
                search_for='huggingface.co: "coqui/XTTS-v2", tag "text-to-speech"',
            ),
            ModelOption(
                name="F5-TTS",
                architecture="Flow matching (Diffusion Transformer)",
                rough_size="about 330M params; ~1.2–1.4 GB safetensors (known)",
                runs_where="Mac MPS (unverified speed), cloud GPU",
                licence="CC-BY-NC-4.0 for official pretrained weights (known; non-commercial)",
                search_for='huggingface.co: "SWivid/F5-TTS"; github.com: "F5-TTS" "flow matching"',
            ),
            ModelOption(
                name="Parler-TTS",
                architecture="Text-prompted autoregressive audio codec Transformer",
                rough_size="about 880M (mini) to 2.3B (large) params (known); GB unverified",
                runs_where="Mac MPS (unverified speed), cloud GPU",
                licence="Apache-2.0 (known)",
                search_for='huggingface.co: "parler-tts/parler-tts-mini-v1", "parler-tts/parler-tts-large-v1"',
            ),
            ModelOption(
                name="Orpheus",
                architecture="LLM-based (Llama-3 backbone + SNAC audio tokens)",
                rough_size="about 150M / 400M / 1B / 3B params (known); GB unverified",
                runs_where="Mac (small variants unverified), cloud GPU (3B)",
                licence="Apache-2.0 (known; check exact checkpoint card)",
                search_for='huggingface.co: "canopyai/Orpheus-TTS"; github.com: "Orpheus-TTS" "SNAC"',
            ),
            ModelOption(
                name="Dia",
                architecture="Custom Transformer for dialogue ([S1]/[S2] tags)",
                rough_size="about 1.6B params (known); GB unverified",
                runs_where="Mac MPS (heavy, unverified), cloud GPU",
                licence="Apache-2.0 (known)",
                search_for='huggingface.co: "nari-labs/Dia-1.6B"; github.com: "nari-labs/dia"',
            ),
            ModelOption(
                name="Chatterbox",
                architecture="LLM-based expressive TTS (Resemble AI)",
                rough_size="about 350M (turbo) to 500M params (known); GB unverified",
                runs_where="Mac MPS (unverified speed), cloud GPU",
                licence="MIT (known)",
                search_for='huggingface.co: "ResembleAI/chatterbox", "chatterbox-GGUF"',
            ),
            ModelOption(
                name="MeloTTS",
                architecture="VITS2-style fast multi-lingual TTS",
                rough_size="about 50M params per language; a few hundred MB (known range)",
                runs_where="Mac CPU/MPS, phone (unverified), cloud",
                licence="MIT (known; check individual language/data terms)",
                search_for='huggingface.co: "myshell-ai/MeloTTS-English-v3"; github.com: "myshell-ai/MeloTTS"',
            ),
            ModelOption(
                name="Fish Speech",
                architecture="LLM + neural audio codec (dual-AR / MoE variants)",
                rough_size="about 4B params (S2-Pro) and larger MoE (known); older 0.5B sizes unverified",
                runs_where="Cloud GPU (Mac unverified/heavy)",
                licence="Fish Audio Research/Community Licence — non-commercial without paid licence (known)",
                search_for='huggingface.co: "fishaudio/fish-speech"; github.com: "fishaudio/fish-speech"',
            ),
            ModelOption(
                name="CosyVoice",
                architecture="LLM + flow matching (Alibaba Speech Team)",
                rough_size="about 300M–0.5B params (known); GB unverified",
                runs_where="Mac MPS/MLX (community ports, unverified), cloud GPU",
                licence="Apache-2.0 (known; check checkpoint card)",
                search_for='huggingface.co: "CosyVoice", "CosyVoice2", "CosyVoice3-0.5B"; github.com: "FunAudioLLM/CosyVoice"',
            ),
            ModelOption(
                name="Zonos",
                architecture="Transformer / hybrid SSM-style TTS (Zyphra)",
                rough_size="varies heavily; repo sizes reported up to ~15 GB for larger variants (known range; exact checkpoint unverified)",
                runs_where="Cloud GPU (Mac unverified)",
                licence="Checkpoint-dependent — unverified per variant; check model card",
                search_for='huggingface.co: "Zyphra/ZONOS3-Mini", "Zyphra/Zonos"',
            ),
            ModelOption(
                name="Bark",
                architecture="GPT-style audio-token Transformer (coarse/fine/semantic)",
                rough_size="about 0.5B (small) to ~0.6B+ total stack (known); GB unverified",
                runs_where="Mac CPU/MPS (slow, unverified), cloud GPU",
                licence="MIT (known)",
                search_for='huggingface.co: "suno/bark", "suno/bark-small"',
            ),
            ModelOption(
                name="MaskGCT",
                architecture="Masked generative codec Transformer (non-AR)",
                rough_size="about 6.6 GB total across component files (known)",
                runs_where="Cloud GPU (Mac unverified/heavy)",
                licence="CC-BY-NC-4.0 (known; non-commercial)",
                search_for='huggingface.co: "amphion/MaskGCT", tag "text-to-speech"',
            ),
            ModelOption(
                name="OpenVoice (v2)",
                architecture="Modular base TTS + tone-color converter",
                rough_size="a few hundred MB for converter/encoder (known range; exact size unverified)",
                runs_where="Mac CPU/MPS, cloud",
                licence="MIT for v2 (known; check v1 if used)",
                search_for='huggingface.co: "myshell-ai/OpenVoiceV2"; github.com: "myshell-ai/OpenVoice"',
            ),
        ),
    ),
    Purpose(
        slug="small-tts",
        title="Small / on-device text-to-speech",
        what_it_does="Fast, tiny speech models and offline runtimes built to speak directly on a phone or laptop CPU.",
        use_it_for="Run a shipped voice locally on Android (with low memory and latency) once you are ready to distill or export.",
        ear_check="Listen for crisp consonants and steady intelligibility without metallic buzz or clipped word endings.",
        search_hint=(
            'Search `huggingface.co` with task tag `"text-to-speech"` plus `"onnx"` or `"sherpa-onnx"`, and `github.com` topics '
            '`"tts"`, `"onnx"`, `"offline-tts"`.'
        ),
        options=(
            ModelOption(
                name="Piper",
                architecture="VITS (lightweight ONNX export)",
                rough_size="about 50–150 MB per voice (30–60 MB low/med, >200 MB high; known range)",
                runs_where="Mac CPU, phone (Android/iOS), cloud",
                licence="GPL-3.0 in current piper1-gpl fork / MIT in archived rhasspy/piper — check fork and voice dataset licence (known conflict; verify)",
                search_for='github.com: "rhasspy/piper", "OHF-Voice/piper1-gpl"; huggingface.co: "rhasspy/piper-voices"',
            ),
            ModelOption(
                name="Matcha-TTS",
                architecture="Conditional flow matching (needs a separate vocoder)",
                rough_size="about 30–90 MB acoustic + 15–50 MB vocoder (known range)",
                runs_where="Mac CPU, phone (via sherpa-onnx), cloud",
                licence="MIT code (known; check voice/dataset card)",
                search_for='github.com: "shivammehta25/Matcha-TTS"; huggingface.co: "Matcha-TTS" "onnx"',
            ),
            ModelOption(
                name="Kokoro (small/ONNX)",
                architecture="StyleTTS2-based (compact 82M weights)",
                rough_size="about 300–350 MB FP32; quantized ONNX smaller (exact INT8 size unverified)",
                runs_where="Mac CPU/MPS, phone (memory/speed unverified), cloud",
                licence="Apache-2.0 (known; check quantized mirror card)",
                search_for='huggingface.co: "hexgrad/Kokoro-82M" "onnx", "kokoro" "sherpa-onnx"',
            ),
            ModelOption(
                name="MeloTTS",
                architecture="VITS2-style compact multi-lingual TTS",
                rough_size="about 50M params; a few hundred MB (known range)",
                runs_where="Mac CPU, phone (via ONNX export, unverified), cloud",
                licence="MIT (known; check voice/data terms)",
                search_for='huggingface.co: "myshell-ai/MeloTTS-English-v3"; github.com: "myshell-ai/MeloTTS"',
            ),
            ModelOption(
                name="VITS / VITS2",
                architecture="Variational end-to-end TTS (adversarial + normalizing flow)",
                rough_size="varies by voice checkpoint; unverified overall (often ~50–250 MB)",
                runs_where="Mac CPU, phone (via ONNX), cloud",
                licence="MIT for reference VITS code (known); VITS2 forks and voice weights unverified",
                search_for='github.com: "jaywalnut34/vits", topic "vits2"; huggingface.co: tag "text-to-speech" "vits"',
            ),
            ModelOption(
                name="sherpa-onnx (runtime)",
                architecture="ONNX Runtime deployment framework (not a voice model itself)",
                rough_size="small library (exact Android AAR size unverified)",
                runs_where="Mac, phone (Android/iOS), embedded Linux",
                licence="Apache-2.0 (known; model weights keep their own licences)",
                search_for='github.com: "k2-fsa/sherpa-onnx"; huggingface.co: "csukuangfj" "sherpa-onnx"',
            ),
        ),
    ),
    Purpose(
        slug="voice-conversion",
        title="Voice conversion",
        what_it_does="Re-speaks existing audio in another voice's timbre while keeping the words, timing, and delivery.",
        use_it_for="Compare alternatives to RVC v2 (what your voice model is) if you want zero-shot or cleaner conversion.",
        ear_check="Listen for faithful timing/emotion from the input audio, natural breath sounds, and no warbling or robotic pitch jumps.",
        search_hint=(
            'Search `huggingface.co` with task tag `"audio-to-audio"` (some repos also use `"voice-conversion"` or spaces) '
            'and `github.com` topics `"voice-conversion"`, `"rvc"`, `"svc"`.'
        ),
        options=(
            ModelOption(
                name="RVC v2 (what your voice model is)",
                architecture="ContentVec + pitch (f0) + VITS-like generator + FAISS index",
                rough_size="target model small (~50–100 MB, unverified typical); ContentVec base ~360 MB FP32 (known)",
                runs_where="Mac CPU/MPS (float16 caveats), phone (heavy FP32), cloud",
                licence="MIT for WebUI code only — does NOT clear voice datasets/models (known)",
                search_for='github.com: "RVC-Project/Retrieval-based-Voice-Conversion-WebUI"; huggingface.co: "lj1995/VoiceConversionWebUI"',
            ),
            ModelOption(
                name="so-vits-svc",
                architecture="SoftVC/HuBERT + VITS singing/speech voice conversion",
                rough_size="unverified (depends on checkpoint + encoder)",
                runs_where="Mac CPU/MPS (unverified), cloud GPU",
                licence="MIT code (known; archived/forked — check fork and dataset terms)",
                search_for='github.com: "so-vits-svc/so-vits-svc", "34j/so-vits-svc-fork"',
            ),
            ModelOption(
                name="OpenVoice (tone-color converter)",
                architecture="Base speech + reference tone-color encoder/converter",
                rough_size="a few hundred MB (known range; exact size unverified)",
                runs_where="Mac CPU/MPS, cloud",
                licence="MIT for v2 (known)",
                search_for='huggingface.co: "myshell-ai/OpenVoiceV2"; github.com: "myshell-ai/OpenVoice"',
            ),
            ModelOption(
                name="Seed-VC",
                architecture="Zero-shot Diffusion Transformer (DiT) voice conversion",
                rough_size="unverified (check exact checkpoint size on repo)",
                runs_where="Mac MPS (unverified speed), cloud GPU",
                licence="GPL-3.0 (known; check model weights too)",
                search_for='github.com: "Plachtaa/seed-vc"; huggingface.co: "Plachta/Seed-VC"',
            ),
            ModelOption(
                name="kNN-VC",
                architecture="Non-parametric WavLM feature nearest-neighbour matching",
                rough_size="unverified (depends on WavLM + vocoder checkpoints)",
                runs_where="Mac CPU/MPS (unverified), cloud GPU",
                licence="Unverified — check repo licence and WavLM terms",
                search_for='github.com: "bshall/knn-vc", "knn-vc"',
            ),
            ModelOption(
                name="FreeVC",
                architecture="Disentangled VITS-based any-to-any voice conversion",
                rough_size="unverified (check checkpoint sizes)",
                runs_where="Mac CPU/MPS (unverified), cloud GPU",
                licence="Unverified — check exact repo/fork licence",
                search_for='github.com: "OlaWod/FreeVC"; huggingface.co: tag "audio-to-audio" "FreeVC"',
            ),
        ),
    ),
    Purpose(
        slug="speech-to-text",
        title="Speech-to-text",
        what_it_does="Transcribes spoken audio into accurate text (and optionally timestamps).",
        use_it_for="Turn reference recordings or generated clips into clean transcripts so datasets and audition lines match word for word.",
        ear_check="Read the transcript while playing the audio: check proper nouns, pauses, punctuation, and whether background music causes invented words.",
        search_hint=(
            'Search `huggingface.co` with task tag `"automatic-speech-recognition"` and `github.com` topics '
            '`"whisper"`, `"asr"`, `"speech-to-text"`.'
        ),
        options=(
            ModelOption(
                name="Whisper (faster-whisper)",
                architecture="Encoder-decoder Transformer (CTranslate2 runtime)",
                rough_size="tiny ~78 MB, base ~145 MB, small ~485 MB, medium ~1.5 GB, turbo ~1.6 GB, large-v3 ~3.1 GB (known)",
                runs_where="Mac CPU (base.en already local here), cloud GPU",
                licence="MIT (known)",
                search_for='github.com: "SYSTRAN/faster-whisper"; huggingface.co: tag "automatic-speech-recognition" "Systran/faster-whisper"',
            ),
            ModelOption(
                name="Whisper (whisper.cpp)",
                architecture="Same Whisper weights in C/C++ GGML/GGUF format",
                rough_size="tiny ~31–75 MB, base ~142 MB, small ~466 MB, medium ~1.5 GB, large ~2.9–3.1 GB (known)",
                runs_where="Mac CPU/Metal/CoreML, phone, cloud",
                licence="MIT (known)",
                search_for='github.com: "ggml-org/whisper.cpp"; huggingface.co: "ggerganov/whisper.cpp"',
            ),
            ModelOption(
                name="Moonshine",
                architecture="Compact edge-focused ASR Transformer",
                rough_size="tiny ~27–32M params (~33 MB Q8 / ~103 MB FP16; known); base size unverified",
                runs_where="Mac CPU, phone, edge devices",
                licence="MIT for English/streaming models; legacy non-English models use Moonshine Community Licence (known)",
                search_for='github.com: "moonshine-ai/moonshine"; huggingface.co: tag "automatic-speech-recognition" "moonshine"',
            ),
            ModelOption(
                name="Vosk",
                architecture="Kaldi-based offline acoustic + language model",
                rough_size="small ~40–50 MB; large server ~0.7–1.8 GB (known)",
                runs_where="Mac CPU, phone (Android/iOS), embedded",
                licence="Apache-2.0 toolkit and most models (known; verify specific language pack)",
                search_for='github.com: "alphacep/vosk-api"; alphacephei.com/vosk/models',
            ),
            ModelOption(
                name="NVIDIA Parakeet",
                architecture="FastConformer + CTC / RNN-T / TDT decoder",
                rough_size="0.6B TDT ~474–671 MB packaged (known); 110M–1.1B variants unverified download size",
                runs_where="Mac (via ONNX/CoreML ports, unverified), cloud GPU",
                licence="CC-BY-4.0 (known; check exact model card)",
                search_for='huggingface.co: "nvidia/parakeet-tdt-0.6b-v2", "nvidia/parakeet" tag "automatic-speech-recognition"',
            ),
        ),
    ),
    Purpose(
        slug="vocal-separation",
        title="Vocal separation",
        what_it_does="Splits speech or vocals out from background music, noise, or accompaniment.",
        use_it_for="Clean reference clips (like removing music before transcribing or auditioning) — private studio prep, not shipped in the app.",
        ear_check="Listen on headphones for silent gaps between words (no faint music bleed) and natural high frequencies without underwater phasing.",
        search_hint=(
            'Search `huggingface.co` with task tag `"audio-to-audio"` and `github.com` topics `"source-separation"`, '
            '`"vocal-removal"`, `"demucs"`.'
        ),
        options=(
            ModelOption(
                name="UVR MDX-Net",
                architecture="Frequency-domain U-Net / TFC-TDF (ONNX)",
                rough_size="about 28–67 MB per ONNX checkpoint (known; Voc_FT is 66.8 MB locally)",
                runs_where="Mac CPU (already used via audio-separator), cloud",
                licence="MIT app code; individual model weights vary — check dataset licence (known)",
                search_for='github.com: "Anjok07/ultimatevocalremovergui"; huggingface.co: "UVR-MDX-NET" "onnx"',
            ),
            ModelOption(
                name="Demucs (htdemucs)",
                architecture="Hybrid Transformer waveform + spectrogram separator",
                rough_size="htdemucs ~84 MB safetensors / ~316 MB ONNX; htdemucs_ft ~1.26 GB (known)",
                runs_where="Mac CPU/MPS, cloud",
                licence="MIT (known)",
                search_for='github.com: "facebookresearch/demucs"; huggingface.co: "htdemucs"',
            ),
            ModelOption(
                name="BS-RoFormer / MelBand-RoFormer",
                architecture="Band-split RoPE Transformer",
                rough_size="BS-RoFormer ~650–700 MB (.ckpt) / ~175–190 MB Q8; MelBand ~913 MB (.ckpt) (known)",
                runs_where="Mac MPS (slow on CPU, unverified), cloud GPU",
                licence="MIT architecture code; community weight licences vary/unverified (known)",
                search_for='github.com: "lucidrains/BS-RoFormer", "ZFTurbo/Music-Source-Separation-Training"; huggingface.co: "MelBand-RoFormer"',
            ),
            ModelOption(
                name="Spleeter",
                architecture="Older 2/4/5-stem U-Net (TensorFlow)",
                rough_size="about 20–40 MB per stem / ~100–150 MB combined (known range)",
                runs_where="Mac CPU (legacy TF deps), cloud",
                licence="MIT (known)",
                search_for='github.com: "deezer/spleeter"; huggingface.co: "spleeter" "onnx"',
            ),
        ),
    ),
    Purpose(
        slug="vocoders",
        title="Vocoders",
        what_it_does="Converts acoustic spectrograms or features into playable audio waveforms.",
        use_it_for="Pair with acoustic models like Matcha-TTS (or compare waveform clarity) — usually bundled inside full TTS pipelines.",
        ear_check="Listen for crisp s/t/f sounds, clean low end, and no metallic ringing or phasey hiss.",
        search_hint=(
            'Search `huggingface.co` with task tag `"text-to-speech"` or `"audio-to-audio"` and keywords `"vocoder"`, `"hifigan"`, `"bigvgan"`, `"vocos"`. '
            'Also check `github.com`.'
        ),
        options=(
            ModelOption(
                name="HiFi-GAN",
                architecture="GAN-based waveform generator",
                rough_size="about 15–55 MB typical (exact checkpoint unverified)",
                runs_where="Mac CPU, phone (ONNX), cloud",
                licence="MIT (known)",
                search_for='github.com: "jik876/hifi-gan"; huggingface.co: "hifigan"',
            ),
            ModelOption(
                name="BigVGAN",
                architecture="Large-scale universal GAN vocoder (Snake activations)",
                rough_size="unverified (varies by 24k/44k band config)",
                runs_where="Mac MPS/CPU (heavier than HiFi-GAN, unverified), cloud GPU",
                licence="MIT (known)",
                search_for='github.com: "NVIDIA/BigVGAN"; huggingface.co: "nvidia/bigvgan_v2_44khz_128band_512x"',
            ),
            ModelOption(
                name="Vocos",
                architecture="Fourier-based spectral coefficient generator + iSTFT",
                rough_size="unverified (typically compact)",
                runs_where="Mac CPU, phone (unverified), cloud",
                licence="MIT (known)",
                search_for='github.com: "gemelo-ai/vocos"; huggingface.co: "charactr/vocos-mel-24khz"',
            ),
            ModelOption(
                name="WaveGlow",
                architecture="Older flow-based non-autoregressive vocoder",
                rough_size="unverified (larger than modern GAN vocoders)",
                runs_where="Cloud GPU (largely superseded)",
                licence="BSD-3-Clause (known)",
                search_for='github.com: "NVIDIA/waveglow"',
            ),
        ),
    ),
    Purpose(
        slug="style-and-prosody",
        title="Style and prosody",
        what_it_does="Controls or transfers how a line is delivered — rhythm, stress, emotion, and pitch contour — separate from words.",
        use_it_for="Keep search terms handy when looking for expressive TTS inputs or better pitch tracking for your voice model.",
        ear_check="Compare two readings of the same line: good control shifts emphasis and mood clearly without slurring words.",
        search_hint=(
            'Search `github.com`, `huggingface.co` (`"text-to-speech"`, `"audio-to-audio"`), and paperswithcode-style paper indexes '
            "with the concept terms below."
        ),
        options=(
            ModelOption(
                name="Reference encoder / GST",
                architecture="Global Style Tokens — learned prosody conditioning vector",
                rough_size="small submodule inside a TTS model (unverified standalone)",
                runs_where="Inside TTS model (Mac/cloud)",
                licence="Depends on host repository (unverified)",
                search_for='"global style tokens" TTS, "reference encoder" prosody transfer github.com',
            ),
            ModelOption(
                name="StyleTTS2 style diffusion / emotion TTS",
                architecture="Diffusion-predicted style vector + emotion prompting",
                rough_size="bundled with TTS model (unverified standalone)",
                runs_where="Mac MPS (slow, unverified), cloud GPU",
                licence="Depends on host model card (unverified)",
                search_for='"style diffusion" "StyleTTS2", "emotion TTS" huggingface.co',
            ),
            ModelOption(
                name="RMVPE / CREPE (pitch / F0 tracking)",
                architecture="Pitch contour extractors feeding voice conversion",
                rough_size="unverified (varies by checkpoint; RMVPE is already used in RVC setups)",
                runs_where="Mac CPU/MPS, cloud (CREPE heavier on phone)",
                licence="Unverified per repo/weights — check model card",
                search_for='github.com: "RMVPE" pitch extractor, "marl/crepe", "torchcrepe"',
            ),
        ),
    ),
)
