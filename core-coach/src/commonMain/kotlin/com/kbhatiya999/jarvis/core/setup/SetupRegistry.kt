package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import dev.freellm.Provider

/** 78/1.2 Every setup recipe of the app, declared once. The screens, the re-auth badges and the guard all read this list. */
object SetupRegistry {
    const val MEMORY_GRAPH = "memory-graph"
    const val GEMINI_HAND_OFF = "gemini-hand-off"
    const val DEVICE_WAKE = "device-wake"
    const val FREE_LLM = "free-llm"
    const val SURREALDB = "surrealdb"

    private fun s(recipe: String, name: String, title: String, mode: AutomationMode, probe: ReadyProbe, route: String? = null, reAuth: List<ReAuthTrigger> = emptyList(),
                  drivePlan: String? = null, intent: IntentKind? = null, upgrades: String? = null) =
        SetupStep("$recipe.$name", recipe, title, mode, probe, route, reAuth, drivePlan, intent, upgrades)

    private val memoryGraph = SetupRecipe(
        MEMORY_GRAPH, "Memory (Aura graph)", SettingsGroup.GEMINI_MEMORY,
        listOf(
            s(MEMORY_GRAPH, "aura-account", "Make the free Aura database", AutomationMode.MANUAL_GUIDED, ReadyProbe.SettingFlag("graph_connected"), route = "memory"),
            s(MEMORY_GRAPH, "mcp-url", "Copy the MCP address", AutomationMode.CLIPBOARD_PROBE, ReadyProbe.ClipboardLooksLike(ClipKind.MCP_URL), route = "memory"),
            s(MEMORY_GRAPH, "oauth-sign-in", "Sign in to Aura", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("oauth_signed_in"), route = "memory",
                reAuth = listOf(ReAuthTrigger.TokenRefused), intent = IntentKind.OAUTH_SIGN_IN),
            s(MEMORY_GRAPH, "reachable", "Check the connection", AutomationMode.MANUAL_GUIDED, ReadyProbe.HttpCheck("graph-reachable"), route = "memory"),
        ),
    )

    private val geminiHandOff = SetupRecipe(
        GEMINI_HAND_OFF, "Gemini hand-off", SettingsGroup.GEMINI_MEMORY,
        listOf(
            s(GEMINI_HAND_OFF, "skill", "Add the Jarvis skill to Gemini", AutomationMode.AUTO_ACCESSIBILITY, ReadyProbe.SettingFlag("skill_added"), route = "gemini-skill", drivePlan = "planRecreateSkillWeb"),
            s(GEMINI_HAND_OFF, "connector", "Add the memory connector in Gemini", AutomationMode.MANUAL_GUIDED, ReadyProbe.SettingFlag("connector_added"), route = "gemini",
                reAuth = listOf(ReAuthTrigger.AccountChanged)),
            s(GEMINI_HAND_OFF, "connector-auto", "Add the connector for you", AutomationMode.PLANNED_STUB, ReadyProbe.Never, upgrades = "$GEMINI_HAND_OFF.connector"),
            s(GEMINI_HAND_OFF, "account", "Check the Gemini account", AutomationMode.AUTO_ACCESSIBILITY, ReadyProbe.AccessibilityCheck("gemini-account"), route = "google-account",
                reAuth = listOf(ReAuthTrigger.AccountChanged), drivePlan = "plan"),
        ),
    )

    private val deviceWake = SetupRecipe(
        DEVICE_WAKE, "Wake and permissions", SettingsGroup.PERMISSIONS_PHONE,
        listOf(
            s(DEVICE_WAKE, "permissions", "Allow microphone, notifications and calendar", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("device:permissions"), route = "permissions", intent = IntentKind.REQUEST_PERMISSIONS),
            s(DEVICE_WAKE, "battery", "Let Jarvis run in the background", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("device:battery"), route = "permissions", intent = IntentKind.IGNORE_BATTERY_OPTIMIZATIONS),
            s(DEVICE_WAKE, "accessibility", "Turn on the accessibility service", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("device:accessibility"), route = "permissions", intent = IntentKind.ACCESSIBILITY_SETTINGS),
            s(DEVICE_WAKE, "notifications", "Allow Jarvis to show notifications", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("device:notifications"), route = "permissions", intent = IntentKind.NOTIFICATION_SETTINGS),
            s(DEVICE_WAKE, "assistant", "Make Jarvis the phone's assistant", AutomationMode.AUTO_INTENT, ReadyProbe.SettingFlag("device:assistant"), route = "permissions", intent = IntentKind.ASSISTANT_SETTINGS),
            s(DEVICE_WAKE, "home-routine", "Make the Google Home wake routine", AutomationMode.AUTO_ACCESSIBILITY, ReadyProbe.AccessibilityCheck("home-routine"), route = "permissions", drivePlan = "app:GoogleHomeRoutineSetupAutomator"),
            s(DEVICE_WAKE, "verify-wake", "Verify wake", AutomationMode.AUTO_ACCESSIBILITY, ReadyProbe.AccessibilityCheck("verify-wake"), route = "permissions", drivePlan = "app:GoogleHomeRoutineSetupAutomator"),
        ),
    )

    /** One key step per free provider, made from the [Provider] list, plus a hidden slot for the day a provider can be set up for the person. */
    private fun freeLlm(): SetupRecipe = SetupRecipe(
        FREE_LLM, "Free model keys", SettingsGroup.MODELS_KEYS,
        Provider.entries.flatMap { p ->
            listOf(
                s(FREE_LLM, "${p.snapshotId}.key", "${p.label} key", AutomationMode.MANUAL_GUIDED, ReadyProbe.HttpCheck("provider-models:${p.snapshotId}"), route = "free-tiers",
                    reAuth = listOf(ReAuthTrigger.ProviderRejected(p.snapshotId))),
                s(FREE_LLM, "${p.snapshotId}.auto", "Set up ${p.label} for you", AutomationMode.PLANNED_STUB, ReadyProbe.Never, upgrades = "$FREE_LLM.${p.snapshotId}.key"),
            )
        },
    )

    /** `F` draft (78/1.6F): recorded, invisible. */
    private val surrealdb = SetupRecipe(
        SURREALDB, "SurrealDB", SettingsGroup.GEMINI_MEMORY,
        listOf(s(SURREALDB, "connect", "Connect SurrealDB", AutomationMode.PLANNED_STUB, ReadyProbe.Never)),
    )

    fun recipes(): List<SetupRecipe> = listOf(memoryGraph, geminiHandOff, deviceWake, freeLlm(), surrealdb)
    fun steps(): List<SetupStep> = recipes().flatMap { it.steps }
    fun step(id: String): SetupStep? = steps().firstOrNull { it.id == id }
}
