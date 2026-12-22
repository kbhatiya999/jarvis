package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Whether a database can take the conversion now. */
sealed interface ConvertReadiness {
    /** Set up for Jarvis and holding nothing else: ready. */
    data object Ready : ConvertReadiness

    /** An earlier run was cut short: it can be run again and carries on (every write is a merge). */
    data class Resume(val nodes: Long) : ConvertReadiness

    /** The app's part of the conversion already finished here. */
    data object AlreadyConverted : ConvertReadiness

    /** No Archive node: "Set up memory" has not been run on this database (or it is the earlier layout). */
    data object NotSetUp : ConvertReadiness

    /** Items of the earlier layout are still in it; the conversion will not mix into that. (Notes in the new layout are fine.) */
    data class HasOtherData(val nodes: Long) : ConvertReadiness
}

/** What the app's part of the conversion did. */
class ConvertReport(
    val plan: ConvertPlan,
    /** Old items copied whole into the database, and the links between them. */
    val staged: Int,
    val stagedLinks: Int,
    /** Draft nodes written, by label in the new layout. */
    val written: Map<String, Int>,
    val writtenRelationships: Int,
    /** Old items accounted for by a draft node (or kept as tags or in staging). */
    val accounted: Int,
    /** Everything that went wrong: a batch that failed, a count that did not match. Empty when the conversion is whole. */
    val problems: List<String>,
    /** The 25 integrity checks after the write (empty if it stopped before them). */
    val checks: List<IntegrityChecks.Result>,
    /** The checks that nothing was lost (empty if it stopped before them). */
    val conversionChecks: List<ConversionChecks.Result>,
    /** The statements ran to the end. */
    val completed: Boolean,
) {
    val violations get() = checks.filter { !it.ok }
    val losses get() = conversionChecks.filter { !it.ok && it.blocking }
    val advisories get() = conversionChecks.filter { !it.ok && !it.blocking }
    val ok get() = completed && problems.isEmpty() && violations.isEmpty() && losses.isEmpty()
}

/** Where the conversion stands. */
enum class ConvertStage { NOT_STARTED, INTERRUPTED, FORMING, CHECKING, DONE }

/** What the database says about the conversion: the copy, the drafts, whether the app's part finished, and what Gemini still has to form. */
class ConvertStatus(
    val legacy: Int,
    /** Copied items with no draft and no other account of them: the conversion's own accounting is missing for these. */
    val unaccounted: Int,
    val drafted: Int,
    val started: Boolean,
    val finished: Boolean,
    val marks: Map<String, Int>,
) {
    val left get() = marks.values.sum()
    val stage get() = when {
        legacy == 0 && !started -> ConvertStage.NOT_STARTED
        legacy == 0 && finished -> ConvertStage.DONE
        !finished -> ConvertStage.INTERRUPTED
        left > 0 -> ConvertStage.FORMING
        else -> ConvertStage.CHECKING
    }
}

/** What retiring the staged copy did. */
class RetireOutcome(val ok: Boolean, val message: String)

/**
 * Turns the earlier memory (an export file of the Sphere / Intention / Fact layout) into the PARA-close layout (docs/v3/06-para-schema.md) in a
 * database that is set up and holds nothing else, and never loses anything on the way.
 *
 * 1. **Stage**: the whole file is copied, verbatim, into the database as `Legacy` nodes and `LEGACY_LINK` relationships (every property under an `old_`
 *    prefix). From then on the database itself holds the old memory in full.
 * 2. **Draft**: what a program can decide is written in the new layout, and each draft node is linked back to what it came from (`BECAME`). What takes
 *    judgement is written with a default and marked `convert_review`; the Gemini skill's `convert` command forms it, reading the staged original.
 * 3. **Check**: the integrity checks of the schema, and [ConversionChecks]: every old item accounted for, every old text, date and number carried, every
 *    old link kept. The staged copy is removed (by [retireStaging]) only when those pass.
 *
 * Every converted node keeps its old id and carries `converted_from` (its old label). Every write is a merge, so a run that was cut short is run again.
 */
