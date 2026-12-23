package com.kbhatiya999.jarvis.core.persona.pack

/**
 * T122 Minimal WebVTT (.vtt) cue parser (pure KMP) for clip and sound captions.
 * Handles optional WEBVTT header, cue IDs, `HH:MM:SS.mmm --> HH:MM:SS.mmm` and `MM:SS.mmm --> MM:SS.mmm`.
 */
object WebVtt {
    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    fun parse(content: String): List<Cue> {
        val out = mutableListOf<Cue>()
        val lines = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n").lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty() || line.startsWith("WEBVTT") || line.startsWith("NOTE")) {
                i++
                continue
            }
            val arrow = line.indexOf("-->")
            if (arrow < 0) {
                // Skip cue identifier line or unknown header line
                i++
                continue
            }
            val startMs = parseTime(line.substring(0, arrow).trim())
            val endPart = line.substring(arrow + 3).trim().substringBefore(' ')
            val endMs = parseTime(endPart)
            i++
            val textLines = mutableListOf<String>()
            while (i < lines.size && lines[i].isNotBlank()) {
                textLines += lines[i].trim()
                i++
            }
            val text = textLines.joinToString("\n").trim()
            if (startMs != null && endMs != null && endMs >= startMs && text.isNotEmpty()) {
                out += Cue(startMs, endMs, text)
            }
        }
        return out
    }

    fun activeAt(cues: List<Cue>, positionMs: Long): String? =
        cues.firstOrNull { positionMs in it.startMs..it.endMs }?.text

    private fun parseTime(raw: String): Long? {
        val parts = raw.split(':')
        return try {
            when (parts.size) {
                2 -> {
                    val m = parts[0].toLong()
                    val sm = parts[1].split('.')
                    val s = sm[0].toLong()
                    val ms = sm.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLong() ?: 0L
                    (m * 60 + s) * 1000 + ms
                }
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val sm = parts[2].split('.')
                    val s = sm[0].toLong()
                    val ms = sm.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLong() ?: 0L
                    ((h * 60 + m) * 60 + s) * 1000 + ms
                }
                else -> null
            }
        } catch (_: NumberFormatException) {
            null
        }
    }
}
