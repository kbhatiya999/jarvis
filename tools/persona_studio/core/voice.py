"""Local voice cloning over an isolated mlx-audio virtualenv (owner's own voice only).

The Persona Studio environment does not install mlx-audio; instead this module calls the
separate voice venv (`work/voice/.venv/bin/python`) as a subprocess with HF_HOME pointed at
`work/voice/hf`, then postprocesses audio with ffmpeg for 22050 Hz mono 16-bit WAV clips.

Env overrides: JARVIS_VOICE_PY, JARVIS_VOICE_REF, JARVIS_VOICE_REF_TEXT, JARVIS_VOICE_MODEL.
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import tempfile
import wave
import time
from collections.abc import Callable, Iterable, Iterator
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parents[1]
WORK_ROOT = HERE / "work"
DEFAULT_PYTHON = WORK_ROOT / "voice" / ".venv" / "bin" / "python"
DEFAULT_HF_HOME = WORK_ROOT / "voice" / "hf"
DEFAULT_REF_WAV = WORK_ROOT / "voice" / "ref" / "me_norm.wav"
DEFAULT_REF_TEXT = (
    "Good morning. Let's pick one clear thing to do next. Take a breath, open the list, "
    "and start with the smallest step. If it gets heavy, stop and tell me. "
    "We can sort it out together, one piece at a time."
)
DEFAULT_MODEL = "mlx-community/chatterbox-fp16"
DEFAULT_CORPUS = HERE / "voice" / "corpus_en.txt"

DERIVED_BY = "mlx-audio chatterbox-fp16 (local)"
PROVENANCE_NOTE = "owner own voice; synthetic; label as AI voice"
VOICE_LABEL = "AI voice (owner's own voice), not a quote"
POSTPROCESS_FILTER = (
    "highpass=f=70,"
    "loudnorm=I=-23:TP=-2:LRA=7,"
    "silenceremove=start_periods=1:start_silence=0.15:start_threshold=-50dB,"
    "areverse,"
    "silenceremove=start_periods=1:start_silence=0.15:start_threshold=-50dB,"
    "areverse"
)

Runner = Callable[[list[str], dict[str, str]], Any]
FfmpegRunner = Callable[[list[str]], Any]
ProgressCallback = Callable[[int, int, str], Any]
# on_file(action, path, note) tells the caller about every file a function creates, updates, moves or deletes
# (plan 99/1.1). A move or copy also passes dest=... . core never imports the studio ledger; the feature layer records.
FileCallback = Callable[..., Any]
GEN_KEYS = ("exaggeration", "cfg_weight", "temperature", "speed", "repetition_penalty", "top_p", "min_p")


def _notify(on_file: FileCallback | None, action: str, path: str | Path, note: str = "", dest: str | Path | None = None) -> None:
    if on_file is None:
        return
    if dest is None:
        on_file(action, Path(path), note)
    else:
        on_file(action, Path(path), note, dest=Path(dest))


notify = _notify  # public name for the sibling core modules


@dataclass
class VoiceConfig:
    """Which model, reference(s) and generation settings a render uses (plan 99/1.3).

    `refs` is a list of (audio path, transcript) pairs; empty means the module default reference. Chatterbox takes
    one reference only (see 99/1.2); the feature layer checks that before building a config with more."""
    model: str | None = None
    refs: list[tuple[str, str]] = field(default_factory=list)
    gen: dict[str, float] = field(default_factory=dict)  # only GEN_KEYS are sent
    seed: int | None = None

    def clean_gen(self) -> dict[str, float]:
        return {k: float(v) for k, v in self.gen.items() if k in GEN_KEYS and v is not None}

    def to_json(self) -> dict:
        return {"model": self.model, "refs": [list(r) for r in self.refs], "gen": self.clean_gen(), "seed": self.seed}

    @classmethod
    def from_json(cls, data: dict) -> "VoiceConfig":
        return cls(model=data.get("model") or None, refs=[(str(a), str(t)) for a, t in data.get("refs", [])],
                   gen=dict(data.get("gen", {})), seed=data.get("seed"))


class VoiceError(RuntimeError):
    pass


def voice_python() -> Path:
    env = os.environ.get("JARVIS_VOICE_PY")
    return Path(env) if env else DEFAULT_PYTHON


def ref_wav() -> Path:
    env = os.environ.get("JARVIS_VOICE_REF")
    return Path(env) if env else DEFAULT_REF_WAV


def ref_text() -> str:
    env = os.environ.get("JARVIS_VOICE_REF_TEXT")
    return env if env else DEFAULT_REF_TEXT


def model_id() -> str:
    env = os.environ.get("JARVIS_VOICE_MODEL")
    return env if env else DEFAULT_MODEL


def hf_home() -> Path:
    return WORK_ROOT / "voice" / "hf"


def require_work_path(path: str | Path) -> Path:
    """The resolved path, or VoiceError when it is outside tools/persona_studio/work/. Public: features use it too."""
    root = WORK_ROOT.resolve()
    resolved = Path(path).expanduser().resolve()
    if not resolved.is_relative_to(root):
        raise VoiceError(f"Refused output path outside work/: {path}")
    return resolved


_require_work_path = require_work_path


def _text_tail(value: Any, limit: int = 400) -> str:
    if value is None:
        return ""
    if isinstance(value, bytes):
        value = value.decode("utf-8", errors="replace")
    return str(value).strip()[-limit:]


def _default_runner(cmd: list[str], env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, capture_output=True, text=True, env=env)


def _default_ffmpeg_runner(cmd: list[str]) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, capture_output=True, text=True)


def _find_ffmpeg() -> str:
    found = shutil.which("ffmpeg") or ("/opt/homebrew/bin/ffmpeg" if Path("/opt/homebrew/bin/ffmpeg").exists() else None)
    if not found:
        raise VoiceError("ffmpeg not found on PATH (run through mise)")
    return found


def find_ffmpeg() -> str:
    return _find_ffmpeg()  # looked up at call time so tests can patch _find_ffmpeg


def run_ffmpeg(cmd: list[str]) -> None:
    """Run one ffmpeg command through the module's runner (tests patch `_default_ffmpeg_runner`). Raises VoiceError."""
    try:
        proc = _default_ffmpeg_runner(cmd)
    except OSError as exc:
        raise VoiceError(f"Failed to launch ffmpeg: {exc}") from exc
    if proc.returncode != 0:
        tail = _text_tail(getattr(proc, "stderr", None)) or _text_tail(getattr(proc, "stdout", None))
        raise VoiceError(f"ffmpeg failed (exit {proc.returncode}): {tail}")


