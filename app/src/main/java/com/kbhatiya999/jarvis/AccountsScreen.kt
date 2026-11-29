package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable

/**
 * 11/2.2: everything Jarvis signs in to, in one place: the Google users (and which one Gemini opens as), the Gemini app's connector, skill and account check, the model keys, the memory login
 * and your Jarvis address. Reached from Settings, from the three dots in the chat, and from the Accounts row of Essentials. It only gathers editors that already existed; what is stored did not move.
 */
@Composable
fun AccountsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    Page("Accounts", onBack = { vm.closeScreen() }) {
        Hint("Where Jarvis signs in: Google, the model keys, your memory and your Jarvis address. Keys stay on this phone, encrypted.")
        SectionLabel("Google and Gemini")
        GoogleUsersBlock(vm)
        GeminiAppStatusRows(vm)
        SectionLabel("Model keys")
        KeysTab(vm)
        SectionLabel("Memory login")
        Group { PrefRow("Memory (Neo4j Aura)", memorySummary(settings), onClick = { vm.open("memory-login", "accounts") }, last = true) { MemoryChip(settings) } }
        SectionLabel("Your Jarvis")
        JarvisIdentityBlock(vm)
    }
}
