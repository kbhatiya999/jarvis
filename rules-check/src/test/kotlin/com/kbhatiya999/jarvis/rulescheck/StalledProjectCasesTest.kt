package com.kbhatiya999.jarvis.rulescheck

import com.kbhatiya999.jarvis.core.memory.ContractCheck
import com.kbhatiya999.jarvis.core.memory.SkillParts
import com.kbhatiya999.jarvis.core.memory.StalledProjects
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import org.neo4j.configuration.GraphDatabaseSettings
import org.neo4j.dbms.api.DatabaseManagementService
import org.neo4j.dbms.api.DatabaseManagementServiceBuilder
import org.neo4j.graphdb.GraphDatabaseService
import org.neo4j.graphdb.Transaction
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 25-one-rulebook step 1 (handover 145/40.119):
 * One table of invented projects checked against all four copies of the "stalled project" rule
 * on a throwaway local embedded Neo4j Community 5.26.4 database (never any real DB, never shipped):
 *
 * 1. Kotlin rule: [StalledProjects.isStalled]
 * 2. Health check query: [ContractCheck.PROJECT_NO_TASK] (`idCypher`)
 * 3. Cached next-action count: [Catalogue.QUERY] (`next_actions`)
 * 4. Gemini skill audit query: [SkillParts.Q_AUDIT] (`stalled_projects`)
 *
 * Known differences are explicitly declared on each row so any new difference fails immediately
 * and any fixed difference also flags its stale declaration for removal.
 */
class StalledProjectCasesTest {

    private enum class TimeSlot { NONE, FUTURE, PAST }

    private data class ChildFixture(
        val id: String,
        val kind: String, // "Task", "Routine", or "Appointment"
        val status: String,
        val waitingOn: String? = null,
        val wakeAt: TimeSlot = TimeSlot.NONE,
        val startsAt: TimeSlot = TimeSlot.NONE,
        val linkViaServes: Boolean = false,
        val archived: Boolean = false,
    )

    private data class StalledCase(
        val id: String,
        val projectStatus: String = "active",
        val visibility: String = "normal",
        val projectWaitingOn: String? = null,
        val projectArchived: Boolean = false,
        val children: List<ChildFixture> = emptyList(),
        /** Expected result of [StalledProjects.isStalled] (null when caller filters status/archive). */
        val expectedKotlin: Boolean?,
        /** Expected membership in [ContractCheck.PROJECT_NO_TASK]. */
        val expectedHealth: Boolean,
        /** Expected `next_actions` count from [Catalogue.QUERY] (null when row is omitted). */
        val expectedNextActions: Int?,
        /** Expected membership in [SkillParts.Q_AUDIT]'s `stalled_projects`. */
        val expectedAudit: Boolean,
        /** Non-empty only when one of the queries has a documented known difference vs [expectedKotlin]. */
        val knownDiff: String? = null,
    )

