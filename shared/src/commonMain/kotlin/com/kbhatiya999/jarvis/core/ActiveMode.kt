package com.kbhatiya999.jarvis.core

/**
 * Active mode rules shared by both phones: on/off, cooldown, quiet hours and when Jarvis last spoke up.
 * The trigger differs (Android: Accessibility sees the app open; iPhone: a Shortcuts automation runs the
 * check-in), and each platform adds its own "bad moment" checks (calls, silent mode, ...) before [allowed].
 */
class ActiveMode internal constructor(private val jarvis: Jarvis) {
    private val store = jarvis.platform.store("jarvis_active")

    /** 120/1.1 (G2) Pure state separated out of [ActiveMode]; shares the same `jarvis_active` store and keys. */
    val state = com.kbhatiya999.jarvis.core.memory.ActiveStateStore(store)

    /** Android: the background service is on (starts enabled by default). iPhone: check-ins from Shortcuts are allowed. */
    var enabled: Boolean
        get() = store.get(ENABLED) != "false"
        set(v) = store.set(ENABLED, v.toString())

    /** 12/2.1 "Wait between talks": the one gap Jarvis keeps between two times it speaks up unasked (app opens and its own wake-ups alike), in seconds. 0 = none, which is the default. */
    private var cooldownSecondsTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var cooldownSeconds: Int
        get() = cooldownSecondsTest ?: (MergedChoices.pace(store).cooldownSeconds)
        set(v) { cooldownSecondsTest = v }

    /** 110/1.2 How much Jarvis may start on its own: one choice (Rarely, Sometimes, Often) in place of five numbers. */
    var pace: SettingsMerged.Pace
        get() = MergedChoices.pace(store)
        set(v) = MergedChoices.setPace(store, v)

    /** 110/1.2 Where Jarvis may speak aloud: one choice in place of three switches. A call always waits. */
    var speakAloud: SettingsMerged.SpeakAloud
        get() = MergedChoices.speakAloud(store)
        set(v) = MergedChoices.setSpeakAloud(store, v)

    /**
     * Jarvis stays silent in [quietRanges] while this is on. 30/5.1 On by default (23:00 to 07:00): it was off from 12/2.1, on the owner's choice, and the owner approved turning it back on as part of the day's
     * rhythm; [resetRhythmOnce] does it once for an install that had switched it off. A timer the person set is never held by it.
     */
    var quietHours: Boolean
        get() = store.get(QUIET) != "false"
        set(v) = store.set(QUIET, v.toString())

    /**
     * The stretches of the day Jarvis stays silent in while [quietHours] is on: any number of them (a night, a nap, a working block). Until
     * the person chooses, one range, 11 pm to 7 am, which is what quiet hours were before they could be changed. An empty list means nothing is quiet.
     */
    var quietRanges: List<HourRange>
        get() = HourRange.parse(store.get(QUIET_RANGES)) ?: listOf(HourRange.NIGHT)
        set(v) = store.set(QUIET_RANGES, HourRange.format(v.filterNot { it.isEmpty }.distinct()))

    /**
     * Jarvis may speak up while a call is on (a phone call or a voice chat holding the audio). On by default: a call is not a reason to stay
     * silent unless the person says so. Ringing and Do Not Disturb are separate and still hold it back.
     */
    private var speakOnCallsTest: Boolean? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var speakOnCalls: Boolean
        get() = speakOnCallsTest ?: (false)
        set(v) { speakOnCallsTest = v }

    /** 145/40.137 Coach speaks first: reads due reminders aloud (even locked) and listens offline for an answer. On by default. */
    var coachSpeaksFirst: Boolean
        get() = store.get(COACH_SPEAKS_FIRST) != "false"
        set(v) = store.set(COACH_SPEAKS_FIRST, v.toString())

    /** Seconds Jarvis waits for an answer once it has finished speaking, in every talk (Android). Fixed to [DEFAULT_LISTEN]. */
    val listenSeconds: Int get() = DEFAULT_LISTEN

    /** Jarvis may speak aloud on the phone's speaker. Off: aloud only with headphones, else a notification. */
    private var speakWithoutHeadphonesTest: Boolean? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var speakWithoutHeadphones: Boolean
        get() = speakWithoutHeadphonesTest ?: (speakAloud.speaker)
        set(v) { speakWithoutHeadphonesTest = v }

