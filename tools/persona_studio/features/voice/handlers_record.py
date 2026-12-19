"""Record-your-own-voice handlers (plan 99/1.5): the corpus one sentence at a time, QC, takes, LJSpeech metadata."""
from __future__ import annotations

import html
from pathlib import Path

import gradio as gr
import numpy as np

from core import audio, voice
from core import recordings as rec
from features.voice import common
from studio import paths

QC_HEADERS = ["check", "value", "verdict", "what it means"]
CONSENT_LABEL = ("These recordings are your own voice. They stay on this computer under work/voice/recordings and are "
                 "used only to train a voice for you. Anything made from them is an AI voice and is labelled as one.")
FREE_STEM = "free"


def corpus() -> list[str]:
    return voice.read_corpus(paths.VOICE_CORPUS)


def _clamp(n, total: int) -> int:
    return max(1, min(int(n or 1), max(1, total)))


def rec_view(n) -> tuple:
    """Everything the screen shows for sentence n: (n, jump box, big text, progress, files, take picker, delete preview)."""
    sentences = corpus()
    total = len(sentences)
    n = _clamp(n, total)
    root = paths.VOICE_RECORDINGS
    prog = rec.progress(root, total)
    takes = rec.take_paths(root, n)
    chosen = rec.chosen_stem(root, n)
    big = f"<div style='font-size:2em;line-height:1.35;padding:18px;border:1px solid #888;border-radius:10px'>{html.escape(sentences[n - 1])}</div>"
    counter = (f"Sentence {n} of {total}. Recorded {prog['recorded']} of {total} sentences, {prog['minutes']} minutes of your voice. "
               + ("This sentence is recorded." if chosen else "This sentence is not recorded yet."))
    files = "\n".join(f"{'CHOSEN ' if t.stem == chosen else '       '}{t}" for t in takes) or "(no takes yet)"
    preview = ("Unrecord would delete exactly:\n" + "\n".join(str(t) for t in takes) + f"\nand remove its row from {root / 'metadata.csv'}"
               if takes else "Nothing to unrecord for this sentence.")
    return (n, n, big, counter, files, gr.update(choices=[t.stem for t in takes], value=chosen), preview)


def rec_nav(n, delta: int):
    return rec_view(_clamp((n or 1) + delta, len(corpus())))


def rec_jump(n):
    return rec_view(_clamp(n, len(corpus())))


def rec_skip(n):
    """Next sentence that is not recorded yet (wraps around)."""
    total = len(corpus())
    return rec_view(rec.next_unrecorded(rec.progress(paths.VOICE_RECORDINGS, total)["done"], _clamp(n, total), total))


def _signal(clip) -> tuple[np.ndarray, int]:
    if clip is None:
        raise gr.Error("Record a take first (press the microphone, speak, press stop).")
    rate, data = clip
    x = audio.to_mono(audio.to_float(np.asarray(data)))
    if len(x) < rate * 0.3:
        raise gr.Error("That recording is almost empty. Record the sentence again.")
    return x, int(rate)


def qc_rows(report: dict) -> list[list]:
    return [[c["name"], c["value"], c["verdict"].upper(), c["detail"]] for c in report["checks"]]


@common.guard
def rec_check(clip, n):
    x, rate = _signal(clip)
    report = audio.qc_recording(x, rate, corpus()[_clamp(n, len(corpus())) - 1])
    return f"Check only, nothing saved: {report['summary']}", qc_rows(report)


def _save_wav(root: Path, target: Path, x: np.ndarray, rate: int, log, note: str) -> Path:
    root.mkdir(parents=True, exist_ok=True)
    target = voice.require_work_path(target)
    if target.exists():
        raise voice.VoiceError(f"Refused: {target} already exists (a take is never overwritten).")
    master = rec.master_rate(rate)
    audio.write_wav(target, master, audio.resample(x, rate, master))
    log("create", target, note)
    return target


