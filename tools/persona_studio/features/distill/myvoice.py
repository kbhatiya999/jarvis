"""Handlers of the "Train my voice" step (plan 101/1.5). Processes go through the runners in handlers.py (`h`), which
tests replace."""
from __future__ import annotations

import json
import os
import shutil
import tempfile
from pathlib import Path

import gradio as gr

from core import distill, myvoice, voice
from features.distill import handlers as h
from studio import ledger, paths
from studio.filelog import FileLog

FEATURE = h.FEATURE


def engine_line() -> str:
    r = h.root()
    lines = [f"RVC voice training: {distill.engine_status(r, myvoice.ENGINE).upper()}  ({r / (myvoice.ENGINE + '-venv')})"]
    for rate in myvoice.SAMPLE_RATES:
        have = all((r / d.dest).is_file() for d in myvoice.pretrained(rate))
        lines.append(f"pretrained {rate} Hz: {'present' if have else 'not downloaded'}")
    return "\n".join(lines)


def commands_text(rate) -> str:
    r = h.root()
    lines = [distill.show_step(s) for s in myvoice.setup_steps(r)]
    lines += [f"# then fetch and verify {d.url}\n#   -> {r / d.dest}" for d in myvoice.files(int(rate))]
    lines.append("# ContentVec and RMVPE are hard-linked from the conversion engine when it already has them (no second download)")
    return "\n".join(lines)


def file_rows(rate) -> list[list]:
    return h.file_rows(myvoice.files(int(rate)))


def _fetch_or_link(url: str, dest: Path) -> None:
    """A file the conversion engine already has (same pin) is linked instead of downloaded; the caller verifies it."""
    have = next((h.root() / d.dest for d in distill.RVC_FILES if d.url == url and distill.file_ok(h.root() / d.dest, d)), None)
    if have is None:
        h.FETCH(url, dest)
        return
    dest.unlink(missing_ok=True)
    try:
        os.link(have, dest)
    except OSError:
        shutil.copyfile(have, dest)


@h.guard
def setup_trainer(rate):
    rate = myvoice.check_rate(rate)
    r = h.root()
    yield from h.run_setup(myvoice.ENGINE, myvoice.setup_steps(r), myvoice.files(rate), _fetch_or_link,
                           (myvoice.source_dir(r), "Applio source clone (the folder; its files are not listed one by one)"))


# ---- audio

def _synthetic_dirs() -> list[Path]:
    r = h.root()
    return [paths.VOICE_DATASET, paths.VOICE_OUT, paths.VOICE_TRIALS, r / "converted", r / "tries", r / "export"]


@h.guard
def collect(name, use_recordings: bool, uploads):
    run = myvoice.run_dir(h.root(), name)
    if run.exists():
        raise distill.DistillError(f"{run} already exists. Pick another name or delete it first.")
    sources = sorted(paths.VOICE_RECORDINGS.glob("*.wav")) if use_recordings else []
    log = FileLog(FEATURE)
    with tempfile.TemporaryDirectory(prefix="distill-voice-") as tmp:
        for n, item in enumerate(uploads or []):
            p = Path(str(item))
            if p.suffix.lower() == ".zip":
                sources += myvoice.unpack_audio_zip(p, Path(tmp) / str(n))
            elif p.suffix.lower() in myvoice.AUDIO_SUFFIXES and p.is_file():
                sources.append(p)
            else:
                raise distill.DistillError(f"Not an audio file or zip: {p.name}")
        if not sources:
            raise distill.DistillError(f"No audio: record takes into {paths.VOICE_RECORDINGS} or upload files or a zip.")
        synthetic = myvoice.synthetic_matches(sources, _synthetic_dirs())
        if synthetic:
            raise distill.DistillError("Refused: these clips are studio-made (synthetic or converted), not recordings: "
                                       + ", ".join(p.name for p in synthetic[:5]))
        ffmpeg = voice.find_ffmpeg()
        audio = run / "audio"
        audio.mkdir(parents=True)
        try:
            for n, src in enumerate(sources, 1):
                out = audio / f"clip_{n:04d}.wav"
                proc = h.RUN(myvoice.to_wav_command(ffmpeg, src, out), {}, str(audio))
                if proc.returncode != 0 or not out.is_file():
                    raise distill.DistillError(f"ffmpeg could not read {src.name}: {voice._text_tail(proc.stderr)}")
                log("create", out, f"copy of {src.name}")
            seconds = myvoice.audio_seconds(audio)
        except Exception:
            shutil.rmtree(run)
            log("delete", run, "removed: the audio could not be collected")
            raise
    prov = distill.provenance(synthetic=False, label="My own recordings", clips=len(sources), seconds=round(seconds, 1))
    distill.write_json(run / "provenance.json", prov, log, "audio provenance")
    return log.result(f"{myvoice.verdict(seconds)}\n{len(sources)} clip(s) in {audio}."), h.dropdown("myvoice")


