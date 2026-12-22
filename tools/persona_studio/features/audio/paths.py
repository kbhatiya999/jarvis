"""Audio file layout (plan 111/1.25): one place returning every folder the Audio pages use.

Layout under tools/persona_studio/ (none of these touch tools/persona_studio/work/):
  models/<purpose>/<option-id>/     downloaded audio models (git-ignored)
    expressive-tts/
      qwen3-tts-1.7b-customvoice-8bit/
      kokoro-82m-bf16/
  recipes/<slug>.json               named Audition recipes (git-ignored)
  reference/                        owner's reference recording & words only (git-ignored)
    reference_speech.wav
    reference_clean.wav
    reference_words.txt
    small_voice_tune.json           Pace & Variation owned by Small voice
    _cache/
      whisper-cache/                moved from reference/whisper-cache
      separator-cache/              moved from reference/separator-cache
      separated/                    moved from reference/separated
      qwen/                         moved from reference/qwen
  generated/                        outputs made by Audition & Small voice (git-ignored)
    audition/                       per-Play clips & download status json
    small-voice/
      preview/                      cached expressive input previews
      quick/ | small/ | large/      per-size helper outputs
"""
from __future__ import annotations

import shutil
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[2]
MODELS_ROOT = STUDIO_ROOT / "models"
EXPRESSIVE_MODELS_ROOT = MODELS_ROOT / "expressive-tts"
RECIPES_DIR = STUDIO_ROOT / "recipes"
REFERENCE_DIR = STUDIO_ROOT / "reference"
REFERENCE_CACHE_DIR = REFERENCE_DIR / "_cache"
GENERATED_DIR = STUDIO_ROOT / "generated"
AUDITION_GENERATED_DIR = GENERATED_DIR / "audition"
DOWNLOAD_STATE_DIR = AUDITION_GENERATED_DIR / "downloads"
SMALL_VOICE_GENERATED_DIR = GENERATED_DIR / "small-voice"
SMALL_VOICE_PREVIEW_DIR = SMALL_VOICE_GENERATED_DIR / "preview"

LEGACY_AUDITION_SETTINGS_FILE = REFERENCE_DIR / "audition_settings.json"
SMALL_VOICE_TUNE_FILE = REFERENCE_DIR / "small_voice_tune.json"

_LEGACY_REF_CACHES = ("whisper-cache", "separator-cache", "separated", "qwen")


def small_voice_size_dir(size: str) -> Path:
    slug = str(size or "quick").strip().lower()
    if slug not in ("quick", "small", "large"):
        slug = "quick"
    return SMALL_VOICE_GENERATED_DIR / slug


def reference_cache(name: str) -> Path:
    return REFERENCE_CACHE_DIR / name


def migrate_reference_caches() -> list[str]:
    """One-time idempotent move of helper caches from reference/<name> to reference/_cache/<name>.

    Only moves folders that exist at the old path and do not yet exist at the new path.
    Never deletes anything.
    """
    moved: list[str] = []
    for name in _LEGACY_REF_CACHES:
        src = REFERENCE_DIR / name
        dst = REFERENCE_CACHE_DIR / name
        if src.exists() and not dst.exists():
            try:
                REFERENCE_CACHE_DIR.mkdir(parents=True, exist_ok=True)
                shutil.move(str(src), str(dst))
                moved.append(name)
            except OSError:
                continue
    return moved
