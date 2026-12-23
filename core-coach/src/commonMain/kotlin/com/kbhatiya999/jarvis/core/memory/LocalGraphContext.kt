package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.LocalSearch
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Quick Win Patch (Cross-Task Context & Zero-429 Consult):
 * Builds compact local graph context (`created_at`, `IN` container, `BLOCKS` obstacles, `DEPENDS_ON`,
 * and sibling items) from [WorkingSet] + [CatalogueEntry] and runs fast read-only Neo4j Cypher lookups (`write = false`)
 * so voice pitches and `consult_mind` questions work immediately even under Gemini API HTTP 429 limits. Pure KMP.
 */
object LocalGraphContext {
    private val STOP_WORDS = setOf(
        "this", "that", "these", "those", "with", "from", "into", "about", "when", "what",
        "where", "which", "whom", "whose", "there", "their", "them", "they", "have", "has",
        "had", "been", "were", "will", "would", "could", "should", "does", "did", "done",
        "your", "mine", "more", "some", "just", "only", "also", "then", "than", "very",
        "check", "test", "tests", "tested", "today", "tomorrow", "before", "after", "task",
        "project", "routine", "work", "make", "keep", "supporting", "bigger", "getting",
        "stories", "story", "release", "created", "updated", "related", "connect", "connection",
        "connected", "detail", "details", "irrelevant", "right", "now",
    )

    private val CODE_RE = Regex("""\b([A-Za-z]{2,12}-\d+)\b""")

    fun extractCodes(vararg texts: String?): List<String> = texts
        .filterNotNull()
        .flatMap { CODE_RE.findAll(it).map { m -> m.groupValues[1].uppercase() } }
        .distinct()

    fun extractKeywords(vararg texts: String?): List<String> {
        val tokens = LinkedHashSet<String>()
        texts.filterNotNull().forEach { text ->
            val rawWords = text.split(Regex("""[^A-Za-z0-9-]+"""))
            for (w in rawWords) {
                val low = w.trim().lowercase()
                if (low.isEmpty() || low in STOP_WORDS) continue
                val keep = low.length >= 4 ||
                    ('-' in low && low.length >= 3) ||
                    (w.any { it.isUpperCase() } && low.length >= 2) ||
                    (low.any { it.isDigit() } && low.length >= 2)
                if (keep) tokens += low
            }
        }
        return tokens.take(10).toList()
    }

    fun siblingsFor(
        targetId: String,
        title: String,
        homeId: String?,
        homeKind: String?,
        catalogue: List<CatalogueEntry>,
        includePrivate: Boolean,
        extraKeywords: List<String> = emptyList(),
        limit: Int = 4,
    ): List<CatalogueEntry> {
        val kws = (extractKeywords(title) + extraKeywords).distinct()
        val targetEntry = catalogue.firstOrNull { it.id == targetId }
        val scored = ArrayList<Pair<Int, CatalogueEntry>>()
        catalogue.forEach { c ->
            if (c.id == targetId || c.archived || c.visibility == "vault") return@forEach
            if (!includePrivate && c.visibility != "normal") return@forEach
            if (c.status in setOf("done", "dropped", "declined", "lapsed", "archived")) return@forEach
            if (c.kinds.any { it == "Area" || it == "Person" }) return@forEach

            var score = 0
            if (homeId != null && homeKind == "Project" && c.homeId == homeId) score += 100
            val textLow = "${c.title} ${c.code.orEmpty()}".lowercase()
            val hits = kws.count { kw -> kw in textLow }
            score += hits * 15
            if (hits > 0 && targetEntry?.homeId != null && c.homeId == targetEntry.homeId) score += 8
            if (score > 0) scored += score to c
        }
        return scored
            .sortedWith(compareByDescending<Pair<Int, CatalogueEntry>> { it.first }.thenByDescending { it.second.updatedMs })
            .map { it.second }
            .take(limit)
    }

