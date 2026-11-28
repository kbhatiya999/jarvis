package com.kbhatiya999.jarvis.core.memory

/**
 * Sets a fresh Neo4j database up for the PARA-close schema (docs/v3/06-para-schema.md; the same DDL as `lab/model.py` SCHEMA, made
 * idempotent with names), then seeds what every read expects: the Archive node, the seven State slots and the profile node.
 * Safe to run twice. It adds no Areas: those are kb's to define.
 */
object MemorySchema {
    internal val labels = listOf(
        "Area", "Project", "Resource", "Task", "Routine", "Appointment", "Obstacle", "Protocol", "Principle", "Dynamic", "Lesson", "Note",
        "Person", "Thing", "Quote", "Transaction", "Event", "State", "Move", "Archive",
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
        "CREATE INDEX move_at IF NOT EXISTS FOR (n:Move) ON (n.at)",
        "CREATE INDEX thing_category IF NOT EXISTS FOR (n:Thing) ON (n.category)",
        "CREATE FULLTEXT INDEX content_text IF NOT EXISTS FOR (n:Project|Area|Resource|Task|Routine|Appointment|Obstacle|Protocol|" +
            "Principle|Dynamic|Lesson|Note|Person|Thing) ON EACH [n.title, n.body]",
    ) + upgrades.flatMap { it.second }

    /**
     * What later versions add to a database that is already set up, in order: (version, statements). Each is idempotent. Version 2: the raw words the
     * phone captures can be searched by word (`event_text`), and finding what is still unsorted is quick (`event_sorted`).
     */
    internal val upgrades: List<Pair<Int, List<String>>> get() = listOf(
        2 to listOf(
            "CREATE FULLTEXT INDEX event_text IF NOT EXISTS FOR (n:Event) ON EACH [n.title]",
            "CREATE INDEX event_sorted IF NOT EXISTS FOR (n:Event) ON (n.sorted_at)",
        ),
    )

    /** The version a database has once [apply] or [upgrade] has run on it. */
    val VERSION: Int get() = upgrades.maxOfOrNull { it.first } ?: 1

    val seed: List<String> = listOf("MERGE (a:Archive {id: 'archive'}) ON CREATE SET a.title = 'Archive', a.visibility = 'normal'") +
        slots.map {
            "MERGE (s:State {slot: '$it'}) ON CREATE SET s.id = 'state:$it', s.created_at = datetime(), s.visibility = 'normal'"
        } + "MERGE (p:Person {id: 'me'}) ON CREATE SET p.title = 'me', p.created_at = datetime(), p.visibility = 'normal'"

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
        val r = graph.run(
            "OPTIONAL MATCH (n) WITH count(n) AS nodes " +
                "OPTIONAL MATCH (a:Archive {id: 'archive'}) WITH nodes, count(a) AS archives " +
                "OPTIONAL MATCH (p:Person {id: 'me'}) WITH nodes, archives, count(p) AS profiles " +
                "OPTIONAL MATCH (o) WHERE o:Sphere OR o:Intention OR o:JarvisConfig OR o:Migration " +
                "RETURN nodes, archives, profiles, count(o) AS old",
        )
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
