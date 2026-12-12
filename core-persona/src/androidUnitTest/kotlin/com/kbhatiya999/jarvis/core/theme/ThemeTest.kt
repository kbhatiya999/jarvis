package com.kbhatiya999.jarvis.core.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Themes: the built-ins are complete and readable, a custom theme is read from text, and what it leaves out comes from its base. */
class ThemeTest {
    private fun ok(text: String) = (ThemeParser.parse(text) as ThemeResult.Ok).theme
    private fun failed(text: String) = (ThemeParser.parse(text) as ThemeResult.Failed).message

    @Test fun theDefaultIsWhite() {
        assertEquals("light", Themes.DEFAULT.id)
        assertEquals(0xFFFFFFFFL, Themes.DEFAULT.color("background"))
        assertFalse(Themes.DEFAULT.dark)
    }

    @Test fun everyBuiltInNamesEveryColour() {
        for (t in Themes.builtIn) {
            assertEquals(ThemeSpec.TOKENS.toSet(), t.colors.keys.filter { it in ThemeSpec.TOKENS }.toSet(), t.id)
            assertTrue(t.colors.values.all { it ushr 24 == 0xFFL }, "${t.id} colours are opaque")
        }
        assertEquals(setOf("light", "dark", "system"), Themes.RESERVED)
    }

    @Test fun textReadsOnItsBackgroundInEveryBuiltIn() {
        fun atLeast(min: Double, fg: Long, bg: Long, what: String) = assertTrue(Contrast.ratio(fg, bg) >= min, "$what: ${Contrast.ratio(fg, bg)}")
        for (t in Themes.builtIn) {
            val bg = t.color("background")
            val surface = t.color("surface")
            atLeast(7.0, t.color("text"), bg, "${t.id} text on the page")
            atLeast(7.0, t.color("text"), surface, "${t.id} text on a card")
            atLeast(4.5, t.color("muted"), bg, "${t.id} muted on the page")
            atLeast(4.5, t.color("muted"), surface, "${t.id} muted on a card")
            for (status in listOf("ok", "warn", "bad", "accent")) atLeast(4.5, t.color(status), bg, "${t.id} $status text on the page")
            for (fill in listOf("accent", "secondary", "quiet", "ok", "bad")) atLeast(4.5, t.onColor(fill), t.color(fill), "${t.id} words on $fill")
            atLeast(4.5, t.color("ok"), t.color("okBg"), "${t.id} ok chip"); atLeast(4.5, t.color("warn"), t.color("warnBg"), "${t.id} warn chip"); atLeast(4.5, t.color("bad"), t.color("badBg"), "${t.id} bad chip")
            atLeast(7.0, t.color("text"), t.color("highlight"), "${t.id} text on the highlighted card")
            for (n in 1..6) atLeast(3.0, t.color("chart$n"), bg, "${t.id} chart colour $n")
            // A button must stand out from the page and from a card.
            for (fill in listOf("accent", "secondary")) { atLeast(3.0, t.color(fill), bg, "${t.id} $fill button on the page"); atLeast(3.0, t.color(fill), surface, "${t.id} $fill button on a card") }
        }
    }

    @Test fun aThemeIsReadFromTextAndTakesTheRestFromItsBase() {
        val t = ok("""{ "name": "Sunset", "colors": { "accent": "#E4572E", "background": "#FFF8F0" } }""")
        assertEquals("sunset", t.id); assertEquals("Sunset", t.name); assertFalse(t.dark)
        assertEquals(0xFFE4572EL, t.color("accent")); assertEquals(0xFFFFF8F0L, t.color("background"))
        assertEquals(Themes.LIGHT.color("text"), t.color("text"), "what it does not name comes from the base")
        val night = ok("""{ "name": "Night Owl", "id": "owl", "base": "dark", "colors": { "accent": "#82AAFF" } }""")
        assertEquals("owl", night.id); assertTrue(night.dark); assertEquals(Themes.DARK.color("surface"), night.color("surface"))
        assertTrue(ok("""{ "name": "x", "dark": true }""").dark, "dark with no base starts from the dark theme")
        assertEquals(Themes.DARK.color("background"), ok("""{ "name": "x", "dark": true }""").color("background"))
    }

    @Test fun colourWordsAreFlexible() {
        assertEquals(0xFF112233L, ThemeSpec.parseHex("#123"))
        assertEquals(0xFF123456L, ThemeSpec.parseHex("123456"))
        assertEquals(0x80123456L, ThemeSpec.parseHex("#80123456"))
        for (bad in listOf("", "#", "#12", "#12345", "#GG1122", "red", "#1234567")) assertEquals(null, ThemeSpec.parseHex(bad), bad)
        assertEquals("#1565C0", ThemeSpec.hex(0xFF1565C0L)); assertEquals("#80123456", ThemeSpec.hex(0x80123456L))
    }

    @Test fun theWordsOnAFillAreWorkedOutOrNamed() {
        assertEquals(0xFFFFFFFFL, Themes.LIGHT.onColor("accent"), "white on the light theme's blue")
        assertEquals(0xFF0E1726L, Themes.DARK.onColor("accent"), "near-black on the dark theme's light blue")
        val named = ok("""{ "name": "Named", "colors": { "onAccent": "#FFEEDD" } }""")
        assertEquals(0xFFFFEEDDL, named.onColor("accent"))
    }

    @Test fun badThemesSayWhatIsWrong() {
        assertTrue("not a theme" in failed("hello"))
        assertTrue("\"name\"" in failed("""{ "colors": {} }"""))
        assertTrue("built-in" in failed("""{ "name": "Light" }"""))
        assertTrue("built-in" in failed("""{ "name": "x", "id": "system" }"""))
        assertTrue("\"base\"" in failed("""{ "name": "x", "base": "neon" }"""))
        assertTrue("is not a colour of a theme" in failed("""{ "name": "x", "colors": { "acent": "#FFFFFF" } }"""))
        assertTrue("\"accent\": \"blue\"" in failed("""{ "name": "x", "colors": { "accent": "blue" } }"""))
        assertTrue("\"colors\"" in failed("""{ "name": "x", "colors": [1] }"""))
        assertTrue("letters or numbers" in failed("""{ "name": "!!!" }"""))
        assertTrue("too long" in failed("""{ "name": "${"n".repeat(41)}" }"""))
    }

    @Test fun aThemeCopiedAsTextComesBackTheSame() {
        for (t in Themes.builtIn) {
            val text = t.toJson()
            assertTrue("\"colors\"" in text && "#" in text)
            // Its own id is reserved, so a copy is renamed to be pasted back, as the screen asks.
            val copy = ok(text.replace("\"name\": \"${t.name}\"", "\"name\": \"${t.name} copy\"").replace("\"id\": \"${t.id}\"", "\"id\": \"${t.id}-copy\""))
            assertEquals(t.colors, copy.colors.filterKeys { it in ThemeSpec.TOKENS }, t.id)
            assertEquals(t.dark, copy.dark)
        }
    }

    @Test fun aCopiedTemplateCanBePastedBackAsItIs() {
        for (t in Themes.builtIn) {
            val copy = ok(t.toJson(asTemplate = true))
            assertEquals("My ${t.name}", copy.name); assertEquals("my-${t.id}", copy.id)
            assertEquals(t.colors, copy.colors.filterKeys { it in ThemeSpec.TOKENS }); assertEquals(t.dark, copy.dark)
        }
    }

    @Test fun codeFencesFromAChatAreAccepted() {
        assertNotNull(ThemeParser.parse("```json\n{ \"name\": \"Fenced\" }\n```") as? ThemeResult.Ok)
    }
}