def available() -> tuple[bool, str]:
    """Return (ok, reason) checking the voice virtualenv python, reference wav, and transcript."""
    py = voice_python()
    if not (py.is_file() and os.access(py, os.X_OK)):
        return False, f"voice python not found or not executable: {py} (set JARVIS_VOICE_PY)"
    ref = ref_wav()
    if not ref.is_file():
        return False, f"reference audio not found: {ref} (set JARVIS_VOICE_REF)"
    if not ref_text().strip():
        return False, "reference transcript is empty (set JARVIS_VOICE_REF_TEXT)"
    return True, f"ready ({model_id()})"


WORKER_SCRIPT = WORK_ROOT.parent / "voice" / "worker.py"
WORKER_READY_SECONDS = 600


def worker_command(config: VoiceConfig | None = None) -> tuple[list[str], dict[str, str]]:
    """The exact command line and environment that start the voice worker. `VoiceWorker.start` runs exactly this."""
    cfg = config or VoiceConfig()
    audio, text = cfg.refs[0] if cfg.refs else (str(ref_wav()), ref_text())
    cmd = [str(voice_python()), str(WORKER_SCRIPT), "--model", cfg.model or model_id(),
           "--ref-audio", str(audio), "--ref-text", text]
    return cmd, {"HF_HOME": str(hf_home())}


def format_command(cmd: list[str], env: dict[str, str]) -> str:
    """One copyable shell line: the environment first, then the command."""
    import shlex
    return " ".join(f"{k}={shlex.quote(v)}" for k, v in env.items()) + " " + shlex.join([str(c) for c in cmd])


