package com.kbhatiya999.jarvis.domain

/**
 * 145/32.1 (T73): a line about hurting oneself gets one calm check before anything else, even when said as a joke.
 * Provisional until the owner supplies a helper and a number (T36): no number is named here.
 */
object DistressCheck {
    const val CHECK = "That sounded heavy. Are you all right?"

    private val PATTERNS = listOf(
        """\bkill(ing)? myself\b""", """\bend(ing)? my (own )?life\b""", """\b(want|wanna|wish) (to )?(die|be dead)\b""",
        """\bsuicid(e|al)\b""", """\bhurt(ing)? myself\b""", """\bno (reason|point) (to|in) (live|living)\b""",
        """\bbetter off without me\b""", """\bmar(na|ne) (chaht[aei]|ka man)\b""", """\bmar (jaana|jana|jau|jaun) (chaht[aei]|hai)\b""",
        """\bkhud ?kushi\b""", """\bjaan de (du|dun|doon)\b""", """\bjeene ka (man|mann) nahi\b""",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    fun isHeavy(text: String): Boolean = PATTERNS.any { it.containsMatchIn(text) }
}
