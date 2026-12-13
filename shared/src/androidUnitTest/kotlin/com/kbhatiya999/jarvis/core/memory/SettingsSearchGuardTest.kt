package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 76/7.5 Every route opened from the main Settings list also appears in the Settings search rows. */
class SettingsSearchGuardTest {
    private fun code(name: String) = AppSources.file(name).readLines()
        .filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
        .joinToString("\n")

    private fun body(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue(start >= 0, "$name exists")
        val next = Regex("\n(?:@Composable|internal fun|private fun|fun |/\\*\\*)").find(source, start + 10)?.range?.first ?: source.length
        return source.substring(start, next)
    }

    @Test fun everyMainSettingsRouteIsSearchable() {
        val source = code("SettingsScreen.kt")
        val main = body(source, "SettingsScreen")
        val search = body(source, "SettingsSearchResults")
        val mainRoutes = Regex("""vm\.open\("([a-z-]+)"[,)]""").findAll(main).map { it.groupValues[1] }.toSet()
        val searchRoutes = Regex("""Triple\([^\n]+,\s*"([a-z-]+)"\)""").findAll(search).map { it.groupValues[1] }.toSet()
        assertTrue(mainRoutes.isNotEmpty(), "main settings routes were read")
        assertTrue(searchRoutes.isNotEmpty(), "search routes were read")
        assertEquals(emptySet(), mainRoutes - searchRoutes, "every route opened from Settings must be in SettingsSearchResults")
    }
}
