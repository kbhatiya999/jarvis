package com.kbhatiya999.jarvis.core.memory

/**
 * The 25 integrity checks of the PARA-close schema (docs/v3/06-para-schema.md section 11), the same Cypher as `lab/model.py` CHECKS.
 * Each one returns zero rows on a healthy graph. The importer runs them after it writes, so a bad import is reported rather than found later.
 */
object IntegrityChecks {
    class Check(val name: String, val cypher: String)

    /** One check's outcome: the ids (or values) of what broke it. */
    class Result(val name: String, val violations: List<String>) {
        val ok get() = violations.isEmpty()
    }

    private const val RANK = "{normal: 0, private: 1, vault: 2}"

    val all: List<Check> = listOf(
        Check("at most one home", "MATCH (n)-[r:IN]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id AS id"),
        Check("only Notes and containers have a home", "MATCH (n)-[:IN]->(c) WHERE NOT (n:Note OR n:Area OR n:Project OR n:Resource) AND NOT c:Archive RETURN n.id AS id"),
        Check("a home is a container", "MATCH (n)-[:IN]->(c) WHERE NOT (c:Area OR c:Project OR c:Resource OR c:Archive) RETURN n.id AS id"),
        Check("containers only live in the Archive", "MATCH (c)-[:IN]->(h) WHERE (c:Area OR c:Project OR c:Resource) AND NOT h:Archive RETURN c.id AS id"),
        Check("an archived item remembers when it was archived", "MATCH (n)-[r:IN]->(:Archive) WHERE r.at IS NULL RETURN n.id AS id"),
        Check("nothing active in an archived container", "MATCH (n)-[:IN]->(c)-[:IN]->(:Archive) WHERE NOT c:Archive AND NOT (n)-[:IN]->(:Archive) RETURN n.id AS id"),
        Check("Project has an outcome", "MATCH (p:Project) WHERE p.outcome IS NULL RETURN p.id AS id"),
        Check("Area has slug, charter, standard", "MATCH (a:Area) WHERE a.slug IS NULL OR a.charter IS NULL OR a.standard IS NULL RETURN a.id AS id"),
        Check("Area nesting is at most two levels", "MATCH (a:Area)-[:PART_OF*2..]->(:Area) RETURN a.id AS id"),
        Check("Appointment has starts_at", "MATCH (a:Appointment) WHERE a.starts_at IS NULL RETURN a.id AS id"),
        Check("hard deadline has due_at", "MATCH (w:Want {due_kind: 'hard'}) WHERE w.due_at IS NULL RETURN w.id AS id"),
        Check("declined has declined_at", "MATCH (w:Want {status: 'declined'}) WHERE w.declined_at IS NULL RETURN w.id AS id"),
        Check("Want label on every actionable node", "MATCH (n) WHERE (n:Project OR n:Task OR n:Routine OR n:Appointment) AND NOT n:Want RETURN n.id AS id"),
        Check("no DEPENDS_ON cycles", "MATCH (w:Want)-[:DEPENDS_ON*1..10]->(w) RETURN w.id AS id"),
        Check("superseded nodes are archived", "MATCH ()-[:SUPERSEDES]->(o) WHERE NOT (o)-[:IN]->(:Archive) RETURN o.id AS id"),
        Check(
            "derived nodes have provenance",
            "MATCH (n) WHERE (n:Obstacle OR n:Protocol OR n:Principle OR n:Dynamic OR n:Lesson OR (n:Note AND size(labels(n)) = 1)) AND NOT (n)-[:FROM]->() RETURN n.id AS id",
        ),
        Check(
            "no Event less private than what came from it",
            "WITH $RANK AS rank MATCH (n)-[:FROM]->(e:Event) WHERE rank[coalesce(n.visibility,'normal')] > rank[coalesce(e.visibility,'normal')] RETURN n.id AS id",
        ),
        Check("a State with a value expires", "MATCH (s:State) WHERE s.value IS NOT NULL AND s.expires_at IS NULL RETURN s.slot AS id"),
        Check("exactly seven State slots", "MATCH (s:State) WITH count(s) AS k WHERE k <> 7 RETURN toString(k) AS id"),
        Check("Moves are complete", "MATCH (m:Move) WHERE m.action IS NULL OR m.reason IS NULL OR m.origin IS NULL OR m.outcome IS NULL RETURN m.id AS id"),
        // Unlike the lab: text a person has looked at and judged not to be a secret (secret_reviewed) is allowed, so a false positive can be restored.
        Check(
            "no secret-shaped text",
            "MATCH (n) WHERE NOT coalesce(n.secret_reviewed, false) AND any(v IN [n.title, n.body] WHERE v IS NOT NULL AND (toLower(v) CONTAINS 'password' OR v =~ '.*\\\\d{12,}.*')) RETURN n.id AS id",
        ),
        Check("a Project's Area is an Area", "MATCH (p:Project)-[:SERVES]->(a) WHERE NOT a:Area RETURN p.id AS id"),
        Check(
            "an active self Dynamic has 3 pieces of evidence or is confirmed",
            "MATCH (d:Dynamic {scope: 'self', status: 'active'}) WHERE NOT coalesce(d.confirmed, false) AND COUNT { (d)-[:FROM]->() } < 3 RETURN d.id AS id",
        ),
        Check("ids are unique across labels", "MATCH (n) WHERE n.id IS NOT NULL WITH n.id AS id, count(*) AS k WHERE k > 1 RETURN id"),
        Check("Dynamic window times are minutes", "MATCH (d:Dynamic) WHERE d.after IS NOT NULL AND NOT d.after IS :: INTEGER RETURN d.id AS id"),
    )

    /**
     * 30/2.2 The contract checks ([ContractCheck]): where the graph and the skill's rules disagree (steps past their window, stale nudges, pending holds, unknown Capture statuses, unstamped recent writes,
     * hard deadlines in lead with no step, routines with no window). The same `MATCH` as the counts on Today. Unlike [all] these are not expected to be empty on a live graph (they measure drift), so they are
     * not part of [all] and the importer does not run them; the live test and the lab list them.
     */
    val contract: List<Check> = ContractCheck.specs.map { Check(it.label, it.idCypher) }

    /** Runs every check (reads only). A check that cannot run is reported as broken, not as passed. */
    suspend fun run(graph: GraphStore, only: List<Check> = all): List<Result> = only.map { c ->
        val rows = try {
            val r = graph.run(c.cypher)
            r.strings("id").ifEmpty { if (r.rows.isEmpty()) emptyList() else listOf("(${r.rows.size} rows)") }
        } catch (e: GraphException) {
            listOf("the check could not run: ${e.message}")
        }
        Result(c.name, rows)
    }
}