def job_for(text: str, out: str | Path, *, job_id: int = 1, refs: list[tuple[str, str]] | None = None,
            gen: dict[str, float] | None = None, seed: int | None = None) -> dict:
    """The JSON job the worker receives. Optional fields are left out when unset, so old workers still understand it."""
    job: dict = {"id": job_id, "text": text, "out": str(out)}
    if refs:
        job["refs"] = [{"audio": str(a), "text": t} for a, t in refs]
    if gen:
        job["gen"] = {k: float(v) for k, v in gen.items() if k in GEN_KEYS and v is not None}
    if seed is not None:
        job["seed"] = int(seed)
    return job


class VoiceWorker:
    """One long-lived voice process (voice/worker.py): the model loads once, then each line is a fast request.

    Used as a context manager. `popen` is injectable so tests never start a model. `config` picks the model, the
    reference(s) and the default generation settings; a new model needs a new worker."""

    def __init__(self, *, popen: Callable[..., Any] | None = None, config: VoiceConfig | None = None) -> None:
        self._popen = popen or subprocess.Popen
        self.config = config or VoiceConfig()
        self._proc: Any = None
        self._next_id = 0
        self.last_seconds: float | None = None

    def start(self) -> "VoiceWorker":
        ok, reason = available() if self._popen is subprocess.Popen else (True, "")
        if not ok:
            raise VoiceError(f"Voice engine unavailable: {reason}")
        env = dict(os.environ)
        hf = hf_home()
        hf.mkdir(parents=True, exist_ok=True)
        cmd, extra = worker_command(self.config)
        env.update(extra)
        try:
            self._proc = self._popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                     text=True, bufsize=1, env=env)
        except OSError as exc:
            raise VoiceError(f"Failed to launch the voice worker: {exc}") from exc
        first = self._read_json()
        if not first.get("ready"):
            self.close()
            raise VoiceError(f"Voice worker did not start: {first}")
        return self

    def _read_json(self) -> dict:
        line = self._proc.stdout.readline()
        if not line:
            raise VoiceError("The voice worker stopped unexpectedly (see the voice environment, the model may be missing).")
        try:
            return json.loads(line)
        except ValueError as exc:
            raise VoiceError(f"Bad answer from the voice worker: {line.strip()[:200]}") from exc

    def render(self, text: str, out_wav: str | Path, *, refs: list[tuple[str, str]] | None = None,
               gen: dict[str, float] | None = None, seed: int | None = None) -> Path:
        if self._proc is None:
            raise VoiceError("The voice worker is not started.")
        out_path = _require_work_path(out_wav)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        self._next_id += 1
        use_refs = refs if refs is not None else (self.config.refs if len(self.config.refs) > 1 else None)
        job = job_for(text, out_path, job_id=self._next_id, refs=use_refs,
                      gen=gen if gen is not None else self.config.clean_gen(),
                      seed=seed if seed is not None else self.config.seed)
        try:
            self._proc.stdin.write(json.dumps(job) + "\n")
            self._proc.stdin.flush()
        except (OSError, ValueError) as exc:
            raise VoiceError(f"The voice worker is not accepting jobs: {exc}") from exc
        answer = self._read_json()
        if not answer.get("ok"):
            raise VoiceError(f"voice worker failed: {answer.get('error', 'unknown error')}")
        if not out_path.is_file() or out_path.stat().st_size == 0:
            raise VoiceError(f"The voice worker reported success but {out_path.name} is missing.")
        self.last_seconds = answer.get("seconds")
        return out_path

    def close(self) -> None:
        proc, self._proc = self._proc, None
        if proc is None:
            return
        try:
            proc.stdin.close()
        except (OSError, ValueError):
            pass
        try:
            proc.wait(timeout=30)
        except Exception:
            proc.kill()

    def __enter__(self) -> "VoiceWorker":
        return self.start()

    def __exit__(self, *exc: object) -> None:
        self.close()


