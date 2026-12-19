"""Train my voice (plan 101/1.5): an RVC v2 model of the owner's OWN voice, trained with Applio's scripts in their own venv.

Pure logic: the pinned source, packages and pretrained files, the exact commands, which audio may be used, the minutes
verdict and the checkpoint layout. `root` is always the distill work folder. A voice set lives in root/myvoice/<name>:
audio/ (wav copies), provenance.json, exp/ (Applio's experiment folder), train.log and train.json."""
from __future__ import annotations

import re
import shutil
import wave
import zipfile
from pathlib import Path

from core import distill
from core.distill import Download, DistillError, Step

TRAIN_SCRIPT = distill.HERE / "voice" / "distill_rvc_train.py"
ENGINE = "rvctrain"
APPLIO_REPO = "https://github.com/IAHispano/Applio.git"
APPLIO_REV = "445b0f628ad2481415871325b7012d01cc9b52bc"  # tag 3.7.2

UNVERIFIED = ("UNVERIFIED on this Mac: the Applio source, packages and pretrained files below were chosen by reading the "
              "sources on 2026-12-17. Nothing here has been installed or run. Applio 3.7.2 has a code path for Apple "
              "Silicon (mps, spectral steps on the CPU), but training speed, memory use and result quality are unknown.")

PACKAGES = ("torch==2.11.0", "torchaudio==2.11.0", "numpy==2.4.6", "scipy==1.18.0", "librosa==0.11.0", "soundfile==0.14.0",
            "soxr==1.1.0", "faiss-cpu==1.14.3", "scikit-learn==1.10.0", "transformers==5.13.1", "matplotlib==3.11.0",
            "tensorboard==2.21.0", "tqdm==4.68.4", "einops==0.8.2", "requests==2.34.2")
PACKAGE_NOTES = [
    ["Applio 3.7.2 (git clone, pinned commit)", "MIT", "repository about 55 MB", "run from the clone, not installed as a package"],
    ["torch 2.11.0", "BSD-3-Clause", "81 MB wheel", ""],
    ["torchaudio 2.11.0", "BSD", "0.7 MB wheel", ""],
    ["transformers 5.13.1", "Apache-2.0", "12 MB wheel", ""],
    ["scipy 1.18.0, numpy 2.4.6, scikit-learn 1.10.0", "BSD", "about 45 MB of wheels", ""],
    ["faiss-cpu 1.14.3", "MIT", "5 MB wheel", "builds the .index"],
    ["matplotlib 3.11.0, tensorboard 2.21.0", "PSF-based, Apache-2.0", "15 MB of wheels", ""],
    ["librosa, soundfile, soxr, tqdm, einops, requests", "ISC, BSD, LGPL-2.1, MPL-2.0/MIT, MIT, Apache-2.0", "about 3 MB", ""],
    ["their dependencies (numba, llvmlite and others, not pinned)", "mostly BSD, MIT, Apache-2.0 (not audited one by one)", "size not measured", ""],
]

_HF = "https://huggingface.co/IAHispano/Applio/resolve/5cab9acca00deb55a29bc2340acbcfc3568e00b5/Resources/pretrained_v2"
_PRE_LICENCE = "MIT (repository card); from lj1995/VoiceConversionWebUI, trained on VCTK"
PRETRAINED = {  # sample rate -> (generator, discriminator): (size, sha256)
    32000: ((73950049, "2332611297b8d88c7436de8f17ef5f07a2119353e962cd93cda5806d59a1133d"),
            (142875703, "bd7134e7793674c85474d5145d2d982e3c5d8124fc7bb6c20f710ed65808fa8a")),
    40000: ((73106273, "3b2c44035e782c4b14ddc0bede9e2f4a724d025cd073f736d4f43708453adfcb"),
            (142875703, "6b6ab091e70801b28e3f41f335f2fc5f3f35c75b39ae2628d419644ec2b0fa09")),
    48000: ((75465569, "b5d51f589cc3632d4eae36a315b4179397695042edc01d15312e1bddc2b764a4"),
            (142875703, "2269b73c7a4cf34da09aea99274dabf99b2ddb8a42cbfb065fb3c0aa9a2fc748")),
}
SAMPLE_RATES = tuple(PRETRAINED)


def check_rate(rate) -> int:
    try:
        rate = int(rate)
    except (TypeError, ValueError):
        rate = 0
    if rate not in PRETRAINED:
        raise DistillError(f"Sample rate must be one of {', '.join(map(str, SAMPLE_RATES))}.")
    return rate


def source_dir(root: Path) -> Path:
    return root / "applio"


def pretrained(rate: int) -> tuple[Download, Download]:
    out = []
    for kind, (size, sha) in zip(("G", "D"), PRETRAINED[check_rate(rate)]):
        name = f"f0{kind}{int(rate) // 1000}k.pth"
        out.append(Download(f"Pretrained {'generator' if kind == 'G' else 'discriminator'} {name}", f"{_HF}/{name}", size,
                            f"engine/rvc-train/{name}", _PRE_LICENCE, sha256=sha))
    return out[0], out[1]


