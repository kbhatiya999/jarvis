# Plan 44: Multi-Pipeline `Tiltfile`, Safeguard Scripts & `mise` Tasks

Organized the developer and release workflow in [Tiltfile](../../Tiltfile), [mise.toml](../../mise.toml), and `scripts/` into five labeled top-down pipelines (`verify`, `android-dev`, `android-emu`, `android-release`, `ios-release`) with shared multi-label steps and explicit publish/secret safeguards.

---

### 44/1.1 Multi-Pipeline `Tiltfile` Layout & `00-`..`09-` Stage Prefixes
- **Five pipelines (`00-run-*` in `[pipeline, 'pipelines']`):**
  - `00-run-verify` (`verify`): `01-skill-verify` -> `02-lint` -> `03-test` -> `04-ios-kmp-compile` -> `05-android-build`
  - `00-run-android-dev` (`android-dev`): `03-test` -> `05-android-build` -> `06-phone-connect` -> `07-phone-install`
  - `00-run-android-emu` (`android-emu`): `03-test` -> `05-android-build` -> `06-emu-boot` -> `07-emu-install` (`08-emu-logs` standalone in tab; scripts pin `emulator-*` via `ANDROID_SERIAL` and never fall back to a physical Pixel)
  - `00-run-android-release` (`android-release`): `01-release-check` -> `02-lint` -> `03-test` -> `04-ios-kmp-compile` -> `05-android-build` -> `09-android-publish`
  - `00-run-ios-release` (`ios-release`, on-hold/gated separately per `AGENTS.md`): `01-release-check` -> `03-test` -> `04-ios-kmp-compile` -> `05-ios-ipa` -> `09-ios-publish`
- **Shared multi-`labels=[...]` resources:** `01-release-check`, `02-lint`, `03-test`, `04-ios-kmp-compile`, `05-android-build`, `06-phone-connect`, `07-phone-install`, and `08-phone-logs` run once and appear in every linked tab in consistent top-down stage order.
- **Supporting tabs:** `setup` (`setup-android`, `env-check`, `keystore-gen`, `secrets-push`), `phone` (`devices`, `phone-pair`, `06-phone-connect`, `07-phone-install`, `08-phone-logs`), `ci` (`build-ci`, `release-ci`), `ios` (`05-ios-sim`), `notes` (`gollum`), plus standalone `eval` under `verify`.

---

### 44/1.2 Safeguards, Split Publish, & `mise.toml` Lockstep Tasks
- **Manual-only & leaf `resource_deps`:** All resources set `auto_init=False`, `trigger_mode=TRIGGER_MODE_MANUAL`, `allow_parallel=True`; hard `resource_deps` guard only `09-android-publish` and `09-ios-publish` while dev steps stay runnable standalone.
- **Confirmation tokens & release version hygiene:** Added single-use token helper `scripts/tilt-confirm.sh` and pipeline wrapper `scripts/tilt-pipeline.sh`; `00-run-android-release`, `00-run-ios-release`, `09-android-publish`, `09-ios-publish`, `secrets-push`, and `release-ci` require explicit `CONFIRM=yes` (`cmd_button` input in Tilt or `--yes`/TTY prompt in CLI), and aborted/dev runs clear `.tilt-inputs/version` and `.tilt-inputs/log-level` via `EXIT` trap (`fnox` secrets stay inside child shell scripts only).
- **Split publish & skill verification:** Updated `scripts/release-publish.sh` to support `all` (CI default in [release.yml](../../.github/workflows/release.yml)), `android` (APK-only), and `ios` (IPA + `altstore-source.json`), updated `scripts/push-secrets.sh` and `scripts/ci-run.sh` confirmation guards, added `scripts/skill-verify.sh`, and updated [mise.toml](../../mise.toml) (`tilt:verify`, `tilt:android-dev`, `tilt:release`, `tilt:ios-release`, `tilt:install`, `tilt:install-apk`, `tilt:skill-verify`, `tilt:ios-kmp`, multi-label `tilt:status`, plus hidden `skill:verify`, `ios:kmp`, `install:apk`, `release:publish-android`, `release:publish-ios`).