def _set(name) -> Path:
    if not name:
        raise distill.DistillError("Pick a voice (collect the audio first).")
    run = distill.child(h.root(), "myvoice", name)
    distill.load_provenance(run)
    return run


def voice_info(name) -> str:
    if not name:
        return "No voice selected."
    try:
        run = _set(name)
        state = h._run_state(run)
        rate = state.get("sample_rate")
        sliced = len(list((run / "exp" / "sliced_audios").glob("*.wav")))
        features = len(list((run / "exp" / "extracted").glob("*.npy")))
        return (f"{run}\n{myvoice.verdict(myvoice.audio_seconds(run / 'audio'))}\n"
                f"sliced: {sliced} segments{f' at {rate} Hz' if rate else ''}; features: {features}; "
                f"usable models: {len(myvoice.weights(run)) if (run / 'exp').is_dir() else 0}")
    except distill.DistillError as exc:
        return str(exc)


def _ready(run: Path, rate) -> int:
    rate = myvoice.check_rate(rate)
    distill.require_engine(h.root(), myvoice.ENGINE)
    myvoice.require_files(h.root(), rate)
    if h.is_running(run):
        raise distill.DistillError("That voice is training. Stop it first.")
    return rate


def _save_state(run: Path, log: FileLog, **changes) -> None:
    distill.write_json(run / "train.json", {**h._run_state(run), **changes}, log, "state of this voice training")


def _stage(cmd: list[str], run: Path, log: FileLog):
    """Run one preparation script and yield its last lines."""
    cfg = h.root() / "applio-config"
    cfg.mkdir(parents=True, exist_ok=True)
    seen = [f"$ {voice.format_command(cmd, {})}"]
    yield seen[0]
    for line in h.STREAM(cmd, myvoice.train_env(h.root(), run), str(myvoice.source_dir(h.root()))):
        seen = [*seen[-30:], line]
        yield "\n".join(seen)


@h.guard
def preprocess(name, rate):
    run = _set(name)
    rate = _ready(run, rate)
    used = h._run_state(run).get("sample_rate")
    if used and used != rate and any((run / "exp" / "sliced_audios").glob("*.wav")):
        raise distill.DistillError(f"This voice was sliced at {used} Hz. Keep that rate, or collect a new voice for {rate} Hz.")
    log = FileLog(FEATURE)
    (run / "exp").mkdir(exist_ok=True)
    _save_state(run, log, sample_rate=rate, extracted=False)
    yield from _stage(myvoice.preprocess_command(h.root(), run, rate), run, log)
    sliced = len(list((run / "exp" / "sliced_audios").glob("*.wav")))
    if not sliced:
        raise distill.DistillError("No segments were produced. Read the output above.")
    log("create", run / "exp" / "sliced_audios", "sliced audio (the folder; its files are not listed one by one)")
    yield log.result(f"Sliced into {sliced} segments at {rate} Hz. Next: extract pitch and features.")


@h.guard
def extract(name, rate, accelerator):
    run = _set(name)
    rate = _ready(run, rate)
    if h._run_state(run).get("sample_rate") != rate or not list((run / "exp" / "sliced_audios").glob("*.wav")):
        raise distill.DistillError(f"Slice the audio at {rate} Hz first.")
    log = FileLog(FEATURE)
    yield from _stage(myvoice.extract_command(h.root(), run, rate, accelerator), run, log)
    if not (run / "exp" / "filelist.txt").is_file():
        raise distill.DistillError("Extraction did not write filelist.txt. Read the output above.")
    for sub in ("f0", "f0_voiced", "extracted"):
        log("create", run / "exp" / sub, "extracted data (the folder; its files are not listed one by one)")
    log("create", run / "exp" / "filelist.txt", "training list")
    _save_state(run, log, extracted=True)
    yield log.result("Features extracted. Next: train.")