    /** When a talk is about a private thing: [PRIVATE_HEADPHONES] (aloud only with headphones), [PRIVATE_ALWAYS] or [PRIVATE_NEVER] (a notification that does not show it). */
    var privateAloud: String
        get() = store.get(PRIVATE_ALOUD)?.takeIf { it in PRIVATE_MODES } ?: PRIVATE_HEADPHONES
        set(v) = store.set(PRIVATE_ALOUD, v.takeIf { it in PRIVATE_MODES } ?: PRIVATE_HEADPHONES)

    /** What a talk that cannot be spoken now becomes: [CANNOT_NOTIFY] a notification, [CANNOT_WAIT] tried again for a good moment, [CANNOT_DROP] nothing. */
    var ifCannotSpeak: String
        get() = store.get(IF_CANNOT)?.takeIf { it in CANNOT_MODES } ?: CANNOT_NOTIFY
        set(v) = store.set(IF_CANNOT, v.takeIf { it in CANNOT_MODES } ?: CANNOT_NOTIFY)

    /** The first look after quiet hours is a morning plan. */
    var morningPlan: Boolean
        get() = store.get(MORNING) != "false"
        set(v) = store.set(MORNING, v.toString())

    /** The evening wrap, a look back at the day, at [eveningHour]:[eveningMinute] (the day's sort time). 30/5.1 On by default; [resetRhythmOnce] turns it on once for an install that had it off. */
    var eveningLookBack: Boolean
        get() = store.get(EVENING) != "false"
        set(v) = store.set(EVENING, v.toString())

    /** 110/1.2 The evening wrap is derived from "My day": [SettingsMerged.EVENING_BEFORE_QUIET] hours before the quiet stretch starts (20:00 with the usual 23:00). */
    private var eveningHourTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var eveningHour: Int
        get() = eveningHourTest ?: (MergedChoices.quiet(store).let { if (it.isEmpty) 20 else SettingsMerged.eveningHour(it) })
        set(v) { eveningHourTest = v }

    /** 30/4.3 The minute of the evening wrap and of the sort time: 30 until the person picks an hour (so 20:30), 0 for an hour already picked before minutes existed. */
    private var eveningMinuteTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var eveningMinute: Int
        get() = eveningMinuteTest ?: (0)
        set(v) { eveningMinuteTest = v }

    /** Messages from other Jarvises are said aloud (and answered) on the lock screen too (Android). */
    private var speakWhenLockedTest: Boolean? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var speakWhenLocked: Boolean
        get() = speakWhenLockedTest ?: (speakAloud.whenLocked)
        set(v) { speakWhenLockedTest = v }

    /**
     * What may cut Jarvis off while it speaks: fixed to [INTERRUPT_NAME] (saying "Jarvis"; today's default). Never switched off, so the person can always stop it.
     */
    val interruptMode: String get() = INTERRUPT_NAME

    /** Any talking cuts Jarvis off (the Live session's own interruption). */
    val interruptible: Boolean get() = interruptMode == INTERRUPT_ANY

    /**
     * Android: when the phone listens (offline) for "Jarvis ...". [WAKE_ALWAYS]: all the time, so "Jarvis wake up"
     * works anywhere. [WAKE_CONVERSATION]: only while Jarvis is talking with you ("Jarvis power down", "Jarvis" to
     * cut it off); you start it with "Hey Google, open Jarvis Talk", Talk or the tile. [WAKE_OFF]: never.
     */
    var wakeMode: String
        get() = store.get(WAKE_MODE)?.takeIf { it in WAKE_MODES }
            ?: if (store.get(WAKE) == "true") WAKE_ALWAYS else WAKE_CONVERSATION // 0.8.x had an on/off switch
        set(v) = store.set(WAKE_MODE, v.takeIf { it in WAKE_MODES } ?: WAKE_CONVERSATION)

    /**
     * 10/5.1 Hyper mode: the phone listens for "Jarvis" all the time, even on the lock screen, with no Google routine in between, and never rests (no battery, Battery Saver or quiet-hour rests; the
     * checks for speaking out loud stay). Costs battery and keeps the microphone in use, so it is a separate, visible state from active mode.
     */
    var hyper: Boolean
        get() = store.get(HYPER) == "true"
        set(v) = store.set(HYPER, v.toString())

    /** The offline "Jarvis" listener runs all the time: in hyper mode, or when voice commands are set to always. */
    val listensAlways: Boolean get() = hyper || wakeMode == WAKE_ALWAYS

