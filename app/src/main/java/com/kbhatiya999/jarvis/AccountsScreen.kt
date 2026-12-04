package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable

/**
 * 24/4.4 "Accounts & free tiers": the connector, skill and their test moved to Memory & Gemini (one place; this page links to it), and the free tiers sit beside the keys they belong to. Before that,
 * 11/2.2: everything Jarvis signs in to, in one place: the Google users (and which one Gemini opens as), the Gemini app's connector, skill and account check, the model keys, the memory login
 * and your Jarvis address. Reached from Settings, from the three dots in the chat, and from the Accounts row of Essentials. It only gathers editors that already existed; what is stored did not move.
 */
@Composable
fun AccountsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    Page("Accounts & free tiers", onBack = { vm.closeScreen() }) {
        // 37/2.7 where Jarvis signs in, in blocks: Google (the users, then the Gemini helper), the model keys with their free tiers, the memory login, your Jarvis. Keys stay on this phone, encrypted.
        GoogleUsersBlock(vm)
        GeminiAppStatusRows(vm)
        KeysTab(vm)
        Group("Free tiers and memory") {
            PrefRow("Free tiers", "What each free model has left on each account, now and today", onClick = { vm.open("free-tiers", "accounts") })
            PrefRow("Memory (Neo4j Aura)", memorySummary(settings), onClick = { vm.open("memory-login", "accounts") }, last = true) { MemoryChip(settings) }
        }
        JarvisIdentityBlock(vm)
    }
}
