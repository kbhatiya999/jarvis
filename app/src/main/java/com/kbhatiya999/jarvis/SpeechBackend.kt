package com.kbhatiya999.jarvis

import android.content.Context

/**
 * 111/1.11 Shared contract for streaming and one-shot speech backends ([DirectVoice] and
 * [MartinVoice]) so [Speaker] and [SpeakerAudio] route without duplicating branch logic.
 */
interface SpeechBackend {
    fun speak(
        context: Context,
        text: String,
        rate: Float = 1f,
        pitch: Float = 1f,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    )

    fun beginStream(context: Context)
    fun enqueue(delta: String)
    fun endStream()
    fun stop()
    fun busyMs(): Long
}

/**
 * Cuts complete sentences from [buf] at `.`, `!`, `?`, or newline, or at [maxChars] on a space
 * (falling back to a hard split at [maxChars] if there is no space). Mutates [buf] in place.
 */
internal fun extractReadySentences(buf: StringBuilder, maxChars: Int = 200): List<String> {
    val out = ArrayList<String>()
    while (buf.isNotEmpty()) {
        var cut = -1
        for (i in buf.indices) {
            val c = buf[i]
            if (c == '\n') {
                cut = i + 1
                break
            }
            if (c == '.' || c == '!' || c == '?') {
                if (i == buf.lastIndex || buf[i + 1].isWhitespace()) {
                    cut = i + 1
                    break
                }
            }
        }
        if (cut > maxChars || (cut == -1 && buf.length >= maxChars)) {
            val limit = minOf(buf.length, maxChars)
            val spaceIdx = (limit - 1 downTo 0).firstOrNull { buf[it].isWhitespace() } ?: -1
            cut = if (spaceIdx > 0) spaceIdx + 1 else limit
        }
        if (cut <= 0) break
        val piece = buf.substring(0, cut).trim()
        buf.delete(0, cut)
        if (piece.isNotEmpty()) out += piece
    }
    return out
}
