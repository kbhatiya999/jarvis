package com.kbhatiya999.jarvis.core.memory

/**
 * What a model call on the phone is for. Each lane reads only the parts of the skill its job needs ([SkillKit.compose]); the Gemini app reads all of them ([SkillText.gemini]).
 * [ANSWER] is a typed or spoken request run on the phone (the quick side), [DEEP] heavy work on the phone, [WAKE] Jarvis looking around on its own, [EDIT] the small changes a person asks
 * for in words (move it to later, done, remind me, quiet), which a model reads into a tool call and the phone then writes itself. [READ] (19/5.1) is a quick run that may only read
 * (behind the inbox wall: `consult_mind`, the whisper, a question): the graph, the charter's rules for answering and the queries the fast reads do not cover, without filing or writing.
 */
enum class Lane { EDIT, ANSWER, READ, WAKE, DEEP, BRIEF }

/**
 * Puts a lane's prompt together from the parts. A lane is data: which parts, which host paragraph, and a budget for the size of what it sends before the person, the time and what the app
 * already knows are added. Adding a purpose is adding a lane here and its tools elsewhere; no other lane changes. `SkillKitTest` holds each lane to its budget.
 */
object SkillKit {
    /** The parts a lane reads ([ids], or every part when null), its host paragraph, and the most characters its static text may have. */
    class Spec(
        val lane: Lane,
        val ids: Set<String>?,
        val host: () -> String,
        val maxChars: Int,
        val tools: () -> String = { SkillParts.TOOLS_PHONE },
        val clock: () -> String = { SkillParts.CLOCK_PHONE },
        /** Gemini-only parts this lane carries all the same (14/7.2: only the brief lane, which writes the Basics record). */
        val extra: Set<String> = emptySet(),
    ) {
        /** A phone lane never reads a part the Gemini app alone reads (the journal's sort), whatever its ids say; [extra] are the named exceptions. */
        val include: (SkillPart) -> Boolean = { (!it.geminiOnly || it.id in extra) && (ids == null || it.id in ids) }
    }

    private fun only(vararg ids: String): Set<String> = ids.toSet()

    /** A wake reads the graph's working vocabulary, the charter, the three write shapes it uses and the queries that find what is worth raising; not the playbook for a person's requests, nor filing. */
    private val wake = only(
        "persona", "graph.header", "graph.notes", "graph.want", "graph.acting", "graph.edges", "graph.active", "graph.visibility",
        "shape.planStep", "shape.postpone", "shape.logTalk",
        "charter.a1", "charter.a1Guard", "charter.a2a4", "charter.p", "charter.ugh", "charter.truth",
        "query.today1", "query.today2", "query.today3", "query.slipping", "query.missed", "query.checkin",
    )

    /** 14/2.5 The edit lane does not read the charter's TRUTH vs PLAN part: its host paragraph carries the same routing in two lines (truth, plan), and this lane is the most frequent call. A small change in words needs the fields of a want, a step and an event, and the rules about asking and about never claiming a result: the writes themselves are code. */
    private val edit = only("persona", "graph.header", "graph.want", "graph.acting", "graph.active", "graph.visibility", "charter.a2a4", "charter.ugh")

    /**
     * 19/5.1 A read-only quick run: the graph's vocabulary (to write reads), the charter's rules for answering (truth vs plan, one question, never claim
     * a result), the playbook's reading answers, and the queries the fast reads do not stand in for (today's routines and appointments, slipping,
     * missed, the check-in, the plan, beliefs, why). No filing, no write shape, no rule that writes (A1, P), and no talk, recall or fresh query:
     * what_was_said, find and timeline answer those (the runtime always offers them to a read-only run). About half of [Lane.ANSWER].
     */
    private val read = only(
        "persona", "graph.header", "graph.para", "graph.notes", "graph.want", "graph.acting", "graph.talk", "graph.world", "graph.edges", "graph.active", "graph.visibility",
        "charter.a2a4", "charter.ugh", "charter.truth",
        "ask.today", "ask.planned", "ask.standing", "ask.lookback", "ask.beliefs", "ask.why", "ask.profile", "ask.can", "ask.stored",
        "query.today1", "query.today2", "query.today3", "query.slipping", "query.missed", "query.checkin", "query.planned", "query.beliefs", "query.why",
    )

