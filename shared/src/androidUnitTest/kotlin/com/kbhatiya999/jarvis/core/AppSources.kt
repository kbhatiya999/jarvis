package com.kbhatiya999.jarvis.core

import java.io.File

/**
 * 76/1.1 The one place guard tests learn where the Android app's sources live. Guards read `app/` as text from the `:shared` test
 * working directory; before this helper ~38 tests each hard-coded `../app/src/main/java/com/kbhatiya999/jarvis/<File>.kt`, so moving
 * a screen into a sub-package broke every guard that named it. Now a guard names a file, and [file] finds it anywhere under the app's
 * Kotlin sources (a sub-package move changes nothing), while [kotlinFiles] scans recursively.
 */
object AppSources {
    /** `app/src/main`, relative to the `:shared` test working directory. */
    val main = File("../app/src/main")

    /** `app/src/main/java`, the root of all Kotlin source sets of the app. */
    val javaRoot = File(main, "java")

    /** The app's base package directory. Sub-packages live below it. */
    val kotlinDir = File(javaRoot, "com/kbhatiya999/jarvis")

    val manifest = File(main, "AndroidManifest.xml")
    val res = File(main, "res")
    val assets = File(main, "assets")

    /** Every app `.kt` file, at any depth under [kotlinDir]. */
    fun kotlinFiles(): List<File> = kotlinDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /**
     * The app source file called [name] (for example `"NowScreen.kt"`), wherever it lives under [kotlinDir]. A name that matches no
     * file returns the path directly under [kotlinDir] (so a guard can assert a file is gone with `.exists()`); a name that matches
     * two files in different packages is a mistake and fails loudly.
     */
    fun file(name: String): File {
        val direct = File(kotlinDir, name)
        if (direct.exists()) return direct
        if ('/' in name) return direct
        val hits = kotlinFiles().filter { it.name == name }
        require(hits.size <= 1) { "AppSources.file(\"$name\") is ambiguous: ${hits.joinToString { it.path }}" }
        return hits.singleOrNull() ?: direct
    }
}
