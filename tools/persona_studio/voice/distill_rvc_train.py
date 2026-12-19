"""Runs INSIDE work/distill/rvctrain-venv (plan 101/1.5): <run folder> <applio folder> <train.py> <its arguments>.

Keeps the run folder on the command line (so the studio recognises its own training process) and writes one last line
saying whether the trainer succeeded. The environment (offline, weights_only) is set by the studio."""
import subprocess
import sys

if __name__ == "__main__":
    applio, command = sys.argv[2], sys.argv[3:]
    code = subprocess.call([sys.executable, *command], cwd=applio)
    print("STUDIO-FINISHED train " + ("ok" if code == 0 else f"failed (exit {code})"), flush=True)
    sys.exit(code)
