package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 31/6.2 and 6.4 The goal shapes and the goal apply script of skill 13 run from the skill's own text on a **disposable Neo4j 5 with APOC**, like [ReorgLiveTest] (same environment variables, same refusal of a
 * non-local address, skipped when JARVIS_NEO4J_TEST_URL is not set): set a goal (create, change, the cycle guard), link to a goal (replace, unlink, loop refused), record a review, and the reorg entries about goals
 * (terminate, achieve, move, reparent, a loop left, a non-goal not touched) with their snapshot and undo. Nothing is ever deleted.
 */
private fun QueryResult.list(col: String): List<String> {
    val i = fields.indexOf(col)
    if (i < 0) return emptyList()
    return rows.flatMap { row -> (row.getOrNull(i) as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull } ?: listOfNotNull((row.getOrNull(i) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull) }
}

class GoalsLiveTest {
    private val url = System.getenv("JARVIS_NEO4J_TEST_URL")
    private val user = System.getenv("JARVIS_NEO4J_TEST_USER") ?: "neo4j"
    private val password = System.getenv("JARVIS_NEO4J_TEST_PASSWORD") ?: ""

    @Test fun theGoalShapesAndTheGoalScriptDoWhatTheyPromiseOnARealNeo4j() = runBlocking {
        if (url.isNullOrBlank()) { println("GoalsLiveTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return@runBlocking }
        check(Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)) { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        suspend fun w(q: String, params: JsonObject = JsonObject(emptyMap())) = graph.run(q, params, write = true)
        suspend fun run(part: SkillPart, params: Map<String, Any?> = emptyMap()) = Templates.bind(part, "Europe/Berlin", "gemini:13", params).let { w(it.statement, it.params) }
        suspend fun strings(q: String, col: String) = graph.run(q).strings(col)
        val none: Map<String, Any?> = mapOf("body" to null, "visibility" to null, "horizon" to null, "target_date" to null, "measure" to null, "unit" to null, "target_value" to null, "current_value" to null, "status" to null, "review_every_days" to null, "title" to null, "area" to null, "parent" to null)
        suspend fun goal(id: String, vararg set: Pair<String, Any?>) = run(SkillParts.SHAPE_GOAL, none + mapOf("goal" to id) + set)
        suspend fun entry(id: String, target: String, values: String) = w("CREATE (:PhoneChange {id: '$id', status: 'new', kind: 'reorg', target: '$target', at: datetime() + duration('PT1H'), values: '$values'})")

        w("MATCH (n) DETACH DELETE n")
        // another live test may have left the schema (a unique Event id) behind: the scripts run here with one phone-chosen id per statement, so start without constraints
        w("CALL apoc.schema.assert({}, {})")
        w("""CREATE (:Archive {id:'archive'}) CREATE (:Area {id:'home', title:'Home', status:'active', visibility:'normal'}) CREATE (:Area {id:'life', title:'Life', status:'active', visibility:'normal'})
            CREATE (:Want:Project {id:'p1', status:'active', created_at: datetime('2026-11-01T00:00:00Z')}) CREATE (:Want:Routine {id:'r1', status:'active', created_at: datetime('2026-11-01T00:00:00Z')})""")

        // 6.2 set a goal: create, then change one field and keep the rest
        goal("g1", "title" to "Run a half marathon", "horizon" to "6m", "target_date" to "2027-03-01", "measure" to "km a week", "unit" to "km", "target_value" to 100, "current_value" to 30, "area" to "home")
        goal("g2", "title" to "Be fit", "horizon" to "1y", "area" to "home")
        goal("g3", "title" to "A long healthy life", "horizon" to "life", "area" to "life")
        goal("g4", "title" to "Swim", "horizon" to "6m", "area" to "home", "parent" to "g2")
        goal("g1", "current_value" to 40, "parent" to "g2")
        assertEquals(listOf("Run a half marathon|6m|40|home|g2"), strings("MATCH (g:Goal:Note {id:'g1'})-[:IN]->(a), (g)-[:ADVANCES]->(p) RETURN g.title + '|' + g.horizon + '|' + toString(g.current_value) + '|' + a.id + '|' + p.id AS s", "s"))
        assertEquals(listOf("2027-03-01"), strings("MATCH (g:Goal {id:'g1'}) RETURN toString(g.target_date) AS d", "d"))
        // the goal above never loops: g2 under g1 (g1 is under g2) is refused, the goal stays without a parent
        goal("g2", "parent" to "g1")
        assertEquals(emptyList(), strings("MATCH (g:Goal {id:'g2'})-[:ADVANCES]->(p) RETURN p.id AS id", "id"))
        assertEquals(listOf("home"), strings("MATCH (:Goal {id:'g1'})-[r:IN]->(a) RETURN a.id AS id", "id"), "one home")

        // link to a goal: replace, loop refused, unlink
        run(SkillParts.SHAPE_ADVANCE, mapOf("item" to "p1", "goal" to "g1")); run(SkillParts.SHAPE_ADVANCE, mapOf("item" to "r1", "goal" to "g4"))
        run(SkillParts.SHAPE_ADVANCE, mapOf("item" to "p1", "goal" to "g4"))
        assertEquals(listOf("g4"), strings("MATCH (:Project {id:'p1'})-[:ADVANCES]->(g) RETURN g.id AS id", "id"), "a Project advances one goal")
        assertEquals(emptyList(), run(SkillParts.SHAPE_ADVANCE, mapOf("item" to "g2", "goal" to "g4")).rows, "g4 is under g2: a loop gives no row")
        assertEquals(listOf("g4"), strings("MATCH (:Project {id:'p1'})-[:ADVANCES]->(g) RETURN g.id AS id", "id"))
        run(SkillParts.SHAPE_ADVANCE, mapOf("item" to "r1", "goal" to null))
        assertEquals(listOf("0"), strings("MATCH (:Routine {id:'r1'})-[r:ADVANCES]->() RETURN count(r) AS n", "n"))

        // 6.4 record a review: an Event ABOUT what was covered, and the dates
        run(SkillParts.SHAPE_REVIEW, mapOf("period" to "season", "title" to "Halfway", "body" to "On track", "focus" to listOf("long run"), "covered" to listOf("g1", "home")))
        assertEquals(listOf("1|1|1"), strings("MATCH (e:Event {type:'review', period:'season'})-[:ABOUT]->(x) WITH count(x) AS n MATCH (g:Goal {id:'g1'}) WHERE g.last_reviewed_at IS NOT NULL MATCH (a:Area {id:'home'}) WHERE a.reviewed_at IS NOT NULL RETURN '1|1|' + toString(n - 1) AS s", "s"))

        // the reorg entries about goals, with their snapshot and undo
        entry("a1", "g1", """{"op":"achieve"}"""); entry("t1", "g3", """{"op":"terminate","cascade":"keep","count":"0"}""")
        entry("m1", "g2", """{"op":"move","to":"life"}"""); entry("rp1", "g4", """{"op":"reparent","to":"g1"}"""); entry("bad1", "g2", """{"op":"reparent","to":"g1"}""")
        entry("noGoal", "p1", """{"op":"terminate","cascade":"close","count":"0","ids":""}""")
        run(SkillParts.SHAPE_REORG_SNAPSHOT)
        val r = run(SkillParts.SHAPE_APPLY_REORG_GOAL)
        assertEquals(setOf("a1", "t1", "m1", "rp1"), r.list("applied").toSet())
        assertEquals(listOf("bad1"), r.list("left"), "g1 already sits under g2, so g2 under g1 is a loop and is never written")
        assertEquals(listOf("achieved"), strings("MATCH (g:Goal {id:'g1'}) RETURN g.status AS s", "s")); assertEquals(listOf("dropped"), strings("MATCH (g:Goal {id:'g3'}) RETURN g.status AS s", "s"))
        assertEquals(listOf("life"), strings("MATCH (:Goal {id:'g2'})-[:IN]->(a) RETURN a.id AS id", "id")); assertEquals(listOf("g1"), strings("MATCH (:Goal {id:'g4'})-[:ADVANCES]->(g) RETURN g.id AS id", "id"))
        assertEquals(listOf("new"), strings("MATCH (p:PhoneChange {id:'noGoal'}) RETURN p.status AS s", "s"), "an entry about a Project is not the goal script's")
        assertEquals(listOf("active"), strings("MATCH (p:Project {id:'p1'}) RETURN p.status AS s", "s"))
        assertEquals(listOf("4"), strings("MATCH (g:Goal) RETURN count(g) AS n", "n"), "no goal was deleted")

        // undo: the move goes back to its home, the re-parent to no parent, the achieved goal is active again
        entry("u1", "g2", """{"op":"undo","group":"m1"}"""); entry("u2", "g4", """{"op":"undo","group":"rp1"}"""); entry("u3", "g1", """{"op":"undo","group":"a1"}""")
        assertEquals(setOf("u1", "u2", "u3"), run(SkillParts.SHAPE_APPLY_REORG_UNDO).list("applied").toSet())
        assertEquals(listOf("home"), strings("MATCH (:Goal {id:'g2'})-[:IN]->(a) RETURN a.id AS id", "id"))
        assertEquals(listOf("g2"), strings("MATCH (:Goal {id:'g4'})-[:ADVANCES]->(g) RETURN g.id AS id", "id"), "g4 was under g2 before the re-parent")
        assertEquals(listOf("active"), strings("MATCH (g:Goal {id:'g1'}) RETURN g.status AS s", "s"))
    }
}
