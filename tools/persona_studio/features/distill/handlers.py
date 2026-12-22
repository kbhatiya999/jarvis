"""Distill handlers (plan 101). Everything that runs a process or touches the network goes through the module-level
runners below, which tests replace."""
from __future__ import annotations

import functools
import json
import tempfile
import os
import shutil
import signal
import subprocess
import time
import urllib.request
from pathlib import Path

import gradio as gr

from core import distill, voice
from studio import ledger, paths
from studio.filelog import FileLog

FEATURE = "distill"


def root() -> Path:
    return paths.WORK_DIR / "distill"


# ---- runners (tests replace these)

def _env(extra: dict[str, str]) -> dict[str, str]:
    env = {**os.environ, **{k: v for k, v in extra.items() if k != "PATH_PREPEND"}}
    if extra.get("PATH_PREPEND"):
        env["PATH"] = extra["PATH_PREPEND"] + os.pathsep + env.get("PATH", "")
    return env


def _run(cmd: list[str], env: dict[str, str], cwd: str):
    try:
        return subprocess.run(cmd, env=_env(env), cwd=cwd, capture_output=True, text=True)
    except OSError as exc:
        raise distill.DistillError(f"Could not start {cmd[0]}: {exc}") from exc


_STREAMING: dict[subprocess.Popen, list[str]] = {}  # processes this studio started and is reading from


def _stream(cmd: list[str], env: dict[str, str], cwd: str):
    """Yield the process's output lines; a non-zero exit raises with the last lines. Stopping the iteration kills it."""
    try:
        proc = subprocess.Popen(cmd, env=_env(env), cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    except OSError as exc:
        raise distill.DistillError(f"Could not start {cmd[0]}: {exc}") from exc
    _STREAMING[proc] = cmd
    tail: list[str] = []
    try:
        for line in proc.stdout:
            tail = [*tail[-20:], line.rstrip()]
            yield line.rstrip()
        if proc.wait() != 0:
            raise distill.DistillError(f"Exit {proc.returncode} from: {voice.format_command(cmd, {})}\n" + "\n".join(tail))
    finally:
        _STREAMING.pop(proc, None)
        if proc.poll() is None:
            proc.terminate()


def _fetch(url: str, dest: Path) -> None:
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "persona-studio"}), timeout=60) as r, dest.open("wb") as fh:
        shutil.copyfileobj(r, fh, 1 << 20)


_CHILDREN: dict[int, subprocess.Popen] = {}


def _spawn(cmd: list[str], env: dict[str, str], cwd: str, log: Path) -> int:
    with log.open("a", encoding="utf-8") as fh:
        proc = subprocess.Popen(cmd, env=_env(env), cwd=cwd, stdout=fh, stderr=subprocess.STDOUT, start_new_session=True)
    _CHILDREN[proc.pid] = proc
    return proc.pid


def _command_of(pid: int) -> str:
    child = _CHILDREN.get(pid)
    if child is not None and child.poll() is not None:
        return ""
    out = subprocess.run(["ps", "-ww", "-o", "command=", "-p", str(pid)], capture_output=True, text=True)
    return out.stdout.strip()


def _kill(pid: int) -> None:
    os.killpg(pid, signal.SIGTERM)  # the group is the one this studio started for that training (start_new_session)


RUN, STREAM, FETCH, SPAWN, COMMAND_OF, KILL = _run, _stream, _fetch, _spawn, _command_of, _kill


def guard(fn):
    """Refusals and failures become a message in the UI."""
    if fn.__code__.co_flags & 0x20:  # a generator
        @functools.wraps(fn)
        def gen(*a, **kw):
            try:
                yield from fn(*a, **kw)
            except (voice.VoiceError, OSError) as exc:
                raise gr.Error(str(exc), duration=None) from exc
        return gen

    @functools.wraps(fn)
    def call(*a, **kw):
        try:
            return fn(*a, **kw)
        except (voice.VoiceError, OSError) as exc:
            raise gr.Error(str(exc), duration=None) from exc
    return call


def stamp() -> str:
    return time.strftime("%Y%m%d-%H%M%S") + f"-{time.time_ns() % 1000000:06d}"


def dropdown(kind: str):
    found = distill.names(root(), kind)
    return gr.update(choices=found, value=found[-1] if found else None)


# ---- 1 Engine

def engine_report() -> str:
    lines = [distill.UNVERIFIED, ""]
    for engine, what in (("rvc", "RVC v2 conversion"), ("piper", "Piper training")):
        lines.append(f"{what}: {distill.engine_status(root(), engine).upper()}  ({root() / (engine + '-venv')})")
    base = root() / distill.BASE_CKPT
    lines.append(f"Piper base checkpoint: {'present' if base.is_file() else 'not downloaded'}  ({base})")
    for d in distill.RVC_FILES:
        p = root() / d.dest
        lines.append(f"{d.name}: {'present' if p.is_file() else 'not downloaded'}  ({p})")
    return "\n".join(lines)


