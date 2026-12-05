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
        // Strictly accounts, keys, free tiers, and model ranking.
        GoogleUsersBlock(vm)
        KeysTab(vm)
        Group("Free tiers and models") {
            PrefRow("Free tiers", "What each free model has left on each account, now and today", onClick = { vm.open("free-tiers", "accounts") })
            PrefRow("Models and ranking", modelsSummary(settings), onClick = { vm.open("models", "accounts") }, last = true)
        }
    }
}
