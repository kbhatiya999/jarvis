package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The settings that can be shown on Essentials are drawn by ONE control each (the catalog in SettingControls.kt), wherever they appear, so a setting shown in two places is one setting
 * and not two copies that can disagree. This reads the screens' sources and fails when the catalog is inconsistent, when a page asks for a setting that does not exist, or when a page
 * draws its own copy of a setting that the catalog already draws.
 */
class EssentialsGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private val catalogSource get() = java.io.File(dir, "SettingControls.kt").readText()
    private val entries get() = Regex("""SettingEntry\("([a-z-]+)", "([^"]+)", "([^"]+)", """).findAll(catalogSource).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()

    /** Settings the catalog draws that a page ALSO draws itself, because the page hangs more controls on the same switch (the quiet hours' ranges, the talkativeness' custom numbers). */
    private val ownCopyAllowed = setOf("active-mode", "quiet-hours", "talkativeness")

    @Test fun theCatalogIsConsistent() {
        val ids = entries.map { it.first }
        assertTrue(ids.size >= 10, "the catalog was read: $ids")
        assertEquals(ids.distinct(), ids, "each setting once")
        val default = Regex("""val DEFAULT = listOf\(([^)]*)\)""").find(catalogSource)!!.groupValues[1].split(',').map { it.trim().trim('"') }
        assertTrue(default.isNotEmpty() && default.all { it in ids }, "the suggested Essentials list names settings that exist: $default")
    }

    @Test fun everySettingRowAsksForASettingThatExists() {
        val ids = entries.map { it.first }.toSet()
        val asked = dir.walkTopDown().filter { it.extension == "kt" }.flatMap { f -> Regex("""SettingRow\("([a-z-]+)"""").findAll(f.readText()).map { f.name to it.groupValues[1] } }.toList()
        assertTrue(asked.isNotEmpty(), "pages draw settings from the catalog")
        assertEquals(emptyList(), asked.filter { it.second !in ids }, "settings that do not exist")
    }

    @Test fun aPageDoesNotDrawItsOwnCopyOfACatalogSetting() {
        val own = dir.walkTopDown().filter { it.extension == "kt" && it.name != "SettingControls.kt" }.flatMap { f ->
            f.readLines().withIndex().mapNotNull { (n, line) ->
                val titles = entries.filter { it.first !in ownCopyAllowed }.map { it.third }
                if (titles.any { "PrefSwitch(\"$it\"" in line || "\"$it\"" in line && "PrefChoice" in line }) "${f.name}:${n + 1}: ${line.trim().take(90)}" else null
            }
        }.toList()
        assertEquals(emptyList(), own, "draw it with SettingRow(\"<id>\", vm) so it is one control wherever it appears")
    }
}
