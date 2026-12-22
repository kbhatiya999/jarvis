package com.kbhatiya999.jarvis.core

import java.io.File

/**
 * 76/5.19: source files read by guard tests live in `shared/` or, for what moved, in `core-coach/`, `adapter-neo4j/` or `core-voice/`. Same paths, same names:
 * give the `shared/` location and get the file wherever it now is.
 */
object CoachSources {
    private fun moved(path: String, module: String): String = when {
        path.startsWith("../shared/") -> "../$module/" + path.removePrefix("../shared/")
        path.startsWith("src/commonMain") -> "../$module/$path"
        else -> path
    }

    private fun find(path: String, name: String?): File {
        fun at(p: String) = if (name == null) File(p) else File(p, name)
        return at(path).takeIf { it.exists() }
            ?: at(moved(path, "core-coach")).takeIf { it.exists() }
            ?: at(moved(path, "adapter-neo4j")).takeIf { it.exists() }
            ?: at(moved(path, "core-voice"))
    }

    fun file(dir: File, name: String): File = find(dir.path, name)

    fun of(path: String): File = find(path, null)
}
