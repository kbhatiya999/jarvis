"""Runs INSIDE work/distill/piper-venv (plan 101): `train fit ...` or `export ...` of Piper with torch.load forced to
weights_only=True. Piper itself opens a warm-start checkpoint with weights_only=False, which can execute code; this does not."""
import sys

import torch

_original = torch.load


def _safe_load(*args, **kwargs):
    kwargs["weights_only"] = True
    return _original(*args, **kwargs)


torch.load = _safe_load

if __name__ == "__main__":
    what, rest = sys.argv[1], sys.argv[2:]
    if what == "train":
        from piper_tts.train.__main__ import main
    elif what == "export":
        from piper_tts.train.export_onnx import main
    else:
        sys.exit(f"unknown action {what}")
    sys.argv = [what, *rest]
    code = 1
    try:
        main()
        code = 0
    finally:
        print(f"STUDIO-FINISHED {what} {'ok' if code == 0 else 'failed'}", flush=True)
