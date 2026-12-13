package com.kbhatiya999.jarvis.core.memory.local

/**
 * 84/6.1 The one order of a Project's steps: open before done, then a step after the open steps it `DEPENDS_ON`, then the earlier due date,
 * then the older one (title last, so the order never changes between reads). A dependency cycle is broken by due date and age.
 */
object StepOrder {
    fun sort(steps: List<CatalogueEntry>): List<CatalogueEntry> {
        val (done, open) = steps.sortedWith(
            compareBy<CatalogueEntry> { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.createdMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() }.thenBy { it.id },
        ).partition { it.status == "done" }
        val left = open.toMutableList()
        val out = ArrayList<CatalogueEntry>(steps.size)
        while (left.isNotEmpty()) {
            val waiting = left.mapTo(HashSet()) { it.id }
            val next = left.firstOrNull { step -> step.needsIds.none { it != step.id && it in waiting } } ?: left.first()
            left.remove(next)
            out += next
        }
        return out + done
    }
}