    /**
     * 11/1.1: whether hearing the name while idle should wake Jarvis. It must follow the same rule that keeps the listener running ([listensAlways]); it once checked only the voice-command setting, so in hyper
     * mode the name was heard and ignored. Not twice within [NAME_WAKE_GAP_MS], so a voice on the TV does not start talk after talk.
     */
    fun wakesOnName(nowMs: Long, lastWakeMs: Long, sessionOpen: Boolean): Boolean =
        listensAlways && !sessionOpen && nowMs - lastWakeMs > NAME_WAKE_GAP_MS

    /** Why [wakesOnName] said no, for the log (so a name that is heard and ignored never hides). */
    fun nameIgnoredReason(nowMs: Long, lastWakeMs: Long, sessionOpen: Boolean): String? = when {
        wakesOnName(nowMs, lastWakeMs, sessionOpen) -> null
        sessionOpen -> "a conversation is already going"
        !listensAlways -> "voice commands are set to only while talking, and hyper is off"
        else -> "less than ${NAME_WAKE_GAP_MS / 1000} seconds since the last wake"
    }

    /** The phone stops listening for "Jarvis" in quiet hours (unless charging), to save battery. No longer shown: it follows the quiet hours. */
    var wakePauseAtNight: Boolean
        get() = store.get(WAKE_NIGHT) != "false"
        set(v) = store.set(WAKE_NIGHT, v.toString())

    /** Voice commands rest below this battery percentage (unless charging). 0 = never. */
    var wakeMinBattery: Int
        get() = store.get(WAKE_MIN_BATTERY)?.toIntOrNull() ?: DEFAULT_WAKE_MIN_BATTERY
        set(v) = store.set(WAKE_MIN_BATTERY, v.coerceIn(0, 100).toString())

    /**
     * Why voice commands should rest right now to save battery, or null to listen. Charging always listens
     * (it costs nothing then).
     */
    fun wakePauseReason(hour: Int, batteryPercent: Int, charging: Boolean, batterySaver: Boolean): String? = when {
        hyper -> null
        charging -> null
        batterySaver -> "Battery Saver is on"
        wakeMinBattery > 0 && batteryPercent in 0 until wakeMinBattery -> "battery below $wakeMinBattery%"
        wakePauseAtNight && isQuietHour(hour) -> "quiet hours"
        else -> null
    }

    /** A rising chime when Jarvis wakes, two beeps when it already was, a falling one when it stops listening. Fixed on. */
    val chimes: Boolean get() = true

    var lastPromptAt: Long
        get() = state.lastPromptAt
        set(v) { state.lastPromptAt = v }

    /** True once settings exist here (Android uses this to copy its older settings over once). */
    val hasSettings: Boolean get() = store.get(COOLDOWN) != null

    /**
     * 12/2.2 Reset everyone: once per install, every speaking limit goes to none (quiet hours off, no wait; the daily limit is reset by the memory's own settings, see
     * `MemorySettings.resetLimitsOnce`). Returns true when it ran, so the screen can say so. Later choices are the person's and stay.
     */
    fun resetLimitsOnce(): Boolean {
        if (store.get(LIMITS_RESET) == LIMITS_RESET_VERSION) return false
        store.set(LIMITS_RESET, LIMITS_RESET_VERSION) // 110/1.2 the limits are now one choice (Pace) and are not reset to none any more
        return false
    }

    /**
     * 30/5.1 The day's rhythm, once per install: quiet hours on (the ranges the person has stay; none means 23:00 to 07:00) and the evening wrap on at the sort time. It runs after [resetLimitsOnce] (which
     * switched quiet hours off) and overrides a switch the person turned off since: the owner approved it on 2026-12-02. Returns true when it ran. Later choices stay.
     */
    fun resetRhythmOnce(): Boolean {
        if (store.get(RHYTHM) == RHYTHM_VERSION) return false
        quietHours = true
        eveningLookBack = true
        store.set(RHYTHM, RHYTHM_VERSION)
        return true
    }

    fun isQuietHour(hour: Int) = quietHours && HourRange.anyContains(quietRanges, hour)

    /** The shared rules, given the local hour (0-23). */
    fun allowed(hour: Int, ignoreCooldown: Boolean = false): Boolean {
        if (jarvis.apiKey.value == null) return false
        if (isQuietHour(hour)) return false
        return ignoreCooldown || jarvis.platform.nowMillis() - lastPromptAt >= cooldownSeconds * 1000L
    }

