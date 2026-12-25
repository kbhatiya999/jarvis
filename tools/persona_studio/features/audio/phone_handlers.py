"""Audio -> Phone preparation handler (plan 111/1.30, 111/1.31, 111/1.38): export single fp32 Piper model.onnx for Android."""
from __future__ import annotations

import json
import re
import os
import shutil
from pathlib import Path

from core import distill, voice
from features.audio import handlers as ah, paths as ap, small_voice_handlers as svh
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"
PHONE_ASSETS = Path(__file__).resolve().parents[4] / "app" / "src" / "main" / "assets" / "voice-local" / "martin"
PREPARE_PHONE_SCRIPT = ap.STUDIO_ROOT / "voice" / "prepare_phone.py"


def _human_mb(num_bytes: int) -> str:
    return f"{num_bytes / 1e6:.1f} MB ({num_bytes:,} bytes)"


def _pick_export_for_size(r: Path, size: str | None) -> tuple[str | None, str, str]:
    """Return (export_name, size_slug, note). Picks chosen size export, else newest export."""
    sz = svh.normalize_size(size or "Small")
    slug = sz.lower()
    target_name = svh.size_run_name(sz)
    available = distill.names(r, "export")
    # 111/1.46 A finished round is what the owner is improving: Small prefers the highest-numbered round export.
    rounds = sorted(
        (int(m.group(1)), n) for n in available if (m := re.fullmatch(r"small_voice_round_(\d+)", n))
    )
    if sz == "Small" and rounds:
        return rounds[-1][1], slug, f"(used round export `{rounds[-1][1]}`)"
    if target_name in available:
        return target_name, slug, ""
    latest = ah.newest_export(r)
    if latest is not None:
        return latest[0], slug, f"(no {sz} export yet; used newest export `{latest[0]}`)"
    return None, slug, ""


def _copy_prepared_tree(src: Path, dst: Path) -> None:
    dst.mkdir(parents=True, exist_ok=True)
    # 111/1.38 keep only a single model.onnx (remove any stale model_int8.onnx from earlier runs).
    (dst / "model_int8.onnx").unlink(missing_ok=True)
    for name in ("model.onnx", "tokens.txt", "voice.json"):
        s = src / name
        if s.is_file():
            shutil.copyfile(s, dst / name)
    espeak_src = src / "espeak-ng-data"
    espeak_dst = dst / "espeak-ng-data"
    if espeak_src.is_dir():
        if espeak_dst.exists():
            shutil.rmtree(espeak_dst)
        shutil.copytree(espeak_src, espeak_dst)


def prepare_phone_small(size: str | None = "Small") -> str:
    """Prepare the exported Piper voice (single model.onnx) for Android assets and generated/phone/<size>/."""
    r = h.root()
    export_name, slug, note = _pick_export_for_size(r, size)
    if not export_name:
        return "No exported small voice exists yet. Export one in step 4 (Tune and hear) first."

    try:
        src = distill.child(r, "export", export_name)
        distill.load_provenance(src)
    except distill.DistillError as exc:
        return ah._sanitize(str(exc))

    onnx = src / f"{src.name}.onnx"
    cfg = Path(f"{onnx}.json")
    if not onnx.is_file() or not cfg.is_file():
        return f"Missing {onnx.name} or its .json config. Export again."

    try:
        distill.require_engine(r, "piper")
    except distill.DistillError as exc:
        return str(exc)

    espeak = r / "piper1-gpl" / "src" / "piper_tts" / "espeak-ng-data"
    if not espeak.is_dir():
        return f"Missing espeak-ng-data ({espeak}). Run the Piper setup on Distill -> V1 Prepare."

    # 111/1.38 Default OFF for --int8 (saved only ~0.4 MB): bundle one model.onnx only.
    cmd = [
        str(distill.venv_python(r, "piper")),
        str(PREPARE_PHONE_SCRIPT),
        "prepare",
        str(onnx),
        str(cfg),
        str(PHONE_ASSETS),
        str(espeak),
    ]
    try:
        proc = h.RUN(cmd, {}, str(r))
    except (voice.VoiceError, OSError) as exc:
        return f"Could not prepare voice for phone: {ah._sanitize(str(exc))}"

    fp32_file = PHONE_ASSETS / "model.onnx"
    if getattr(proc, "returncode", 1) != 0 or not fp32_file.is_file():
        tail = ah._sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
        return f"Preparing failed (exit {getattr(proc, 'returncode', 1)}). {tail}".strip()

    # 111/1.38 Remove any stale model_int8.onnx so assets contain exactly one model.onnx.
    (PHONE_ASSETS / "model_int8.onnx").unlink(missing_ok=True)

    # 111/1.31 Apply saved Small voice pace/variation from small_voice_tune.json (defaults 1.0 / 0.667).
    voice_json = PHONE_ASSETS / "voice.json"
    bundle_id = "none"
    if voice_json.is_file():
        try:
            tune = ah.load_small_voice_tune()
            meta = json.loads(voice_json.read_text(encoding="utf-8"))
            if isinstance(meta, dict):
                meta["length_scale"] = tune["length_scale"]
                meta["noise_scale"] = tune["noise_scale"]
                raw_bid = meta.get("bundle_id")
                if isinstance(raw_bid, str) and raw_bid.strip():
                    bundle_id = raw_bid.strip()
                part = voice_json.with_name(voice_json.name + ".part")
                part.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
                os.replace(part, voice_json)
        except (OSError, ValueError) as exc:
            return f"Prepared assets, but could not update voice.json: {ah._sanitize(str(exc))}"

    gen_out = ap.GENERATED_DIR / "phone" / slug
    try:
        _copy_prepared_tree(PHONE_ASSETS, gen_out)
    except OSError as exc:
        return f"Prepared assets, but could not copy to {gen_out}: {ah._sanitize(str(exc))}"

    log = FileLog(FEATURE)
    for name in ("model.onnx", "tokens.txt", "voice.json"):
        log("update", PHONE_ASSETS / name, f"prepared from {onnx.name} (fp32)")
        log("update", gen_out / name, f"copy for adb push ({slug})")

    fp32_size = fp32_file.stat().st_size
    extra = f" {note}" if note else ""
    return (
        f"Ready from `{export_name}`{extra}.\n"
        f"model.onnx: {_human_mb(fp32_size)}\n"
        f"bundle_id: {bundle_id}\n"
        f"Assets: {PHONE_ASSETS}\n"
        f"Push folder: {gen_out}\n"
        f"Push to phone with: mise run tilt:studio-voice-phone-push {slug}"
    )
