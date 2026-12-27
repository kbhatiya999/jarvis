package com.kbhatiya999.jarvis

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.local.KeptWordsStore
import com.kbhatiya999.jarvis.domain.CoachTurn
import com.kbhatiya999.jarvis.domain.KeptWord
import com.kbhatiya999.jarvis.domain.KeptWords
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.UUID

/**
 * 148/1.1 Android side of the kept sentences: one lock around [KeptWordsStore] and the private recordings under `filesDir/kept-words/`.
 * Neither the words nor the audio are ever logged.
 */
object KeptWordsBox {
    private const val DIR = "kept-words"
    private val lock = Any()
    private var player: MediaPlayer? = null

    /** Bumped on every change so "To sort" redraws. */
    var revision by mutableIntStateOf(0)
        private set

    fun newId(): String = "${KeptWords.ID_PREFIX}${UUID.randomUUID()}"

    private fun store(context: Context) = KeptWordsStore(AndroidPlatform.filesOnly(context))

    private fun recordingFile(context: Context, name: String) = File(File(context.applicationContext.filesDir, DIR), name)

    fun get(context: Context, id: String): KeptWord? = synchronized(lock) { store(context).all().firstOrNull { it.id == id } }

    /** Saves [text] and, when given, the 16 kHz mono 16-bit [pcm] as a recording. Null when neither could be kept. */
    fun keep(context: Context, id: String, text: String, about: String?, pcm: ByteArray? = null, thing: String? = null): KeptWord? {
        val saved = synchronized(lock) {
            val recording = pcm?.takeIf { it.isNotEmpty() }?.let { writeWav(context, id.substringAfter(':') + ".wav", it) }
            val clean = text.trim()
            if (clean.isEmpty() && recording == null) return@synchronized null
            val s = store(context)
            val before = s.all().firstOrNull { it.id == id }
            val word = KeptWord(id, before?.atMs ?: System.currentTimeMillis(), clean, recording ?: before?.recording, about, thing = thing ?: before?.thing)
            word.takeIf { s.keep(it) }
        }
        if (saved != null) changed() else JarvisLog.w(CoachTurn.LOG_TAG, "could not keep said words")
        return saved
    }

    /** 148/2.1 The sentences to show on the card about [thing], oldest first. */
    fun onThing(context: Context, thing: String): List<KeptWord> {
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return synchronized(lock) { KeptWords.onThing(store(context).all(), thing, today) }
    }

    /** 148/2.1 A reminder moved to a new id keeps its sentences on its card. */
    fun follow(context: Context, from: String, to: String) {
        if (from == to) return
        val moved = synchronized(lock) {
            val s = store(context)
            s.all().filter { it.thing == from }.onEach { s.keep(it.copy(thing = to)) }.isNotEmpty()
        }
        if (moved) changed()
    }

    /** After "Add to inbox": the recording is kept until the person bins it. */
    fun markSent(context: Context, id: String) {
        val done = synchronized(lock) {
            val s = store(context)
            s.all().firstOrNull { it.id == id }?.let { s.keep(it.copy(sent = true)) } == true
        }
        if (done) changed()
    }

    fun remove(context: Context, id: String) {
        val gone = synchronized(lock) {
            store(context).remove(id)?.also { w -> w.recording?.let { recordingFile(context, it).delete() } }
        }
        if (gone != null) changed()
    }

    /** Plays a kept recording; false when there is none to play. */
    fun play(context: Context, id: String): Boolean {
        val name = get(context, id)?.recording ?: return false
        val file = recordingFile(context, name).takeIf { it.exists() } ?: return false
        return runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                start()
            }
            true
        }.getOrDefault(false)
    }

    private fun writeWav(context: Context, name: String, pcm: ByteArray): String? = runCatching {
        val file = recordingFile(context, name)
        file.parentFile?.mkdirs()
        val rate = MicHub.RATE
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(rate)
            putInt(rate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcm.size)
        }.array()
        file.outputStream().use { it.write(header); it.write(pcm) }
        name
    }.getOrNull()

    private fun changed() {
        if (Looper.myLooper() == Looper.getMainLooper()) revision++ else Handler(Looper.getMainLooper()).post { revision++ }
    }
}
