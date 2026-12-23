package com.kbhatiya999.jarvis.core

/**
 * 16/2.2: one conversation from its start to its goodbye, across the server's reconnects (16/2.1), kept on the phone and not in the voice
 * model's context: every turn as heard and said (the transcript of record), and the notes the mind keeps on it (16/4.3). A [LiveSession]
 * owns one. Main thread only.
 */
class Talk constructor(val startedAt: Long) {
    /** 22/2.5: this talk's id, also the id of its chat thread ([ThreadIds]) and of the Capture's talk; stable for the life of the talk (a reconnect keeps it). */
    val id: String = "talk-" + startedAt + "-" + kotlin.random.Random.Default.nextInt(0x10000).toString(16).padStart(4, '0')

    /** One turn: what the user said (may be empty when Jarvis spoke first) and what Jarvis said (empty when it stayed quiet). */
    data class Turn(val at: Long, val user: String, val jarvis: String)

    private val _turns = mutableListOf<Turn>()
    val turns: List<Turn> get() = _turns

    /**
     * The mind's short "talk so far" (16/4.3): what was said, what is open, what was decided. Given back to the voice after a reconnect, so
     * the talk goes on from what it knows. Null until the mind writes some.
     */
    var notes: String? = null

    /** 16/4.3: the mind's proposed changes so far, each grounded on a quote ([com.kbhatiya999.jarvis.core.memory.Proposals]); kept on the Capture. */
    var proposals: List<com.kbhatiya999.jarvis.core.memory.Proposals.Proposal> = emptyList()

    /** 16/4.3: how many of the owner's characters the notes cover, and when they were last brought up to date (0: never). */
    var notedChars = 0
    var notedAt = 0L

    /** 16/4.5: the questions already given to the voice in this talk ([com.kbhatiya999.jarvis.core.memory.Questions.Question.key]). */
    val asked = mutableSetOf<String>()

    /** 16/4.5: gives the voice context while the talk is going (set by its [LiveSession], null once it closed); the mind's questions use it. */
    var whisper: ((String) -> Unit)? = null

    /** 16/4.7: what memory holds about the items the owner named in this talk, read ahead, by item id (oldest first). */
    val readAhead = linkedMapOf<String, com.kbhatiya999.jarvis.core.memory.FastReads.Ahead>()

    /** 16/4.6: the list as last read back in this talk (null: not read back yet), so the next read-back says only what changed. */
    var readBack: List<com.kbhatiya999.jarvis.core.memory.Proposals.Proposal>? = null

    /** 16/5.3: the names this talk knows (memory's and the owner's contacts), for the mind to correct a misheard one against; set when it starts. */
    var names: List<com.kbhatiya999.jarvis.core.memory.NameFixes.Known> = emptyList()

    /** 16/5.3: misheard names the mind found and the code accepted; the Capture's transcript shows them beside what was heard. */
    var nameFixes: List<com.kbhatiya999.jarvis.core.memory.NameFixes.Fix> = emptyList()

    /** 16/6.3: what the owner asked in this talk that Gemini must answer; handed off with the talk when it ends. */
    var forGemini: List<com.kbhatiya999.jarvis.core.memory.TalkHandOff.Ask> = emptyList()

    /** 16/4.4: the end-of-talk sweep: how many parts of the transcript it checked of how many (0 of 0: not swept). */
    var sweptParts = 0
    var sweepParts = 0

    /**
     * 16/2.3: a time Jarvis began to answer and was talked over within moments: the user had not finished. [gapMs] is how long after the
     * user's last words Jarvis began, [afterMs] how far into its reply it was cut. Read from the log to tune the silence setting.
     */
    data class CutIn(val at: Long, val gapMs: Long, val afterMs: Long)

    private val _cutIns = mutableListOf<CutIn>()
    val cutIns: List<CutIn> get() = _cutIns

    fun cutIn(c: CutIn) { _cutIns.add(c) }

    /** 16/3.1: where the talk happened ("lock screen, wake word", "chat screen"...), set by whoever started it; kept on its Capture. */
    /** 21/3.6 The id its Capture will have, when the phone already named it (a change-log entry points at it); null otherwise. */
    var captureId: String? = null
    var where: String = "phone"
    /** T60: every talk capture is private by default; a journal entry may set `vault` (from the Journal screen only). */
    var visibility: String = com.kbhatiya999.jarvis.domain.HardRules.VISIBILITY_PRIVATE

