# 83 Local search on the phone

## 83/1.1 Ranked word, trigram and synonym search with a slow-search warning

The phone's own search (the search page and the model's `search_here`, one index) ranks with BM25, titles counting double; documents that match more of
the words still come first and newer ones win near ties. Half words match by their start; typos by edit distance, with trigrams picking the
candidates. `Bm25TrigramSearch.kt` (core-coach, `memory/local`) is the engine and holds the built-in synonym list; `WordIndex.kt` applies the mode.
No native or model dependency.

`MemorySettings.searchMode` (Settings, Diagnostics): "fast" is words and trigrams, "hybrid" adds synonyms, "auto" (default) is fast and adds
synonyms when fast finds fewer than 3. The mode is read at query time, so it is not part of the index cache key.

The search page uses `searchHereAsync` (shared `QueueOps.kt`): sources are read on the UI thread, the index is built and searched off it.
`search_here` and the edit lane still use the blocking `searchHere`. When the median of the last 20 searches (at least 5, this run of the app,
index building included) is over 150 ms, the search page says so and that Battery Saver can slow the phone.
