package com.kbhatiya999.jarvis.core.memory

/**
 * Pure pre-flight prerequisite evaluator for Voice, Proactive, and Gemini Automation toggles.
 * Every toggle that depends on an Android permission, Accessibility service, 40 MB speech model,
 * or Gemini-side setup checks [evaluate] so nothing silently flips ON into a broken state.
 */
object Preflight {
    enum class Fix(val label: String) {
        MIC("Microphone"),
        NOTIFICATIONS("Notifications"),
        BATTERY("Battery unrestricted"),
        APP_WATCHER("Accessibility — Jarvis active mode"),
        GEMINI_HELPER("Accessibility — Jarvis Gemini helper"),
        ASSISTANT("Default Digital Assistant"),
        SPEECH_MODEL("Offline speech model (40 MB)"),
        ACTIVE_MODE("Active mode service"),
        ENABLE_TYPING("Fill Gemini for me"),
        ENABLE_SEND_OR_SPEAK("Type and send / Speak in Live"),
        DISABLE_SPEAK_FOR_ME("Speak for me in Gemini Live"),
        USE_GEMINI_APP("Use Gemini Android app"),
        GEMINI_APP_INSTALL("Gemini Android app"),
        GOOGLE_EMAIL("Google email"),
        GEMINI_CONNECTOR("Jarvis Memory Connector"),
        GEMINI_SKILL("Jarvis Skill"),
        PROACTIVE("Proactive reach mode"),
    }

    data class Item(
        val fix: Fix,
        val hard: Boolean,
        val detail: String,
    )

    data class Snapshot(
        val micGranted: Boolean,
        val notificationsEnabled: Boolean,
        val batteryUnrestricted: Boolean,
        val appWatcherEnabled: Boolean,
        val geminiHelperEnabled: Boolean,
        val assistantDefault: Boolean,
        val wakeModelReady: Boolean,
        val activeRunning: Boolean,
        val proactiveEnabled: Boolean,
        val handOffInBrowser: Boolean,
        val geminiAppInstalled: Boolean,
        val fillMode: String,
        val speakForMe: Boolean,
        val hasGoogleEmail: Boolean,
        val connectorAdded: Boolean,
        val skillAdded: Boolean,
    )

    enum class Target(val title: String) {
        ACTIVE_MODE("Active mode"),
        HYPER_MODE("Hyper listening"),
        WAKE_CONVERSATION("Wake word while talking"),
        WAKE_ALWAYS("Wake word always"),
        REACH_OUT_LOUD("Speak out loud"),
        REACH_NOTIFICATION("Notify me"),
        PROACTIVE_SUBSETTING("Proactive rule"),
        GEMINI_IN_APP("Use Gemini Android app"),
        GEMINI_FILL("Fill Gemini for me"),
        GEMINI_READ_REPLY("Bring Gemini's answer back"),
        GEMINI_SWITCH_ACCOUNT("Switch Gemini app account (Gemini app only)"),
        GEMINI_SPEAK_FOR_ME("Speak in Gemini Live (Gemini app only)"),
        GEMINI_SEND_UNREADABLE("Send even if account unreadable (Gemini app only)"),
        CHANGES_READY_NOTICE("Changes ready notification"),
    }

