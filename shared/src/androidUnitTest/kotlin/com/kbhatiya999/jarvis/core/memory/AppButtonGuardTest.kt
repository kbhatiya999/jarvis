package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every button in the app is `AppButton` (or `WebButton` for a link to a site, `ChoiceChip` for a pick), all in UiKit.kt, so no screen draws its own. Buttons used to be Material's
 * `Button`, `OutlinedButton` and `TextButton` straight in each screen, and they looked different everywhere: some were an outline with the page showing through (black inside), some
 * a purple default, some grey when they could not be pressed. This reads the screens' sources and fails for any use of a Material button or chip outside UiKit.kt.
 */
class AppButtonGuardTest {
    private val banned = Regex("""(?<![A-Za-z])(Button|OutlinedButton|TextButton|ElevatedButton|FilledTonalButton|FilledIconButton|OutlinedIconButton|FilterChip|AssistChip|SuggestionChip|InputChip)\(""")
    private val bannedImport = Regex("""import androidx\.compose\.material3\.(Button|ButtonDefaults|OutlinedButton|TextButton|ElevatedButton|FilledTonalButton|FilterChip|AssistChip|SuggestionChip|InputChip)\s*$""")

    @Test fun noScreenDrawsItsOwnButton() {
        val dir = AppSources.kotlinDir
        assertTrue(dir.exists(), "the screens' sources were found")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" && it.name != "UiKit.kt" }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                if (banned.containsMatchIn(line) || bannedImport.containsMatchIn(line)) "${file.name}:${n + 1}: $t" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "use AppButton(label, ButtonKind.X) or ChoiceChip from UiKit.kt instead of a Material button or chip")
    }

    /**
     * A card is `AppCard`: a solid fill and nothing else. A card drawn as an outline (a coloured frame with the page showing through, and things floating in it) was hard to read, so a
     * screen may not put a border on anything, nor fill its own panel with the surface colour.
     */
    @Test fun noScreenDrawsABorderOrItsOwnCard() {
        val dir = AppSources.kotlinDir
        val handMade = Regex("""\.border\(|BorderStroke|OutlinedCard|[^A-Za-z.]Card\(|background\((Ui\.Surface2?|CardBg)\b""")
        // 84/1.2 the living UI's own kit draws its hairline cards and the dock; its screens use LivingCard
        val livingKit = setOf("LivingKit.kt", "LivingShell.kt", "LivingStrip.kt")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" && it.name != "UiKit.kt" && it.name !in livingKit }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                if (handMade.containsMatchIn(line)) "${file.name}:${n + 1}: $t" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "use AppCard from UiKit.kt: a solid fill, no border")
        val kit = AppSources.file("UiKit.kt").readLines().filterNot { it.trim().startsWith("*") }
        assertTrue(kit.none { "border(1.5.dp" in it || ("Ui.Accent.copy(alpha" in it && "background" in it) }, "WebButton is a solid fill, not a tint with an outline")
        assertTrue(kit.any { "fun AppCard(" in it }, "the card is in the kit")
    }

    @Test fun theButtonKitHasOnePlace() {
        val kit = AppSources.file("UiKit.kt").readText()
        for (kind in listOf("Primary", "Secondary", "Text", "Danger", "Done")) assertTrue("ButtonKind.$kind ->" in kit, "$kind is drawn in the kit")
        assertTrue("fun ChoiceChip(" in kit && "fun AppButton(" in kit && "fun WebButton(" in kit)
        // No kind is an outline: the one Material outlined button is gone from the kit too.
        assertTrue("OutlinedButton" !in kit.lines().filterNot { it.trim().startsWith("*") }.joinToString("\n"), "the kit has no outlined button")
    }
}
