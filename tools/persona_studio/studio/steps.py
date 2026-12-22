"""Pure step-status checks for guided Distill pages (plan 111/1.12).

No Gradio imports. Status comes only from `distill.engine_status`, `Path.is_file()`
on the base-file destinations that `engine_report` checks, and `distill.names`.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

from core import distill


@dataclass(frozen=True)
class StepState:
    done: bool
    reason: str = ""


def status_prepare(root: Path) -> list[StepState]:
    """Return the three step states for page V1 Prepare."""
    engine_problems = []
    for engine, label in (("rvc", "Conversion engine"), ("piper", "Speech engine")):
        st = distill.engine_status(root, engine)
        if st != "installed":
            engine_problems.append(f"{label} is {st}")
    engines_state = StepState(done=not engine_problems, reason="; ".join(engine_problems))

    missing_base = []
    if not (root / distill.BASE_CKPT).is_file():
        missing_base.append("Piper base checkpoint")
    missing_base.extend(d.name for d in distill.RVC_FILES if not (root / d.dest).is_file())
    if not missing_base:
        base_state = StepState(done=True)
    elif len(missing_base) == 1:
        base_state = StepState(done=False, reason=f"Missing {missing_base[0]}.")
    else:
        base_state = StepState(done=False, reason=f"{len(missing_base)} base files not downloaded yet.")

    has_model = bool(distill.names(root, "models"))
    model_state = StepState(done=has_model, reason="" if has_model else "No voice model added yet.")

    return [engines_state, base_state, model_state]
