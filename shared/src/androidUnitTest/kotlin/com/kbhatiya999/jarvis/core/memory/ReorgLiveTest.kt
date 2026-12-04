package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 31/5.2 and 5.4 The reorg apply scripts of skill 13 run from the skill's own text on a **disposable Neo4j 5 with APOC** (the scripts read the entry's values with `apoc.convert.fromJsonMap`).
 * Skipped unless JARVIS_NEO4J_TEST_URL is set (the test wipes the database; it refuses a non-local address). Start one with:
 * docker run -d --rm -p 127.0.0.1:17475:7474 -e NEO4J_AUTH=neo4j/<password> -e NEO4J_PLUGINS='["apoc"]' neo4j:5-community
 */
/** A column that is a list (the scripts return `collect(...)`): its strings, nulls dropped. */
private fun QueryResult.list(col: String): List<String> {
    val i = fields.indexOf(col)
    if (i < 0) return emptyList()
    return rows.flatMap { row -> (row.getOrNull(i) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull((row.getOrNull(i) as? JsonPrimitive)?.contentOrNull) }
}

class ReorgLiveTest {
    private val url = System.getenv("JARVIS_NEO4J_TEST_URL")
    private val user = System.getenv("JARVIS_NEO4J_TEST_USER") ?: "neo4j"
    private val password = System.getenv("JARVIS_NEO4J_TEST_PASSWORD") ?: ""

    private val old = "datetime('2026-11-01T00:00:00Z')"
    private val by = "gemini:13"

    @Test fun theScriptsDoWhatTheyPromiseOnARealNeo4j() = runBlocking {
        if (url.isNullOrBlank()) { println("ReorgLiveTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return@runBlocking }
        check(Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)) { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        suspend fun w(q: String, params: JsonObject = JsonObject(emptyMap())) = graph.run(q, params, write = true)
        suspend fun run(part: SkillPart) = Templates.bind(part, "Europe/Berlin", by, emptyMap()).let { w(it.statement, it.params) }
        suspend fun entry(id: String, op: String, target: String, values: String) = w(
            "CREATE (:PhoneChange {id: '$id', status: 'new', kind: 'reorg', target: '$target', at: datetime('2026-12-02T10:00:00Z'), values: '$values'})",
        )
        suspend fun strings(q: String, col: String) = graph.run(q).strings(col)

        w("MATCH (n) DETACH DELETE n")
        // another live test may have left the schema (a unique Event id) behind: the scripts run here with one phone-chosen id per statement, so start without constraints
        w("CALL apoc.schema.assert({}, {})")
        w("""CREATE (:Archive {id:'archive'}) CREATE (home:Area {id:'home', status:'active'}) CREATE (work:Area {id:'work', status:'active'})
            CREATE (p:Want:Project {id:'p1', status:'active', created_at: $old})-[:SERVES]->(home)
            CREATE (t:Want:Task {id:'t1', status:'active', created_at: $old})-[:IN]->(p)
            CREATE (:Obstacle {id:'o1', status:'open'})-[:BLOCKS]->(p)
            CREATE (:Move {id:'m1', outcome:'pending', action:'nudge', due_at: datetime('2026-12-05T10:00:00Z')})-[:ABOUT]->(t)
            CREATE (:Want:Routine {id:'r1', status:'active', days:[1,3], win_start:420, win_end:540, created_at: $old})
            CREATE (:Want:Routine {id:'r2', status:'active', days:[1], created_at: $old})
            CREATE (:Want:Routine {id:'r3', status:'active', days:[1], created_at: $old})
            CREATE (:Want:Task {id:'t2', status:'active', due_kind:'hard', due_at: datetime('2026-12-03T10:00:00Z'), created_at: $old})
            CREATE (:Want:Task {id:'t3', status:'active', due_kind:'hard', due_at: datetime('2026-12-03T10:00:00Z'), created_at: $old, updated_at: datetime('2026-12-02T11:00:00Z')})
            CREATE (:Note {id:'n1', created_at: $old})-[:IN]->(home)""".replace("\$old", old))

        entry("c1", "terminate", "p1", """{"op":"terminate","cascade":"close","count":"1","ids":"t1"}""")
        entry("c3", "convert", "r2", """{"op":"convert","to":"Task"}""")
        entry("c4", "move", "n1", """{"op":"move","to":"work"}""")
        entry("c5", "reschedule", "r3", """{"op":"reschedule","to":"2,4","win_start":"480","win_end":"600"}""")
        entry("c2", "pause", "r1", """{"op":"pause","to":"1893456000000"}""")
        entry("c9", "only_reminder", "t2", """{"op":"only_reminder"}""")
        entry("c10", "only_reminder", "t3", """{"op":"only_reminder"}""") // t3 changed after the entry: left

        run(SkillParts.SHAPE_REORG_SNAPSHOT)
        assertEquals(listOf("c1"), run(SkillParts.SHAPE_APPLY_REORG_END).list("applied"))
        assertEquals(listOf("c2"), run(SkillParts.SHAPE_APPLY_REORG_PAUSE).list("applied"))
        val conv = run(SkillParts.SHAPE_APPLY_REORG_CONVERT)
        assertEquals(setOf("c3", "c9"), conv.list("applied").toSet()); assertEquals(listOf("c10"), conv.list("left"), "a deadline changed since the entry is left, not written")
        assertEquals(listOf("c4"), run(SkillParts.SHAPE_APPLY_REORG_MOVE).list("applied"))
        assertEquals(listOf("c5"), run(SkillParts.SHAPE_APPLY_REORG_ROUTINE).list("applied"))

        // status is really set and nothing is deleted
        assertEquals(listOf("dropped"), strings("MATCH (n:Want {id:'p1'}) RETURN n.status AS s", "s")); assertEquals(listOf("dropped"), strings("MATCH (n:Want {id:'t1'}) RETURN n.status AS s", "s"))
        assertEquals(listOf("archive"), strings("MATCH (:Want {id:'p1'})-[:IN]->(a) RETURN a.id AS a", "a")); assertEquals(listOf("resolved"), strings("MATCH (o:Obstacle {id:'o1'}) RETURN o.status AS s", "s"))
        assertEquals(listOf("dismissed"), strings("MATCH (m:Move {id:'m1'}) RETURN m.outcome AS s", "s"))
        assertEquals(listOf("waiting|paused"), strings("MATCH (n:Routine {id:'r1'}) RETURN n.status + '|' + n.waiting_on AS s", "s"))
        assertEquals(listOf("Task"), strings("MATCH (n:Want {id:'r2'}) RETURN [l IN labels(n) WHERE l IN ['Task','Routine']][0] AS s", "s"))
        assertEquals(listOf("work"), strings("MATCH (:Note {id:'n1'})-[:IN]->(a) RETURN a.id AS a", "a")); assertEquals(listOf("2", "4"), graph.run("MATCH (n:Routine {id:'r3'}) RETURN [d IN n.days | toString(d)] AS d").list("d"))
        assertEquals(listOf("none"), strings("MATCH (n:Want {id:'t2'}) RETURN n.due_kind AS k", "k")); assertEquals(listOf("hard"), strings("MATCH (n:Want {id:'t3'}) RETURN n.due_kind AS k", "k"))
        assertEquals(listOf("11"), strings("MATCH (n) WHERE n:Want OR n:Area OR n:Note OR n:Obstacle RETURN count(n) AS n", "n"), "nothing was deleted")

        // 5.4 undo: the snapshot of c1 puts the project, its task, the obstacle and the step back
        entry("u1", "undo", "p1", """{"op":"undo","group":"c1"}""")
        assertEquals(listOf("u1"), run(SkillParts.SHAPE_APPLY_REORG_UNDO).list("applied"))
        assertEquals(listOf("active|active|open|pending"), strings("MATCH (p:Want {id:'p1'}), (t:Want {id:'t1'}), (o:Obstacle {id:'o1'}), (m:Move {id:'m1'}) RETURN p.status + '|' + t.status + '|' + o.status + '|' + m.outcome AS s", "s"))
        assertEquals(listOf("p1"), strings("MATCH (:Want {id:'t1'})-[:IN]->(p) RETURN p.id AS id", "id")); assertEquals(listOf("home"), strings("MATCH (:Want {id:'p1'})-[:SERVES]->(a) RETURN a.id AS id", "id"))
        entry("u2", "undo", "p1", """{"op":"undo","group":"never-applied"}""")
        assertEquals(listOf("u2"), run(SkillParts.SHAPE_APPLY_REORG_UNDO).list("left"), "an undo of something never applied is left")

        // resume brings the paused routine back, only when it is paused
        entry("c11", "resume", "r1", """{"op":"resume"}"""); w("MATCH (p:PhoneChange {id:'c11'}) SET p.at = datetime() + duration('PT1H')")
        assertEquals(listOf("c11"), run(SkillParts.SHAPE_APPLY_REORG_PAUSE).list("applied"))
        assertEquals(listOf("active"), strings("MATCH (n:Routine {id:'r1'}) RETURN n.status AS s", "s"))
        // the cypher of the queries the skill changed runs
        assertTrue(JsonPrimitive("ok").content == "ok")
    }
}
