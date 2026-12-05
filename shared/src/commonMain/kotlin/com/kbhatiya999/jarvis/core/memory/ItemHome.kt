package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 40/2.2 What an item is and where it lives, in one small chip ("Project · Work", "Task · Health", "Routine · Home", "Goal · No home yet"), read from the phone's read-only catalogue copy. Pure: no read, no write.
 *
 * The kind is the item's main PARA kind as [ParaTree.kindOf] names it (the catalogue lists the real labels: Project, Task, Routine, Appointment, Goal, Area, Resource ...). The home is the item's `IN` home, or for a Project its Area
 * (`SERVES`); an Area or a Resource is a home itself and has none. An item with no home says [NO_HOME] (that is real information, so it is never left blank), an archived one says [ARCHIVED], and an item the
 * catalogue copy does not hold says [NOT_READ] (the copy is read every six hours; it never guesses).
 */
object ItemHome {
    const val NO_HOME = "No home yet"
    const val ARCHIVED = "Archived"
    const val NOT_READ = "not read yet"

    /** The kinds that are homes themselves: they sit at the top of the structure and are never "homeless". */
    private val HOMES = setOf("Area", "Resource")

    /** The chip for [e] ("Project · Work"). [byId] is the catalogue by id (to name a home that the entry only holds by id); [fallbackKind] is said when the copy does not hold the item. */
    fun chip(e: CatalogueEntry?, byId: Map<String, CatalogueEntry>, fallbackKind: String = "Item"): String {
        if (e == null) return "$fallbackKind · $NOT_READ"
        val kind = ParaTree.kindOf(e)
        if (kind in HOMES) return kind
        if (e.archived) return "$kind · $ARCHIVED"
        val home = (e.homeId ?: e.servesId)?.let(byId::get)?.title ?: e.home?.takeIf { it.isNotBlank() }
        // a Goal is not a PARA bucket: it is said "Goal in <Area>"; a Project says "Project · <Area>"; Tasks, Routines and Obstacles say their home
        if (kind == "Goal") return if (home != null) "Goal in $home" else "Goal · $NO_HOME"
        return "$kind · ${home ?: NO_HOME}"
    }

    /** The one plain line under a row for what an item needs first (`DEPENDS_ON`) and what is in its way (an Obstacle that `BLOCKS` it), or null when neither is known: "Needs first: wash khichdi utensils · In the way: difficulty washing spoons". */
    fun dependLine(e: CatalogueEntry?): String? = e?.let {
        listOfNotNull(it.needs.takeIf { n -> n.isNotEmpty() }?.let { n -> "Needs first: " + n.joinToString("; ") }, it.blockedBy.takeIf { b -> b.isNotEmpty() }?.let { b -> "In the way: " + b.joinToString("; ") })
            .joinToString(" · ").ifBlank { null }
    }

    /** A lookup over one catalogue copy, built once per draw and asked once per row. */
    class Lookup internal constructor(private val byId: Map<String, CatalogueEntry>) {
        fun chip(id: String, fallbackKind: String = "Item"): String = chip(byId[id], byId, fallbackKind)
        fun dependLine(id: String): String? = dependLine(byId[id])

        /** Whether the copy holds [id] as a small task (a Task, not a Project): a small task should not carry a hard date. */
        fun isSmallTask(id: String): Boolean = byId[id]?.let { ParaTree.kindOf(it) == "Task" } == true
    }

    fun lookup(catalogue: List<CatalogueEntry>): Lookup = Lookup(catalogue.associateBy { it.id })
}
