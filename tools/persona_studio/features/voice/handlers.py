"""Voice tab handlers: render one line, build the dataset, read its stats."""
from __future__ import annotations

import tempfile
from datetime import datetime, timezone
from pathlib import Path

import gradio as gr

from core import voice
from features.voice import common
from studio import paths
from studio.personas import safe_name

VOICE_CUES = ["greeting", "idle", "celebration", "nudge", "other"]
VOICE_OK, VOICE_NOTE = voice.available()


def voice_render(text: str, cue: str):
    """Render and postprocess one line into work/voice/out/<cue>_<timestamp>.wav. Returns (wav path, label)."""
    log = common.new_log()
    if not (text or "").strip():
        raise gr.Error("Enter text to render first.")
    safe_cue = safe_name(cue or "other")
    now = datetime.now(timezone.utc)
    stamp = now.strftime("%Y%m%d_%H%M%S")
    paths.VOICE_OUT.mkdir(parents=True, exist_ok=True)
    out_wav = paths.VOICE_OUT / f"{safe_cue}_{stamp}.wav"
    if out_wav.exists():
        out_wav = paths.VOICE_OUT / f"{safe_cue}_{now.strftime('%Y%m%d_%H%M%S_%f')}.wav"
    try:
        cfg = common.resolve_config()
        if cfg is not None:
            common.require_installed(cfg.model)
        with tempfile.TemporaryDirectory(prefix="voice_raw_", dir=paths.VOICE_OUT) as tmp:  # temp files are deleted in this step
            raw_wav = Path(tmp) / "raw.wav"
            if cfg is None:
                voice.render_line(text, raw_wav)
            else:  # the lab's model, reference and settings are in force: one worker, the same command the Engine panel shows
                with common.WORKER_FACTORY(config=cfg) as worker:
                    voice.render_line(text, raw_wav, worker=worker)
            voice.postprocess(raw_wav, out_wav, on_file=log)
        voice.write_provenance(paths.VOICE_OUT, on_file=log)
    except voice.VoiceError as exc:
        raise gr.Error(str(exc)) from exc
    how = "the lab settings (model, reference and settings from the Engine and References panels)" if cfg else "the default model and reference"
    common.say(log, f"Rendered one line with {how}. The final wav is the first path below.")
    return str(out_wav), voice.VOICE_LABEL


def voice_build(corpus_path: str, limit, progress=gr.Progress()):
    """Build or resume the LJSpeech dataset under work/voice/dataset and write provenance. Returns stats."""
    log = common.new_log()
    try:
        sentences = voice.read_corpus(corpus_path)
        n = int(limit) if limit is not None and int(limit) > 0 else None
        cfg = common.resolve_config()
        if cfg is not None:
            common.require_installed(cfg.model)
        for idx, total, status in voice.build_dataset(sentences, paths.VOICE_DATASET, limit=n,
                                                      config=cfg, on_file=log):
            if progress is not None and total > 0:
                progress(idx / total, desc=status)
        voice.write_provenance(paths.VOICE_DATASET, on_file=log)
    except voice.VoiceError as exc:
        raise gr.Error(str(exc)) from exc
    total_ops, tail = len(log.entries), common.new_log()
    tail.entries = log.entries[-8:]
    common.say(tail, f"Built the dataset in {paths.VOICE_DATASET}: {total_ops} file operations (every one is in the ledger), "
                     "the last ones:")
    return voice.dataset_stats(paths.VOICE_DATASET)


def voice_refresh_stats() -> dict:
    return voice.dataset_stats(paths.VOICE_DATASET)
