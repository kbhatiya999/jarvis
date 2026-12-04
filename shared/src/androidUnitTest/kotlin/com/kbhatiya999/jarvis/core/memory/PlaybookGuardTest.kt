package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 35/3.1: playbooks (guided step-by-step flows) are one compact pattern, and no button in the app is full width. This reads the app's sources: a call of `AppButton`, `WebButton`, `GeminiLink`,
 * `ChoiceChip`, `KeyPageButton` or `StudioProjectsButton` may not be given `fillMaxWidth`, `fillMaxSize` or a `weight` (a button is as wide as its label: 35/1.3), the kit's own button bodies hold no
 * full-width modifier, every guided flow uses the `Playbook` kit piece, and no screen writes its own numbered instructions.
 */
class PlaybookGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private val buttons = Regex("""\b(AppButton|WebButton|GeminiLink|ChoiceChip|KeyPageButton|StudioProjectsButton)\(""")
    private val wide = Regex("""fillMaxWidth|fillMaxSize|\.weight\(""")

    private fun sources() = dir.walkTopDown().filter { it.extension == "kt" }.toList()

    /** The text of the call that starts at [start] (just after its opening parenthesis), up to the matching one. */
    private fun callText(s: String, start: Int): String {
        var i = start; var depth = 1
        while (i < s.length && depth > 0) { if (s[i] == '(') depth++ else if (s[i] == ')') depth-- ; i++ }
        return s.substring(start, i)
    }

    @Test fun noButtonIsFullWidth() {
        assertTrue(dir.exists(), "the screens' sources were found")
        val offenders = sources().flatMap { file ->
            val s = file.readText()
            buttons.findAll(s).mapNotNull { m ->
                if (s.substring(maxOf(0, m.range.first - 5), m.range.first).endsWith("fun ")) return@mapNotNull null
                val line = s.substring(0, m.range.first).count { it == '\n' } + 1
                // Only the call's own arguments, not the lambda that follows it.
                if (wide.containsMatchIn(callText(s, m.range.last + 1))) "${file.name}:$line: ${m.value}..." else null
            }.toList()
        }
        assertEquals(emptyList(), offenders, "35/3.1: a button is as wide as its label: no fillMaxWidth, fillMaxSize or weight on AppButton, WebButton, GeminiLink or ChoiceChip")
    }

    @Test fun theKitsButtonsAreSizedToTheirContent() {
        val kit = java.io.File(dir, "UiKit.kt").readText()
        for (name in listOf("fun AppButton(", "fun WebButton(", "fun ChoiceChip(")) {
            val from = kit.indexOf(name)
            assertTrue(from >= 0, "$name is in the kit")
            val body = kit.substring(from, kit.indexOf("\n}\n", from))
            assertTrue(!wide.containsMatchIn(body), "35/1.3: $name draws no full-width modifier")
        }
        assertTrue("compact: Boolean = false" in kit, "35/1.3: AppButton has a compact size")
    }

    @Test fun everyGuidedFlowUsesThePlaybook() {
        val kit = java.io.File(dir, "UiKit.kt").readText()
        assertTrue("class PlaybookStep(" in kit && "fun Playbook(" in kit, "35/1.2: the Playbook is a kit piece")
        for (name in listOf("SetupScreen.kt", "GeminiSetupScreens.kt", "GeminiSteps.kt", "MemoryScreen.kt", "ConvertScreen.kt", "MainActivity.kt", "ModelsScreen.kt", "RoutineScreen.kt", "KeyUi.kt")) {
            val s = java.io.File(dir, name).readText()
            assertTrue("Playbook(" in s || "KeyPlaybook(" in s, "35/2.x: $name shows its steps as a Playbook")
        }
    }

    @Test fun noScreenWritesItsOwnNumberedInstructions() {
        val numbered = Regex("""\$\{(i|n|index) \+ 1\}\. |\bTitle\("\d\. |Text\("\d\. """)
        val offenders = sources().filter { it.name != "UiKit.kt" }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) null else if (numbered.containsMatchIn(line)) "${file.name}:${n + 1}: $t" else null
            }
        }
        assertEquals(emptyList(), offenders, "35/3.1: numbered steps are a Playbook (one step at a time), not a list of numbered lines")
    }
}
