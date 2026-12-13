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

## 77/1.7 Studio automation: stable API endpoints, Bruno flow and `studio:pack`

- `tools/persona_studio/api.py`: stateless endpoints (`api_search`, `api_fetch_commons`, `api_import_local`, `api_process`, `api_prepare`, `api_export`) registered with `gr.api`; the UI's own handlers have `ui_` names. Only personas in the folder and Wikimedia or Internet Archive URLs are accepted; the server listens on 127.0.0.1.
- `tools/persona_studio/bruno/pack` is the flow `mise run tilt:studio-pack` runs through `scripts/studio.sh`: copy `mj` to the git-ignored `mj-local`, fetch the files listed under `assets` in `tools/persona_studio/bruno/environments/local.bru` (two photos and one sound; each line says its kind, purpose, crop focus and trim; a video line with kind `clip` makes the animated clip, and there is none yet because Wikimedia rate-limited the download), export version 3 as `mj.zip` (not bundled), save it to Downloads and push it to the phone. `tools/persona_studio/bruno/local` adds one local file (run with `bru run local --env local` and the `file`, `credit`, `kind`, `purpose`, `start` and `duration` variables).
- Gradio answers in two steps (a POST gives an `event_id`, a GET gives a server-sent event), so each action is a pair of `.bru` files.
- A download that gets HTTP 429 waits and retries, and a file already fetched is reused.
- The phone does not take a pack with the same version again: raise `version` in the environment file before a rebuild meant to replace it.
- Tests: `tools/persona_studio/tests/test_api.py`.

## 77/2.1 `PackValidator` in `:core-persona`

Kotlin port of `tools/persona_studio/validate.py` in pure `commonMain` (iOS targets still compile). Files in `core-persona/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/persona/pack/`: `PackModel.kt` (`PackErrorCode`, `PackError`, `PackLimits`, `PackMode`, `PackEntry`, the `PackEntries` interface, `PackManifest`, `PackResult`), `PackValidator.kt`, `ManifestParser.kt` and `ImageSize.kt`.

- **Codes (exact):** `ZIP_SLIP`, `TOO_LARGE`, `BOMB`, `NO_MANIFEST`, `BAD_ASPECT`, `SYMLINK`, `BAD_EXTENSION`, `BAD_NAME`, `NOT_ZIP`, `ZIP_TOO_LARGE`, `TOO_MANY_ENTRIES`, `BAD_MANIFEST`, `MISSING_FILE`, `ASSET_TOO_BIG`, `USER_LOCAL_BUNDLED`.
- **Limits (from `x-pack-limits`):** 200 entries, 2 MiB per entry and 40 MiB total uncompressed, ratio at most 100:1, extensions `.webp .png .jpg .ogg .ttf .json`, zip at most 5 MiB bundled or 25 MiB saf; still 120 KB, clip 800 KB, audio 80 KB, font 150 KB.
- **Two stages as in validate.py:** structure first (names, symlink, extension, sizes, ratio, entry count, zip size); the manifest and assets only when the structure is clean.
- **Manifest:** `ManifestParser` is a hand port of `tools/persona_studio/schema/manifest.v2.json` over kotlinx.serialization `JsonElement` (the module does not apply the serialization compiler plugin, so there are no `@Serializable` classes); every schema problem is `BAD_MANIFEST` with the JSON path.
- **BAD_ASPECT** comes from the real header of the still (`ImageSize`: PNG IHDR, JPEG SOF, WebP VP8, VP8L and VP8X), 2 percent tolerance, never from manifest metadata; an unreadable image is also `BAD_ASPECT`.
- **Counted reads:** `PackEntries.read(name, maxBytes)` returns null when the entry holds more real bytes than the cap. The validator caps each read at the size the header declared (itself at most 2 MiB), so a header that lies small gets `TOO_LARGE` instead of memory.
- **Decision (NFC):** `commonMain` has no Unicode normaliser, so `PackValidator.isNfcSafe` is stricter than Python: a name with any combining mark or conjoining Hangul jamo is `BAD_NAME`; precomposed names pass. The fixture `bad_name.zip` is caught.
- **JVM adapter:** `core-persona/src/androidMain/kotlin/com/kbhatiya999/jarvis/core/persona/pack/FilePackEntries.kt` implements `PackEntries` over a zip file: it parses the central directory itself (java.util.zip hides the unix mode and the UTF-8 flag), parses at most 201 records, refuses zip64 as `NOT_ZIP`, and `PackValidator.validateFile(file, mode)` maps unreadable files to `NOT_ZIP`.

