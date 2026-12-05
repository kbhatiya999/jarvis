package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Gemini automation (route: `gemini-automation`): experimental Gemini helper (Accessibility),
 * memory write boundary, hand-off routing rules, and optional auto-fill/reply switches.
 */
@Composable
fun GeminiAutomationScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    vm.jarvis.memory.settings.live()
    var helperOn by remember { mutableStateOf(GeminiAccountWatcher.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        helperOn = GeminiAccountWatcher.isEnabled(context)
        onPauseOrDispose {}
    }

    Page("Gemini automation", onBack = { vm.closeScreen() }) {
        Group("Memory & hand-off rules") {
            SettingRow("inbox-wall", vm)
            SettingRow("offload-first", vm)
            SettingRow("gemini-in-browser", vm)
            SettingRow("changes-ready", vm)
            SettingRow("gemini-basics-morning", vm, last = true)
        }
        Group("Typing into Gemini for me (experimental)") {
            PrefRow(
                "Gemini helper",
                if (helperOn) "On: types into Gemini (the app, or Chrome on the Gemini page only), switches to Task, starts Live, checks the account and reads the answer"
                else "Off: turn it on in Accessibility settings to let Jarvis type in Gemini",
            ) {
                AppButton(if (helperOn) "Manage" else "Turn on", ButtonKind.Open) { openAccessibilitySettings(context) }
            }
            GroupNote("Typing into Gemini and reading its answer are experimental: Jarvis taps and reads the page, a Gemini update can break it, and it says what it did.")
            SettingRow("gemini-fill", vm)
            SettingRow("gemini-read-reply", vm)
            SettingRow("gemini-speak-for-me", vm)
            SettingRow("gemini-switch-account", vm)
            SettingRow("gemini-send-unreadable", vm, last = true)
        }
        Block("Good to know") { GeminiOwnMemoryNote() }
    }
}
