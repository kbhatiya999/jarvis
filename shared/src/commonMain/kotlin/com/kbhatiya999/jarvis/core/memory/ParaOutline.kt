package com.kbhatiya999.jarvis.core.memory

/**
 * 40/1.2 The Structure tree as an outline that opens and closes: pure, no UI. [ParaTree.Tree] holds the data; this says which headings there are, what each opens to, how many things are under it, and which
 * keys are open. The screen keeps the open keys as one string ([format], [parse]) in `rememberSaveable`, so it starts collapsed and survives returning to the tab. The keys are plain strings
 * (`projects`, `area:<id>`, `area:<id>:routines`, `archive:Task`), so a key made for one tree is harmless on another.
 */
object ParaOutline {
    const val PROJECTS = "projects"
    const val AREAS = "areas"
    const val RESOURCES = "resources"
    const val ARCHIVE = "archive"
    const val COMING = "coming"
    const val WAITING = "waiting"
    const val NO_HOME = "health:nohome"
    const val TWO_HOMES = "health:twohomes"
    const val EMPTY = "health:empty"
    const val QUEUED = "queued"

    /** One heading: the key that opens it, what it says and how many things are under it. */
    data class Heading(val key: String, val title: String, val count: Int)

    /** What an Area opens to, in this order. */
    enum class AreaGroup(val key: String, val label: String) {
        PROJECTS("projects", "Projects"), ROUTINES("routines", "Routines"), NOTES("notes", "Notes and resources"),
    }

    fun areaKey(id: String) = "area:$id"
    fun areaGroupKey(id: String, g: AreaGroup) = "area:$id:${g.key}"
    fun archiveKey(kind: String) = "archive:$kind"

    /**
     * 40/1.3 The four official PARA buckets and nothing else, in this order: Projects, Areas, Resources, Archive. There is no Goals bucket: a goal is the long-term vision inside an Area (its projects
     * advance it), so goals show inside their Area ([AreaGroup.GOALS]); routines, tasks and obstacles are execution items and show inside their Area too ([AreaGroup.ROUTINES], [AreaGroup.NOTES]).
     */
    fun top(tree: ParaTree.Tree): List<Heading> = listOf(
        Heading(PROJECTS, "Projects", tree.projects.size),
        Heading(AREAS, "Areas", tree.areas.size),
        Heading(RESOURCES, "Resources", tree.resources.size),
        Heading(ARCHIVE, "Archive", tree.archive.total),
    )

    /** Not buckets: what is waiting for Hand over, GTD Waiting For, and what is coming up, collapsed, under the four ([coming] is how many deadlines are not due today). Left out when empty. */
    fun extras(tree: ParaTree.Tree, coming: Int = 0, waitingFor: Int = 0): List<Heading> = buildList {
        if (tree.waiting.isNotEmpty()) add(Heading(QUEUED, "Queued", tree.waiting.size))
        if (waitingFor > 0) add(Heading(WAITING, "Waiting for", waitingFor))
        if (coming > 0) add(Heading(COMING, "Coming up", coming))
    }

    /** The health signals that have something to list, as headings that open to plain rows (no buttons): No home, Two homes, Empty. The cap line is [ParaHealth.Report.capLine]. */
    fun healthHeadings(h: ParaHealth.Report): List<Heading> = buildList {
        if (h.noHome.isNotEmpty()) add(Heading(NO_HOME, "No home", h.noHome.size))
        if (h.twoHomes.isNotEmpty()) add(Heading(TWO_HOMES, "Two homes", h.twoHomes.size))
        if (h.empty.isNotEmpty()) add(Heading(EMPTY, "Empty", h.empty.size))
    }

    fun healthRows(h: ParaHealth.Report, key: String): List<ParaTree.Row> = when (key) { NO_HOME -> h.noHome; TWO_HOMES -> h.twoHomes; EMPTY -> h.empty; else -> emptyList() }

    /** The line under the Archive heading (always shown, even closed). */
    const val ARCHIVE_NOTE = "Done or on hold. Nothing is deleted."

