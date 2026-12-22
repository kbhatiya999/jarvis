package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.SpeechFromText

/**
 * 111/1.9, 111/1.11 Wraps [AndroidAudio] with [SpeechFromText] so live sessions speak through the
 * backend chosen by [Speaker.selectedBackend] ([DirectVoice] or [MartinVoice]) from
 * `outputTranscription` deltas.
 *
 * The decision is cached for the duration of each turn so toggling the setting mid-turn never
 * splits a sentence between Gemini's PCM audio and a local voice backend.
 */
class SpeakerAudio(
    private val inner: AndroidAudio,
) : AudioIO by inner, SpeechFromText {
    private val app = inner.context.applicationContext
    private val lock = Any()
    private var turnBackend: SpeechBackend? = null
    private var turnEvaluated = false
    private var streaming = false

    override val speaksFromText: Boolean
        get() = synchronized(lock) {
            resolveBackendLocked() != null
        }

    override fun play(pcm: ByteArray) {
        if (speaksFromText) return
        inner.play(pcm)
    }

    override fun speakText(delta: String) {
        if (delta.isEmpty()) return
        val backend: SpeechBackend
        val startStream: Boolean
        synchronized(lock) {
            backend = resolveBackendLocked() ?: return
            if (!streaming) {
                streaming = true
                startStream = true
            } else {
                startStream = false
            }
        }
        if (startStream) {
            backend.beginStream(app)
        }
        backend.enqueue(delta)
    }

    override fun endOfSpeech() {
        val backend = synchronized(lock) {
            val b = if (streaming) turnBackend else null
            turnBackend = null
            turnEvaluated = false
            streaming = false
            b
        }
        backend?.endStream()
    }

    override fun flush() {
        inner.flush()
        val backend = synchronized(lock) {
            val b = if (streaming) turnBackend else null
            turnBackend = null
            turnEvaluated = false
            streaming = false
            b
        }
        backend?.stop()
    }

    override fun remainingMs(): Long =
        maxOf(inner.remainingMs(), DirectVoice.busyMs(), MartinVoice.busyMs())

    override fun shutdown() {
        val backend = synchronized(lock) {
            val b = if (streaming) turnBackend else null
            turnBackend = null
            turnEvaluated = false
            streaming = false
            b
        }
        backend?.stop()
        inner.shutdown()
    }

    private fun resolveBackendLocked(): SpeechBackend? {
        if (!turnEvaluated) {
            turnBackend = Speaker.selectedBackend(app)
            turnEvaluated = true
        }
        return turnBackend
    }
}
