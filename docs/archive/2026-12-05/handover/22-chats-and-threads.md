# 22. Chats and threads: one file per conversation

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.1): `JarvisViewModel.askGeminiNow` is deleted with the message bar's Gemini button.

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `22/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)). Phase 1 (steps 2, 3.1 to 3.5, 4.2, 5, 6.1) and phase 2 (3.3, 3.6, 4.1, 4.3 to 4.5, 6.2 and the removal of the compatibility shim) are built.

## Findings (verified 2026-12-01)

- One chat held everything: `Message` (roles user, jarvis, sent, received, decision, route, handoff; thread `jarvis` or `contact:<name>`), one `Watchable` list in a `Conversation` class, saved to one `conversation.json` that was rewritten whole on every line.
- `Conversation.memoryText` fed up to 16,000 characters of everything (friends' relay lines too) into every voice system prompt (`Jarvis.systemPrompt`); `Memory.history()` took the last 8 lines from anywhere.
- Behind the inbox wall nothing ever trimmed the file: `Memory.digest` returns early, so `Conversation.trim` never ran.
- A voice talk was stored twice (a `Talk` and the chat); a `Talk` had no id; the chat screen was one endless scroll; tests shared one `Conversation` through the `Jarvis.setUp` singleton.

## Design

An index file and one JSON file per thread, all in `commonMain`, through `Platform.readFile/writeFile/deleteFile` (flat file names): `chats.json` (the index), `chat-<id>.json`, `chat-activity.json`. A write touches only the changed thread (the thread file first, then the index; a missing index entry is rebuilt from its file on load). A `ChatThread` has a kind: VOICE (one per `Talk`, id = `Talk.id`), TYPED (a typed session), CONTACT (one per friend, id `contact:<name>`), GEMINI (the bridge's reports and read-backs), ACTIVITY (background decisions, route captions, notices; capped). Retention is its own and does not depend on the inbox wall.

## Step 1: placeholders

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: the store

### 2.1 Types
Done. `core/Models.kt`: `ThreadKind` (VOICE, TYPED, CONTACT, GEMINI, ACTIVITY), `ChatThread` (id, kind, title, startedAt, lastAt, origin, talkId, captureId, contact, recordedUntil, digestedUntil, unread), `ThreadIds` (ids and `file(id)`), and `Message.chat` (the thread id of a line). `Message.thread` keeps the old two-way split (`jarvis` or `contact:<name>`) so `WordIndex` and other readers did not change. Ids: a voice thread is `Talk.id`; typed `t-<time>-<hex>`; friend `contact:<name>`; `gemini`; `activity`. Tests: `ChatsTest`.

### 2.2 The store and the temporary compatibility shim
Done. `core/Chats.kt` (`Jarvis.chats`). Files (flat, through `Platform.readFile/writeFile/deleteFile`): `chats.json` (index), `chat-<id>.json` (`{"thread":{...},"lines":[...]}`), `chat-activity.json`. A thread with no line is not on disk (a talk that nobody spoke in, a New chat not used). A write touches only that thread's file and the index; a thread new to the index is listed first, then its file is written; an index entry with no details is rebuilt from the thread's file head, and one with no file is dropped (the platform cannot list files, so a file the index never named cannot be found). API: `openVoice(talk, origin)`, `voiceClosed`, `writerFor(talk)`, `typedThread(now, newChat)`, `peekTyped`, `contactThread(name)`, `geminiThread()`, `add(threadId, role, text)`, `note(role, text)` (to `runThread` else ACTIVITY), `Writer(threadId)`, `messagesOf(id)` (a lazy `Watchable`), `linesOf(id)`, `threads` (`Watchable`), `markDigested(threadId, uids)`, `undigested(threadId)`, `recordedThrough`, `captured`, `markRead`, `remove`, `deleteThread`, `clearAll` (all but friends and Gemini), `flush`, `prune`, `voiceContext`, `threadOfLine(text, time)` (a search hit has no id). Threads of the last 7 days are read at start for the temporary view.

**The compatibility shim is gone (phase 2, 6.2).** In phase 1 a `Conversation` class was a view over `Chats` for the code that was not moved yet; every caller now uses `Chats` (`Jarvis.conversation` and `Chats.recent` do not exist). The one reader of every line is the phone's search (`Chats.allLines`, 4.5). Added in phase 2: `revision` (counts changes, so the search index knows it is stale), `allLines`, `hitId`/`threadOfHit`, `history(threadId, limit, maxChars)`, `markSaidDigested(threadId, text)`, `undigestedThreads()`, `noticesSince(at, prefix)`, `lastSaid`, and `current()` is public. Tests: `ChatsTest`, `Jarvis.fresh(platform)` (internal, tests only), and `TestChats.kt` (a test-only view: `jarvis.conversation.messages.value` is `allLines()`, so the older `Memory` tests read their chat as before).

### 2.3 Migration from conversation.json
Done. `core/ChatsMigration.kt` is pure (`parseLegacy`, `plan(legacy, writtenUntil)`). When `chats.json` is missing and `conversation.json` exists: a friend's lines go to a CONTACT thread; Jarvis's own lines are grouped with `Talks.group` (30-minute gap) into TYPED threads (id `m-<first time>`, origin `migrated`); a step (decision, route, hand-off card) stays with the group it followed (or the next one within a gap), and a step with no talk near it goes to ACTIVITY; each line's `digested` flag is carried; a thread that ended at or before `talks_written_until` (store `jarvis_memory`) gets `recordedUntil`. Then the thread files and the index are written, the old text is written to `conversation.legacy.json` and `conversation.json` is deleted (the platform has no rename). A file that cannot be parsed is left alone. Tests: `ChatMigrationTest`.

### 2.4 Retention
Done. `Chats.prune(now)`, run at construction (so at every start, from `Jarvis`, not from `Memory.kt`) and on the first `add` of each day (no timer). A VOICE or TYPED thread whose last line is over 30 days old goes when everything the user said in it is had by memory: all user lines digested, or `captureId` set, or `recordedUntil` covers it; one with a user line memory never had stays. CONTACT and GEMINI keep their last 500 lines; ACTIVITY keeps 14 days and 1,000 lines. It does not depend on the inbox wall. `Jarvis.createSession`'s end-of-talk hook sets `captureId` when memory is on and set up and the user spoke (the same test `Memory.captureTalk` starts with); phase 2 (3.6) makes `Memory` set it when the Capture is added. Until then a talk with memory off is kept (nothing marked it had). Tests: `ChatRetentionTest`.

### 2.5 Talk.id
Done. `Talk.id` (`talk-<startedAt>-<hex>`), stable for the life of the talk and kept by a reconnect. It is the voice thread's id. `Inbox.of` still uses its own id (phase 2, 3.6, makes it `talk.id`).

## Step 3: which thread a line goes to

### 3.1 Voice threads
Done. `Jarvis.createSession` opens the thread (`chats.openVoice(session.talk)`), and its end-of-talk hook closes it (`voiceClosed`). `JarvisViewModel.ensureSession` and `ActiveModeService` take `chats.writerFor(session.talk)` instead of a `Conversation` writer; the thread's origin is `Talk.where` when its first line is kept ("chat screen", "chat screen, journal", "lock screen, wake word"...). A resumed session is the same `LiveSession` and `Talk`, so it keeps its thread. Tests: `ChatAssignTest`.

### 3.2 Typed threads and New chat
Done. `JarvisViewModel.sendText`, `askGeminiNow` and `sendFromToday` write the user's line to `typedTarget()`: the older chat being shown, else the open voice talk's thread, else the typed thread used in the last 30 minutes, else a new one. `newChat()` starts a typed thread. A request the voice answers (`Answer.UseVoice`) moves its line from the typed thread into the talk it starts. Until 3.3, `chats.runThread` is set around `Memory.askAsync` / `askGeminiNowAsync` so what the request notes (route, decisions) and its reply (`Memory.ask` already writes the reply of a TEXT request, so Today's answer is in the thread too) land in that thread. Tests: `ChatAssignTest`.

### 3.3 Runs know their thread
Done. `Memory.ask(request, source, voice, threadId = voice?.talk?.id)` sets `Chats.runThread` under `runLock` for the length of the request and puts back what it was (`askAsync(text, threadId, done)`, `askGeminiNowAsync(text, threadId, done)` pass it; the deep run a voice request promised sets it to the talk's thread; the read-back writes to `talk.id`). What a run notes (captions, "Saved:" and other decisions, hand-off cards) and its reply (`chats.add(chats.current(), JARVIS, ...)`) go to that thread; with no request running, `chats.note` goes to ACTIVITY. Every `jarvis.conversation.addRoute/addDecision/addHandOff/addJarvis` in `Memory.kt` is now `chats.note(Message.ROUTE|DECISION|HANDOFF|JARVIS, ...)`, including the lines in the plan 20 regions (a mechanical change, no logic). `JarvisViewModel` passes the thread and no longer sets `runThread` itself. A deferred request (`retryDeferred`) has lost its thread and its reply goes to `chats.current()`. Tests: `ChatMemoryTest` (a caption and reply land in their thread, a voice request in its talk's).

### 3.4 Relay and bridge
Done. `Inbox.receive` writes a friend's message to their CONTACT thread and the Gemini bridge's to the single GEMINI thread (`Relay.kt`, the file with `receive`); `Tools` `send_message` and `JarvisViewModel.sendToFriend` write the sent line to the friend's thread (a failed send is an ACTIVITY notice). A friend's line is never in a Jarvis thread. Tests: `ChatAssignTest`.

### 3.5 Late tool results and notices
Done. `ActiveModeService.lateToolResult` adds the result to the thread of the talk that asked (`talk.id`, captured when the session starts), not the current one. `MainActivity`'s "changes ready" caption goes to ACTIVITY. Tests: `ChatAssignTest`.

### 3.6 One Capture per typed thread
Done. Behind the wall a typed exchange is no longer a one-turn Capture. `Memory.captureTypedThreads(force)` captures every TYPED thread's undigested lines as ONE Capture once the thread has been quiet for `Talks.IDLE_MS` (`scheduleTypedCapture` after each exchange, and when the app opens, so a chat the app was closed on is not lost), or at once with `force` (`copyWaiting`, before a hand-off). The Capture's id is the thread's id (`Talk.captureId`); lines added later go in another, `<thread>-<time of its last line>`. Its lines are marked digested and the thread `captured(...)` when it is queued, so it is never written twice. A Capture is `MERGE ... ON CREATE` by id, so a thread is written when quiet rather than updated. The PhoneChange ids the thread's exchanges made (`typedMade`) go in the Capture's notes as before (21/3.4); a reply typed into a notification (`replyFromNotification`) is a line of the typed thread too, so its Capture says `chat (typed)`. `Inbox.of`/`heardOnly` use `talk.captureId ?: talk.id` (a voice talk's Capture has the talk's id, and a name the phone chose earlier, 21/3.6, still wins). `Memory.captureTalk` returns whether it took the talk; `Jarvis.createSession`'s end-of-talk hook marks the thread captured only then. Tests: `ChatMemoryTest` (one Capture, once, only after 5 minutes' quiet, a second for later lines, the voice id), `InboxWallTest`, `PhoneCopyFlowTest`.

## Step 4: what reads the chats

### 4.1 History per thread, capped by size
Done (this finishes [19](19-token-budget.md) 5.3). `Memory.history(current, limit, threadId = runThread, maxChars = 6,000)` reads `Chats.history`: only the request's own thread, the last lines of the user and Jarvis, newest kept, at most 6,000 characters (a newest line too long is cut from its start). No thread, no history. Tests: `ChatMemoryTest` (`historyIsOnlyTheRequestsThreadAndCappedBySize`, `aRequestIsGivenOnlyItsOwnThreadAsHistory`), `EditLaneTest` (ten lines of the thread).

### 4.2 The voice prompt without the whole chat
Done. `Jarvis.systemPrompt` uses `Chats.voiceContext` instead of 16,000 characters of everything: the last 3,000 characters (user and Jarvis lines only) of the newest TYPED thread if it was used within 30 minutes; else the titles of the last 3 voice or typed threads of the last 24 hours (at most 600 characters, `Earlier chats today, titles only:`). Never a friend's, Gemini's or ACTIVITY. It still sits under `Prompts.MEMORY_INTRO`. The pinned prompts in `PromptGoldenTest` do not include the conversation, so no hash changes. Tests: `ChatContextTest`.

### 4.3 consult_mind reads its talk
Done. `consult_mind` runs `ask` with the talk's `VoiceAsk`, so its thread is the talk's: its history is that talk's lines, `recentUserWords` (the owner's words that `capture` keeps, not the voice model's rewording) reads the talk's thread (`runThread`, else the open voice thread, else the current typed one), and its caption and read-back go to the talk's thread. Tests: `ChatMemoryTest.theWordsOfAVoiceRequestComeFromItsTalkNotFromAnotherChat`, `CaptureQueueTest`.

### 4.4 Digest and talk records per thread
Done. `Memory.recordTalks` writes one Talk record per VOICE or TYPED thread, from that thread's lines after its own `recordedUntil` (`Chats.recordedThrough`), once the thread has been quiet (a voice talk that is open waits); the source is `voice` (or `wake` when Jarvis spoke first) for a voice thread, `chat` for a typed one, or the hint. `Talks.group` is no longer used for it (a thread is the group); `settings.talksWrittenUntil` is still advanced but no longer read. `Memory.digest` reads `Chats.undigestedThreads()` (a block per thread in one request), marks each thread's lines digested, and calls `Chats.prune` instead of the old trim. Tests: `ChatMemoryTest` (`eachThreadIsItsOwnTalkRecordFromItsOwnLines`, `aDigestReadsEachThreadAndMarksThemSeparately`).

### 4.5 Search knows the thread
Done. `Memory.searchHere` builds its index from `Chats.allLines()` (every thread, old ones too, read once and kept) and rebuilds it when `Chats.revision` changes; `LocalSearch.docs` takes an optional `chatId` so a chat hit's `Doc.id` is `Chats.hitId(line)` (`chat:<thread>:<time>`), and `Chats.threadOfHit(id)` gives the thread (the chat screen's search opens it; it no longer matches by text). Tests: `ChatMemoryTest.searchFindsAnOldThreadsLineAndNamesItsThread`.

## Step 5: the Android UI

### 5.1 The Chats list
Done. `ChatScreen.kt`: the **Chats** tab (`ChatsList`): VOICE and TYPED threads, most recent first; each row has the kind icon (`ThreadKindIcon` in `UiKit.kt`), the title (the first thing said), when, the last line (read only for the rows on screen) and a dot while a reply is unread. A row opens the chat in the Jarvis tab.

### 5.2 New chat
Done. A **New chat** icon (`NewChatIconButton`) beside the tabs: `JarvisViewModel.newChat()` makes the next typed line start a new thread. The chat that shows is `vm.viewing` (one opened from the list), else `Chats.peekTyped()` (the open talk, or typed within 30 minutes), else an empty new chat.

### 5.3 Only the open thread is observed
Done. The screen watches only `chats.messagesOf(shown)` and folds only that thread (`foldChat`); `Chats.openThread` marks it read and a reply in it is not unread. The list scrolls to new lines only while it was at the bottom (`follow`, updated when a scroll ends).

### 5.4 The Activity tab
Done. The **Activity** tab shows the ACTIVITY thread flat (decisions, captions, hand-off cards); a dot on the tab while a notice is unread (`Chats.isNotice`: a hand-off card, or a decision such as "Spoke up", "Waiting:", "Could not send"). Decisions of that kind in a typed thread are still shown in line there (`shownAlways`).

### 5.5 People, search hits and delete
Done. **People** reads the CONTACT threads (plus a Gemini app row from the GEMINI thread; it cannot be replied to). A search hit for a line of a chat opens its thread (`Chats.threadOfLine`, People for a friend, Activity, or the Chats view). A chat is deleted from its row in Chats or "Delete this chat" in the three dots, after asking (`JarvisViewModel.deleteChat`). Settings > Privacy & data (24/4.3; it was under Help) has "Clear all Jarvis chats" (`clearMemory` = `Chats.clearAll`: every thread but the friends' and Gemini's). `ChatBarGuardTest` guards the screen (no whole-conversation reader, the tabs, New chat).

## Step 6: tests and guards

### 6.1 Test isolation and the new tests
Done for phase 1. `Jarvis.fresh(platform)` (internal, tests only) gives a test its own chats. New: `ChatsTest` (replaces `ConversationThreadsTest`; ids and kinds, only the touched thread written, restart, a lost index entry), `ChatMigrationTest`, `ChatRetentionTest`, `ChatAssignTest`, `ChatContextTest`. Phase 2 added `ChatMemoryTest`.

### 6.2 ChatsGuardTest and removing the shim
Done. `ChatsGuardTest`: the old conversation source file (Conversation dot kt) is gone and nothing in `commonMain`, `iosMain` or the app mentions `jarvis.conversation`; `Chats.allLines` is used only by `Memory.searchHere`; no code loops over every thread's lines. The `Memory` tests read their chat through the test-only `jarvis.conversation` view in `TestChats.kt`; the new tests (`ChatMemoryTest` and the others of this plan) use `Jarvis.fresh`. **Not done:** the older `Memory` tests still share the `Jarvis.setUp` singleton (a leak between them is possible; see `JournalTest` in [08](08-decisions-gaps-gotchas.md)).

## Step 9: later

### 9.1F Model-written titles
> FUTURE DRAFT

Not built. A thread's title is its first user line. Planned: a short title written by the light model once a thread has some lines. Needs the owner's word.

### 9.2F SQLite store
> FUTURE DRAFT

Not built. Planned: the thread files move into one SQLite database (full-text search, no whole-file rewrites) if the files grow past what JSON handles.

### 9.3F Topic split suggestions
> FUTURE DRAFT

Not built. Planned: when a typed thread changes topic, Jarvis offers to split it into two.

### 9.4F Delete conversation.legacy.json
> FUTURE DRAFT

Not built. The migration (2.3) renames the old file to `conversation.legacy.json` and keeps it. Planned: delete it after a few releases without a problem report.

### 9.5F Search graph Talks and Captures
> FUTURE DRAFT

Not built. Planned: the phone's search also finds the Talk and Capture records in the graph, next to the local threads.

### 9.6F iOS UI
> FUTURE DRAFT

Not built, and on hold with the iOS app ([AGENTS.md](../../AGENTS.md)). The store is in `commonMain`, so a later iOS screen can read the same threads.