    /** How many things an Area holds (its Projects and everything else in it). */
    fun areaCount(a: ParaTree.Area) = a.items + a.projects.size

    /** The groups an Area opens to, with their counts; a group with nothing in it is left out. */
    fun areaGroups(a: ParaTree.Area): List<Heading> = AreaGroup.entries.mapNotNull { g ->
        val n = if (g == AreaGroup.PROJECTS) a.projects.size else areaRows(a, g).size
        if (n > 0) Heading(areaGroupKey(a.id, g), g.label, n) else null
    }

    /** The plain rows of an Area's group (Projects and Routines are drawn from their own richer rows: [ParaTree.Area.projects], [ParaTree.Area.routines]). */
    fun areaRows(a: ParaTree.Area, g: AreaGroup): List<ParaTree.Row> = when (g) {
        AreaGroup.PROJECTS -> emptyList()
        AreaGroup.ROUTINES -> a.routines.map { it.row }
        AreaGroup.NOTES -> a.members.filter { it.kind != "Routine" }
    }

    /** The Archive by kind, the biggest first. */
    fun archiveGroups(a: ParaTree.Archive): List<Heading> =
        a.byKind.entries.sortedWith(compareBy({ -it.value }, { it.key })).map { Heading(archiveKey(it.key), it.key, it.value) }

    fun archiveRows(a: ParaTree.Archive, kind: String): List<ParaTree.Row> = a.rows.filter { it.kind == kind }

    // ---- what is open

    fun isOpen(open: Set<String>, key: String) = key in open

    fun toggle(open: Set<String>, key: String): Set<String> =
        if (key in open) open.filterNot { it == key || it.startsWith("$key:") }.toSet() else open + key

    /** The open keys as one string for `rememberSaveable` (keys never hold a newline). */
    fun format(open: Set<String>): String = open.sorted().joinToString("\n")
    fun parse(s: String): Set<String> = s.lineSequence().filter { it.isNotBlank() }.toSet()

    /** The marker in front of a heading. */
    fun marker(open: Boolean) = if (open) "▾" else "▸"

    /**
     * The keys to open so that item [id] is on screen (the screen scrolls to it after a link from Today): the heading it lives under, its Area and group, its horizon, or the Archive for `archive`. Empty when
     * the tree does not show the id.
     */
    fun reveal(tree: ParaTree.Tree, id: String): Set<String> {
        if (id == ARCHIVE) return setOf(ARCHIVE)
        if (tree.projects.any { it.id == id }) {
            val area = tree.areas.firstOrNull { a -> a.projects.any { it.id == id } }
            return if (area == null) setOf(PROJECTS) else setOf(PROJECTS, AREAS, areaKey(area.id), areaGroupKey(area.id, AreaGroup.PROJECTS))
        }
        tree.areas.firstOrNull { it.id == id }?.let { return setOf(AREAS) }
        for (a in tree.areas) for (g in AreaGroup.entries) if (areaRows(a, g).any { it.id == id }) return setOf(AREAS, areaKey(a.id), areaGroupKey(a.id, g))
        if (tree.resources.any { it.id == id }) return setOf(RESOURCES)
        tree.archive.rows.firstOrNull { it.id == id }?.let { return setOf(ARCHIVE, archiveKey(it.kind)) }
        return emptySet()
    }

    // ---- the chips of a row

    /** The status a row shows as a chip: paused, forming or dropped; null for anything else (active, done: nothing to say). */
    fun statusLabel(status: String?, paused: Boolean = false): String? = when {
        paused -> "paused"
        status == "waiting" || status == "paused" -> "paused"
        status == "forming" -> "forming"
        status == "dropped" -> "dropped"
        else -> null
    }

    /** A row with a change waiting for Gemini says which, as plain information ("Retire waiting"); null when none. [op] is the wire word of [ReorgRequest.Op]. */
    fun pendingLabel(op: String?): String? = op?.let { (ReorgRequest.Op.parse(it)?.title ?: it) + " waiting" }
}
