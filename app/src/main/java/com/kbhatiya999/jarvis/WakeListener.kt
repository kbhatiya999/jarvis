package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.JarvisLog
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Hears the one word "Jarvis" on the phone itself (Vosk, offline), from the shared mic. Nothing leaves the phone. It used to match three fixed phrases ("Jarvis wake up", "Jarvis
 * power down", "Jarvis"); now it is the name only, and what comes after it is the voice model's to understand ("stop", "that's enough", "go to sleep" all end the talk by
 * `end_conversation`). To save battery it decodes only while there's sound clearly above the background noise. Callbacks run on its own thread.
 */
class WakeListener(
    private val context: Context,
    /** "Jarvis" said on its own or before anything else: wakes Jarvis when it is idle, cuts it off when it is speaking. */
    private val onName: () -> Unit,
) {
    private val chunks = LinkedBlockingQueue<ByteArray>(200)
    private val mic: (ByteArray) -> Unit = { chunks.offer(it) }
    @Volatile private var running = false
    @Volatile private var loading = false
    /** True while the wake listener thread is alive and listening for its name. */
    val alive: Boolean get() = running
    /** True while the offline speech model and recognizer are loading before joining [MicHub]. */
    val isLoading: Boolean get() = running && loading
    private var thread: Thread? = null

    fun start() {
        if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing listens
        if (running) return
        running = true
        loading = true
        thread = Thread { run() }.apply { name = "jarvis-wake"; start() }
    }

    fun stop() {
        running = false
        loading = false
        MicHub.remove(mic)
        thread?.interrupt()
        thread = null
    }

    private fun run() {
        val model: Model
        val recognizer: Recognizer
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            model = Model(Models.dir(context).absolutePath)
        } catch (e: Throwable) {
            JarvisLog.w(TAG, "Cannot load the speech model", e)
            running = false
            loading = false
            PhoneAbilitiesController.noteModelLoadFailed(context, "could not open the file")
            return
        }
        // Word confidences in final results: the bare name must be heard clearly before it interrupts Jarvis.
        if (!running || AndroidPlatform.paymentOn(context)) {
            model.close()
            running = false
            loading = false
            return
        }
        recognizer = try {
            Recognizer(model, MicHub.RATE.toFloat(), GRAMMAR).apply { setWords(true) }
        } catch (e: Throwable) {
            JarvisLog.w(TAG, "Cannot start speech recognizer", e)
            model.close()
            running = false
            loading = false
            PhoneAbilitiesController.noteModelLoadFailed(context, "could not start the listener")
            return
        }
        if (!running || AndroidPlatform.paymentOn(context)) {
            recognizer.close()
            model.close()
            running = false
            loading = false
            return
        }
        PhoneAbilitiesController.clearModelLoadFailure(context)
        MicHub.add(mic, echoCancel = false)
        loading = false
        PhoneAbilitiesController.bump()
        val preRoll = ArrayDeque<ByteArray>()
        var preRollBytes = 0
        var lastSound = 0L
        var floor = MIN_SOUND_RMS / 2 // steady background noise (fan, traffic), learnt as it goes
        var decoding = false
        var fired = mutableSetOf<String>() // what this utterance already triggered
        try {
            while (running && !AndroidPlatform.payment) {
                val chunk = try { chunks.poll(500, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null } ?: continue
                val now = System.currentTimeMillis()
                val rms = MicHub.rms(chunk)
                // Sound clearly above the background. Steady noise raises the floor (slowly), so it doesn't keep
                // the decoder busy; speech comes in bursts and stands out.
                if (rms >= maxOf(MIN_SOUND_RMS, floor * ABOVE_FLOOR)) lastSound = now
                val seconds = chunk.size / (2.0 * MicHub.RATE)
                floor = if (rms < floor) floor + (rms - floor) * minOf(1.0, seconds * 3) else floor + (rms - floor) * seconds * 0.05
                if (now - lastSound > TAIL_MS) {
                    if (decoding) {
                        // Quiet again: finish this utterance and idle.
                        checkFinal(JSONObject(recognizer.finalResult), fired)
                        recognizer.reset()
                        fired = mutableSetOf()
                        decoding = false
                    }
                    preRoll.addLast(chunk)
                    preRollBytes += chunk.size
                    while (preRoll.size > 1 && preRollBytes - preRoll.first().size >= PRE_ROLL_BYTES) {
                        preRollBytes -= preRoll.removeFirst().size
                    }
                    continue
                }
                if (!decoding) {
                    decoding = true
                    while (preRoll.isNotEmpty()) preRoll.removeFirst().let { recognizer.acceptWaveForm(it, it.size) }
                    preRollBytes = 0
                }
                if (recognizer.acceptWaveForm(chunk, chunk.size)) {
                    checkFinal(JSONObject(recognizer.result), fired)
                    fired = mutableSetOf()
                } else if (check(JSONObject(recognizer.partialResult).optString("partial"), fired)) {
                    // A command fired: start fresh so it can't fire twice.
                    recognizer.reset()
                    fired = mutableSetOf()
                }
            }
        } finally {
            running = false
            loading = false
            MicHub.remove(mic)
            recognizer.close()
            model.close()
            PhoneAbilitiesController.bump()
        }
    }

    /** The early guess never fires anything: the bare name waits for the finished result and a high confidence ([checkFinal]). */
    @Suppress("UNUSED_PARAMETER")
    private fun check(text: String, fired: MutableSet<String>): Boolean = false

    /**
     * A finished result. Commands as in [check]; the bare name only interrupts when the engine is sure of it.
     * With a four-phrase vocabulary early guesses lean towards "jarvis" for anything similar, including Jarvis's
     * own voice leaking past echo cancellation, so the name needs a finished result and a high confidence.
     */
    private fun checkFinal(result: JSONObject, fired: MutableSet<String>) {
        val text = result.optString("text")
        if (check(text, fired)) return
        if (" jarvis " !in normalize(text) || "name" in fired) return
        val words = result.optJSONArray("result")
        val conf = (0 until (words?.length() ?: 0)).map { words!!.getJSONObject(it) }
            .filter { it.optString("word") == "jarvis" }.maxOfOrNull { it.optDouble("conf", 0.0) } ?: 0.0
        if (conf >= NAME_MIN_CONF) {
            fired += "name"
            JarvisLog.i(TAG, "heard: Jarvis (confidence ${String.format(java.util.Locale.US, "%.2f", conf)})")
            onName()
        } else {
            JarvisLog.i(TAG, "ignored an unclear \"Jarvis\" (confidence ${String.format(java.util.Locale.US, "%.2f", conf)}, needs $NAME_MIN_CONF)")
        }
    }

    private fun normalize(text: String) = " ${text.replace("[unk]", " ").trim().replace(Regex("\\s+"), " ")} "

    /** The offline speech model (Vosk small English, about 40 MB), downloaded once when the feature is turned on. */
    object Models {
        private const val URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

        fun dir(context: Context) = File(context.filesDir, "vosk-en")
        fun ready(context: Context) = File(dir(context), ".complete").exists()

        /** Blocking; call off the main thread. [progress] gets 0..1. Returns an error or null. */
        fun download(context: Context, progress: (Float) -> Unit): String? {
            val dir = dir(context)
            val tmp = File(context.filesDir, "vosk-en.tmp")
            return try {
                tmp.deleteRecursively()
                tmp.mkdirs()
                val response = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                    .newCall(Request.Builder().url(URL).build()).execute()
                response.use { r ->
                    if (!r.isSuccessful) return "Download failed (${r.code})."
                    val body = r.body ?: return "Download failed (empty)."
                    val total = body.contentLength().takeIf { it > 0 } ?: 41_205_931L
                    val counting = object : java.io.FilterInputStream(body.byteStream()) {
                        var read = 0L
                        override fun read(b: ByteArray, off: Int, len: Int): Int =
                            super.read(b, off, len).also { if (it > 0) { read += it; progress((read.toFloat() / total).coerceAtMost(1f)) } }
                    }
                    ZipInputStream(counting).use { zip ->
                        while (true) {
                            val e = zip.nextEntry ?: break
                            // Drop the top folder ("vosk-model-small-en-us-0.15/...").
                            val rel = e.name.substringAfter('/', "")
                            if (rel.isEmpty() || rel.contains("..")) continue
                            val out = File(tmp, rel)
                            if (e.isDirectory) out.mkdirs()
                            else { out.parentFile?.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                        }
                    }
                }
                File(tmp, ".complete").writeText("vosk-model-small-en-us-0.15")
                dir.deleteRecursively()
                if (!tmp.renameTo(dir)) return "Could not save the speech model."
                null
            } catch (e: Exception) {
                JarvisLog.w(TAG, "Model download failed", e)
                "Download failed: ${e.message ?: e}"
            } finally {
                tmp.deleteRecursively()
            }
        }
    }

    private companion object {
        const val TAG = "Wake"
        // Only these can be recognised; everything else comes out as [unk].
        const val GRAMMAR = """["jarvis", "[unk]"]"""
        /** How sure the engine must be of a bare "Jarvis" before it interrupts (0..1); tune from logged values. */
        const val NAME_MIN_CONF = 0.85
        const val MIN_SOUND_RMS = 150.0 // a quiet room is well below this
        const val ABOVE_FLOOR = 2.5 // how far above the background noise counts as sound
        const val TAIL_MS = 1_200L // keep decoding this long after the last sound
        const val PRE_ROLL_BYTES = 16_000 // 0.5 s before the sound, so the start of "Jarvis" isn't lost
    }
}
