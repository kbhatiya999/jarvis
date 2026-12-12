package com.kbhatiya999.jarvis.core

import java.io.File

/**
 * 76/5.19: source files read by guard tests live in `shared/` or, for the engines that moved, in `core-coach/`. Same paths, same names:
 * give the `shared/` location and get the file wherever it now is.
 */
object CoachSources {
    private fun alt(path: String): String = when {
        path.startsWith("../shared/") -> "../core-coach/" + path.removePrefix("../shared/")
        path.startsWith("src/commonMain") -> "../core-coach/$path"
        else -> path
    }

    fun file(dir: File, name: String): File = File(dir, name).takeIf { it.exists() } ?: File(alt(dir.path), name)

    fun of(path: String): File = File(path).takeIf { it.exists() } ?: File(alt(path))
}
