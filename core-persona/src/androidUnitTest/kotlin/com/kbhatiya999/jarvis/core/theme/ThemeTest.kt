package com.kbhatiya999.jarvis.core.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core theme invariants: readable contrast in built-ins, parsing/hex/round-trip, and rejecting bad input. */
class ThemeTest {
    private fun ok(text: String) = (ThemeParser.parse(text) as ThemeResult.Ok).theme
    private fun failed(text: String) = (ThemeParser.parse(text) as ThemeResult.Failed).message

    @Test fun builtInsCompleteAndReadableContrast() {
        fun atLeast(min: Double, fg: Long, bg: Long, what: String) = assertTrue(Contrast.ratio(fg, bg) >= min, "$what: ${Contrast.ratio(fg, bg)}")
        for (t in Themes.builtIn) {
            assertEquals(ThemeSpec.TOKENS.toSet(), t.colors.keys.filter { it in ThemeSpec.TOKENS }.toSet(), t.id)
            assertTrue(t.colors.values.all { it ushr 24 == 0xFFL }, "${t.id} opaque")
            val bg = t.color("background")
            val surface = t.color("surface")
            atLeast(7.0, t.color("text"), bg, "${t.id} text/bg")
            atLeast(7.0, t.color("text"), surface, "${t.id} text/surface")
            atLeast(4.5, t.color("muted"), bg, "${t.id} muted/bg")
            atLeast(4.5, t.color("muted"), surface, "${t.id} muted/surface")
            for (status in listOf("ok", "warn", "bad", "accent")) atLeast(4.5, t.color(status), bg, "${t.id} $status/bg")
            for (fill in listOf("accent", "secondary", "quiet", "ok", "bad")) atLeast(4.5, t.onColor(fill), t.color(fill), "${t.id} on/$fill")
            atLeast(4.5, t.color("ok"), t.color("okBg"), "${t.id} ok chip")
            atLeast(4.5, t.color("warn"), t.color("warnBg"), "${t.id} warn chip")
            atLeast(4.5, t.color("bad"), t.color("badBg"), "${t.id} bad chip")
            atLeast(7.0, t.color("text"), t.color("highlight"), "${t.id} highlight")
            for (n in 1..6) atLeast(3.0, t.color("chart$n"), bg, "${t.id} chart$n")
            for (fill in listOf("accent", "secondary")) {
                atLeast(3.0, t.color(fill), bg, "${t.id} $fill/bg")
                atLeast(3.0, t.color(fill), surface, "${t.id} $fill/surface")
            }
        }
    }

    @Test fun parseHexBaseInheritanceAndTemplateRoundTrip() {
        val t = ok("```json\n{ \"name\": \"Sunset\", \"colors\": { \"accent\": \"#E4572E\", \"background\": \"#FFF8F0\" } }\n```")
        assertEquals("sunset", t.id)
        assertFalse(t.dark)
        assertEquals(Themes.LIGHT.color("text"), t.color("text"))
        assertTrue(ok("""{ "name": "x", "dark": true }""").dark)
        assertEquals(0xFFFFEEDDL, ok("""{ "name": "Named", "colors": { "onAccent": "#FFEEDD" } }""").onColor("accent"))

        assertEquals(0xFF112233L, ThemeSpec.parseHex("#123"))
        assertEquals(0xFF123456L, ThemeSpec.parseHex("123456"))
        assertEquals(0x80123456L, ThemeSpec.parseHex("#80123456"))
        for (bad in listOf("", "#", "#12", "#12345", "#GG1122", "red", "#1234567")) assertEquals(null, ThemeSpec.parseHex(bad), bad)

        for (b in Themes.builtIn) {
            val copy = ok(b.toJson(asTemplate = true))
            assertEquals("my-${b.id}", copy.id)
            assertEquals(b.colors, copy.colors.filterKeys { it in ThemeSpec.TOKENS })
            assertEquals(b.dark, copy.dark)
        }
    }

    @Test fun badThemesAreRejected() {
        val cases = listOf(
            "hello" to "not a theme",
            """{ "colors": {} }""" to "\"name\"",
            """{ "name": "Light" }""" to "built-in",
            """{ "name": "x", "id": "system" }""" to "built-in",
            """{ "name": "x", "base": "neon" }""" to "\"base\"",
            """{ "name": "x", "colors": { "acent": "#FFFFFF" } }""" to "is not a colour",
            """{ "name": "x", "colors": { "accent": "blue" } }""" to "\"accent\": \"blue\"",
            """{ "name": "x", "colors": [1] }""" to "\"colors\"",
            """{ "name": "!!!" }""" to "letters or numbers",
            """{ "name": "${"n".repeat(41)}" }""" to "too long",
        )
        for ((input, word) in cases) assertTrue(word in failed(input), "$input -> ${failed(input)}")
    }
}