    /** 16/3.2: the name of the file the talk's microphone audio was kept in on the phone ([TalkAudioStore]), and its length; null when none was kept. */
    var audio: String? = null
    var audioSeconds = 0

    /** 16/2.5: seconds of speech-level microphone audio heard in this talk, with or without a transcript; set when the session closes. */
    var heardSeconds = 0

    /** Connections this talk came back on (16/2.1). */
    var resumes = 0

    /** Large Win #2 (TASK-13): true while/after Uninterrupted Rant Mode is engaged in this talk. */
    var rantActive: Boolean = false
    var rantUsed: Boolean = false
    var rantDispatched: Boolean = false
    var rantStartedAt: Long = 0L

    /** 67/1.1: true when a non-command talk ran while keyguard was locked and external media playback was active. */
    var passiveLockScreenMedia: Boolean = false
    /** 67/1.1: true when the user triggered an explicit memory/app tool (beyond stay_silent/end_conversation). */
    var toolCommandUsed: Boolean = false

    private val _rantSegments = mutableListOf<RantMode.Segment>()
    val rantSegments: List<RantMode.Segment> get() = _rantSegments

    fun recordRantSegment(atMs: Long, text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if (rantStartedAt == 0L) rantStartedAt = atMs
        rantUsed = true
        val prev = _rantSegments.lastOrNull()
        if (prev != null && prev.text == cleaned && (atMs - prev.atMs) < 1_000L) return
        _rantSegments.add(RantMode.Segment(atMs, cleaned))
    }

    fun rantChars(): Int = _rantSegments.sumOf { it.text.length }

    fun fullVerbatimTranscript(): String {
        if (_rantSegments.isEmpty()) return transcript()
        return buildString {
            val firstRantAt = _rantSegments.first().atMs
            for (t in _turns) {
                if (t.at >= firstRantAt) break
                if (t.user.isNotEmpty()) append("User: ").append(t.user).append('\n')
                if (t.jarvis.isNotEmpty()) append("Jarvis: ").append(t.jarvis).append('\n')
            }
            val stitched = RantMode.stitchSegments(startedAt, _rantSegments)
            if (stitched.isNotEmpty()) append(stitched)
        }.trimEnd()
    }

    fun endTurn(at: Long, user: String, jarvis: String) {
        val u = user.trim()
        val j = jarvis.trim()
        if (u.isEmpty() && j.isEmpty()) return
        _turns.add(Turn(at, u, j))
    }

    /** Everything said in this talk, one line per side and turn, oldest first: what a Capture keeps (16/3.1) and the mind reads. */
    fun transcript(): String = buildString {
        for (t in _turns) {
            if (t.user.isNotEmpty()) append("User: ").append(t.user).append('\n')
            if (t.jarvis.isNotEmpty()) append("Jarvis: ").append(t.jarvis).append('\n')
        }
    }.trimEnd()

    /** What is sent back to the voice after a reconnect: the notes, framed as context and not as something the user said; null without notes. */
    fun recap(): String? = notes?.trim()?.takeIf { it.isNotEmpty() }?.let { RECAP_HEADER + it.take(MAX_RECAP_CHARS) }

    companion object {
        /** The frame around the notes: the voice must not answer it or read it out. */
        const val RECAP_HEADER = "[Context for you, not said by the user: notes on this talk so far. Do not reply to this or read it out; carry on the talk.]\n"
        const val MAX_RECAP_CHARS = 4000
    }
}

/**
 * 67/1.1: suppresses passive lock-screen wake-phrase `:Capture` creation when external media playback is active
 * unless user-directed command intent is present (tool invocation, Rant Mode, mind proposals/asks, or direct command phrasing).
 */
