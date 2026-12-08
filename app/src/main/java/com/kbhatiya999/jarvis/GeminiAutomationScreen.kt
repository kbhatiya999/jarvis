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

    Page("Automation", onBack = { vm.closeScreen() }) {
        Group("Memory rules") {
            SettingRow("inbox-wall", vm)
            SettingRow("offload-first", vm)
            SettingRow("gemini-in-browser", vm)
            SettingRow("changes-ready", vm)
            SettingRow("gemini-basics-morning", vm)
            SettingRow("handover-batch-size", vm, last = true)
        }
        Group("Typing into Gemini for me (experimental)") {
            PrefRow(
                "Jarvis accessibility",
                if (helperOn) "On: active mode app wake, types into Gemini (app or Chrome Gemini page), reads answers, and shows a status-bar indicator"
                else "Off: turn it on in Accessibility settings for Active mode app wake and Gemini automation",
                last = !helperOn,
            ) {
                AppButton(if (helperOn) "Manage" else "Turn on", ButtonKind.Open, compact = helperOn) { openAccessibilitySettings(context) }
            }
            if (helperOn) {
                PrefRow(
                    "Turn off accessibility fast",
                    "Pause Jarvis accessibility before opening banking or payment apps",
                    last = true,
                ) {
                    AppButton("Turn off", ButtonKind.Secondary, compact = true) {
                        GeminiAccountWatcher.disable(context)
                        helperOn = false
                    }
                }
            }
            GroupNote("Works in both the Gemini Android app and Chrome web. A Gemini UI update can change selectors.")
            SettingRow("gemini-fill", vm)
            SettingRow("gemini-read-reply", vm, last = true)
        }
        Group("Gemini app only (experimental)") {
            GroupNote("Gemini app only: requires \"Open Gemini in the browser\" Off and the Gemini Android app installed.")
            SettingRow("gemini-switch-account", vm)
            SettingRow("gemini-speak-for-me", vm)
            SettingRow("gemini-send-unreadable", vm, last = true)
        }
        Block("Good to know") { GeminiOwnMemoryNote() }
    }
}
