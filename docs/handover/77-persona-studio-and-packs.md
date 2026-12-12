# Plan 77: Persona Studio and persona packs

Plan 77 (owner decision, 2026-12-12) builds the Gradio Persona Studio (`tools/persona_studio/`) that makes persona packs, and the Android side that imports and plays them. The `mj` persona is Michael Jackson; every bundled asset needs an open licence and a credit.

**Pack contract (locked 2026-12-12):** `tools/persona_studio/schema/manifest.v2.json`. Stills 9:16 or 4:5 (WebP/PNG/JPG, at most 120 KB), animated WebP clips for six purposes (`wake_greeting`, `celebration_done`, `urgency_nudge`, `focus_rehearsal`, `calm_recovery`, `random_stage`; at most 480 px, 15 fps, 800 KB each), `.ogg` Opus audio bites (-16 LUFS, at most 80 KB), one optional open-licence `.ttf` (at most 150 KB). Bundled pack at most 5 MB zipped (8 MB hard cap for its APK footprint); SAF import at most 25 MB. Licences `CC0`, `PD`, `CC-BY-4.0`, `CC-BY-SA-4.0` may be bundled; `user-local` only on the phone.

Step 1 is the studio (built by a subagent in its own worktree); step 2 is the Android importer and the bundled starter pack.

## 77/1.1 Sources: Wikimedia Commons, Internet Archive and local files, credit and licence enforced

`tools/persona_studio/core/sources.py` finds and imports media. `search_commons` calls the MediaWiki API (file namespace, `imageinfo` with `extmetadata`) and `search_archive` calls Internet Archive `advancedsearch` (only items that carry a `licenseurl`). Both take an injectable `httpx.Client`; tests use `httpx.MockTransport`, so nothing in the suite touches the network.

- **Asset record:** `Asset` carries `credit`, `license`, `source_url` (written to the manifest as `sourceUrl`), the download `url` and the local `path`. Commons credit is the `Artist` (else `Credit`) field with HTML stripped.
- **Licence mapping:** `map_commons_license` and `map_archive_license` give only the schema enum `CC0`, `PD`, `CC-BY-4.0`, `CC-BY-SA-4.0`. Anything else (CC BY 3.0, NC, GFDL, unknown) maps to an empty string; the app hides such results, so they cannot be added.
- **Local files:** `import_local` always yields `user-local` with `sourceUrl` `local:<name>`; the packer refuses it for the bundled pack (77/1.2).
- **Enforcement:** `require_provenance` raises `ProvenanceError` when credit, licence or sourceUrl is missing; `tools/persona_studio/core/pack.py` and the app call the same check before any asset is written or exported.
- Tests: `tools/persona_studio/tests/test_sources.py`.

## 77/1.2 Schema validation and the pack limits

`tools/persona_studio/validate.py` is the single validator (library `validate_zip(path, mode)` and CLI `python validate.py pack.zip [--bundled|--saf]`; it prints `CODE`, entry and message tab-separated, exits 1 on any problem, `OK` and 0 otherwise; default mode is saf). Limits come from `x-pack-limits` in `tools/persona_studio/schema/manifest.v2.json`: at most 200 entries, 2 MiB per entry and 40 MiB in total uncompressed, ratio at most 100:1 per entry, extensions `.webp .png .jpg .ogg .ttf .json`, names NFC and UTF-8 (non-ASCII names need the zip UTF-8 flag), no `..`, absolute, backslash or symlink entries; zip at most 5 MiB (`--bundled`, which also refuses licence `user-local`) or 25 MiB (`--saf`).

