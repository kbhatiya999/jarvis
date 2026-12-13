package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import dev.freellm.Provider

/** 76/7.4 One instruction of a Setup part; [more] sits behind "Why?". */
data class SetupLine(val key: String, val title: String, val text: String, val more: String? = null)

/** [key] is the name of the screen's part; [stepIds] are the registry steps whose re-auth state the part shows. */
data class SetupPart(val key: String, val note: String, val stepIds: List<String>, val lines: List<SetupLine>)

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

    /** 76/7.4 The parts of the Setup screen: what each says, step by step, and which registry steps it stands for (re-auth). */
    fun parts(): List<SetupPart> = listOf(
        SetupPart(
            "KEY", "Your Google email and API keys.",
            Provider.entries.map { "$FREE_LLM.${it.snapshotId}.key" },
            listOf(
                SetupLine("key.google-account", "Google account", "Add your Google email so AI Studio, Connectors, and Skills open in the right account.", "Optional providers (Groq, OpenRouter, NVIDIA) can be added anytime under Settings, Accounts & free tiers."),
            ),
        ),
        SetupPart(
            "SIGN_IN", "Make a free Aura database and sign in.",
            listOf("$MEMORY_GRAPH.aura-account", "$MEMORY_GRAPH.mcp-url", "$MEMORY_GRAPH.oauth-sign-in"),
            listOf(
                SetupLine("sign_in.open-aura", "Open Aura", "Sign in with Google, then pick “Build a graph-powered application”."),
                SetupLine("sign_in.your-role", "Your role", "Choose Student, or what fits."),
                SetupLine("sign_in.the-use-case", "The use case", "Choose “Knowledge Graph”."),
                SetupLine("sign_in.a-free-instance", "A free instance", "Click “Create a free instance”. No card needed."),
                SetupLine("sign_in.credentials", "Credentials", "Tap “Download and continue” to proceed (Jarvis uses sign-in, not that file)."),
                SetupLine("sign_in.instances", "Instances", "Click “Instances” in the left menu."),
                SetupLine("sign_in.inspect", "Inspect", "On the RUNNING Free card, click ⋯, then “Inspect”."),
                SetupLine("sign_in.copy-the-mcp-url", "Copy the MCP URL", "Tap the copy icon next to “MCP URL”, then come back.", "It looks like https://xxxx.mcp-instances.neo4j.io."),
                SetupLine("sign_in.tool-authentication", "Tool authentication", "In Aura's left menu: Organization → Security → turn ON “Tool authentication with Aura user”.", "Required: without this toggle, Aura sign-in fails in the next step."),
                SetupLine("sign_in.sign-in", "Sign in", "Jarvis opens Aura's sign-in and brings you back.", "No database password is kept on this phone."),
            ),
        ),
        SetupPart(
            "DATABASE", "Jarvis checks the database and sets it up.",
            listOf("$MEMORY_GRAPH.reachable"),
            listOf(
                SetupLine("database.set-up-the-database", "Set up the database", "Jarvis checks it and sets it up if it is empty.", "It adds none of your data."),
            ),
        ),
        SetupPart(
            "CONNECTOR", "Connect Gemini to your memory.",
            listOf("$GEMINI_HAND_OFF.connector", "$GEMINI_HAND_OFF.account"),
            listOf(
                SetupLine("connector.open-connectors", "Open Connectors", "Click “+ Custom”."),
                SetupLine("connector.paste-the-address", "Paste the address", "Paste it into “MCP server URL”, then Next.", "Leave Client ID and secret empty."),
                SetupLine("connector.accept-the-risks", "Accept the risks", "Tick the box, then “Connect”."),
                SetupLine("connector.agree", "Agree", "Click “Agree and continue”."),
                SetupLine("connector.continue-with-aura", "Continue with Aura", "Click “Continue with Neo4j Aura”."),
                SetupLine("connector.accept", "Accept", "Click “Accept”."),
                SetupLine("connector.name-it", "Name it", "Name it Jarvis Memory, then “Connect”.", "Gemini suggests “Neo4j Mcp”. The name cannot be changed later."),
            ),
        ),
        SetupPart(
            "SKILL", "Teach Gemini to be Jarvis.",
            listOf("$GEMINI_HAND_OFF.skill"),
            listOf(
                SetupLine("skill.create-the-skill", "Create the skill", "Open Skills, click “Create”, then “Create manually”."),
                SetupLine("skill.name-and-description", "Name and description", "Copy each one, paste it into its field."),
                SetupLine("skill.instructions", "Instructions", "Copy all, paste all into the long field.", "After pasting it should start like the preview. If it does not, copy again."),
                SetupLine("skill.create-it", "Create it", "Tap Create (top right) and wait for “Saved”."),
            ),
        ),
        SetupPart(
            "TEST", "Send one message, check it arrived.",
            emptyList(),
            listOf(
                SetupLine("test.send-the-test", "Send the test", "Send the test from the Gemini tab, then in a Task chat type @jar, pick jarvis, paste and send."),
                SetupLine("test.allow-then-check", "Allow, then check", "Choose Always allow when Gemini asks, then check.", "Without Always allow it stops and waits at every save."),
            ),
        ),
        SetupPart(
            "CONVERT", "Optional: bring your earlier memory over.",
            emptyList(),
            listOf(
                SetupLine("convert.convert-your-earlier-memory", "Convert your earlier memory", "Open the convert page."),
            ),
        ),
    )

    fun part(key: String): SetupPart = parts().first { it.key == key }
    fun line(key: String): SetupLine = parts().flatMap { it.lines }.first { it.key == key }

    fun recipes(): List<SetupRecipe> = listOf(memoryGraph, geminiHandOff, deviceWake, freeLlm(), surrealdb)
    fun steps(): List<SetupStep> = recipes().flatMap { it.steps }
    fun step(id: String): SetupStep? = steps().firstOrNull { it.id == id }
}
