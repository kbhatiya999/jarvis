# 15 · From 132 stored properties to about 40, and a dozen you can touch

Back to [the overview](README.md). Written 2026-12-22 for discussion. agy classified [the index](6-setting-index.md); the counts are its
judgement, not checked one by one. Nothing is removed without your yes.

## What the 132 really are

| Kind | Count | What should happen |
|---|---|---|
| Internal state and caches (timestamps, "already sent" marks) | 51 | Not settings. Move to a state store |
| Fixed values that pretend to be settings | 23 | Become constants |
| Things you might choose | 28 to 44 | Keep about 12, derive or drop the rest |
| Credentials and setup facts | 14 | A secrets store; four setup flags become one |

So the bloat is mostly **state and constants living in the same class as your choices** (`MemorySettings`, `ActiveMode`).

## The dozen to keep in front of you (my proposal, not agy's)

Listening · Speak aloud · How much Jarvis starts · Quiet hours · Free from · Private things aloud · Keep recordings · Persona ·
Google account · API keys · Payment mode · Quiet for a while.

agy would keep 28, including delivery choices and the run-on-phone switch that pages [11](11-decision-gates.md) and
[12](12-handover.md) propose to remove.

## The design that stops it growing

| Store | Holds | Seen by |
|---|---|---|
| Preferences (domain) | Your choices, one typed value object | Settings screen and policies |
| Secrets (adapter) | Keys, sign-ins, database address | The adapter that needs them |
| State (app) | Timestamps, marks, progress | The code that writes it |
| Constants (code) | Tuning values | No screen, no storage |

A new preference must say why it cannot be derived from the ones there are. A limit on the number of preference fields makes the build
notice.

**Care needed:** the Payment-pause snapshot and the "already reminded" marks are state, not rubbish. Move them; do not delete them.

## PARA and GTD review (2026-12-22)

PARA: passes. GTD: passes if you keep the **weekly review day and time** (a 13th choice; today it is fixed to Sunday) and your **daily
anchors** stay editable (your day's data, not a preference). Owner's answer: apply after this review.

## Order

| Step | Do | Status |
|---|---|---|
| G1 | Turn the fixed values into constants (`SettingsDefaults.kt`). | Done (`120/1.1`) |
| G2 | Move state out of the two settings classes (`AppStateStore.kt`, same keys). | Done (`120/1.1`) |
| G3 | The preferences object and its limit (`UserPreferences.kt`, `PreferencesDietGuardTest.kt`). | Done (`120/1.1`) |
| G4 | Drop extra UI lever rows, add weekly review day/time, keep default sleep hours when quiet hours are off. | Done (`120/1.1`); `reach-me` and `run-on-phone` left pending guard-test update |
