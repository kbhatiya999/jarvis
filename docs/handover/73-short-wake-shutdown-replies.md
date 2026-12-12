# Plan 73: Ultra-Short Wake & Shutdown Voice Replies

## 73/1.1 Tighten wake-up and shutdown spoken voice prompts to 1–2 words

- **`core/Prompts.kt` (`Prompts.context`):** Replaced the open-ended `"reply with a very short acknowledgement in character, in different words each time"` instruction with explicit `WAKE & SHUTDOWN REPLIES` guidance: bare wake-ups/presence checks (`"Jarvis"`, `"Hey Jarvis"`, `"wake up"`, `"you up?"`) and stop/sleep/shutdown requests (`"stop"`, `"that's enough"`, `"never mind"`, `"goodbye"`, `"shut down"`, `"power down"`, `"go to sleep"`, `"turn off"`) instruct the Live voice model to reply in **1–2 words max** (e.g. `"Yes?"`, `"Listening."`, `"Bye."`, `"Off."`) before waiting or calling `end_conversation`.
- **`core/Tools.kt` (`END_CONVERSATION`, `SET_LISTEN_MODE`) & `memory/Memory.kt`:** Reinforced the 1–2 word closing cap in `END_CONVERSATION`'s schema description, shortened `SET_LISTEN_MODE` (`ListenMode.OFF`) confirmation guidance (`"Done: off once this talk ends. Confirm in 1-2 words (e.g. \"Off.\" or \"Bye.\")."`), and tightened `hand_to_gemini` spoken farewell guidance.
- **`app/ActiveModeService.kt` (`wakePhrase`, `talk`):** Shortened the `talk()` opening cue (`"(The user wants to talk. Reply in 1-2 words, e.g. \"Yes?\" or \"Listening.\", then wait.)"`) and added the 1–2 word rule for bare wakes in `wakePhrase()`.
- **Verification:** `QuietJarvisTest.wakeAndShutdownRepliesStayOneToTwoWords` (`tests/QuietJarvisTest.kt`).
