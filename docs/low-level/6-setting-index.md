# Setting index (generated from the code, 2026-12-22)

Every property of the two settings classes and the functions that touch it. Made by a text search of the Kotlin sources, so it can miss a
read through an alias, and it does not tell two same-named functions apart. Read it as "where to look", then confirm in the file.
It does not update itself. Back to [the overview](README.md).

## `MemorySettings` (store `jarvis_memory`)

| Property | Stored as | Read by (✎ = also written there) |
|---|---|---|
| `changes` | computed | `PersonaPluginsScreen`: PersonaPluginsScreen; `MemoryScreen`: DetailPage; `AndroidPlatform`: b64; `CoachPane`: CoachPane; `MemorySettings`: bump |
| `connectionMode` | `conn_mode` | `UiKit`: MemorySignedOutBanner; `SetupScreen`: stepsFor ✎; `MemoryScreen`: NeoSection ✎; `MemoryPageScreen`: MemoryScreen, login; `GraphSyncOps`: connectionKey; `SetupSignalsOps`: setupExpiredImpl; `Memory`: resetLimitsOnce; `SetupOps`: verifyMcpNowImpl, checkGraphImpl |
| `mcpUrl` | `mcp_url` | `UiKit`: MemorySignedOutBanner; `GeminiSetupScreens`: GeminiConnectorScreen; `SetupScreen`: stepsFor ✎; `MemoryScreen`: NeoSection, OAuthFields ✎, fill ✎; `MemoryPageScreen`: login; `GeminiSteps`: ConnectorStep; `GraphSyncOps`: connectionKey; `Memory`: resetLimitsOnce; `SetupOps`: verifyMcpNowImpl, startSignInImpl; `MemorySettings`: connection |
| `oauthSignedIn` | `oauth_signed_in` | `SetupScreen`: stepsFor; `MemoryScreen`: NeoSection, OAuthFields; `SetupOps`: verifyMcpNowImpl, finishSignInImpl ✎, signOutImpl ✎, noteGraphError ✎; `MemorySettings`: connection |
| `wakeActiveOnOpen` | `wake_active_on_open` | `Settings`: class body; `MainActivity`: onResume; `SettingsScreen`: triggerMode ✎ |
| `neo4jUrl` | `neo4j_url` | `SetupScreen`: stepsFor; `MemoryScreen`: NeoSection, PasswordBlock, fill ✎; `MemoryPageScreen`: login; `GraphSyncOps`: connectionKey; `MemorySettings`: connection |
| `neo4jUser` | `neo4j_user` | `MemoryScreen`: NeoSection, PasswordBlock, fill ✎; `MemoryPageScreen`: login; `SetupOps`: checkGraphImpl; `MemorySettings`: connection |
| `neo4jDatabase` | `neo4j_database` | `MemoryScreen`: NeoSection, PasswordBlock, fill ✎; `MemoryPageScreen`: login; `GraphSyncOps`: connectionKey; `SetupOps`: checkGraphImpl ✎; `MemorySettings`: connection |
| `neo4jPassword` | `neo4j_password` (encrypted) | `MemoryScreen`: PasswordBlock, fill ✎; `MemorySettings`: connection |
| `graphConnected` | `graph_connected` | `SetupScreen`: stepsFor; `CardsOps`: isMemorySignedOutImpl; `SetupOps`: verifyMcpNowImpl ✎, checkGraphImpl ✎, setUpGraphNowImpl ✎; `MemorySettings`: connection; `SetupGuide`: steps |
| `graphReady` | `graph_ready` | `MemoryScreen`: NeoSection, OAuthFields; `LivingPhoneData`: currentSyncStatus; `V2Ops`: v2Write; `GraphSyncOps`: sendPhoneChangesImpl, refreshWorkingSetImpl, refreshCatalogueIfStaleImpl, refreshHorizonIfStaleImpl; `NowActionOps`: blockItemImpl, setHorizonImpl, writeHorizonDirect, backfillWantCodesImpl, livingCanWriteDirectImpl, livingApplyDirectImpl …; `VoiceToolsOps`: readAheadFromImpl, talkStartedImpl, readFirstQuestionAnswer; `LivingDayOps`: readPhoneSyncVersionImpl; `CaptureOps`: captureTypedThreadsImpl, captureImpl, captureTalkImpl; `CardsOps`: askGeminiToReorganiseImpl; `Memory`: briefNow, planFacts, keepShared, editNow; `WakeLifecycleOps`: digestImpl, senseChangedImpl; `SetupOps`: verifyMcpNowImpl ✎, eraseAsyncImpl ✎, checkGraphImpl ✎, setUpGraphNowImpl ✎; `ItemMutations`: loadItemHistoryImpl, setItemFitImpl, markAreaReviewedImpl, setItemDueImpl, waitForItemImpl, runItemMutation; `MemorySettings`: connection; `JournalOps`: journalBlockerImpl, refreshJournalImpl, deleteJournalImpl; `VoiceEditOps`: applyDirectKnobUpdateImpl; `WakePlanOps`: persistDirectDayMode, savePhoneAnchorsImpl; `QueueOps`: flushQueueImpl, heartbeatImpl |
| `graphLayout` | `graph_layout` | `SetupScreen`: DatabaseContent; `ConvertScreen`: ConvertSection; `MemoryPageScreen`: login; `SetupOps`: verifyMcpNowImpl ✎, eraseAsyncImpl ✎, checkGraphImpl ✎, setUpGraphNowImpl ✎ |
| `schemaVersion` | `schema_version` | `SetupOps`: setUpGraphNowImpl ✎, upgradeSchema ✎ |
| `googleEmail` | `google_email` | `GoogleAccountScreen`: GoogleUsersBlock ✎; `SettingControls`: row "gemini-account" ✎, row "gemini-in-browser"; `SetupScreen`: stepsFor ✎; `PreflightUi`: rememberPreflightSnapshot; `GeminiSteps`: AccountPicker; `MemorySettings`: webEmail, addGoogleEmail ✎ |
| `handOffInBrowser` | `handoff_in_browser` | `SettingControls`: row "gemini-in-browser" ✎; `PreflightUi`: rememberPreflightSnapshot ✎, PreflightDialog ✎; `AndroidPlatform`: b64; `Tools`: run ✎; `VoiceToolsOps`: finishRantAndHandOffImpl, handToGeminiFromVoiceImpl; `VoiceEditOps`: applyDirectKnobUpdateImpl; `AttentionOps`: archiveStaleItemsImpl, dispatchAttentionFixImpl; `Preflight`: evaluate |
| `connectorAdded` | `connector_added` | `GeminiSetupScreens`: GeminiConnectorScreen ✎; `SettingsScreen`: SettingsSearchResults; `SetupScreen`: finish ✎; `SettingsHubs`: GeminiAccountsHubScreen; `PreflightUi`: rememberPreflightSnapshot ✎; `GeminiSteps`: ConnectorStep ✎; `SetupOps`: checkGeminiTestImpl ✎; `SetupGuide`: steps, reallyDone; `Preflight`: addGeminiSetupRecommendations |
| `geminiTested` | `gemini_tested` | `GeminiSkillState`: skillDisplay; `GeminiSetupScreens`: GeminiSkillScreen; `SettingsScreen`: skillSummary, SkillChip; `SetupScreen`: finish ✎; `CardsOps`: queueViewImpl; `SetupOps`: checkGeminiTestImpl ✎; `SetupGuide`: steps, reallyDone |
| `geminiSkipped` | `gemini_skipped` | `SetupScreen`: Overview ✎; `GeminiSteps`: SkipGemini ✎; `SetupGuide`: steps |
| `geminiTestToken` | `gemini_test_token` | `SetupScreen`: finish ✎; `HandoverPane`: kicker; `Memory`: onAppOpened; `SetupOps`: startGeminiTestImpl ✎, checkGeminiTestImpl ✎ |
| `geminiTestAt` | `gemini_test_at` | `Memory`: onAppOpened; `SetupOps`: startGeminiTestImpl ✎ |
| `skillAdded` | `skill_added` | `GeminiSkillState`: skillDisplay ✎; `GeminiSetupScreens`: GeminiSkillScreen ✎, recreateState ✎; `SettingsScreen`: skillSummary ✎, SkillChip ✎; `SetupScreen`: finish ✎; `GeminiAccountWatcher`: saveSkillStep ✎; `ConvertScreen`: look; `PreflightUi`: rememberPreflightSnapshot ✎; `GeminiSteps`: SkillStep ✎; `HandoverPane`: kicker; `CardsOps`: queueViewImpl ✎; `SetupOps`: checkGeminiTestImpl ✎; `SetupGuide`: steps, reallyDone; `Preflight`: addGeminiSetupRecommendations |
| `skillPendingVerify` | `skill_pending_verify` | `GeminiSetupScreens`: recreateState; `GeminiAccountWatcher`: saveSkillStep ✎; `HandoverPane`: kicker ✎; `GraphSyncOps`: recomputeViewImpl ✎ |
| `snapshotAttested` | `snapshot_attested` | `ConvertScreen`: SnapshotStep ✎, EraseStep |
| `backupNodes` | `backup_nodes` | `ConvertScreen`: BackupStep; `SetupOps`: eraseAsyncImpl; `MemorySettings`: recordBackup ✎ |
| `backupRelationships` | `backup_rels` | `ConvertScreen`: BackupStep; `SetupOps`: eraseAsyncImpl; `MemorySettings`: recordBackup ✎ |
| `backupComplete` | `backup_complete` | `ConvertScreen`: look, BackupStep, EraseStep; `SetupOps`: eraseAsyncImpl; `MemorySettings`: recordBackup ✎ |
| `backupFile` | `backup_file` | `ConvertScreen`: BackupStep, look; `MemorySettings`: recordBackup ✎ |
| `convertDone` | `convert_done` | `SetupOps`: eraseAsyncImpl ✎, convertStatusAsyncImpl ✎; `SetupGuide`: steps |
| `convertStage` | `convert_stage` | `GeminiSetupScreens`: convertNote; `MemoryPageScreen`: MemoryScreen, login; `Memory`: recreateSkill, skillInstructions; `SetupOps`: convertStatusAsyncImpl ✎, runConvertAsyncImpl ✎ |
| `convertSkipped` | `convert_skipped` | `SetupGuide`: steps |
| `setupHidden` | `setup_hidden` | `SettingsScreen`: SettingsSearchResults ✎, AdvancedScreen ✎; `SettingsHubs`: DiagnosticsScreen ✎ |
| `hasSavedMemoryConfig` | computed | `MemoryScreen`: NeoSection; `MemoryPageScreen`: MemoryScreen; `CardsOps`: isMemorySignedOutImpl |
| `neo4jConfigured` | computed | `ConvertScreen`: refresh, look, BackupStep; `MemoryScreen`: ExportSection, NeoSection; `LivingPhoneData`: currentSyncStatus; `V2Ops`: v2Write; `GraphSyncOps`: sendPhoneChangesImpl, refreshWorkingSetImpl, refreshCatalogueIfStaleImpl, refreshHorizonIfStaleImpl; `NowActionOps`: blockItemImpl, setHorizonImpl, writeHorizonDirect, backfillWantCodesImpl, livingCanWriteDirectImpl, livingApplyDirectImpl …; `VoiceToolsOps`: readAheadFromImpl, talkStartedImpl, readFirstQuestionAnswer; `LivingDayOps`: readPhoneSyncVersionImpl; `CaptureOps`: input ✎, captureTypedThreadsImpl, captureImpl, captureTalkImpl; `CardsOps`: askGeminiToReorganiseImpl, isMemorySignedOutImpl; `Memory`: recordTalks, briefNow, planFacts, keepShared, editNow, checkHandOffs; `WakeLifecycleOps`: digestImpl, senseChangedImpl; `ItemMutations`: loadItemHistoryImpl, setItemFitImpl, markAreaReviewedImpl, setItemDueImpl, waitForItemImpl, runItemMutation; `MemorySettings`: connection; `JournalOps`: journalBlockerImpl, refreshJournalImpl, deleteJournalImpl; `VoiceEditOps`: applyDirectKnobUpdateImpl; `WakePlanOps`: wakeRules, persistDirectDayMode, savePhoneAnchorsImpl; `SetupGuide`: steps; `QueueOps`: flushQueueImpl, heartbeatImpl |
| `memoryState` | computed | `GeminiSkillState`: geminiTabBadge; `SettingsScreen`: memorySummary, MemoryChip; `SetupScreen`: stepsFor; `MemoryPageScreen`: MemoryScreen; `HandoverPane`: kicker; `CardsOps`: isMemorySignedOutImpl; `SetupGuide`: steps |
| `ledgerStore` | computed | `FreeTierKit`: class body |
| `keys` | computed | `ModelsScreen`: AllowedModelsScreen; `CaptureOps`: input ✎; `Memory`: usableProviders, poolOrder; `MemorySettings`: migrateKeys, addKey, addLapsedSeen, addLapsedSent |
| `powerful` | `powerful` | `SettingControls`: row "run-on-phone" ✎; `ModelsScreen`: AllowedModelsScreen; `CaptureOps`: input; `Memory`: usableProviders, briefNow; `MemorySettings`: lockPowerOnce; `WakePlanOps`: nightSortAt; `QueueOps`: routeCaption |
| `powerUnlocked` | `power_unlocked` | `SettingControls`: row "run-on-phone"; `MemorySettings`: unlockPower ✎ |
| `enabled` | computed | `Settings`: class body ✎; `SettingsScreen`: jarvisSummary; `AndroidListenMode`: set ✎; `PaymentSwitch`: enter ✎, restoreListening ✎; `Memory`: settingsActionGraph |
| `autoRanking` | not saved (a field with a default) | `SettingsScreen`: modelsSummary; `ModelsScreen`: ModelsTab; `CaptureOps`: input; `MemorySettings`: ranked |
| `freeCap` | `free_cap` | `ModelsScreen`: greyedWhy, FreeAllowanceCard; `MemorySettings`: freeRemaining, providerGreyedOut |
| `freeReserve` | computed | `ModelsScreen`: FreeAllowanceCard; `MemorySettings`: freeBlockedUntil |
| `customModels` | computed | `ModelsScreen`: ModelSheet, AllowedModelsScreen; `SetupOps`: modelsToTestImpl, forgetWhatWasSeenImpl; `MemorySettings`: clearProviderRests, noteModelOutcome, ranked |
| `quietUntil` | `quiet_until` | `UiKit`: QuietIconButton, QuietMenu; `QuietMode`: on; `ModeOrb`: ModeOrb ✎; `LivingDayOps`: speakState, askWindowStatusImpl; `WakeLifecycleOps`: at ✎, clearQuietImpl ✎; `QueueOps`: quietUntilLocalImpl ✎; `AttentionOps`: planNextWakeImpl |
| `setupGate` | `setup_gate` | `MainActivity`: onCreate |
| `geminiHomeConfirmed` | `gemini_home_confirmed` | `MainActivity`: onCreate ✎; `PaymentSwitch`: restoreListening |
| `geminiSkillsUiV2` | not saved (a field with a default) | `GeminiAccountWatcher`: afterSkillRun |
| `geminiReadReply` | **fixed in code** | `AndroidPlatform`: b64 |
| `talksWrittenUntil` | `talks_written_until` | `Memory`: recordTalks ✎ |
| `workingGapMinutes` | `working_gap_minutes` | `Memory`: applyCalls |
| `geminiSendUnreadable` | **fixed in code** | `AndroidPlatform`: b64 |
| `geminiBasicsMorning` | **fixed in code** | `WakeLifecycleOps`: wakeNow |
| `basicsRequestedAt` | `basics_requested_at` | `Memory`: askGeminiForBasics ✎, refreshBasicsFromGemini ✎, confirmBasics ✎; `HandOverBacklogOps`: derive ✎ |
| `geminiSpeakForMe` | **fixed in code** | `PreflightUi`: rememberPreflightSnapshot; `AndroidPlatform`: b64 |
| `geminiFillMode` | `gemini_fill` | `SettingControls`: row "gemini-fill" ✎; `PreflightUi`: rememberPreflightSnapshot, PreflightDialog ✎; `AndroidPlatform`: b64 |
| `journalAskJson` | `journal_ask` | `Memory`: loadJournalAsk, setJournalAsk ✎ |
| `proactive` | `proactive` | `SettingControls`: row "reach-me" ✎; `SettingsScreen`: jarvisSummary; `PreflightUi`: rememberPreflightSnapshot, PreflightDialog ✎; `JarvisScreen`: SpeakUpScreen; `GraphSyncOps`: sayPlanChanges; `WakePlanOps`: wakeRules |
| `dailyCap` | derived from Pace, quiet hours or Speak aloud | `SettingsScreen`: AdvancedScreen; `JarvisScreen`: limitsLabel; `WakePlanOps`: wakeRules ✎ |
| `floorHours` | `floor_hours` | `JarvisScreen`: SpeakUpScreen ✎; `WakePlanOps`: wakeRules |
| `speakBudget` | derived from Pace, quiet hours or Speak aloud | `JarvisScreen`: limitsLabel; `MemorySettings`: budget |
| `voiceFromUrgency` | not saved (a field with a default) | `MemorySettings`: budget ✎ |
| `batchWindowMinutes` | computed | `MemorySettings`: batchRules |
| `batchMaxItems` | **fixed in code** | `MemorySettings`: batchRules |
| `askFromHour` | derived from Pace, quiet hours or Speak aloud | `MemorySettings`: askFallback |
| `askToHour` | derived from Pace, quiet hours or Speak aloud | `MemorySettings`: askFallback |
| `askPerDay` | derived from Pace, quiet hours or Speak aloud | `MemorySettings`: askFallback |
| `askPerGo` | derived from Pace, quiet hours or Speak aloud | `MemorySettings`: askFallback |
| `readyLeadMin` | **fixed in code** | `LivingDayOps`: readyCardsImpl, derivedRaises |
| `sleepHours` | derived from Pace, quiet hours or Speak aloud | `DayPlanFlow`: DayPlanPane; `NowActionOps`: nowStateImpl, setHorizonImpl; `LivingDayOps`: min; `CardsOps`: dayCloseImpl; `WakePlanOps`: todaySlots, resolvedBandsImpl |
| `freeFromHour` | `free_from_hour` | `SettingControls`: row "my-day" ✎; `DayPlanFlow`: DayPlanPane; `NowActionOps`: nowStateImpl, setHorizonImpl; `LivingDayOps`: min; `CardsOps`: dayCloseImpl; `WakePlanOps`: todaySlots, resolvedBandsImpl |
| `phoneAnchorsJson` | `phone_anchors` | `MemorySettings`: phoneAnchors, savePhoneAnchors ✎ |
| `neglectThreshold` | **fixed in code** | `CardsOps`: decideCardsImpl; `WakeLifecycleOps`: wakeNow; `HandOverBacklogOps`: derive |
| `neglectStart` | `neglect_start` | `GraphSyncOps`: recomputeViewImpl; `WakeLifecycleOps`: housekeepNeglectImpl ✎ |
| `neglectSent` | `neglect_sent` | `HandOverBacklogOps`: derive ✎ |
| `neglectSentAt` | `neglect_sent_at` | `HandOverBacklogOps`: derive ✎ |
| `morningDay` | `morning_day` | `WakeLifecycleOps`: wakeNow, talkInterruptedImpl ✎, undelivered ✎; `WakePlanOps`: afterMorningWakeImpl; `AttentionOps`: markMorningDeliveredImpl ✎, routineOpeningImpl ✎ |
| `morningPendingUntil` | `morning_pending_until` | `WakeLifecycleOps`: wakeNow ✎, talkInterruptedImpl ✎, undelivered ✎; `AttentionOps`: markMorningDeliveredImpl ✎, routineOpeningImpl ✎ |
| `waitingRaised` | `waiting_raised` | `WakeLifecycleOps`: wakeNow ✎, releaseWaitingRaised ✎, talkEndedImpl ✎, undelivered ✎ |
| `bandEndKey` | `band_end_key` | `WakeLifecycleOps`: wakeNow, talkInterruptedImpl ✎; `AttentionOps`: markBandEndDelivered ✎, nextBandEndPlan |
| `dailyNoticeDay` | `daily_notice_day` | `AttentionOps`: dailyNoticeImpl ✎ |
| `loadCapWeekday` | `load_cap_weekday` | `MemorySettings`: loadConfig |
| `loadCapWeekend` | `load_cap_weekend` | `MemorySettings`: loadConfig |
| `reviewWeeklyAtMin` | `review_weekly_at` | `MemorySettings`: reviewConfig |
| `handOffStartedAt` | `hand_off_started_at` | `LivingDayOps`: handOffUnderWay, handOffStartedImpl ✎ |
| `geminiQuotaUntil` | `gemini_quota_until` | `LivingDayOps`: speakState; `Memory`: quotaHit; `MemorySettings`: useKey ✎, setKeySecret ✎; `AttentionOps`: planNextWakeImpl |
| `inboxWall` | not saved (a field with a default) | `Memory`: settingsActionGraph |
| `keepTalkRecordings` | `keep_talk_recordings` | `SettingControls`: row "keep-recordings" ✎; `MemorySettings`: holdKey |
| `voiceVocabulary` | not saved (a field with a default) | `VoiceToolsOps`: vocabularyImpl, knownNamesImpl |
| `vocabularyRefusedBy` | `vocabulary_refused_by` | `Jarvis`: createSession ✎; `VoiceToolsOps`: vocabularyImpl |
| `changesReadyNotice` | not saved (a field with a default) | `CaptureOps`: changesReadyImpl; `WakePlanOps`: wakeRules; `AttentionOps`: dailyNoticeImpl |
| `handoverBatchSize` | not saved (a field with a default) | `HandoverPane`: kicker; `Memory`: copyWaiting |
| `lastSplitNotice` | `last_split_notice` | `GraphSyncOps`: map ✎; `VoiceToolsOps`: handToGeminiFromVoiceImpl; `CardsOps`: queueViewImpl; `Memory`: copyWaiting ✎; `HandOverBacklogOps`: clearSyncedQueueImpl ✎ |
| `offloadFirst` | not saved (a field with a default) | `CaptureOps`: askNow |
| `lastQueueVoiceNudgeMs` | `last_queue_voice_nudge_ms` | `WakeLifecycleOps`: wakeNow ✎; `AttentionOps`: selectAttentionPick |
| `lastHeartbeatMs` | `last_heartbeat_ms` | `QueueOps`: heartbeatImpl ✎ |
| `stageMotion` | `stage_motion` | `StageEnvironment`: context |
| `stageSound` | **fixed in code** | `StageEnvironment`: context; `LivingLines`: play |
| `stageAmbient` | **fixed in code** | `StageEnvironment`: context |
| `activePersonaPluginId` | `active_persona_plugin_id` | `PersonaPluginsScreen`: activatePlugin ✎; `LivingShell`: LivingShell; `PersonaPacks`: sync ✎; `Tools`: run ✎; `CaptureOps`: askNow ✎; `MemorySettings`: removePersonaPluginPack ✎, activePersonaPlugin; `MemoryCoachPorts`: activePersonaId, selectPersona ✎ |
| `paymentMode` | `payment_mode` | `SettingsHubs`: PauseRow; `AndroidPlatform`: b64; `PaymentSwitch`: enter ✎, exit ✎, plusThirty, timerEnded ✎; `LivingShell`: LivingShell; `Memory`: admit |
| `paymentUntilMs` | `payment_until` | `PaymentSwitch`: enter ✎, exit ✎, plusThirty ✎, timerEnded ✎ |
| `paymentSavedListen` | `payment_saved_listen` | `PaymentSwitch`: enter ✎, timerEnded, restoreListening |
| `paymentOverPending` | `payment_over_pending` | `PaymentSwitch`: enter ✎, exit ✎, timerEnded ✎, backOn ✎ |
| `revealSpeed` | **fixed in code** | `LivingShell`: LivingShell |
| `searchMode` | **fixed in code** | `QueueOps`: searchHereImpl, searchHereAsync |
| `installedPackPersonas` | computed | `PersonaPacks`: sync ✎; `MemorySettings`: personaPluginPacks, customPersonaPacks |

