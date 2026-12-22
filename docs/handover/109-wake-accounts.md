# 109 Wake routine per Google account

Owner, 2026-12-22: Gemini must be on the same Google account the Home routine was made in; otherwise set the routine up in every account and use all of them in Gemini.

Read on the Pixel 10 Pro Fold (2026-12-22): Home's profile sheet and Gemini's profile sheet are the same Google account panel (header "Signed in as <name> <email>", `og_compact_header`; the list expands to rows `og_bento_available_account_root` with the email on a second line; "Add another account"). Two accounts can share a display name, so only the full email is ever matched. Home and Gemini were on the same account that day.

### 1.1 Which accounts have the routine, cited as 109/1.1

`RoutineAccounts` (core-coach, `RoutineAccountsTest`) keeps email to the time the routine was set up in that account (`MemorySettings.routineAccounts()` / `markRoutineAccount`; removing an email forgets it) and compares the account Home and Gemini are on by the whole email (`compare`, `line`: "Gemini is on X but the routine is in Y"). Emails are never matched by name.

### 1.2 Home is switched to an account by email, cited as 109/1.2

`GoogleHomeRoutineSetupAutomator.start(..., account)` first switches Home to the account: opens the profile sheet (the avatar whose description starts "Google Account"; if not found it taps the Home tab first), reads "Signed in as", and if it is another account expands the list and taps the row whose text is exactly the target email, then closes the sheet and carries on to the delete-and-create steps. After 40 seconds without success it stops and creates nothing in the wrong account. On a saved routine it records the account. `startAll(context, emails)` does every account in turn (`queueLeft`). `homeAccount` is the account Home was last seen on. Untested live: the avatar's own description is a guess (the Home tab was not read); the sheet and its rows were read on the phone.

### 1.3 The wake screen shows a row per account, cited as 109/1.3

A "Google accounts" block on the wake screen lists each email with "Routine set up <date>" or "No routine yet", a chip, and the last test result; the button reads "Set it up for all" with more than one account and the running line names the account and how many are left. With no accounts it says to add them. The Google accounts screen shows each email's routine state and no longer says to switch accounts only in Gemini.

### 1.4 The Gemini test runs per account, and the old one-account text goes, cited as 109/1.4

`WakeTest.start(context, emails)` tests each account in turn: `GeminiHandOff.sendInApp(prompt, account)` opens the Gemini app, the helper switches it to that email (the switch-account setting is forced on for this), types the starter and sends, and the wake log decides (`WakeCheck`). "Test all through Gemini" with more than one account. Unmade: the Google accounts screen's "default opens everything" wording and its "change it in the Gemini app, not here" note. Still there, to remove next: the experimental `geminiSwitchAccount` setting row (Settings, Gemini), which no longer matters for the wake test. Not run on the phone.
