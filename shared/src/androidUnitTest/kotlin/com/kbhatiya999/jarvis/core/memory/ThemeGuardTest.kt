package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every colour on a screen is a role of the theme in use (`Ui.Accent`, `Ui.Surface`, `Ui.Muted`...), so a theme can re-skin the whole app, a white default included, and a person's own theme
 * reaches every screen. A colour written into a screen would stay the same under every theme, and unreadable under some. This reads the app's sources and fails for any colour number or named
 * colour (grey, black, red...) outside Theme.kt, where the theme's numbers become Compose colours. White and transparent stay allowed: an icon drawn white is tinted by its caller.
 */
class ThemeGuardTest {
    private val dir = AppSources.kotlinDir

    @Test fun noScreenWritesAColourOfItsOwn() {
        assertTrue(dir.exists(), "the app's sources were found")
        // 84/1.2 the living UI paints the persona's world, not the theme: its colours live in its kit files only (LivingLook), never in a living screen
        val livingKit = setOf("LivingKit.kt", "LivingWorld.kt", "PersonaLayer.kt", "LivingShell.kt", "LivingStrip.kt")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" && it.name != "Theme.kt" && it.name !in livingKit }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                if (Regex("""Color\(0x|Color\.(Gray|LightGray|DarkGray|Black|Red|Green|Blue|Yellow|Cyan|Magenta)\b""").containsMatchIn(line)) "${file.name}:${n + 1}: $t" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "use a colour of the theme: Ui.Accent, Ui.Surface, Ui.Muted... (Ui.kt lists them); a theme decides what they look like")
    }

    @Test fun theThemeIsReadBeforeTheFirstScreenAndFollowsThePalette() {
        val main = AppSources.file("MainActivity.kt").readText()
        assertTrue(main.indexOf("ThemeStore.init(") in 0 until main.indexOf("setContent {"), "the theme is chosen before anything is drawn")
        assertTrue("palette.colorScheme()" in main && "isAppearanceLightStatusBars = !palette.dark" in main, "Material's pieces and the system bars follow the theme")
        val manifest = AppSources.manifest.readText()
        assertTrue("@style/Theme.Jarvis" in manifest, "the window before the first screen is white")
        val shipped = java.io.File(AppSources.assets, "themes").listFiles()?.filter { it.extension == "json" }.orEmpty()
        assertTrue(shipped.isNotEmpty(), "a sample skin ships in assets/themes")
    }
}
