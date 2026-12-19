package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * Gemini automation (route: `gemini-automation`): experimental Gemini helper (Accessibility),
 * memory write boundary, hand-off routing rules, and optional auto-fill/reply switches.
 */
@Composable
fun GeminiAutomationScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    vm.jarvis.memory.settings.live()
    // 72/1.3, 72/1.9 Observe live accessibility state including Pending and StuckOn.
    val a11yUi = rememberA11yUi()
    val helperOn = a11yUi !is A11yUi.Off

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
                    when (a11yUi) {
                        is A11yUi.Pending -> "Turning off…"
                        A11yUi.StuckOn -> "Still on · Try again"
                        else -> "Pause Jarvis accessibility before opening banking or payment apps"
                    },
                    last = true,
                ) {
                    when (a11yUi) {
                        is A11yUi.Pending -> AppButton("Turning off…", ButtonKind.Secondary, enabled = false, compact = true) {}
                        A11yUi.StuckOn -> AppButton("Try again", ButtonKind.Secondary, compact = true) {
                            GeminiAccountWatcher.disable(context)
                        }
                        else -> AppButton("Turn off", ButtonKind.Secondary, compact = true) {
                            GeminiAccountWatcher.disable(context)
                        }
                    }
                }
            }
            GroupNote("Works in both the Gemini Android app and Chrome web. A Gemini UI update can change selectors.")
            SettingRow("gemini-fill", vm)
            SettingRow("gemini-read-reply", vm)
            SettingRow("gemini-skills-ui", vm, last = true)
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