def _train_command(run: Path, rate, epochs, batch, save_every, accelerator) -> list[str]:
    return myvoice.train_command(h.root(), run, rate, epochs, batch, save_every, accelerator)


@h.guard
def show_train(name, rate, epochs, batch, save_every, accelerator) -> str:
    run = _set(name)
    cmd = _train_command(run, rate, epochs, batch, save_every, accelerator)
    return (voice.format_command(cmd, myvoice.train_env(h.root(), run)) + f"\n\nworking folder and log: {run}\n"
            "Training runs only on this Mac; nothing is uploaded.")


@h.guard
def start_training(name, rate, epochs, batch, save_every, accelerator):
    run = _set(name)
    rate = _ready(run, rate)
    state = h._run_state(run)
    if state.get("sample_rate") != rate or not state.get("extracted"):
        raise distill.DistillError(f"Slice and extract at {rate} Hz first.")
    cmd = _train_command(run, rate, epochs, batch, save_every, accelerator)
    h.require_no_training()
    how = myvoice.resume_state(run)
    log = FileLog(FEATURE)
    logfile = run / "train.log"
    log("update" if logfile.exists() else "create", logfile, "training log (the trainer appends to it)")
    env = myvoice.train_env(h.root(), run)
    with logfile.open("a", encoding="utf-8") as fh:
        fh.write(f"$ {voice.format_command(cmd, env)}\n")
    pid = h.SPAWN(cmd, env, str(myvoice.source_dir(h.root())), logfile)
    _save_state(run, log, pid=pid, command=cmd)
    return log.result(f"Training {'resumed from the last checkpoint' if how == 'resume' else 'started'}, process id {pid}.")


def _sync_files(run: Path) -> None:
    state = h._run_state(run)
    now = {str(p) for p in (run / "exp").glob("*.pth")}
    seen = set(state.get("seen", []))
    for p in sorted(now - seen):
        ledger.record("create", p, feature=FEATURE, note="written by the trainer")
    for p in sorted(seen - now):
        ledger.record("delete", p, feature=FEATURE, note="removed by the trainer")
    if now != seen:
        (run / "train.json").write_text(json.dumps({**state, "seen": sorted(now)}, indent=2) + "\n", encoding="utf-8")


def train_status(name) -> tuple[str, str]:
    try:
        run = myvoice.run_dir(h.root(), name)
    except distill.DistillError:
        return "No voice selected.", ""
    logfile = run / "train.log"
    if not logfile.is_file():
        return f"Not started ({run}).", ""
    _sync_files(run)
    head, tail = h.log_state(run, logfile)
    found = myvoice.weights(run)
    return f"{head}\nlog: {logfile}\nusable models: {len(found)}" + (f", newest {found[0]}" if found else ""), tail


@h.guard
def stop_training(name):
    run = myvoice.run_dir(h.root(), name)
    if not h.is_running(run):
        return "Nothing to stop: that voice has no live process."
    pid = int(h._run_state(run)["pid"])
    h.KILL(pid)
    return f"Sent stop to process id {pid}. Start again to resume from the last saved checkpoint."


@h.guard
def build_model(name):
    """Build the .index and put model, index and record into models/<name>, through the same safe load as any model."""
    run = _set(name)
    state = h._run_state(run)
    _ready(run, state.get("sample_rate"))
    found = myvoice.weights(run)
    if not found:
        raise distill.DistillError("No trained model yet. Train at least until the first save.")
    distill.require_engine(h.root(), "rvc")  # it does the safe load check
    target = h.root() / "models" / run.name
    if target.exists():
        raise distill.DistillError(f"{target} already exists. Delete it on the voice model step first.")
    log = FileLog(FEATURE)
    index = run / "exp" / "exp.index"
    index.unlink(missing_ok=True)  # the script skips an existing one, which may be stale
    cmd = myvoice.index_command(h.root(), run)
    proc = h.RUN(cmd, myvoice.train_env(h.root(), run), str(myvoice.source_dir(h.root())))
    if proc.returncode != 0 or not index.is_file():
        raise distill.DistillError(f"Index build failed (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    log("create", index, "feature index")
    prov = {**distill.load_provenance(run), "synthetic": True,
            "label": "AI voice (converted with a voice model), not a real recording", "trained_from": str(found[0])}
    folder = distill.import_model(h.root(), run.name, found[0], index, prov, h.RUN, log)
    return log.result(f"Model saved in {folder}. It is selectable in 'Try 10 clips' (press Refresh).")
