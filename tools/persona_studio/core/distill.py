"""Distill (plan 101): convert existing speech clips with an RVC v2 model, then train a small Piper voice.

Pure logic: pinned packages and files, the exact commands, the permission gate, the file layout, dataset checks. Nothing here
runs a heavy tool in this environment: the engines live in their own venvs and are started as subprocesses by the caller,
through runners it passes in. `root` is always the distill work folder."""
from __future__ import annotations

import hashlib
import json
import re
import shutil
import time
import wave
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from core import datasets, voice
from core.voice import FileCallback, notify

HERE = Path(__file__).resolve().parents[1]
RVC_SCRIPT = HERE / "voice" / "distill_rvc.py"
PIPER_SCRIPT = HERE / "voice" / "distill_piper.py"

UNVERIFIED = ("UNVERIFIED on Apple Silicon: these pins and commands were read from the projects' sources on 2026-12-17 and "
              "have never been installed or run on this Mac.")

FASTRVC_REV = "e3eb1ec015f6784fb9d639646b1b3603d8d3de4b"
PIPER_REV = "d38c23a6bfcd8f35341a01f44136883a622402bd"
APPLIO = "https://huggingface.co/IAHispano/Applio/resolve/5cab9acca00deb55a29bc2340acbcfc3568e00b5/Resources"
CKPTS = ("https://huggingface.co/datasets/rhasspy/piper-checkpoints/resolve/25daaf0e5c7ab31787ffcb4a2e381c9a7f274201/"
         "en/en_US/ljspeech/medium")


class DistillError(voice.VoiceError):
    """A refusal or failure with a message meant for the owner."""


@dataclass(frozen=True)
class Download:
    name: str
    url: str
    size: int
    dest: str  # relative to the distill folder
    licence: str
    sha256: str = ""  # large (LFS) files
    git_sha1: str = ""  # small files: the git blob id


RVC_FILES = (
    Download("ContentVec weights (speech features)", f"{APPLIO}/embedders/contentvec/pytorch_model.bin", 378342945,
             "engine/rvc/models/embedders/contentvec/pytorch_model.bin", "MIT (repository card)",
             sha256="d8dd400e054ddf4e6be75dab5a2549db748cc99e756a097c496c099f65a4854e"),
    Download("ContentVec config", f"{APPLIO}/embedders/contentvec/config.json", 1388,
             "engine/rvc/models/embedders/contentvec/config.json", "MIT (repository card)",
             git_sha1="5186a71b15933aca2d9942db95e1aff02642d1f0"),
    Download("RMVPE pitch model", f"{APPLIO}/predictors/rmvpe.pt", 181184272,
             "engine/rvc/models/predictors/rmvpe.pt", "MIT (repository card)",
             sha256="6d62215f4306e3ca278246188607209f09af3dc77ed4232efdd069798c4ec193"),
    Download("FCPE pitch model", f"{APPLIO}/predictors/fcpe.pt", 43362881,
             "engine/rvc/models/predictors/fcpe.pt", "MIT (repository card)",
             sha256="8544427eebbf2baef6213cc9a05057e46961617a8e5bd96975a0d42da6a09059"),
)
BASE_CKPT = "engine/piper-base/lj-med_1000.ckpt"
PIPER_FILES = (
    Download("Piper base checkpoint: en_US ljspeech medium", f"{CKPTS}/lj-med_1000.ckpt", 845889993, BASE_CKPT,
             "MIT (repository); trained on LJ Speech, public domain",
             sha256="dcf2449bdbdaad09256a08dfac211c59f6b36ce8d3f244fd844a9eb1d7384c7c"),
    Download("Base checkpoint model card", f"{CKPTS}/MODEL_CARD", 517, "engine/piper-base/MODEL_CARD", "MIT (repository)",
             git_sha1="324d7470296a501e3c6396310f9b218fdbd7ed1e"),
)

RVC_PACKAGES = ("torch==2.7.1", "torchaudio==2.7.1", "transformers>=4.44,<5", "numpy>=1.23,<2.4", "librosa>=0.10,<0.12",
                "onnx==1.17.0", "onnxruntime==1.20.1",  # 111/1.7 the phone export of the voice converter
                f"fast-rvc-inference @ git+https://github.com/danielcimento/fast-rvc-inference@{FASTRVC_REV}")
