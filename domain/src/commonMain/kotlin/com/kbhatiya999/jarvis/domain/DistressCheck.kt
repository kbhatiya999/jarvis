package com.kbhatiya999.jarvis.domain

/** 148/1.1 What kind of danger the words speak of: each gets its own wording and first button. */
enum class HelpKind { SELF_HARM, MEDICAL, ABUSE }

/**
 * 145/32.1 (T73), 145/40.116, 148/1.1: detects the person's own words expressing self-harm, a medical emergency
 * or abuse, so the app stops before any network or model call and opens the offline heavy-moment screen.
 *
 * Notes:
 * - `\b` does not work for Devanagari characters or matras in Kotlin/JVM regex, so Devanagari
 *   patterns match directly without word-boundary anchors.
 * - Apostrophes match straight `'`, curly `’` (U+2019), or omitted forms (`['’]?`).
 * - `"can't go on"` requires end-of-clause or crisis-continuation wording so ordinary lines like
 *   `"I can't go on Friday"` or `"I can't go on the trip"` do not match.
 */
object DistressCheck {
    const val CHECK = HeavyMoment.MESSAGE

    private val SELF_HARM = patterns(
        // English
        """\bkill(ing)? myself\b""",
        """\bend(ing)? my (own )?life\b""",
        """\b(want|wanna|wish) (to )?(die|be dead)\b""",
        """\bsuicid(e|al)\b""",
        """\bhurt(ing)? myself\b""",
        """\bno (reason|point) (to|in) (live|living)\b""",
        """\bbetter off without me\b""",
        """\bself[\s-]+harm\b""",
        """\bcut myself\b""",
        """\bend it all\b""",
        """\bcan['’]?t go on(?:\s+(?:like this|anymore|any more|any longer|much longer|living|with this|feeling like this)\b|\s*(?:$|[,.;!?\n]))""",
        """\bdon['’]?t want to live\b""",
        // Hinglish (Latin)
        """\bmar(na|ne) (chaht[aei]|ka man)\b""",
        """\bmar (jaana|jana|jau|jaun) (chaht[aei]|hai)\b""",
        """\bkhud ?kushi\b""",
        """\bjaan de (du|dun|doon)\b""",
        """\bjeene ka (man|mann) nahi\b""",
        """\bjeena nahi chaht[aei]\b""",
        // Devanagari (no \b: word boundaries do not work reliably for Devanagari)
        """मर(ना|ने)\s*(चाहत[ाीे]|का\s*मन)""",
        """मर\s*(जाना|जाऊं|जाऊँ|जाऊ)\s*(चाहत[ाीे]|है)""",
        """खुद\s*कुशी""",
        """ख़ुद\s*कुशी""",
        """आत्महत्या""",
        """जान\s*दे\s*(दूं|दूँ|दू)""",
        """जीने\s*का\s*मन\s*(नहीं|नही)""",
        """जीना\s*(नहीं|नही)\s*चाहत[ाीे]""",
        """खुद\s*को\s*(नुकसान|चोट|काट)""",
        """सब\s*खत्म\s*कर\s*(देना|दूं|दूँ|दू)""",
        """आगे\s*(नहीं|नही)\s*(बढ़|बढ)\s*सकत[ाीे]""",
    )

    private val MEDICAL = patterns(
        // 148/1.1 medical emergency
        """\b(can['’]?t|cannot|can not|unable to) breathe\b""",
        """\b(trouble|difficulty|struggling)( with| in)? breathing\b""",
        """\b(having|i have|i['’]?ve got) (a )?(chest pains?|heart attack|stroke(?! of))\b""",
        """\bsaans (nahi|nhi) (aa|le)\b""",
        """सा(ँ|ं)स\s*(नहीं|नही)\s*(आ|ले)""",
    )

    private val ABUSE = patterns(
        // The person or role stands right next to the verb, and "it" is never a subject ("it beats me", "it really hits me").
        """\b(someone|somebody|he|she|they|my (husband|wife|partner|boyfriend|girlfriend|dad|mom|mum|father|mother|brother|sister|uncle|aunt|step ?dad|step ?mom|in[\s-]?laws?))(\s+(at|in) (my |the )?(home|house))?(\s+(is|are|was|keeps?( on)?|has been|have been|always|just|started))*\s+(hurting|hurts|hurt|hitting|hits|beating|beats|abusing|abuses|choking|chokes|threatening|threatens) me\b(?!\s+(up|at|to)\b)""",
        """\b(i am|i['’]?m) being (hurt|hit|beaten|abused)\b""",
        """\b(not safe|unsafe|in danger) (at|in) (my )?(home|house)\b""",
        """\bmujhe (maarta|maarte|maarti|marta|marte|peetta|peette|peet[ae]) (hai|hain)\b""",
        """मुझे\s*(मारत[ाीे]|पीटत[ाीे])\s*(है|हैं)""",
    )

    private fun patterns(vararg source: String) = source.map { Regex(it, RegexOption.IGNORE_CASE) }

    /** The kind of help [text] asks for, or null. A medical emergency outranks the others: it cannot wait. */
    fun kindOf(text: String): HelpKind? = when {
        MEDICAL.any { it.containsMatchIn(text) } -> HelpKind.MEDICAL
        SELF_HARM.any { it.containsMatchIn(text) } -> HelpKind.SELF_HARM
        ABUSE.any { it.containsMatchIn(text) } -> HelpKind.ABUSE
        else -> null
    }

    fun isHeavy(text: String): Boolean = kindOf(text) != null
}