def commands_text(engine: str) -> str:
    lines = [distill.show_step(s) for s in distill.setup_steps(root(), engine)]
    if engine == "rvc":
        lines += [f"# then fetch and verify {d.url}\n#   -> {root() / d.dest}" for d in distill.RVC_FILES]
    return "\n".join(lines)


def file_rows(files) -> list[list]:
    return [[d.name, distill.human(d.size), d.licence, d.url, str(root() / d.dest)] for d in files]


@guard
def setup_engine(engine: str):
    """Run the shown commands, then (rvc) fetch the pinned base files."""
    r = root()
    files = distill.RVC_FILES if engine == "rvc" else ()
    clone = (r / "piper1-gpl", "Piper source clone (the folder; its files are not listed one by one)") if engine == "piper" else None
    yield from run_setup(engine, distill.setup_steps(r, engine), files, FETCH, clone)


def run_setup(engine: str, steps, files, fetch, clone=None):
    """Run the setup: the shown commands, then the pinned files, then the ready marker."""
    log = FileLog(FEATURE)
    r = root()
    r.mkdir(parents=True, exist_ok=True)
    logfile = r / "logs" / f"setup-{engine}-{stamp()}.log"
    logfile.parent.mkdir(parents=True, exist_ok=True)
    logfile.write_text("", encoding="utf-8")
    log("create", logfile, f"setup log of the {engine} environment")
    distill.ready_marker(r, engine).unlink(missing_ok=True)
    seen: list[str] = []

    def say(line: str) -> str:
        seen.append(line)
        with logfile.open("a", encoding="utf-8") as fh:
            fh.write(line + "\n")
        return "\n".join(seen[-30:])

    for step in steps:
        yield say(f"$ {distill.show_step(step)}")
        for line in STREAM(step.cmd, step.env, step.cwd):
            yield say(line)
    for d in files:
        yield say(f"fetching {d.url} ({distill.human(d.size)})")
        for line in distill.download_files(r, (d,), fetch, log):
            yield say(line)
    if clone:
        log("create", *clone)
    log("create", r / f"{engine}-venv", f"{engine} environment (the folder; its files are not listed one by one)")
    distill.write_json(distill.ready_marker(r, engine), {"finished": time.strftime("%Y-%m-%d %H:%M:%S")}, log, "setup finished")
    yield say(log.result(f"Setup of {engine} finished."))


# ---- 2 Voice model

@guard
def add_model(name, pth_upload, pth_path, index_upload, index_path, zip_upload=None):
    prov = distill.provenance()
    pth = pth_upload or (pth_path or "").strip()
    index = index_upload or (index_path or "").strip()
    if not pth and not zip_upload:
        raise distill.DistillError("Upload a zip or a .pth file, or type the .pth's full path.")
    if pth and zip_upload:
        raise distill.DistillError("Give either a zip or a .pth, not both.")
    log = FileLog(FEATURE)
    with tempfile.TemporaryDirectory(prefix="distill-zip-") as tmp:  # removed afterwards; import_model keeps its own copy
        if zip_upload:
            pth, index = distill.unpack_model_zip(Path(str(zip_upload)), Path(tmp))
        folder = distill.import_model(root(), name, pth, index, prov, RUN, log)
    return log.result(f"Model saved in {folder}. It loaded with weights_only=True."), dropdown("models")


def model_info(name) -> str:
    if not name:
        return "No model selected."
    try:
        folder = distill.child(root(), "models", name)
        return f"{folder}\n" + json.dumps(distill.load_provenance(folder), indent=2)
    except distill.DistillError as exc:
        return str(exc)


# ---- 3 and 4: conversion

TRY_COUNT = 10


def source_choices() -> list[str]:
    return [str(paths.VOICE_DATASET), str(paths.VOICE_RECORDINGS)]


def _prepare(model, source, pitch, index_rate, f0_method):
    if not model:
        raise distill.DistillError("Pick a voice model (add one on step 3). None is preselected.")
    pth, idx, prov = distill.model_files(root(), model)
    if str(source) not in source_choices():
        raise distill.DistillError("The source folder must be one of the two listed voice folders.")
    clips = distill.source_clips(Path(source))
    if not clips:
        raise distill.DistillError(f"No clips with text in {source} (it needs metadata.csv and the wav files).")
    return pth, idx, prov, clips, distill.settings(Path(source), model, prov, pitch, index_rate, f0_method)


def show_convert(model, source, pitch, index_rate, f0_method) -> str:
    cmd = distill.convert_command(root(), root() / "<output folder>" / "jobs.json")
    return (voice.format_command(cmd, {}) + f"\n\nsource: {source}\nmodel: {root() / 'models' / str(model or '<pick one>')}\n"
            f"settings in jobs.json: pitch={int(pitch or 0)} index_rate={index_rate} f0_method={f0_method} output=22050 Hz mono 16-bit")


