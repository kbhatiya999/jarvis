package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 37/4.1: every screen is made of blocks. This reads the app's sources: the kit has the titled `Block`, `Group(title)` and their helpers, no screen draws a loose caption (`SectionLabel` is gone),
 * and at the top of every `Page` body (and of an `if` at that level) no control, row or line of text floats between blocks: it is a `Block`, `Group`, `AppCard`, `Playbook`, `InfoCard` or a composable
 * that draws one. What it cannot see (how many blue buttons a block holds, whether two items belong together) is the review's job, not a brittle regex.
 */
class BlockGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun sources() = dir.walkTopDown().filter { it.extension == "kt" }.toList()

    /** Statements that are a control, a row or text: never allowed bare at the top of a page. */
    private val loose = Regex("""^(Hint|Text|AppButton|PrefRow|PrefSwitch|PrefChoice|ChoiceChip|WebButton|GeminiLink|CopyBlock|Spacer|Row|FlowRow|OutlinedTextField|Chip|Note|Title|TickBox|HorizontalDivider)\(|\?\.let \{ (Hint|Text|AppButton)\(""")

    private fun indentOf(line: String) = line.length - line.trimStart().length

    /** The text between the braces of the lambda that follows the call that starts at [open] (just after its `(`), or null when no lambda follows. */
    private fun bodyAfterCall(s: String, open: Int): String? {
        var i = open; var depth = 1
        while (i < s.length && depth > 0) { if (s[i] == '(') depth++ else if (s[i] == ')') depth-- ; i++ }
        while (i < s.length && s[i] == ' ') i++
        if (i >= s.length || s[i] != '{') return null
        val start = i + 1; var d = 1; i = start
        while (i < s.length && d > 0) { if (s[i] == '{') d++ else if (s[i] == '}') d-- ; i++ }
        return s.substring(start, i - 1)
    }

    /** The lines of a page body that sit at its top level (and one level in, inside an `if`/`else` at that level). */
    private fun topLevel(body: String): List<String> {
        val lines = body.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val base = indentOf(lines.first())
        val out = ArrayList<String>()
        var inIf = false
        for (l in lines) {
            val ind = indentOf(l); val t = l.trim()
            if (ind == base) {
                inIf = (t.startsWith("if (") || t.startsWith("else")) && t.endsWith("{") && !Regex("""\b(Block|Group|AppCard|Playbook)\(""").containsMatchIn(t)
                out += t
            } else if (inIf && ind == base + 4) out += t
            else if (ind < base) inIf = false
        }
        return out
    }

    // 37/1.2
    @Test fun theKitHasTheTitledBlock() {
        val kit = java.io.File(dir, "UiKit.kt").readText()
        assertTrue(Regex("""fun Block\(title: String\? = null""").containsMatchIn(kit), "37/1.2: the kit has Block(title)")
        assertTrue("fun BlockTitle(" in kit && "fun BlockDivider(" in kit, "37/1.2: the kit has the block's title and divider")
        assertTrue(Regex("""fun Group\(title: String\? = null""").containsMatchIn(kit), "37/1.2: Group takes a title")
        assertTrue("fun GroupNote(" in kit && "fun GroupActions(" in kit && "fun GroupDetail(" in kit, "37/1.2: a Group has its own note, actions and detail, so nothing sits loose beside it")
        assertTrue("title: String? = null, onCancel" in kit, "37/1.2: a Playbook is a block and can carry a title")
    }

    // 37/2.x
    @Test fun noScreenDrawsALooseCaption() {
        val offenders = sources().filter { it.name != "UiKit.kt" }.flatMap { f -> f.readLines().withIndex().filter { "SectionLabel(" in it.value && !it.value.trim().startsWith("//") && !it.value.trim().startsWith("*") }.map { "${f.name}:${it.index + 1}" } }
        assertEquals(emptyList(), offenders, "37/2.x: a caption is the title of a Block or Group, never a loose line between blocks")
        assertTrue("fun SectionLabel(" !in java.io.File(dir, "UiKit.kt").readText(), "37/2.x: the loose caption is gone from the kit")
    }

    @Test fun everyPageIsMadeOfBlocks() {
        var pages = 0
        val offenders = ArrayList<String>()
        for (f in sources().filter { it.name != "UiKit.kt" }) {
            val s = f.readText()
            Regex("""\bPage\(""").findAll(s).forEach { m ->
                if (s.substring(maxOf(0, m.range.first - 5), m.range.first).endsWith("fun ")) return@forEach
                val body = bodyAfterCall(s, m.range.last + 1) ?: return@forEach
                pages++
                topLevel(body).filter { loose.containsMatchIn(it) }.forEach { offenders += "${f.name}: ${it.take(70)}" }
            }
        }
        assertTrue(pages >= 25, "37/4.1: the guard found the app's pages ($pages)")
        assertEquals(emptyList(), offenders, "37/4.1: at the top of a page every control, row and line of text is inside a Block, Group, AppCard or Playbook")
    }

    @Test fun theLongScreensUseBlocks() {
        for (name in listOf("SettingsScreen.kt", "NowScreen.kt", "DayPlanScreen.kt", "ItemDetailScreen.kt", "ParaScreen.kt", "ReviewScreen.kt", "JournalScreen.kt", "GeminiTabScreen.kt", "GeminiAutomationScreen.kt", "PermissionsScreen.kt", "ModelsScreen.kt", "AccountsScreen.kt",
            "CallsScreen.kt", "RoutineScreen.kt", "CheckScreen.kt", "LogsScreen.kt", "LanguagesScreen.kt", "AppearanceScreen.kt", "FreeTiersScreen.kt", "JarvisScreen.kt", "MemoryPageScreen.kt", "GeminiSetupScreens.kt")) {
            val s = java.io.File(dir, name).readText()
            assertTrue(Regex("""\b(Block|Group)\(""").containsMatchIn(s) || "GoogleUsersBlock(" in s || "KeysTab(" in s, "37/2.x: $name is made of blocks")
        }
    }

    // 37/3.x
    @Test fun greenIsUsedForConfirmAndSave() {
        val all = sources().filter { it.name != "UiKit.kt" }.joinToString("\n") { it.readText() }
        val used = Regex("""ButtonKind\.Done""").findAll(all).count()
        assertTrue(used >= 22, "37/3.2: green (ButtonKind.Done) is a common purpose now, not 3 uses ($used)")
        val kit = java.io.File(dir, "UiKit.kt").readText()
        assertTrue("finishLabel, ButtonKind.Done" in kit, "37/3.2: the last step of a playbook is green")
        assertTrue(Regex("""AppButton\("Copy", ButtonKind\.Secondary""").containsMatchIn(kit), "37/3.2: Copy is slate, so a block of copy rows has no row of blue buttons")
        // A button whose label is a plain yes is green.
        val yes = Regex("""AppButton\("(Save|Add|Accept|Allow|Turn on|Start|Use it|Set up memory)"(.*)""")
        val offenders = sources().flatMap { f -> f.readLines().withIndex().mapNotNull { (n, l) -> yes.find(l)?.takeIf { "ButtonKind.Done" !in it.groupValues[2] }?.let { "${f.name}:${n + 1}: ${l.trim().take(80)}" } } }
        assertEquals(emptyList(), offenders, "37/3.1: Save, Add, Accept, Allow, Turn on, Start, Use it and Set up memory are green")
    }
}