def render_line(
    text: str,
    out_wav: str | Path,
    *,
    runner: Runner | None = None,
    worker: VoiceWorker | None = None,
    config: VoiceConfig | None = None,
    on_file: FileCallback | None = None,
) -> Path:
    """Render one spoken line with mlx-audio into out_wav (under work/).

    With a started [worker] the model is already loaded and the line is a fast request."""
    out_path = _require_work_path(out_wav)
    cleaned = (text or "").strip()
    if not cleaned:
        raise VoiceError("Refused: text to render must not be empty.")
    if worker is not None:
        done = worker.render(cleaned, out_path)
        _notify(on_file, "create", done, "voice worker output (raw model audio)")
        return done
    if runner is None:
        ok, reason = available()
        if not ok:
            raise VoiceError(f"Voice engine unavailable: {reason}")

    hf = hf_home()
    hf.mkdir(parents=True, exist_ok=True)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    run = runner or _default_runner
    prefix = "line"
    cfg = config or VoiceConfig()
    ref_audio_arg, ref_text_arg = cfg.refs[0] if cfg.refs else (str(ref_wav()), ref_text())
    with tempfile.TemporaryDirectory(prefix="voice_gen_", dir=out_path.parent) as tmp:
        stage_dir = Path(tmp)
        cmd = [
            str(voice_python()),
            "-m", "mlx_audio.tts.generate",
            "--model", cfg.model or model_id(),
            "--text", cleaned,
            "--ref_audio", str(ref_audio_arg),
            "--ref_text", ref_text_arg,
            "--output_path", str(stage_dir),
            "--file_prefix", prefix,
            "--audio_format", "wav",
        ]
        env = dict(os.environ)
        env["HF_HOME"] = str(hf)
        try:
            proc = run(cmd, env)
        except OSError as exc:
            raise VoiceError(f"Failed to launch voice subprocess: {exc}") from exc
        if proc.returncode != 0:
            tail = _text_tail(getattr(proc, "stderr", None)) or _text_tail(getattr(proc, "stdout", None))
            raise VoiceError(f"mlx-audio failed (exit {proc.returncode}): {tail}")
        produced = stage_dir / f"{prefix}_000.wav"
        if not produced.is_file() or produced.stat().st_size == 0:
            tail = _text_tail(getattr(proc, "stderr", None)) or _text_tail(getattr(proc, "stdout", None))
            raise VoiceError(f"mlx-audio did not produce {produced.name}: {tail}")
        shutil.move(str(produced), str(out_path))
    _notify(on_file, "create", out_path, "mlx-audio one-shot output (raw model audio)")
    return out_path


def postprocess(
    in_wav: str | Path,
    out_wav: str | Path,
    runner: FfmpegRunner | None = None,
    on_file: FileCallback | None = None,
) -> Path:
    """Highpass 70 Hz, loudnorm (-23 LUFS), trim leading/trailing silence (keep 150 ms), mono 22050 Hz 16-bit."""
    in_path = Path(in_wav)
    if not in_path.is_file():
        raise VoiceError(f"Input wav not found: {in_path}")
    out_path = _require_work_path(out_wav)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    ffmpeg = _find_ffmpeg() if runner is None else "ffmpeg"
    run = runner or _default_ffmpeg_runner
    with tempfile.TemporaryDirectory(prefix="voice_pp_", dir=out_path.parent) as tmp:
        staged = Path(tmp) / out_path.name
        cmd = [
            ffmpeg,
            "-y",
            "-v", "error",
            "-i", str(in_path),
            "-af", POSTPROCESS_FILTER,
            "-ac", "1",
            "-ar", "22050",
            "-c:a", "pcm_s16le",
            str(staged),
        ]
        try:
            proc = run(cmd)
        except OSError as exc:
            raise VoiceError(f"Failed to launch ffmpeg: {exc}") from exc
        if proc.returncode != 0 or not staged.is_file() or staged.stat().st_size == 0:
            tail = _text_tail(getattr(proc, "stderr", None)) or _text_tail(getattr(proc, "stdout", None))
            raise VoiceError(f"ffmpeg postprocess failed (exit {proc.returncode}): {tail}")
        existed = out_path.exists()
        shutil.move(str(staged), str(out_path))
    _notify(on_file, "update" if existed else "create", out_path, "ffmpeg postprocess: " + POSTPROCESS_FILTER)
    return out_path


