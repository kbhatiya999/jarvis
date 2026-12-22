package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kbhatiya999.jarvis.core.JarvisLog

/**
 * 13/6.3 "Speak for me": says the person's request aloud through the phone's own voice (system TextToSpeech) so that Gemini Live, listening on the microphone, hears it. Jarvis's "Jarvis" listener is held
 * meanwhile (ActiveModeService.holdListener) so the request cannot wake Jarvis. [done] runs once on the main thread: true when it was spoken to the end, with a short note (characters, or why not).
 * Whether Gemini Live takes a phone's own speaker as the person's voice is the experiment.
 */
object SpeakForMe {
    private var tts: TextToSpeech? = null
    private val main = Handler(Looper.getMainLooper())

    fun speak(context: Context, text: String, done: (Boolean, String) -> Unit) {
        if (text.isBlank()) { done(false, "nothing to say"); return }
        var finished = false
        var usedMartin = false
        fun end(ok: Boolean, note: String) = main.post {
            if (finished) return@post
            finished = true
            if (usedMartin && !ok) MartinVoice.stop()
            ActiveModeService.holdListener(false)
            tts?.shutdown(); tts = null
            JarvisLog.i("GeminiSpeak", "${if (ok) "spoke" else "did not speak"}: $note")
            done(ok, note)
        }
        ActiveModeService.holdListener(true)
        if (MartinVoice.enabled(context) && RvcEngine.available(context)) {
            usedMartin = true
            MartinVoice.speak(context, text) { ok, note -> end(ok, note) }
            main.postDelayed({ end(false, "it took too long") }, 60_000L)
            return
        }
        tts?.shutdown()
        tts = TextToSpeech(context.applicationContext) { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) { end(false, "the phone's voice did not start"); return@TextToSpeech }
            t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = end(true, "${text.length} characters").let {}
                @Deprecated("old API") override fun onError(id: String?) = end(false, "the phone's voice failed").let {}
                override fun onError(id: String?, code: Int) = end(false, "the phone's voice failed ($code)").let {}
            })
            if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "gemini-speak") != TextToSpeech.SUCCESS) end(false, "the phone's voice refused the text")
        }
        main.postDelayed({ end(false, "it took too long") }, 60_000L)
    }
}