- **Two stages:** structure first (codes `ZIP_SLIP`, `BAD_NAME`, `SYMLINK`, `BAD_EXTENSION`, `TOO_LARGE`, `BOMB`, `TOO_MANY_ENTRIES`, `ZIP_TOO_LARGE`, `NOT_ZIP`); only when clean, the manifest (`NO_MANIFEST`, `BAD_MANIFEST` from the JSON Schema, `MISSING_FILE`, `ASSET_TOO_BIG` for still 120 KB, clip 800 KB, audio 80 KB, font 150 KB, `BAD_ASPECT` from the real image size within 2 percent of 9:16 or 4:5, `USER_LOCAL_BUNDLED`). So each fixture yields exactly one code.
- **Schema:** unchanged (no meaning change, no syntax fix needed; `Draft202012Validator.check_schema` passes in a test).
- `tools/persona_studio/core/pack.py` builds the zip from a persona folder (`persona.json` plus `assets/`): adds `schema: 2` and real `bytes`, refuses missing credit, licence or sourceUrl and `user-local` when `bundled=True`, validates a temporary zip and only then writes the output (deterministic bytes: fixed timestamps, sorted entries). `budget_report` prints counts and sizes per kind and the zip size against the limit; the bundled `mj` target is about 12 stills, 3 clips, 12 audio bites, optional font, at most 5 MiB zipped.
- Persona folders: `tools/persona_studio/personas/_template/persona.json` (empty valid shape) and `tools/persona_studio/personas/mj/persona.json` (Michael Jackson tribute coach text, tokens, five decision lenses). The `mj` `assets` folder is empty on purpose: no media is committed and no licence is claimed until assets are added through the studio.
- Tests: `tools/persona_studio/tests/test_validate.py`, `tools/persona_studio/tests/test_pack.py`.

## 77/1.3 Media pipeline: stills, animated WebP clips, Opus audio bites

`tools/persona_studio/core/media.py` turns sources into pack-sized assets; each encoder lowers quality, size, fps or duration step by step and raises `MediaError` if nothing fits.

- **Stills:** `crop_box` and `crop_still` crop to 9:16 or 4:5 around a focus point; `encode_still` binary-searches WebP quality (92 down to 20), then steps the height down (1280, 1024, 800, 640, 480) until at most 120 KB.
- **Clips:** `make_clip` runs ffmpeg (`-ss`/`-t` trim, scale so no side exceeds 480 px, `fps` filter, `libwebp_anim`) over a ladder (480 px 15 fps q70 down to 240 px 8 fps q25), shortening the duration by 30 percent and retrying until at most 800 KB. `fps` and `durationMs` in the result come from the encoded fps and frame count (Pillow reads no frame delays from ffmpeg WebP).
- **Audio:** `make_audio` trims, converts to mono, runs two-pass `loudnorm` (I=-16, TP=-1.5, linear) and encodes Opus in `.ogg` at 32, 24, 16 then 12 kbit/s (then shorter duration) until at most 80 KB; `measure_lufs` re-measures the output and the result carries `lufs`.
- ffmpeg comes from mise; `_bin` falls back to `/opt/homebrew/bin`. Tests (`tools/persona_studio/tests/test_media.py`) generate inputs with ffmpeg `lavfi` sources and Pillow noise; the suite takes about a minute because of the WebP encodes.

## 77/1.4 The Gradio app

`tools/persona_studio/app.py`: `build_app()` returns the Gradio 6 `Blocks` without launching; running the file launches on `GRADIO_SERVER_NAME` (default 127.0.0.1) and `GRADIO_SERVER_PORT` (default 7860), which `scripts/studio.sh` sets. Handlers are plain functions so tests call them directly (`tools/persona_studio/tests/test_app.py`).

- **Sources tab:** search Commons or Internet Archive (results with unsupported licences are hidden), download a result by row number into a temporary workbench, or import local files as `user-local`. Internet Archive results have no direct file URL; import the file locally for those.
- **Media tab:** pick a workbench asset, kind (still, clip, audio, font), aspect, crop focus, trim start and duration, purpose; "Process and add to persona" encodes with `tools/persona_studio/core/media.py` and registers the record in the persona's `persona.json`; preview shows the image or audio.
- **Manifest tab:** tokens (dark, colours as JSON, body style, display font, shape), `coach.styleInstructions`, `coach.decisionLenses` (one per line, at most 5, enforced) and `coach.linesByPurpose` (JSON, keys limited to the six purposes).
- **Export tab:** validate, show the size budget, download the zip; "Bundled" (default on) uses the 5 MiB limit and refuses `user-local`.
- The workbench lives in the system temp folder (`persona_studio_work`); only `persona.json` and the persona `assets` folder are persistent.

