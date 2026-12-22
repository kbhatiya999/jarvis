# 114 One conversation feed

Every voice publishes to one feed; subtitles above the orb.

### 114/1.1

Pure conversation feed in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/ConversationFeed.kt` (`SpeakerWho`, `ConversationState`, `ConversationLine`, `ConversationSnapshot`, and thread-safe `ConversationFeed` backed by `StateFlow`). Both live voice listeners (`app/src/main/java/com/kbhatiya999/jarvis/JarvisViewModel.kt` and `app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt`) publish talk state, deltas, turns, interruptions, close reasons, and end events to it while keeping existing `Chats.Writer` behaviour. `app/src/main/java/com/kbhatiya999/jarvis/Speaker.kt` publishes spoken lines from `Speaker.say` and closes them on finish or stop. `app/src/main/java/com/kbhatiya999/jarvis/living/ConversationSubtitle.kt` observes the feed and is mounted in `app/src/main/java/com/kbhatiya999/jarvis/living/LivingShell.kt` as a 1–2 line subtitle above the orb (`ORB` made `internal` in `app/src/main/java/com/kbhatiya999/jarvis/living/ThumbOrb.kt`). It shows nothing in Payment mode or while the screen is locked and has no pointer handlers so it never steals touches from the orb.
