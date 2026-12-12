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

    @Test fun theThreeDotsAreShortAndEndWithSettings() {
        val chat = code("ChatScreen.kt")
        val menu = chat.substringAfter("OverflowMenu { close ->").substringBefore("\n        }\n")
        val labels = Regex("""MenuItem\(([^)]*?)\) \{""").findAll(menu).map { it.groupValues[1] }.toList()
        assertTrue(labels.size in 2..9, "a handful of items, not a list: ${labels.size}")
        assertTrue("Settings" in labels.last() && "MenuDivider()" in menu, "Settings is the way out, last, after a line: $labels")
        for (gone in listOf("Gemini Live", "Refresh basics from Gemini", "Check what the phone did", "Send what is waiting")) assertTrue(labels.none { gone in it }, "$gone moved to the Gemini tab (36/2.1)")
        for (gone in listOf("\"Accounts\"", "Essential settings", "Next look around")) assertTrue(gone !in menu, "$gone is not in the menu any more (24/2.1)")
    }

    @Test fun theDailyThingsAreAtTheTopOfSettingsWithNoPageBetween() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        assertTrue(settings.indexOf("EveryDayRows(vm)") in 0 until settings.indexOf("PrefRow("), "Every day is the first section, before any row that opens a page")
        assertTrue("EveryDayRows(vm)" in settings && "PhoneCopyRows(vm)" in settings, "the list and the phone-copy actions are drawn on Settings itself")
        assertTrue("\"Essentials\"" !in settings && "vm.open(\"essentials\"" !in allCode, "no Essentials page between (24/3.1)")
        val controls = code("SettingControls.kt")
        val default = Regex("""val DEFAULT = listOf\(([^)]*)\)""").find(controls)!!.groupValues[1].split(',').map { it.trim().trim('"') }
        for (daily in listOf("active-mode", "reach-me", "offload-first", "run-on-phone", "keep-recordings", "delete-recordings")) assertTrue(daily in default, "$daily is under Every day by default")
        assertTrue("jarvis_essentials" in controls && "\"ids\"" in controls, "24/3.1 the stored list kept its file and key, so a saved list survives")
    }

    @Test fun everyTopLevelRowSaysInOneLineWhatIsBehindIt() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        val rows = Regex("""PrefRow\("([^"]+)",\s*([^,]+),""").findAll(settings).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()
        assertTrue(rows.size >= 8, "the page rows were read: $rows")
        assertEquals(emptyList(), rows.filter { it.second.startsWith("onClick") || it.second == "null" }.map { it.first }, "every row has a description")
        val titles = rows.map { it.first }
        assertEquals(
            listOf(
                "Sync", "Connector", "Skill", "Automation", "Google accounts", "Memory", "Voice", "Proactive", "Limits", "Google Home Automation", "API keys", "Models", "Permissions",
                "Languages", "Appearance", "Persona plugins", "Stage", "Privacy", "Help", "Advanced", "Usage", "Logs", "Phone copy snapshot", "Run setup again", "Custom model entry",
            ),
            titles, "76/4.3 every Settings screen is a single clear noun, in the seven groups",
        )
        val groups = Regex("""title\(SettingsGroup\.([A-Z_]+)\)""").findAll(settings).map { it.groupValues[1] }.toList()
        assertEquals(listOf("GEMINI_MEMORY", "COACHING_VOICE", "MODELS_KEYS", "PERMISSIONS_PHONE", "LOOK_LANGUAGE", "PRIVACY_DATA", "HELP_ADVANCED"), groups, "the seven groups, in this order")
        val fold = titles.dropWhile { it != "Advanced" }.drop(1)
        assertEquals(com.kbhatiya999.jarvis.core.presenter.SettingsGroup.ADVANCED_ENTRIES, fold, "the Advanced fold holds exactly the advanced entries")
        val groupTitles = com.kbhatiya999.jarvis.core.presenter.SettingsGroup.entries.map { it.label }
        assertTrue((titles + groupTitles).none { '&' in it }, "zero '&' in Settings group or row labels")
        assertTrue("if (advancedOpen)" in settings && "rememberSaveable { mutableStateOf(false) }" in settings.substringBefore("Group(title(SettingsGroup.HELP_ADVANCED))") + settings.substringAfter("var advancedOpen"), "the Advanced fold starts collapsed")
    }

    @Test fun developerAndDiagnosticItemsAreUnderAdvancedNotAtTheTop() {
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        for (technical in listOf("Self-check", "Model calls", "Models and ranking", "Free tiers")) assertTrue("\"$technical\"" !in settings, "$technical is not a top-level row")
        val fold = settings.substringAfter("if (advancedOpen)")
        for (technical in listOf("Usage", "Logs", "Run setup again", "Phone copy snapshot", "Custom model entry")) assertTrue("\"$technical\"" in fold && "\"$technical\"" !in settings.substringBefore("if (advancedOpen)"), "$technical is inside the collapsed Advanced fold")
        val advanced = body(code("SettingsScreen.kt"), "AdvancedScreen")
        for (technical in listOf("Self-check", "Logs", "Run setup again")) assertTrue("\"$technical\"" in advanced, "$technical is under Diagnostics")
        val models = body(code("ModelsScreen.kt"), "ModelsScreen")
        for (usage in listOf("Allowed models", "Free tiers", "Usage", "API keys")) assertTrue("\"$usage\"" in models, "$usage is under Models")
    }

    @Test fun theConnectorSkillAndHelperLiveWithGeminiAndNotInAccounts() {
        assertTrue(!AppSources.file("GeminiAppScreen.kt").exists(), "redundant GeminiAppScreen wrapper removed")
        val settings = body(code("SettingsScreen.kt"), "SettingsScreen")
        assertTrue("\"gemini-connector\"" in settings && "\"gemini-skill\"" in settings && "\"gemini-automation\"" in settings, "Connector, Skill, and Automation sit directly in Settings")
        val automation = body(code("GeminiAutomationScreen.kt"), "GeminiAutomationScreen")
        assertTrue("\"Jarvis accessibility\"" in automation && "SettingRow(\"gemini-fill\", vm)" in automation, "GeminiAutomationScreen holds Jarvis accessibility and automation toggles")
        val tab = code("GeminiTabScreen.kt")
        assertTrue("accessibility" in tab && "openAccessibilitySettings(" in tab && "startGeminiTest()" in tab, "Sync holds Reconnect + accessibility button + Test connection")
        assertTrue("Talk in Gemini" !in tab && "talkInGemini" !in tab && "micInGemini" !in tab, "Talk in Gemini removed from Sync")
        val accounts = code("AccountsScreen.kt")
        assertTrue("KeysTab(vm)" in accounts && "GoogleUsersBlock" !in accounts && "GeminiAppStatusRows" !in accounts && "memory-login" !in accounts && "free-tiers" !in accounts, "API keys stays strictly KeysTab")
    }

    @Test fun everyScreenCanBeReachedAndEveryLinkLeadsToAScreen() {
        val main = code("MainActivity.kt")
        val routes = Regex("""vm\.screen == "([a-z-]+)"""").findAll(main.substringAfter("keyScreen -> KeyScreen(vm)").substringBefore("else -> ChatScreen(vm)")).map { it.groupValues[1] }.toSet()
        val opened = Regex("""vm\.open\("([a-z-]+)"""").findAll(allCode).map { it.groupValues[1] }.toSet() +
            (if ("vm.openItem(" in allCode) setOf("item") else emptySet())
        val tabs = setOf("now", "review", "para")
        val aliases = setOf("active", "mind", "today", "plan")
        assertEquals(emptySet(), opened - routes, "a link opens a screen that is not routed")
        assertEquals(emptySet(), routes - opened - tabs - aliases, "a screen nothing links to")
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
        for (id in listOf("voice-vocabulary", "inbox-wall")) assertTrue(id in drawn, "24/4.1 and 24/4.2: $id was on no page")
    }

    @Test fun theTalkingPageHoldsHowATalkGoesAndTheSpeakUpPageHoldsWhenJarvisSpeaks() {
        val talking = body(code("JarvisScreen.kt"), "TalkingScreen")
        for (id in listOf("active-mode", "listen-seconds", "interrupt", "chimes", "voice-vocabulary", "wake-mode")) assertTrue("SettingRow(\"$id\"" in talking, "$id is on Talking & voice")
        val speakUp = body(code("JarvisScreen.kt"), "SpeakUpScreen")
        for (id in listOf("reach-me", "speak-calls", "speak-locked", "speak-no-headphones")) assertTrue("SettingRow(\"$id\"" in speakUp, "$id is on Proactive & quiet hours")
        assertTrue("vm.open(\"coaching-limits\"" in speakUp, "Proactive links to Coaching limits")
        val coaching = body(code("JarvisScreen.kt"), "CoachingLimitsScreen")
        for (id in listOf("wait-between-talks", "daily-limit", "ask-hours", "brief-cooldown-today", "suggest-rules", "review-rituals")) assertTrue("SettingRow(\"$id\"" in coaching, "$id is on Coaching limits")
        assertTrue("load-cap-weekday" !in allCode && "load-cap-weekend" !in allCode, "dead load-cap UI rows removed")
        assertTrue("listen-seconds" !in speakUp && "wake-mode" !in speakUp, "the two pages do not repeat each other")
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
