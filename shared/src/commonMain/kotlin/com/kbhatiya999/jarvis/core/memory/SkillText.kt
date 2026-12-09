package com.kbhatiya999.jarvis.core.memory

/**
 * The Jarvis skill as it is sent: composed from the named parts in [SkillParts] (instructions, the graph contract (docs/v3/06-para-schema.md), the write shapes, the charter and the
 * queries), for the phone's runtime ([build]) and for the Gemini app ([gemini], [convertInstructions]). The texts themselves live in [SkillParts]; this object only puts them together
 * and fills in who and when. The text is written for the PARA-close schema and is NOT yet verified in Gemini.
 *
 * `{{TZ}}` becomes the quoted IANA name of the user's timezone.
 */
object SkillText {
    /** The instructions and the graph contract, made from the parts in the order they have always had; the host, tool and clock paragraphs are filled in by [build] and [gemini]. */
    private val INSTRUCTIONS = SkillParts.body()

    /** The wake rules, added to a phone run for that run only ([SkillParts.WAKE]). */
    val WAKE: String get() = SkillParts.WAKE

    /**
     * The version of these instructions. Every write carries it in `by` ('gemini:<version>' from the Gemini app), so the phone can tell which version
     * Gemini is running and ask the person to paste the new one. Raise it whenever the text changes in a way Gemini should have.
     */
    const val SKILL_VERSION = "24"

    /**
     * The system prompt for one run on the phone, composed for its lane ([SkillKit]): a deep run, a wake, or the quick side. [profile] is the profile text, or empty if there is none yet. [known]: what the app already
     * knows (the working set, with its read time). [eventId]: the Event the app wrote with the user's words. [deep]: a heavy run the quick side
     * escalated ([alreadySaved] lists what it wrote). [wake]: the situation of a wake, which adds the wake rules. [voice]: the answer will be spoken.
     */
    fun build(
        tz: String,
        profile: String,
        nowLocal: String,
        maxCalls: Int,
        thirdParty: Boolean,
        known: String = "",
        eventId: String? = null,
        deep: Boolean = false,
        alreadySaved: List<String> = emptyList(),
        wake: String? = null,
        voice: Boolean = false,
        brief: Boolean = false,
        /** 19/5.1 A quick run that may only read (behind the inbox wall): the lean [Lane.READ]. */
        read: Boolean = false,
    ): String = SkillKit.compose(
        lane = when { deep -> Lane.DEEP; wake != null -> Lane.WAKE; brief -> Lane.BRIEF; read -> Lane.READ; else -> Lane.ANSWER },
        tz = tz, profile = profile, nowLocal = nowLocal, maxCalls = maxCalls, thirdParty = thirdParty, known = known, eventId = eventId,
        alreadySaved = alreadySaved, wake = wake, voice = voice,
    )

    /**
     * The same skill for the Gemini app (Task mode, Jarvis Memory connector). Same graph, filing, Charter and queries; only the tool and
     * clock paragraphs differ, and the timezone is the parameter `tz` instead of a literal. Generated into docs/v3/gemini-skill.md.
     */
    fun gemini(): String = INSTRUCTIONS
        .replace("{{HOST}}", SkillParts.HOST_GEMINI)
        .replace("{{BY}}", "'gemini:$SKILL_VERSION'")
        .replace("{{TOOLS}}", SkillParts.TOOLS_GEMINI).replace("{{CLOCK}}", SkillParts.CLOCK_GEMINI)
        .replace("{{PROFILE}}", PROFILE_QUERY)
        .replace("{{TZ}}", "\$tz")
        .replace("{{CALLS}}", "6")
        .trim() + "\n\n" + geminiSetup()

