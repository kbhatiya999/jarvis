package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.SpeechFromText

/**
 * 111/1.9 Wraps [AndroidAudio] with [SpeechFromText] so live sessions speak through [MartinVoice]
 * (from `outputTranscription` deltas) when the Martin James voice is enabled and its files exist.
 *
 * The decision is cached for the duration of each turn so toggling the setting mid-turn never
 * splits a sentence between Gemini's PCM audio and the on-device voice converter.
 */
class SpeakerAudio(
    private val inner: AndroidAudio,
) : AudioIO by inner, SpeechFromText {
    private val app = inner.context.applicationContext
    private val lock = Any()
    private var turnUsesMartin: Boolean? = null
    private var streaming = false

    override val speaksFromText: Boolean
        get() = synchronized(lock) {
            turnUsesMartin ?: Speaker.usesConvertedVoice(app).also { turnUsesMartin = it }
        }

    override fun play(pcm: ByteArray) {
        if (speaksFromText) return
        inner.play(pcm)
    }

    override fun speakText(delta: String) {
        if (delta.isEmpty()) return
        val startStream: Boolean
        synchronized(lock) {
            val use = turnUsesMartin ?: Speaker.usesConvertedVoice(app).also { turnUsesMartin = it }
            if (!use) return
            if (!streaming) {
                streaming = true
                startStream = true
            } else {
                startStream = false
            }
        }
        if (startStream) {
            MartinVoice.beginStream(app)
        }
        MartinVoice.enqueue(delta)
    }

    override fun endOfSpeech() {
        val finishStream = synchronized(lock) {
            turnUsesMartin = null
            if (streaming) {
                streaming = false
                true
            } else {
                false
            }
        }
        if (finishStream) {
            MartinVoice.endStream()
        }
    }

    override fun flush() {
        inner.flush()
        val stopMartin = synchronized(lock) {
            turnUsesMartin = null
            if (streaming) {
                streaming = false
                true
            } else {
                false
            }
        }
        if (stopMartin) {
            MartinVoice.stop()
        }
    }

    override fun remainingMs(): Long =
        maxOf(inner.remainingMs(), MartinVoice.busyMs())

    override fun shutdown() {
        val stopMartin = synchronized(lock) {
            turnUsesMartin = null
            if (streaming) {
                streaming = false
                true
            } else {
                false
            }
        }
        if (stopMartin) {
            MartinVoice.stop()
        }
        inner.shutdown()
    }
}