object MemoryConvert {
    /** The Event that stands for the conversion itself: the source of anything that had no source Event of its own. */
    const val CONVERT_EVENT = "convert:earlier-memory"
    const val REDACTED = HardRules.SECRET_REDACTED
    private const val PAGE = 100
    private const val LINK_PAGE = 200

    private val DATETIME = Regex("""^\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?)?(Z|[+-]\d{2}(:?\d{2})?)?(\[[A-Za-z0-9_/+\-]+])?$""")

    /** A datetime as text Cypher's datetime() reads, or null. */
    fun datetime(v: String?): String? = v?.trim()?.takeIf { DATETIME.matches(it) }?.replace(' ', 'T')

    /** The same test as the integrity check "no secret-shaped text". */
    fun secretShaped(text: String?): Boolean =
        text != null && (text.lowercase().contains("password") || Regex("\\d{12,}").containsMatchIn(text))

    /** A short title for a long text: the first sentence if it fits, else the start cut at a word. The body keeps the whole text. */
    fun splitTitle(text: String, max: Int = 140): Pair<String, String?> {
        val flat = text.trim().replace(Regex("\\s+"), " ")
        if (flat.length <= max) return flat to if (text.trim() == flat) null else text.trim()
        val sentence = Regex("^.{20,$max}?[.!?](\\s|$)").find(flat)?.value?.trim()
        val title = sentence ?: (flat.take(max - 1).substringBeforeLast(' ', flat.take(max - 1)).trimEnd() + "…")
        return title to text.trim()
    }

    fun plan(file: ExportFile, convertedAt: String): ConvertPlan = ConvertPlanner(file, convertedAt).build()

    fun plan(text: String, convertedAt: String): ConvertPlan = plan(ExportFile.parse(text), convertedAt)

    /** Labels of the earlier layout: a database that still holds any of these is not one to convert into (replace it first). */
    private const val EARLIER_LAYOUT = "x:Sphere OR x:Intention OR x:Fact OR x:Resolution OR x:Topic OR x:Contact OR x:Item OR x:Store OR x:JarvisConfig OR x:Migration OR x:Nudge"