    fun forItem(
        itemId: String,
        title: String,
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        describe: (Long) -> String,
        includePrivate: Boolean = false,
    ): String? {
        val entry = catalogue.firstOrNull { it.id == itemId }
        val dl = ws?.deadlines?.firstOrNull { it.id == itemId }
        val resolvedTitle = title.ifBlank { entry?.title ?: dl?.title ?: "" }
        if (entry != null && entry.visibility == "private" && !includePrivate) return null

        val parts = ArrayList<String>()
        entry?.createdMs?.let { parts += "created ${describe(it)}" }
        entry?.parkedUntilMs?.let { parts += "parked until ${describe(it)}" }
        entry?.waitingOn?.takeIf { it.isNotBlank() && !it.equals("paused", ignoreCase = true) }?.let { parts += "waiting on: $it" }
        val parentTitle = entry?.home?.takeIf { it.isNotBlank() }
            ?: entry?.servesId?.let { sid -> catalogue.firstOrNull { it.id == sid }?.title }
        if (!parentTitle.isNullOrBlank()) {
            val prefix = entry?.homeKind?.takeIf { it.isNotBlank() } ?: "Home"
            parts += "IN: $prefix $parentTitle"
        }
        entry?.originQuote?.trim()?.takeIf { it.isNotEmpty() && (includePrivate || entry.visibility == "normal") }?.let {
            parts += "FROM: \"${it.take(180)}\""
        }
        entry?.auditReason?.trim()?.takeIf { it.isNotEmpty() && (includePrivate || entry.visibility == "normal") }?.let { reason ->
            val mark = entry.auditMark?.takeIf { it.isNotBlank() }?.let { "$it — " } ?: ""
            parts += "audit: $mark${reason.take(160)}"
        }
        val hurdleTexts = ws?.hurdles.orEmpty()
            .filter { (includePrivate || it.visibility == "normal") && it.matches(itemId, resolvedTitle) }
            .map { h ->
                if (h.ways.isNotEmpty()) "${h.title} (way: ${h.ways.first()})" else h.title
            }
        val blocks = (entry?.blockedBy.orEmpty() + hurdleTexts).distinct().take(3)
        if (blocks.isNotEmpty()) parts += "BLOCKS: ${blocks.joinToString("; ")}"
        val needs = entry?.needs.orEmpty().distinct().take(3)
        if (needs.isNotEmpty()) parts += "DEPENDS_ON: ${needs.joinToString("; ")}"

        val siblings = siblingsFor(
            targetId = itemId,
            title = resolvedTitle,
            homeId = entry?.homeId,
            homeKind = entry?.homeKind,
            catalogue = catalogue,
            includePrivate = includePrivate,
        )
        if (siblings.isNotEmpty()) {
            val sibStr = siblings.joinToString("; ") { s ->
                val tag = s.code?.takeIf { it.isNotBlank() }?.let { "$it " } ?: ""
                val st = s.status?.takeIf { it.isNotBlank() } ?: "open"
                "$tag${s.title.take(65)} [$st]"
            }
            parts += "Siblings: $sibStr"
        }
        if (parts.isEmpty()) return null
        return "LOCAL CONTEXT [${parts.joinToString(" | ")}]"
    }

    fun searchCatalogue(
        query: String,
        targetId: String?,
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        describe: (Long) -> String,
        includePrivate: Boolean,
    ): String? {
        val codes = extractCodes(query)
        val kws = extractKeywords(query)
        val matched = ArrayList<CatalogueEntry>()
        targetId?.let { id -> catalogue.firstOrNull { it.id == id } }?.let { matched += it }
        if (codes.isNotEmpty()) {
            catalogue.filter { c ->
                c.visibility != "vault" && (includePrivate || c.visibility == "normal") &&
                    (c.code?.uppercase() in codes || c.altCodes.any { it.uppercase() in codes } || codes.any { code -> code in c.title.uppercase() })
            }.sortedBy { LocalSearch.paraRank(it) }
                .forEach { if (it !in matched) matched += it }
        }
        if (kws.isNotEmpty()) {
            catalogue
                .filter { c -> c.visibility != "vault" && (includePrivate || c.visibility == "normal") }
                .map { c ->
                    val hay = "${c.title} ${c.code.orEmpty()} ${c.home.orEmpty()}".lowercase()
                    kws.count { it in hay } to c
                }
                .filter { it.first > 0 }
                .sortedWith(compareBy<Pair<Int, CatalogueEntry>> { LocalSearch.paraRank(it.second) }.thenByDescending { it.first })
                .take(4)
                .forEach { if (it.second !in matched) matched += it.second }
        }
        if (matched.isEmpty()) return null
        return matched.take(3).joinToString(" || ") { c ->
            val base = listOfNotNull(
                c.code,
                "\"${c.title}\"",
                if (c.archived) "archived" else null,
                c.status?.let { "status=$it" },
                c.createdMs?.let { "created=${describe(it)}" },
                c.dueMs?.let { "due=${describe(it)}" },
                c.nudgeMs?.let { "next_nudge=${describe(it)}" },
            ).joinToString(", ")
            val ctx = forItem(c.id, c.title, catalogue, ws, describe, includePrivate)
            if (ctx != null) "$base ($ctx)" else base
        }
    }