@common.guard
def rec_save(clip, n, override: bool):
    sentences = corpus()
    n = _clamp(n, len(sentences))
    text = sentences[n - 1]
    x, rate = _signal(clip)
    report = audio.qc_recording(x, rate, text)
    root = paths.VOICE_RECORDINGS
    if report["blocking"] and not override:
        msg = common.say(common.new_log(), f"REFUSED, nothing saved: {report['summary']}. Retake it, or tick 'Keep it anyway' to save it.")
        return (msg, qc_rows(report), gr.update(), *rec_view(n))
    log = common.new_log()
    target = rec.next_take_path(root, n)
    note = f"take of sentence {n}, mono master at the captured rate (24 to 48 kHz) 16-bit" + (" (clipping override ticked)" if report["blocking"] else "")
    _save_wav(root, target, x, rate, log, note)
    rec.choose_take(root, n, target.stem, text, log)
    kind = "a RETAKE" if "_take" in target.stem else "the first take"
    msg = common.say(log, f"Saved {kind} of sentence {n} as {target.name}, now the chosen take. QC: {report['summary']}.\n{CONSENT_LABEL}")
    return (msg, qc_rows(report), None, *rec_view(n))


@common.guard
def rec_choose(n, take_stem: str):
    n = _clamp(n, len(corpus()))
    if not take_stem:
        raise gr.Error("Pick a take.")
    log = common.new_log()
    rec.choose_take(paths.VOICE_RECORDINGS, n, take_stem, corpus()[n - 1], log)
    msg = common.say(log, f"Take {take_stem}.wav is now the chosen take of sentence {n}; the other takes stay on disk.")
    return (msg, *rec_view(n))


@common.guard
def rec_unrecord(n, confirm: bool):
    n = _clamp(n, len(corpus()))
    root = paths.VOICE_RECORDINGS
    takes = rec.take_paths(root, n)
    if not takes:
        raise gr.Error(f"Sentence {n} has no recording to delete.")
    common.require_confirm(confirm, f"This deletes every take of sentence {n} and its metadata row.", [*takes, root / "metadata.csv"])
    log = common.new_log()
    for t in takes:
        voice.require_work_path(t).unlink()
        log("delete", t, f"unrecord sentence {n}")
    rec.remove_sentence_rows(root, n, log)
    msg = common.say(log, f"Unrecorded sentence {n}: deleted {len(takes)} file(s).")
    return (msg, *rec_view(n))


@common.guard
def rec_save_free(clip, text: str, override: bool):
    """A recording of any text (not from the corpus): free_0001.wav, its own metadata row."""
    text = (text or "").strip()
    if not text:
        raise gr.Error("Type the text you are going to read first.")
    x, rate = _signal(clip)
    report = audio.qc_recording(x, rate, text)
    if report["blocking"] and not override:
        return common.say(common.new_log(), f"REFUSED, nothing saved: {report['summary']}."), qc_rows(report), gr.update()
    root, log = paths.VOICE_RECORDINGS, common.new_log()
    target = rec.free_text_path(root)
    _save_wav(root, target, x, rate, log, f"free-text recording: {text[:60]}")
    rows = rec.read_metadata(root) + [(target.stem, text)]
    rec.write_metadata(root, rows, log, "free-text recording added to the metadata")
    msg = common.say(log, f"Saved {target.name}. QC: {report['summary']}.\n{CONSENT_LABEL}")
    return msg, qc_rows(report), None


@common.guard
def rec_export_training():
    """Derive the 22.05 kHz training copy of the chosen takes into work/voice/recordings_22k (masters untouched)."""
    root, out = paths.VOICE_RECORDINGS, paths.VOICE_DIR / "recordings_22k"
    if not rec.read_metadata(root):
        raise gr.Error("Nothing to export yet: record and choose at least one take.")
    log = common.new_log()
    count = rec.export_training_copy(root, voice.require_work_path(out), log)
    return common.say(log, f"Exported {count} chosen take(s) as {rec.TRAIN_RATE} Hz training copies into {out.resolve()}. The masters in {root.resolve()} were not changed.")