def _convert(folder: Path, pth, idx, cfg, clips, prov, log: FileLog):
    """Convert the clips that have no output yet; yields (done, total, last path). Metadata is kept current."""
    r = root()
    todo = [(wav, folder / "wavs" / f"{s}.wav") for s, wav, _ in clips if not (folder / "wavs" / f"{s}.wav").is_file()]
    done = len(clips) - len(todo)
    yield done, len(clips), ""
    if not todo:
        return
    distill.require_engine(r, "rvc")
    distill.require_base_files(r)
    distill.write_json(folder / "provenance.json", prov, log, "copy of the provenance record")
    jobs = distill.write_json(folder / "jobs.json", distill.jobs_payload(r, pth, idx, cfg, todo), log, "conversion job list")
    expected = {str(b) for _, b in todo}
    try:
        for line in STREAM(distill.convert_command(r, jobs), {}, str(r)):
            if not line.startswith("STUDIO-DONE "):
                continue
            out = json.loads(line[len("STUDIO-DONE "):])["out"]
            if out in expected:
                expected.discard(out)
                log("create", out, "converted clip")
                done += 1
                distill.write_metadata(folder, clips)
                yield done, len(clips), out
    finally:
        if folder.is_dir():
            existed = (folder / "metadata.csv").is_file()
            distill.write_metadata(folder, clips)
            log("update" if existed else "create", folder / "metadata.csv", "rows for the converted clips")
    if expected:
        raise distill.DistillError(f"The converter finished but {len(expected)} clip(s) were not produced. Run again to retry them.")


def _pair_updates(pairs: list[tuple[Path, Path]]) -> list:
    out = []
    for i in range(TRY_COUNT):
        a, b = pairs[i] if i < len(pairs) else (None, None)
        out += [gr.update(visible=a is not None, value=str(a) if a else None, label=f"source: {a}" if a else "source"),
                gr.update(visible=b is not None, value=str(b) if b else None, label=f"converted: {b}" if b else "converted")]
    return out


@guard
def try_ten(model, source, pitch, index_rate, f0_method):
    pth, idx, prov, clips, cfg = _prepare(model, source, pitch, index_rate, f0_method)
    clips = clips[:TRY_COUNT]
    log = FileLog(FEATURE)
    folder = root() / "tries" / stamp()
    distill.require_engine(root(), "rvc")
    distill.require_base_files(root())
    (folder / "wavs").mkdir(parents=True)
    distill.write_json(folder / "convert.json", cfg, log, "settings of this try")
    blank = _pair_updates([])
    for done, total, _ in _convert(folder, pth, idx, cfg, clips, prov, log):
        yield [f"converting {done} of {total} into {folder}", *blank]
    pairs = [(wav, folder / "wavs" / f"{s}.wav") for s, wav, _ in clips]
    yield [log.result(f"Converted {len(pairs)} clips into {folder}."), *_pair_updates(pairs)]


@guard
def convert_all(name, model, source, pitch, index_rate, f0_method):
    pth, idx, prov, clips, cfg = _prepare(model, source, pitch, index_rate, f0_method)
    folder = distill.converted_folder(root(), name, cfg)
    distill.require_engine(root(), "rvc")
    distill.require_base_files(root())
    log = FileLog(FEATURE)
    (folder / "wavs").mkdir(parents=True, exist_ok=True)
    if not (folder / "convert.json").is_file():
        distill.write_json(folder / "convert.json", cfg, log, "settings of this dataset")
    done = total = 0
    for done, total, last in _convert(folder, pth, idx, cfg, clips, prov, log):
        yield f"{done} of {total} clips  ({folder})\n{last}", gr.update()
    yield log.result(f"Dataset complete: {done} of {total} clips in {folder}. The source folder was not changed."), dropdown("converted")


def stop_conversion() -> str:
    """Terminate the converter processes this studio started (by their own handles). Finished clips stay."""
    mine = [p for p, cmd in list(_STREAMING.items()) if str(distill.RVC_SCRIPT) in cmd and p.poll() is None]
    for p in mine:
        p.terminate()
    ids = ", ".join(str(p.pid) for p in mine)
    return f"Stopped converter process id {ids}. Run again to resume." if mine else "No conversion is running."


# ---- 5 Train

@guard
def download_base():
    log = FileLog(FEATURE)
    lines = distill.download_files(root(), distill.PIPER_FILES, FETCH, log)
    return log.result("\n".join(lines))


def _dataset(name) -> tuple[Path, dict]:
    if not name:
        raise distill.DistillError("Pick a converted dataset (make one on step 5).")
    folder = distill.child(root(), "converted", name)
    return folder, distill.load_provenance(folder)


@guard
def check_dataset(name):
    folder, _ = _dataset(name)
    return distill.dataset_check(folder)