    val specs: Map<Lane, Spec> = listOf(
        Spec(Lane.ANSWER, null, { SkillParts.HOST_PHONE }, 30_000), // 47/2: Counter allocation, code fields, and Event history in shared write shapes
        Spec(Lane.READ, read, { SkillParts.HOST_PHONE_READ }, 15_200, tools = { SkillParts.TOOLS_PHONE_READ }),
        Spec(Lane.DEEP, null, { SkillParts.HOST_PHONE_DEEP }, 29_500),
        Spec(Lane.WAKE, wake, { SkillParts.HOST_PHONE_WAKE }, 16_500),
        Spec(Lane.BRIEF, null, { SkillParts.HOST_PHONE_BRIEF }, 30_500, extra = setOf("graph.basics", "shape.basics")),
        Spec(Lane.EDIT, edit, { SkillParts.HOST_EDIT }, 7_000, tools = { SkillParts.TOOLS_EDIT }, clock = { SkillParts.CLOCK_EDIT }), // 40/4.1 6,900 to 7,000: the edit lane routes a rule about when to ask to `note`
    ).associateBy { it.lane }

    /**
     * The system prompt for one run on the phone in [lane]. [profile] is the profile text, or empty if there is none yet. [known]: what the app already knows (the working set, with its
     * read time). [eventId]: the Event the app wrote with the user's words. [alreadySaved]: what a quick run already wrote (a deep run never writes it again). [wake]: the situation of a
     * wake. [voice]: the answer will be read aloud.
     */
    fun compose(
        lane: Lane,
        tz: String,
        profile: String,
        nowLocal: String,
        maxCalls: Int,
        thirdParty: Boolean,
        known: String = "",
        eventId: String? = null,
        alreadySaved: List<String> = emptyList(),
        wake: String? = null,
        voice: Boolean = false,
    ): String {
        val spec = specs.getValue(lane)
        val quotedTz = "'" + tz.replace("'", "") + "'"
        val body = SkillParts.body(spec.include).replace("{{TOOLS}}", spec.tools()).replace("{{CLOCK}}", spec.clock())
            .replace("{{HOST}}", spec.host())
            .replace("{{BY}}", "'phone-skill'")
            .replace("{{TZ}}", quotedTz).replace("{{CALLS}}", maxCalls.toString())
        return buildString {
            append(body.trim())
            if (thirdParty) append("\n").append(SkillParts.THIRD_PARTY.trim())
            if (wake != null) append("\n\n").append(SkillParts.WAKE).append("\n\nTHE SITUATION: ").append(wake.trim())
            if (voice) append("\n\nSPOKEN: this request came by voice and your answer will be read aloud: short sentences, no lists, no markdown, no ids.")
            append("\n\nTHE USER (from the graph): ")
            append(if (profile.isBlank()) "no profile is stored yet. Ask once for their name, pronouns, timezone and language, and store them with MERGE (p:Person {id:'me'}) SET ..., visibility 'normal'." else profile)
            append("\nThe current local time is ").append(nowLocal).append(". Their timezone is ").append(tz).append('.')
            if (known.isNotBlank()) append(if (lane == Lane.EDIT) "\n\nCANDIDATES (only to find an id, not the truth; id | kind | title | when):\n" else "\n\nPLANNED (a filtered window, not the truth) ").append(known.trim())
            if (eventId != null) append("\n\nYOUR WORDS: the user's message is already saved as Event {id: '").append(eventId).append("'}.")
            if (lane == Lane.DEEP && alreadySaved.isNotEmpty()) append("\n\nALREADY SAVED by the quick model for this request: ").append(alreadySaved.joinToString(", ")).append('.')
        }
    }

    /** The static size of a lane's prompt: what it sends before the person, the time and what the app knows (for the budget test and the size table in the docs). */
    fun staticChars(lane: Lane): Int = compose(lane, "UTC", "", "now", 8, thirdParty = false).length
}
