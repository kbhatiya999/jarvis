package com.kbhatiya999.jarvis.core

class MemStore : KeyValueStore {
    val map = mutableMapOf<String, String>()
    override fun get(key: String) = map[key]
    override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** In-memory platform for tests. [now] is the clock; [files] and [notifications] can be inspected. */
class FakePlatform(var now: Long = 1_000_000_000_000) : Platform {
    private val stores = mutableMapOf<String, MemStore>()
    val files = mutableMapOf<String, String>()
    val notifications = mutableListOf<Pair<String, String>>()
    override fun store(namespace: String) = stores.getOrPut(namespace) { MemStore() }
    override val secrets = MemStore()
    override fun readFile(name: String): String? = files[name]
    override fun writeFile(name: String, text: String) { files[name] = text }
    override fun deleteFile(name: String) { files.remove(name) }
    override fun notify(title: String, text: String) { notifications += title to text }
    override fun createAudio(speakOnly: Boolean): AudioIO = error("no audio in tests")
    override fun nowMillis() = now
    override fun log(message: String) {}
}
