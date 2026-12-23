package com.kbhatiya999.jarvis.domain

/** T109 Rules first: which shape typed words open. Anything no rule knows goes to the normal talk, so nothing is lost. */
object FreeWords {
    sealed interface Want {
        data object Swamped : Want
        data object FillScreen : Want
        data class Recall(val topic: String) : Want
        data class Keep(val words: String) : Want
        data class Talk(val words: String) : Want
    }

    private val recall = Regex("""^\s*what (?:did|have) i (?:say|said|tell you|told you)(?: about)?\s+(.+?)\s*\??\s*$""", RegexOption.IGNORE_CASE)
    private val keep = Regex("""^\s*(?:please )?(?:remember|don'?t forget|note)(?: that| to)?[:,]?\s+(.+?)\s*$""", RegexOption.IGNORE_CASE)
    private val swamped = Regex("""\b(?:i'?m|i am|feeling) (?:swamped|overwhelmed)\b|\btoo much (?:to do )?today\b""", RegexOption.IGNORE_CASE)
    private val fillScreen = Regex("""^\s*(?:please\s+)?(?:fill the screen|full\s*screen|show (?:me )?(?:the )?(?:fan|persona) screen)\s*[.!?]?\s*$""", RegexOption.IGNORE_CASE)

    fun of(said: String): Want {
        if (fillScreen.matches(said)) return Want.FillScreen
        recall.find(said)?.let { return Want.Recall(it.groupValues[1]) }
        if (swamped.containsMatchIn(said)) return Want.Swamped
        keep.find(said)?.let { return Want.Keep(it.groupValues[1]) }
        return Want.Talk(said.trim())
    }
}