## 77/2.2 `PersonaPackStore` and unpacking into `filesDir/personas/<id>/`

`core-persona/src/androidMain/kotlin/com/kbhatiya999/jarvis/core/persona/pack/PackInstaller.kt` holds all rules (no Android classes, so it is unit tested on the JVM); `app/src/main/java/com/kbhatiya999/jarvis/persona/PersonaPackStore.kt` binds it to `filesDir/personas`.

- **API:** `install(InputStream, PackMode)`, `list()`, `manifest(id)`, `dir(id)`, `delete(id)`. Result is the sealed `PackInstallResult`: `Installed(manifest, replaced)`, `NotNewer(id, installedVersion, offeredVersion)`, `Invalid(errors)`, `Failed(message)`. Ids are matched against the id regex before touching a path.
- **Counted bytes:** the stream is copied to a temp zip with a cap of 5 MiB (bundled) or 25 MiB (saf) and stops reading at cap + 1, so an endless stream is cut. Unpacking uses `ZipInputStream` and counts the bytes actually produced per entry (cap: the size the validator accepted) and in total (40 MiB), whatever the headers say. A canonical-path check repeats the zip-slip rule.
- **Atomic install:** files go to `personas/.tmp/<uuid>/out` and are renamed to `personas/<id>`; an installed pack is moved aside first and restored if the rename fails. The temp dir is always removed.
- **Version rule:** an installed pack is replaced only when the offered manifest `version` is higher; same or lower gives `NotNewer`.
- Tests: `PackInstallerTest.kt` (install, list, delete, version rule, invalid pack leaves nothing, endless stream capped, not a zip).

## 77/2.3 Bundled `mj` starter pack loader

`app/src/main/java/com/kbhatiya999/jarvis/persona/BundledPacks.kt`: `BundledPacks.install(context)` installs every zip in `assets/personas/mj` through the store in `BUNDLED` mode (at most 5 MiB, no `user-local`). It runs once per app install or upgrade (keyed on the package last update time in SharedPreferences `persona_bundled`); a pack already installed at the same or a higher version is kept. It is not called from anywhere yet (the main session wires it).

- **Committed bundled pack:** `app/src/main/assets/personas/mj/mj.zip` holds the populated `mj` starter pack (version 4, two stills and one audio bite, `PD` licence with credit and `sourceUrl`, at most 5 MiB in `BUNDLED` mode; `coach` block unchanged; see 77/2.6).
- Test: `BundledMjPackTest.kt` validates the committed zip in `BUNDLED` mode, checks its media, provenance and 5 MiB cap, installs it, and verifies upgrading over an installed version 3 pack (77/2.6).

## 77/2.4 SAF `.zip` import launcher

`app/src/main/java/com/kbhatiya999/jarvis/persona/PersonaPackImporter.kt`: `contract()` returns `ActivityResultContracts.OpenDocument()` (launch it with `mimeTypes`, `application/zip`); `suspend importUri(context, uri)` opens the stream on `Dispatchers.IO` and installs in `SAF` mode, so the 25 MiB cap applies to the bytes actually read. `PackImportResult` is an alias of `PackInstallResult`; `describe(errors)` gives a one-line message. **Not wired into any screen** (the main session does that) and not exercised on a device.

## 77/2.5 Importer tests against the studio fixtures

`core-persona/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/persona/pack/PackValidatorTest.kt` reads the real zips in `tools/persona_studio/tests/fixtures/` (Gradle runs unit tests with `core-persona` as the working dir) and asserts each bad zip returns exactly its one code and `good_minimal.zip` is valid. It also covers `NOT_ZIP`, `ZIP_TOO_LARGE`, `TOO_MANY_ENTRIES`, `BAD_MANIFEST`, `MISSING_FILE`, `ASSET_TOO_BIG`, `USER_LOCAL_BUNDLED`, an image whose real size contradicts the declared aspect, a spoofed header (declared small, real big) hitting the byte cap, and the PNG, JPEG and WebP header parsers. 12 tests there, 5 in `PackInstallerTest.kt`, 2 in `BundledMjPackTest.kt`. Run: `./gradlew :core-persona:testDebugUnitTest`.

- **Not done:** animated clips and a custom font are still not bundled for `mj` (two `PD` stills and one `PD` audio bite were added in 77/2.6); drawing and activating a pack came in 76/7.1; nothing was run on a device; the zip64 format is refused; a header that lies inside a real zip is covered through the counted reader, not through a hand-forged central directory.

