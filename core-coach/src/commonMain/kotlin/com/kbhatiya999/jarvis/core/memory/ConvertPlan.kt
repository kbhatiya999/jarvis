package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The file cannot be imported. The message says why, in words for the person holding the phone. */
class ConvertException(message: String) : Exception(message)

/** An export file (see [MemoryExport]) read and checked, ready to be planned. */
class ExportFile(
    val exportedAt: String,
    /** Nodes the exporter left out of the file (private ones, the skill's own text). */
    val leftOut: Int,
    val nodes: Map<String, OldNode>,
    val relationships: List<OldRel>,
    /** Rows that could not be read (an unknown shape): they are not imported. */
    val unreadable: Int,
) {
    class OldNode(val ref: String, val label: String, val props: JsonObject) {
        fun str(key: String): String? = (props[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        fun num(key: String): Double? = (props[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        fun raw(key: String): JsonElement? = props[key]?.takeIf { it !is JsonNull }
    }

    class OldRel(val type: String, val from: String, val to: String, val props: JsonObject)

    companion object {
        const val FORMAT = "jarvis-memory-export"

        /** Reads the text of an export file. Throws [ConvertException] when it is not one, or not from the earlier layout. */
        fun parse(text: String): ExportFile {
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw ConvertException("That is not a Jarvis export: it could not be read as JSON.")
            }
            if ((root["format"] as? JsonPrimitive)?.contentOrNull != FORMAT) throw ConvertException("That is not a Jarvis memory export (the format line is missing).")
            val version = (root["version"] as? JsonPrimitive)?.contentOrNull
            if (version != "1") throw ConvertException("This export has version $version; this app reads version 1.")
            val nodeGroups = root["nodes"] as? JsonObject ?: throw ConvertException("The export has no nodes.")
            val nodes = LinkedHashMap<String, OldNode>()
            var unreadable = 0
            for ((label, list) in nodeGroups) {
                for (e in (list as? JsonArray) ?: continue) {
                    val o = e as? JsonObject
                    val ref = (o?.get("ref") as? JsonPrimitive)?.contentOrNull
                    val props = o?.get("props") as? JsonObject
                    if (ref == null || props == null) { unreadable++; continue }
                    nodes[ref] = OldNode(ref, label, props)
                }
            }
            val rels = ArrayList<OldRel>()
            for (e in (root["relationships"] as? JsonArray) ?: JsonArray(emptyList())) {
                val a = e as? JsonArray
                val type = (a?.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                val from = (a?.getOrNull(1) as? JsonPrimitive)?.contentOrNull
                val to = (a?.getOrNull(2) as? JsonPrimitive)?.contentOrNull
                if (type == null || from == null || to == null || from !in nodes || to !in nodes) { unreadable++; continue }
                rels += OldRel(type, from, to, (a.getOrNull(3) as? JsonObject) ?: JsonObject(emptyMap()))
            }
            val labels = nodes.values.map { it.label }.toSet()
            if ("Archive" in labels) throw ConvertException("This export is already in the new layout (it has an Archive node). There is nothing to import.")
            if (labels.none { it in setOf("Intention", "Fact", "Sphere", "Event") }) {
                throw ConvertException("This export does not look like the earlier Jarvis memory (no Intention, Fact, Sphere or Event nodes).")
            }
            return ExportFile(
                exportedAt = (root["exported_at"] as? JsonPrimitive)?.contentOrNull ?: "",
                leftOut = (root["left_out"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0,
                nodes = nodes,
                relationships = rels,
                unreadable = unreadable,
            )
        }
    }
}

/** Where a batch belongs: the verbatim copy of the file, the draft in the new layout, or the links that account for each copied item. */
enum class Phase { STAGE, DRAFT, ACCOUNT }

/** One group of rows written by one statement shape (the runner sends them a page at a time). */
class ConvertBatch(val name: String, val cypher: String, val rows: List<JsonObject>, val relationship: Boolean, val phase: Phase = Phase.DRAFT)

/** What the import will write, worked out from the file alone (nothing is sent to the database to build it). */
class ConvertPlan constructor(
    val batches: List<ConvertBatch>,
    /** Nodes to write, by their label in the new layout. */
    val nodes: Map<String, Int>,
    /** Links to write (homes, provenance, the rest), not counting the archive moves. */
    val relationships: Int,
    /** Nodes that were moved to the Archive (an older version, a dropped want). */
    val archived: Int,
    /** Nodes left for review, by what is asked of the reviewer (the `convert_review` code). */
    val flagged: Map<String, Int>,
    /** Nodes whose text looked like a secret and was withheld. */
    val redacted: Int,
    /** What was converted or not copied, in plain words. */
    val notes: List<String>,
    val sourceNodes: Int,
    val sourceRelationships: Int,
    val leftOut: Int,
    val exportedAt: String,
    /** Staged items that the draft accounts for (a BECAME link, or kept as tags or in staging only). */
    val accounted: Int = 0,
    /** How private the conversion's own Event must be: the most private of the notes that name it as their source. */
    val markerVisibility: String = "normal",
) {
    val totalNodes get() = nodes.values.sum()
}

/** Turns an [ExportFile] in the earlier layout (Sphere, Intention, Fact, Event, ...) into writes for the PARA-close layout. Pure. */
class ConvertPlanner(private val f: ExportFile, private val now: String) {
    private class Row(val id: String) {
        val p = LinkedHashMap<String, JsonElement>()
        val d = LinkedHashMap<String, String>()
        fun s(k: String, v: String?) { if (!v.isNullOrBlank()) p[k] = JsonPrimitive(v) }
        /** A whole number stays a whole number (128, not 128.0): the file reads every number as a double. */
        fun n(k: String, v: Number?) {
            if (v == null) return
            val x = v.toDouble()
            p[k] = if (x == x.toLong().toDouble() && x > -1e15 && x < 1e15) JsonPrimitive(x.toLong()) else JsonPrimitive(x)
        }
        fun b(k: String, v: Boolean?) { if (v != null) p[k] = JsonPrimitive(v) }
        fun list(k: String, v: List<String>) { if (v.isNotEmpty()) p[k] = JsonArray(v.map(::JsonPrimitive)) }
        fun raw(k: String, v: JsonElement?) { if (v != null && v !is JsonNull) p[k] = v }
        fun dt(k: String, v: String?) { MemoryConvert.datetime(v)?.let { d[k] = it } }
        fun json(): JsonObject = buildJsonObject {
            put("id", id)
            put("p", JsonObject(p))
            // The old_ properties are always safe to add, even to a node that was already there: they overwrite nothing of the person's.
            put("old", JsonObject(p.filterKeys { it.startsWith("old_") }))
            put("d", JsonObject(d.mapValues { JsonPrimitive(it.value) }))
        }
    }

    private class Flags {
        private val items = ArrayList<Pair<String, String>>()
        fun add(code: String, hint: String) { items += code to hint }
        val empty get() = items.isEmpty()
        val code get() = PRIORITY.first { c -> items.any { it.first == c } }
        val hint get() = items.joinToString(" ") { it.second }
    }

    private class Link(val a: String, val b: String, val p: JsonObject)

    private class Labels(val main: String, val extra: List<String>)

    private val labelsOf = mapOf(
        "Area" to Labels("Area", emptyList()),
        "Person" to Labels("Person", emptyList()),
        "Profile" to Labels("Person", emptyList()),
        "Thing" to Labels("Thing", emptyList()),
        "Task" to Labels("Task", listOf("Want", "Note")),
        "Routine" to Labels("Routine", listOf("Want", "Note")),
        "Principle" to Labels("Principle", listOf("Note")),
        "Obstacle" to Labels("Obstacle", listOf("Note")),
        "Protocol" to Labels("Protocol", listOf("Note")),
        "Note" to Labels("Note", emptyList()),
        "Event" to Labels("Event", emptyList()),
        "Move" to Labels("Move", emptyList()),
        "Quote" to Labels("Quote", emptyList()),
    )

    private val kind = HashMap<String, String>() // old ref -> label in the new layout
    private val newId = HashMap<String, String>() // old ref -> id in the new layout
    private val usedIds = hashSetOf("me", "archive", MemoryConvert.CONVERT_EVENT)
    private val rows = LinkedHashMap<String, MutableList<Row>>()
    private val links = LinkedHashMap<String, MutableList<Link>>()
    private val linkKinds = HashMap<String, Triple<String, String, String>>()
    private val archive = LinkedHashMap<String, String>() // new id -> kind
    private val flagged = LinkedHashMap<String, Int>()
    private val notes = ArrayList<String>()
    private var redacted = 0

    private val out = HashMap<String, MutableList<ExportFile.OldRel>>()
    private val inc = HashMap<String, MutableList<ExportFile.OldRel>>()

    init {
        for (r in f.relationships) {
            out.getOrPut(r.from) { ArrayList() } += r
            inc.getOrPut(r.to) { ArrayList() } += r
        }
    }

    private fun outOf(ref: String, type: String) = out[ref].orEmpty().filter { it.type == type }
    private fun into(ref: String, type: String) = inc[ref].orEmpty().filter { it.type == type }
    private fun node(ref: String) = f.nodes.getValue(ref)
    private fun byLabel(label: String) = f.nodes.values.filter { it.label == label }

    private fun spheres(ref: String): List<String> =
        outOf(ref, "IN_SPHERE").mapNotNull { f.nodes[it.to]?.takeIf { n -> n.label == "Sphere" }?.str("name") }.distinct().sorted()

    private fun tags(ref: String): List<String> =
        outOf(ref, "TAGGED").mapNotNull { f.nodes[it.to]?.takeIf { n -> n.label == "Topic" }?.str("name") }.distinct()

    private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "x" }

    private fun idFor(n: ExportFile.OldNode, fallbackPrefix: String): String {
        var id = n.str("id") ?: "$fallbackPrefix-${slug(n.ref)}"
        if (id in usedIds) id = "$id-${slug(n.ref)}"
        usedIds += id
        return id
    }

    private val rowById = HashMap<String, Row>()
    private fun add(kind: String, row: Row) { rows.getOrPut(kind) { ArrayList() } += row; rowById[row.id] = row }

    /** The privacy of an old item: its `visibility` if it has a valid one, `private` if it was marked private, else normal. Nothing private becomes less private. */
    private fun visOf(n: ExportFile.OldNode): String {
        val v = n.str("visibility")
        if (v in RANK) return v!!
        return if ((n.raw("private") as? JsonPrimitive)?.content == "true") "private" else "normal"
    }

    private fun rank(v: String?) = RANK[v ?: "normal"] ?: 0

    /** Any old property the draft does not re-express itself (`site`, `do_not_surface`, a version, ...) goes onto the draft as it is, as `old_<name>`: nothing is dropped. */
    private fun carryRest(row: Row, n: ExportFile.OldNode) {
        for ((k, v) in n.props) {
            if ("old_$k" in ConversionChecks.RE_EXPRESSED) continue
            if (v is JsonPrimitive && v !is JsonNull) row.p["old_$k"] = v else if (v is JsonArray) row.p["old_$k"] = v
        }
    }

    private fun link(type: String, fromKind: String, toKind: String, a: String, b: String, vararg props: Pair<String, String>) {
        val key = "$type|$fromKind|$toKind"
        linkKinds[key] = Triple(type, fromKind, toKind)
        links.getOrPut(key) { ArrayList() } += Link(a, b, JsonObject(props.associate { it.first to JsonPrimitive(it.second) }))
    }

    private fun flag(row: Row, flags: Flags) {
        if (flags.empty) return
        row.s("convert_review", flags.code)
        row.s("convert_hint", flags.hint)
        flagged[flags.code] = (flagged[flags.code] ?: 0) + 1
    }

    /** True if the text looks like a secret: the word password, or a run of 12 or more digits. The same test as the integrity check. */
    private fun secret(vararg texts: String?) = texts.any { MemoryConvert.secretShaped(it) }

    private fun areaIds(): Map<String, String> = byLabel("Sphere").mapNotNull { s -> s.str("name")?.let { it to slug(it) } }.toMap()

    fun build(): ConvertPlan {
        val areas = areaIds()
        val superseded = (f.relationships.filter { it.type == "REVISES" || it.type == "SUPERSEDES" }).map { it.to }.toSet()
        val doneAt = doneTimes()

        // ---- Areas, from the Spheres
        for (s in byLabel("Sphere")) {
            val name = s.str("name") ?: continue
            val id = areas.getValue(name)
            usedIds += id
            kind[s.ref] = "Area"; newId[s.ref] = id
            val row = Row(id)
            val title = name.replaceFirstChar { it.uppercase() }
            row.s("slug", id); row.s("title", title)
            row.s("standard", "Not defined yet. Say what good looks like here.")
            row.s("charter", "What the earlier Jarvis memory kept under '$name'. Say what belongs here.")
            row.n("trust", into(s.ref, "TRUSTS").firstNotNullOfOrNull { (it.props["level"] as? JsonPrimitive)?.doubleOrNull } ?: 0.35)
            row.n("review_every_days", 7)
            row.s("default_visibility", "normal"); row.s("visibility", "normal"); row.s("converted_from", "Sphere")
            row.dt("created_at", now); row.dt("updated_at", now)
            carryRest(row, s)
            val flags = Flags(); flags.add("define", "An Area made from the sphere '$name'. Its standard and charter are placeholders: ask what good looks like here and what belongs.")
            flag(row, flags)
            add("Area", row)
        }

        // ---- the profile, onto the Person that setup created
        for (p in byLabel("Person")) {
            kind[p.ref] = "Person"; newId[p.ref] = "me"
            val row = Row("me")
            for (k in listOf("name", "pronoun_subject", "pronoun_object", "pronoun_possessive", "timezone", "language", "trust_phase")) row.s(k, p.str(k))
            row.dt("updated_at", p.str("updated_at") ?: now)
            carryRest(row, p)
            add("Profile", row)
            break
        }

        // ---- the world layer
        for (c in byLabel("Contact")) {
            val id = idFor(c, "contact"); kind[c.ref] = "Person"; newId[c.ref] = id
            val row = Row(id)
            row.s("title", c.str("name") ?: "(no name)"); row.s("name", c.str("name")); row.s("relation", c.str("relation"))
            row.s("visibility", visOf(c)); row.s("converted_from", "Contact"); row.dt("created_at", c.str("created_at") ?: now); carryRest(row, c)
            add("Person", row)
        }
        for (i in byLabel("Item")) {
            val id = idFor(i, "item"); kind[i.ref] = "Thing"; newId[i.ref] = id
            val row = Row(id)
            row.s("title", i.str("name") ?: "(no name)"); row.s("kind", "item"); row.s("category", i.str("category"))
            row.s("visibility", visOf(i)); row.s("converted_from", "Item"); row.dt("created_at", i.str("created_at") ?: now); carryRest(row, i)
            add("Thing", row)
        }
        for (s in byLabel("Store")) {
            var id = "store:${slug(s.str("name") ?: "store")}"
            if (id in usedIds) id = "$id-${slug(s.ref)}"
            usedIds += id; kind[s.ref] = "Thing"; newId[s.ref] = id
            val row = Row(id)
            row.s("title", s.str("name") ?: "(no name)"); row.s("kind", "place")
            row.s("visibility", visOf(s)); row.s("converted_from", "Store"); row.dt("created_at", s.str("created_at") ?: now); carryRest(row, s)
            add("Thing", row)
        }

        // ---- kinds of Note, from Intentions, Facts and Resolutions
        for (n in byLabel("Intention")) intention(n, areas, doneAt)
        for (n in byLabel("Fact")) fact(n, areas, n.ref in superseded)
        for (n in byLabel("Resolution")) resolution(n, areas, n.ref in superseded)

        // ---- the acting layer
        for (e in byLabel("Event")) event(e)

        relationships()

        val skippedLabels = f.nodes.values.map { it.label }.toSet() - setOf("Sphere", "Person", "Contact", "Item", "Store", "Topic", "Intention", "Fact", "Resolution", "Event", "JarvisConfig", "Migration")
        val system = f.nodes.values.count { it.label == "JarvisConfig" || it.label == "Migration" }
        if (system > 0) notes += "$system nodes are the earlier skill's own text and migrations. They are copied whole like everything else but not formed into the new layout; they stay in the copy until you remove it, and in your backup file."
        if (skippedLabels.isNotEmpty()) notes += "Nodes with an unknown label are copied whole but not drafted in the new layout: ${skippedLabels.sorted().joinToString(", ")}."
        if (f.unreadable > 0) notes += "${f.unreadable} rows of the file could not be read and were not imported."
        val objects = f.nodes.values.sumOf { n -> n.props.values.count { it is JsonObject } }
        if (objects > 0) notes += "$objects property values in the file are objects, not text: a date that an older version of the exporter could not write. They are kept as text in the staged copy only, and the real values are not in this file: export again with the current app to get them."
        val topics = byLabel("Topic").size
        if (topics > 0) notes += "$topics Topics became a `tags` list on the items that had them (the new layout has no Topic nodes)."
        val dropped = f.relationships.count { it.type == "HAS_INTENTION" || it.type == "KNOWS" }
        if (dropped > 0) notes += "$dropped HAS_INTENTION and KNOWS links were not copied: everything belongs to the one profile, and a contact's relation is a property of the Person."
        if (redacted > 0) notes += "$redacted items had text that looked like a secret (the word password, or a run of 12 or more digits). Their text was withheld from the draft and they are flagged; the original is in the copied item and in your backup file, and Gemini decides whether it is a real secret."
        if (f.leftOut > 0) notes += "${f.leftOut} nodes were not in the file when it was written (private items, and the skill's own text unless it was a complete backup); they are not converted."

        return finish()
    }

    // ------------------------------------------------------------------------------------------------ Intentions

    /** The home for a Note: its one sphere, or the one sphere it shares with what it is linked to; otherwise none (the inbox) and a question. */
    private fun home(ref: String, areas: Map<String, String>, flags: Flags, linked: List<String> = emptyList(), active: Boolean = true): String? {
        val own = spheres(ref)
        if (own.size == 1) return areas[own[0]]
        val neighbours = linked.flatMap { spheres(it) }.distinct()
        val narrowed = if (own.isEmpty()) neighbours else own.filter { it in neighbours }
        if (narrowed.size == 1) return areas[narrowed[0]]
        if (active) {
            flags.add(
                "home",
                if (own.isEmpty()) "In no sphere before, so it waits in the inbox: which Area (or Project) is it in?"
                else "In several spheres (${own.joinToString(", ")}), so it waits in the inbox: which one Area (or Project) is its home?",
            )
        }
        return null
    }

    private fun doneTimes(): Map<String, String> {
        val best = HashMap<String, String>()
        for (e in byLabel("Event")) {
            if (e.str("type") != "attempt" || e.str("outcome") != "done") continue
            val at = MemoryConvert.datetime(e.str("at")) ?: continue
            for (r in outOf(e.ref, "ABOUT")) if ((best[r.to] ?: "") < at) best[r.to] = at
        }
        return best
    }

    private fun wantStatus(old: String?, flags: Flags): String = when (old) {
        "active", null -> "active"
        "done" -> "done"
        "lapsed" -> "lapsed"
        "declined" -> "declined"
        "archived" -> "dropped"
        else -> { flags.add("type", "Its old status was '$old', which has no match here: it was set to active."); "active" }
    }

    private fun title(row: Row, text: String, flags: Flags? = null, extraBody: List<String> = emptyList()): Boolean {
        if (secret(text, *extraBody.toTypedArray())) {
            row.s("title", MemoryConvert.REDACTED)
            redacted++
            flags?.add("secret", "Its text looked like a secret, so it was withheld. Ask what it was about and write it without the secret.")
            return true
        }
        val (t, body) = MemoryConvert.splitTitle(text)
        row.s("title", t)
        row.s("body", (listOfNotNull(body) + extraBody).joinToString("\n").ifBlank { null })
        return false
    }

    private fun intention(n: ExportFile.OldNode, areas: Map<String, String>, doneAt: Map<String, String>) {
        val id = idFor(n, "intention")
        val text = n.str("text") ?: "(no text)"
        val cadence = n.str("cadence")
        val deadline = MemoryConvert.datetime(n.str("deadline"))
        val anchor = MemoryConvert.datetime(n.str("time_anchor"))
        val main = if (cadence != null) "Routine" else "Task"
        kind[n.ref] = main; newId[n.ref] = id
        val flags = Flags()
        val status = wantStatus(n.str("status"), flags)
        val stakes = n.str("stakes")
        val row = Row(id)
        title(row, text, flags, listOfNotNull(stakes?.let { "Stakes: $it" }))
        row.s("status", status); row.s("origin", n.str("origin")); row.s("converted_from", "Intention"); row.s("visibility", visOf(n))
        row.n("criticality", stakes?.let { if (Regex("critical", RegexOption.IGNORE_CASE).containsMatchIn(it)) 3 else 2 })
        row.list("spheres", spheres(n.ref)); row.list("tags", tags(n.ref))
        row.dt("created_at", n.str("created_at") ?: now); row.dt("updated_at", n.str("created_at") ?: now)
        row.dt("next_nudge_at", n.str("next_action_at"))
        // Both times are kept: the deadline is what it is due by, the anchor is when it was meant to happen (an item can have both).
        row.dt("due_at", deadline ?: anchor); row.dt("time_anchor", anchor)
        carryRest(row, n)
        if (status == "done") row.dt("done_at", doneAt[n.ref] ?: now)
        if (status == "declined") { row.dt("declined_at", n.str("declined_at") ?: now); row.s("declined_reason", n.str("declined_reason")) }
        val live = status == "active"
        if (main == "Routine") {
            row.s("cadence", cadence)
            val days = n.raw("cadence_days") ?: when (cadence) {
                "daily" -> JsonArray((1..7).map { JsonPrimitive(it) })
                "weekdays" -> JsonArray((1..5).map { JsonPrimitive(it) })
                else -> null
            }
            row.raw("days", days)
            if (days == null && live) flags.add("type", "A weekly routine with no day recorded: which days?")
            n.str("cadence_time")?.let { t ->
                val h = t.substringBefore(':').toIntOrNull(); val m = t.substringAfter(':', "0").toIntOrNull()
                if (h != null && m != null) row.n("win_start", h * 60 + m)
            }
        } else {
            row.s("due_kind", if (deadline != null) "hard" else if (anchor != null) "soft" else "none")
            if (live) {
                if (deadline == null && anchor != null) flags.add("type", "It had a fixed time, so it is filed as a Task due then: is it an Appointment?")
                if (deadline == null && anchor == null) flags.add("type", "No time and no repeat, so it is filed as a Task: is it a Project (a goal with an end), a Routine, or a standing value (a Principle)?")
            }
        }
        val home = home(n.ref, areas, flags, active = live)
        homeLink(id, home)
        if (status == "dropped") archive[id] = main
        if (flags.empty && live) flags.add("form", FORM_HINT)
        flag(row, flags)
        add(main, row)
    }

    private fun homeLink(id: String, home: String?) {
        if (home != null) link("IN", "Note", "Area", id, home)
    }

    // ------------------------------------------------------------------------------------------------ Facts

    private fun fact(n: ExportFile.OldNode, areas: Map<String, String>, replaced: Boolean) {
        val id = idFor(n, "fact")
        val statement = n.str("statement") ?: "(no statement)"
        val oldKind = n.str("kind")
        val main = when (oldKind) {
            "value", "preference", "boundary" -> "Principle"
            "hurdle" -> "Obstacle"
            else -> "Note"
        }
        kind[n.ref] = main; newId[n.ref] = id
        val flags = Flags()
        val row = Row(id)
        title(row, statement, flags)
        val tag = tags(n.ref)
        row.s("converted_from", "Fact"); row.s("visibility", visOf(n))
        row.n("confidence", n.num("confidence"))
        row.list("spheres", spheres(n.ref)); row.list("tags", tag)
        row.dt("created_at", n.str("created_at") ?: now); row.dt("updated_at", n.str("updated_at") ?: n.str("created_at") ?: now)
        row.dt("reviewed_at", n.str("reviewed_at"))
        carryRest(row, n)
        val live = !replaced
        var linked = emptyList<String>()
        when (main) {
            "Principle" -> {
                row.s("kind", oldKind); row.n("strength", n.num("confidence") ?: 0.6)
                if (oldKind == "boundary") row.s("scope_category", tag.firstOrNull())
            }
            "Obstacle" -> {
                row.s("status", "open"); row.n("severity", 1)
                val blocks = outOf(n.ref, "BLOCKS").map { it.to }
                linked = blocks
                if (blocks.isEmpty() && live) flags.add("link", "A hurdle that blocks nothing yet: which want, if any, does it get in the way of?")
            }
            else -> {
                row.s("imported_kind", oldKind)
                if (live) flags.add(
                    "type",
                    if (oldKind == "relationship") "A fact about a relationship, kept as a plain Note: is it a stable detail of a Person (a property), or a link?"
                    else "A '${oldKind ?: "style"}' fact, kept as a plain Note: is it a Principle (a preference), a Dynamic (a when-then rule), or really a Note?",
                )
            }
        }
        val home = home(n.ref, areas, flags, linked, live)
        homeLink(id, home)
        if (flags.empty && live) flags.add("form", FORM_HINT)
        flag(row, flags)
        add(main, row)
    }

    private fun resolution(n: ExportFile.OldNode, areas: Map<String, String>, replaced: Boolean) {
        val id = idFor(n, "resolution")
        val text = n.str("text") ?: "(no text)"
        kind[n.ref] = "Protocol"; newId[n.ref] = id
        val flags = Flags()
        val row = Row(id)
        title(row, text, flags)
        val old = n.str("status")
        row.s("status", when (old) { "idea", "trying", "working" -> old; "superseded" -> "retired"; else -> "idea" })
        row.n("version", 1); row.s("converted_from", "Resolution"); row.s("visibility", visOf(n))
        row.list("spheres", spheres(n.ref)); row.list("tags", tags(n.ref))
        row.dt("created_at", n.str("created_at") ?: now); row.dt("updated_at", n.str("updated_at") ?: n.str("created_at") ?: now)
        carryRest(row, n)
        val home = home(n.ref, areas, flags, outOf(n.ref, "ADDRESSES").map { it.to }, !replaced && old != "superseded")
        homeLink(id, home)
        if (old == "superseded") archive[id] = "Protocol"
        if (flags.empty && !replaced && old != "superseded") flags.add("form", FORM_HINT)
        flag(row, flags)
        add("Protocol", row)
    }

    // ------------------------------------------------------------------------------------------------ Events

    private fun event(e: ExportFile.OldNode) {
        val id = idFor(e, "event")
        val type = e.str("type")
        val text = e.str("text") ?: ""
        val at = e.str("at")
        val common = { r: Row ->
            r.s("visibility", visOf(e)); r.s("converted_from", "Event")
            r.list("spheres", spheres(e.ref)); r.list("tags", tags(e.ref))
            r.dt("at", at); r.dt("created_at", at ?: now)
            carryRest(r, e)
        }
        when {
            type == "action" -> {
                kind[e.ref] = "Move"; newId[e.ref] = id
                val row = Row(id); common(row)
                val leak = secret(text, e.str("reason"))
                row.s("action", e.str("action")?.let { if (it == "stay-silent") "hold" else it } ?: "just-talk")
                row.s("origin", e.str("origin") ?: "noticed")
                row.s("reason", if (leak) MemoryConvert.REDACTED else e.str("reason") ?: "(no reason recorded)")
                row.s("text", if (leak) MemoryConvert.REDACTED else text)
                row.s("outcome", "unknown")
                if (leak) { redacted++; row.s("convert_review", "secret"); row.s("convert_hint", "Its text looked like a secret, so it was withheld."); flagged["secret"] = (flagged["secret"] ?: 0) + 1 }
                add("Move", row)
            }
            type == "purchase" && (e.num("price") != null || e.raw("available") == JsonPrimitive(false)) -> {
                kind[e.ref] = "Quote"; newId[e.ref] = id
                val row = Row(id); common(row)
                val item = outOf(e.ref, "OF").firstNotNullOfOrNull { f.nodes[it.to]?.str("name") }
                val place = outOf(e.ref, "AT").firstNotNullOfOrNull { f.nodes[it.to]?.str("name") }
                val qty = e.num("qty") ?: 1.0
                val unit = e.str("unit") ?: "pc"
                val price = e.num("price")
                row.s("title", "quote ${item ?: "item"}@${place ?: "place"}")
                row.n("price", price); row.n("qty", qty); row.s("unit", unit); row.s("base_unit", unit); row.n("qty_in_base", qty)
                if (price != null && qty > 0) row.n("unit_price", price / qty)
                row.b("available", (e.raw("available") as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true)
                val leak = secret(text)
                row.s("note", if (leak) MemoryConvert.REDACTED else text)
                if (leak) { redacted++; row.s("convert_review", "secret"); row.s("convert_hint", "Its text looked like a secret, so it was withheld."); flagged["secret"] = (flagged["secret"] ?: 0) + 1 }
                add("Quote", row)
            }
            else -> {
                kind[e.ref] = "Event"; newId[e.ref] = id
                val row = Row(id); common(row)
                val flags = Flags()
                val newType = when (type) {
                    "said", "happened", "decline" -> type
                    "attempt" -> e.str("outcome") ?: "unsure"
                    "observation", "memory", "purchase" -> "happened"
                    else -> type ?: "said"
                }
                row.s("type", newType)
                row.s("key", e.str("key"))
                if (secret(text)) { row.s("title", MemoryConvert.REDACTED); redacted++; flags.add("secret", "Its text looked like a secret, so it was withheld.") } else row.s("title", text)
                for (k in listOf("context", "feeling", "when_text", "when_certainty", "unit")) row.s(k, e.str(k))
                for (k in listOf("intensity", "qty", "price")) row.n(k, e.num(k))
                row.dt("when_from", e.str("when_from")); row.dt("when_to", e.str("when_to"))
                if (type == "observation") flags.add("lesson", "A feeling noted at the time: keep it as an Event, or turn it into a Lesson (a lived episode and what it taught)?")
                flag(row, flags)
                add("Event", row)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ links

    private fun relationships() {
        val dependsOn = HashMap<String, MutableSet<String>>()
        fun reaches(from: String, target: String, seen: MutableSet<String> = HashSet()): Boolean {
            if (from == target) return true
            if (!seen.add(from)) return false
            return dependsOn[from].orEmpty().any { reaches(it, target, seen) }
        }
        val importEvent = MemoryConvert.CONVERT_EVENT
        var cycles = 0

        for (r in f.relationships) {
            val fk = kind[r.from]; val tk = kind[r.to]
            if (fk == null || tk == null) continue
            val a = newId.getValue(r.from); val b = newId.getValue(r.to)
            when (r.type) {
                "ABOUT" -> link("ABOUT", fk, tk, a, b)
                "DERIVED_FROM" -> if (tk == "Event") link("FROM", "Note", "Event", a, b) else link("ABOUT", fk, tk, a, b, "role" to "derived_from")
                "BLOCKS" -> if (fk == "Obstacle") link("BLOCKS", "Obstacle", tk, a, b) else link("ABOUT", fk, tk, a, b, "role" to "blocks")
                "ADDRESSES" -> if (fk == "Protocol" && tk == "Obstacle") link("RESOLVES", "Protocol", "Obstacle", a, b) else link("ABOUT", fk, tk, a, b, "role" to "addresses")
                "INVOLVES" -> if (tk == "Person") link("INVOLVES", fk, "Person", a, b, "role" to "about")
                "BECAUSE" -> link("ABOUT", fk, tk, a, b, "role" to "because")
                "REVISES", "SUPERSEDES" -> {
                    link("SUPERSEDES", fk, tk, a, b)
                    archive[b] = tk
                }
                "DEPENDS_ON" -> if (fk in WANTS && tk in WANTS) {
                    if (reaches(r.to, r.from)) { cycles++; link("ABOUT", fk, tk, a, b, "role" to "depends_on (a cycle, so not a DEPENDS_ON)") } else { dependsOn.getOrPut(r.from) { HashSet() } += r.to; link("DEPENDS_ON", fk, tk, a, b) }
                }
                "OF" -> if (fk == "Quote") link("USES", "Quote", "Thing", a, b, "role" to "item") else link("ABOUT", fk, tk, a, b, "role" to "item")
                "AT" -> if (fk == "Quote") link("USES", "Quote", "Thing", a, b, "role" to "place") else link("ABOUT", fk, tk, a, b, "role" to "place")
            }
        }
        if (cycles > 0) notes += "$cycles DEPENDS_ON links would have made a cycle, which the schema forbids; each is kept as an ABOUT link with role 'depends_on (a cycle, so not a DEPENDS_ON)'."

        // Provenance: every derived Note names the Event it came from. Without one in the file, it names the import itself.
        val derived = setOf("Principle", "Obstacle", "Protocol", "Note")
        val hasFrom = (links.entries.filter { it.key.startsWith("FROM|") }.flatMap { it.value }).map { it.a }.toSet()
        for ((ref, k) in kind) {
            if (k !in derived) continue
            val id = newId.getValue(ref)
            if (id !in hasFrom) {
                link("FROM", "Note", "Event", id, importEvent)
                markerRank = maxOf(markerRank, rank(rowById[id]?.p?.get("visibility")?.jsonPrimitive?.contentOrNull))
            }
        }
        // A source Event is at least as private as what was derived from it (schema check 17).
        for (l in links.entries.filter { it.key.startsWith("FROM|") }.flatMap { it.value }) {
            val note = rowById[l.a] ?: continue
            val event = rowById[l.b] ?: continue
            if (rank(note.p["visibility"]?.jsonPrimitive?.contentOrNull) > rank(event.p["visibility"]?.jsonPrimitive?.contentOrNull)) {
                event.p["visibility"] = note.p["visibility"]!!
            }
        }
    }

    private var markerRank = 0

    // ------------------------------------------------------------------------------------------------ output

    /** The whole file, verbatim, as `Legacy` nodes and `LEGACY_LINK` relationships: every property with an `old_` prefix, so nothing in it can collide with the new layout. */
    private fun stageBatches(): List<ConvertBatch> {
        // A property the file holds as an object (a date written as {} by an older exporter) cannot be a property value: it is kept as its text.
        fun old(props: JsonObject) = JsonObject(props.filter { it.value !is JsonNull }.mapKeys { "old_" + it.key }.mapValues { (_, v) -> if (v is JsonObject) JsonPrimitive(v.toString()) else v })
        val nodeRows = f.nodes.values.map { n -> buildJsonObject { put("ref", n.ref); put("kind", n.label); put("p", old(n.props)) } }
        val linkRows = f.relationships.mapIndexed { i, r -> buildJsonObject { put("a", r.from); put("b", r.to); put("type", r.type); put("n", i); put("p", old(r.props)) } }
        return listOf(
            ConvertBatch("stage nodes", "UNWIND \$rows AS r MERGE (l:Legacy {ref: r.ref}) SET l += r.p SET l.kind = r.kind RETURN count(l) AS c", nodeRows, relationship = false, phase = Phase.STAGE),
            ConvertBatch(
                "stage links",
                "UNWIND \$rows AS r MATCH (a:Legacy {ref: r.a}) MATCH (b:Legacy {ref: r.b}) MERGE (a)-[k:LEGACY_LINK {type: r.type, n: r.n}]->(b) SET k += r.p RETURN count(k) AS c",
                linkRows, relationship = true, phase = Phase.STAGE,
            ),
        )
    }

    /** Which staged item became which new node, and what is kept as something other than a node (Topics become tags). */
    private fun accountBatches(): Pair<List<ConvertBatch>, Int> {
        val out = ArrayList<ConvertBatch>()
        var n = 0
        for (label in kind.values.distinct()) {
            val rows = kind.filterValues { it == label }.keys.map { ref -> buildJsonObject { put("ref", ref); put("id", newId.getValue(ref)) } }
            n += rows.size
            out += ConvertBatch(
                "BECAME $label",
                "UNWIND \$rows AS r MATCH (l:Legacy {ref: r.ref}) MATCH (n:$label {id: r.id}) MERGE (l)-[b:BECAME]->(n) SET b.how = 'draft' RETURN count(b) AS c",
                rows, relationship = true, phase = Phase.ACCOUNT,
            )
        }
        val kept = f.nodes.values.mapNotNull { node ->
            when (node.label) {
                "Topic" -> node.ref to "tags"
                "JarvisConfig", "Migration" -> node.ref to "staging only"
                else -> null
            }
        }
        if (kept.isNotEmpty()) {
            n += kept.size
            out += ConvertBatch(
                "kept as tags or in staging only",
                "UNWIND \$rows AS r MATCH (l:Legacy {ref: r.ref}) SET l.handled_as = r.how RETURN count(l) AS c",
                kept.map { (ref, how) -> buildJsonObject { put("ref", ref); put("how", how) } }, relationship = false, phase = Phase.ACCOUNT,
            )
        }
        return out to n
    }

    private fun finish(): ConvertPlan {
        val batches = ArrayList<ConvertBatch>()
        batches += stageBatches()
        val order = listOf("Area", "Profile", "Person", "Thing", "Task", "Routine", "Principle", "Obstacle", "Protocol", "Note", "Event", "Move", "Quote")
        val counts = LinkedHashMap<String, Int>()
        for (k in order) {
            val list = rows[k] ?: continue
            val labels = labelsOf.getValue(k)
            if (k != "Profile") counts[k] = list.size
            val fields = list.flatMap { it.d.keys }.distinct()
            // A node that is already there is left as it is: the person's own notes, an Area they made, and what Gemini has formed since a first, cut-short run.
            // Only the profile is written onto the existing Person.
            val cypher = if (k == "Profile") buildString {
                append("UNWIND \$rows AS r MERGE (n:${labels.main} {id: r.id}) SET n += r.p ")
                for (f in fields) append("SET n.$f = datetime(r.d.$f) ")
                append("RETURN count(n) AS c")
            } else buildString {
                append("UNWIND \$rows AS r MERGE (n:${labels.main} {id: r.id}) ON CREATE SET ")
                append((listOfNotNull(labels.extra.takeIf { it.isNotEmpty() }?.joinToString(":", "n:"), "n += r.p") + fields.map { "n.$it = datetime(r.d.$it)" }).joinToString(", "))
                append(" SET n += r.old RETURN count(n) AS c")
            }
            batches += ConvertBatch(k, cypher, list.map { it.json() }, relationship = false)
        }
        var relCount = 0
        for ((key, list) in links) {
            val (type, from, to) = linkKinds.getValue(key)
            relCount += list.size
            val props = if (list.any { it.p.isNotEmpty() }) "SET x += r.p " else ""
            val cypher = "UNWIND \$rows AS r MATCH (a:$from {id: r.a}) MATCH (b:$to {id: r.b}) MERGE (a)-[x:$type]->(b) $props" + "RETURN count(x) AS c"
            batches += ConvertBatch("$type $from to $to", cypher, list.map { l ->
                buildJsonObject { put("a", l.a); put("b", l.b); put("p", l.p) }
            }, relationship = true)
        }
        for (k in archive.values.distinct()) {
            val ids = archive.filterValues { it == k }.keys
            val cypher = "UNWIND \$rows AS r MATCH (n:$k {id: r.id}), (ar:Archive {id: 'archive'}) OPTIONAL MATCH (n)-[x:IN]->(c) WHERE NOT c:Archive " +
                "FOREACH (_ IN CASE WHEN x IS NULL THEN [] ELSE [1] END | DELETE x) " +
                "MERGE (n)-[y:IN]->(ar) ON CREATE SET y.at = datetime(\$now), y.from = c.id RETURN count(y) AS c"
            batches += ConvertBatch("archive $k", cypher, ids.map { buildJsonObject { put("id", it) } }, relationship = true)
        }
        val moved = archive.size
        val (account, accounted) = accountBatches()
        batches += account
        return ConvertPlan(
            batches = batches,
            nodes = counts,
            relationships = relCount,
            archived = moved,
            flagged = flagged,
            redacted = redacted,
            notes = notes,
            sourceNodes = f.nodes.size,
            sourceRelationships = f.relationships.size,
            leftOut = f.leftOut,
            exportedAt = f.exportedAt,
            accounted = accounted,
            markerVisibility = RANK.entries.first { it.value == markerRank }.key,
        )
    }

    companion object {
        private const val FORM_HINT = "A draft the app made by rules. Read the original (its BECAME source) and give it its best form: the right kind, a short title with the original wording kept in the body, the right home, every link."
        /** What a reviewer is asked, most urgent first. */
        private val RANK = HardRules.VISIBILITY_RANK
        val PRIORITY = listOf("secret", "define", "type", "home", "link", "lesson", "form")
        private val WANTS = setOf("Task", "Routine", "Appointment", "Project")
    }
}
