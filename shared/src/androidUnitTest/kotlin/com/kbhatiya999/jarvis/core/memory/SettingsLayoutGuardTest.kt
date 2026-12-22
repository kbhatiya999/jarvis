package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 24/5.1 The shape of Settings and of the chat's three dots (page 24): the menu is short with Settings last, the daily things are at the top of Settings with no page between, every top-level row says in
 * one line what is behind it, the developer and diagnostic items are under Advanced and not at the top, every screen is reachable and every setting is on a page. It reads the sources, so a change
 * that buries an important option again fails `mise run test`.
 */
class SettingsLayoutGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
    private val allCode get() = dir.walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { code(it.name) }

    /** The body of `fun [name](`, up to the next top-level declaration. */
    private fun body(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue(start >= 0, "$name exists")
        val next = Regex("\n(?:@Composable|internal fun|private fun|fun |/\\*\\*)").find(source, start + 10)?.range?.first ?: source.length
        return source.substring(start, next)
    }

    @Test fun theLandingIsTheStopThenSixEntries() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        assertTrue(settings.indexOf("PauseRow(vm)") in 0 until settings.indexOf("Group {"), "110/2.1 the one-tap stop comes before the entries that open a page")
        assertTrue("EveryDayRows(vm)" !in settings && "advancedOpen" !in settings && "SettingsGroup." !in settings, "no Every day list, no Advanced fold, no seven groups")
        val controls = code("SettingControls.kt")
        val default = Regex("""val DEFAULT = listOf\(([^)]*)\)""").find(controls)!!.groupValues[1].split(',').map { it.trim().trim('"') }
        for (daily in listOf("active-mode", "reach-me", "pace", "run-on-phone", "keep-recordings", "delete-recordings")) assertTrue(daily in default, "$daily is in the suggested daily list")
        assertTrue("jarvis_essentials" in controls && "\"ids\"" in controls, "24/3.1 the stored list kept its file and key, so a saved list survives")
    }

    @Test fun everyTopLevelRowSaysInOneLineWhatIsBehindIt() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        val rows = Regex("""PrefRow\("([^"]+)",\s*([^,]+),""").findAll(settings).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()
        assertEquals(emptyList(), rows.filter { it.second.startsWith("onClick") || it.second == "null" }.map { it.first }, "every row has a description")
        assertEquals(listOf("Memory & data", "Gemini & accounts", "Quiet & voice", "Phone & privacy", "Help", "More"), rows.map { it.first }, "110/2.1 six entries after the stop, in this order")
    }

    @Test fun developerAndDiagnosticItemsAreUnderMoreNotAtTheTop() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        for (technical in listOf("Self-check", "Model calls", "Models and ranking", "Free tiers", "Usage", "Logs", "Run setup again", "API keys")) assertTrue("\"$technical\"" !in settings, "$technical is not a top-level row")
        val hubs = code("SettingsHubs.kt")
        val diagnostics = body(hubs, "DiagnosticsScreen")
        for (technical in listOf("Usage", "Logs", "Run setup again")) assertTrue("\"$technical\"" in diagnostics, "$technical is under Diagnostics, a plain screen and not a fold")
        assertTrue("API keys" in body(hubs, "ModelsKeysScreen") && "Models" in body(hubs, "ModelsKeysScreen"), "keys and models are one screen")
        val advanced = body(code("SettingsScreen.kt"), "AdvancedScreen")
        for (technical in listOf("Self-check", "Logs", "Run setup again")) assertTrue("\"$technical\"" in advanced, "$technical is under Diagnostics")
        val models = body(code("ModelsScreen.kt"), "ModelsScreen")
        for (usage in listOf("Allowed models", "Free tiers", "Usage", "API keys")) assertTrue("\"$usage\"" in models, "$usage is under Models")
    }

    @Test fun theConnectorSkillAndHelperLiveWithGeminiAndNotInAccounts() {
        assertTrue(!AppSources.file("GeminiAppScreen.kt").exists(), "redundant GeminiAppScreen wrapper removed")
        val hub = body(code("SettingsHubs.kt"), "GeminiAccountsHubScreen")
        assertTrue("\"gemini-connector\"" in hub && "\"gemini-skill\"" in hub && "\"gemini-automation\"" in hub && "\"google-account\"" in hub, "Connector, Skill, Automation and the Google accounts sit on Gemini & accounts")
        val automation = body(code("GeminiAutomationScreen.kt"), "GeminiAutomationScreen")
        assertTrue("\"Jarvis accessibility\"" in automation && "SettingRow(\"gemini-fill\"" !in automation, "GeminiAutomationScreen holds Jarvis accessibility and no removed fill-mode choice")
    }

    @Test fun everyScreenCanBeReachedAndEveryLinkLeadsToAScreen() {
        val main = code("MainActivity.kt")
        val routes = Regex("""vm\.screen == "([a-z-]+)"""").findAll(main.substringAfter("keyScreen -> KeyScreen(vm)").substringBefore("else -> com.kbhatiya999.jarvis.living.LivingShell(vm)")).map { it.groupValues[1] }.toSet() +
            Regex("\"([a-z-]+)\"").findAll(code("LivingShell.kt").substringAfter("LIVING_SCREENS: Set").substringBefore(")")).map { it.groupValues[1] }
        val opened = Regex("""vm\.open\("([a-z-]+)"""").findAll(allCode).map { it.groupValues[1] }.toSet() +
            (if ("vm.openItem(" in allCode) setOf("item") else emptySet())
        val tabs = setOf("now", "review", "para")
        val aliases = setOf("active", "mind", "today", "plan")
        assertEquals(emptySet(), opened - routes, "a link opens a screen that is not routed")
        // 84/9.1 the living shell's own places are reached by its routes, and by the old names from notifications and voice
        val living = Regex("\"([a-z-]+)\"").findAll(code("LivingShell.kt").substringAfter("LIVING_SCREENS: Set").substringBefore(")")).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet(), routes - opened - tabs - aliases - living, "a screen nothing links to")
        for (page in listOf("talking", "privacy", "permissions", "advanced", "jarvis", "coaching-limits", "gemini-connector", "gemini-skill", "gemini-automation", "accounts", "google-account", "languages", "appearance", "persona-plugins", "memory", "free-tiers", "models", "calls")) assertTrue(page in opened, "$page is linked")
        assertTrue("people" !in opened && "contacts" !in opened, "41/3.2 People & Contacts removed")
    }

    @Test fun everySettingOfTheCatalogIsOnAPage() {
        val controls = code("SettingControls.kt")
        val ids = Regex("""SettingEntry\("([a-z-]+)",""").findAll(controls).map { it.groupValues[1] }.toList()
        val drawn = Regex("""SettingRow\("([a-z-]+)"""").findAll(allCode).map { it.groupValues[1] }.toSet()
        // The Accounts row and the Gemini account field are only shortcuts for Every day: their page is Accounts & free tiers itself.
        // Quiet hours is drawn by When Jarvis speaks up itself (it hangs the hour ranges on the same switch: EssentialsGuardTest allows that copy).
        val onlyEveryDay = setOf("accounts", "gemini-account", "quiet-hours")
        assertEquals(emptyList(), ids.filter { it !in drawn && it !in onlyEveryDay }, "a setting nobody can find unless it was added to Every day")
    }

    @Test fun theTalkingPageHoldsHowATalkGoesAndTheSpeakUpPageHoldsWhenJarvisSpeaks() {
        val talking = body(code("JarvisScreen.kt"), "TalkingScreen")
        assertTrue("SettingRow(\"active-mode\"" in talking && "wake-mode" !in talking, "Listening is on Voice and wake follows it")
        val speakUp = body(code("JarvisScreen.kt"), "SpeakUpScreen")
        for (id in listOf("active-mode", "pace", "speak-aloud", "my-day", "reach-me")) assertTrue("SettingRow(\"$id\"" in speakUp, "$id is on Quiet & voice")
        for (gone in listOf("speak-calls", "speak-locked", "speak-no-headphones", "sort-time", "wake-mode")) assertTrue("\"$gone\"" !in speakUp, "$gone was merged away")
        assertTrue("vm.open(\"coaching-limits\"" in speakUp && "vm.open(\"talking\"" in speakUp && "vm.open(\"routine\"" in speakUp, "Quiet & voice links to Voice, the Google Home wake and the last 7 days")
        val coaching = body(code("JarvisScreen.kt"), "CoachingLimitsScreen")
        for (gone in listOf("wait-between-talks", "daily-limit", "ask-hours")) assertTrue("SettingRow(\"$gone\"" !in coaching, "$gone was merged into How much may Jarvis start")
        assertTrue("load-cap-weekday" !in allCode && "load-cap-weekend" !in allCode, "dead load-cap UI rows removed")
        val privacy = body(code("SettingsScreen.kt"), "PrivacyScreen")
        assertTrue("keep-recordings" in privacy && "delete-recordings" in privacy && "Clear all Jarvis chats" in privacy, "24/4.3")
    }

    @Test fun settingsHasBackNavigationAndScrollPersistence() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        assertTrue("Page(\"Settings\", onBack = { vm.closeScreen() })" in settings, "Settings has a back arrow and system BackHandler")
        val kit = code("UiKit.kt")
        assertTrue("LocalPageScrollKey" in kit && "LocalPageScrollStore" in kit && "ScrollState(initialScroll)" in kit, "Page preserves scroll offsets per route on Back navigation")
        val vm = code("JarvisViewModel.kt")
        assertTrue("pageScrollOffsets" in vm, "JarvisViewModel tracks per-page scroll offsets")
    }
}
