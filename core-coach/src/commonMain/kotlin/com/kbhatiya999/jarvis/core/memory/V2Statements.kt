package com.kbhatiya999.jarvis.core.memory

/*
 * 87/0.2 The GTD writes the phone makes itself (owner, 2026-12-14: the phone clarifies GTD, Gemini owns PARA). Every one is on
 * [TieredWall]'s allow-list, so the inbox wall lets it through and the offline queue sends it, and every one returns the id of the
 * applied :PhoneChange it leaves, so the queue can tell it landed. Replaying one is safe: all new ids travel in the parameters.
 */
object V2Statements {
    private const val NOW = "datetime({epochMillis: toInteger(\$now_ms)})"

    private fun audit(target: String) =
        "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = $target, " +
            "pch.target_title = left(\$title, 200), pch.values = \$values, pch.why = left(\$why, 300), pch.source = 'v2', pch.at = " + NOW + " " +
            "RETURN pch.id AS id"

    private const val TASK_FIELDS =
        "n:Task:Want, n.status = \$status, n.horizon = \$horizon"

    /** Turns an unfiled note, or a task back from a tickler, into what the route says. The node is kept, never copied. */
    val CLARIFY_NODE =
        "MATCH (n {id: \$id}) " +
            "SET n.tickler_date = \$tickler, n.clarified_at = CASE WHEN \$tickler IS NULL THEN $NOW ELSE n.clarified_at END, " +
            "n.updated_at = $NOW, n.phone_applied_at = $NOW " +
            "FOREACH (_ IN CASE WHEN \$task THEN [1] ELSE [] END | SET $TASK_FIELDS, " +
            "n.fit = CASE WHEN \$fit = '' THEN n.fit ELSE \$fit END, n.waiting_on = CASE WHEN \$who = '' THEN n.waiting_on ELSE \$who END, " +
            "n.waiting_since = CASE WHEN \$who = '' THEN n.waiting_since ELSE $NOW END, " +
            "n.wake_at = CASE WHEN \$wake_ms > 0 THEN datetime({epochMillis: toInteger(\$wake_ms)}) ELSE n.wake_at END, " +
            "n.due_at = CASE WHEN \$due_ms > 0 THEN datetime({epochMillis: toInteger(\$due_ms)}) ELSE n.due_at END, " +
            "n.due_kind = CASE WHEN \$due_ms > 0 THEN 'soft' ELSE n.due_kind END) " +
            "FOREACH (_ IN CASE WHEN \$file <> '' THEN [1] ELSE [] END | SET n.file_to = \$file) " +
            "WITH n OPTIONAL MATCH (n)-[old:IN]->() WITH n, collect(old) AS olds " +
            "OPTIONAL MATCH (ar:Archive) WITH n, olds, head(collect(ar)) AS ar " +
            "FOREACH (_ IN CASE WHEN \$trash AND ar IS NOT NULL THEN [1] ELSE [] END | " +
            "FOREACH (o IN olds | DELETE o) MERGE (n)-[:IN]->(ar) " +
            "FOREACH (w IN CASE WHEN n:Want THEN [1] ELSE [] END | SET n.status = 'dropped')) " +
            "WITH n " + audit("n.id")

    /** Spoken words in the In-Tray: a new note or task is made FROM them and the words are marked sorted. */
    val CLARIFY_SAID =
        "MATCH (e:Event {id: \$id}) " +
            "SET e.tickler_date = \$tickler, e.sorted_at = CASE WHEN \$tickler IS NULL THEN $NOW ELSE e.sorted_at END " +
            "FOREACH (_ IN CASE WHEN \$make THEN [1] ELSE [] END | " +
            "MERGE (n:Note {id: \$new_id}) ON CREATE SET n.title = left(\$title, 200), n.by = 'phone', n.visibility = coalesce(e.visibility, 'normal'), " +
            "n.created_at = $NOW, n.updated_at = $NOW, n.clarified_at = $NOW " +
            "MERGE (n)-[:FROM]->(e) " +
            "FOREACH (_ IN CASE WHEN \$task THEN [1] ELSE [] END | SET $TASK_FIELDS, " +
            "n.fit = CASE WHEN \$fit = '' THEN null ELSE \$fit END, n.waiting_on = CASE WHEN \$who = '' THEN null ELSE \$who END, " +
            "n.waiting_since = CASE WHEN \$who = '' THEN null ELSE $NOW END, " +
            "n.wake_at = CASE WHEN \$wake_ms > 0 THEN datetime({epochMillis: toInteger(\$wake_ms)}) ELSE null END, " +
            "n.due_at = CASE WHEN \$due_ms > 0 THEN datetime({epochMillis: toInteger(\$due_ms)}) ELSE null END, " +
            "n.due_kind = CASE WHEN \$due_ms > 0 THEN 'soft' ELSE null END) " +
            "FOREACH (_ IN CASE WHEN \$file <> '' THEN [1] ELSE [] END | SET n.file_to = \$file)) " +
            "WITH e " + audit("e.id")