## `ActiveMode` (store `jarvis_active`)

| Property | Stored as | Read by (✎ = also written there) |
|---|---|---|
| `enabled` | `enabled` | `Settings`: class body ✎; `SettingsScreen`: jarvisSummary; `AndroidListenMode`: set ✎; `PaymentSwitch`: enter ✎, restoreListening ✎; `ActiveMode`: appOpenedPrompt; `Memory`: settingsActionGraph |
| `cooldownSeconds` | derived from Pace, quiet hours or Speak aloud | `Settings`: class body; `JarvisScreen`: limitsLabel; `ActiveMode`: allowed; `WakePlanOps`: wakeRules |
| `pace` | derived from Pace, quiet hours or Speak aloud | `SettingControls`: row "pace" ✎ |
| `speakAloud` | derived from Pace, quiet hours or Speak aloud | `ActiveModeService`: cantSpeak, allowedNow; `SettingControls`: row "speak-aloud" ✎; `AgentAndroid`: startTalkFromBackground; `AndroidProactive`: senses |
| `quietHours` | `quiet_hours` | `Settings`: class body ✎; `SettingControls`: row "my-day" ✎; `SettingsScreen`: jarvisSummary; `JarvisScreen`: limitsLabel, SpeakUpScreen; `ActiveMode`: resetRhythmOnce ✎, isQuietHour; `WakePlanOps`: wakeRules ✎ |
| `quietRanges` | `quiet_ranges` | `Settings`: class body; `SettingControls`: row "my-day" ✎; `SettingsScreen`: jarvisSummary; `JarvisScreen`: SpeakUpScreen; `ActiveMode`: isQuietHour; `WakePlanOps`: wakeRules ✎ |
| `speakOnCalls` | computed | `ActiveModeService`: cantSpeak, allowedNow; `Settings`: class body |
| `listenSeconds` | **fixed in code** | `ActiveModeService`: startSession; `Settings`: class body |
| `speakWithoutHeadphones` | computed | `AndroidProactive`: senses |
| `privateAloud` | `private_aloud` | `JarvisScreen`: SpeakUpScreen ✎; `WakeLifecycleOps`: wakeNow; `VoiceEditOps`: pitchAttentionByVoiceImpl |
| `ifCannotSpeak` | `if_cannot` | `JarvisScreen`: SpeakUpScreen ✎; `WakeLifecycleOps`: talkInterruptedImpl, undelivered |
| `morningPlan` | `morning_plan` | `JarvisScreen`: SpeakUpScreen ✎; `WakePlanOps`: wakeRules; `AttentionOps`: routineOpeningImpl |
| `eveningLookBack` | `evening_lookback` | `JarvisScreen`: SpeakUpScreen ✎; `ActiveMode`: resetRhythmOnce ✎; `WakeLifecycleOps`: wakeNow; `WakePlanOps`: wakeRules |
| `eveningHour` | derived from Pace, quiet hours or Speak aloud | `JarvisScreen`: SpeakUpScreen; `WakePlanOps`: wakeRules ✎ |
| `eveningMinute` | computed | `JarvisScreen`: SpeakUpScreen; `WakePlanOps`: wakeRules ✎ |
| `speakWhenLocked` | computed | `ActiveModeService`: messageArrived, speakForAgent; `Settings`: class body |
| `interruptMode` | **fixed in code** | `ActiveModeService`: nameSaid; `Settings`: class body |
| `interruptible` | computed | `ActiveModeService`: startSession ✎ |
| `wakeMode` | `wake_mode` | `ActiveModeService`: refreshWake; `JarvisViewModel`: go, chooseWakeMode ✎ |
| `hyper` | `hyper` | `ActiveModeService`: refreshWake ✎, idleText; `HyperModeTileService`: onClick ✎, startOrLaunchHyperMode ✎; `Settings`: class body; `MainActivity`: onResume ✎; `SettingControls`: row "active-mode"; `AndroidListenMode`: set ✎; `ActiveSwitch`: rememberActiveSwitch ✎, applyActive ✎; `PaymentSwitch`: enter ✎, restoreListening ✎; `ActiveModeTileService`: onClick ✎; `ActiveMode`: nameIgnoredReason, wakePauseReason, appOpenedPrompt, next |
| `listensAlways` | computed | `ActiveModeService`: refreshWake; `ActiveMode`: wakesOnName, nameIgnoredReason |
| `wakePauseAtNight` | `wake_pause_night` | `ActiveMode`: wakePauseReason |
| `wakeMinBattery` | `wake_min_battery` | `JarvisScreen`: TalkingScreen ✎; `ActiveMode`: wakePauseReason |
| `chimes` | **fixed in code** | `ActiveModeService`: chime |
| `lastPromptAt` | `last_prompt_at` | `Settings`: class body ✎; `ActiveMode`: allowed, markSpoke ✎ |
| `hasSettings` | `cooldown_seconds` | `Settings`: class body; `Memory`: resetLimitsOnce |
