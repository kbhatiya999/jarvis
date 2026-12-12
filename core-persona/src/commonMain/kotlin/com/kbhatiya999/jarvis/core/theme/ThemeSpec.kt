package com.kbhatiya999.jarvis.core.theme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.pow

/**
 * A theme is a name and a table of colours, nothing else, so that a skin can be a few lines of text: one a fork ships in `assets/themes`, or one a person pastes into the app
 * (Settings, Appearance). Colours are ARGB numbers; in text they are written `#RRGGBB` (or `#AARRGGBB`, or `#RGB`).
 *
 * The tokens are roles, not places: [TOKENS] lists them all, and a screen asks for `Ui.Accent` or `Ui.Surface`, never for a colour. The text colour that reads on a solid fill (the words on an
 * accent button) is worked out from the fill ([onColor]) unless the theme names one ([ON_TOKENS]), so a theme only has to say which colours it wants.
 */
data class ThemeSpec(val id: String, val name: String, val dark: Boolean, val colors: Map<String, Long>) {
    /** The colour of a token. */
    fun color(token: String): Long = colors[token] ?: error("theme $id has no colour $token")

    /** The colour of the words on the solid fill [fill] (a token such as `accent`): the theme's own `onAccent` if it has one, else whichever of near-black and white reads better. */
    fun onColor(fill: String): Long = colors["on" + fill.replaceFirstChar { it.uppercase() }] ?: Contrast.readableOn(color(fill))

    /**
     * The theme as text a person can edit and paste back: every colour, with the built-in theme it started from. With [asTemplate] the name is "My ..." and there is no id, so pasting it back
     * unchanged adds a copy of its own instead of being refused for taking a built-in theme's id.
     */
    fun toJson(asTemplate: Boolean = false): String {
        val fields = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        fields["name"] = JsonPrimitive(if (asTemplate) "My $name".take(40) else name)
        if (!asTemplate) fields["id"] = JsonPrimitive(id)
        fields["base"] = JsonPrimitive(if (dark) Themes.DARK.id else Themes.LIGHT.id)
        fields["dark"] = JsonPrimitive(dark)
        fields["colors"] = JsonObject(TOKENS.associateWith { JsonPrimitive(hex(color(it))) })
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), JsonObject(fields))
    }

    companion object {
        /** Every colour role. */
        val TOKENS = listOf(
            "background", "surface", "surface2", "line", "text", "muted", "accent", "secondary", "quiet", "highlight",
            "ok", "okBg", "warn", "warnBg", "bad", "badBg", "chart1", "chart2", "chart3", "chart4", "chart5", "chart6",
        )

        /** Optional: the words on a solid fill, when the worked-out one is not wanted. */
        val ON_TOKENS = listOf("onAccent", "onSecondary", "onQuiet", "onOk", "onBad")

        fun hex(argb: Long): String {
            val v = argb and 0xFFFFFFFFL
            val rgb = (v and 0xFFFFFFL).toString(16).padStart(6, '0').uppercase()
            val a = (v shr 24).toInt() and 0xFF
            return if (a == 0xFF) "#$rgb" else "#" + a.toString(16).padStart(2, '0').uppercase() + rgb
        }

        /** `#RRGGBB`, `#AARRGGBB` or `#RGB` to an ARGB number (opaque unless it says otherwise), or null. */
        fun parseHex(text: String): Long? {
            val t = text.trim().removePrefix("#")
            if (t.isEmpty() || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return when (t.length) {
                3 -> t.map { "$it$it" }.joinToString("").toLong(16) or 0xFF000000L
                6 -> t.toLong(16) or 0xFF000000L
                8 -> t.toLong(16)
                else -> null
            }
        }
    }
}