PIPER_BUILD_PACKAGES = ("torch==2.7.1", "scikit-build<1", "cmake<4", "ninja", "setuptools", "wheel", "cython>=3,<4")

PACKAGE_NOTES = {
    "rvc": [
        ["fast-rvc-inference (git, pinned commit)", "MIT", "about 100 KB of source", "not actively maintained; its author tested on an M4 Pro"],
        ["torch 2.7.1", "BSD-3-Clause", "69 MB wheel", ""],
        ["torchaudio 2.7.1", "BSD-2-Clause", "2 MB wheel", ""],
        ["transformers 4.x", "Apache-2.0", "12 MB wheel", ""],
        ["faiss-cpu", "MIT", "3 MB wheel", "reads the optional .index"],
        ["librosa, scipy, soundfile, soxr", "ISC, BSD-3, BSD-3, LGPL-2.1", "about 30 MB plus dependencies", ""],
        ["pedalboard", "GPL-3.0", "3 MB wheel", "a dependency of fast-rvc-inference"],
        ["torchcrepe, torchfcpe, einops, noisereduce, stftpitchshift, wget, tqdm, webrtcvad-wheels", "MIT or public domain mostly (not audited one by one)", "small", ""],
    ],
    "piper": [
        ["piper1-gpl (git clone, pinned commit, built from source)", "GPL-3.0-or-later", "repository about 25 MB", ""],
        ["espeak-ng (fetched from GitHub by cmake while building, pinned by Piper)", "GPL-3.0-or-later", "source repository, size not checked", ""],
        ["torch 2.7.1", "BSD-3-Clause", "69 MB wheel", ""],
        ["lightning, tensorboard, onnx, onnxruntime, jsonargparse", "Apache-2.0, Apache-2.0, Apache-2.0, MIT, MIT", "about 50 MB of wheels", ""],
        ["scikit-build, cmake, ninja, cython, librosa, pysilero-vad", "MIT, Apache-2.0/BSD, Apache-2.0, Apache-2.0, ISC, MIT", "about 60 MB", ""],
    ],
}
ENGINE_SIZE_NOTE = "Each environment with all dependencies is expected to take roughly 1 to 2 GB of disk (an estimate, not measured)."


def human(n: int) -> str:
    return f"{n / 1e9:.2f} GB" if n >= 1e9 else f"{n / 1e6:.1f} MB" if n >= 1e6 else f"{n} bytes"


# ---- layout

def venv_python(root: Path, engine: str) -> Path:
    return root / f"{engine}-venv" / "bin" / "python"


def ready_marker(root: Path, engine: str) -> Path:
    return root / f"{engine}-venv" / "studio-ready.json"


def engine_status(root: Path, engine: str) -> str:
    """'missing', 'incomplete' (a venv without the marker a finished setup writes) or 'installed'."""
    if not venv_python(root, engine).exists():
        return "missing"
    return "installed" if ready_marker(root, engine).is_file() else "incomplete"


def require_engine(root: Path, engine: str) -> Path:
    if engine_status(root, engine) != "installed":
        raise DistillError(f"The {engine} environment is not installed ({root / (engine + '-venv')}). Run its setup first (step 1, or step 2 for voice training).")
    return venv_python(root, engine)


def safe_name(name: str) -> str:
    n = (name or "").strip()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,60}", n):
        raise DistillError("A name uses letters, digits, - and _ only (no spaces or slashes).")
    return n


def names(root: Path, kind: str) -> list[str]:
    d = root / kind
    return sorted(p.name for p in d.iterdir() if p.is_dir()) if d.is_dir() else []


def child(root: Path, kind: str, name: str) -> Path:
    p = root / kind / safe_name(name)
    if not p.is_dir():
        raise DistillError(f"No such folder: {p}")
    return p


# ---- engine setup

@dataclass(frozen=True)
class Step:
    cmd: list[str]
    env: dict[str, str]
    cwd: str
    why: str


