package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import com.kbhatiya999.jarvis.core.JarvisLog

/**
 * 13/6.3 "Speak for me": says the person's request aloud so that Gemini Live, listening on the
 * microphone, hears it. Jarvis's "Jarvis" listener is held meanwhile (via [Speaker] calling
 * [ActiveModeService.holdListener]) so the request cannot wake Jarvis. [done] runs once on the
 * main thread: true when it was spoken to the end, with a short note (characters, or why not).
 * Whether Gemini Live takes a phone's own speaker as the person's voice is the experiment.
 */
object SpeakForMe {
    private const val TIMEOUT_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())

    fun speak(context: Context, text: String, done: (Boolean, String) -> Unit) {
        if (text.isBlank()) { done(false, "nothing to say"); return }
        var finished = false
        fun end(ok: Boolean, note: String) = main.post {
            if (finished) return@post
            finished = true
            JarvisLog.i("GeminiSpeak", "${if (ok) "spoke" else "did not speak"}: $note")
            done(ok, note)
        }
        Speaker.say(
            context = context,
            text = text,
            utteranceId = "gemini-speak",
            usage = AudioAttributes.USAGE_MEDIA,
            timeoutMs = TIMEOUT_MS,
            holdListener = true,
        ) { ok, note -> end(ok, note) }
    }
}
