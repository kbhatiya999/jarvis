package com.kbhatiya999.jarvis.core.memory

/**
 * Sets a fresh Neo4j database up for the PARA-close schema (docs/v3/06-para-schema.md; the same DDL as `lab/model.py` SCHEMA, made
 * idempotent with names), then seeds what every read expects: the Archive node, the seven State slots and the profile node.
 * Safe to run twice. It adds no Areas: those are kb's to define.
 */
object MemorySchema {
    val labels = listOf(
        "Area", "Project", "Resource", "Task", "Routine", "Appointment", "Obstacle", "Note",
        "Experience", "Conclusion", "Resolution",
        "Person", "Event", "State", "Archive",
    )
    private val slots = listOf("activity", "location", "energy", "day_mode", "window", "focus", "company")

    val ddl: List<String> = labels.map { "CREATE CONSTRAINT ${it.lowercase()}_id IF NOT EXISTS FOR (n:$it) REQUIRE n.id IS UNIQUE" } + listOf(
        "CREATE CONSTRAINT area_slug IF NOT EXISTS FOR (n:Area) REQUIRE n.slug IS UNIQUE",
        "CREATE CONSTRAINT event_key IF NOT EXISTS FOR (n:Event) REQUIRE n.key IS UNIQUE",
        "CREATE CONSTRAINT state_slot IF NOT EXISTS FOR (n:State) REQUIRE n.slot IS UNIQUE",
        "CREATE INDEX want_status_due IF NOT EXISTS FOR (n:Want) ON (n.status, n.due_at)",
        "CREATE INDEX want_next_nudge IF NOT EXISTS FOR (n:Want) ON (n.next_nudge_at)",
        "CREATE INDEX event_at IF NOT EXISTS FOR (n:Event) ON (n.at)",
        "CREATE INDEX event_type IF NOT EXISTS FOR (n:Event) ON (n.type)",
        "CREATE FULLTEXT INDEX content_text IF NOT EXISTS FOR (n:Project|Area|Resource|Task|Routine|Appointment|Obstacle|Note|Person) ON EACH [n.title, n.body]",
    ) + upgrades.flatMap { it.second }

