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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Plan 75 (#32): 3-Tier Persona Audio Vault:
 * 1) Tier 1: Zero-login Internet Archive (`advancedsearch.php`) + Wikimedia Commons (`filetype:audio`) clips cached locally.
 * 2) Tier 2: SAF local audio folder (`.mp3`, `.ogg`, `.wav`, `.m4a`) with optional `startMs`/`endMs` trim playback.
 * 3) Tier 3: On-device Android `TextToSpeech` tuned with plugin `ttsRate` & `ttsPitch` (e.g. `1.05x` / `1.06x` for `mj`).
 */
object PersonaAudioVault {
    private const val TAG = "PersonaAudio"
    private const val USER_AGENT = "JarvisAndroidApp/1.0 (https://github.com/kbhatiya999/jarvis)"
    private const val MAX_CACHED_CLIPS = 10

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var stopRunnable: Runnable? = null
    private var tts: TextToSpeech? = null
    private var clipIndex = 0

    data class AudioClip(
        val label: String,
        val tier: String,
        val file: File? = null,
        val contentUri: Uri? = null,
    )

    private fun cacheDir(context: Context, pluginId: String): File =
        File(context.cacheDir, "persona_audio/${pluginId.lowercase()}").apply { mkdirs() }

    fun listClips(context: Context, pluginId: String, localTreeUri: String?): List<AudioClip> {
        val out = ArrayList<AudioClip>()
        if (!localTreeUri.isNullOrBlank()) {
            out += scanLocalAudio(context, localTreeUri)
        }
        val cached = cacheDir(context, pluginId).listFiles { f ->
            f.isFile && f.length() > 512L && f.extension.lowercase() in setOf("mp3", "ogg", "wav", "m4a")
        }?.sortedBy { it.name }.orEmpty()
        for (f in cached) {
            out += AudioClip(label = f.nameWithoutExtension.replace('_', ' '), tier = "Vault cache", file = f)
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
    }

    suspend fun fetchRemoteClips(context: Context, pluginId: String, spec: PersonaAudioSpec): String = withContext(Dispatchers.IO) {
        val dir = cacheDir(context, pluginId)
        var downloaded = 0
        // 1. Internet Archive zero-login search + metadata lookup
        spec.archiveQuery?.takeIf { it.isNotBlank() }?.let { query ->
            downloaded += fetchFromArchive(query, dir)
        }
        // 2. Wikimedia Commons audio search fallback/supplement
        if (downloaded < 4) {
            spec.wikimediaAudioQuery?.takeIf { it.isNotBlank() }?.let { query ->
                downloaded += fetchFromWikimedia(query, dir, remaining = 4 - downloaded)
            }
        }
        val total = dir.listFiles()?.count { it.isFile && it.length() > 512L } ?: 0
        if (downloaded > 0) "Cached $downloaded remote audio clip(s) ($total in vault)."
        else if (total > 0) "Vault keeps $total cached clip(s) ready offline."
        else "No remote clips downloaded right now; TTS fallback (${spec.ttsRate}x / ${spec.ttsPitch}x) & SAF folder ready."
    }

    private fun fetchFromArchive(query: String, dir: File): Int = try {
        val q = URLEncoder.encode("$query AND mediatype:audio", "UTF-8")
        val searchUrl = "https://archive.org/advancedsearch.php?q=$q&fl[]=identifier&rows=5&output=json"
        val body = client.newCall(Request.Builder().url(searchUrl).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return 0
            r.body?.string().orEmpty()
        }
        val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return 0
        var saved = 0
        for (i in 0 until docs.length()) {
            if (saved >= 3) break
            val id = docs.optJSONObject(i)?.optString("identifier")?.takeIf { it.isNotBlank() } ?: continue
            val metaUrl = "https://archive.org/metadata/$id/files"
            val metaBody = client.newCall(Request.Builder().url(metaUrl).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.string().orEmpty()
            }
            if (metaBody.isBlank()) continue
            val files = JSONObject(metaBody).optJSONArray("result") ?: continue
            for (j in 0 until files.length()) {
                val fObj = files.optJSONObject(j) ?: continue
                val name = fObj.optString("name")
                val size = fObj.optString("size").toLongOrNull() ?: 0L
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in setOf("mp3", "ogg") || size !in 4_096L..(2_500_000L)) continue
                val safeName = "ia_${id.take(18)}_${name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_").take(20)}.$ext"
                val out = File(dir, safeName)
                if (out.exists() && out.length() > 1024L) { saved++; break }
                val dlUrl = "https://archive.org/download/$id/${URLEncoder.encode(name, "UTF-8").replace("+", "%20")}"
                if (downloadSmallAudio(dlUrl, out)) { saved++; break }
            }
        }
        saved
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Archive audio search skipped: ${e.message}")
        0
    }

    private fun fetchFromWikimedia(query: String, dir: File, remaining: Int): Int = try {
        val enc = URLEncoder.encode(query.replace('+', ' ').trim(), "UTF-8")
        val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
            "&gsrsearch=$enc&gsrnamespace=6&gsrlimit=6&prop=imageinfo&iiprop=url|mime|size&format=json"
        val body = client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return 0
            r.body?.string().orEmpty()
        }
        val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return 0
        var saved = 0
        val keys = pages.keys()
        while (keys.hasNext() && saved < remaining) {
            val p = pages.optJSONObject(keys.next()) ?: continue
            val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val size = info.optLong("size", 0L)
            val dlUrl = info.optString("url")
            val ext = dlUrl.substringAfterLast('.', "").substringBefore('?').lowercase()
            if (dlUrl.isBlank() || ext !in setOf("mp3", "ogg", "wav") || size > 2_500_000L) continue
            val safe = "wm_${p.optString("title").removePrefix("File:").substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_").take(24)}.$ext"
            val out = File(dir, safe)
            if (out.exists() && out.length() > 1024L) { saved++; continue }
            if (downloadSmallAudio(dlUrl, out)) saved++
        }
        saved
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Wikimedia audio search skipped: ${e.message}")
        0
    }

    private fun downloadSmallAudio(url: String, out: File): Boolean = try {
        client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return false
            val bytes = r.body?.bytes() ?: return false
            if (bytes.size in 2048..(2_500_000)) {
                out.writeBytes(bytes)
                true
            } else false
        }
    } catch (_: Exception) {
        false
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
            while (c.moveToNext() && out.size < MAX_CACHED_CLIPS * 2) {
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