    /**
     * Large Win #3: Composes a modular subset of canonical [SkillParts] for the Gemini Web Core Kernel (`jarvis`)
     * or domain-focused sub-skills (`jarvis-coach`, `jarvis-audit`, `jarvis-ledger`), reusing exact connector,
     * clock, profile, timezone, and `by: 'gemini:<v>'` substitutions with zero duplicated Cypher templates.
     */
    private val COMPACT_GEMINI_TOOLS = """
TOOLS: Jarvis Memory connector (Get Neo4j Schema, Read Cypher, Write Cypher). Max 6 tool calls per turn (combine reads cleanly). Pass parameters (§name with params JSON), never inline user text. End writes with RETURN ids touched; wrap datetimes in toString(). Never use Gemini's personal Saved Info / past chats instead of the graph.
""".trimIndent().replace('§', '$')

    private val COMPACT_GEMINI_CLOCK = """
THE USER & CLOCK: Start turns reading {{PROFILE}}. Address user by their name & pronouns in their language. Pass p.timezone as tz parameter where §tz appears (datetime({timezone: §tz}), date({timezone: §tz})). If ready = 0, run SETUP checks. Handle (context: now=..., source=..., capture=..., talk=...) metadata without filing metadata lines.
""".trimIndent().replace('§', '$')

    fun geminiParts(partIds: Set<String>, addendum: String = "", compactSetup: Boolean = false): String {
        val core = SkillParts.body { it.id in partIds }
            .replace("{{HOST}}", "MODULAR GEMINI SKILL: operate strictly against Neo4j via Jarvis Memory, never duplicating Tier A `:PhoneChange {status: 'applied'}` writes.")
            .replace("{{BY}}", "'gemini:$SKILL_VERSION'")
            .replace("{{TOOLS}}", COMPACT_GEMINI_TOOLS)
            .replace("{{CLOCK}}", COMPACT_GEMINI_CLOCK)
            .replace("{{PROFILE}}", PROFILE_QUERY)
            .replace("{{TZ}}", "\$tz")
            .replace("{{CALLS}}", "6")
            .trim()
        return buildString {
            append(core)
            if (addendum.isNotBlank()) append("\n\n").append(addendum.trim())
            if (compactSetup) {
                append("\n\n").append(
                    """
SETUP (compact check; full DDL in Jarvis Settings if ready = 0):
- SETUP STATUS: ${MemorySchema.STATE_QUERY}
- SETUP CHECK: ${MemorySchema.CHECK_QUERY} (${MemorySchema.NAMES.size} constraints/indexes expected)
- SETUP SEED: ${MemorySchema.SEED_ONE}
""".trim(),
                )
            }
        }
    }

    /**
     * 17/1.2 The SETUP section of the Gemini skill: Gemini sets an empty database up by itself, repairs one that is set up (only adds what is missing),
     * and sets up beside other data only when the user forces it. Built from [MemorySchema], so it creates exactly what the app's "Set up memory" does.
     */
    fun geminiSetup(): String {
        val n = MemorySchema.NAMES.size
        val statements = MemorySchema.ddl.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
        return """
SETUP. You set the memory up yourself; the Jarvis app is not needed. Follow this when ready is 0, or when the user asks you to set up, repair, check or force the setup of their memory. Every setup statement only adds what is missing (IF NOT EXISTS, MERGE ... ON CREATE): it never changes or deletes anything, so running it again is safe. Never delete or change data to make setup work.
- (1) Run SETUP STATUS (Read Cypher). nodes 0: the database is empty: set it up (say so in one line; no need to ask). archives 1: it is already set up: when the user asked, run the setup as a repair (it adds only what is missing) and say what it added. old above 0: it holds the user's earlier Jarvis memory (Sphere, Intention, Fact): do not set up; say it is moved with the Jarvis app (Settings, Export memory, then Convert), unless the user forces the setup. Anything else: it holds other data (say how many nodes): do not set up unless the user forces it.
- Forcing: the user says to set it up anyway after you told them what is there. Before a forced setup on a database with data, say once that the Jarvis layout will be added beside what is there, nothing will be changed or deleted, and you will read and write only the new layout from then on (the earlier data will not be read or moved). Then go on.
- (2) Run SETUP CHECK (Read Cypher). present is how many of the $n constraints and indexes exist, have is which. (3) Run, one per Write Cypher call and in order, every SETUP STATEMENT whose name is not in have (the name follows CREATE CONSTRAINT, CREATE INDEX or CREATE FULLTEXT INDEX). If Read Cypher refuses SETUP CHECK, run all of them. (4) Run SETUP SEED (Write Cypher); it returns archive 'archive', slots 7 and profile 'me'. (5) Run CALL db.awaitIndexes(60) (Write Cypher), then SETUP CHECK again. Setup is done only when present is $n and the seed returned those three values; then say it is ready, and ask for what the profile lacks (name, pronouns, timezone, language) as THE USER AND THE CLOCK says.
- A statement that fails: stop, say which one and the error in plain words, and never claim setup is done. A unique constraint fails when existing data holds the same id twice: tell the user and ask; never delete data to fix it.
- The tool-call limit does not apply to setup: it may take up to ${n + 4} calls. If you are stopped before the end, say how far you got; the next turn starts again at SETUP CHECK and runs only what is still missing. Record the session (if at all) only once setup is done.

SETUP STATUS: ${MemorySchema.STATE_QUERY}
SETUP CHECK: ${MemorySchema.CHECK_QUERY}
SETUP STATEMENTS ($n, in this order):
$statements
SETUP SEED: ${MemorySchema.SEED_ONE}
""".trim()
    }