    /** A project from the In-Tray: outcome and first action together, so it is never stalled. A Project is never :Note. */
    val CLARIFY_PROJECT =
        "MATCH (src {id: \$id}) " +
            "MERGE (p:Project:Want {id: \$project_id}) ON CREATE SET p.title = left(\$outcome, 200), p.outcome = \$outcome, p.status = 'active', " +
            "p.by = 'phone', p.visibility = coalesce(src.visibility, 'normal'), p.created_at = $NOW, p.updated_at = $NOW " +
            "MERGE (t:Task:Want:Note {id: \$task_id}) ON CREATE SET t.title = left(\$first, 200), t.status = 'active', t.horizon = 'week', " +
            "t.by = 'phone', t.visibility = coalesce(src.visibility, 'normal'), t.created_at = $NOW, t.updated_at = $NOW " +
            "MERGE (t)-[:IN]->(p) " +
            "SET src.tickler_date = null " +
            "FOREACH (_ IN CASE WHEN src:Event THEN [1] ELSE [] END | SET src.sorted_at = $NOW MERGE (p)-[:FROM]->(src)) " +
            "WITH p, src OPTIONAL MATCH (src)-[old:IN]->() WITH p, src, collect(old) AS olds " +
            "FOREACH (_ IN CASE WHEN src:Note THEN [1] ELSE [] END | SET src.clarified_at = $NOW FOREACH (o IN olds | DELETE o) MERGE (src)-[:IN]->(p)) " +
            "WITH p " + audit("p.id")

    /** One property on one node: a tickler, focus, the date coming off. */
    val SET_PROPS =
        "MATCH (n {id: \$id}) " +
            "SET n.tickler_date = CASE WHEN \$set_tickler THEN \$tickler ELSE n.tickler_date END, " +
            "n.focus = CASE WHEN \$set_focus THEN \$focus ELSE n.focus END, " +
            "n.due_at = CASE WHEN \$unschedule THEN null ELSE n.due_at END, n.due_kind = CASE WHEN \$unschedule THEN null ELSE n.due_kind END, " +
            "n.next_nudge_at = CASE WHEN \$unschedule THEN null ELSE n.next_nudge_at END, n.horizon = CASE WHEN \$unschedule THEN 'week' ELSE n.horizon END, " +
            "n.updated_at = $NOW " +
            "WITH n " + audit("n.id")

    /** A note or link inside a folder; a project gets its folder this way, just in time. */
    val ADD_NOTE =
        "MATCH (f {id: \$folder}) " +
            "MERGE (n:Note {id: \$id}) ON CREATE SET n.title = left(\$title, 200), n.body = \$body, n.url = \$url, n.by = 'phone', " +
            "n.visibility = coalesce(f.visibility, 'normal'), n.created_at = $NOW, n.updated_at = $NOW " +
            "MERGE (n)-[:IN]->(f) " +
            "WITH n " + audit("n.id")

    /** H5, H4 or H3: one note per level, kept out of the In-Tray by its kind. */
    val SET_HORIZON =
        "MERGE (n:Note {kind: 'horizon', level: toInteger(\$level)}) ON CREATE SET n.id = \$id, n.by = 'phone', n.visibility = 'normal', " +
            "n.created_at = $NOW " +
            "SET n.title = left(\$title, 200), n.body = \$body, n.updated_at = $NOW " +
            "WITH n " + audit("n.id")

    val ALL: List<String> get() = listOf(CLARIFY_NODE, CLARIFY_SAID, CLARIFY_PROJECT, SET_PROPS, ADD_NOTE, SET_HORIZON)
}
