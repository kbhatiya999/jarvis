# 127 Tests cut to core behaviour

The owner asked for only the tests that check something core: remove, remake and combine; no coverage for its own sake.

### 127/1.1

Test files went from 261 to 174, `@Test` marks from 1,764 to 674. Production code did not change.

**Kept:** domain rules (ranking, speak and routing policy, hard GTD/PARA rules), safety (write wall, privacy, secrets, Payment mode), no data loss
(queue, inbox capture, backup exclusions, migration), reminders and scheduling, untrusted input (persona packs, imports), model and key fallback, and the schema guard.

**Removed:** guards that pinned screen styling, layout, wording, file placement, doc links and handover markers; tests of the wall-off mode the app never runs in;
near-copies and getter checks.

**No longer checked by any test** (check by review): theme colours and shared buttons, Settings layout and search, which Android notification posters ask the speak policy,
that the app's voice and quiet screens call `VoicePolicy.decide`, audio focus and call-mode wiring, provider URLs staying inside `freellm/`, handover links and `> IN PROGRESS` markers.

**Trap:** tests run with the inbox wall on, as the app does. A test that reaches a journal or share path sets `Memory.scope` to `Dispatchers.Unconfined`, because unit tests have no Main thread.

### 127/1.2

Behind the inbox wall a journal entry skipped two checks, found during `127/1.1`. `JournalUseCase.write` now runs both before it branches on the wall:
the same words within two minutes are one entry, and a `vault` entry is accepted only from the Journal screen. Test: `JournalTest`.
