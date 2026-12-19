package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.theme.Themes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 35/4.1, 4.2, 37/4.2 A button's colour says what it is for: one colour per purpose, a button that only goes somewhere else is an Open one, and green is the yes (confirm, save, turn on) beside blue (the one main thing). */
class ButtonPurposeGuardTest {
    private val dir = AppSources.kotlinDir

    // 35/4.1
    @Test fun eachPurposeHasItsOwnFill() {
        val kit = AppSources.file("UiKit.kt").readText()
        assertTrue("enum class ButtonKind { Primary, Secondary, Open, Text, Danger, Done }" in kit)
        // 95/1.2 The Settings restyle maps each purpose to a LivingTone. Primary (the main thing) and Done (the yes) are both GO now;
        // the other three purposes keep their own tone, and a link to a website is still an Open (MOVE) button.
        val tones = listOf("Primary" to "GO", "Secondary" to "NEUTRAL", "Open" to "MOVE", "Danger" to "DESTRUCTIVE", "Done" to "GO")
        for ((kind, tone) in tones) assertTrue(Regex("""ButtonKind\.$kind -> (true|false) to LivingTone\.$tone""").containsMatchIn(kit), "$kind is toned $tone")
        assertTrue("tone = if (primary) LivingTone.GO else LivingTone.MOVE" in kit, "a link to a website is an Open button")
    }

    // 35/4.2
    @Test fun aButtonThatOnlyGoesSomewhereIsAnOpenOne() {
        val goes = Regex("""AppButton\(.*ButtonKind\.(Secondary|Text).*(vm\.open\(|startActivity\(|ToGeminiTab)""")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { goes.containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertEquals(emptyList(), offenders, "a button that opens another screen, tab or app is ButtonKind.Open")
    }

    // 37/3.1, 37/4.2 the rule for blue and green is written in the kit, and the kit's own buttons follow it
    @Test fun blueIsTheMainThingAndGreenIsTheYes() {
        val kit = AppSources.file("UiKit.kt").readText()
        val doc = kit.substring(kit.indexOf("What a button is for"), kit.indexOf("enum class ButtonKind"))
        for (word in listOf("[Primary] blue", "the one main thing", "[Done] green", "commits", "turns something on", "Save", "Add", "Accept", "Turn on", "Sign in", "One blue button at most in a block"))
            assertTrue(word in doc, "37/3.1: the ButtonKind rule says \"$word\"")
        assertTrue("ButtonKind.Done -> true to LivingTone.GO" in kit && "ButtonKind.Primary -> true to LivingTone.GO" in kit, "95/1.2: after the restyle the main thing and the yes share the GO tone")
        assertTrue("finishLabel, ButtonKind.Done" in kit, "37/3.1: the last step of a playbook is the yes, so it is green; Next stays blue")
        assertTrue(Regex("""AppButton\("Next", ButtonKind\.Primary""").containsMatchIn(kit), "37/3.1: Next stays blue")
        assertTrue(Regex("""AppButton\("Copy", ButtonKind\.Secondary""").containsMatchIn(kit), "37/3.1: Copy is slate, so a block of copy rows holds no row of blue buttons")
        // green is a common purpose, in many screens (before 37 it was used 3 times)
        val files = dir.walkTopDown().filter { it.extension == "kt" && it.name != "UiKit.kt" && "ButtonKind.Done" in it.readText() }.map { it.name }.toList()
        assertTrue(files.size >= 12, "37/3.2: green is used in many screens (${files.size})")
    }
}
