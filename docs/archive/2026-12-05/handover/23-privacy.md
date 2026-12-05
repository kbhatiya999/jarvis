# 23. What the phone keeps and shares stays private

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `23/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)). It plans what leaves the phone without the owner meaning it (cloud backup, device transfer, the clipboard, the log) and what the phone keeps without a way to see or delete it (voice recordings).

## Findings (audit 2026-12-01)

- `allowBackup="true"` with no rules: the talk recordings, the log, the conversation and the memory caches were eligible for Google cloud backup and device-to-device transfer.
- Talk recordings (`16/3.2`) were kept up to 30 days / 1 GB with no setting and no way to see or delete them.
- The log wrote the start of what was said at DEBUG (the default level of dev builds), a dev build writes it where adb can read it, and logcat gets every line.
- The hand-off text (the owner's own words) went to the clipboard without the sensitive flag.
- Secret filtering before a model call (`MemoryConvert.secretShaped`: "password" or 12+ digits) is weak and only guards the Neo4j Capture.

## Step 1: placeholders

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: cloud backup and device transfer

### 2.1 Backup rules
Done. `allowBackup` stays `true` and the manifest names two rule files, so the rules (not a flag someone may flip) decide what leaves:
- `res/xml/data_extraction_rules.xml` (`android:dataExtractionRules`, Android 12+) for both `cloud-backup` and `device-transfer`, and `res/xml/backup_rules.xml` (`android:fullBackupContent`, Android 11 and older). Each excludes `talks/` and `logs/` by name, then every file (`domain="file" path="."`), every preference (`domain="sharedpref" path="."`) and the dev log in external storage.
- **Why rules and not `allowBackup="false"`:** nothing relies on backup. The owner's data is in Neo4j, and every secret is bound to this phone's Keystore (`AndroidPlatform` returns null for a key "restored from a backup on another device"), so a restored copy would have had settings and no keys. With the rules a new phone starts clean, like `allowBackup="false"`, and the exclusions stay declared and tested if someone turns backup on for a reason.
- **Tests:** `BackupRulesGuardTest` reads the manifest and both XML files: both are declared, both exclude `talks/` and `logs/`, and nothing is included back.

## Step 3: recordings

### 3.1 Keep talk recordings, and delete them now
Done.
- **Setting `keepTalkRecordings`** (`MemorySettings`, key `keep_talk_recordings`, on by default as before). Its setter and `MemorySettings`' construction set the shared flag `TalkAudio.keepRecordings`; `AndroidTalkAudio.open` returns null while it is off, and `LiveSession.openAudioFile` already treats a null file as "no audio kept" (the Capture then has no `audio=`), so `LiveSession.kt` did not change. A talk already recording when the setting is switched off finishes its file; the next talk writes none. Old files stay until deleted or aged out.
- **Settings > Privacy & data** (moved there by 24/4.3; they are also under Every day by default): `keep-recordings` (switch) and `delete-recordings` (shows `TalkAudio.sizeText(TalkAudio.totalBytes(store))`, asks, then `TalkAudio.deleteAll(store)`), both in `SettingCatalog` (`SettingControls.kt`).
- **Tests:** `PrivacyTest` (the setting drives the flag and survives a restart, `deleteAll`, `totalBytes`, `sizeText`).

## Step 4: the log

### 4.1 Words in log lines, and where dev builds write
Done.
- **`JarvisLog.said(tag, who, text)`** is the one place a spoken or typed text reaches the log (`LiveSession` and `Relay` already call it, so no call site changed). At DEBUG: the first 80 characters (`snippet`). At INFO: `user said 31 characters`, never the words. At WARN and ERROR: nothing. `saidLine` holds the rule. logcat gets the same lines, so the same rule covers it.
- **Dev builds still write the log to external storage** (`getExternalFilesDir`, only when the version name has `-dev`, `AppLog`), and not behind a setting: that file is how a test on the phone is checked from the Mac (`mise run tilt:phone-logs`), release builds never do it, the app-specific folder goes with an uninstall, and after 4.1 it holds lengths or 80-character snippets rather than whole turns.
- **Tests:** `JarvisLogTest` (INFO holds the length only) and `PrivacyTest.saidLineIsASnippetAtDebugAndALengthBelow`.

## Step 5: the clipboard

### 5.1 Hand-off text marked sensitive
Done. `GeminiHandOff.handOff` copies with `copyText(context, prompt, sensitive = true)`. `copyText` (`UiKit.kt`) sets `ClipDescription.EXTRA_IS_SENSITIVE` on Android 13+ (the same extra string on older versions, which ignore it) and uses the label "Jarvis" instead of the text, which the clipboard preview and other apps could read. No unit test (Android API); checked by reading the code.

## Step 6: later

### 6.1F Stronger secret redaction before a third-party model call
> FUTURE DRAFT

Not built. Planned: one redaction pass (card and account numbers with checksums, tokens and key shapes, passwords said aloud, government ids) over every text that goes to a model or a Capture, replacing `MemoryConvert.secretShaped`, with a test list of shapes. Needs the owner's word.

### 6.2F A switch per provider to keep raw transcripts off third-party models
> FUTURE DRAFT

Not built. Planned: for each model provider a switch "send my words to this provider"; off, the router skips that provider for anything that carries a transcript and tells the owner when nothing else can serve. Needs the owner's word.
