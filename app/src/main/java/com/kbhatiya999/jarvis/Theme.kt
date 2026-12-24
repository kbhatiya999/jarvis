package com.kbhatiya999.jarvis

import android.content.Context
import android.content.res.Configuration
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.theme.ThemeParser
import com.kbhatiya999.jarvis.core.theme.ThemeResult
import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import com.kbhatiya999.jarvis.core.theme.Themes

/**
 * The colours of the theme in use, as Compose colours. This file (with [ThemeStore]) is the only place a colour number becomes a `Color`: screens ask `Ui` for a role (`Ui.Accent`,
 * `Ui.Surface`), and `ThemeGuardTest` fails for a screen that writes a colour of its own.
 */
@Immutable
class Palette(val spec: ThemeSpec) {
    private fun c(token: String) = Color(spec.color(token))
    private fun on(token: String) = Color(spec.onColor(token))

    val dark = spec.dark
    val background = c("background")
    val surface = c("surface")
    val surface2 = c("surface2")
    val line = c("line")
    val text = c("text")
    val muted = c("muted")
    val accent = c("accent")
    val onAccent = on("accent")
    val secondary = c("secondary")
    val onSecondary = on("secondary")
    val quiet = c("quiet")
    val onQuiet = on("quiet")
    val highlight = c("highlight")
    val ok = c("ok")
    val onOk = on("ok")
    val okBg = c("okBg")
    val warn = c("warn")
    val warnBg = c("warnBg")
    val bad = c("bad")
    val onBad = on("bad")
    val badBg = c("badBg")
    val chart = (1..6).map { c("chart$it") }

    /** 35/4.1 The Open button's fill: the theme's own `open` colour if it has one, else its third chart colour (violet in the built-in themes), so a pasted theme without it still works. */
    val open = Color(spec.colors["open"] ?: spec.color("chart3"))
    val onOpen = Color(spec.colors["onOpen"] ?: com.kbhatiya999.jarvis.core.theme.Contrast.readableOn(spec.colors["open"] ?: spec.color("chart3")))

    /** What Material's own pieces (dialogs, menus, text fields, switches) draw with, so they follow the theme too. */
    fun colorScheme(): ColorScheme = if (dark) {
        darkColorScheme(
            primary = accent, onPrimary = onAccent, secondary = secondary, onSecondary = onSecondary, background = background, onBackground = text,
            surface = background, onSurface = text, surfaceVariant = surface2, onSurfaceVariant = muted, surfaceContainer = surface, surfaceContainerHigh = surface2,
            surfaceContainerHighest = surface2, outline = muted, outlineVariant = line, error = bad, onError = onBad,
        )
    } else {
        lightColorScheme(
            primary = accent, onPrimary = onAccent, secondary = secondary, onSecondary = onSecondary, background = background, onBackground = text,
            surface = background, onSurface = text, surfaceVariant = surface2, onSurfaceVariant = muted, surfaceContainer = surface, surfaceContainerHigh = surface2,
            surfaceContainerHighest = surface2, outline = muted, outlineVariant = line, error = bad, onError = onBad,
        )
    }
}

/**
 * The themes on offer, and which one is in use. White (Light) is the default. The list is the built-in themes, then any shipped in the app's `assets/themes` folder (one `.json` file
 * each: how a fork or port gives its own skin), then the ones a person pasted in (Settings, Appearance). "Match the phone" ([Themes.SYSTEM]) is Light by day and Dark at night.
 * The choice is kept on the phone and applied before the first screen is drawn.
 */
object ThemeStore {
    private const val TAG = "Theme"
    private const val PREFS = "jarvis_theme"
    private const val SELECTED = "selected"
    private const val CUSTOM = "custom"

    private var prefs: android.content.SharedPreferences? = null
    private var shipped: List<ThemeSpec> = emptyList()
    private var phoneIsDark = false
    private var personaTheme by mutableStateOf<ThemeSpec?>(null)

    /** The id of the choice: a theme's id or [Themes.SYSTEM]. */
    var selectedId by mutableStateOf(Themes.DEFAULT.id)
        private set

    /** The themes a person pasted in. */
    var custom by mutableStateOf<List<ThemeSpec>>(emptyList())
        private set

    /** The built-in themes, the ones the app ships, and the ones pasted in. */
    val available: List<ThemeSpec> get() = Themes.builtIn + shipped + custom

    /** The theme that is drawn now. */
    val current: ThemeSpec get() = resolve(selectedId)

    /** Loads the choice and the themes; call once, before the first screen. */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        phoneIsDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val wanted = p.getString(SELECTED, Themes.LIGHT.id) ?: Themes.LIGHT.id
        // T117 three choices: match the phone, light, dark; nothing chosen, or an older choice, is Light (owner, 2026-12-24)
        selectedId = if (wanted == Themes.SYSTEM || wanted == Themes.LIGHT.id || wanted == Themes.DARK.id) wanted else Themes.LIGHT.id
        apply()
    }

    private fun resolve(id: String): ThemeSpec = personaTheme ?: when (id) {
        Themes.SYSTEM -> if (phoneIsDark) Themes.DARK else Themes.LIGHT
        else -> available.firstOrNull { it.id == id } ?: Themes.DEFAULT
    }

    /** Plan 75 (#32): Applies or clears an active PersonaPlugin theme override without overwriting the user's base theme choice. */
    fun applyPersonaTheme(spec: ThemeSpec?) {
        personaTheme = null // T112 (ADR-032): a persona never restyles the app
        apply()
    }

    private fun apply() { Ui.palette = Palette(current) }

    /** Uses the theme with this id, or [Themes.SYSTEM]. */
    fun select(id: String) {
        if (id != Themes.SYSTEM && available.none { it.id == id }) return
        selectedId = id
        prefs?.edit()?.putString(SELECTED, id)?.apply()
        apply()
    }
}
