# Plan 98 · Persona Studio in layers: independent feature modules

Owner decision (2026-12-16): the studio's `tools/persona_studio/app.py` had grown to one 550-line file holding every tab, so two people (or two agents) could not work on different features without colliding. The studio is split into layers so each feature can be built, tested and changed on its own.

**The rules (decided by the Builder):**
- `core/` is the domain: pure Python, never imports gradio, `studio/` or `features/`.
- `studio/` is the shared kit: paths, persona helpers, UI helpers, the feature registry and the shell. It never imports `features/`.
- `features/<id>/` is one feature: its handlers, its UI, its own tests. A feature imports only `core/` and `studio/`, never another feature. Things two features share move down into `studio/`.
- Features are discovered by folder, so adding one edits no shared file.
- `app.py` is only the entry point.

## 1.1 The kit and the registry, cited as 98/1.1

`tools/persona_studio/studio/` is the shared kit. It imports `core/` and gradio only, never `features/`, `app.py` or `api.py`.

| File | Job |
|---|---|
| `tools/persona_studio/studio/paths.py` | `HERE`, `PERSONAS`, `WORK`, `FIT_WORK`, `VOICE_OUT`, `VOICE_DATASET`, `VOICE_CORPUS`. Handlers read them as `paths.NAME` at call time, so tests monkeypatch `paths`, not a handler module. |
| `tools/persona_studio/studio/personas.py` | `persona_ids`, `local_persona_ids`, `safe_name`, `persona_dir` (a known persona's folder, else `gr.Error`), `PURPOSES`. |
| `tools/persona_studio/studio/ui_kit.py` | `data_uri`, `phone_html`. |
| `tools/persona_studio/studio/feature.py` | The frozen dataclass `Feature(id, title, order, build, api=None)`. `build(ctx)` runs inside the feature's `gr.Tab(title)`; `api()` runs inside the Blocks and registers script endpoints with `gr.api`. |
| `tools/persona_studio/studio/context.py` | `Context`: the `demo` Blocks, the `persona` dropdown (and its first value), the `bench` state and the `bench_item` dropdown. Sources writes `bench` and updates `bench_item`; Media reads both. The shell creates `bench_item` with `render=False` and Media calls `ctx.bench_item.render()` in its own tab, so it still shows in the Media tab. |
| `tools/persona_studio/studio/registry.py` | `discover()`: finds every `features.<name>.feature` with `pkgutil`, reads its `FEATURE`, sorts by `(order, id)`. It raises `RegistryError` on a duplicate id, a folder with no `feature.py` or a module with no `FEATURE`. It imports the `features` package by name (`importlib`), so the kit has no import of `features`. |
| `tools/persona_studio/studio/shell.py` | `build_app()`: the Blocks, the title and header text, the persona picker, the `Context`, one `gr.Tab` per feature, then each feature's `api` hook. |

`tools/persona_studio/app.py` is only the entry point (`from studio.shell import build_app`, then the launch block with `GRADIO_SERVER_NAME` and `GRADIO_SERVER_PORT`).
`tools/persona_studio/api.py` no longer imports `app` (the old cycle is gone): it re-exports the endpoints of `tools/persona_studio/features/sources/api.py`, `tools/persona_studio/features/media/api.py` and `tools/persona_studio/features/export/api.py` under their old names, and keeps `ENDPOINTS`. The endpoints are registered by each feature's `api` hook, with the same `api_name` as before, so the Bruno flow is unchanged. A new feature's endpoints need no edit in `api.py`; the file is a facade for scripts and `tests/test_api.py`.

### How to add a feature

Create the folder `tools/persona_studio/features/<id>/` and touch nothing else:
1. `__init__.py` (empty).
2. `feature.py` with `FEATURE = Feature(id="<id>", title="<tab label>", order=<unused number>, build=build)`. `id` must equal the folder name and `order` must be unused (tabs sort by `(order, id)`; the seven existing ones use 10 to 70). Add `api=register` when the feature has script endpoints.
3. `handlers.py`: the plain handler functions (gradio only for `gr.Error` and `gr.update`).
4. `ui.py`: `build(ctx)` with the `gr.*` layout and the event wiring.
5. A test file `tests/test_<id>_*.py` that imports only that feature, `core` and `studio`.

If two features need the same function, move it down into `tools/persona_studio/studio/`. `tests/test_layers.py` and `tests/test_registry.py` fail when a rule is broken or a folder is not picked up.

Tests: `tools/persona_studio/tests/test_registry.py` (the seven features in order 10 to 70, the seven tab labels, an extra folder added to `features.__path__` shows up with no shared edit, duplicate ids and a missing `FEATURE` are refused).

## 1.2 Each tab becomes a feature module, cited as 98/1.2

Each tab moved out of the old 550-line `app.py` into `features/<id>/` (`feature.py`, `handlers.py`, `ui.py`). The layout, labels, tab order and every `api_name` are unchanged.

| Feature (order) | Tab | Files |
|---|---|---|
| `sources` (10) | Sources | `tools/persona_studio/features/sources/handlers.py` (`do_search`, `do_fetch`, `do_import_local`, `bench_choices`), `tools/persona_studio/features/sources/ui.py`, `tools/persona_studio/features/sources/api.py` (`api_search`, `api_fetch_commons`, `api_import_local`) |
| `media` (20) | Media | `tools/persona_studio/features/media/handlers.py` (`process_asset`, `do_process`), `tools/persona_studio/features/media/ui.py`, `tools/persona_studio/features/media/api.py` (`api_process`, `api_prepare`, `api_flow_clips`) |
| `fit_loop` (30) | Fit and Loop | `tools/persona_studio/features/fit_loop/handlers.py` (`check_fit_inputs`, `fl_fit`, `fl_loop`, `fl_save`), `tools/persona_studio/features/fit_loop/ui.py` |
| `manifest` (40) | Manifest | `tools/persona_studio/features/manifest/handlers.py` (`load_manifest_fields`, `save_manifest_fields`), `tools/persona_studio/features/manifest/ui.py` |
| `export` (50) | Export | `tools/persona_studio/features/export/handlers.py` (`export_pack`), `tools/persona_studio/features/export/ui.py`, `tools/persona_studio/features/export/api.py` (`api_export`) |
| `voice` (60) | Voice | `tools/persona_studio/features/voice/handlers.py` (`voice_render`, `voice_build`, `voice_refresh_stats`), `tools/persona_studio/features/voice/ui.py` (composes the panels of plan 99, see `docs/handover/99-voice-lab.md`) |
| `activity` (70) | Activity | `tools/persona_studio/features/activity/handlers.py` (the ledger and where things live, 99/1.1), `tools/persona_studio/features/activity/ui.py` |

Traps:
- Paths are read at call time as `paths.NAME`. A test that redirects a folder patches `studio.paths` (for example `monkeypatch.setattr(paths, "PERSONAS", tmp)`), not a handler module.
- The Sources events update the Media tab's workbench dropdown through `ctx.bench_item` (see 98/1.1).
- Tests moved with the code: the old `tests/test_app.py` became `tests/test_manifest_handlers.py`, `tests/test_media_handlers.py`, `tests/test_export_handlers.py` and `tests/test_sources_handlers.py`; `tests/test_fit_loop.py`, `tests/test_upscale.py` and `tests/test_voice.py` now call the feature handlers.

## 1.3 The layering guard, cited as 98/1.3

`tools/persona_studio/tests/test_layers.py` scans imports with `ast` (nothing is imported) and fails with the file, line and offending import when:
- a `core/*.py` file imports gradio, `studio`, `features`, `app` or `api`;
- a `studio/*.py` file imports `features`, `app` or `api`;
- a `features/<X>/*.py` file imports `features.<Y>` (Y other than X), `app`, `api` or a relative import above its own package;
- `app.py` imports anything but `os` and `studio.shell`;
- a `features/<id>/` has no `feature.py` with a top-level `FEATURE = Feature(...)`, its `id` is not the folder name, or ids or orders repeat.

`tools/persona_studio/tests/test_registry.py` covers the runtime side (98/1.1).

A feature also sets `group` and `hint` on its `Feature` so the navigation can list it under a heading (see `docs/handover/100-studio-layout.md`).