    /**
     * What later versions add to a database that is already set up, in order: (version, statements). Each is idempotent. Version 2: the raw words the
     * phone captures can be searched by word (`event_text`), and finding what is still unsorted is quick (`event_sorted`).
     */
    val upgrades: List<Pair<Int, List<String>>> get() = listOf(
        2 to listOf(
            "CREATE FULLTEXT INDEX event_text IF NOT EXISTS FOR (n:Event) ON EACH [n.title]",
            "CREATE INDEX event_sorted IF NOT EXISTS FOR (n:Event) ON (n.sorted_at)",
        ),
        // 14/3.1 and 14/8.1: the Basics record and talks (a conversation's lines, and a Gemini session's).
        3 to listOf(
            "CREATE CONSTRAINT basics_id IF NOT EXISTS FOR (n:Basics) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT talk_id IF NOT EXISTS FOR (n:Talk) REQUIRE n.id IS UNIQUE",
            "CREATE INDEX talk_ended IF NOT EXISTS FOR (n:Talk) ON (n.ended_at)",
        ),
        // 16/3.1: the inbox: one Capture per talk, found by its status (new until Gemini files it).
        4 to listOf(
            "CREATE CONSTRAINT capture_id IF NOT EXISTS FOR (n:Capture) REQUIRE n.id IS UNIQUE",
            "CREATE INDEX capture_status IF NOT EXISTS FOR (n:Capture) ON (n.status)",
        ),
        // 21/4.3: the phone's change log (one PhoneChange per entry, found by status until Gemini settles it) and the one PhoneSync node Gemini bumps when it has applied the log.
        5 to listOf(
            "CREATE CONSTRAINT phone_change_id IF NOT EXISTS FOR (n:PhoneChange) REQUIRE n.id IS UNIQUE",
            "CREATE INDEX phone_change_status IF NOT EXISTS FOR (n:PhoneChange) ON (n.status)",
            "CREATE CONSTRAINT phone_sync_id IF NOT EXISTS FOR (n:PhoneSync) REQUIRE n.id IS UNIQUE",
        ),
        // 41/1.1: AskWindow constraints/indexes, plus BuJo horizon and GTD Waiting For indexes on :Want.
        6 to listOf(
            "CREATE CONSTRAINT askwindow_id IF NOT EXISTS FOR (n:AskWindow) REQUIRE n.id IS UNIQUE",
            "CREATE INDEX askwindow_status IF NOT EXISTS FOR (n:AskWindow) ON (n.status)",
            "CREATE INDEX want_horizon IF NOT EXISTS FOR (n:Want) ON (n.horizon)",
            "CREATE INDEX want_waiting IF NOT EXISTS FOR (n:Want) ON (n.status, n.wake_at)",
        ),
        // 41/7.2: Path A Note.kind and Event(type, at) indexes after collapsing Note subtypes and retiring Move/Step/Goal/Thing/Quote.
        7 to listOf(
            "CREATE INDEX note_kind IF NOT EXISTS FOR (n:Note) ON (n.kind)",
            "CREATE INDEX event_type_at IF NOT EXISTS FOR (n:Event) ON (n.type, n.at)",
        ),
        // 47/2.1: Singleton Counter and unique short Want codes (PROJECT-N, TASK-N, ROUTINE-N, APPOINTMENT-N).
        8 to listOf(
            "CREATE CONSTRAINT counter_id IF NOT EXISTS FOR (n:Counter) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT want_code IF NOT EXISTS FOR (n:Want) REQUIRE n.code IS UNIQUE",
        ),
        // Schema v6 (PROJECT-10): parked milestones, first-class Experience -> Conclusion observations, and stateful Resolution lifecycles.
        9 to listOf(
            "CREATE INDEX want_parked IF NOT EXISTS FOR (n:Want) ON (n.parked_until)",
            "CREATE INDEX experience_at IF NOT EXISTS FOR (n:Experience) ON (n.at)",
            "CREATE INDEX experience_kind IF NOT EXISTS FOR (n:Experience) ON (n.kind)",
            "CREATE INDEX resolution_status IF NOT EXISTS FOR (n:Resolution) ON (n.status)",
        ),
        // 86/0.3: what was said is searchable by word in captures and talk summaries too.
        10 to listOf(
            "CREATE FULLTEXT INDEX capture_text IF NOT EXISTS FOR (n:Capture) ON EACH [n.transcript]",
            "CREATE FULLTEXT INDEX talk_text IF NOT EXISTS FOR (n:Talk) ON EACH [n.summary]",
        ),
    )

    /** The version a database has once [apply] or [upgrade] has run on it. */
    val VERSION: Int get() = upgrades.maxOfOrNull { it.first } ?: 1

    val seed: List<String> = listOf("MERGE (a:Archive {id: 'archive'}) ON CREATE SET a.title = 'Archive', a.visibility = 'normal'") +
        slots.map {
            "MERGE (s:State {slot: '$it'}) ON CREATE SET s.id = 'state:$it', s.created_at = datetime(), s.visibility = 'normal'"
        } +
        "MERGE (p:Person {id: 'me'}) ON CREATE SET p.title = 'me', p.created_at = datetime(), p.visibility = 'normal'" +
        "MERGE (c:Counter {id: 'codes'}) ON CREATE SET c.project = 0, c.task = 0, c.routine = 0, c.appointment = 0, c.created_at = datetime(), c.visibility = 'normal'"

    /**
     * 17/1.1 The seed as one statement, for the Gemini skill (one statement per tool call there): the same nodes as [seed], created only when missing.
     * Returns archive 'archive', slots 7 and profile 'me' when every node is there.
     */
    val SEED_ONE: String = "MERGE (a:Archive {id: 'archive'}) ON CREATE SET a.title = 'Archive', a.visibility = 'normal' " +
        "WITH a UNWIND ${slots.joinToString(", ", "[", "]") { "'$it'" }} AS slot " +
        "MERGE (s:State {slot: slot}) ON CREATE SET s.id = 'state:' + slot, s.created_at = datetime(), s.visibility = 'normal' " +
        "WITH a, count(s) AS slots " +
        "MERGE (p:Person {id: 'me'}) ON CREATE SET p.title = 'me', p.created_at = datetime(), p.visibility = 'normal' " +
        "MERGE (c:Counter {id: 'codes'}) ON CREATE SET c.project = 0, c.task = 0, c.routine = 0, c.appointment = 0, c.created_at = datetime(), c.visibility = 'normal' " +
        "RETURN a.id AS archive, slots, p.id AS profile"