    /** Fast read-only Neo4j lookup (`write = false`) unaffected by Gemini API 429 limits. */
    suspend fun queryReadOnlyNeo4j(
        graph: GraphStore,
        targetId: String?,
        queryText: String,
        extraTitle: String?,
        includePrivate: Boolean,
        describe: (Long) -> String,
    ): String? {
        val codes = extractCodes(queryText, extraTitle)
        val kws = extractKeywords(queryText, extraTitle).take(6)
        if (targetId.isNullOrBlank() && codes.isEmpty() && kws.isEmpty()) return null
        val cypher = """
            MATCH (n)
            WHERE (n:Want OR n:Note OR n:Project OR n:Routine OR n:Task)
              AND NOT n:Legacy
              AND coalesce(n.visibility, 'normal') <> 'vault'
              AND (${'$'}priv = true OR coalesce(n.visibility, 'normal') = 'normal')
              AND (
                (${'$'}targetId <> '' AND n.id = ${'$'}targetId)
                OR n.code IN ${'$'}codes
                OR ANY(kw IN ${'$'}kws WHERE toLower(coalesce(n.title, '')) CONTAINS kw OR toLower(coalesce(n.body, '')) CONTAINS kw)
              )
            OPTIONAL MATCH (n)-[:IN]->(h) WHERE NOT h:Archive
            OPTIONAL MATCH (n)-[:SERVES]->(a:Area)
            WITH n, head(collect(h)) AS h, head(collect(a)) AS a, EXISTS { (n)-[:IN]->(:Archive) } AS is_archived
            WITH n, h, a, is_archived,
              CASE WHEN ${'$'}targetId <> '' AND n.id = ${'$'}targetId THEN 1 ELSE 0 END AS is_target,
              CASE
                WHEN is_archived THEN 4
                WHEN n:Project THEN 0
                WHEN n:Area THEN 1
                WHEN n:Resource THEN 2
                ELSE 3
              END AS para_rank
            ORDER BY is_target DESC, para_rank ASC, n.updated_at DESC
            LIMIT 6
            RETURN n.id AS id,
              n.code AS code,
              n.title AS title,
              n.status AS status,
              is_archived AS archived,
              CASE WHEN n.created_at IS :: ZONED DATETIME THEN n.created_at.epochMillis END AS created_ms,
              CASE WHEN n.updated_at IS :: ZONED DATETIME THEN n.updated_at.epochMillis END AS updated_ms,
              CASE WHEN n.due_at IS :: ZONED DATETIME THEN n.due_at.epochMillis END AS due_ms,
              CASE WHEN n.next_nudge_at IS :: ZONED DATETIME THEN n.next_nudge_at.epochMillis END AS nudge_ms,
              n.horizon AS horizon,
              left(coalesce(n.body, ''), 260) AS body,
              coalesce(h.title, a.title) AS home_title,
              [(o:Obstacle)-[:BLOCKS]->(n) WHERE NOT coalesce(o.status, 'active') IN ['resolved', 'dropped', 'done'] | o.title + coalesce(' [resolutions: ' + reduce(s='', r IN [(res:Resolution)-[:RESOLVES]->(o) | coalesce(res.status, 'trying') + ': ' + coalesce(res.title, '') + coalesce(' (' + res.outcome_note + ')', '')][..3] | CASE WHEN s='' THEN r ELSE s + '; ' + r END) + ']', '')][..3] AS blocks,
              [(n)-[:DEPENDS_ON]->(d:Want) | coalesce(d.code + ' ', '') + d.title][..4] AS depends_on,
              head([(n)-[:FROM]->(fe:Event) WHERE fe.title IS NOT NULL | left(fe.title, 220)]) AS origin_quote,
              n.audit_mark AS audit_mark,
              n.audit_reason AS audit_reason
        """.trimIndent()
        val params = JsonObject(
            mapOf(
                "priv" to JsonPrimitive(includePrivate),
                "targetId" to JsonPrimitive(targetId.orEmpty()),
                "codes" to JsonArray(codes.map { JsonPrimitive(it) }),
                "kws" to JsonArray(kws.map { JsonPrimitive(it) }),
            ),
        )
        return try {
            val res = graph.run(cypher, params, write = false)
            if (res.rows.isEmpty()) return null
            val idx = res.fields.withIndex().associate { it.value to it.index }
            fun rowStr(row: List<kotlinx.serialization.json.JsonElement>, col: String): String? =
                (row.getOrNull(idx[col] ?: -1) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
            fun rowLong(row: List<kotlinx.serialization.json.JsonElement>, col: String): Long? =
                (row.getOrNull(idx[col] ?: -1) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
            fun rowBool(row: List<kotlinx.serialization.json.JsonElement>, col: String): Boolean =
                (row.getOrNull(idx[col] ?: -1) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.equals("true", ignoreCase = true) == true
            fun rowList(row: List<kotlinx.serialization.json.JsonElement>, col: String): List<String> =
                (row.getOrNull(idx[col] ?: -1) as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }

            res.rows.joinToString(" || ") { row ->
                val title = rowStr(row, "title").orEmpty()
                val code = rowStr(row, "code")
                val status = rowStr(row, "status")
                val archived = if (rowBool(row, "archived")) "archived" else null
                val created = rowLong(row, "created_ms")?.let { "created=${describe(it)}" }
                val due = rowLong(row, "due_ms")?.let { "due=${describe(it)}" }
                val nudge = rowLong(row, "nudge_ms")?.let { "next_nudge=${describe(it)}" }
                val home = rowStr(row, "home_title")?.let { "in=$it" }
                val blocks = rowList(row, "blocks").takeIf { it.isNotEmpty() }?.let { "blocked_by=${it.joinToString(", ")}" }
                val deps = rowList(row, "depends_on").takeIf { it.isNotEmpty() }?.let { "depends_on=${it.joinToString(", ")}" }
                val from = rowStr(row, "origin_quote")?.trim()?.takeIf { it.isNotEmpty() }?.let { "from=\"${it.take(180)}\"" }
                val audit = rowStr(row, "audit_reason")?.trim()?.takeIf { it.isNotEmpty() }?.let { r ->
                    val mk = rowStr(row, "audit_mark")?.takeIf { it.isNotBlank() }?.let { "$it: " } ?: ""
                    "audit=\"$mk${r.take(160)}\""
                }
                val body = rowStr(row, "body")?.trim()?.takeIf { it.isNotEmpty() }?.let { "notes=\"${it.take(180)}\"" }
                listOfNotNull(code, "\"$title\"", archived, status?.let { "status=$it" }, created, due, nudge, home, from, audit, blocks, deps, body)
                    .joinToString(", ")
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Plan 68 (#24): Structured In-Tray backlog metrics surfaced to Live Voice & Attention Coach. */
    data class QueueSnapshot(
        val queueCount: Int,
        val oldestQueueAgeHours: Int,
        val needsAskingCount: Int,
        val queueAttentionLevel: QueueView.AttentionLevel,
    )

    fun queueSnapshotOf(view: QueueView.View): QueueSnapshot = QueueSnapshot(
        queueCount = view.count,
        oldestQueueAgeHours = (view.oldestAgeMs / 3_600_000L).toInt().coerceAtLeast(0),
        needsAskingCount = view.needsAskingCount,
        queueAttentionLevel = view.attentionLevel,
    )

    fun queueSummary(snapshot: QueueSnapshot): String? {
        if (snapshot.queueCount <= 0) return null
        return "IN-TRAY QUEUE: queueCount=${snapshot.queueCount}, oldestQueueAgeHours=${snapshot.oldestQueueAgeHours}, needsAskingCount=${snapshot.needsAskingCount}, queueAttentionLevel=${snapshot.queueAttentionLevel.name}"
    }
}