def setup_steps(root: Path, engine: str) -> list[Step]:
    venv, py = root / f"{engine}-venv", str(venv_python(root, engine))
    make = Step(["uv", "venv", "--allow-existing", "--python", "3.12", str(venv)], {}, str(root), f"create the {engine} environment")
    if engine == "rvc":
        return [make, Step(["uv", "pip", "install", "--python", py, *RVC_PACKAGES], {}, str(root), "install the conversion packages")]
    if engine != "piper":
        raise DistillError(f"Unknown engine {engine!r}.")
    src = root / "piper1-gpl"
    path = {"PATH_PREPEND": str(venv / "bin")}
    steps = [] if (src / ".git").is_dir() else [Step(["git", "clone", "https://github.com/OHF-Voice/piper1-gpl.git", str(src)], {},
                                                     str(root), "fetch the Piper source")]
    return steps + [
        Step(["git", "-C", str(src), "checkout", PIPER_REV], {}, str(root), "pin the commit"),
        make,
        Step(["uv", "pip", "install", "--python", py, *PIPER_BUILD_PACKAGES], {}, str(root), "install the build tools"),
        Step(["uv", "pip", "install", "--python", py, "-e", ".[train]"], path, str(src), "build and install Piper (cmake fetches espeak-ng)"),
        Step(["bash", "build_monotonic_align.sh"], path, str(src), "build the training extension"),
        Step([py, "setup.py", "build_ext", "--inplace"], path, str(src), "build the espeak bridge in place"),
    ]


def show_step(step: Step) -> str:
    env = "".join(f"PATH={v}:$PATH " if k == "PATH_PREPEND" else f"{k}={v} " for k, v in step.env.items())
    return f"(cd {step.cwd} && {env}{voice.format_command(step.cmd, {})})"