def shared_files() -> tuple[Download, ...]:
    """ContentVec and RMVPE, the same pinned files as the conversion engine, placed where Applio's scripts look."""
    prefix = "engine/rvc/"
    return tuple(Download(d.name, d.url, d.size, "applio/rvc/" + d.dest[len(prefix):], d.licence, d.sha256, d.git_sha1)
                 for d in distill.RVC_FILES if "fcpe" not in d.dest)


def files(rate: int) -> tuple[Download, ...]:
    return shared_files() + pretrained(rate)


def setup_steps(root: Path) -> list[Step]:
    src, venv = source_dir(root), root / f"{ENGINE}-venv"
    steps = [] if (src / ".git").is_dir() else [
        Step(["git", "clone", "--filter=blob:none", APPLIO_REPO, str(src)], {}, str(root), "fetch the Applio source")]
    return steps + [
        Step(["git", "-C", str(src), "checkout", APPLIO_REV], {}, str(root), "pin the commit"),
        Step(["uv", "venv", "--allow-existing", "--python", "3.12", str(venv)], {}, str(root), "create the training environment"),
        Step(["uv", "pip", "install", "--python", str(distill.venv_python(root, ENGINE)), *PACKAGES], {}, str(root),
             "install the training packages"),
    ]


def require_files(root: Path, rate: int) -> None:
    """Checked before every stage: Applio downloads a missing file by itself, so setup must provide them first."""
    src = source_dir(root)
    missing = [str(root / d.dest) for d in files(rate)
               if not (root / d.dest).is_file() or (root / d.dest).stat().st_size != d.size]
    if not (src / "rvc" / "train" / "train.py").is_file():
        missing.insert(0, str(src / "rvc" / "train" / "train.py"))
    if missing:
        raise DistillError(f"Training files for {rate} Hz are missing (run the training engine setup): " + ", ".join(missing))


# ---- the owner's audio

AUDIO_SUFFIXES = (".wav", ".mp3", ".flac", ".ogg", ".m4a", ".aac", ".aif", ".aiff", ".opus")
ZIP_LIMIT = 2_000_000_000  # total unpacked bytes
ZIP_FILES = 3000
TOO_LITTLE_MINUTES, GOOD_MINUTES = 5.0, 10.0


def unpack_audio_zip(archive: Path, dest: Path) -> list[Path]:
    """Only audio entries, written under fixed numbered names, so no path inside the zip is ever used."""
    if not archive.is_file() or not zipfile.is_zipfile(archive):
        raise DistillError(f"Not a readable zip file: {archive}")
    with zipfile.ZipFile(archive) as z:
        entries = sorted((i for i in z.infolist() if not i.is_dir() and "__MACOSX/" not in i.filename
                          and not Path(i.filename).name.startswith(".")
                          and Path(i.filename).suffix.lower() in AUDIO_SUFFIXES), key=lambda i: i.filename)
        if not entries:
            raise DistillError(f"The zip holds no audio files ({', '.join(AUDIO_SUFFIXES)}).")
        if len(entries) > ZIP_FILES or sum(i.file_size for i in entries) > ZIP_LIMIT:
            raise DistillError(f"Refused: more than {ZIP_FILES} audio files or {distill.human(ZIP_LIMIT)} unpacked.")
        dest.mkdir(parents=True, exist_ok=True)
        out = []
        for n, info in enumerate(entries, 1):
            target = dest / f"zip_{n:04d}{Path(info.filename).suffix.lower()}"
            with z.open(info) as src, target.open("wb") as fh:
                shutil.copyfileobj(src, fh)
            out.append(target)
    return out


def synthetic_matches(sources: list[Path], synthetic_dirs: list[Path]) -> list[Path]:
    """Sources that are byte-for-byte a studio-made clip."""
    by_size: dict[int, list[Path]] = {}
    for folder in synthetic_dirs:
        if folder.is_dir():
            for p in folder.rglob("*.wav"):
                by_size.setdefault(p.stat().st_size, []).append(p)
    hashes: dict[Path, str] = {}
    bad = []
    for s in sources:
        same = by_size.get(s.stat().st_size, [])
        if same and distill.sha256(s) in {hashes.setdefault(p, distill.sha256(p)) for p in same}:
            bad.append(s)
    return bad


def to_wav_command(ffmpeg: str, src: Path, dst: Path) -> list[str]:
    return [ffmpeg, "-y", "-v", "error", "-protocol_whitelist", "file,pipe", "-i", str(src), "-vn", "-ac", "1",
            "-c:a", "pcm_s16le", str(dst)]


