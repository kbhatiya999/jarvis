# Notes for coding agents

## iOS is on hold until Android succeeds (decided 2026-11-18)

- **Android only.** Build, change and test features in the Android app (`app/`).
- **Shared core still targets iOS.** `shared/` stays Kotlin Multiplatform: shared logic goes in `commonMain`
  without Android-only APIs, and the iOS targets must keep compiling. Don't break or drop them.
- **Don't touch the iOS app.** No new features, screens or fixes in `ios/` (Swift, `project.yml`, iOS build
  scripts). New shared features don't need iOS UI or wiring.
- **No iOS checks in routine work.** Don't run `tilt:ios-build` or `tilt:ios-sim` as part of checking a change.
  The exception is a change to `shared/` that could break the iOS targets: then make sure they still compile.
- **Lifting the hold** is the user's decision, once the Android app is successful. Until then, ask before doing
  any iOS work.

## Screen requirements (owner, 2026-12-14)

Read [docs/ui-design/requirements.md](docs/ui-design/requirements.md) before changing any screen or mockup. When a requirement changes,
change that page in the same commit, and commit often: its history is how the owner follows what moved.

## Where the code is explained

- **Start at the 4 living docs in `docs/`** (kept tight and guard-tested against the code):
  1. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): 4-layer PARA/GTD+BuJo/Coach/CQRS map, read/write boundaries, and navigation surfaces.
  2. [docs/SCHEMA.md](docs/SCHEMA.md): active Neo4j labels, relationships, `Contract` vocabularies, `Basics` payload, and graph invariants (`SchemaDocGuardTest` fails the build if it drifts).
  3. [docs/BEHAVIOR_SPEC.md](docs/BEHAVIOR_SPEC.md): `NowPicker`, backward anchor math, `ReadyChecks`, `Review` triage, and unified Voice/Text rules.
  4. [docs/DECISIONS.md](docs/DECISIONS.md): append-only ADR log of architectural decisions and retired concepts.
- Historical handover pages (`docs/handover` snapshot) and v3 design docs as of `2026-12-05` live in [docs/archive/2026-12-05/handover/README.md](docs/archive/2026-12-05/handover/README.md) and [docs/archive/2026-12-05/v3/README.md](docs/archive/2026-12-05/v3/README.md).

### When to update the 4 living docs (decided 2026-12-05)

- **Pure code/UI bug fix** (crash, layout glitch, wrong query filter where the rule was already right) → **No doc change**; fix the code + add a regression test + commit. Never turn living docs into a changelog.
- **Behavior / ranking / voice-rule change** (`NowPicker`, anchor math, readiness checks, voice/text tool rules) → Update [docs/BEHAVIOR_SPEC.md](docs/BEHAVIOR_SPEC.md).
- **Schema / property / `Basics` contract change** → Update [docs/SCHEMA.md](docs/SCHEMA.md) (`SchemaDocGuardTest` enforces this).
- **Layer / read-write boundary / navigation change** → Update [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
- **Intentional tradeoff or reversal** → Append a short ADR to [docs/DECISIONS.md](docs/DECISIONS.md).

## The handover is part of every change (rule from the owner, 2026-11-29)

- **A plan numbers its changes `x.y`** (x the step, y the change within it). The plan's handover page in `docs/handover/` has one
  heading per number, created as a placeholder marked `> IN PROGRESS` **before any code**, so that other sessions or people can
  claim their own numbers and create their own placeholders. A change is cited as `<page>/<x.y>` (for example `09/2.3`) in the
  commit message, in the tests it adds and in the other handover pages it touches.
- **Every change updates `docs/handover` in the same step and the same commit**: behaviour, a file's job, a prompt or its hash, a
  setting, a screen, a test, a trap. A plan with no handover item is incomplete.
- A placeholder is finished only when its text is true and the marker is gone (`grep -rn "^> IN PROGRESS" docs/handover` finds nothing
  when the work is done). Where the handover and the code disagree the code wins and the doc is fixed.
- **A number followed by `F` is a future draft** (rule from the owner, 2026-11-30): `<page>/<x.y>F`, for example `14/7.4F`. It is a heading
  marked `> FUTURE DRAFT` (never `> IN PROGRESS`) that describes work planned for later and not built. The current handover says what
  exists; the F drafts say what is planned, so `grep -rn "^> IN PROGRESS" docs/handover` still means unfinished current work. Building a
  draft drops the F and gives it a real number in a plan. Do not build an F item without the owner's word.
- `HandoverGuardTest` fails the build on a link or file path in `docs/handover` that does not resolve; `FutureDraftGuardTest` fails it on an
  F heading without `> FUTURE DRAFT` or a `> FUTURE DRAFT` under a heading with no F.
