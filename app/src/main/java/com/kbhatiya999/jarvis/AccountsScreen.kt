package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable

/**
 * Accounts & API keys (screen `accounts`): strictly Google users and provider API keys.
 */
@Composable
fun AccountsScreen(vm: JarvisViewModel) {
    Page("Accounts & API keys", onBack = { vm.closeScreen() }) {
        GoogleUsersBlock(vm)
        KeysTab(vm)
    }
}
