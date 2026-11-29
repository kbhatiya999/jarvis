package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 11/2: Accounts is one place with three doors (Settings, the three dots, Essentials), keys left Models, and the Gemini email is typed where Essentials shows it. */
class AccountsGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun accountsHasThreeDoorsAndARoute() {
        assertTrue("vm.open(\"accounts\", \"settings\")" in code("SettingsScreen.kt"), "Settings has an Accounts row")
        assertTrue("MenuItem(\"Accounts\")" in code("ChatScreen.kt"), "the three dots have Accounts")
        assertTrue("SettingEntry(\"accounts\"" in code("SettingControls.kt"), "Essentials can show Accounts")
        assertTrue("vm.screen == \"accounts\" -> AccountsScreen(vm)" in code("MainActivity.kt"), "the route")
    }

    @Test fun keysAreInAccountsAndModelsOnlyPointsThere() {
        val accounts = code("AccountsScreen.kt")
        for (piece in listOf("GoogleUsersBlock(vm)", "GeminiAppStatusRows(vm)", "KeysTab(vm)", "memory-login", "JarvisIdentityBlock(vm)")) assertTrue(piece in accounts, "Accounts holds $piece")
        val models = code("ModelsScreen.kt")
        assertFalse("\"keys\" to \"Keys\"" in models, "no Keys tab in Models")
        assertTrue("vm.open(\"accounts\", \"models\")" in models, "Models points to Accounts")
    }

    @Test fun theGeminiEmailIsTypedInItsEssentialsRow() {
        val catalog = code("SettingControls.kt")
        val entry = catalog.substring(catalog.indexOf("SettingEntry(\"gemini-account\""), catalog.indexOf("SettingEntry(\"gemini-in-browser\""))
        assertTrue("OutlinedTextField" in entry && "addGoogleEmail(email)" in entry && "isEmail(email)" in entry, "an email field that validates and saves")
    }

    /** 11/6: Gemini is two round icons in the top bar's icon row (a menu: app or web; Gemini Live), not a banner. */
    @Test fun geminiIsTwoRoundIconsInTheTopBarRow() {
        val chat = code("ChatScreen.kt")
        for (piece in listOf("SearchIconButton(", "ActiveIconButton(", "QuietIconButton(", "GeminiIconButton(", "GeminiLiveIconButton {")) assertTrue(piece in chat, "$piece is in the bar")
        assertTrue("\"Gemini app" in chat && "\"Gemini on the web" in chat && "vm.talkInGemini()" in chat, "the menu has the app and the web; Live has its own icon")
        assertFalse("private fun GeminiBar" in chat || "\"Gemini first\"" in chat || "Ask Gemini ▾" in chat, "no banner and no wide button")
        val kit = java.io.File(dir, "UiKit.kt").readText()
        assertTrue("fun GeminiIconButton(" in kit && "fun GeminiLiveIconButton(" in kit && "IconAction(GeminiSparkIcon" in kit && "IconAction(LiveWaveIcon" in kit, "both are round IconActions")
    }

    /** 11/6.2: Accounts shows accounts and keys only: no model results, allowances or model tests (those are on the Models page). */
    @Test fun theKeyPanelsHoldNoModelInformation() {
        val models = code("ModelsScreen.kt")
        val panel = models.substring(models.indexOf("private fun KeyPanel"), models.indexOf("private fun KeyForm"))
        for (modelThing in listOf("Models tested", "pingResults", "FreeAllowanceCard", "NvidiaNoteCard", "greyedWhy", "Small shared limit")) assertFalse(modelThing in panel, "the key panel must not show: $modelThing")
        val tab = models.substring(models.indexOf("internal fun KeysTab"), models.indexOf("private fun keyDot"))
        assertFalse("testAllKeys" in tab, "testing every model is on the Models page, not in Accounts")
    }
}