## 77/1.5 Fixtures: eight bad zips and one good zip

`tools/persona_studio/tests/make_fixtures.py` generates the zips deterministically (fixed timestamps; rerun it to regenerate); the committed files are in `tools/persona_studio/tests/fixtures/`, with the same table in `tools/persona_studio/tests/fixtures/README.md`. Names and codes are a stable contract for the Kotlin tests in `:core-persona` (77/2.5). Each bad zip yields exactly its one code in the default (saf) mode.

| zip | rule broken | code |
|---|---|---|
| `good_minimal.zip` | none (manifest plus one 90x160 PNG still, CC0) | valid |
| `bad_zip_slip.zip` | entry the path ../evil.json leaves the pack root | `ZIP_SLIP` |
| `bad_oversize.zip` | one entry is 2 MiB + 1 byte uncompressed (limit 2 MiB), ratio under 100:1 | `TOO_LARGE` |
| `bad_bomb.zip` | 21 entries of 2 MiB zeros: ratio over 100:1 and 42 MiB total (limit 40 MiB), 45 KB on disk | `BOMB` |
| `bad_no_manifest.zip` | no manifest at the root | `NO_MANIFEST` |
| `bad_aspect.zip` | still declared 9:16 but the PNG is 100x100 | `BAD_ASPECT` |
| `bad_symlink.zip` | an entry carries a symlink mode | `SYMLINK` |
| `bad_extension.zip` | entry with an `.exe` extension | `BAD_EXTENSION` |
| `bad_name.zip` | entry name is NFD (`e` + U+0301), not NFC | `BAD_NAME` |

Other codes without a fixture: `NOT_ZIP`, `ZIP_TOO_LARGE`, `TOO_MANY_ENTRIES`, `BAD_MANIFEST`, `MISSING_FILE`, `ASSET_TOO_BIG`, `USER_LOCAL_BUNDLED`. Trap for the Kotlin side: the checks use the zip central directory sizes, so a real importer must also cap the bytes it actually reads while unpacking.

## 77/1.6 Tests, `uv` environment and the mise and Tilt tasks

The environment is `uv` (project `tools/persona_studio/pyproject.toml`, lock `tools/persona_studio/uv.lock`, virtualenv `.venv` beside it, Python 3.12 or newer). `uv` and `ffmpeg` come from mise; `cwebp` and `img2webp` are not used by the code.

- Run the studio: `mise run tilt:studio` (Tilt resource, http://127.0.0.1:7860); the hidden step is `studio:serve`, which calls `scripts/studio.sh`.
- Run the tests: `mise run tilt:studio-test`; the hidden step is `studio:test` (`uv run pytest -q` in the studio folder). Pytest puts the studio folder on the path (`pythonpath` in `tools/persona_studio/pyproject.toml`), so tests import `validate`, `app` and `core`.
- Suite: 59 tests (sources 18 with mocked HTTP, validate 17, pack 10, media 8, app 6), about one minute, no network. Only the media tests need ffmpeg.
- Validate a pack by hand: `uv run python validate.py pack.zip --bundled` from `tools/persona_studio`.

## 77/2.1 `PackValidator` in `:core-persona`

> IN PROGRESS

## 77/2.2 `PersonaPackStore` and unpacking into `filesDir/personas/<id>/`

> IN PROGRESS

## 77/2.3 Bundled `mj` starter pack loader

> IN PROGRESS

## 77/2.4 SAF `.zip` import launcher

> IN PROGRESS

## 77/2.5 Importer tests against the studio fixtures

> IN PROGRESS
