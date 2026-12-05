package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable

/**
 * API keys (screen `accounts`): strictly provider API keys (Google accounts live on GoogleAccountScreen).
 */
@Composable
fun AccountsScreen(vm: JarvisViewModel) {
    Page("API keys", onBack = { vm.closeScreen() }) {
        KeysTab(vm)
    }
}