def file_ok(path: Path, d: Download) -> bool:
    if not path.is_file() or path.stat().st_size != d.size:
        return False
    if d.sha256:
        return sha256(path) == d.sha256
    data = path.read_bytes()
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest() == d.git_sha1


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for block in iter(lambda: fh.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


Fetcher = Callable[[str, Path], None]  # (url, destination file)


def download_files(root: Path, files: tuple[Download, ...], fetch: Fetcher, on_file: FileCallback | None = None) -> list[str]:
    """Fetch each pinned file that is not already correct, verify size and hash, and only then give it its real name."""
    done = []
    for d in files:
        dest = root / d.dest
        if file_ok(dest, d):
            done.append(f"already present: {dest}")
            continue
        dest.parent.mkdir(parents=True, exist_ok=True)
        part = dest.with_name(dest.name + ".part")
        fetch(d.url, part)
        if not file_ok(part, d):
            part.unlink(missing_ok=True)
            raise DistillError(f"{d.name}: the downloaded file does not match the pinned size and hash. Nothing was kept ({dest}).")
        existed = dest.exists()
        part.replace(dest)
        notify(on_file, "update" if existed else "create", dest, f"downloaded {d.url} ({d.licence})")
        done.append(f"downloaded and verified: {dest}")
    return done


# ---- the voice model provenance


def provenance(**extra) -> dict:
    """The provenance record every output folder carries."""
    return {"synthetic": True, "label": "AI voice (converted with a voice model), not a real recording", **extra}


def load_provenance(folder: Path) -> dict:
    """The stored provenance record, or a refusal. Every later step goes through here."""
    p = folder / "provenance.json"
    try:
        d = json.loads(p.read_text(encoding="utf-8"))
        if not isinstance(d, dict):
            raise ValueError("not a JSON object")
    except (OSError, ValueError) as exc:
        raise DistillError(f"Refused: no readable provenance record at {p}. Add a model on step 3.") from exc
    return d


def write_json(path: Path, data: dict, on_file: FileCallback | None = None, why: str = "") -> Path:
    existed = path.exists()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    notify(on_file, "update" if existed else "create", path, why or path.name)
    return path


Runner = Callable[[list[str], dict[str, str], str], object]  # (cmd, extra env, cwd) -> CompletedProcess


def check_command(root: Path, pth: Path) -> list[str]:
    return [str(venv_python(root, "rvc")), str(RVC_SCRIPT), "check", str(pth)]


def check_model(root: Path, pth: Path, run: Runner) -> dict:
    """Open the .pth inside the engine venv with torch.load(weights_only=True). The studio itself never loads it."""
    require_engine(root, "rvc")
    proc = run(check_command(root, pth), {}, str(root))
    out = (getattr(proc, "stdout", "") or "").strip().splitlines()
    try:
        info = json.loads(out[-1]) if out else {}
    except ValueError:
        info = {}
    if proc.returncode != 0 or not info.get("ok"):
        why = info.get("error") or voice._text_tail(getattr(proc, "stderr", None))
        raise DistillError(f"Refused: {pth} could not be loaded safely (torch.load with weights_only=True, RVC v2 only). {why}")
    return info


MODEL_ZIP_LIMIT = 1_000_000_000  # bytes per unpacked file


def unpack_model_zip(archive: Path, dest: Path) -> tuple[Path, Path | None]:
    """Take exactly one .pth and at most one .index out of a model zip. Entry paths are ignored (only the file name's
    suffix counts, written under fixed names), so nothing can be written outside dest; every other entry stays zipped."""
    if not archive.is_file() or not zipfile.is_zipfile(archive):
        raise DistillError(f"Not a readable zip file: {archive}")
    with zipfile.ZipFile(archive) as z:
        entries = [i for i in z.infolist() if not i.is_dir() and not i.filename.startswith("__MACOSX/")
                   and not Path(i.filename).name.startswith(".")]
        pth = [i for i in entries if i.filename.lower().endswith(".pth")]
        idx = [i for i in entries if i.filename.lower().endswith(".index")]
        if len(pth) != 1 or len(idx) > 1:
            raise DistillError(f"The zip must hold exactly one .pth and at most one .index (found {len(pth)} and {len(idx)}).")
        if any(i.file_size > MODEL_ZIP_LIMIT for i in pth + idx):
            raise DistillError(f"Refused: a file in the zip is larger than {human(MODEL_ZIP_LIMIT)} unpacked.")
        dest.mkdir(parents=True, exist_ok=True)
        out = []
        for info, fixed in zip(pth + idx, ("model.pth", "model.index")):
            target = dest / fixed
            with z.open(info) as src, target.open("wb") as fh:
                shutil.copyfileobj(src, fh)
            out.append(target)
    return out[0], out[1] if idx else None


def import_model(root: Path, name: str, pth: str | Path, index: str | Path | None, prov: dict, run: Runner,
                 on_file: FileCallback | None = None) -> Path:
    """Copy the model into models/<name>/, check the copy loads safely, then write provenance.json. A failed check
    removes the copy, so a model without a record and a safe check never stays."""
    name = safe_name(name)
    require_engine(root, "rvc")
    src = Path(str(pth)).expanduser()
    idx = Path(str(index)).expanduser() if index and str(index).strip() else None
    if src.suffix.lower() != ".pth" or not src.is_file():
        raise DistillError(f"Choose an existing .pth file (got {src}). Upload a zip in the zip box instead.")
    if idx and (idx.suffix.lower() != ".index" or not idx.is_file()):
        raise DistillError(f"The index must be an existing .index file (got {idx}).")
    folder = root / "models" / name
    if folder.exists():
        raise DistillError(f"{folder} already exists. Pick another name or delete it first.")
    folder.mkdir(parents=True)
    copies = []
    try:
        for s, target in ((src, folder / "model.pth"), (idx, folder / "model.index")):
            if s:
                shutil.copyfile(s, target)
                copies.append(target)
                notify(on_file, "create", target, f"copy of {s}")
        info = check_model(root, folder / "model.pth", run)
    except Exception:
        for c in copies:
            c.unlink(missing_ok=True)
            notify(on_file, "delete", c, "removed: the model was refused")
        folder.rmdir()
        raise
    prov = {**prov, "original_files": [str(src)] + ([str(idx)] if idx else []),
            "model_sha256": sha256(folder / "model.pth"), "index_sha256": sha256(folder / "model.index") if idx else "",
            "model_info": info, "added": time.strftime("%Y-%m-%d %H:%M:%S")}
    write_json(folder / "provenance.json", prov, on_file, "provenance and SHA-256 of the voice model")
    return folder


def model_files(root: Path, name: str) -> tuple[Path, Path | None, dict]:
    """The model, its index and record, after checking the files are still the ones the record describes."""
    folder = child(root, "models", name)
    prov = load_provenance(folder)
    pth, idx = folder / "model.pth", folder / "model.index"
    if not pth.is_file() or sha256(pth) != prov.get("model_sha256"):
        raise DistillError(f"Refused: {pth} is missing or has changed since it was saved.")
    if prov.get("index_sha256"):
        if not idx.is_file() or sha256(idx) != prov["index_sha256"]:
            raise DistillError(f"Refused: {idx} is missing or has changed since it was saved.")
        return pth, idx, prov
    return pth, None, prov


# ---- conversion

F0_METHODS = ("rmvpe", "fcpe", "crepe-tiny")


def source_clips(folder: Path) -> list[tuple[str, Path, str]]:
    """(stem, wav, text) for every clip of an LJSpeech-style folder that has both."""
    text, wavs = datasets.read_metadata(folder), datasets.wav_dir(folder)
    return [(s, wavs / f"{s}.wav", t) for s, t in text.items() if (wavs / f"{s}.wav").is_file()]


def settings(source: Path, model: str, prov: dict, pitch, index_rate, f0_method: str) -> dict:
    if f0_method not in F0_METHODS:
        raise DistillError(f"f0 method must be one of {', '.join(F0_METHODS)}.")
    return {"source": str(source), "model": model, "model_sha256": prov.get("model_sha256"), "pitch": int(pitch or 0),
            "index_rate": float(index_rate), "f0_method": f0_method}


def jobs_payload(root: Path, pth: Path, idx: Path | None, cfg: dict, pairs: list[tuple[Path, Path]]) -> dict:
    payload = {"model": str(pth), "index": str(idx) if idx else "", "engine_dir": str(root / "engine"), "pitch": cfg["pitch"],
               "index_rate": cfg["index_rate"], "f0_method": cfg["f0_method"], "sample_rate": 22050,
               "jobs": [{"src": str(a), "out": str(b)} for a, b in pairs]}
    for key in ("protect", "treble_db", "tail_s", "fade_ms"):
        if key in cfg and cfg[key] is not None:
            payload[key] = float(cfg[key])
    return payload


def convert_command(root: Path, jobs_file: Path) -> list[str]:
    return [str(venv_python(root, "rvc")), str(RVC_SCRIPT), "convert", str(jobs_file)]


def require_base_files(root: Path) -> None:
    missing = [str(root / d.dest) for d in RVC_FILES if not (root / d.dest).is_file() or (root / d.dest).stat().st_size != d.size]
    if missing:
        raise DistillError("Base model files are missing (run the step 1 setup): " + ", ".join(missing))


def converted_folder(root: Path, name: str, cfg: dict) -> Path:
    """The output folder for Convert all: new, or one made earlier with exactly these settings (resume)."""
    folder = root / "converted" / safe_name(name)
    src = Path(cfg["source"]).resolve()
    if src == folder.resolve() or src in folder.resolve().parents or folder.resolve() in src.parents:
        raise DistillError("The output folder and the source folder must not contain each other.")
    record = folder / "convert.json"
    if folder.exists():
        try:
            old = json.loads(record.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            raise DistillError(f"{folder} exists but has no convert.json. Pick another name.") from None
        if old != cfg:
            raise DistillError(f"{folder} was made with different settings ({record}). Pick another name, so voices are not mixed.")
    return folder


def write_metadata(folder: Path, clips: list[tuple[str, Path, str]]) -> int:
    rows = [f"{s}|{t}\n" for s, _, t in clips if (folder / "wavs" / f"{s}.wav").is_file()]
    (folder / "metadata.csv").write_text("".join(rows), encoding="utf-8")
    return len(rows)


# ---- training and export

MIN_CLIPS = 20


def dataset_check(folder: Path) -> dict:
    clips = source_clips(folder)
    rows = datasets.read_metadata(folder)
    seconds, rates = 0.0, set()
    bad = []
    for stem, wav, text in clips:
        try:
            with wave.open(str(wav), "rb") as w:
                seconds += w.getnframes() / w.getframerate()
                rates.add(w.getframerate())
                if w.getnchannels() != 1:
                    bad.append(f"{wav.name} is not mono")
        except (wave.Error, OSError, EOFError):
            bad.append(f"{wav.name} cannot be read")
        if not text:
            bad.append(f"{wav.name} has no text")
    problems = bad[:10]
    if len(clips) < MIN_CLIPS:
        problems.append(f"only {len(clips)} usable clips; at least {MIN_CLIPS} are needed")
    if rates - {22050}:
        problems.append(f"sample rates {sorted(rates)}: expected 22050 Hz")
    return {"folder": str(folder), "clips": len(clips), "minutes": round(seconds / 60, 1), "rows_without_wav": len(rows) - len(clips),
            "problems": problems, "ok": not problems,
            "note": "Piper voices are usually fine-tuned on 1000 clips or more; fewer will sound rough." if len(clips) < 1000 else ""}


def train_command(root: Path, dataset: Path, run: Path, name: str, epochs: int, batch: int, accelerator: str,
                  resume: Path | None = None) -> list[str]:
    if int(epochs) < 1 or int(batch) < 1:
        raise DistillError("Epochs and batch size must be at least 1.")
    if accelerator not in ("mps", "cpu"):
        raise DistillError("Accelerator is mps or cpu.")
    start = ["--ckpt_path", str(resume)] if resume else ["--model.warmstart_ckpt", str(root / BASE_CKPT)]
    return [str(venv_python(root, "piper")), str(PIPER_SCRIPT), "train", "fit",
            "--data.voice_name", name, "--data.csv_path", str(dataset / "metadata.csv"),
            "--data.audio_dir", str(dataset / "wavs"), "--data.espeak_voice", "en-us",
            "--data.cache_dir", str(run / "cache"), "--data.config_path", str(run / "config.json"),
            "--data.batch_size", str(int(batch)), "--model.sample_rate", "22050", "--model.mos_metric", "none",
            "--trainer.max_epochs", str(int(epochs)), "--trainer.accelerator", accelerator, "--trainer.devices", "1",
            "--trainer.default_root_dir", str(run), *start]


TRAIN_ENV = {"PYTORCH_ENABLE_MPS_FALLBACK": "1", "PYTHONUNBUFFERED": "1"}


def checkpoints(run: Path) -> list[Path]:
    """Newest first."""
    return sorted(run.glob("lightning_logs/version_*/checkpoints/*.ckpt"), key=lambda p: (p.stat().st_mtime_ns, p.name), reverse=True)


def export_command(root: Path, ckpt: Path, onnx: Path) -> list[str]:
    return [str(venv_python(root, "piper")), str(PIPER_SCRIPT), "export", "--checkpoint", str(ckpt), "--output-file", str(onnx)]


def synth_command(root: Path, onnx: Path, text_file: Path, out: Path, speed: float = 1.0, noise: float | None = None, noise_w: float | None = None, pause: float = 0.0) -> list[str]:
    """`speed` is how fast it talks (1.0 normal); Piper's own flag is the inverse, `--length-scale`. Flags are added only when they differ from the voice's own defaults."""
    cmd = [str(venv_python(root, "piper")), "-m", "piper_tts", "-m", str(onnx), "-c", f"{onnx}.json", "-i", str(text_file), "-f", str(out)]
    if speed and abs(speed - 1.0) > 1e-6:
        cmd += ["--length-scale", f"{1.0 / max(0.25, min(4.0, speed)):.3f}"]
    if noise is not None:
        cmd += ["--noise-scale", f"{noise:.3f}"]
    if noise_w is not None:
        cmd += ["--noise-w-scale", f"{noise_w:.3f}"]
    if pause and pause > 0:
        cmd += ["--sentence-silence", f"{pause:.2f}"]
    return cmd


def check_onnx_pair(onnx: Path, cfg: Path) -> None:
    """A Piper voice is two files; refuse anything else before it is copied (the .json must name an audio sample rate)."""
    if onnx.suffix.lower() != ".onnx" or not onnx.is_file():
        raise DistillError("The voice must be a .onnx file.")
    try:
        d = json.loads(cfg.read_text(encoding="utf-8"))
        ok = isinstance(d, dict) and isinstance(d.get("audio", {}).get("sample_rate"), int)
    except (OSError, ValueError):
        ok = False
    if not ok:
        raise DistillError("The .json is not a Piper voice config (it has no audio sample rate).")


# ---- delete

KINDS = ("models", "tries", "converted", "train", "export", "myvoice")


def delete_listing(root: Path, kind: str, name: str) -> list[Path]:
    if kind not in KINDS:
        raise DistillError(f"Nothing of kind {kind!r} can be deleted here.")
    folder = child(root, kind, name)
    return sorted(p for p in folder.rglob("*") if p.is_file() or p.is_symlink())


def delete_folder(root: Path, kind: str, name: str, on_file: FileCallback | None = None) -> int:
    files = delete_listing(root, kind, name)
    for f in files:
        f.unlink()
        notify(on_file, "delete", f, f"delete {kind}/{name}")
    folder = root / kind / name
    shutil.rmtree(folder)
    notify(on_file, "delete", folder, "the emptied folder")
    return len(files)