    /** 17/1.1 The name of every constraint and index [ddl] creates (a constraint's backing index has its name, so SHOW INDEXES lists them all). */
    val NAMES: List<String> = ddl.map { Regex("^CREATE (?:CONSTRAINT|INDEX|FULLTEXT INDEX) (\\w+) ").find(it)!!.groupValues[1] }

    /**
     * 17/1.1 Which of [NAMES] exist: present = how many of them, have = which. Setup is complete when present is NAMES.size. (Neo4j 5 allows no WITH after SHOW,
     * so the missing ones cannot be computed here: the reader compares.)
     */
    val CHECK_QUERY: String = "SHOW INDEXES YIELD name WHERE name IN ${NAMES.joinToString(", ", "[", "]") { "'$it'" }} RETURN count(*) AS present, collect(name) AS have"

    /** What [state] reads: how many nodes, whether the Archive and the profile exist, and how many nodes of the earlier layout. */
    const val STATE_QUERY = "OPTIONAL MATCH (n) WITH count(n) AS nodes " +
        "OPTIONAL MATCH (a:Archive {id: 'archive'}) WITH nodes, count(a) AS archives " +
        "OPTIONAL MATCH (p:Person {id: 'me'}) WITH nodes, archives, count(p) AS profiles " +
        "OPTIONAL MATCH (o) WHERE o:Sphere OR o:Intention OR o:JarvisConfig OR o:Migration " +
        "RETURN nodes, archives, profiles, count(o) AS old"

    /** Which layout a database is in, from what it holds. */
    enum class Layout {
        /** Nothing in it: ready to be set up. */
        EMPTY,

        /** Set up for Jarvis (the Archive node exists). */
        JARVIS,

        /** An earlier Jarvis memory: Sphere, Intention, Fact and the skill's own JarvisConfig and Migration nodes. */
        OLD,

        /** Something else is in it. */
        OTHER,
    }

    /** What is in the graph now: enough to decide whether to set it up, and to keep the new layout out of a database that holds another. */
    data class State(val nodes: Long, val hasArchive: Boolean, val hasProfile: Boolean, val oldNodes: Long = 0) {
        val ready get() = hasArchive
        /** There is data and it is not in this layout. */
        val foreign get() = nodes > 0 && !hasArchive
        val layout get() = when {
            nodes == 0L -> Layout.EMPTY
            hasArchive -> Layout.JARVIS
            oldNodes > 0 -> Layout.OLD
            else -> Layout.OTHER
        }
    }

    suspend fun state(graph: GraphStore): State {
        val r = graph.run(STATE_QUERY)
        fun num(name: String) = (r.first(name) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        return State(num("nodes"), num("archives") > 0, num("profiles") > 0, num("old"))
    }

    /**
     * Brings a database that is set up for Jarvis (layout JARVIS) from [from] to [VERSION]: only the statements added since, then waits for the indexes.
     * Returns how many statements ran (0 when nothing was needed). The caller checks the layout first; this never runs on another layout.
     */
    suspend fun upgrade(graph: GraphStore, from: Int): Int {
        val todo = upgrades.filter { it.first > from }.flatMap { it.second }
        if (todo.isEmpty()) return 0
        for (s in todo) graph.run(s, write = true)
        graph.run("CALL db.awaitIndexes(60)", write = true)
        return todo.size + 1
    }

    /** Applies the DDL, then the seed, then waits for the indexes (a search right after setup would fail on a half-built one). Returns how many statements ran. Throws [GraphException] on the first failure. */
    suspend fun apply(graph: GraphStore): Int {
        var n = 0
        for (s in ddl + seed + "CALL db.awaitIndexes(60)") {
            graph.run(s, write = true)
            n++
        }
        return n
    }
}
