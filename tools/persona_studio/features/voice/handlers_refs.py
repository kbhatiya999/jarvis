"""Reference lab handlers (plan 99/1.2): inspect, upload, trim, normalise, transcripts, active list, concatenation."""
from __future__ import annotations

import shutil
from pathlib import Path

import gradio as gr

from core import audio
from core import refs as refs_core
from core import voice
from features.voice import common
from studio import paths

REF_HEADERS = ["name", "full path", "seconds", "rate Hz", "channels", "peak dB", "mean dB", "noise floor dB", "clipping",
               "verdict", "transcript", "active"]


def ref_row(wav: Path, active: set[str]) -> list:
    try:
        rate, x = audio.read_wav(wav)
        a = audio.analyze(x, rate, 1 if x.ndim == 1 else x.shape[1])
    except (ValueError, OSError) as exc:
        return [wav.name, str(wav), 0, 0, 0, 0, 0, 0, "?", f"cannot read: {exc}", "", "no"]
    t = refs_core.read_transcript(wav)
    return [wav.name, str(wav), a["seconds"], a["rate"], a["channels"], a["peak_db"], a["mean_db"], a["noise_db"],
            "YES" if a["clipping"] else "no", a["verdict"], (t[:60] + "...") if len(t) > 60 else (t or "(none)"),
            "yes" if str(wav.resolve()) in active else "no"]


def refs_table() -> list[list]:
    active = set(refs_core.read_active(paths.VOICE_ACTIVE))
    return [ref_row(w, active) for w in refs_core.list_refs(paths.VOICE_REF)]


def refresh():
    """The table and the two pickers (source dropdown, active group), after any change."""
    choices = common.ref_choices()
    active = [p for p in refs_core.read_active(paths.VOICE_ACTIVE) if p in choices]
    return (refs_table(), gr.update(choices=choices), gr.update(choices=choices, value=active))


def _need(source: str) -> Path:
    if not source:
        raise gr.Error("Pick a reference clip first.")
    p = voice.require_work_path(source)
    if not p.is_file():
        raise gr.Error(f"No such file: {p}")
    return p


@common.guard
def refs_load_transcript(source: str) -> str:
    return refs_core.read_transcript(Path(source)) if source and Path(source).is_file() else ""


@common.guard
def refs_upload(file, name: str, transcript: str):
    """Copy an uploaded clip into work/voice/ref under the typed name (wav copied as is; other formats converted)."""
    if not file:
        raise gr.Error("Choose an audio file to upload first.")
    src = Path(file if isinstance(file, str) else getattr(file, "name", file))
    log = common.new_log()
    paths.VOICE_REF.mkdir(parents=True, exist_ok=True)
    dest = voice.require_work_path(refs_core.new_path(paths.VOICE_REF, name))
    cmd_text = ""
    if src.suffix.lower() == ".wav":
        shutil.copyfile(src, dest)
        log("copy", src, f"uploaded reference, copied unchanged as {dest.name}", dest=dest)
        cmd_text = f"cp {src} {dest}"
    else:
        cmd = [voice.find_ffmpeg(), "-y", "-v", "error", "-i", str(src), "-ac", "1", "-c:a", "pcm_s16le", str(dest)]
        voice.run_ffmpeg(cmd)
        cmd_text = audio.shell_join(cmd)
        log("create", dest, f"uploaded reference converted from {src.name} to mono 16-bit wav")
    if (transcript or "").strip():
        refs_core.write_transcript(dest, transcript, log)
    msg = common.say(log, f"Uploaded the reference as {dest.name}. The original upload at {src} is untouched.")
    return (msg, cmd_text, *refresh())


@common.guard
def refs_trim(source: str, start, end, new_name: str, ffmpeg: str | None = None):
    src = _need(source)
    s, e = float(start or 0), float(end or 0)
    if s < 0 or (e and e <= s):
        raise gr.Error("Start must be 0 or more and End must be after Start (End 0 = to the end).")
    dest = voice.require_work_path(refs_core.new_path(paths.VOICE_REF, new_name))
    cmd = audio.trim_cmd(ffmpeg or voice.find_ffmpeg(), src, dest, s, e or None)
    voice.run_ffmpeg(cmd)
    log = common.new_log()
    log("create", dest, f"trimmed copy of {src.name}: {s:g} s to {e:g} s" if e else f"trimmed copy of {src.name} from {s:g} s")
    msg = common.say(log, f"Trimmed into a NEW file. The source {src} is unchanged. Its transcript was not copied: write one for the new clip.")
    return (msg, audio.shell_join(cmd), *refresh())


@common.guard
def refs_normalise(source: str, new_name: str, ffmpeg: str | None = None):
    src = _need(source)
    rate, _ = audio.read_wav(src)
    dest = voice.require_work_path(refs_core.new_path(paths.VOICE_REF, new_name))
    cmd = audio.normalise_cmd(ffmpeg or voice.find_ffmpeg(), src, dest, rate)
    voice.run_ffmpeg(cmd)
    log = common.new_log()
    log("create", dest, f"loudness-normalised copy of {src.name} (-23 LUFS, mono, {rate} Hz)")
    t = refs_core.read_transcript(src)
    if t:
        refs_core.write_transcript(dest, t, log)
    msg = common.say(log, f"Normalised into a NEW file. The source {src} is unchanged.")
    return (msg, audio.shell_join(cmd), *refresh())


@common.guard
def refs_save_transcript(source: str, text: str):
    src = _need(source)
    log = common.new_log()
    refs_core.write_transcript(src, text, log)
    msg = common.say(log, f"Saved the transcript for {src.name}.")
    return msg, refs_table()


@common.guard
def refs_set_active(selected: list[str]):
    chosen = [str(voice.require_work_path(p)) for p in (selected or [])]
    log = common.new_log()
    refs_core.write_active(paths.VOICE_ACTIVE, chosen, log)
    ok, note = common.multi_ref_note()
    extra = ""
    if len(chosen) > 1 and not ok:
        extra = f"\nOnly the first is used for rendering: {chosen[0]}\n{note}"
    elif len(chosen) > 1:
        extra = "\n" + note
    msg = common.say(log, f"{len(chosen)} reference(s) active.{extra}")
    return msg, refs_table()


@common.guard
def refs_concat(selected: list[str], new_name: str, ffmpeg: str | None = None):
    if len(selected or []) < 2:
        raise gr.Error("Tick at least two references to concatenate.")
    srcs = [_need(s) for s in selected]
    rate, _ = audio.read_wav(srcs[0])
    dest = voice.require_work_path(refs_core.new_path(paths.VOICE_REF, new_name))
    cmd = audio.concat_cmd(ffmpeg or voice.find_ffmpeg(), srcs, dest, rate)
    voice.run_ffmpeg(cmd)
    log = common.new_log()
    log("create", dest, "concatenation of: " + ", ".join(str(s) for s in srcs))
    transcripts = [refs_core.read_transcript(s) for s in srcs]
    if all(transcripts):
        refs_core.write_transcript(dest, " ".join(transcripts), log)
    msg = common.say(log, f"Joined {len(srcs)} references, in the order listed, into one NEW file. The sources are unchanged.")
    return (msg, audio.shell_join(cmd), *refresh())


def refs_multi_note() -> str:
    return common.multi_ref_note()[1]