    fun evaluate(target: Target, s: Snapshot): List<Item> = buildList {
        when (target) {
            Target.ACTIVE_MODE -> {
                if (!s.micGranted) add(Item(Fix.MIC, hard = true, "Needed so Jarvis can listen to your voice."))
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Needed to keep Active mode running as a foreground service."))
                if (!s.batteryUnrestricted) add(Item(Fix.BATTERY, hard = false, "Recommended so Android doesn't kill Active mode in the background."))
                if (!s.appWatcherEnabled && !s.assistantDefault) {
                    add(Item(Fix.APP_WATCHER, hard = false, "Recommended (or set Default Assistant) to restart voice talks from the background."))
                }
            }

            Target.HYPER_MODE -> {
                if (!s.micGranted) add(Item(Fix.MIC, hard = true, "Needed to listen for \"Jarvis\" and your request."))
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Needed to keep Hyper listening alive in the background."))
                if (!s.wakeModelReady) add(Item(Fix.SPEECH_MODEL, hard = true, "Hyper listening requires downloading the 40 MB offline speech model."))
                if (!s.batteryUnrestricted) add(Item(Fix.BATTERY, hard = false, "Recommended so always-on wake listening isn't stopped by battery optimization."))
                if (!s.appWatcherEnabled && !s.assistantDefault) {
                    add(Item(Fix.APP_WATCHER, hard = false, "Recommended (or set Default Assistant) for background wake reliability."))
                }
            }

            Target.WAKE_CONVERSATION -> {
                if (!s.micGranted) add(Item(Fix.MIC, hard = true, "Needed to hear \"Jarvis\" during talks."))
                if (!s.wakeModelReady) add(Item(Fix.SPEECH_MODEL, hard = true, "Offline \"Jarvis\" wake word requires the 40 MB speech model."))
                if (!s.activeRunning) add(Item(Fix.ACTIVE_MODE, hard = false, "Turn on Active mode so Jarvis runs the wake listener during talks."))
            }

            Target.WAKE_ALWAYS -> {
                if (!s.micGranted) add(Item(Fix.MIC, hard = true, "Needed to hear \"Jarvis\" whenever Active mode is running."))
                if (!s.wakeModelReady) add(Item(Fix.SPEECH_MODEL, hard = true, "Offline \"Jarvis\" wake word requires the 40 MB speech model."))
                if (!s.activeRunning) add(Item(Fix.ACTIVE_MODE, hard = true, "Active mode must be ON for always-on \"Jarvis\" wake listening."))
                if (!s.batteryUnrestricted) add(Item(Fix.BATTERY, hard = false, "Recommended so Android doesn't pause wake listening."))
                if (!s.appWatcherEnabled && !s.assistantDefault) {
                    add(Item(Fix.APP_WATCHER, hard = false, "Recommended (or set Default Assistant) to recover if Android stops the service."))
                }
            }

            Target.REACH_OUT_LOUD -> {
                if (!s.micGranted) add(Item(Fix.MIC, hard = true, "Needed for spoken conversations."))
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Needed for Active mode and fallback notifications."))
                if (!s.batteryUnrestricted) add(Item(Fix.BATTERY, hard = false, "Recommended so Android keeps Active mode alive."))
                if (!s.appWatcherEnabled && !s.assistantDefault) {
                    add(Item(Fix.APP_WATCHER, hard = false, "Recommended (or set Default Assistant) so Jarvis can speak up from the background."))
                }
            }

            Target.REACH_NOTIFICATION -> {
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Allow notifications so Jarvis can alert you."))
            }

            Target.PROACTIVE_SUBSETTING -> {
                if (!s.proactiveEnabled) add(Item(Fix.PROACTIVE, hard = false, "Only runs when Proactive reach mode is set to Out loud or Notification."))
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = false, "Allow notifications so alerts aren't hidden by Android."))
            }

            Target.GEMINI_IN_APP -> {
                if (!s.geminiAppInstalled) add(Item(Fix.GEMINI_APP_INSTALL, hard = true, "Gemini Android app is not installed; hand-offs must stay on Chrome web."))
            }

            Target.GEMINI_FILL -> {
                if (!s.geminiHelperEnabled) add(Item(Fix.GEMINI_HELPER, hard = true, "Turn on \"Jarvis Gemini helper\" in Accessibility to fill Gemini automatically."))
                addGeminiSetupRecommendations(s)
            }

            Target.GEMINI_READ_REPLY -> {
                if (!s.geminiHelperEnabled) add(Item(Fix.GEMINI_HELPER, hard = true, "Turn on \"Jarvis Gemini helper\" in Accessibility to read replies back."))
                if (s.fillMode == "off") add(Item(Fix.ENABLE_TYPING, hard = true, "Set \"Fill Gemini for me\" to Type or Type & send so a message is filled first."))
                if (!s.handOffInBrowser && s.speakForMe) add(Item(Fix.DISABLE_SPEAK_FOR_ME, hard = true, "Turn off \"Speak for me in Gemini Live\" (Gemini Live voice doesn't return text answers)."))
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Allow notifications so Jarvis can notify you when Gemini's answer arrives."))
                addGeminiSetupRecommendations(s)
            }