    private val cases: List<StalledCase> = listOf(
        StalledCase(
            id = "bare_active",
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "active_task",
            children = listOf(ChildFixture("t_active", "Task", status = "active")),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "active_routine",
            children = listOf(ChildFixture("r_active", "Routine", status = "active")),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "done_task_only",
            children = listOf(ChildFixture("t_done", "Task", status = "done")),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "dropped_task_only",
            children = listOf(ChildFixture("t_dropped", "Task", status = "dropped")),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "waiting_child_with_wake",
            children = listOf(
                ChildFixture("t_wait_wake", "Task", status = "waiting", waitingOn = "Vendor", wakeAt = TimeSlot.FUTURE),
            ),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "waiting_child_no_wake",
            children = listOf(
                ChildFixture("t_wait_nowake", "Task", status = "waiting", waitingOn = "Bank"),
            ),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "paused_child_future_wake",
            children = listOf(
                ChildFixture("t_paused_fut", "Task", status = "waiting", waitingOn = "paused", wakeAt = TimeSlot.FUTURE),
            ),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = false,
            knownDiff = "Q_AUDIT ignores paused state on children",
        ),
        StalledCase(
            id = "paused_child_past_wake",
            children = listOf(
                ChildFixture("t_paused_past", "Task", status = "waiting", waitingOn = "paused", wakeAt = TimeSlot.PAST),
            ),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "paused_child_no_wake",
            children = listOf(
                ChildFixture("t_paused_nowake", "Task", status = "waiting", waitingOn = "paused"),
            ),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 1,
            expectedAudit = false,
        ),
        StalledCase(
            id = "project_waiting_on_someone",
            projectWaitingOn = "Supplier",
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 0,
            expectedAudit = true,
            knownDiff = "Q_AUDIT ignores project.waiting_on; next_actions counts child Tasks/Routines only",
        ),
        StalledCase(
            id = "project_waiting_on_paused",
            projectWaitingOn = "paused",
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "upcoming_appt_in",
            children = listOf(
                ChildFixture("a_in_fut", "Appointment", status = "active", startsAt = TimeSlot.FUTURE),
            ),
            expectedKotlin = false,
            expectedHealth = false,
            expectedNextActions = 0,
            expectedAudit = true,
            knownDiff = "Q_AUDIT ignores upcoming Appointments; next_actions counts child Tasks/Routines only",
        ),
        StalledCase(
            id = "upcoming_appt_serves",
            children = listOf(
                ChildFixture(
                    id = "a_serves_fut",
                    kind = "Appointment",
                    status = "active",
                    startsAt = TimeSlot.FUTURE,
                    linkViaServes = true,
                ),
            ),
            expectedKotlin = false,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
            knownDiff = "ContractCheck.PROJECT_NO_TASK matches Appointment-[:IN] only (not [:SERVES]); Q_AUDIT ignores Appointments; next_actions counts child Tasks/Routines only",
        ),
        StalledCase(
            id = "past_appt_in",
            children = listOf(
                ChildFixture("a_in_past", "Appointment", status = "active", startsAt = TimeSlot.PAST),
            ),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "cancelled_upcoming_appt_in",
            children = listOf(
                ChildFixture("a_cancelled", "Appointment", status = "cancelled", startsAt = TimeSlot.FUTURE),
            ),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "archived_upcoming_appt_in",
            children = listOf(
                ChildFixture("a_archived", "Appointment", status = "active", startsAt = TimeSlot.FUTURE, archived = true),
            ),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 0,
            expectedAudit = true,
        ),
        StalledCase(
            id = "archived_active_task",
            children = listOf(
                ChildFixture("t_archived", "Task", status = "active", archived = true),
            ),
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = 1,
            expectedAudit = false,
            knownDiff = "Catalogue.QUERY next_actions and Q_AUDIT do not exclude archived children",
        ),
        StalledCase(
            id = "vault_bare_active",
            visibility = "vault",
            expectedKotlin = true,
            expectedHealth = true,
            expectedNextActions = null,
            expectedAudit = false,
            knownDiff = "Catalogue.QUERY and Q_AUDIT exclude visibility='vault'; ContractCheck.PROJECT_NO_TASK includes it",
        ),
        StalledCase(
            id = "archived_project",
            projectArchived = true,
            expectedKotlin = null,
            expectedHealth = false,
            expectedNextActions = 0,
            expectedAudit = false,
        ),
        StalledCase(
            id = "paused_project",
            projectStatus = "waiting",
            projectWaitingOn = "paused",
            expectedKotlin = null,
            expectedHealth = false,
            expectedNextActions = 0,
            expectedAudit = false,
        ),
    )

    @Test
    fun stalledProjectCasesMatchAllFourCopies() {
        assertNoRealDbEnvVars()

        val nowInstant = Instant.now()
        val nowMs = nowInstant.toEpochMilli()
        val futureZdt = ZonedDateTime.ofInstant(nowInstant.plus(Duration.ofDays(30)), ZoneOffset.UTC)
        val pastZdt = ZonedDateTime.ofInstant(nowInstant.minus(Duration.ofDays(30)), ZoneOffset.UTC)
        val futureMs = futureZdt.toInstant().toEpochMilli()
        val pastMs = pastZdt.toInstant().toEpochMilli()

        val failures = mutableListOf<String>()

        withTempNeo4j { db ->
            seedGraph(db, futureZdt, pastZdt)

            val healthIds = queryHealthStalledIds(db)
            val nextActionsByProject = queryCatalogueNextActions(db)
            val auditIds = queryAuditStalledIds(db)

            for (c in cases) {
                val projectId = "p_${c.id}"
                val catalogue = buildCatalogueEntries(c, projectId, futureMs, pastMs)
                val projectEntry = catalogue.first { it.id == projectId }

                val actualKotlin: Boolean? = if (c.expectedKotlin != null) {
                    StalledProjects.isStalled(projectEntry, catalogue, nowMs)
                } else {
                    null
                }
                val actualHealth = projectId in healthIds
                val actualNextActions = nextActionsByProject[projectId]
                val actualAudit = projectId in auditIds

                val diffNote = c.knownDiff?.let { " [knownDiff: $it]" } ?: ""
                println(
                    "CASE ${c.id}: kotlin=${actualKotlin ?: "skip"} " +
                        "health=$actualHealth " +
                        "next_actions=${actualNextActions ?: "omitted"} " +
                        "audit=$actualAudit$diffNote",
                )

                if (actualKotlin != c.expectedKotlin) {
                    failures += "${c.id}: kotlin expected ${c.expectedKotlin}, got $actualKotlin"
                }
                if (actualHealth != c.expectedHealth) {
                    failures += "${c.id}: health (ContractCheck.PROJECT_NO_TASK) expected ${c.expectedHealth}, got $actualHealth"
                }
                if (actualNextActions != c.expectedNextActions) {
                    failures += "${c.id}: next_actions (Catalogue.QUERY) expected ${c.expectedNextActions}, got $actualNextActions"
                }
                if (actualAudit != c.expectedAudit) {
                    failures += "${c.id}: audit (SkillParts.Q_AUDIT) expected ${c.expectedAudit}, got $actualAudit"
                }

                // Ensure every declared knownDiff actually describes a real mismatch so fixed diffs are cleaned up.
                if (c.knownDiff != null) {
                    val hasAnyMismatch =
                        (c.expectedKotlin != null && actualHealth != c.expectedKotlin) ||
                            (c.expectedKotlin != null && actualAudit != c.expectedKotlin) ||
                            (c.expectedKotlin == true && (actualNextActions ?: 0) > 0) ||
                            (c.expectedKotlin == false && actualNextActions == 0) ||
                            (c.visibility == "vault" && actualNextActions == null)
                    if (!hasAnyMismatch) {
                        failures += "${c.id}: knownDiff declared but all checked copies matched expectedKotlin=${c.expectedKotlin}"
                    }
                }
            }
        }

        assertTrue(
            failures.isEmpty(),
            "Stalled-project rule check failed (${failures.size} mismatch(es)):\n" + failures.joinToString("\n"),
        )
        assertEquals(cases.map { it.id }.toSet().size, cases.size, "Duplicate case ids in table")
    }

