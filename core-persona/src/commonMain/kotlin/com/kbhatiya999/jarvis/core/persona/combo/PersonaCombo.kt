package com.kbhatiya999.jarvis.core.persona.combo

/**
 * 112/1.1 One moment of the persona, built only from what is stored. The three kinds are interchangeable.
 * [M] is whatever the platform uses for a media file; this is pure.
 */
sealed interface PersonaCombo<out M> {
    /** A video with its own sound. */
    data class Video<M>(val video: M) : PersonaCombo<M>

    /** A picture (still or animated) with a recording. */
    data class PictureAudio<M>(val picture: M, val audio: M) : PersonaCombo<M>

    /** A picture (still or animated) with a line of text, spoken by the persona's voice. */
    data class PictureLine<M>(val picture: M, val line: String) : PersonaCombo<M>
}

object PersonaCombos {
    /** Every combo the assets allow, one of each kind in turn, so the kinds alternate. */
    fun <M> of(videos: List<M>, pictures: List<M>, audios: List<M>, lines: List<String>): List<PersonaCombo<M>> {
        val withAudio = if (pictures.isEmpty()) emptyList() else audios.mapIndexed { i, a -> PersonaCombo.PictureAudio(pictures[i % pictures.size], a) }
        val withLine = if (pictures.isEmpty()) emptyList() else lines.mapIndexed { i, l -> PersonaCombo.PictureLine(pictures[i % pictures.size], l) }
        val kinds: List<List<PersonaCombo<M>>> = listOf(withAudio, videos.map { PersonaCombo.Video(it) }, withLine)
        val longest = kinds.maxOf { it.size }
        return (0 until longest).flatMap { i -> kinds.mapNotNull { it.getOrNull(i) } }
    }

    /** The next one by turn. Rules about what plays when come later. */
    fun <M> pick(combos: List<PersonaCombo<M>>, turn: Int): PersonaCombo<M>? = if (combos.isEmpty()) null else combos[turn.mod(combos.size)]
}
