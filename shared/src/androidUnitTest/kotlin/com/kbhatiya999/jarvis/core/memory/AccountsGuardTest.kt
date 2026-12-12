package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 11/2: Accounts is one place with doors from Settings and Every day (24/2.1: no longer the three dots, which end with Settings), keys left Models, and the Gemini email is typed where Essentials shows it. */
class AccountsGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun accountsHasThreeDoorsAndARoute() {
        assertTrue("vm.open(\"accounts\", \"settings\")" in code("SettingsScreen.kt"), "Settings has an Accounts & free tiers row")
        assertTrue("MenuItem(\"Accounts\")" !in code("ChatScreen.kt") && "MenuItem(\"Settings\")" in code("ChatScreen.kt"), "24/2.1 the three dots lead to Settings, where Accounts & free tiers is")
        assertTrue("SettingEntry(\"accounts\"" in code("SettingControls.kt"), "Essentials can show Accounts")
        assertTrue("vm.screen == \"accounts\" -> AccountsScreen(vm)" in code("MainActivity.kt"), "the route")
    }

    @Test fun keysAreInAccountsAndModelsOnlyPointsThere() {
        val accounts = code("AccountsScreen.kt")
        assertTrue("KeysTab(vm)" in accounts, "Accounts holds KeysTab")
        assertFalse("GoogleUsersBlock(vm)" in accounts, "Google accounts live on their own GoogleAccountScreen")
        assertFalse("GeminiAppStatusRows" in accounts, "Gemini helper moved to GeminiAutomationScreen / PermissionsScreen")
        assertFalse("memory-login" in accounts, "Neo4j connection lives in MemoryPageScreen")
        assertFalse("free-tiers" in accounts, "Free tiers live in ModelsScreen")
        assertFalse("JarvisIdentityBlock(" in accounts, "41/3.2 client identity moved out of Accounts")
        val settings = code("SettingsScreen.kt")
        assertTrue("vm.open(\"google-account\", \"settings\")" in settings && "vm.open(\"accounts\", \"settings\")" in settings, "Google accounts and API keys are top-level rows")
        val models = code("ModelsScreen.kt")
        assertFalse("\"keys\" to \"Keys\"" in models, "no Keys tab in Models")
        assertTrue("vm.open(\"accounts\", \"models\")" in models, "Models points to API keys")
        assertTrue("vm.open(\"free-tiers\", \"models\")" in models && "vm.open(\"calls\", \"models\")" in models, "Models links to Free tiers and Usage")
    }

    @Test fun theGeminiEmailIsTypedInItsEssentialsRow() {
        val catalog = code("SettingControls.kt")
        val entry = catalog.substring(catalog.indexOf("SettingEntry(\"gemini-account\""), catalog.indexOf("SettingEntry(\"gemini-in-browser\""))
        assertTrue("OutlinedTextField" in entry && "addGoogleEmail(email)" in entry && "isEmail(email)" in entry, "an email field that validates and saves")
    }

    /** 36/2.1 (was 11/6 and 14/9: Gemini as two round icons and a menu item): the top bar keeps search, active and quiet; nothing of Gemini is on the chat screen or in the kit's icons. */
    @Test fun theTopBarHasNoGeminiIconsAndTheChatMenuHasNoGeminiItems() {
        val chat = code("ChatScreen.kt")
        for (piece in listOf("SearchIconButton(", "ActiveIconButton(", "QuietIconButton(")) assertTrue(piece in chat, "$piece is in the bar")
        for (gone in listOf("GeminiMicIconButton", "GeminiTargetIconButton", "MenuItem(\"Gemini Live\")", "vm.talkInGemini()", "vm.micInGemini()", "GeminiWaiting(", "HandOffCard(")) assertFalse(gone in chat, "$gone moved to the Gemini tab (36/2.1)")
        val kit = AppSources.file("UiKit.kt").readText()
        assertFalse("fun GeminiMicIconButton(" in kit || "fun GeminiTargetIconButton(" in kit, "the kit has no Gemini bar icons")
    }

    /** 11/6.2: Accounts shows accounts and keys only: no model results, allowances or model tests (those are on the Models page). */
    @Test fun theKeyPanelsHoldNoModelInformation() {
        val models = code("ModelsScreen.kt")
        val panel = models.substring(models.indexOf("private fun KeyPanel"), models.indexOf("private fun KeyForm"))
        for (modelThing in listOf("Models tested", "pingResults", "FreeAllowanceCard", "NvidiaNoteCard", "greyedWhy", "Small shared limit")) assertFalse(modelThing in panel, "the key panel must not show: $modelThing")
        val tab = models.substring(models.indexOf("internal fun KeysTab"), models.indexOf("private fun keyDot"))
        assertFalse("testAllKeys" in tab, "testing every model is on the Models page, not in Accounts")
    }

    /** 14/10: a wrong account stops the run and brings the person back to Jarvis; an unreadable one in the app is typed and never sent unless the owner allowed it, and the setting exists and is off by default. */
    @Test fun aWrongOrUnreadableAccountSendsNothingAndComesBack() {
        val watcher = code("GeminiAccountWatcher.kt")
        assertTrue("if (r.stop != null) comeBack()" in watcher && "FLAG_ACTIVITY_REORDER_TO_FRONT" in watcher && "MainActivity::class.java" in watcher, "a stop brings Jarvis back")
        assertTrue("r.steps.removeAll { it in SENDING }" in watcher && "Step.SEND, Step.WAIT_REPLY, Step.READ_REPLY, Step.SPEAK, Step.LIVE" in watcher, "nothing that sends or speaks survives an unreadable account")
        assertTrue("sendUnreadable = r.sendUnreadable" in watcher && "COPIED" in watcher, "the setting reaches the decision, and the stop says the request is still copied")
        assertTrue("sendUnreadable()" in code("GeminiHandOff.kt") && "geminiSendUnreadable" in code("AndroidPlatform.kt"), "the app run is given the setting")
        assertTrue("\"gemini-send-unreadable\"" in code("SettingControls.kt") && "gemini-send-unreadable" in code("GeminiAutomationScreen.kt"), "the owner can turn it on from Gemini automation")
    }

    @Test fun googleEmailIsRequiredOnFirstRunAndSetup() {
        val main = code("MainActivity.kt")
        val setup = code("SetupScreen.kt")
        assertFalse("Google email (optional)" in main, "KeyScreen no longer marks Google email optional")
        assertFalse("Google account (optional)" in setup, "SetupScreen no longer marks Google account optional")
        assertTrue("canSave = key.isNotBlank() && emailValid" in main, "KeyScreen requires valid Google email to Save")
    }

    @Test fun permissionsScreenSurfacesAllAndGapsAreFixed() {
        val perms = code("PermissionsScreen.kt")
        for (title in listOf(
            "\"Microphone\"",
            "\"Notifications\"",
            "\"Calendar\"",
            "\"Battery unrestricted\"",
            "\"Default Digital Assistant\"",
            "\"Notification access\"",
            "\"Accessibility — Jarvis\"",
        )) assertTrue(title in perms, "PermissionsScreen lists $title")
        assertTrue("\"Turn off now\"" in perms, "PermissionsScreen includes Turn off now for payment apps")
        val talking = code("JarvisScreen.kt")
        assertTrue("\"Default Digital Assistant\"" in talking, "Default Digital Assistant is surfaced in Talking & voice")
        assertTrue("vm.open(\"now\", \"jarvis\")" in talking && "vm.open(\"today\", \"jarvis\")" !in talking, "Next look around opens now instead of legacy today")
        val controls = code("SettingControls.kt")
        val reachMe = controls.substringAfter("SettingEntry(\"reach-me\"").substringBefore("SettingEntry(\"wait-between-talks\"")
        assertTrue("Preflight.Target.REACH_NOTIFICATION" in reachMe, "reach-me gates Notification through Preflight")
        assertTrue("POST_NOTIFICATIONS" in code("PreflightUi.kt"), "PreflightUi prompts for POST_NOTIFICATIONS")
    }

    @Test fun automationAndVoiceTogglesUsePreflightGatesAndAppOnlyLabels() {
        val controls = code("SettingControls.kt")
        for (target in listOf(
            "Target.HYPER_MODE",
            "Target.WAKE_ALWAYS",
            "Target.GEMINI_FILL",
            "Target.GEMINI_READ_REPLY",
            "Target.GEMINI_SWITCH_ACCOUNT",
            "Target.GEMINI_SPEAK_FOR_ME",
            "Target.GEMINI_SEND_UNREADABLE",
        )) assertTrue(target in controls, "SettingControls wires $target pre-flight gate")
        for (id in listOf("gemini-switch-account", "gemini-speak-for-me", "gemini-send-unreadable")) {
            val block = controls.substringAfter("SettingEntry(\"$id\"")
            assertTrue("Gemini app only" in block, "$id clearly states Gemini app only")
        }
        val auto = code("GeminiAutomationScreen.kt")
        assertTrue("Gemini app only" in auto, "GeminiAutomationScreen groups app-only toggles under Gemini app only")
        val activeSwitch = code("ActiveSwitch.kt")
        assertTrue("Preflight.Target.HYPER_MODE" in activeSwitch && "Preflight.Target.ACTIVE_MODE" in activeSwitch, "ActiveSwitch gates Active and Hyper")
        val uiKit = code("UiKit.kt")
        assertTrue("vertical: Boolean" in uiKit && "Column(" in uiKit.substringAfter("fun <T> PrefChoice("), "PrefChoice stacks longer multi-word choices vertically")
    }

}
