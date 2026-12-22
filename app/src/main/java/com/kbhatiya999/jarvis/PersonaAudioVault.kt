package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.speech.tts.TextToSpeech
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.PersonaAudioSpec
import java.io.File

/**
 * Plan 75 (#32): Persona Audio Vault:
 * 1) SAF local audio folder (`.mp3`, `.ogg`, `.wav`, `.m4a`) with optional `startMs`/`endMs` trim playback.
 * 2) On-device Android `TextToSpeech` tuned with plugin `ttsRate` & `ttsPitch` (e.g. `1.05x` / `1.06x` for `mj`).
 */
object PersonaAudioVault {
    private const val TAG = "PersonaAudio"
    private const val MAX_LOCAL_CLIPS = 10
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var stopRunnable: Runnable? = null
    private var tts: TextToSpeech? = null
    private var martinActive = false
    private var clipIndex = 0

    data class AudioClip(
        val label: String,
        val tier: String,
        val file: File? = null,
        val contentUri: Uri? = null,
    )

    fun listClips(context: Context, pluginId: String, localTreeUri: String?): List<AudioClip> {
        val out = ArrayList<AudioClip>()
        if (!localTreeUri.isNullOrBlank()) {
            out += scanLocalAudio(context, localTreeUri)
        }
        return out
    }

    fun playNextOrSpeak(
        context: Context,
        pluginId: String,
        spec: PersonaAudioSpec?,
        localTreeUri: String?,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        onStatus: (String) -> Unit,
    ) {
        stopPlayback()
        val clips = listClips(context, pluginId, localTreeUri)
        if (clips.isNotEmpty()) {
            val clip = clips[clipIndex % clips.size]
            clipIndex++
            if (playClip(context, clip, trimStartMs, trimEndMs, onStatus)) return
        }
        speakCatchphrase(context, spec, onStatus)
    }

    fun speakCatchphrase(
        context: Context,
        spec: PersonaAudioSpec?,
        onStatus: (String) -> Unit,
    ) {
        val phrase = spec?.sampleCatchphrases?.takeIf { it.isNotEmpty() }?.let {
            it[clipIndex++ % it.size]
        } ?: "Stay focused on the craft."
        val rate = spec?.ttsRate ?: 1.0f
        val pitch = spec?.ttsPitch ?: 1.0f
        speakTts(context, phrase, rate, pitch, onStatus)
    }

    private fun playClip(
        context: Context,
        clip: AudioClip,
        trimStartMs: Long,
        trimEndMs: Long,
        onStatus: (String) -> Unit,
    ): Boolean = try {
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            if (clip.contentUri != null) setDataSource(context, clip.contentUri)
            else if (clip.file != null) setDataSource(clip.file.absolutePath)
            else return false
            prepare()
            val safeStart = trimStartMs.coerceIn(0L, maxOf(0, duration - 300).toLong()).toInt()
            if (safeStart > 0) seekTo(safeStart)
            start()
        }
        player = mp
        mp.setOnCompletionListener {
            if (player === mp) stopPlayback()
        }
        if (trimEndMs > trimStartMs) {
            val lenMs = (trimEndMs - trimStartMs).coerceIn(300L, 120_000L)
            val r = Runnable { if (player === mp) stopPlayback() }
            stopRunnable = r
            main.postDelayed(r, lenMs)
        }
        onStatus("Playing (${clip.tier}): ${clip.label}")
        true
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Audio clip playback failed (${clip.label}): ${e.message}")
        stopPlayback()
        false
    }

    private fun speakTts(context: Context, text: String, rate: Float, pitch: Float, onStatus: (String) -> Unit) {
        if (MartinVoice.enabled(context) && RvcEngine.available(context)) {
            martinActive = true
            onStatus("Martin James voice: \"$text\"")
            MartinVoice.speak(context, text) { ok, note ->
                martinActive = false
                onStatus(if (ok) "Martin James voice: \"$text\"" else "Martin James voice fallback ($note): \"$text\"")
            }
            return
        }
        tts?.shutdown()
        tts = TextToSpeech(context.applicationContext) { status ->
            val engine = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                onStatus("TTS unavailable on this device.")
                return@TextToSpeech
            }
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "persona-audio")
            onStatus("TTS (${rate}x / ${pitch}x): \"$text\"")
        }
    }

    fun stopPlayback() {
        stopRunnable?.let { main.removeCallbacks(it) }
        stopRunnable = null
        player?.let {
            try { it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        player = null
        if (martinActive) {
            martinActive = false
            MartinVoice.stop()
        }
    }

    private fun scanLocalAudio(context: Context, treeUriStr: String): List<AudioClip> = try {
        val treeUri = Uri.parse(treeUriStr)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = ArrayList<AudioClip>()
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { c ->
            while (c.moveToNext() && out.size < MAX_LOCAL_CLIPS * 2) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: id
                val mime = c.getString(2).orEmpty().lowercase()
                val ext = name.substringAfterLast('.', "").lowercase()
                if (mime.startsWith("audio/") || ext in setOf("mp3", "ogg", "wav", "m4a")) {
                    out += AudioClip(
                        label = name,
                        tier = "SAF folder",
                        contentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                    )
                }
            }
        }
        out
    } catch (e: Exception) {
        JarvisLog.w(TAG, "SAF audio scan skipped: ${e.message}")
        emptyList()
    }
}