def audio_seconds(folder: Path) -> float:
    total = 0.0
    for p in folder.glob("*.wav"):
        try:
            with wave.open(str(p), "rb") as w:
                total += w.getnframes() / w.getframerate()
        except (wave.Error, OSError, EOFError) as exc:
            raise DistillError(f"{p} cannot be read as a wav file.") from exc
    return total


def verdict(seconds: float) -> str:
    minutes = seconds / 60
    if minutes < TOO_LITTLE_MINUTES:
        word = "TOO LITTLE. Add more speech: about 10 minutes is suggested."
    elif minutes < GOOD_MINUTES:
        word = "Usable, but about 10 minutes is better."
    else:
        word = "Enough."
    return f"{minutes:.1f} minutes of audio (silence included). {word}"


# ---- stages

def run_dir(root: Path, name: str) -> Path:
    return root / "myvoice" / distill.safe_name(name)


def train_env(root: Path, run: Path) -> dict[str, str]:
    cfg = root / "applio-config"
    return {"APPLIO_LOGS_DIR": str(run), "APPLIO_CONFIG_DIR": str(cfg), "MPLCONFIGDIR": str(cfg / "mpl"),
            "HF_HOME": str(cfg / "hf"), "HF_HUB_OFFLINE": "1", "TRANSFORMERS_OFFLINE": "1",
            "TORCH_FORCE_WEIGHTS_ONLY_LOAD": "1", "PYTORCH_ENABLE_MPS_FALLBACK": "1", "PYTHONUNBUFFERED": "1"}


def _script(root: Path, *parts: str) -> list[str]:
    return [str(distill.venv_python(root, ENGINE)), str(source_dir(root).joinpath("rvc", "train", *parts))]


def preprocess_command(root: Path, run: Path, rate: int) -> list[str]:
    # experiment, input, rate, processes, cutting, high-pass filter, chunk seconds, overlap seconds, normalisation
    return [*_script(root, "preprocess", "preprocess.py"), str(run / "exp"), str(run / "audio"), str(check_rate(rate)),
            "4", "Automatic", "True", "3.0", "0.3", "post"]


def _gpus(accelerator: str) -> str:
    if accelerator not in ("mps", "cpu"):
        raise DistillError("Accelerator is mps or cpu.")
    return "0" if accelerator == "mps" else "-"


def extract_command(root: Path, run: Path, rate: int, accelerator: str) -> list[str]:
    # experiment, pitch method, processes, gpu, rate, embedder, custom embedder, silent samples
    return [*_script(root, "extract", "extract.py"), str(run / "exp"), "rmvpe", "2", _gpus(accelerator), str(check_rate(rate)),
            "contentvec", "None", "2"]


def train_command(root: Path, run: Path, rate: int, epochs, batch, save_every, accelerator: str) -> list[str]:
    epochs, batch, save_every = int(epochs or 0), int(batch or 0), int(save_every or 0)
    if min(epochs, batch, save_every) < 1:
        raise DistillError("Epochs, batch size and 'save every' must be at least 1.")
    if save_every > epochs:
        raise DistillError("'Save every' cannot be larger than the number of epochs.")
    g, d = (str(root / f.dest) for f in pretrained(rate))
    # name, save every, epochs, G, D, gpu, batch, rate, keep latest only, save small weights, cache, cleanup, vocoder, checkpointing
    inner = [str(source_dir(root) / "rvc" / "train" / "train.py"), "exp", str(save_every), str(epochs), g, d, _gpus(accelerator),
             str(batch), str(check_rate(rate)), "True", "True", "False", "False", "HiFi-GAN", "False"]
    return [str(distill.venv_python(root, ENGINE)), str(TRAIN_SCRIPT), str(run), str(source_dir(root)), *inner]


def index_command(root: Path, run: Path) -> list[str]:
    return [*_script(root, "process", "extract_index.py"), str(run / "exp"), "Auto"]


_WEIGHTS = re.compile(r"^exp_(\d+)e_(\d+)s\.pth$")


def weights(run: Path) -> list[Path]:
    """The small usable models the trainer wrote, newest epoch first."""
    found = [(int(m.group(1)), int(m.group(2)), p) for p in (run / "exp").glob("*.pth") if (m := _WEIGHTS.match(p.name))]
    return [p for *_, p in sorted(found, reverse=True)]


def resume_state(run: Path) -> str:
    """'fresh' or 'resume'; a half-written checkpoint is refused, because the trainer would silently start over."""
    pair = [run / "exp" / f"{k}_2333333.pth" for k in ("G", "D")]
    present = [p for p in pair if p.exists()]
    if not present:
        return "fresh"
    if len(present) != 2 or not all(zipfile.is_zipfile(p) for p in pair):
        raise DistillError(f"The checkpoints in {run / 'exp'} are incomplete or damaged (stopped while saving?). "
                           "Delete this voice and collect the audio again, or remove G_2333333.pth and D_2333333.pth "
                           "yourself to restart from the pretrained files.")
    return "resume"
