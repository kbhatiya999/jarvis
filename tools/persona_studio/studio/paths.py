"""Folders the studio reads and writes. Handlers read these as `paths.NAME` at call time so tests can monkeypatch them."""
from __future__ import annotations

import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent  # tools/persona_studio
PERSONAS = HERE / "personas"
WORK = Path(tempfile.gettempdir()) / "persona_studio_work"
WORK_DIR = HERE / "work"  # git-ignored: everything the studio produces lives under here
FIT_WORK = HERE / "work" / "fit"  # git-ignored; fit and loop results are written here, never into a bundled persona
VOICE_OUT = HERE / "work" / "voice" / "out"
VOICE_DATASET = HERE / "work" / "voice" / "dataset"
VOICE_CORPUS = HERE / "voice" / "corpus_en.txt"
VOICE_DIR = HERE / "work" / "voice"  # everything the Voice Lab owns (plan 99)
VOICE_REF = VOICE_DIR / "ref"  # reference wavs, each with an optional sidecar <name>.txt transcript
VOICE_ACTIVE = VOICE_DIR / "active.json"  # which references are active
VOICE_ENGINE = VOICE_DIR / "engine.json"  # the saved model and generation settings
VOICE_HF = VOICE_DIR / "hf"  # HF_HOME of the voice environment
VOICE_RECORDINGS = VOICE_DIR / "recordings"  # the owner's own recorded takes plus metadata.csv
VOICE_TRIALS = VOICE_DIR / "trials"  # one folder per trial: wavs plus trial.json
