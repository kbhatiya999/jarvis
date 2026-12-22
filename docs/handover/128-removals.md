# 128 Dead code and extra settings removed

The owner approved the removals listed in [docs/low-level/7-keep-simplify-remove.md](../low-level/7-keep-simplify-remove.md): uncalled pane
functions, the disabled persona line sound path, and extra settings screens and rows.

### 128/1.1

**Dead panes removed:**
- Deleted `app/src/main/java/com/kbhatiya999/jarvis/SearchPane.kt` (no caller; search uses `LivingSearchPane`).
- Removed `AreasPane`, `AreaStatusCard`, and `ResourceNotesSheet` from `living/AreasPane.kt`, kept `AreaPane` and `reasonColor`, and renamed the file to `living/AreaPane.kt`.
- Removed `ExplorePane`, `ListsChip`, `ListsAttentionCard`, and `NextActionItemRow` from `living/ExplorePane.kt`, kept `NotThisStep`, `ChecklistCard`, `NotThisSheet`, `ListPane`, `emptyListHelp`, `tomorrowIso`, and `dayOffsetMs`, and renamed the file to `living/ListPane.kt`.

**Persona line sound path removed:**
- Removed `MemorySettings.stageSound` and `SettingsDefaults.STAGE_SOUND`.
- `StageEnvironment.context` now passes `soundEnabled = false`.
- Removed `CueAudio` from `living/LivingLines.kt` (kept `LivingLines`), dropped its calls in `living/LivingShell.kt` and `QuietMode.kt`, and deleted uncalled `StageSound.kt`.

**Extra settings screens and rows removed:**
- Deleted `GlossaryScreen.kt`, removed the `Reference` / `Coaching & PARA glossary` row in `HelpScreen.kt`, and removed route `"glossary"` from `MainActivity.kt` and `scripts/design-collage.sh`.
- Removed `EssentialsStore`, `EveryDayRows`, and `EssentialsEditScreen` from `SettingControls.kt`, and removed route `"essentials-edit"` from `MainActivity.kt` and `scripts/design-collage.sh`. Stored prefs under `jarvis_essentials` are left untouched and harmless.
- Deleted `FreeTiersScreen.kt`, removed the `Free tiers` row in `ModelsScreen.kt`, removed route `"free-tiers"` from `MainActivity.kt` and `scripts/design-collage.sh`, and pointed `SetupRegistry` provider-key steps from `"free-tiers"` to `"accounts"`.
- Removed `reach-me` and `run-on-phone` entries from `SettingCatalog` (`SettingControls.kt`), removed `SettingRow("reach-me", vm)` from `JarvisScreen.kt` (updated the `Reaching you` note), removed `SettingRow("run-on-phone", vm)` and its empty `Ranking` group from `ModelsScreen.kt`, and removed unused `Preflight.Target.REACH_OUT_LOUD` and `Preflight.Target.REACH_NOTIFICATION`.

**Left on purpose:**
- `MemorySettings.proactive`, `MemorySettings.powerful`, `powerUnlocked`, `unlockPower`, `lockPowerOnce`, and `PowerLockTest.kt` stay in place because `RoutingPolicy` and 15+ existing unit tests read/assign them; their defaults are already constants in `SettingsDefaults` (`DEFAULT_PROACTIVE = true`, `DEFAULT_POWERFUL = false`) and stored keys remain harmless.
- `core-coach/.../CoachingGlossary.kt` and `shared/.../FreeTierReport.kt` (no longer called by any screen) were left untouched as domain files; `FreeTierKit`, `UsageLedger`, and `FreeTiers` stay untouched because model routing uses them.
- `core-coach/.../stage/StageKit.kt` and `StageKitTest.kt` stay untouched because they are pure domain rules for stage cues.

### 128/1.2

The review of `128/1.1` found that two stored values lost their only switch: a phone with "Wait for me" (`proactive=false`) or "Run everything on this phone"
(`powerful=true`) would have stayed that way. Both now go back to the default once, at the first start (`MemorySettings.dropRemovedChoicesOnce`), so the note that the
stored keys are harmless is true only after that. Someone who had chosen "Wait for me" gets Jarvis starting talks again; Quiet still silences it.
