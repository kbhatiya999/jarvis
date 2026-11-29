package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The chat's top bar holds what is used often as icons next to the three dots: search, active mode (blue while on) and quiet (zzz, amber while Jarvis holds back). The three dots hold what is
 * rarely needed, so none of those three is an item in them again.
 */
class ChatBarGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun theThreeDotsDoNotHoldSearchActiveModeOrQuietAnyMore() {
        val chat = code("ChatScreen.kt")
        for (gone in listOf("\"Search messages\"", "\"Close search\"", "\"Active mode: \"", "\"Quiet for 1 hour\"", "\"Quiet this evening\"", "\"Quiet until tomorrow morning\""))
            assertTrue(gone !in chat, "$gone is an icon in the bar, not a menu item")
        for (icon in listOf("SearchIconButton(", "ActiveIconButton(", "QuietIconButton(")) assertTrue(icon in chat, "$icon is in the bar")
    }

    @Test fun theIconsAreOneKitPieceAndQuietIsAmberWhileActiveIsBlue() {
        val kit = code("UiKit.kt")
        assertTrue("fun IconAction(" in kit && "fun QuietIconButton(" in kit && "fun ActiveIconButton(" in kit && "fun SearchIconButton(" in kit)
        assertTrue("IconTone.Amber -> Ui.WarnBg" in kit && "IconTone.Amber -> Ui.Warn" in kit, "a quiet is amber")
        assertTrue("IconTone.Blue -> Ui.Accent" in kit, "active mode is blue")
        assertTrue("if (quiet) IconTone.Amber" in kit && "if (on) IconTone.Blue" in kit, "lit only while it is on")
    }

    @Test fun thereIsNoYouHandleItYourselfAndEverythingOnThisPhoneIsOnlyUnderLockInSettings() {
        for (file in listOf("ChatScreen.kt", "SettingControls.kt", "JarvisViewModel.kt")) {
            val c = code(file)
            for (gone in listOf("You handle it", "you handle it yourself", "handleHere", "Gemini first again", "runHere(")) assertTrue(gone !in c, "$file still has \"$gone\"")
        }
        assertTrue("Everything on this phone" !in code("ChatScreen.kt"), "the three dots no longer switch it on")
        val controls = code("SettingControls.kt")
        assertTrue("CodeDialog(" in controls && "settings.unlockPower(" in controls && "locked" in controls, "the switch asks for the code")
    }
}
