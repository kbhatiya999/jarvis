package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 09/4.3: the handover (`docs/handover`) is read instead of the code, so it must not point at what is gone. Every relative link and every backticked `.kt` or `.md` path in it must resolve to a real
 * file, and every page must be in the README. This does not require every source file to be named (the pages explain classes by name) and does not look at the `IN PROGRESS` markers (they
 * exist while a plan is being built; closing it greps for them once). The rule that a change updates the handover in the same commit is in AGENTS.md.
 */
class HandoverGuardTest {
    private val root = java.io.File("..")
    private val handover: java.io.File by lazy {
        val active = java.io.File(root, "docs/handover")
        if (active.isDirectory) active
        else java.io.File(root, "docs/archive").listFiles { f -> f.isDirectory }.orEmpty()
            .sortedByDescending { it.name }
            .map { java.io.File(it, "handover") }
            .firstOrNull { it.isDirectory }
            ?: active
    }
    private val pages get() = handover.listFiles { f -> f.extension == "md" }.orEmpty().sortedBy { it.name }

    /** The short names the handover README defines for its paths. */
    private val prefixes = mapOf(
        "core/" to "shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/",
        "memory/" to "shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/",
        "local/" to "shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/local/",
        "app/" to "app/src/main/java/com/kbhatiya999/jarvis/",
        "tests/" to "shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/",
    )

    private val skipDirs = setOf("build", ".gradle", ".git", ".idea", "node_modules", ".secrets", ".scratch")

    /** Every file name in the repository (outside build output), to find a bare name like `Memory.kt`. */
    private val allNames: Set<String> by lazy {
        root.walkTopDown().onEnter { it.name !in skipDirs }.filter { it.isFile }.map { it.name }.toSet()
    }

    private val docRoot: java.io.File by lazy { handover.parentFile }

    /** The extracted core modules at the repository root (`core-persona`, ...): a folder `core-*` with its own `build.gradle.kts`. */
    private val coreModules: List<java.io.File> by lazy { root.listFiles { f -> f.isDirectory && f.name.startsWith("core-") && java.io.File(f, "build.gradle.kts").exists() }.orEmpty().toList() }

    private fun exists(token: String, from: java.io.File): Boolean {
        val t = token.removePrefix("./")
        if (java.io.File(root, t).exists() || java.io.File(from.parentFile, t).exists()) return true
        if (t.startsWith("docs/") && java.io.File(docRoot, t.removePrefix("docs/")).exists()) return true
        // 76/1.1 `app/<File>.kt` names a file anywhere under the app's Kotlin sources, so a page survives a screen moving into a sub-package.
        if (t.startsWith("app/") && AppSources.file(t.removePrefix("app/")).exists()) return true
        for ((short, full) in prefixes) if (t.startsWith(short) && java.io.File(root, full + t.removePrefix(short)).exists()) return true
        // 76/2.1 `core/...` and `tests/...` also name files in the extracted core modules (`core-persona`, ...), which keep the same package folders.
        // 76/5.19 a `shared/...` path also resolves in the core module that now holds the file.
        if (t.startsWith("shared/") && coreModules.any { java.io.File(it, t.removePrefix("shared/")).exists() }) return true
        for (m in coreModules) {
            val under = when { t.startsWith("core/") -> "src/commonMain/kotlin/com/kbhatiya999/jarvis/core/" + t.removePrefix("core/")
                t.startsWith("tests/") -> "src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/" + t.removePrefix("tests/")
                else -> continue }
            if (java.io.File(m, under).exists()) return true
        }
        // Files named on their own live somewhere in the repo; a path that ends in a name must still end in a real file of that name.
        return "/" !in t && t in allNames
    }

    @Test fun everyLinkAndFilePathTheHandoverNamesResolves() {
        assertTrue(handover.exists() && pages.isNotEmpty(), "the handover pages were found")
        val bad = ArrayList<String>()
        for (page in pages) {
            val text = page.readText()
            // [text](relative/path.md#anchor)
            Regex("""\]\(([^)\s]+)\)""").findAll(text).map { it.groupValues[1] }.filterNot { it.startsWith("http") || it.startsWith("#") || it.startsWith("mailto:") }.forEach { link ->
                val path = link.substringBefore('#')
                val resolvedFromOriginalRoot = path.startsWith("../../") && java.io.File(root, path.removePrefix("../../")).exists()
                // 76/5.19 a link into `shared/src/...` also resolves in the extracted core module that now holds the file.
                val rel = path.removePrefix("../../").removePrefix("../")
                val inCoreModule = rel.startsWith("shared/") && coreModules.any { java.io.File(it, rel.removePrefix("shared/")).exists() }
                if (path.isNotEmpty() && !java.io.File(page.parentFile, path).exists() && !java.io.File(root, path).exists() && !resolvedFromOriginalRoot && !inCoreModule) bad += "${page.name}: link ($link)"
            }
            // `path/or/File.kt` and `File.md`
            Regex("""`([A-Za-z0-9_./-]+\.(?:kt|md))`""").findAll(text).map { it.groupValues[1] }.distinct().forEach { token ->
                if (!exists(token, page)) bad += "${page.name}: `$token`"
            }
        }
        assertEquals(emptyList(), bad, "the handover names files that are not there: fix the page (where it and the code disagree the code wins)")
    }

    @Test fun everyPageIsInTheReadme() {
        val readme = java.io.File(handover, "README.md").readText()
        val missing = pages.filter { it.name != "README.md" && "](${it.name})" !in readme }.map { it.name }
        assertEquals(emptyList(), missing, "list these pages in docs/handover/README.md")
    }

    @Test fun theRuleIsWrittenWhereEveryAgentReadsIt() {
        val agents = java.io.File(root, "AGENTS.md").readText()
        assertTrue("The handover is part of every change" in agents && "x.y" in agents && "docs/handover" in agents, "AGENTS.md holds the handover rule")
        assertTrue("@AGENTS.md" in java.io.File(root, "CLAUDE.md").readText(), "CLAUDE.md imports AGENTS.md, so the rule reaches every session")
    }
}
