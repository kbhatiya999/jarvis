package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup

/** How a setup step gets done. The two `AUTO_*` modes run only after the person taps for that step (see [RunPolicy]); [PLANNED_STUB] steps are recorded, never shown. */
enum class AutomationMode { AUTO_INTENT, AUTO_ACCESSIBILITY, CLIPBOARD_PROBE, MANUAL_GUIDED, PLANNED_STUB }

enum class ClipKind { MCP_URL, API_KEY }

/** How the app knows a step is done. [SettingFlag] keys are `MemorySettings` keys, or `device:<name>` for what only the phone can answer (battery, accessibility, ...). */
sealed interface ReadyProbe {
    data class SettingFlag(val key: String) : ReadyProbe
    data class ClipboardLooksLike(val kind: ClipKind) : ReadyProbe
    /** A named reachability check the app runs (`graph-reachable`, `provider-models:<id>`). */
    data class HttpCheck(val check: String) : ReadyProbe
    /** A named check read through the accessibility service (`gemini-account`, `verify-wake`). */
    data class AccessibilityCheck(val check: String) : ReadyProbe
    /** A stub: never ready, never checked. */
    data object Never : ReadyProbe
}

/** What makes a ready step stop being ready. */
sealed interface ReAuthTrigger {
    /** The sign-in token of the recipe was refused. */
    data object TokenRefused : ReAuthTrigger
    /** The Gemini app opened on another account than the one set. */
    data object AccountChanged : ReAuthTrigger
    data class ProviderRejected(val providerId: String) : ReAuthTrigger
    data class Every(val days: Int) : ReAuthTrigger
}

/** What the phone does for an [AutomationMode.AUTO_INTENT] step: one system screen or prompt. */
enum class IntentKind { REQUEST_PERMISSIONS, IGNORE_BATTERY_OPTIMIZATIONS, ACCESSIBILITY_SETTINGS, NOTIFICATION_SETTINGS, ASSISTANT_SETTINGS, OAUTH_SIGN_IN }

/**
 * One thing to set up. [route] is the screen of the app that hosts the step (a one-tap jump); [drivePlan] names what an
 * [AutomationMode.AUTO_ACCESSIBILITY] step drives: a plan function of `GeminiDrive`, or `app:<Class>` for an automator of the app.
 * [upgrades] names the manual step a stub will replace.
 */
data class SetupStep(
    val id: String,
    val recipeId: String,
    val title: String,
    val mode: AutomationMode,
    val probe: ReadyProbe,
    val route: String? = null,
    val reAuth: List<ReAuthTrigger> = emptyList(),
    val drivePlan: String? = null,
    val intent: IntentKind? = null,
    val upgrades: String? = null,
) {
    /** A stub is invisible to the person. */
    val visible: Boolean get() = mode != AutomationMode.PLANNED_STUB
}

data class SetupRecipe(val id: String, val title: String, val group: SettingsGroup, val steps: List<SetupStep>) {
    val visibleSteps: List<SetupStep> get() = steps.filter { it.visible }
}
