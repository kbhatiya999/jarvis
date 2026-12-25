package com.kbhatiya999.jarvis.domain

/** T109 Rules first: which shape typed words open. Anything no rule knows goes to the normal talk, so nothing is lost. */
object FreeWords {
    enum class MusicAction { PLAY, PAUSE, RESUME, NEXT, STOP, RELAX, MOTIVATE }

    sealed interface Want {
        data object Swamped : Want
        data object FillScreen : Want
        data class Music(val action: MusicAction) : Want
        data class Recall(val topic: String) : Want
        data class Remind(val raw: String, val body: String) : Want
        data class Keep(val words: String) : Want
        data class Talk(val words: String) : Want
    }

    private val recall = Regex("""^\s*what (?:did|have) i (?:say|said|tell you|told you)(?: about)?\s+(.+?)\s*\??\s*$""", RegexOption.IGNORE_CASE)
    private val remind = Regex("""^\s*(?:please\s+)?(?:remind\s+me|set\s+(?:a\s+)?reminder)\s+(?:to\s+|for\s+|that\s+)?(.+?)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val remindAnywhere = Regex("""\b(?:remind\s+me|set\s+(?:a\s+)?reminder|need\s+a\s+reminder|want\s+a\s+reminder)\b""", RegexOption.IGNORE_CASE)
    private val keep = Regex("""^\s*(?:please )?(?:remember|don'?t forget|note)(?: that| to)?[:,]?\s+(.+?)\s*$""", RegexOption.IGNORE_CASE)
    private val swamped = Regex("""\b(?:i'?m|i am|feeling) (?:swamped|overwhelmed)\b|\btoo much (?:to do )?today\b""", RegexOption.IGNORE_CASE)
    private val fillScreen = Regex("""^\s*(?:please\s+)?(?:fill the screen|full\s*screen|show (?:me )?(?:the )?(?:fan|persona) screen)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val musicPause = Regex("""^\s*(?:please\s+)?pause (?:the\s+)?(?:music|song|songs|track)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val musicStop = Regex("""^\s*(?:please\s+)?stop (?:the\s+)?(?:music|song|songs|track)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val musicResume = Regex("""^\s*(?:please\s+)?(?:resume|unpause) (?:the\s+)?(?:music|song|songs|track)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val musicNext = Regex("""^\s*(?:please\s+)?(?:next|skip) (?:the\s+)?(?:song|track)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)
    private val musicPlay = Regex("""^\s*(?:please\s+)?play\s+(?:something\s+|some\s+|a\s+|the\s+)?(calm|relax(?:ing)?|soft|peaceful|motivat(?:ing|ion|e)|energetic|focus|upbeat|music|song|songs)(?:\s+(?:music|song|songs|track|tracks))?\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)

    fun of(said: String): Want {
        if (fillScreen.matches(said)) return Want.FillScreen
        if (musicPause.matches(said)) return Want.Music(MusicAction.PAUSE)
        if (musicStop.matches(said)) return Want.Music(MusicAction.STOP)
        if (musicResume.matches(said)) return Want.Music(MusicAction.RESUME)
        if (musicNext.matches(said)) return Want.Music(MusicAction.NEXT)
        musicPlay.find(said)?.let { m ->
            val word = m.groupValues[1].lowercase()
            val action = when {
                word in setOf("calm", "relax", "relaxing", "soft", "peaceful") -> MusicAction.RELAX
                word in setOf("motivate", "motivating", "motivation", "energetic", "focus", "upbeat") -> MusicAction.MOTIVATE
                else -> MusicAction.PLAY
            }
            return Want.Music(action)
        }
        recall.find(said)?.let { return Want.Recall(it.groupValues[1]) }
        if (swamped.containsMatchIn(said)) return Want.Swamped
        remind.find(said)?.let { return Want.Remind(said.trim(), it.groupValues[1].trim()) }
        keep.find(said)?.let { return Want.Keep(it.groupValues[1]) }
        return Want.Talk(said.trim())
    }

    /** W60: True when [text] asks for a reminder, reusing the existing remind wording rules. */
    fun asksForReminder(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return of(clean) is Want.Remind || remindAnywhere.containsMatchIn(clean)
    }
}
