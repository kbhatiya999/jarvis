package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import dev.freellm.ToolCall

/**
 * Runs against a **disposable** Neo4j 5 (not Aura): the Query API client, the schema setup, and every query and write template in
 * the bundled skill text. Skipped unless these are set (the test wipes the database, so it refuses a non-local address
 * unless JARVIS_NEO4J_TEST_WIPE=yes):
 *
 *   JARVIS_NEO4J_TEST_URL=http://127.0.0.1:17474  JARVIS_NEO4J_TEST_USER=neo4j  JARVIS_NEO4J_TEST_PASSWORD=...
 *
 * Start one with: docker run -d --rm -p 127.0.0.1:17474:7474 -e NEO4J_AUTH=neo4j/<password> neo4j:5-community
 */
class LiveNeo4jTest {
    private val url = System.getenv("JARVIS_NEO4J_TEST_URL")
    private val user = System.getenv("JARVIS_NEO4J_TEST_USER") ?: "neo4j"
    private val password = System.getenv("JARVIS_NEO4J_TEST_PASSWORD") ?: ""
    private val tz = "Asia/Kolkata"

    private var gemini = false
    private fun skill() = if (gemini) SkillText.gemini() else SkillText.build(tz, "name kb", "now", 8, thirdParty = false)

    /** The statement on the line that starts with [prefix] in the skill text. */
    private fun statement(prefix: String): String {
        val line = skill().lines().first { it.trimStart().startsWith(prefix) }
        val start = listOf("MATCH ", "CALL db", "CREATE (").map { line.indexOf(it) }.filter { it >= 0 }.min()
        return line.substring(start).substringBefore("   (").trim()
    }

    /** The Gemini text takes the timezone as the parameter tz, so every call carries it, as the skill tells the model to. */
    private fun obj(vararg p: Pair<String, Any>) = JsonObject(
        (p.toList() + (if (gemini) listOf("tz" to tz) else emptyList())).associate { (k, v) ->
            k to when (v) {
                is Number -> JsonPrimitive(v)
                is List<*> -> JsonArray(v.map { JsonPrimitive(it.toString()) })
                else -> JsonPrimitive(v.toString())
            }
        },
    )

    @Test fun thePhonesSkillRunsOnARealNeo4j() = runBlocking { gemini = false; runAll() }

    @Test fun theGeminiSkillRunsOnARealNeo4j() = runBlocking { gemini = true; runAll() }

