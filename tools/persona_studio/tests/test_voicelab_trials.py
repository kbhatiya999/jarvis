"""Plan 99/1.4: trials (fake worker and fake ffmpeg; no model)."""
from __future__ import annotations

import json
from pathlib import Path

import gradio as gr
import pytest
from conftest import tone

from core import audio, engine, voice
from core import trials as trials_core
from features.voice import common, handlers_trials as h
from studio import paths

MODEL_A, MODEL_B = "mlx-community/chatterbox-fp16", "mlx-community/Qwen3-TTS-12Hz-0.6B-Base-bf16"


class FakeWorker:
    started: list[voice.VoiceConfig] = []
    jobs: list[dict] = []

    def __init__(self, config=None, **kw):
        self.config = config
        FakeWorker.started.append(config)

    def __enter__(self):
        return self

    def __exit__(self, *a):
        pass

    def render(self, text, out, *, refs=None, gen=None, seed=None):
        FakeWorker.jobs.append({"text": text, "out": str(out), "refs": refs, "gen": gen, "seed": seed, "model": self.config.model})
        audio.write_wav(out, 24000, tone(1.0, rate=24000))
        return Path(out)


@pytest.fixture
def trial_env(make_wav, fake_ffmpeg, monkeypatch):
    FakeWorker.started, FakeWorker.jobs = [], []
    monkeypatch.setattr(common, "WORKER_FACTORY", FakeWorker)
    for m in (MODEL_A, MODEL_B):
        engine.cache_folder(m).mkdir(parents=True)
    ref_a = make_wav(paths.VOICE_REF / "a.wav")
    ref_b = make_wav(paths.VOICE_REF / "b.wav")
    (paths.VOICE_REF / "a.txt").write_text("alpha text\n")
    monkeypatch.setattr(h, "supported_settings", lambda model: ["exaggeration", "cfg_weight", "temperature"])
    return ref_a, ref_b


def slot(enabled, ref=None, model=MODEL_A, ex=0.1, cfg=0.5, temp=0.8, seed=-1):
    return [enabled, str(ref) if ref else None, model, ex, cfg, temp, seed]


def values(*slots):
    padded = list(slots) + [slot(False)] * (4 - len(slots))
    return [v for s in padded for v in s]


LINES = "First line.\nSecond line.\nThird line.\nFourth ignored."


def test_trials_need_a_recipe_and_a_downloaded_model(trial_env):
    ref_a, _ = trial_env
    with pytest.raises(gr.Error, match="at least one recipe"):
        h.trials_render(LINES, *values())
    with pytest.raises(gr.Error, match="pick a reference"):
        h.trials_render(LINES, *values(slot(True, None)))
    with pytest.raises(gr.Error, match="not downloaded"):
        h.trials_render(LINES, *values(slot(True, ref_a, model="mlx-community/never-downloaded")))
    assert not list(paths.VOICE_TRIALS.glob("*")) if paths.VOICE_TRIALS.exists() else True


def test_render_two_recipes_writes_wavs_trial_json_and_ledger(trial_env, ledger_rows):
    ref_a, ref_b = trial_env
    out = h.trials_render(LINES, *values(slot(True, ref_a, ex=0.3, seed=5), slot(True, ref_b, model=MODEL_B, ex=0.9)))
    msg, folder = out[0], Path(out[1])
    assert folder.parent == paths.VOICE_TRIALS and str(folder.resolve()) in msg
    # one worker per model, so the model loads once per model
    assert [c.model for c in FakeWorker.started] == [MODEL_A, MODEL_B]
    assert len(FakeWorker.jobs) == 6  # 2 recipes x 3 lines (the 4th line is dropped)
    assert FakeWorker.jobs[0]["gen"] == {"exaggeration": 0.3, "cfg_weight": 0.5, "temperature": 0.8} and FakeWorker.jobs[0]["seed"] == 5
    assert FakeWorker.jobs[0]["refs"] == [(str(ref_a.resolve()), "alpha text")]
    data = json.loads((folder / "trial.json").read_text())
    assert data["lines"] == ["First line.", "Second line.", "Third line."] and "consent" not in data
    assert [r["id"] for r in data["recipes"]] == ["r1", "r2"] and data["recipes"][1]["model"] == MODEL_B
    first = data["results"][0]
    assert first["path"] == str((folder / "r1_line1.wav").resolve()) and Path(first["path"]).is_file()
    assert Path(first["raw_path"]).is_file() and first["seconds"] > 0 and "render_seconds" in first
    assert first["settings"] == {"model": MODEL_A, "reference": str(ref_a.resolve()), "gen": {"exaggeration": 0.3, "cfg_weight": 0.5, "temperature": 0.8}, "seed": 5}
    assert "HF_HOME=" in data["commands"]["r1"] and "--model " + MODEL_A in data["commands"]["r1"]
    assert data["postprocess_filter"] == voice.POSTPROCESS_FILTER
    paths_logged = {e["path"] for e in ledger_rows()}
    assert str((folder / "trial.json").resolve()) in paths_logged and first["path"] in paths_logged and first["raw_path"] in paths_logged
    # the gradio outputs: result, folder, then 3 players + info for each of 4 slots, then the table
    assert len(out) == 2 + 4 * 4 + 1 and out[2].endswith("r1_line1.wav") and out[3].endswith("r1_line2.wav")
    assert out[5].startswith("Recipe r1") and "rendered in" in out[5] and out[9].startswith("Recipe r2") and out[13] == ""
    assert out[-1] and out[-1][0][9] == str(folder)  # the table lists it


def test_rating_saved_in_trial_json_and_table_ranks_best_first(trial_env, ledger_rows):
    ref_a, ref_b = trial_env
    out = h.trials_render("Only one.", *values(slot(True, ref_a), slot(True, ref_b)))
    folder = out[1]
    h.trials_rate(folder, 1, 2, "robotic")
    msg, table = h.trials_rate(folder, 2, 5, "that is me")
    data = json.loads((Path(folder) / "trial.json").read_text())
    assert data["ratings"] == {"r1": {"rating": 2, "note": "robotic"}, "r2": {"rating": 5, "note": "that is me"}}
    assert [row[2] for row in table] == ["r2", "r1"] and table[0][0] == 5 and table[0][8] == "that is me"
    assert ledger_rows()[0]["action"] == "update" and ledger_rows()[0]["path"].endswith("trial.json")
    with pytest.raises(gr.Error, match="1 to 5"):
        h.trials_rate(folder, 1, 9, "")
    with pytest.raises(gr.Error, match="Pick a rating"):
        h.trials_rate(folder, 1, None, "")