    /**
     * The convert command and its queries: the section that makes the skill able to form the earlier memory (see [MemoryConvert] for the app's half).
     * It is never sent on its own: [convertInstructions] is the whole skill with this section after it, and the person pastes that over the skill's
     * instructions for the move and pastes [gemini] over them again afterwards (replace the whole text both times, never edit the end of it).
     */
    fun convertSection(): String = (
        "CONVERT MODE v3. The Jarvis app is moving the user's earlier memory to the new format, so everything above stays true and the convert command below is available. When the move is finished the user replaces all of these instructions with the plain ones.\n" +
            SkillParts.CONVERT_MODE + "\n\nTHE CONVERT QUERIES (pass the timezone as the parameter tz where \$tz appears).\n" + SkillParts.CONVERT_QUERIES
                .replace("{{BLOB}}", ConversionChecks.BLOB_EXPRESSION)
                .replace("{{KEYS}}", ConversionChecks.TEXT_KEYS.joinToString(", ", "[", "]") { "'$it'" })
                .replace("{{DATEKEYS}}", ConversionChecks.DATE_KEYS.joinToString(", ", "[", "]") { "'$it'" })
                .replace("{{NUMBERKEYS}}", ConversionChecks.NUMBER_KEYS.joinToString(", ", "[", "]") { "'$it'" })
        ).replace("{{TZ}}", "\$tz").trim()

    /** The whole skill for the move: the everyday instructions, then the convert section. Replaces the skill's instructions entirely; [gemini] replaces it again when the move is done. */
    fun convertInstructions(): String = gemini() + "\n\n" + convertSection()

    /**
     * The request of a conversation digest: a voice conversation ended, and much of what was said never reached memory (the voice model answered
     * it alone). The quick side keeps what memory should hold, without writing anything twice.
     */
    fun digest(transcript: String) = """
A conversation you just had with the user by voice follows. Much of it never reached memory. Keep what memory should hold and does not have yet: results they reported (only what they said), decisions, new plans or times (plan a step), facts about them or the people and things in their life, and feelings that matter. First capture their own words that you keep (capture), then file FROM them. Check what you already know and FRESH first, so nothing is written twice. If nothing is worth keeping, write nothing and answer "nothing to keep". Do not call escalate: what needs deeper thought stays in the raw words for the deep side to sort.

THE CONVERSATION:
$transcript
""".trim()

    /** The profile read the runtime makes before the model runs, so the model does not spend a call on it. */
    const val PROFILE_QUERY = "OPTIONAL MATCH (a:Archive {id:'archive'}) WITH count(a) AS ready OPTIONAL MATCH (p:Person {id:'me'}) RETURN ready, p.name AS name, p.pronoun_subject AS pronoun_subject, p.pronoun_object AS pronoun_object, p.pronoun_possessive AS pronoun_possessive, p.timezone AS timezone, p.language AS language, p.anchors AS anchors"

}
