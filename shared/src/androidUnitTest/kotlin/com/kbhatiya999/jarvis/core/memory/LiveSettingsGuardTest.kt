package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Settings are plain stored values, not Compose state, and Compose skips a composable whose arguments look unchanged, so a composable that *shows* a setting must call
 * `settings.live()` itself (see `MemorySettings.live` in MemoryScreen.kt). Forgetting it made a switch, and then the model tick boxes, save the change but keep drawing the old
 * state: "not able to uncheck models". This reads the screens' sources and fails for any composable that takes a [MemorySettings] and reads from it without subscribing.
 */
class LiveSettingsGuardTest {
    /** Composables that only write (a form's buttons, run in a click) or only hand the settings on, and so show nothing that can go stale. Each says why. */
    private val onlyWriteOrPassOn = setOf(
        "WebAccountForm", // a form: reads the next free number once, to start with
        "KeyForm",        // a form: writes on Add or Save; the page card it hosts reads from the arguments it is given
        "SkipGemini",     // one button that writes a flag when pressed; it shows nothing from the settings
    )

    @Test fun everyComposableThatShowsASettingSubscribesToChanges() {
        val dir = AppSources.kotlinDir
        assertTrue(dir.exists(), "the screens' sources were found")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            // One chunk per @Composable function: from the annotation to the next one.
            file.readText().split("@Composable").drop(1).mapNotNull { chunk ->
                val name = Regex("""fun\s+(?:[\w.]+\.)?(\w+)\s*\(""").find(chunk)?.groupValues?.get(1) ?: return@mapNotNull null
                val signature = chunk.substringBefore(")")
                val takesSettings = "MemorySettings" in signature && Regex("""settings\s*:""").containsMatchIn(signature)
                val readsSettings = Regex("""\bsettings\.(?!live\(\))[a-zA-Z]""").containsMatchIn(chunk.substringAfter(")"))
                if (name !in onlyWriteOrPassOn && takesSettings && readsSettings && "live()" !in chunk) "${file.name}: $name" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "these show a setting without calling settings.live(), so they would not redraw when it changes")
    }
}