    fun markSpoke() {
        lastPromptAt = jarvis.platform.nowMillis()
    }

    /**
     * The session instructions for "the user just opened [appName]", including messages waiting to be said
     * (they count as said once taken). [canListen] is false on iPhone, where Jarvis can't hear a reply.
     */
    fun appOpenedPrompt(appName: String, time: String, canListen: Boolean = true): String =
        Prompts.proactive(appName, time, jarvis.inbox.takePending(), canListen)

    companion object {
        /** Sent right after connecting so Jarvis starts talking. Not stored in memory. */
        fun cue(appName: String) = "(The user has just opened $appName. Speak up now.)"

        const val DEFAULT_COOLDOWN = 0
        const val DEFAULT_LISTEN = 20
        const val PRIVATE_HEADPHONES = "headphones"
        const val PRIVATE_ALWAYS = "always"
        const val PRIVATE_NEVER = "never"
        private val PRIVATE_MODES = setOf(PRIVATE_HEADPHONES, PRIVATE_ALWAYS, PRIVATE_NEVER)
        const val CANNOT_NOTIFY = "notify"
        const val CANNOT_WAIT = "wait"
        const val CANNOT_DROP = "drop"
        private val CANNOT_MODES = setOf(CANNOT_NOTIFY, CANNOT_WAIT, CANNOT_DROP)
        private const val SPEAKER_OK = "speaker_ok"
        private const val PRIVATE_ALOUD = "private_aloud"
        private const val IF_CANNOT = "if_cannot"
        private const val MORNING = "morning_plan"
        private const val EVENING = "evening_lookback"
        private const val EVENING_HOUR = "evening_hour"
        private const val EVENING_MINUTE = "evening_minute"
        private const val RHYTHM = "rhythm_reset"
        private const val RHYTHM_VERSION = "1"
        const val INTERRUPT_NAME = "name"
        const val INTERRUPT_ANY = "any"
        const val INTERRUPT_NEVER = "never"
        const val DEFAULT_WAKE_MIN_BATTERY = 20
        const val WAKE_ALWAYS = "always"
        const val WAKE_CONVERSATION = "conversation"
        const val WAKE_OFF = "off"
        private val WAKE_MODES = setOf(WAKE_ALWAYS, WAKE_CONVERSATION, WAKE_OFF)
        private const val WAKE_MODE = "wake_mode"
        private const val WAKE_NIGHT = "wake_pause_night"
        private const val HYPER = "hyper"
        const val NAME_WAKE_GAP_MS = 10_000L
        private const val WAKE_MIN_BATTERY = "wake_min_battery"
        private const val WAKE = "wake_enabled"
        private const val LOCKED = "speak_when_locked"
        private const val ENABLED = "enabled"
        private const val COOLDOWN = "cooldown_seconds"
        private const val QUIET = "quiet_hours"
        private const val LIMITS_RESET = "limits_reset"
        private const val LIMITS_RESET_VERSION = "1"
        private const val QUIET_RANGES = "quiet_ranges"
        private const val SPEAK_ON_CALLS = "speak_on_calls"
        private const val COACH_SPEAKS_FIRST = "coach_speaks_first"
        private const val LAST = "last_prompt_at"
    }
}

/** 10/5.1: what the microphone is doing for Jarvis: nothing, active mode, or hyper mode (listening for the name all the time). */
enum class ListenMode {
    OFF, ACTIVE, HYPER;

    /** What one tap on the mode icon does: off, then active, then hyper, then off again. */
    fun next(): ListenMode = when (this) { OFF -> ACTIVE; ACTIVE -> HYPER; HYPER -> OFF }

    companion object {
        /** [running]: active mode is on and its service is up. Hyper only counts while it is. */
        fun of(running: Boolean, hyper: Boolean): ListenMode = when { !running -> OFF; hyper -> HYPER; else -> ACTIVE }

        /** 15/3.1: a mode as the voice model says it ("off", "active" or "on", "hyper"); null when it is none of them. */
        fun parse(word: String): ListenMode? = when (word.trim().lowercase()) {
            "off", "stop", "none" -> OFF
            "active", "on" -> ACTIVE
            "hyper" -> HYPER
            else -> null
        }
    }
}

/** 15/3.1: what the phone does when the voice model asks for a listening mode. Android sets it up; null from [set] means done, else why not (told to the person). */
interface ListenModeHost {
    fun set(mode: ListenMode): String?
}
