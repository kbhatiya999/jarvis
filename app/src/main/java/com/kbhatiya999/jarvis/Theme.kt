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
    private var stealth by mutableStateOf(false)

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
        shipped = loadShipped(context)
        custom = try {
            val saved = org.json.JSONArray(p.getString(CUSTOM, "[]") ?: "[]")
            (0 until saved.length()).mapNotNull { saved.optString(it).takeIf { t -> t.isNotBlank() } }
                .mapNotNull { (ThemeParser.parse(it, Themes.RESERVED + shipped.map { s -> s.id }) as? ThemeResult.Ok)?.theme }
        } catch (e: Exception) { emptyList() }
        val wanted = p.getString(SELECTED, Themes.DEFAULT.id) ?: Themes.DEFAULT.id
        selectedId = if (wanted == Themes.SYSTEM || available.any { it.id == wanted }) wanted else Themes.DEFAULT.id
        apply()
    }

    private fun loadShipped(context: Context): List<ThemeSpec> {
        val files = try { context.assets.list("themes")?.filter { it.endsWith(".json") }?.sorted().orEmpty() } catch (e: Exception) { emptyList() }
        val out = ArrayList<ThemeSpec>()
        for (name in files) {
            val text = try { context.assets.open("themes/$name").bufferedReader().use { it.readText() } } catch (e: Exception) { JarvisLog.w(TAG, "cannot read themes/$name", e); continue }
            when (val r = ThemeParser.parse(text, Themes.RESERVED + out.map { it.id })) {
                is ThemeResult.Ok -> out += r.theme
                is ThemeResult.Failed -> JarvisLog.w(TAG, "themes/$name skipped: ${r.message}")
            }
        }
        return out
    }

    private fun resolve(id: String): ThemeSpec = personaTheme.takeIf { !stealth } ?: when (id) {
        Themes.SYSTEM -> if (phoneIsDark) Themes.DARK else Themes.LIGHT
        else -> available.firstOrNull { it.id == id } ?: Themes.DEFAULT
    }

    /** Plan 75 (#32): Applies or clears an active PersonaPlugin theme override without overwriting the user's base theme choice. */
    fun applyPersonaTheme(spec: ThemeSpec?) {
        personaTheme = spec
        apply()
    }

    /** 76/8.1 Stealth Mode draws the person's base theme, not the persona's. */
    fun applyStealth(on: Boolean) {
        stealth = on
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

    /** Reads a theme from text, keeps it and uses it. A theme with the id of one already pasted in replaces it. */
    fun addCustom(text: String): ThemeResult {
        val result = ThemeParser.parse(text, Themes.RESERVED + shipped.map { it.id })
        if (result is ThemeResult.Ok) {
            custom = custom.filterNot { it.id == result.theme.id } + result.theme
            saveCustom()
            select(result.theme.id)
        }
        return result
    }

    /** Forgets a pasted-in theme; if it was in use, the default is. */
    fun removeCustom(id: String) {
        custom = custom.filterNot { it.id == id }
        saveCustom()
        if (selectedId == id) select(Themes.DEFAULT.id) else apply()
    }

    private fun saveCustom() {
        prefs?.edit()?.putString(CUSTOM, org.json.JSONArray(custom.map { it.toJson() }).toString())?.apply()
    }
}
