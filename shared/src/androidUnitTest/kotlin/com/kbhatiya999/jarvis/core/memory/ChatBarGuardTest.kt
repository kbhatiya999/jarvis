package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The chat's top bar holds what is used often as icons next to the three dots: search, active mode (blue while on) and quiet (zzz, amber while Jarvis holds back). The three dots hold what is
 * rarely needed, so none of those three is an item in them again.
 */
class ChatBarGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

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
        assertTrue("if (quiet) IconTone.Amber" in kit && "if (open) IconTone.Blue" in kit, "lit only while it is on")
        assertTrue("IconTone.Green -> Ui.Ok" in kit && "IconTone.Red -> Ui.Bad" in kit, "10/5.4: active is solid green, hyper is solid red")
        assertTrue("ListenMode.ACTIVE -> IconTone.Green" in kit && "ListenMode.HYPER -> IconTone.Red" in kit && "ListenMode.OFF -> IconTone.Plain" in kit, "three modes, three colours")
        assertTrue("OffPersonIcon" in kit && "HyperPersonIcon" in kit && "ActivePersonIcon" in kit, "three different icons")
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

    /** 22/5 & Step 8.4: the chat screen shows one thread, watched on its own, without Activity/Setup/Memory chips crowding it. */
    @Test fun theChatScreenWatchesOnlyTheOpenThreadAndHasChatsAndNewChat() {
        val chat = code("ChatScreen.kt")
        assertTrue("conversation.messages" !in chat, "22/5.3: no screen reads the whole old conversation")
        assertTrue("chats.messagesOf(" in chat && "foldChat(messages)" in chat, "only the open thread is watched and folded")
        for (part in listOf("NewChatIconButton", "TAB_CHATS", "ChatsList(", "ThreadKindIcon(", "confirmDelete", "SettingsGearButton(")) assertTrue(part in chat, "$part is in the chat screen")
        assertTrue("SearchPane(" in chat && "threadOfHit(" in code("SearchPane.kt"), "83/1.1 the search page is its own file")
        assertTrue("\"Chats\"" in chat, "the tabs")
        for (gone in listOf("TAB_PEOPLE", "PeoplePane", "TAB_ACTIVITY", "SetupStrip(", "MemoryChip(", "JournalAskCard(")) assertTrue(gone !in chat, "Step 8.4 removed $gone from Chat")
        assertTrue("Clear all Jarvis chats" in code("SettingsScreen.kt"), "22/5.5: the settings row")
    }
}
