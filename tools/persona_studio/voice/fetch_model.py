"""111/1.25 Download one curated audio model by catalogue option id.

Usage:
    python voice/fetch_model.py <option_id>

Uses huggingface_hub.snapshot_download into the catalogue folder under models/<purpose>/<option-id>/.
Verifies total bytes against download_bytes when known and reports any mismatch without deleting files.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[1]
if str(STUDIO_ROOT) not in sys.path:
    sys.path.insert(0, str(STUDIO_ROOT))

from features.audio import catalogue  # noqa: E402


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if len(args) != 1:
        print("usage: fetch_model.py <option_id>", file=sys.stderr)
        return 2
    opt_id = args[0].strip()
    options = catalogue.downloadable_options()
    opt = options.get(opt_id)
    if opt is None or not opt.source or not opt.folder:
        print(f"unknown downloadable model id: {opt_id}", file=sys.stderr)
        return 2

    from huggingface_hub import snapshot_download

    dest = STUDIO_ROOT / opt.folder
    dest.mkdir(parents=True, exist_ok=True)
    path = snapshot_download(opt.source, local_dir=str(dest))
    total = sum(f.stat().st_size for f in dest.rglob("*") if f.is_file())
    expected = opt.download_bytes
    match = (total == expected) if expected is not None else None
    result = {
        "id": opt.id,
        "source": opt.source,
        "dest": str(path),
        "bytes": total,
        "expected_bytes": expected,
        "match": match,
    }
    print("STUDIO-FETCH-DONE " + json.dumps(result), flush=True)
    if match is False:
        print(f"size mismatch for {opt.id}: got {total} bytes, expected {expected} bytes (nothing deleted)", file=sys.stderr, flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
