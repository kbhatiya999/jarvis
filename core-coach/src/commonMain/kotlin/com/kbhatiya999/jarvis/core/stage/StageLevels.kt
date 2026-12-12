package com.kbhatiya999.jarvis.core.stage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

/**
 * 76/6.2 How loud the mic and the coach's voice are, 0..1, for the stage to follow. Computed from the PCM the app already owns (the mic recording and the audio it plays), so it needs no
 * permission and no `Visualizer`. Audio of another app (the Gemini app after a hand-over) is not seen.
 */
object StageLevels {
    private val inputFlow = MutableStateFlow(0f)
    private val outputFlow = MutableStateFlow(0f)
    val input: StateFlow<Float> = inputFlow
    val output: StateFlow<Float> = outputFlow

    /** Called with each chunk of 16-bit little-endian mono PCM recorded from the mic. */
    fun feedInput(pcm: ByteArray) { inputFlow.value = smooth(inputFlow.value, rms(pcm)) }

    /** Called with each chunk of 16-bit little-endian mono PCM about to be played. */
    fun feedOutput(pcm: ByteArray) { outputFlow.value = smooth(outputFlow.value, rms(pcm)) }

    /** Silence: the levels fall back to 0 (called when recording or playback stops). */
    fun silence() { inputFlow.value = 0f; outputFlow.value = 0f }

    /** Loudness of a chunk, 0..1 (RMS of the samples over full scale; speech sits around 0.05 to 0.3). */
    fun rms(pcm: ByteArray): Float {
        val n = pcm.size / 2
        if (n == 0) return 0f
        var sum = 0.0
        for (i in 0 until n) {
            val v = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toInt()
            sum += v.toDouble() * v
        }
        return (sqrt(sum / n) / 32768.0).toFloat().coerceIn(0f, 1f)
    }

    /** A fast rise and a slow fall, so the picture follows a voice without flicker. */
    fun smooth(previous: Float, now: Float, attack: Float = 0.6f, release: Float = 0.15f): Float {
        val a = if (now > previous) attack else release
        return (previous + (now - previous) * a).coerceIn(0f, 1f)
    }
}
