package com.kbhatiya999.jarvis.core

/**
 * 16/3.2: where a talk's microphone audio is kept on the phone (never in Neo4j), so a better recogniser can check its words again later
 * (16/9.3F). Set by the Android app (`Jarvis.talkAudio`); without it nothing is recorded. Not part of [Platform], so the iPhone's
 * platform is unaffected.
 */
interface TalkAudioStore {
    /** Opens a new file [name] for 16 kHz mono 16-bit PCM, or null when it cannot. */
    fun open(name: String): TalkAudioFile?

    /** The kept files, any order. */
    fun list(): List<KeptAudio>

    fun delete(name: String)

    /** T11: reads the kept audio file bytes for later transcription; null when unavailable. */
    fun readBytes(name: String): ByteArray? = null
}

/** One talk's audio being written. [write] may be called on the microphone's thread and must not block it. */
interface TalkAudioFile {
    fun write(pcm: ByteArray)

    /** Finishes the file (its header, flushed to disk). */
    fun close()
}

/** A kept audio file: its [name], size and when it was last written. */
data class KeptAudio(val name: String, val bytes: Long, val at: Long)

object TalkAudio {
    /** 16 kHz × 2 bytes: how many bytes one second of the microphone's audio takes. */
    const val BYTES_PER_SECOND = 32_000

    /** At most this much audio is kept (about 9 hours of talk as WAV); the oldest files go first. */
    const val MAX_BYTES = 1_000_000_000L

    /** Audio older than this is deleted. */
    const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

    /** 23/3.1: whether new talks are recorded (MemorySettings.keepTalkRecordings sets it; the store refuses to open a file while it is off). */
    @kotlin.concurrent.Volatile var keepRecordings: Boolean = true

    /** 23/3.1: how much the kept files take, in bytes. */
    fun totalBytes(store: TalkAudioStore): Long = store.list().sumOf { it.bytes }

    /** 23/3.1: deletes every kept file; returns how many went. */
    fun deleteAll(store: TalkAudioStore): Int {
        val all = store.list()
        all.forEach { store.delete(it.name) }
        return all.size
    }

    /** 23/3.1: "12.3 MB", "820 KB" or "nothing" for a size shown in settings. */
    fun sizeText(bytes: Long): String = when {
        bytes <= 0 -> "nothing"
        bytes < 1_000_000 -> "${maxOf(1, bytes / 1_000)} KB"
        bytes < 1_000_000_000 -> "${bytes / 100_000 / 10.0} MB"
        else -> "${bytes / 100_000_000 / 10.0} GB"
    }

    /** The file name of the talk that started at [startedAt]. */
    fun name(startedAt: Long) = "talk-$startedAt.wav"

    /** The kept files to delete at [now]: anything older than [maxAgeMs], then the oldest until the rest fit in [maxBytes]. [keep] is never deleted. */
    fun toDelete(kept: List<KeptAudio>, now: Long, keep: String? = null, maxBytes: Long = MAX_BYTES, maxAgeMs: Long = MAX_AGE_MS): List<String> {
        val out = mutableListOf<String>()
        var total = 0L
        // Newest first: the newest files stay while they fit.
        for (k in kept.sortedByDescending { it.at }) {
            if (k.name == keep) { total += k.bytes; continue }
            if (now - k.at > maxAgeMs || total + k.bytes > maxBytes) out += k.name else total += k.bytes
        }
        return out
    }

    /** Deletes what [toDelete] says; returns how many went. */
    fun prune(store: TalkAudioStore, now: Long, keep: String? = null): Int {
        val gone = toDelete(store.list(), now, keep)
        gone.forEach { store.delete(it) }
        return gone.size
    }
}
