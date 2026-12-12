package com.kbhatiya999.jarvis.core.memory

/**
 * 76/5.4 Guards that read "the memory" as text read `Memory.kt` together with the extension files its members moved to (the ops files and `ItemMutations.kt`).
 * The extension files come first, so a call that sat before its definition in the one big file still comes before it.
 */
object MemorySources {
    private val dir = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")

    /** The files that hold what used to be `Memory.kt`, extension files first. */
    val files: List<java.io.File> get() =
        (dir.listFiles().orEmpty().filter { it.name.endsWith("Ops.kt") || it.name == "ItemMutations.kt" }.sortedBy { it.name } + java.io.File(dir, "Memory.kt"))

    /** The code of all of them without comment lines, as one text. */
    fun code(): String = files.joinToString("\n") { f -> f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n") }
}
