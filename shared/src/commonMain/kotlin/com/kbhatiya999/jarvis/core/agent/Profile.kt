package com.kbhatiya999.jarvis.core.agent

import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.Watchable

/**
 * Short, visible facts Jarvis keeps about the user ("tired after 5 pm"), at most [MAX], each with where it came
 * from. This is the seed of the person model the redesign builds on (see .scratch/plan-agent-redesign.md): a small
 * on-device, user-editable store of what Jarvis understands about you. Main thread only.
 */
class Profile internal constructor(store: KeyValueStore, private val now: () -> Long) {
    private val notesStore = RecordStore(store, "notes", Note.serializer(), version = 1)
    val notes = Watchable(notesStore.load())

    /** Adds a note; the oldest goes when there are more than [MAX]. Blank or duplicate notes are ignored. */
    fun add(text: String, source: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || notes.value.any { it.text.equals(t, ignoreCase = true) }) return false
        set((notes.value + Note(t.take(200), source, now())).takeLast(MAX))
        return true
    }

    fun remove(text: String): Boolean {
        val before = notes.value.size
        set(notes.value.filterNot { it.text.equals(text.trim(), ignoreCase = true) })
        return notes.value.size < before
    }

    private fun set(list: List<Note>) {
        notes.value = list
        notesStore.save(list)
    }

    companion object {
        const val MAX = 20
    }
}