object LockMediaGuard {
    private val COMMAND_INTENT_RE = Regex(
        """\b(?:(?:hey|ok|yo)\s+)?jarvis\b|\b(?:remind me|mark\b.*\bdone|postpone|reschedule|snooze|set\b.*\b(?:day mode|horizon|window|fit|context|deadline)|add task|make a note|take a note|note that|save (?:this|that) for gemini|hand (?:this|that) over|what(?:'s| is) next|open (?:now|review|chat|structure|app))\b""",
        RegexOption.IGNORE_CASE,
    )

    fun hasUserCommandIntent(talk: Talk): Boolean {
        if (talk.rantActive || talk.rantUsed || talk.rantSegments.isNotEmpty()) return true
        if (talk.toolCommandUsed || talk.proposals.isNotEmpty() || talk.forGemini.isNotEmpty()) return true
        return talk.turns.any { t ->
            val u = t.user.trim()
            u.isNotEmpty() && COMMAND_INTENT_RE.containsMatchIn(u)
        }
    }

    fun shouldSuppressCapture(talk: Talk): Boolean =
        talk.passiveLockScreenMedia && !hasUserCommandIntent(talk)
}

/**
 * 67/2: Suppresses 0-word non-rant audio captures, <=2-word filler acknowledgements, and read-only general Q&A talks
 * before queueing `:Capture` / `changesReady`.
 */
object CaptureHygiene {
    private val FILLER_PHRASES = setOf(
        "haan", "haan ji", "hanji", "ok", "okay", "hmm", "hm",
        "yes", "yeah", "yep", "no", "nah", "accha", "achha",
        "theek hai", "thik hai", "right", "sure", "quiet", "quite",
    )

    fun normalizedFillerText(raw: String): String = buildString {
        var prevSpace = true
        for (ch in raw.lowercase()) {
            if (ch.isLetterOrDigit() || ch == '\'') {
                append(ch)
                prevSpace = false
            } else if (!prevSpace) {
                append(' ')
                prevSpace = true
            }
        }
    }.trim()

    fun isFillerUserSpeech(talk: Talk): Boolean {
        if (talk.rantActive || talk.rantUsed || talk.rantSegments.isNotEmpty()) return false
        if (talk.proposals.isNotEmpty() || talk.forGemini.isNotEmpty() || talk.toolCommandUsed) return false
        val combined = talk.turns.map { normalizedFillerText(it.user) }.filter { it.isNotEmpty() }.joinToString(" ").trim()
        if (combined.isEmpty()) return talk.turns.any { it.user.isNotBlank() }
        val words = combined.split(' ').filter { it.isNotEmpty() }
        if (words.size > 2) return false
        return combined in FILLER_PHRASES || words.all { it in FILLER_PHRASES }
    }

    fun isReadOnlyGeneralQa(talk: Talk): Boolean =
        !talk.rantActive && !talk.rantUsed && talk.rantSegments.isEmpty() &&
            !talk.toolCommandUsed && talk.proposals.isEmpty() &&
            talk.forGemini.isEmpty() && talk.readAhead.isEmpty() &&
            talk.notes.isNullOrBlank() &&
            talk.turns.map { it.user.trim() }.filter { it.isNotEmpty() }.all(::isQuestion)

    /** T57: only questions are general Q&A; anything else the owner said is a remark and is kept. */
    private fun isQuestion(text: String): Boolean = text.endsWith("?") || QUESTION_START.containsMatchIn(text)

    private val QUESTION_START = Regex(
        """^(?:what|how|who|whom|why|when|where|which|is|are|am|can|could|does|do|did|will|would|should|tell me|explain|kya|kaise|kab|kahan|kaun|kyun|kyon)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** T57: a talk the mind drew nothing from: it is kept, but it is not work to report. */
    fun isChatter(talk: Talk): Boolean =
        !talk.rantUsed && !talk.toolCommandUsed && talk.proposals.isEmpty() && talk.forGemini.isEmpty() && talk.notes.isNullOrBlank()
}

/** Plan 68 (#24): Spoken In-Tray queue handover triggers. */
object QueueHandover {
    private val PHRASE_RE = Regex(
        """\b(?:process|hand\s*over|file|clear|flush)\s+(?:my|the)\s+(?:queued\s+items|queue|in-?tray|backlog)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun matches(text: String): Boolean = text.isNotBlank() && PHRASE_RE.containsMatchIn(text)
}