def _run_state(run: Path) -> dict:
    try:
        return json.loads((run / "train.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def is_running(run: Path) -> bool:
    pid = _run_state(run).get("pid")
    return bool(pid) and str(run) in COMMAND_OF(int(pid))  # a reused process id does not carry this run's folder


def require_no_training() -> None:
    """One training at a time, of either kind."""
    for kind in ("train", "myvoice"):
        for other in distill.names(root(), kind):
            if is_running(root() / kind / other):
                raise distill.DistillError(f"Training '{other}' is already running. Stop it first.")


def _command(dataset, run_name, epochs, batch, accelerator) -> tuple[Path, list[str]]:
    folder, _ = _dataset(dataset)
    run = root() / "train" / distill.safe_name(run_name)
    last = [c for c in distill.checkpoints(run) if c.name.startswith("last")] if run.is_dir() else []
    return run, distill.train_command(root(), folder, run, run.name, epochs, batch, accelerator, last[0] if last else None)


@guard
def show_train(dataset, run_name, epochs, batch, accelerator) -> str:
    run, cmd = _command(dataset, run_name, epochs, batch, accelerator)
    return (voice.format_command(cmd, distill.TRAIN_ENV) + f"\n\nworking folder and log: {run}\n"
            "Training runs only on this Mac; nothing is uploaded.")


@guard
def start_training(dataset, run_name, epochs, batch, accelerator):
    run, cmd = _command(dataset, run_name, epochs, batch, accelerator)
    folder, prov = _dataset(dataset)
    distill.require_engine(root(), "piper")
    base = root() / distill.BASE_CKPT
    if not base.is_file() or base.stat().st_size != distill.PIPER_FILES[0].size:
        raise distill.DistillError(f"Download the base checkpoint first ({base}).")
    report = distill.dataset_check(folder)
    if not report["ok"]:
        raise distill.DistillError("The dataset is not ready: " + "; ".join(report["problems"]))
    require_no_training()
    state = _run_state(run)
    if state and state.get("dataset") != str(folder):
        raise distill.DistillError(f"{run} was started on {state.get('dataset')}. Use a new run name for another dataset.")
    log = FileLog(FEATURE)
    run.mkdir(parents=True, exist_ok=True)
    distill.write_json(run / "provenance.json", prov, log, "copy of the provenance record")
    logfile = run / "train.log"
    log("update" if logfile.exists() else "create", logfile, "training log (the trainer appends to it)")
    with logfile.open("a", encoding="utf-8") as fh:
        fh.write(f"$ {voice.format_command(cmd, distill.TRAIN_ENV)}\n")
    pid = SPAWN(cmd, distill.TRAIN_ENV, str(run), logfile)
    distill.write_json(run / "train.json", {"pid": pid, "dataset": str(folder), "command": cmd, "seen": state.get("seen", [])},
                       log, "process id and command of the training")
    return log.result(f"Training started, process id {pid}.")


def _sync_files(run: Path) -> None:
    """The trainer writes and rotates files by itself: put what appeared or vanished since last time in the ledger."""
    state = _run_state(run)
    if not state:
        return
    now = {str(p) for p in distill.checkpoints(run)}
    now |= {str(p) for p in (run / "config.json", run / "cache") if p.exists()}
    seen = set(state.get("seen", []))
    for p in sorted(now - seen):
        ledger.record("create", p, feature=FEATURE, note="written by the trainer")
    for p in sorted(seen - now):
        ledger.record("delete", p, feature=FEATURE, note="removed by the trainer (checkpoint rotation)")
    if now != seen:
        (run / "train.json").write_text(json.dumps({**state, "seen": sorted(now)}, indent=2) + "\n", encoding="utf-8")


def train_status(run_name) -> tuple[str, str]:
    """(state line, last lines of the log)."""
    try:
        run = root() / "train" / distill.safe_name(run_name)
    except distill.DistillError:
        return "No run selected.", ""
    logfile = run / "train.log"
    if not logfile.is_file():
        return f"Not started ({run}).", ""
    _sync_files(run)
    head, tail = log_state(run, logfile)
    ckpts = distill.checkpoints(run)
    return f"{head}\nlog: {logfile}\ncheckpoints: {len(ckpts)}" + (f", newest {ckpts[0]}" if ckpts else ""), tail


def log_state(run: Path, logfile: Path) -> tuple[str, str]:
    """(running, finished or not; the last lines of the log)."""
    with logfile.open("rb") as fh:
        fh.seek(max(0, logfile.stat().st_size - 8000))
        tail = "\n".join(fh.read().decode("utf-8", "replace").replace("\r", "\n").splitlines()[-40:])
    if is_running(run):
        head = f"RUNNING, process id {_run_state(run).get('pid')}"
    else:
        last = tail.rfind("STUDIO-FINISHED train ")
        head = "FINISHED" if last >= 0 and tail[last:].startswith("STUDIO-FINISHED train ok") else "NOT RUNNING (stopped or failed: read the log)"
    return head, tail


@guard
def stop_training(run_name):
    run = root() / "train" / distill.safe_name(run_name)
    if not is_running(run):
        return "Nothing to stop: that run has no live process."
    pid = int(_run_state(run)["pid"])
    KILL(pid)
    return f"Sent stop to process id {pid} (the training of {run}). Start again to resume from the last checkpoint."


# ---- 6 Test and export

def checkpoint_choices(run_name):
    try:
        found = [str(p) for p in distill.checkpoints(distill.child(root(), "train", run_name))]
    except distill.DistillError:
        found = []
    return gr.update(choices=found, value=found[0] if found else None)


@guard
def export(run_name, ckpt):
    run = distill.child(root(), "train", run_name)
    prov = distill.load_provenance(run)
    found = distill.checkpoints(run)
    if not ckpt and found:
        ckpt = str(found[0])  # empty = the newest (the Bruno flow sends none)
    if not ckpt or Path(ckpt) not in found:
        raise distill.DistillError("Pick a checkpoint of that run.")
    if is_running(run):
        raise distill.DistillError("Stop the training (or wait for it) before exporting.")
    distill.require_engine(root(), "piper")
    if not (run / "config.json").is_file():
        raise distill.DistillError(f"Missing {run / 'config.json'} (the trainer writes it).")
    out = root() / "export" / run.name
    onnx, cfg = out / f"{run.name}.onnx", out / f"{run.name}.onnx.json"
    out.mkdir(parents=True, exist_ok=True)
    existed = {p: p.exists() for p in (onnx, cfg)}
    part = out / f"{run.name}.part.onnx"
    cmd = distill.export_command(root(), Path(ckpt), part)
    proc = RUN(cmd, {}, str(out))
    if proc.returncode != 0 or not part.is_file():
        part.unlink(missing_ok=True)
        raise distill.DistillError(f"Export failed (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    part.replace(onnx)
    shutil.copyfile(run / "config.json", cfg)
    log = FileLog(FEATURE)
    for p in (onnx, cfg):
        log("update" if existed[p] else "create", p, f"exported from {ckpt}")
    distill.write_json(out / "provenance.json", {**prov, "checkpoint": str(ckpt)}, log, "copy of the provenance record")
    return log.result(f"Exported. Command: {voice.format_command(cmd, {})}"), dropdown("export")


@guard
def synthesize(voice_name, text):
    text = " ".join((text or "").split())
    if not text:
        raise distill.DistillError("Type a line to say.")
    if not voice_name:
        raise distill.DistillError("Export a voice first.")
    out = distill.child(root(), "export", voice_name)
    distill.load_provenance(out)
    onnx = out / f"{out.name}.onnx"
    if not onnx.is_file() or not Path(f"{onnx}.json").is_file():
        raise distill.DistillError(f"Missing {onnx} or its .json. Export again.")
    distill.require_engine(root(), "piper")
    name = stamp()
    wav, txt = out / "tries" / f"{name}.wav", out / "tries" / f"{name}.txt"
    txt.parent.mkdir(exist_ok=True)
    txt.write_text(text + "\n", encoding="utf-8")
    log = FileLog(FEATURE)
    log("create", txt, "the typed line")
    cmd = distill.synth_command(root(), onnx, txt, wav)
    proc = RUN(cmd, {}, str(out))
    if proc.returncode != 0 or not wav.is_file():
        raise distill.DistillError(f"Synthesis failed (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    log("create", wav, "synthesized line (AI voice)")
    return str(wav), log.result(f"voice: {onnx}\nconfig: {onnx}.json\ncommand: {voice.format_command(cmd, {})}")


# ---- 8 Say it: type a line, hear it, with any exported or imported Piper voice

@guard
def import_voice(name, onnx_upload, cfg_upload, onnx_path, cfg_path):
    """Bring in a Piper voice made elsewhere (a .onnx and its .json) so it can be used here and in Say it. Copied, never moved."""
    onnx = Path(str(onnx_upload or (onnx_path or "").strip() or ""))
    cfg = Path(str(cfg_upload or (cfg_path or "").strip() or f"{onnx}.json"))
    if not str(onnx).strip(". "):
        raise distill.DistillError("Upload a .onnx or type its full path.")
    distill.check_onnx_pair(onnx, cfg)
    folder = root() / "export" / distill.safe_name(name)
    if folder.exists():
        raise distill.DistillError(f"{folder} already exists. Pick another name, or delete that voice first.")
    log = FileLog(FEATURE)
    folder.mkdir(parents=True)
    dest = folder / f"{folder.name}.onnx"
    shutil.copyfile(onnx, dest)
    log("create", dest, f"copied from {onnx}")
    shutil.copyfile(cfg, Path(f"{dest}.json"))
    log("create", Path(f"{dest}.json"), f"copied from {cfg}")
    distill.write_json(folder / "provenance.json", {
        "synthetic": True, "label": "AI voice (a Piper voice brought in from elsewhere), not a real recording",
        "imported_from": str(onnx), "onnx_sha256": distill.sha256(dest),
    }, log, "provenance of the imported voice")
    return log.result(f"Voice saved in {folder}."), dropdown("export")


@guard
def say(voice_name, text, speed, noise, noise_w, pause):
    text = " ".join((text or "").split())
    if not text:
        raise distill.DistillError("Type a line to say.")
    if not voice_name:
        raise distill.DistillError("Pick a voice: one you exported in step 7, or bring one in below.")
    out = distill.child(root(), "export", voice_name)
    distill.load_provenance(out)
    onnx = out / f"{out.name}.onnx"
    if not onnx.is_file() or not Path(f"{onnx}.json").is_file():
        raise distill.DistillError(f"Missing {onnx} or its .json. Export or bring the voice in again.")
    distill.require_engine(root(), "piper")
    name = stamp()
    wav, txt = out / "tries" / f"{name}.wav", out / "tries" / f"{name}.txt"
    txt.parent.mkdir(exist_ok=True)
    txt.write_text(text + "\n", encoding="utf-8")
    log = FileLog(FEATURE)
    log("create", txt, "the typed line")
    cmd = distill.synth_command(root(), onnx, txt, wav, speed=float(speed or 1.0), noise=noise, noise_w=noise_w, pause=float(pause or 0))
    proc = RUN(cmd, {}, str(out))
    if proc.returncode != 0 or not wav.is_file():
        raise distill.DistillError(f"Speech failed (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    log("create", wav, "spoken line (AI voice)")
    return str(wav), log.result(f"voice: {onnx}\ncommand: {voice.format_command(cmd, {})}")


# ---- 8b Say it in a converted voice: a plain voice reads the line, the voice model re-speaks it

def mac_voices() -> list[str]:
    """The voices of the Mac's own speech engine (`say`), as 'Name' (the language is in the listing)."""
    try:
        out = subprocess.run(["say", "-v", "?"], capture_output=True, text=True, timeout=15).stdout
    except (OSError, subprocess.SubprocessError):
        return []
    names = []
    for line in out.splitlines():
        head = line.split("#")[0].rstrip()
        parts = head.rsplit(None, 1)
        if len(parts) == 2:
            names.append(f"{parts[0].strip()}  ({parts[1]})")
    return names


def _run_rvc_job(folder: Path, pth: Path, idx: Path | None, prov: dict, cfg: dict, src: Path, out: Path, log: FileLog) -> Path:
    distill.write_json(folder / "convert.json", cfg, log, "settings of this line")
    distill.write_json(folder / "provenance.json", prov, log, "copy of the provenance record")
    jobs = distill.write_json(folder / "jobs.json", distill.jobs_payload(root(), pth, idx, cfg, [(src, out)]), log, "conversion job")
    for line in STREAM(distill.convert_command(root(), jobs), {}, str(root())):
        pass
    if not out.is_file():
        raise distill.DistillError("The converter finished but produced no audio. See the log of step 4 for the usual causes.")
    return jobs


@guard
def convert_wav(model, src_wav, pitch, index_rate, f0_method):
    """Convert an existing WAV file with the voice model (22050 Hz mono wav)."""
    src = Path(str(src_wav))
    if not src.is_file():
        raise distill.DistillError(f"Source audio file not found: {src}")
    if not model:
        raise distill.DistillError("Pick a voice model (add one on step 3). None is preselected.")
    pth, idx, prov = distill.model_files(root(), model)
    cfg = distill.settings(src.parent, model, prov, pitch, index_rate, f0_method)
    distill.require_engine(root(), "rvc")
    distill.require_base_files(root())
    folder = root() / "tries" / stamp()
    (folder / "wavs").mkdir(parents=True)
    log = FileLog(FEATURE)
    out = folder / "wavs" / "line.wav"
    jobs = _run_rvc_job(folder, pth, idx, prov, cfg, src, out, log)
    log("create", out, "the converted clip in the voice model (AI voice)")
    return str(out), log.result(f"model: {pth}\nconverted with: {voice.format_command(distill.convert_command(root(), jobs), {})}")


@guard
def say_in_voice(model, text, base, pitch, index_rate, f0_method):
    """Text to speech in the voice model: the Mac reads the line plainly, then the voice model converts it (22050 Hz mono wav)."""
    text = " ".join((text or "").split())
    if not text:
        raise distill.DistillError("Type a line to say.")
    if not model:
        raise distill.DistillError("Pick a voice model (add one on step 3). None is preselected.")
    if not base:
        raise distill.DistillError("Pick the plain voice that reads the line first.")
    pth, idx, prov = distill.model_files(root(), model)
    cfg = distill.settings(root() / "models" / model, model, prov, pitch, index_rate, f0_method)
    distill.require_engine(root(), "rvc")
    distill.require_base_files(root())
    folder = root() / "tries" / stamp()
    (folder / "wavs").mkdir(parents=True)
    log = FileLog(FEATURE)
    txt, plain, out = folder / "line.txt", folder / "plain.wav", folder / "wavs" / "line.wav"
    txt.write_text(text + "\n", encoding="utf-8")
    log("create", txt, "the typed line")
    say_cmd = ["say", "-v", base.split("  (")[0], "-o", str(plain), "--file-format=WAVE", "--data-format=LEI16@22050", "-f", str(txt)]
    proc = RUN(say_cmd, {}, str(folder))
    if proc.returncode != 0 or not plain.is_file():
        raise distill.DistillError(f"The Mac could not read the line (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    log("create", plain, "the line read by the plain voice (not the target voice)")
    jobs = _run_rvc_job(folder, pth, idx, prov, cfg, plain, out, log)
    log("create", out, "the line in the voice model (AI voice)")
    return str(plain), str(out), log.result(f"model: {pth}\nconverted with: {voice.format_command(distill.convert_command(root(), jobs), {})}")


# ---- 5b A dataset from typed lines: plain voice reads each line, the voice model re-speaks it (no recordings needed)

CORPUS = Path(__file__).resolve().parents[2] / "voice" / "corpus_coach_en.txt"


def starter_text() -> str:
    try:
        return CORPUS.read_text(encoding="utf-8").strip()
    except OSError:
        return ""


@guard
def dataset_from_text(name, model, base, pitch, index_rate, f0_method, lines):
    """One line per clip. Writes converted/<name>/ (wavs, metadata.csv) like Convert all, so it can be checked and trained on (step 6)."""
    rows = [" ".join(x.split()) for x in ((lines or "").strip() or starter_text()).splitlines()]  # empty = the starter lines (the Bruno flow sends none)
    rows = [x for x in rows if x]
    if len(rows) < distill.MIN_CLIPS:
        raise distill.DistillError(f"Give at least {distill.MIN_CLIPS} lines (one per line). Piper voices need far more for a good result.")
    if not model:
        raise distill.DistillError("Pick a voice model (add one on step 3). None is preselected.")
    if not base:
        raise distill.DistillError("Pick the plain voice that reads the lines first.")
    pth, idx, prov = distill.model_files(root(), model)
    cfg = {**distill.settings(root() / "models" / model, model, prov, pitch, index_rate, f0_method), "source": "typed lines", "base_voice": base.split("  (")[0]}
    folder = root() / "converted" / distill.safe_name(name)
    record = folder / "convert.json"
    if folder.exists():
        try:
            old = json.loads(record.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            raise distill.DistillError(f"{folder} exists but has no convert.json. Pick another name.") from None
        if old != cfg:
            raise distill.DistillError(f"{folder} was made with different settings ({record}). Pick another name, so voices are not mixed.")
    distill.require_engine(root(), "rvc")
    distill.require_base_files(root())
    log = FileLog(FEATURE)
    (folder / "wavs").mkdir(parents=True, exist_ok=True)
    (folder / "plain").mkdir(exist_ok=True)
    if not record.is_file():
        distill.write_json(record, cfg, log, "settings of this dataset")
    distill.write_json(folder / "text.json", {"lines": rows}, log, "the typed lines")
    clips = []
    for i, text in enumerate(rows, 1):
        stem = f"line_{i:04d}"
        plain = folder / "plain" / f"{stem}.wav"
        clips.append((stem, plain, text))
        if plain.is_file() or (folder / "wavs" / f"{stem}.wav").is_file():
            continue
        tmp = folder / "plain" / f"{stem}.txt"
        tmp.write_text(text + "\n", encoding="utf-8")
        cmd = ["say", "-v", cfg["base_voice"], "-o", str(plain), "--file-format=WAVE", "--data-format=LEI16@22050", "-f", str(tmp)]
        proc = RUN(cmd, {}, str(folder))
        tmp.unlink(missing_ok=True)
        if proc.returncode != 0 or not plain.is_file():
            raise distill.DistillError(f"The Mac could not read line {i} (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
        log("create", plain, f"line {i} read by the plain voice")
        yield f"reading line {i} of {len(rows)}", gr.update()
    done = total = 0
    for done, total, last in _convert(folder, pth, idx, cfg, clips, prov, log):
        yield f"converting {done} of {total}  ({folder})", gr.update()
    yield log.result(f"Dataset complete: {done} of {total} clips in {folder}. Next: step 6, check it and train."), dropdown("converted")


# ---- 9 Put the voice in the phone app: the files the on-device engine reads, written into the app's git-ignored assets

PHONE_ASSETS = Path(__file__).resolve().parents[4] / "app" / "src" / "main" / "assets" / "voice-local"
PREPARE_PHONE = Path(__file__).resolve().parents[2] / "voice" / "prepare_phone.py"
EXPORT_RVC_ONNX = Path(__file__).resolve().parents[2] / "voice" / "export_rvc_onnx.py"
PHONE_RVC_FILES = ("generator.onnx", "contentvec.onnx", "rvc.json")


@guard
def prepare_phone(voice_name, display_name):
    """model.onnx (+ metadata), tokens.txt, espeak-ng-data and voice.json under app/src/main/assets/voice-local/<id>/. That folder is git-ignored: the voice rides in the owner's own APK build only."""
    src = distill.child(root(), "export", voice_name)
    prov = distill.load_provenance(src)
    onnx = src / f"{src.name}.onnx"
    if not onnx.is_file() or not Path(f"{onnx}.json").is_file():
        raise distill.DistillError(f"Missing {onnx} or its .json. Export first.")
    distill.require_engine(root(), "piper")
    espeak = root() / "piper1-gpl" / "src" / "piper_tts" / "espeak-ng-data"
    if not espeak.is_dir():
        raise distill.DistillError(f"Missing {espeak}: run the step 1 setup for the Piper engine.")
    out = PHONE_ASSETS / "martin"
    log = FileLog(FEATURE)
    cmd = [str(distill.venv_python(root(), "piper")), str(PREPARE_PHONE), "prepare", str(onnx), f"{onnx}.json", str(out), str(espeak)]
    proc = RUN(cmd, {}, str(root()))
    if proc.returncode != 0 or not (out / "model.onnx").is_file():
        raise distill.DistillError(f"Preparing failed (exit {proc.returncode}): {voice._text_tail(proc.stderr)}")
    for name in ("model.onnx", "tokens.txt", "voice.json"):
        log("update", out / name, f"prepared from {onnx.name} for the phone app")
    log("update", out / "espeak-ng-data", "copied from the Piper install (folder)")
    return log.result(f"Ready for the app build: {out}\nsize of model.onnx: {(out / 'model.onnx').stat().st_size} bytes. It is git-ignored; the next app build bundles it.")


@guard
def prepare_phone_rvc(model_name):
    """Export the selected RVC v2 voice model and ContentVec embedder to ONNX under work/distill/phone/rvc/ (git-ignored)."""
    if not model_name:
        raise distill.DistillError("Pick a voice model (add one on step 3). None is preselected.")
    r = root()
    pth, _, _ = distill.model_files(r, model_name)
    distill.require_engine(r, "rvc")
    distill.require_base_files(r)
    out = r / "phone" / "rvc"
    out.mkdir(parents=True, exist_ok=True)
    existed = {name: (out / name).exists() for name in PHONE_RVC_FILES}
    cmd = [str(distill.venv_python(r, "rvc")), str(EXPORT_RVC_ONNX), "export", str(pth), str(r / "engine"), str(out)]
    proc = RUN(cmd, {}, str(r))
    missing = [name for name in PHONE_RVC_FILES if not (out / name).is_file()]
    if proc.returncode != 0 or missing:
        raise distill.DistillError(f"Export failed (exit {proc.returncode}): {voice._text_tail(proc.stderr or proc.stdout)}")
    log = FileLog(FEATURE)
    lines = ["Ready for phone push (under work/, git-ignored):"]
    for name in PHONE_RVC_FILES:
        p = out / name
        log("update" if existed[name] else "create", p, "exported ONNX voice converter file for the phone")
        lines.append(f"{name}: {p.stat().st_size} bytes")
    return log.result("\n".join(lines))


# ---- V1 Prepare guided-page wrappers (111/1.12a; do not take over existing api_names)

def prepare_base_status() -> str:
    """One-line-per-file status for the base files that engine_report checks."""
    r = root()
    base = r / distill.BASE_CKPT
    lines = [f"Piper base checkpoint: {'present' if base.is_file() else 'not downloaded'}"]
    for d in distill.RVC_FILES:
        lines.append(f"{d.name}: {'present' if (r / d.dest).is_file() else 'not downloaded'}")
    return "\n".join(lines)


def prepare_models_text() -> str:
    found = distill.names(root(), "models")
    return "\n".join(found) if found else "No voice models added yet."


@guard
def prepare_setup_both_engines():
    """Run the existing setup for rvc then piper with defaults, yielding (progress_text, status_lines)."""
    r = root()
    for engine, label in (("rvc", "conversion engine (RVC)"), ("piper", "speech engine (Piper)")):
        if distill.engine_status(r, engine) == "installed":
            yield f"The {label} is already set up.", engine_report()
            continue
        yield f"Setting up the {label}...", engine_report()
        for line in setup_engine(engine):
            yield line, gr.update()
        yield f"Finished setting up the {label}.", engine_report()
    yield "Both engines are ready.", engine_report()


@guard
def prepare_download_base_files():
    """Download the Piper base checkpoint (via download_base) and any missing RVC base files."""
    messages = [download_base()]
    log = FileLog(FEATURE)
    rvc_lines = distill.download_files(root(), distill.RVC_FILES, FETCH, log)
    if rvc_lines:
        messages.append(log.result("\n".join(rvc_lines)))
    return "\n".join(messages), prepare_base_status()


@guard
def prepare_add_model_zip(name, zip_upload):
    """Add a voice model from a .zip using the existing add_model handler."""
    msg, _ = add_model(name, None, "", None, "", zip_upload)
    return msg, prepare_models_text()


# ---- delete (asks first)

@guard
def delete_preview(kind: str, name):
    if not name:
        return "Pick what to delete.", gr.update(value=False)
    files = distill.delete_listing(root(), kind, name)
    shown = [str(f) for f in files[:200]] + ([f"... and {len(files) - 200} more"] if len(files) > 200 else [])
    return f"Would delete {len(files)} file(s) and {root() / kind / name}:\n" + "\n".join(shown), gr.update(value=False)


@guard
def delete(kind: str, name, confirmed: bool):
    if confirmed is not True:
        raise distill.DistillError("Refused: list the files, then tick 'I confirm'.")
    if not name:
        raise distill.DistillError("Pick what to delete.")
    if kind in ("train", "myvoice") and is_running(distill.child(root(), kind, name)):
        raise distill.DistillError("Stop that training first.")
    log = FileLog(FEATURE)
    n = distill.delete_folder(root(), kind, name, log)
    return log.result(f"Deleted {n} file(s)."), dropdown(kind), gr.update(value=False)