    /**
     * Can this database take the conversion? Reads only. Only the earlier layout blocks it: notes the person wrote in the new layout since set-up (a chat
     * message, the Gemini test) stay, and a conversion that was cut short carries on around them.
     */
    suspend fun readiness(graph: GraphStore): ConvertReadiness {
        val r = graph.run(
            "MATCH (n) WITH count(n) AS total " +
                "OPTIONAL MATCH (a:Archive {id: 'archive'}) WITH total, count(a) AS archives " +
                "OPTIONAL MATCH (x) WHERE $EARLIER_LAYOUT WITH total, archives, count(x) AS other " +
                "OPTIONAL MATCH (m:Event {id: '$CONVERT_EVENT'}) " +
                "RETURN total, archives, other, count(m) AS markers, count(m.done_at) AS finished",
        )
        fun num(name: String) = (r.first(name) as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        return when {
            num("archives") == 0L -> ConvertReadiness.NotSetUp
            num("other") > 0 -> ConvertReadiness.HasOtherData(num("other"))
            num("finished") > 0 -> ConvertReadiness.AlreadyConverted
            num("markers") > 0 -> ConvertReadiness.Resume(num("total"))
            else -> ConvertReadiness.Ready
        }
    }

    /** Where the conversion stands, read from the database itself (so it is right after the app was closed, updated or killed mid-run). */
    suspend fun status(graph: GraphStore): ConvertStatus {
        val r = graph.run(
            "OPTIONAL MATCH (l:Legacy) WITH count(l) AS legacy " +
                "OPTIONAL MATCH (u:Legacy) WHERE NOT (u)-[:BECAME]->() AND u.handled_as IS NULL WITH legacy, count(u) AS unaccounted " +
                "OPTIONAL MATCH (d) WHERE d.converted_from IS NOT NULL WITH legacy, unaccounted, count(d) AS drafted " +
                "OPTIONAL MATCH (m:Event {id: '$CONVERT_EVENT'}) " +
                "RETURN legacy, unaccounted, drafted, count(m) AS started, count(m.done_at) AS finished",
        )
        fun num(name: String) = (r.first(name) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val marks = graph.run("MATCH (n) WHERE n.convert_review IS NOT NULL RETURN n.convert_review AS why, count(*) AS c")
        val why = marks.strings("why"); val c = marks.strings("c")
        return ConvertStatus(
            legacy = num("legacy"), unaccounted = num("unaccounted"), drafted = num("drafted"), started = num("started") > 0, finished = num("finished") > 0,
            marks = why.zip(c).associate { (w, n) -> w to (n.toIntOrNull() ?: 0) },
        )
    }

    private suspend fun count(graph: GraphStore, cypher: String): Int = (graph.run(cypher).first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: -1

    /**
     * Stages and drafts [plan] in [graph]. The database must be [ConvertReadiness.Ready] or [ConvertReadiness.Resume] (the caller checks; this checks
     * again). Never throws for a failed statement: the report says what stopped it.
     */
    suspend fun run(graph: GraphStore, plan: ConvertPlan, convertedAt: String, progress: (String) -> Unit = {}): ConvertReport {
        when (val ready = readiness(graph)) {
            ConvertReadiness.Ready, is ConvertReadiness.Resume -> Unit
            ConvertReadiness.AlreadyConverted -> return stopped(plan, "The conversion already finished in this database.")
            ConvertReadiness.NotSetUp -> return stopped(plan, "This database is not set up for Jarvis yet (or it is the earlier layout). Set up memory on an empty database first.")
            is ConvertReadiness.HasOtherData -> return stopped(plan, "This database still holds ${ready.nodes} items of the earlier layout. The conversion goes into a database that has been emptied and set up.")
        }
        val problems = ArrayList<String>()
        val written = LinkedHashMap<String, Int>()
        var relationships = 0; var staged = 0; var stagedLinks = 0; var accounted = 0
        fun now(): JsonPrimitive = JsonPrimitive(convertedAt)

        try {
            progress("Starting")
            graph.run(
                "MERGE (e:Event {id: '$CONVERT_EVENT'}) ON CREATE SET e.type = 'conversion', e.title = 'Converted from the earlier Jarvis memory', e.at = datetime(\$now), " +
                    "e.created_at = datetime(\$now), e.visibility = \$vis, e.source_exported_at = \$exported, e.source_nodes = \$nodes, e.source_relationships = \$rels RETURN e.id AS id",
                JsonObject(mapOf("now" to now(), "vis" to JsonPrimitive(plan.markerVisibility), "exported" to JsonPrimitive(plan.exportedAt), "nodes" to JsonPrimitive(plan.sourceNodes), "rels" to JsonPrimitive(plan.sourceRelationships))),
                write = true,
            )
            graph.run("CREATE CONSTRAINT legacy_ref IF NOT EXISTS FOR (n:Legacy) REQUIRE n.ref IS UNIQUE", write = true)
            for ((i, batch) in plan.batches.withIndex()) {
                var sum = 0
                for (page in batch.rows.chunked(if (batch.relationship) LINK_PAGE else PAGE)) {
                    val res = graph.run(batch.cypher, JsonObject(mapOf("rows" to JsonArray(page), "now" to now())), write = true)
                    sum += (res.first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                }
                // A write that matched fewer rows than it was sent means a node it points at is missing.
                if (sum != batch.rows.size) problems += "${batch.name}: wrote $sum of ${batch.rows.size}."
                when (batch.phase) {
                    Phase.STAGE -> if (batch.relationship) stagedLinks += sum else staged += sum
                    Phase.ACCOUNT -> accounted += sum
                    Phase.DRAFT -> if (batch.relationship) relationships += sum else written[batch.name] = sum
                }
                progress("Writing ${i + 1} of ${plan.batches.size}: ${batch.name}")
            }
            progress("Checking")
            val legacy = count(graph, "MATCH (l:Legacy) RETURN count(l) AS c")
            val legacyLinks = count(graph, "MATCH (:Legacy)-[k:LEGACY_LINK]->(:Legacy) RETURN count(k) AS c")
            if (legacy != plan.sourceNodes) problems += "The database holds $legacy copied items; the file had ${plan.sourceNodes}."
            if (legacyLinks != plan.sourceRelationships) problems += "The database holds $legacyLinks copied links; the file had ${plan.sourceRelationships}."
            // A planned node that was already there under the same id (a note of the person's own, an Area they made) was kept as it is: it is not "drafted", and not missing.
            val plannedIds = JsonArray(plan.batches.filter { it.phase == Phase.DRAFT && !it.relationship && it.name != "Profile" }.flatMap { b -> b.rows.mapNotNull { it["id"] } })
            val kept = (graph.run("MATCH (n) WHERE n.id IN \$ids AND n.converted_from IS NULL RETURN count(n) AS c", JsonObject(mapOf("ids" to plannedIds))).first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            val converted = count(graph, "MATCH (n) WHERE n.converted_from IS NOT NULL RETURN count(n) AS c")
            if (converted != plan.totalNodes - kept) problems += "The database holds $converted drafted nodes; the plan had ${plan.totalNodes}" + if (kept > 0) " ($kept already there under the same id were kept as they are)." else "."
            val checks = IntegrityChecks.run(graph)
            val conversion = ConversionChecks.run(graph)
            graph.run(
                "MATCH (e:Event {id: '$CONVERT_EVENT'}) SET e.done_at = datetime(\$now), e.marked = \$marked, e.drafted_nodes = \$nodes RETURN e.id AS id",
                JsonObject(mapOf("now" to now(), "marked" to JsonPrimitive(plan.flagged.values.sum()), "nodes" to JsonPrimitive(converted))),
                write = true,
            )
            return ConvertReport(plan, staged, stagedLinks, written, relationships, accounted, problems, checks, conversion, completed = true)
        } catch (e: GraphException) {
            problems += "Stopped: ${e.message}. Run the conversion again to carry on; what was written stays and nothing is duplicated."
            return ConvertReport(plan, staged, stagedLinks, written, relationships, accounted, problems, emptyList(), emptyList(), completed = false)
        }
    }

    /**
     * Removes the staged copy of the earlier memory, but only when nothing would be lost by it: the integrity checks and [ConversionChecks] all pass
     * (the advisory one, text withheld as a possible secret, does not block: that text stays in the backup file). Never deletes anything else.
     */
    suspend fun retireStaging(graph: GraphStore): RetireOutcome {
        val checks = IntegrityChecks.run(graph).filter { !it.ok }
        val losses = ConversionChecks.run(graph).filter { !it.ok && it.blocking }
        if (checks.isNotEmpty() || losses.isNotEmpty()) {
            val why = (checks.map { it.name } + losses.map { it.name + " (" + it.violations.take(3).joinToString(", ") + ")" })
            return RetireOutcome(false, "Not removed: " + why.joinToString("; ") + ".")
        }
        return try {
            graph.run("MATCH (l:Legacy) DETACH DELETE l", write = true)
            graph.run("DROP CONSTRAINT legacy_ref IF EXISTS", write = true)
            val left = count(graph, "MATCH (l:Legacy) RETURN count(l) AS c")
            if (left == 0) RetireOutcome(true, "The staged copy of the earlier memory is removed. Your backup file still has all of it.")
            else RetireOutcome(false, "$left staged items are still there.")
        } catch (e: GraphException) {
            RetireOutcome(false, "Not removed: ${e.message}")
        }
    }

    private fun stopped(plan: ConvertPlan, why: String) = ConvertReport(plan, 0, 0, emptyMap(), 0, 0, listOf(why), emptyList(), emptyList(), completed = false)
}