def read_corpus(path: str | Path) -> list[str]:
    """Read sentences from path: strip whitespace, drop empty lines and duplicates, preserve order."""
    p = Path(path)
    if not p.is_file():
        raise VoiceError(f"Corpus file not found: {p}")
    seen: set[str] = set()
    sentences: list[str] = []
    for raw in p.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line in seen:
            continue
        seen.add(line)
        sentences.append(line)
    return sentences


def _clean_meta_text(text: str) -> str:
    return text.replace("|", " ").replace("\r", " ").replace("\n", " ").strip()


def _load_metadata(meta_path: Path) -> dict[str, str]:
    entries: dict[str, str] = {}
    if not meta_path.is_file():
        return entries
    for raw in meta_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or "|" not in line:
            continue
        stem, rest = line.split("|", 1)
        text = rest.split("|", 1)[0].strip()
        if stem.strip() and text:
            entries[stem.strip()] = text
    return entries


def _append_metadata_line(meta_path: Path, stem: str, text: str) -> None:
    clean = _clean_meta_text(text)
    with meta_path.open("a", encoding="utf-8") as fh:
        fh.write(f"{stem}|{clean}|{clean}\n")


def _rebuild_metadata(meta_path: Path, wavs_dir: Path, meta_by_stem: dict[str, str]) -> None:
    lines: list[str] = []
    for stem in sorted(meta_by_stem):
        wav_path = wavs_dir / f"{stem}.wav"
        if wav_path.is_file() and wav_path.stat().st_size > 0:
            clean = _clean_meta_text(meta_by_stem[stem])
            if clean:
                lines.append(f"{stem}|{clean}|{clean}")
    meta_path.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")


def _load_failures(failures_path: Path) -> dict[str, tuple[str, str]]:
    failures: dict[str, tuple[str, str]] = {}
    if not failures_path.is_file():
        return failures
    for raw in failures_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line:
            continue
        parts = line.split("\t", 2)
        if len(parts) == 3:
            failures[parts[0]] = (parts[1], parts[2])
        else:
            failures[line] = ("", line)
    return failures


def _write_failures(failures_path: Path, failures_by_stem: dict[str, tuple[str, str]]) -> None:
    lines = []
    for stem in sorted(failures_by_stem):
        text, msg = failures_by_stem[stem]
        lines.append(f"{stem}\t{text}\t{msg}" if text else msg)
    failures_path.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")