/** The contrast of two colours, as the web's accessibility rules count it (1 is none, 21 is black on white; 4.5 is the least for text). */
object Contrast {
    private fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(argb: Long): Double {
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    fun ratio(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private const val INK = 0xFF0E1726L
    private const val WHITE = 0xFFFFFFFFL

    /** Near-black or white, whichever reads better on [fill]. */
    fun readableOn(fill: Long): Long = if (ratio(fill, INK) >= ratio(fill, WHITE)) INK else WHITE
}

/** What came of reading a theme from text. */
sealed interface ThemeResult {
    data class Ok(val theme: ThemeSpec) : ThemeResult
    data class Failed(val message: String) : ThemeResult
}

/** Reads a theme from text: `{ "name": "Sunset", "base": "light", "colors": { "accent": "#E4572E" } }`. What it does not name comes from its base (a built-in theme). */
object ThemeParser {
    /** [reserved]: ids a theme may not take (the built-ins and "system"). */
    fun parse(text: String, reserved: Set<String> = Themes.RESERVED): ThemeResult {
        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val root = parseJson(cleaned) as? JsonObject ?: return ThemeResult.Failed("That is not a theme: it should be text like { \"name\": \"Sunset\", \"colors\": { \"accent\": \"#E4572E\" } }.")
        val name = (root["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return ThemeResult.Failed("The theme needs a \"name\".")
        if (name.length > 40) return ThemeResult.Failed("The name is too long (40 characters at most).")
        val id = ((root["id"] as? JsonPrimitive)?.contentOrNull ?: name).let(::slug)
        if (id.isEmpty()) return ThemeResult.Failed("The theme's name or id needs letters or numbers.")
        if (id in reserved) return ThemeResult.Failed("\"$id\" is the id of a built-in theme. Give this one another name or id.")
        val darkWanted = (root["dark"] as? JsonPrimitive)?.contentOrNull
        val baseId = (root["base"] as? JsonPrimitive)?.contentOrNull ?: if (darkWanted == "true") Themes.DARK.id else Themes.LIGHT.id
        val base = Themes.builtIn.firstOrNull { it.id == baseId } ?: return ThemeResult.Failed("The \"base\" must be \"light\" or \"dark\", not \"$baseId\".")
        val dark = when (darkWanted) { "true" -> true; "false" -> false; else -> base.dark }
        val colors = LinkedHashMap(base.colors)
        val given = root["colors"]
        if (given != null) {
            val obj = given as? JsonObject ?: return ThemeResult.Failed("\"colors\" must be a list of colour names with values, like { \"accent\": \"#E4572E\" }.")
            for ((key, value) in obj) {
                if (key !in ThemeSpec.TOKENS && key !in ThemeSpec.ON_TOKENS) return ThemeResult.Failed("\"$key\" is not a colour of a theme. The colours are: " + (ThemeSpec.TOKENS + ThemeSpec.ON_TOKENS).joinToString(", ") + ".")
                val raw = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
                colors[key] = ThemeSpec.parseHex(raw) ?: return ThemeResult.Failed("\"$key\": \"$raw\" is not a colour like #1565C0.")
            }
        }
        return ThemeResult.Ok(ThemeSpec(id, name, dark, colors))
    }

    private fun slug(s: String): String = s.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").trim('-').replace(Regex("-+"), "-").take(32).trim('-')
}

/** The themes that come with the app. The default is white. */
object Themes {
    /** The choice that follows the phone: light by day, dark at night. Not a theme itself. */
    const val SYSTEM = "system"

    val LIGHT = ThemeSpec(
        "light", "Light", dark = false,
        colors = mapOf(
            "background" to 0xFFFFFFFFL, "surface" to 0xFFECEFF5L, "surface2" to 0xFFDFE4EEL, "line" to 0xFFCDD3E0L,
            "text" to 0xFF111827L, "muted" to 0xFF5B6577L,
            "accent" to 0xFF1565C0L, "secondary" to 0xFF263248L, "quiet" to 0xFFD3D9E6L, "highlight" to 0xFFDCEBFAL,
            "ok" to 0xFF16703AL, "okBg" to 0xFFDDF3E4L, "warn" to 0xFF8A5A00L, "warnBg" to 0xFFFFF0CCL, "bad" to 0xFFC62828L, "badBg" to 0xFFFBE0E0L,
            "chart1" to 0xFF1565C0L, "chart2" to 0xFF8A5A00L, "chart3" to 0xFF7E57C2L, "chart4" to 0xFFD81B60L, "chart5" to 0xFF16703AL, "chart6" to 0xFF5B6577L,
        ),
    )

    val DARK = ThemeSpec(
        "dark", "Dark", dark = true,
        colors = mapOf(
            "background" to 0xFF0B1220L, "surface" to 0xFF1B2438L, "surface2" to 0xFF26314AL, "line" to 0xFF2A3450L,
            "text" to 0xFFE8ECF5L, "muted" to 0xFF9AA4B8L,
            "accent" to 0xFF4FC3F7L, "secondary" to 0xFFD6E4F5L, "quiet" to 0xFF34415EL, "highlight" to 0xFF1A394FL,
            "ok" to 0xFF7FE0A8L, "okBg" to 0xFF123A2AL, "warn" to 0xFFFFC266L, "warnBg" to 0xFF3A2F12L, "bad" to 0xFFFF8A80L, "badBg" to 0xFF3A1A1AL,
            "chart1" to 0xFF4FC3F7L, "chart2" to 0xFFFFC266L, "chart3" to 0xFFB39DDBL, "chart4" to 0xFFF48FB1L, "chart5" to 0xFF7FE0A8L, "chart6" to 0xFF9AA4B8L,
        ),
    )

    /** What a new install starts with. */
    val DEFAULT = LIGHT

    val builtIn = listOf(LIGHT, DARK)

    /** Ids a custom theme may not use. */
    val RESERVED: Set<String> = builtIn.map { it.id }.toSet() + SYSTEM
}

private fun parseJson(text: String): kotlinx.serialization.json.JsonElement? = try { kotlinx.serialization.json.Json.parseToJsonElement(text) } catch (e: Exception) { null }