    /**
     * 17/1.3 The Gemini skill's SETUP, run from its own text the way the skill tells Gemini to, on a database with no constraints, indexes or nodes:
     * status says empty, the check finds nothing, the statements and the seed make it ready, the check finds them all, and a second run changes nothing.
     */
    @Test fun theGeminiSkillSetsAnEmptyDatabaseUp() = runBlocking {
        if (url.isNullOrBlank()) { println("LiveNeo4jTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return@runBlocking }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        for (c in graph.run("SHOW CONSTRAINTS YIELD name").strings("name")) graph.run("DROP CONSTRAINT `$c`", write = true)
        for (i in graph.run("SHOW INDEXES YIELD name, type WHERE type <> 'LOOKUP' RETURN name").strings("name")) graph.run("DROP INDEX `$i`", write = true)

        val text = SkillText.gemini()
        fun line(label: String) = text.lines().first { it.startsWith("$label: ") }.substringAfter("$label: ")
        val statements = text.lines().dropWhile { !it.startsWith("SETUP STATEMENTS") }.drop(1).takeWhile { Regex("^\\d+\\. ").containsMatchIn(it) }.map { it.substringAfter(". ") }
        assertEquals(MemorySchema.ddl, statements, "the skill lists every setup statement, in order")

        val status = graph.run(line("SETUP STATUS"))
        assertEquals(listOf("0"), status.strings("nodes"), "an empty database")
        assertEquals(listOf("0"), graph.run(line("SETUP CHECK")).strings("present"))
        for (s in statements) graph.run(s, write = true)
        val seeded = graph.run(line("SETUP SEED"), write = true)
        assertEquals(listOf("archive"), seeded.strings("archive")); assertEquals(listOf("7"), seeded.strings("slots")); assertEquals(listOf("me"), seeded.strings("profile"))
        graph.run("CALL db.awaitIndexes(60)", write = true)
        assertEquals(listOf(MemorySchema.NAMES.size.toString()), graph.run(line("SETUP CHECK")).strings("present"), "every constraint and index exists")
        assertTrue(MemorySchema.state(graph).ready, "the profile read says ready")
        assertEquals("1", (graph.run(SkillText.PROFILE_QUERY).first("ready") as JsonPrimitive).content)

        // Forced again (a repair): nothing changes.
        for (s in statements) graph.run(s, write = true)
        graph.run(line("SETUP SEED"), write = true)
        assertEquals(listOf("9"), graph.run(line("SETUP STATUS")).strings("nodes"), "the Archive, seven State slots and the profile, still once each")
    }

    /** The journal, in a method of its own: runAll is near the size a JVM method may have. */
    private suspend fun journalCases(graph: Neo4jClient) {
        // 4d. The journal (09/1.3, 09/1.5): written with the phone's clock, only counted by the working set, read and sorted by the Gemini text alone, deleted with its readings.
        val journalAt = 1_800_000_000_000L
        val entry = Templates.bind(SkillParts.SHAPE_JOURNAL, tz, "phone", mapOf("text" to "A hard day at work", "mood" to listOf("tired", "calm"), "source" to "app", "visibility" to "private"), atMs = journalAt)
        assertEquals(listOf(entry.ids.single()), graph.run(entry.statement, entry.params, write = true).strings("id"))
        val stored = graph.run("MATCH (e:Event {id: \$id}) RETURN e.type AS type, e.title AS title, e.mood AS mood, e.visibility AS vis, e.by AS by, e.at.epochMillis AS ms", obj("id" to entry.ids.single()))
        assertEquals(listOf("journal"), stored.strings("type")); assertEquals(listOf("private"), stored.strings("vis")); assertEquals(listOf("phone"), stored.strings("by"))
        assertTrue("tired" in stored.first("mood").toString() && "calm" in stored.first("mood").toString(), "the mood words are kept as a list: ${stored.rows}")
        assertEquals(journalAt.toString(), stored.strings("ms").single(), "the entry has the time the phone wrote it, not the time it arrived")
        assertTrue(runCatching { graph.run(entry.statement, entry.params, write = true) }.isFailure, "a second send of the same entry is refused by the unique id")
        val vault = Templates.bind(SkillParts.SHAPE_JOURNAL, tz, "phone", mapOf("text" to "Only for me", "mood" to emptyList<String>(), "source" to "app", "visibility" to "vault"), atMs = journalAt + 1_000)
        graph.run(vault.statement, vault.params, write = true)
        suspend fun journalCounts() = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.readRow(graph, tz)!!, 0, "live", tz)
        journalCounts().let { assertEquals(1, it.unsortedJournal, "the vault entry is not counted"); assertEquals(journalAt + 1_000, it.lastJournalMs, "the last entry's time is known, its words are not") }
        if (gemini) {
            assertEquals(listOf("A hard day at work"), graph.run(statement("JOURNAL 1"), obj()).strings("words"), "the sort sees the private entry and never the vault one")
            val byGemini = graph.run(statement("- journal entry").replace("<the time>", "datetime({timezone: \$tz})"), obj("text" to "Told Gemini about my day", "mood" to emptyList<String>(), "source" to "gemini", "visibility" to "private"), write = true).strings("id").single()
            assertEquals(listOf("gemini:${SkillText.SKILL_VERSION}"), graph.run("MATCH (e:Event {id: \$id}) RETURN e.by AS by", obj("id" to byGemini)).strings("by"))
            graph.run("MATCH (e:Event {id: \$id}) DETACH DELETE e", obj("id" to byGemini), write = true)
        }
        val reading = Templates.bind(SkillParts.SHAPE_MOOD_READING, tz, "gemini:${SkillText.SKILL_VERSION}", mapOf("entry" to entry.ids.single(), "reading" to "tired but steady", "valence" to -1, "energy" to -1))
        assertEquals(listOf(reading.ids.single()), graph.run(reading.statement, reading.params, write = true).strings("id"))
        assertEquals("private", graph.run("MATCH (o:Event {id: \$id}) RETURN o.visibility AS v", obj("id" to reading.ids.single())).strings("v").single(), "a reading is as private as its entry")
        graph.run("CREATE (n:Lesson:Note {id: 'les-j', title: 'Rest helps', visibility: 'private', created_at: datetime(), updated_at: datetime()})", write = true)
        graph.run("MATCH (n {id: 'les-j'}), (e:Event {id: \$id}) CREATE (n)-[:FROM]->(e)", obj("id" to entry.ids.single()), write = true)
        if (gemini) assertTrue("tired but steady" in graph.run(statement("JOURNAL 2"), obj()).rows.toString(), "how they have been shows each entry's reading")
        val marked = Templates.bind(SkillParts.SHAPE_MARK_JOURNAL_SORTED, tz, "gemini:${SkillText.SKILL_VERSION}", mapOf("ids" to listOf(entry.ids.single())))
        assertEquals(listOf(entry.ids.single()), graph.run(marked.statement, marked.params, write = true).strings("id"))
        assertEquals(0, journalCounts().unsortedJournal, "a sorted entry leaves the pile")
        if (gemini) assertEquals(emptyList(), graph.run(statement("JOURNAL 1"), obj()).strings("words"))
        val del = Templates.bind(SkillParts.SHAPE_DELETE_JOURNAL, tz, "phone", mapOf("id" to entry.ids.single()))
        assertEquals(listOf(entry.ids.single()), graph.run(del.statement, del.params, write = true).strings("id"))
        assertEquals(0, graph.run("MATCH (e:Event) WHERE e.id = \$id OR e.id = \$reading RETURN e", obj("id" to entry.ids.single(), "reading" to reading.ids.single())).rows.size, "the entry and its reading are gone")
        assertEquals(1, graph.run("MATCH (n:Lesson {id: 'les-j'}) RETURN n").rows.size, "what was derived from it stays")
        assertEquals(0, graph.run("MATCH (:Lesson {id: 'les-j'})-[r:FROM]->() RETURN r").rows.size, "with the link to the deleted words gone")
        assertEquals(0, graph.run(del.statement, del.params, write = true).rows.size, "deleting again finds nothing")
        graph.run("MATCH (e:Event {type: 'journal'}) DETACH DELETE e", write = true)
        graph.run("MATCH (n:Lesson {id: 'les-j'}) DETACH DELETE n", write = true)
    }

    private suspend fun runAll() {
        if (url.isNullOrBlank()) { println("LiveNeo4jTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }

        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        graph.run("MATCH (n) DETACH DELETE n", write = true)

        // 1. Schema setup: runs, and is idempotent.
        val first = MemorySchema.apply(graph)
        assertEquals(first, MemorySchema.apply(graph))
        val state = MemorySchema.state(graph)
        assertTrue(state.ready && state.hasProfile, "$state")
        assertEquals(1 + 7 + 1L, state.nodes, "the Archive, seven State slots and the profile")

        // 2. A realistic little graph, the way the skill would file it.
        graph.run("MATCH (p:Person {id: 'me'}) SET p.name = 'kb', p.timezone = 'Asia/Kolkata', p.pronoun_subject = 'he', p.pronoun_object = 'him', p.pronoun_possessive = 'his', p.language = 'en-IN'", write = true)
        graph.run("CREATE (a:Area {id: 'health', slug: 'health', title: 'Health', standard: 'Health is looked after', charter: 'eating, sleep', default_visibility: 'normal', visibility: 'normal'})", write = true)
        graph.run("CREATE (a:Area {id: 'family', slug: 'family', title: 'Family', standard: 'Family is looked after', charter: 'family members', default_visibility: 'private', visibility: 'normal'})", write = true)

        // 3. The profile read the runtime makes before every run.
        val profile = graph.run(SkillText.PROFILE_QUERY)
        assertEquals("kb", (profile.first("name") as JsonPrimitive).content)
        assertEquals("1", (profile.first("ready") as JsonPrimitive).content, "a set-up database says it is ready")

        // 4. The write templates from the skill text.
        val captured = graph.run(statement("- capture:"), obj("text" to "I should drink more water"), write = true)
        val eventId = captured.strings("e.id").single()
        val filed = graph.run(statement("- file a Task"), obj("home" to "health", "event" to eventId, "title" to "Drink water"), write = true)
        val taskId = filed.strings("n.id").single()
        assertEquals("true", (filed.counters!!["containsUpdates"] as JsonPrimitive).content)
        val inHome = graph.run("MATCH (n:Task:Want:Note {id: \$id})-[:IN]->(c) RETURN c.id AS home, n.visibility AS vis, exists((n)-[:FROM]->(:Event {id: \$e})) AS from", obj("id" to taskId, "e" to eventId))
        assertEquals("health", inHome.strings("home").single())
        assertEquals("normal", inHome.strings("vis").single())

        val familyTask = graph.run(statement("- file a Task"), obj("home" to "family", "event" to eventId, "title" to "Call Mom"), write = true).strings("n.id").single()
        assertEquals("private", graph.run("MATCH (n {id: \$id}) RETURN n.visibility AS v", obj("id" to familyTask)).strings("v").single(), "a new node takes its home's default visibility")
        // A private note came from those words, so the words become private too (no Event is less private than what came from it).
        graph.run(statement("- keep raw words private"), obj("event" to eventId, "visibility" to "private"), write = true)

        val planAt = (if (gemini) "datetime({timezone: \$tz})" else "datetime({timezone: 'Asia/Kolkata'})") + " + duration('PT3H')"
        graph.run(statement("- plan a step").replace("<the time>", planAt), obj("want" to taskId, "what" to "Check in at lunch", "action" to "check-in"), write = true)
        graph.run(statement("- log a talk"), obj("about" to taskId, "action" to "coach-toward", "origin" to "noticed", "why" to "the deadline is close"), write = true)
        graph.run(statement("- log a talk"), obj("about" to "me", "action" to "hold", "origin" to "noticed", "why" to "everything is on track"), write = true)
        val by = graph.run("MATCH (m:Move) RETURN collect(DISTINCT m.by) AS by").first("by").toString()
        assertTrue((if (gemini) "gemini:${SkillText.SKILL_VERSION}" else "phone-skill") in by, "every Move says who wrote it: $by")

        // 4b. Re-timing, a reminder with no home, and cancelling a step: once from the skill's own line (what Gemini does), once through Templates (what the phone's edit lane runs).
        suspend fun moves(want: String) = graph.run("MATCH (m:Move)-[:ABOUT]->(:Want {id: \$w}) RETURN m.outcome AS outcome, m.id AS id ORDER BY m.at", obj("w" to want))
        assertEquals(2, moves(taskId).strings("outcome").count { it == "pending" }, "the planned step and the logged talk are pending")
        val textual = graph.run(statement("- postpone a planned step").replace("<the time>", "datetime({timezone: " + (if (gemini) "\$tz" else "'Asia/Kolkata'") + "}) + duration('PT9H')"),
            obj("want" to taskId, "action" to "check-in", "what" to "moved to tonight"), write = true)
        assertEquals("2", textual.strings("snoozed").single(), "both pending steps of the want were snoozed: ${textual.rows}")
        assertEquals(2, moves(taskId).strings("outcome").count { it == "snoozed" })
        val at = System.currentTimeMillis() + 12 * 3_600_000L
        val bound = Templates.bind(SkillParts.SHAPE_POSTPONE, tz, "phone-skill", mapOf("want" to taskId, "action" to "check-in", "what" to "moved to tomorrow", "fit" to "anywhere"), atMs = at)
        assertEquals("1", graph.run(bound.statement, bound.params, write = true).strings("snoozed").single(), "the textual step was the one pending step left")
        assertEquals(at.toString(), graph.run("MATCH (w:Want {id: \$w}) RETURN w.next_nudge_at.epochMillis AS ms", obj("w" to taskId)).strings("ms").single(), "the want's next nudge is the new time")
        val newMove = bound.ids.single()
        assertEquals("pending", graph.run("MATCH (m:Move {id: \$id}) RETURN m.outcome AS o", obj("id" to newMove)).strings("o").single())
        // Sent again (a retry after a lost answer): the ids are the same, so the second copy is refused and nothing doubles.
        assertTrue(runCatching { graph.run(bound.statement, bound.params, write = true) }.isFailure, "a second send of the same write is refused by the unique id")
        assertEquals(1, graph.run("MATCH (m:Move {id: \$id}) RETURN m", obj("id" to newMove)).rows.size)
        // A reminder with nothing planned: the words are captured, a Task goes in the inbox from them, and a step is planned.
        val said = graph.run(statement("- capture:"), obj("text" to "remind me to call about the device purchase"), write = true).strings("e.id").single()
        val inbox = Templates.bind(SkillParts.SHAPE_FILE_INBOX, tz, "phone-skill", mapOf("event" to said, "title" to "Call about the device purchase"))
        val reminderId = graph.run(inbox.statement, inbox.params, write = true).strings("id").single()
        assertEquals(inbox.ids.single(), reminderId)
        assertEquals(0, graph.run("MATCH (n:Task {id: \$id})-[:IN]->() RETURN n", obj("id" to reminderId)).rows.size, "no home: it is in the inbox")
        assertTrue(graph.run("MATCH (n:Task {id: \$id})-[:FROM]->(e:Event {id: \$e}) RETURN n", obj("id" to reminderId, "e" to said)).rows.isNotEmpty())
        assertTrue("Call about the device purchase" in graph.run(statement("INBOX"), obj()).strings("title"), "the inbox query lists it")
        val remindAt = System.currentTimeMillis() + 3_600_000L
        val plan = Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone-skill", mapOf("want" to reminderId, "action" to "remind", "what" to "call about the device purchase", "fit" to "anywhere"), atMs = remindAt)
        graph.run(plan.statement, plan.params, write = true)
        assertEquals(remindAt.toString(), graph.run("MATCH (w:Want {id: \$w}) RETURN w.next_nudge_at.epochMillis AS ms", obj("w" to reminderId)).strings("ms").single())
        val cancel = Templates.bind(SkillParts.SHAPE_CANCEL_TALK, tz, "phone-skill", mapOf("want" to reminderId))
        assertEquals("1", graph.run(cancel.statement, cancel.params, write = true).strings("dismissed").single())
        assertEquals(1, graph.run("MATCH (w:Want {id: \$w}) WHERE w.next_nudge_at IS NULL RETURN w.id AS id", obj("w" to reminderId)).rows.size, "the want stays, with no step planned")
        assertEquals("active", graph.run("MATCH (w:Want {id: \$w}) RETURN w.status AS s", obj("w" to reminderId)).strings("s").single())

        journalCases(graph)

        // 5. Every read, on that graph. They must run, and the ones that should find something do.
        suspend fun read(prefix: String, vararg params: Pair<String, Any>) = graph.run(statement(prefix), obj(*params))
        val today3 = read("TODAY 3")
        assertTrue("Drink water" in today3.strings("title"), "an active Task shows in today's list: ${today3.rows}")
        read("TODAY 1"); read("TODAY 2"); read("MISSED"); read("SLIPPING")
        val checkin = read("CHECKIN")
        assertTrue(checkin.strings("title").isNotEmpty(), "an active Task with a never-asked Move is a check-in candidate")
        assertTrue(read("RECALL", "q" to "water").strings("title").contains("Drink water"), "full-text recall finds a normal Task")
        assertFalse(read("RECALL", "q" to "Mom").strings("title").contains("Call Mom"), "recall is normal-only: the private Task is hidden")
        read("BELIEFS")
        // What was said lately and what is still unsorted: the raw words captured above have a Task filed FROM them.
        val fresh = read("FRESH")
        assertTrue(fresh.strings("words").contains("I should drink more water"), "${fresh.rows}")
        val raw = graph.run(statement("- capture:"), obj("text" to "remember the dentist sometime"), write = true).strings("e.id").single()
        assertEquals("1", read("UNSORTED COUNT").strings("raw").single(), "the words with nothing filed from them are unsorted")
        read("INBOX")
        graph.run(statement("- mark sorted"), obj("ids" to listOf(raw)), write = true)
        assertEquals("0", read("UNSORTED COUNT").strings("raw").single(), "marked sorted, they leave the pile")
        graph.run(statement("- keep raw words private"), obj("event" to raw, "visibility" to "private"), write = true)
        assertEquals("private", graph.run("MATCH (e:Event {id: \$id}) RETURN e.visibility AS v", obj("id" to raw)).strings("v").single())
        val why = read("WHY")
        assertTrue(why.strings("reason").contains("Check in at lunch"), "the planned Move is what 'why' shows: ${why.rows}")

        // 6. A result, then the A1 guard sees nothing slipping and the task is done.
        graph.run(statement("- result the user reported"), obj("want" to taskId, "outcome" to "done", "note" to "kb said it is done"), write = true)
        val done = graph.run("MATCH (w:Want {id: \$id}) RETURN w.status AS s", obj("id" to taskId))
        assertEquals("done", done.strings("s").single())
        assertFalse("Drink water" in read("TODAY 3").strings("title"), "a done Task leaves today's list")

        // 7. Archiving is moving: the node is out of the reads and remembers where it was.
        graph.run(statement("- archive:"), obj("id" to familyTask), write = true)
        val archived = graph.run("MATCH (n {id: \$id})-[r:IN]->(a:Archive) RETURN r.from AS from", obj("id" to familyTask))
        assertEquals("family", archived.strings("from").single())
        assertEquals(0, graph.run("MATCH (n {id: \$id})-[:IN]->(c) WHERE NOT c:Archive RETURN n", obj("id" to familyTask)).rows.size)

        // 7b. What the phone writes itself and reads in one go: the raw words it captures and the working set.
        val phoneWords = com.kbhatiya999.jarvis.core.memory.local.SaidWords.said("phone-1", "my password is 1234", 1_800_000_000_000, "voice")
        assertEquals(listOf("phone-1"), graph.run(phoneWords.statement, phoneWords.params, write = true).strings("id"))
        assertEquals(listOf("phone-1"), graph.run(phoneWords.statement, phoneWords.params, write = true).strings("id"), "sent twice, kept once")
        assertEquals(1, graph.run("MATCH (e:Event {id: 'phone-1'}) RETURN e.title AS t, e.by AS by").rows.size)
        assertEquals("[secret withheld]", graph.run("MATCH (e:Event {id: 'phone-1'}) RETURN e.title AS t").strings("t").single())
        val row = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.readRow(graph, tz)
        assertNotNull(row, "the working set's one read returns a row")
        val ws = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(row, 0, "live", tz)
        assertTrue(ws.ready && ws.profile["name"] == "kb", "$ws")
        assertTrue(ws.list("fresh").isNotEmpty(), "what was said lately: ${ws.sections}")
        if (!gemini) assertEquals(0, graph.run("MATCH (n) WHERE n.by STARTS WITH 'gemini' RETURN n").rows.size)
        // The app fills a missing profile timezone and never overwrites one: the same statement twice, with another zone the second time.
        graph.run("MATCH (p:Person {id: 'me'}) REMOVE p.timezone", write = true)
        val tzWrite = com.kbhatiya999.jarvis.core.memory.local.ProfileWrites.timezone("Asia/Kolkata", 1_800_000_000_000)
        assertEquals(listOf("me"), graph.run(tzWrite.statement, tzWrite.params, write = true).strings("id"), "the profile exists, so the outbox counts it as sent")
        assertEquals("Asia/Kolkata", graph.run("MATCH (p:Person {id: 'me'}) RETURN p.timezone AS tz").strings("tz").single())
        val other = com.kbhatiya999.jarvis.core.memory.local.ProfileWrites.timezone("Europe/Berlin", 1_800_000_100_000)
        assertEquals(listOf("me"), graph.run(other.statement, other.params, write = true).strings("id"))
        assertEquals("Asia/Kolkata", graph.run("MATCH (p:Person {id: 'me'}) RETURN p.timezone AS tz").strings("tz").single(), "a value that is there is left alone")
        // The catalogue the phone searches by words: every filed item and Area by title, an archived item marked so, and never the vault.
        graph.run("CREATE (n:Note {id: 'vault-1', title: 'Bank PIN hint', visibility: 'vault'})", write = true)
        val catalogue = com.kbhatiya999.jarvis.core.memory.local.Catalogue.read(graph)
        val byId = catalogue.associateBy { it.id }
        assertEquals("Health", byId[taskId]?.home, "$catalogue")
        assertTrue("Task" in byId.getValue(taskId).kinds && "Want" !in byId.getValue(taskId).kinds)
        assertTrue(byId.getValue(familyTask).archived && byId.getValue(familyTask).home == null, "archived: ${byId[familyTask]}")
        assertEquals("private", byId.getValue(familyTask).visibility)
        assertTrue("health" in byId && "me" in byId, "Areas and people are in it")
        assertFalse("vault-1" in byId, "the vault never leaves the graph")
        graph.run("MATCH (n {id: 'vault-1'}) DELETE n", write = true)
        // What the phone senses: a State value with its expiry, and the old value archived as an observation when it changes.
        val sensed = com.kbhatiya999.jarvis.core.memory.local.SenseWriter.write("focus", "do not disturb", 1_800_003_600_000, 1_800_000_000_000, "obs-live-1")
        assertEquals(listOf("focus"), graph.run(sensed.statement, sensed.params, write = true).strings("id"))
        val cleared = com.kbhatiya999.jarvis.core.memory.local.SenseWriter.write("focus", null, null, 1_800_000_100_000, "obs-live-2")
        graph.run(cleared.statement, cleared.params, write = true)
        assertEquals("do not disturb", graph.run("MATCH (e:Event {id: 'obs-live-2'}) RETURN e.value AS v").strings("v").single(), "the ended value is kept as an observation")
        assertEquals(0, graph.run("MATCH (s:State {slot: 'focus'}) WHERE s.value IS NOT NULL RETURN s").rows.size)
        // The integrity checks hold after everything the skill and the phone wrote.
        val broken = IntegrityChecks.run(graph).filter { !it.ok && it.name != "exactly seven State slots" }
        assertTrue(broken.isEmpty(), "integrity: ${broken.map { it.name + " " + it.violations }}")
        // A set-up database takes the later indexes once, and again without harm.
        MemorySchema.upgrade(graph, 1); MemorySchema.upgrade(graph, 1)

        // 8. The tools, on the live graph: the schema, a refused write in read mode, a third party's view.
        val tools = GraphTools(graph, GraphPolicy(thirdParty = false))
        val schema = tools.execute(ToolCall("s", "get-schema", JsonObject(emptyMap())))
        assertFalse(schema.isError); assertTrue("Area" in schema.text && "IN" in schema.text, schema.text)
        val serverRefuses = runCatching { graph.run("CREATE (n:Nope)", write = false) }
        assertTrue(serverRefuses.isFailure, "the server itself refuses a write sent as a read")
        val third = GraphTools(graph, GraphPolicy(thirdParty = true))
        val seen = third.execute(ToolCall("r", "read-cypher", obj("query" to "MATCH (n:Task) WHERE n.visibility IN ['normal','private'] RETURN n")))
        assertFalse(seen.isError); assertFalse("Call Mom" in seen.text, "a private node is withheld from a third party")
        assertNotNull(seen.text)
    }

    @Test fun theExportReadsAnOldLayoutGraphWithTemporalValuesOnARealNeo4j() = runBlocking {
        if (url.isNullOrBlank()) { println("LiveNeo4jTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return@runBlocking }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        // An old-layout graph has a profile but no Archive: the profile read says it is not ready, and names the user all the same.
        graph.run("CREATE (:Person {id: 'me', name: 'kb'})", write = true)
        val before = graph.run(SkillText.PROFILE_QUERY)
        assertEquals("0", (before.first("ready") as JsonPrimitive).content); assertEquals("kb", (before.first("name") as JsonPrimitive).content)
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        // The old layout in miniature: named-zone datetimes, a date, a list, a private Event, and the skill's own nodes.
        graph.run(
            "CREATE (s:Sphere {name:'health'}) CREATE (i:Intention {id:'i1', text:'Drink water', status:'active', cadence_days:[1,2,3], " +
                "deadline: datetime({timezone:'Asia/Kolkata'}), time_anchor: localdatetime('2026-12-01T09:00')}) " +
                "CREATE (e:Event {id:'e1', text:'said it', type:'said', at: datetime({timezone:'Asia/Kolkata'}), when_from: date('2026-11-20')}) " +
                "CREATE (p:Event {id:'e2', text:'a private thing', private: true, visibility:'private'}) " +
                "CREATE (t:Topic {name:'water'}) CREATE (c:JarvisConfig {version: 9, instructions: 'SKILL TEXT'}) CREATE (m:Migration {id:'s1-001'}) " +
                "CREATE (i)-[:IN_SPHERE]->(s) CREATE (e)-[:ABOUT {reason:'r'}]->(i) CREATE (p)-[:ABOUT]->(i) CREATE (i)-[:TAGGED]->(t) CREATE (e)-[:TAGGED]->(t)",
            write = true,
        )
        for (includePrivate in listOf(false, true)) {
            val r = MemoryExport.run(graph, includePrivate, "now")
            val j = Json.parseToJsonElement(r.json).jsonObject
            val nodes = j["nodes"]!!.jsonObject
            assertTrue("JarvisConfig" !in nodes && "Migration" !in nodes, "the skill's own nodes are never exported")
            val i = nodes["Intention"]!!.jsonArray.single().jsonObject["props"]!!.jsonObject
            assertTrue((i["deadline"] as JsonPrimitive).isString && "T" in (i["deadline"] as JsonPrimitive).content, "a named-zone datetime is text: $i")
            assertTrue((i["time_anchor"] as JsonPrimitive).isString, "a local datetime is text")
            assertEquals(3, (i["cadence_days"] as JsonArray).size, "a list stays a list")
            val e1 = nodes["Event"]!!.jsonArray.map { it.jsonObject["props"]!!.jsonObject }.first { (it["id"] as JsonPrimitive).content == "e1" }
            assertEquals("2026-11-20", (e1["when_from"] as JsonPrimitive).content, "a date is text")
            val events = nodes["Event"]!!.jsonArray.size
            assertEquals(if (includePrivate) 2 else 1, events, "the private Event is only there when asked for")
            assertEquals(3 + events, r.nodes, "sphere, intention, topic and the events")
            assertEquals(if (includePrivate) 2 else 3, r.leftOut, "the two system nodes, and the private Event when it is not asked for")
            val rels = j["relationships"]!!.jsonArray
            assertEquals(if (includePrivate) 5 else 4, rels.size, "a relationship from a left-out Event is dropped with it")
            // Two ABOUT links exist (from e1, with a reason, and from the private e2, without): take the one with properties, whatever the export order.
            val about = rels.first { (it.jsonArray[0] as JsonPrimitive).content == "ABOUT" && it.jsonArray.size > 3 }.jsonArray
            assertEquals("r", ((about[3] as JsonObject)["reason"] as JsonPrimitive).content)
        }
    }

    @Test fun theLayoutOfADatabaseIsRecognisedOnARealNeo4j() = runBlocking {
        if (url.isNullOrBlank()) { println("LiveNeo4jTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return@runBlocking }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        assertEquals(MemorySchema.Layout.EMPTY, MemorySchema.state(graph).layout)
        graph.run("CREATE (:Sphere {name:'health'}), (:Intention {id:'i'}), (:Migration {id:'m'}), (:Person {id:'me'})", write = true)
        val old = MemorySchema.state(graph)
        assertEquals(MemorySchema.Layout.OLD, old.layout); assertEquals(3L, old.oldNodes); assertFalse(old.ready)
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        MemorySchema.apply(graph)
        assertEquals(MemorySchema.Layout.JARVIS, MemorySchema.state(graph).layout)
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        graph.run("CREATE (:Recipe {name:'dal'})", write = true)
        assertEquals(MemorySchema.Layout.OTHER, MemorySchema.state(graph).layout)
    }
}