def build_dataset(
    sentences: Iterable[str],
    out_dir: str | Path,
    *,
    limit: int | None = None,
    runner: Runner | None = None,
    postprocess_runner: FfmpegRunner | None = None,
    progress: ProgressCallback | None = None,
    worker: VoiceWorker | None = None,
    config: VoiceConfig | None = None,
    on_file: FileCallback | None = None,
) -> Iterator[tuple[int, int, str]]:
    """Resumable LJSpeech dataset builder under work/. Yields (index, total, status) progress.

    A real run (no injected runner or worker) starts one VoiceWorker for the whole run, so the model loads once."""
    if limit is not None and limit < 0:
        raise VoiceError("limit must be non-negative.")
    root = _require_work_path(out_dir)
    selected = list(sentences)[:limit] if limit is not None else list(sentences)

    def _iterate() -> Iterator[tuple[int, int, str]]:
        wavs_dir = root / "wavs"
        wavs_dir.mkdir(parents=True, exist_ok=True)
        meta_path = root / "metadata.csv"
        failures_path = root / "failures.txt"

        meta_existed, failures_existed = meta_path.exists(), failures_path.exists()
        meta_by_stem = _load_metadata(meta_path)
        failures_by_stem = _load_failures(failures_path)

        total = len(selected)
        own_worker: VoiceWorker | None = None
        active = worker
        try:
            todo = any(not ((wavs_dir / f"clip_{i:04d}.wav").is_file() and (wavs_dir / f"clip_{i:04d}.wav").stat().st_size > 0)
                       for i in range(1, total + 1))
            if active is None and runner is None and todo and os.environ.get("JARVIS_VOICE_WORKER", "1") != "0":
                own_worker = active = VoiceWorker(config=config).start()
            for idx, sentence in enumerate(selected, start=1):
                text = (sentence or "").strip()
                stem = f"clip_{idx:04d}"
                wav_path = wavs_dir / f"{stem}.wav"
                if wav_path.is_file() and wav_path.stat().st_size > 0:
                    if text:
                        meta_by_stem[stem] = text
                    failures_by_stem.pop(stem, None)
                    status = f"skipped {stem}.wav (exists)"
                elif not text:
                    status = f"skipped {stem} (empty)"
                else:
                    try:
                        with tempfile.TemporaryDirectory(prefix="voice_ds_", dir=wavs_dir) as tmp:
                            raw_wav = Path(tmp) / f"{stem}_raw.wav"
                            render_line(text, raw_wav, runner=runner, worker=active)
                            postprocess(raw_wav, wav_path, runner=postprocess_runner, on_file=on_file)
                        meta_by_stem[stem] = text
                        failures_by_stem.pop(stem, None)
                        _append_metadata_line(meta_path, stem, text)
                        status = f"rendered {stem}.wav"
                    except Exception as exc:
                        wav_path.unlink(missing_ok=True)
                        msg = str(exc).replace("\n", " ").strip()
                        failures_by_stem[stem] = (text, msg)
                        _write_failures(failures_path, failures_by_stem)
                        status = f"failed {stem}: {msg}"
                if progress is not None:
                    progress(idx, total, status)
                yield (idx, total, status)
        finally:
            if own_worker is not None:
                own_worker.close()
            _rebuild_metadata(meta_path, wavs_dir, meta_by_stem)
            _write_failures(failures_path, failures_by_stem)
            _notify(on_file, "update" if meta_existed else "create", meta_path, "LJSpeech metadata rebuilt from the clips on disk")
            _notify(on_file, "update" if failures_existed else "create", failures_path, "failed sentences (empty when none)")

    return _iterate()


def dataset_stats(out_dir: str | Path) -> dict[str, int | float]:
    """Return clip count, total minutes, shortest/longest clip seconds, and failure count."""
    root = Path(out_dir)
    wavs_dir = root / "wavs"
    durations: list[float] = []
    if wavs_dir.is_dir():
        for wav_path in sorted(wavs_dir.glob("*.wav")):
            if wav_path.stat().st_size == 0:
                continue
            try:
                with wave.open(str(wav_path), "rb") as wf:
                    rate = wf.getframerate()
                    if rate > 0:
                        durations.append(wf.getnframes() / rate)
            except (wave.Error, EOFError, OSError):
                continue
    failures_path = root / "failures.txt"
    failures = 0
    if failures_path.is_file():
        failures = sum(1 for ln in failures_path.read_text(encoding="utf-8").splitlines() if ln.strip())
    if not durations:
        return {
            "clips": 0,
            "total_minutes": 0.0,
            "shortest_seconds": 0.0,
            "longest_seconds": 0.0,
            "failures": failures,
        }
    total_s = sum(durations)
    return {
        "clips": len(durations),
        "total_minutes": round(total_s / 60.0, 3),
        "shortest_seconds": round(min(durations), 3),
        "longest_seconds": round(max(durations), 3),
        "failures": failures,
    }


def write_provenance(
    out_dir: str | Path,
    *,
    model: str | None = None,
    reference_file: str | Path | None = None,
    created_at: str | None = None,
    on_file: FileCallback | None = None,
) -> Path:
    """Write out_dir/provenance.json recording model, reference file name, and AI flags."""
    root = _require_work_path(out_dir)
    root.mkdir(parents=True, exist_ok=True)
    ref_name = Path(reference_file).name if reference_file is not None else ref_wav().name
    payload = {
        "model": model if model is not None else model_id(),
        "referenceFile": ref_name,
        "createdAt": created_at or datetime.now(timezone.utc).isoformat(),
        "ai": True,
        "derivedBy": DERIVED_BY,
        "note": PROVENANCE_NOTE,
    }
    path = root / "provenance.json"
    existed = path.exists()
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    _notify(on_file, "update" if existed else "create", path, "provenance: model, reference file name, AI flags")
    return path
