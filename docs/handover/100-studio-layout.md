# Plan 100 · Studio layout: grouped navigation and split panes

Owner decision (2026-12-16): a row of equal tabs says every feature is the same kind of thing and gives no sense of order, and a long page of stacked panels cannot be split. The studio is organised by purpose instead.

## 1.1 Grouped navigation and a context pane, cited as 100/1.1

The left side lists the features under headings: Assets (Sources, Media, Fit and Loop), Pack (Manifest, Export), Voice Lab (Voice) and System (Activity). One page shows at a time and the others stay mounted, so what you typed in a page survives switching. A feature declares its heading and a one-line purpose with `group` and `hint` on its `Feature` in `tools/persona_studio/studio/feature.py`; a feature with no group goes under "Other", last. The right side is a collapsible pane that is always there: the persona picker and the last twelve file operations from the ledger (time, action, full path), refreshed every 5 seconds. `tools/persona_studio/studio/layout.py` holds the `Section` and `sectioned` helpers and `tools/persona_studio/studio/shell.py` builds the page. Tests: `tools/persona_studio/tests/test_registry.py`.

## 1.2 The Voice Lab as steps, with split panes, cited as 100/1.2

Voice has a navigation of its own, in the order of the work: 1 Prepare (References, Engine and settings), 2 Record, 3 Try (Say a line, Trials), 4 Build (Build a dataset, Review clips), 5 Audit (the files this feature touched). Record is split in two: the sentence, the microphone and the buttons on the left, the result, quality check, takes and unrecord on the right. In Trials each recipe is one column with its settings above and its result under it, so the columns compare directly. Tests: `tools/persona_studio/tests/test_voicelab_ledger.py`.