            Target.GEMINI_SWITCH_ACCOUNT -> {
                if (!s.geminiHelperEnabled) add(Item(Fix.GEMINI_HELPER, hard = true, "Turn on \"Jarvis Gemini helper\" in Accessibility."))
                if (s.handOffInBrowser) add(Item(Fix.USE_GEMINI_APP, hard = true, "Gemini app only: turn off \"Open Gemini in the browser\" to target the Gemini app."))
                if (!s.geminiAppInstalled) add(Item(Fix.GEMINI_APP_INSTALL, hard = true, "Gemini Android app is not installed on this phone."))
                if (!s.hasGoogleEmail) add(Item(Fix.GOOGLE_EMAIL, hard = true, "Set your Google email so Jarvis knows which account to switch to."))
                if (s.fillMode == "off" && !s.speakForMe) add(Item(Fix.ENABLE_TYPING, hard = true, "Enable typing or Gemini Live speaking so automation runs on open."))
                addGeminiSetupRecommendations(s, skipEmail = true)
            }

            Target.GEMINI_SPEAK_FOR_ME -> {
                if (!s.geminiHelperEnabled) add(Item(Fix.GEMINI_HELPER, hard = true, "Turn on \"Jarvis Gemini helper\" in Accessibility."))
                if (s.handOffInBrowser) add(Item(Fix.USE_GEMINI_APP, hard = true, "Gemini app only: turn off \"Open Gemini in the browser\" to start Gemini Live in the app."))
                if (!s.geminiAppInstalled) add(Item(Fix.GEMINI_APP_INSTALL, hard = true, "Gemini Android app is not installed on this phone."))
                addGeminiSetupRecommendations(s)
            }

            Target.GEMINI_SEND_UNREADABLE -> {
                if (!s.geminiHelperEnabled) add(Item(Fix.GEMINI_HELPER, hard = true, "Turn on \"Jarvis Gemini helper\" in Accessibility."))
                if (s.handOffInBrowser) add(Item(Fix.USE_GEMINI_APP, hard = true, "Gemini app only: turn off \"Open Gemini in the browser\" to apply this to the Gemini app."))
                if (!s.geminiAppInstalled) add(Item(Fix.GEMINI_APP_INSTALL, hard = true, "Gemini Android app is not installed on this phone."))
                if (s.fillMode != "send" && !s.speakForMe) {
                    add(Item(Fix.ENABLE_SEND_OR_SPEAK, hard = true, "Only applies when \"Type and send\" or \"Speak for me in Gemini Live\" is active."))
                }
                addGeminiSetupRecommendations(s)
            }

            Target.CHANGES_READY_NOTICE -> {
                if (!s.notificationsEnabled) add(Item(Fix.NOTIFICATIONS, hard = true, "Allow notifications so Jarvis can post the daily changes notice."))
            }
        }
    }

    fun hardMissing(target: Target, s: Snapshot): List<Item> = evaluate(target, s).filter { it.hard }

    fun softMissing(target: Target, s: Snapshot): List<Item> = evaluate(target, s).filterNot { it.hard }

    private fun MutableList<Item>.addGeminiSetupRecommendations(s: Snapshot, skipEmail: Boolean = false) {
        if (!skipEmail && !s.hasGoogleEmail) add(Item(Fix.GOOGLE_EMAIL, hard = false, "Recommended: set your Google email for account verification."))
        if (!s.connectorAdded) add(Item(Fix.GEMINI_CONNECTOR, hard = false, "Recommended: finish Connector setup in Gemini so hand-offs can read/write memory."))
        if (!s.skillAdded) add(Item(Fix.GEMINI_SKILL, hard = false, "Recommended: finish Skill setup in Gemini so hand-offs run @jarvis."))
    }
}