## Wiring (main session, 2026-12-12)

`MainActivity` calls `BundledPacks.install` once on a background thread when it starts. `PersonaPluginsScreen.kt` has a "Persona packs" block: the installed packs with Remove, and "Import a pack (.zip)" which launches `PersonaPackImporter` and shows the result (installed, not newer, or the error codes). The stage draws pack art and a pack can be activated (76/7.1).

## 77/2.6 Populated bundled `mj` starter pack (version 4)

`app/src/main/assets/personas/mj/mj.zip` was replaced with a populated `mj` pack (manifest `version` 4, at most 5 MiB for `BUNDLED` mode): two WebP stills (stills/portrait_0.webp and stills/portrait_1.webp inside the zip) and one audio bite (audio/speech_bite.ogg inside the zip), no clips or font, every asset licensed `PD` with non-blank `credit` and `https` `sourceUrl`, and the `coach` block unchanged (`PersonaSkillTest.kt` checks the `coach` block against `GeminiSkill.personaInstructions`). `core-persona/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/persona/pack/BundledMjPackTest.kt` (2 tests) verifies the v4 manifest, asset counts, provenance, 5 MiB cap, `BUNDLED` install, and upgrading an already installed version 3 pack of id `mj` through `PackInstaller`.

## 3.1F GitHub Release persona pack downloads, cited as 77/3.1F

> FUTURE DRAFT

Persona packs would be published as versioned .zip GitHub Release assets alongside a signed packs-index.json index carrying `id`, `name`, `version`, `bytes`, `sha256`, `downloadUrl`, `previewUrl` and `licenseSummary`. An in-app "Fetch from Releases" section in Persona plugins (`PersonaPluginsScreen.kt`) would read the index, stream the chosen zip into the app cache directory with a byte cap and SHA-256 verification, and install it through the existing `PackValidator` (`PackValidator.kt`) and `PersonaPackStore` (`PersonaPackStore.kt`, 25 MB cap), without `adb push` or file picking. Because copyright licences do not cover a real person's likeness or voice, publishing such a pack requires the owner's decision.

## 77/1.8 Persona prompt template and Google Flow helper in the Studio

Desktop Studio only. **Nothing here has been run against Google Flow: the page selectors and the refusal, sign-in, CAPTCHA and credit texts in `tools/persona_studio/core/flow.py` are unverified.** Only a Python parse check was done.

- **Template:** `tools/persona_studio/templates/persona_prompt.json` holds, with `{field}` placeholders, the pack persona (coach style, lenses, lines per purpose), the app's custom-persona JSON (voice triggers, prompt, catchphrases, stage GIF queries, UI copy) and one 9:16 clip prompt per purpose. `tools/persona_studio/templates/mj.values.json` is the worked example. A new persona is `templates/<id>.values.json` with the same fields; `tools/persona_studio/core/persona_template.py` fills it into the git-ignored `personas/<id>-flow-local/` (media and version already there are kept). The MJ `performer`, `wardrobe`, `stage` and `action_*` fields describe Michael Jackson directly in expressive stage and rehearsal scenes (sequinned jacket, fedora, the Smooth Criminal lean, moonwalk rehearsal).
- **Helper:** it attaches only to a Chrome the person started with `--remote-debugging-port` (default 9222, 127.0.0.1) and a non-default `--user-data-dir`, with one Flow project tab open, signed in, set to 9:16 and one output per prompt. It types the prompt, presses the one create button and saves the new video. It stops, saying what to do, on sign-in, a CAPTCHA, any dialog, missing credits, a refusal (never reworded or retried) or a page it does not recognise. A clip saved for the same prompt is reused.
- **Use:** with the Studio running (`mise run tilt:studio`), from `tools/persona_studio/bruno`: `bru run flow --env local` is a dry run that prints the prompts; add `--env-var confirm=true` to generate (costs credits) and build `<id>.zip` (the printed `PACK` path). Options: `--env-var flow_persona=<id>`, `purposes=wake_greeting,calm_recovery`, `cdp_port=`, `flow_version=`. The endpoint is `api_flow_clips` in `tools/persona_studio/api.py`; new dependency `playwright` (no browser download needed).
- **Licence:** clips are `user-local`, so the validator refuses them in a bundled pack; generated videos and browser profiles are git-ignored.