    private fun assertNoRealDbEnvVars() {
        val forbidden = listOf(
            "JARVIS_EVAL_NEO4J_URL",
            "JARVIS_EVAL_NEO4J_USER",
            "JARVIS_EVAL_NEO4J_PASSWORD",
            "NEO4J_URI",
            "NEO4J_USERNAME",
            "NEO4J_PASSWORD",
        )
        val present = forbidden.filter { !System.getenv(it).isNullOrBlank() }
        assertTrue(present.isEmpty(), "Refusing to run with DB environment variables set: ${present.joinToString(", ")}")
    }

    private fun withTempNeo4j(block: (GraphDatabaseService) -> Unit) {
        val dbDir = Files.createTempDirectory("jarvis-rules-check-")
        var dbms: DatabaseManagementService? = null
        try {
            dbms = DatabaseManagementServiceBuilder(dbDir).build()
            val db = dbms.database(GraphDatabaseSettings.DEFAULT_DATABASE_NAME)
            block(db)
        } finally {
            try {
                dbms?.shutdown()
            } finally {
                dbDir.toFile().deleteRecursively()
            }
        }
    }

    private fun <T> withTx(db: GraphDatabaseService, block: (Transaction) -> T): T {
        val tx = db.beginTx()
        try {
            val out = block(tx)
            tx.commit()
            return out
        } finally {
            tx.close()
        }
    }

    private fun seedGraph(db: GraphDatabaseService, future: ZonedDateTime, past: ZonedDateTime) {
        withTx(db) { tx ->
            tx.execute("CREATE (:Archive {id: 'archive'})").close()
            tx.execute("CREATE (:Area {id: 'area_invented', slug: 'area_invented', title: 'Invented Area'})").close()

            for (c in cases) {
                val projectId = "p_${c.id}"
                val projectParams = HashMap<String, Any?>()
                projectParams["id"] = projectId
                projectParams["code"] = "PROJECT-${c.id}"
                projectParams["title"] = "Invented ${c.id}"
                projectParams["status"] = c.projectStatus
                projectParams["visibility"] = c.visibility
                projectParams["waiting_on"] = c.projectWaitingOn

                tx.execute(
                    """
                    MATCH (a:Area {id: 'area_invented'})
                    CREATE (p:Project:Want {
                        id: ${'$'}id,
                        code: ${'$'}code,
                        title: ${'$'}title,
                        status: ${'$'}status,
                        visibility: ${'$'}visibility,
                        waiting_on: ${'$'}waiting_on
                    })
                    CREATE (p)-[:SERVES]->(a)
                    """.trimIndent(),
                    projectParams,
                ).close()

                if (c.projectArchived) {
                    tx.execute(
                        "MATCH (p:Project {id: \$id}), (arch:Archive {id: 'archive'}) CREATE (p)-[:IN]->(arch)",
                        mapOf("id" to projectId),
                    ).close()
                }

                for (child in c.children) {
                    val childId = "${c.id}_${child.id}"
                    val childParams = HashMap<String, Any?>()
                    childParams["pid"] = projectId
                    childParams["id"] = childId
                    childParams["title"] = "Invented ${child.id}"
                    childParams["status"] = child.status
                    childParams["waiting_on"] = child.waitingOn
                    childParams["wake_at"] = slotToZdt(child.wakeAt, future, past)
                    childParams["starts_at"] = slotToZdt(child.startsAt, future, past)

                    val relClause = if (child.linkViaServes) {
                        "CREATE (c)-[:SERVES]->(p)"
                    } else {
                        "CREATE (c)-[:IN]->(p)"
                    }

                    tx.execute(
                        """
                        MATCH (p:Project {id: ${'$'}pid})
                        CREATE (c:${child.kind}:Want:Note {
                            id: ${'$'}id,
                            title: ${'$'}title,
                            status: ${'$'}status,
                            waiting_on: ${'$'}waiting_on,
                            wake_at: ${'$'}wake_at,
                            starts_at: ${'$'}starts_at,
                            visibility: 'normal'
                        })
                        $relClause
                        """.trimIndent(),
                        childParams,
                    ).close()

                    if (child.archived) {
                        tx.execute(
                            "MATCH (c {id: \$id}), (arch:Archive {id: 'archive'}) CREATE (c)-[:IN]->(arch)",
                            mapOf("id" to childId),
                        ).close()
                    }
                }
            }
        }
    }

