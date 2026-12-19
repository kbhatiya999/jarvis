# Plan 103: Recreate skill follows Chrome's new Skills page

Plan 54's "Recreate skill" drives Gemini's Skills page in Chrome through accessibility. Chrome's page changed and the run stopped at the create form.

### 103/1.1 Match the page as it is now, behind a flag

- **What broke** (read from a Pixel 10 Pro Fold in Chrome, 2026-12-19, through `uiautomator dump`): the form's back Button is now `Skills` (was `Back to Skills`); its save Button is `Create` (was `Save skill`) and so shares its label with the list's create; each skill row is one Button `name, description` with an unlabelled "more" Button at its right (was labelled `More options`). The log showed the run tapping "Create manually", never recognising the form, and pressing "Create" until the step timed out; delete reported "not installed" because it looked for `More options`.
- **Flag:** `MemorySettings.geminiSkillsUiV2` (key `gemini_skills_ui_v2`), **on by default**; Settings, Gemini helper, "Gemini Skills page: new layout". On: the new matching in `GeminiAccountWatcher` (`skillV2`). Off: the earlier matching, unchanged. The flag is read when a run starts (`Run.skillUiV2`).
- **New matching:** form open = three editable fields and `Add files` (or the earlier labels); back = a Button `Skills`; save = Button `Create` on the form; `Create` on the list is never taken while the form is open; "more" = the unlabelled Button on the row's line to its right; the delete dialog's Delete Button is found by climbing from its title.
- Test: `SkillsUiFlagTest`. Checked on the Pixel: see 103/1.2.

### 103/1.3 Recreate all, and run a failed skill again

- **Skill screen:** "Recreate all (N)" in the Gemini skills block deletes every skill first and then creates them all, in the same Chrome page (`Memory.recreateAllSkills`, `HandOffHost.recreateSkillsOnWeb`, `GeminiAccountWatcher.startSkillRecreateAll`, jobs of phase 1 delete and phase 2 create). The account is checked once, on the first delete. A skill that could not be deleted is not created a second time and shows as failed.
- **The "Skill deleted" bar:** after a delete Gemini shows a bar over the top of the page, where the create "+" is, so a tap there hit the bar and the form never opened (seen on the Pixel, 2026-12-19). The same bar ("Skill created") follows a save and stays about 20 seconds. The create step waits while a "skill deleted / created / saved / added" label is on the page (up to 35 seconds, and its time limit is that much longer). Delete is a phase of its own now, so the bar after the last delete is the only one to wait for there.
- **Long instructions:** Chrome shows accessibility at most 10,000 characters of a field, so the fill check judges a long paste by 9,000 characters (a check for 20,000 could never pass). A menu item low on the page (Delete) is reached by scrolling the menu first; "Create manually" is tapped 0.9 seconds after the "+", when the menu has stopped moving.
- **A skill that fails does not stop the others.** Each skill keeps its outcome (`MemorySettings.skillRecreate(name)`: queued, running, ok, or `failed: <step>`), shown as a chip on its block with the reason underneath; a failed one shows **Recreate again** as its main button and runs alone. Only a wrong Google account stops the batch; the skills not reached are marked failed with that reason. At the end the helper says "Recreated X of N skills" and names the ones not done.
- A run cut short (app closed) leaves running or queued behind; with no run active the screen reads it as failed: interrupted.
- Tests: `SkillRecreateStateTest` (outcomes kept per skill; Recreate all queues every skill and hands them to the host in registry order).

### 103/1.4 Flags in mise `[env]`; the live eval is off in the unit tests

- **Found:** `fnox.toml` gives every run `JARVIS_EVAL_MODEL`, `JARVIS_EVAL_KEY` and the read-only Neo4j settings, so `tilt:test` also ran `MindEvalLiveTest` on a real model, paced at one call every 6 seconds, which looks like a hung test and used the owner's memory database.
- **`JARVIS_LIVE_EVAL`** (default 0): the test task removes the eval variables unless it is 1. `tilt:eval` still runs the eval on purpose.
- **`JARVIS_SKIP_TESTS`** (default 0): 1 makes the phone and emulator dev pipelines skip `03-test` for a faster build (`JARVIS_SKIP_TESTS=1 mise run tilt:android-dev`). Verify and release pipelines never skip it.
- Both are set in the `[env]` section of `mise.toml` and take a value from the shell for one run. `scripts/flag.sh record` stores the values in `.tilt-inputs/flags/` when a `tilt:*` task starts, because the pipeline steps run inside an already running Tilt and would not see the shell's value; pipelines started from Tilt itself (`TILT_PIPELINE=1`) keep what the task recorded.

### 103/1.2 Checked on the Pixel

Pixel 10 Pro Fold, Chrome, 2026-12-19, read through `uiautomator dump` and the Jarvis log (`tilt:phone-logs GeminiStep`):

- A single Recreate (jarvis-usage): delete, open the form, fill, save in about 8 seconds.
- Recreate all: the delete phase removed all six in about 25 seconds, every run. The create phase made some skills at once and others only after the "Skill created" bar left (see 103/1.3); the ones that failed were recreated with their own "Recreate again" button, which is the intended recovery.
- **Gemini's Skills page lists all six** (`jarvis`, `jarvis-coach`, `jarvis-audit`, `jarvis-ledger`, `jarvis-usage`, `jarvis-persona`) after the last run. The wait for the bar was lengthened after the last full batch and was only exercised on single retries, so one more Recreate all is the remaining check of it.
- Not checked: the text of each skill in Gemini after recreating (only that it saves with the app's name and that the field was filled); a flag-off run (old matching).

### 103/1.5 Check in Gemini

- **Skill screen:** "Check in Gemini" opens Gemini's Skills page in Chrome and reads it; it changes nothing (`Memory.checkSkillsInGemini`, `HandOffHost.checkSkillsOnWeb`, `GeminiAccountWatcher.startSkillCheck`, `Step.CHECK_SKILLS`). It compares the rows on the page with the skills Jarvis knows and keeps the answer per skill (`MemorySettings.skillInGemini`: yes or no), shown as a chip "In Gemini ✓" or "Not in Gemini" beside the Recreate chip; the helper says "Gemini has all N skills" or names the ones missing.
- The chip records the last reading, so it can be out of date; it never says a skill is right, only that its name is on the list (the text of a skill is not compared).
- Checked on the Pixel 2026-12-19: "Gemini has all 6 skills." The missing branch was not tried on the phone (it would need a skill deleted by hand); the line it says is covered by `SkillCheckTest`.
- Tests: `SkillCheckTest`.

### 103/1.6 Swipe the bar away

The owner found that a horizontal swipe closes the "Skill created / deleted" bar. The create step now swipes the bar sideways (every 1.5 s while it is there) instead of only waiting; the 35-second wait stays as the fallback (`GeminiAccountWatcher.swipeAway`). Behind the same new-layout flag. Checked on the Pixel 2026-12-19: Recreate all deleted and recreated all six with no failed create; each create followed its save in about 17 seconds (the bar was swiped away in 1 to 4 tries), and Check in Gemini then read "Gemini has all 6 skills".

