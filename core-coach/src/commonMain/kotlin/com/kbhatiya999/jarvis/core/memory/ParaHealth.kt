package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.domain.HardRules

/**
 * 40/1.3 The official PARA health signals as a pure function of the live catalogue (no read, no write, no model): how many projects are active against the cap, items with no home, items with two homes,
 * and active projects with nothing in them. They are information only: the Structure screen has no button for them; the person tells Jarvis and Gemini cleans up at Hand over.
 */
object ParaHealth {
    /** PARA suggests at most this many active projects at once. */
    const val ACTIVE_PROJECT_CAP = HardRules.ACTIVE_PROJECT_CAP

    data class Report(val activeProjects: Int = 0, val noHome: List<ParaTree.Row> = emptyList(), val twoHomes: List<ParaTree.Row> = emptyList(), val empty: List<ParaTree.Row> = emptyList()) {
        val overCap get() = activeProjects > ACTIVE_PROJECT_CAP
        /** "17 active projects: PARA suggests at most 8" when over the cap, "3 active projects (PARA suggests at most 8)" when not. */
        fun capLine(): String = if (overCap) "$activeProjects active projects: PARA suggests at most $ACTIVE_PROJECT_CAP" else "$activeProjects active projects (PARA suggests at most $ACTIVE_PROJECT_CAP)"
    }

    /** Kinds that need no home of their own: they are the structure, or people and things, or tied to a time. */
    private val NEEDS_NO_HOME = setOf("Area", "Resource", "Person", "Appointment")

    /** [live] is the live (not archived, not ended) part of the copy; [row] draws one entry as the tree's row. */
    fun of(live: List<CatalogueEntry>, row: (CatalogueEntry) -> ParaTree.Row): Report {
        val active = live.filter { "Project" in it.kinds && it.status == "active" }
        val homed = live.mapNotNull { it.homeId }.toSet()
        return Report(
            activeProjects = active.size,
            noHome = live.filter { e -> e.kinds.none { it in NEEDS_NO_HOME } && e.homeId == null && e.servesId == null }.map(row),
            twoHomes = live.filter { (it.homeCount ?: 0) >= 2 }.map(row),
            empty = active.filter { it.id !in homed }.map(row),
        )
    }
}