    private fun queryHealthStalledIds(db: GraphDatabaseService): Set<String> {
        val spec = ContractCheck.specs.first { it.key == ContractCheck.PROJECT_NO_TASK }
        return withTx(db) { tx ->
            val result = tx.execute(spec.idCypher)
            try {
                buildSet {
                    while (result.hasNext()) {
                        val id = result.next()["id"] as? String
                        if (id != null) add(id)
                    }
                }
            } finally {
                result.close()
            }
        }
    }

    private fun queryCatalogueNextActions(db: GraphDatabaseService): Map<String, Int> {
        return withTx(db) { tx ->
            val result = tx.execute(Catalogue.QUERY)
            try {
                buildMap {
                    while (result.hasNext()) {
                        val row = result.next()
                        val id = row["id"] as? String ?: continue
                        val nextActions = (row["next_actions"] as? Number)?.toInt() ?: continue
                        put(id, nextActions)
                    }
                }
            } finally {
                result.close()
            }
        }
    }

    private fun queryAuditStalledIds(db: GraphDatabaseService): Set<String> {
        val raw = SkillParts.Q_AUDIT.text
        val start = raw.indexOf("CALL {")
        check(start >= 0) { "SkillParts.Q_AUDIT does not contain 'CALL {'" }
        val cypher = raw.substring(start).replace("{{TZ}}", "'UTC'")

        return withTx(db) { tx ->
            val result = tx.execute(cypher)
            try {
                check(result.hasNext()) { "SkillParts.Q_AUDIT returned no rows" }
                val row = result.next()
                val rawList = row["stalled_projects"] as? List<*> ?: emptyList<Any?>()
                buildSet {
                    for (item in rawList) {
                        val map = item as? Map<*, *> ?: continue
                        val id = map["id"] as? String
                        if (id != null) add(id)
                    }
                }
            } finally {
                result.close()
            }
        }
    }

    private fun buildCatalogueEntries(
        c: StalledCase,
        projectId: String,
        futureMs: Long,
        pastMs: Long,
    ): List<CatalogueEntry> {
        val project = CatalogueEntry(
            id = projectId,
            kinds = listOf("Project"),
            title = "Invented ${c.id}",
            home = null,
            status = c.projectStatus,
            visibility = c.visibility,
            archived = c.projectArchived,
            servesId = "area_invented",
            waitingOn = c.projectWaitingOn,
            openTasks = 0,
            nextActions = 0,
        )
        val children = c.children.map { child ->
            CatalogueEntry(
                id = "${c.id}_${child.id}",
                kinds = listOf(child.kind),
                title = "Invented ${child.id}",
                home = if (child.linkViaServes || child.archived) null else "Invented ${c.id}",
                status = child.status,
                archived = child.archived,
                homeId = if (child.linkViaServes) null else projectId,
                servesId = if (child.linkViaServes) projectId else null,
                waitingOn = child.waitingOn,
                wakeAtMs = slotToMs(child.wakeAt, futureMs, pastMs),
                startsMs = slotToMs(child.startsAt, futureMs, pastMs),
            )
        }
        return listOf(project) + children
    }

    private fun slotToZdt(slot: TimeSlot, future: ZonedDateTime, past: ZonedDateTime): ZonedDateTime? = when (slot) {
        TimeSlot.NONE -> null
        TimeSlot.FUTURE -> future
        TimeSlot.PAST -> past
    }

    private fun slotToMs(slot: TimeSlot, futureMs: Long, pastMs: Long): Long? = when (slot) {
        TimeSlot.NONE -> null
        TimeSlot.FUTURE -> futureMs
        TimeSlot.PAST -> pastMs
    }
}
