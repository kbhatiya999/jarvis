package com.kbhatiya999.jarvis.core

/** 104/1.1 + 104/1.2 What Jarvis cannot work without, in the order the "Finish setup" page asks for it: the permissions, then the Google side of "Hey Google, hey Jarvis". */
object SetupGate {
    enum class Need(val title: String, val why: String) {
        MICROPHONE("Microphone", "Lets you talk to Jarvis and use voice wake"),
        NOTIFICATIONS("Notifications", "Shows alerts when Jarvis reaches out or runs Active mode"),
        NOTIFICATION_ACCESS("Notification access", "Lets the \"${RoutineTrigger.spoken()}\" routine wake Jarvis; without it the routine does nothing"),
        ACCESSIBILITY("Accessibility", "Active mode app wake, the Gemini helper and the status indicator"),
        BATTERY("Battery unrestricted", "Keeps Active mode and the wake listeners running in the background"),
        GOOGLE_ASSISTANT("Gemini or Google Assistant", "\"Hey Google\" is answered by one of them; without it nothing starts the wake"),
        GOOGLE_HOME("Google Home app", "The wake routine is made in Google Home"),
        GEMINI_HOME_LINK("Gemini connected to Google Home", "Gemini must be allowed to control your Google Home, or \"Hey Google\" cannot run the routine. Jarvis cannot read this setting: turn it on in Gemini, then tap Done here"),
        HEY_GOOGLE_ROUTINE("\"${RoutineTrigger.spoken()}\" routine", "Not seen working yet: make the routine in Google Home, say the phrase or press its play button, and Jarvis ticks this itself when it wakes"),
    }

    /** What the phone says right now (the app fills it in). */
    data class Facts(
        val microphone: Boolean, val notifications: Boolean, val notificationAccess: Boolean, val accessibility: Boolean, val battery: Boolean,
        val assistantApp: Boolean, val homeApp: Boolean, val geminiHomeConfirmed: Boolean, val routineWoke: Boolean,
    )

    /** What is off; empty means the page is not shown. [enabled] is the flag (`MemorySettings.setupGate`). */
    fun missing(enabled: Boolean, f: Facts): List<Need> {
        if (!enabled) return emptyList()
        return buildList {
            if (!f.microphone) add(Need.MICROPHONE)
            if (!f.notifications) add(Need.NOTIFICATIONS)
            if (!f.notificationAccess) add(Need.NOTIFICATION_ACCESS)
            if (!f.accessibility) add(Need.ACCESSIBILITY)
            if (!f.battery) add(Need.BATTERY)
            if (!f.assistantApp) add(Need.GOOGLE_ASSISTANT)
            if (!f.homeApp) add(Need.GOOGLE_HOME)
            if (!f.geminiHomeConfirmed) add(Need.GEMINI_HOME_LINK)
            if (!f.routineWoke) add(Need.HEY_GOOGLE_ROUTINE)
        }
    }

    /** 107/1.2 Features and the setup needs each one requires; the speech model is not a [Need] yet. */
    enum class Feature(val title: String, val needs: Set<Need>) {
        ACTIVE_MODE("Active mode (wake word)", setOf(Need.MICROPHONE, Need.NOTIFICATIONS)),
        HYPER_MODE("Hyper mode", setOf(Need.MICROPHONE, Need.NOTIFICATIONS, Need.BATTERY)),
        PROACTIVE("Proactive talks and nudges", setOf(Need.NOTIFICATIONS)),
        HANDOFFS("Background talks and hand-offs to Gemini", setOf(Need.ACCESSIBILITY)),
        ROUTINE_WAKE("\"${RoutineTrigger.spoken()}\" wake", setOf(Need.NOTIFICATION_ACCESS, Need.GOOGLE_ASSISTANT, Need.GOOGLE_HOME)),
    }

    /** Missing needs for [feature] in [Need] declaration order, ignoring the setup-gate flag; empty means ready. */
    fun gate(feature: Feature, f: Facts): List<Need> = missing(enabled = true, f).filter { it in feature.needs }

    /** Missing needs for every [Feature], for restoring several features at once. */
    fun gateAll(f: Facts): Map<Feature, List<Need>> = Feature.entries.associateWith { gate(it, f) }

    /** First missing need for [feature] in [Need] declaration order, or null when ready. */
    fun next(feature: Feature, f: Facts): Need? = gate(feature, f).firstOrNull()
}
