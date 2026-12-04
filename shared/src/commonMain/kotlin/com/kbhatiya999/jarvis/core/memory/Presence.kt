package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.HourRange

/**
 * 30/4.1 The free signals about the person, as pure rules the platform feeds with raw facts. The platform reads the phone (screen, charger, alarm clock, UI mode, audio devices, the calendar) and
 * these decide what the facts mean; nothing here touches a device and nothing leaves the phone. The result goes into [Senses] and from there into [SpeakPolicy.State], where [SpeakPolicy.ladder] reads it.
 *
 * - [asleep]: the screen has been off for [ASLEEP_AFTER_MS], the phone is charging and the hour is in the night window ([HourRange.NIGHT]). The next alarm clock is carried with it ([Senses.nextAlarmMs])
 *   so a reason can say "until the alarm at 06:30".
 * - [batteryLow]: below [BATTERY_LOW_PERCENT] and not charging.
 * - [inMeeting]: a busy, timed, not-declined event of the on-device calendar covers now ([CalendarEvent]); with the calendar off there is none and the signal does not exist.
 * - [looksLikeCar]: a connected audio device whose name says it is a car (the platform's Bluetooth class needs a permission the app does not ask for, so the name is what a free read can see).
 * - Bedtime mode is not a signal: an app cannot read it. On Pixel it turns on Do Not Disturb, which the phone already reads and which already holds a talk ([Senses.whyNot]).
 */
object Presence {
    /** The screen off this long, on the charger, in the night: the person is asleep. */
    const val ASLEEP_AFTER_MS = 20 * 60_000L
    const val BATTERY_LOW_PERCENT = 15

    fun asleep(screenOffForMs: Long?, charging: Boolean, hour: Int): Boolean =
        screenOffForMs != null && screenOffForMs >= ASLEEP_AFTER_MS && charging && HourRange.NIGHT.contains(hour)

    fun batteryLow(percent: Int, charging: Boolean): Boolean = !charging && percent in 0 until BATTERY_LOW_PERCENT

    /** One event of the on-device calendar, as the instances query gives it: [busy] is availability busy (not free or tentative), [declined] the person's own answer. */
    data class CalendarEvent(val startMs: Long, val endMs: Long, val allDay: Boolean = false, val busy: Boolean = true, val declined: Boolean = false)

    /** True when a timed event the person is busy for covers [now]. An all-day event, a free one and a declined one are not a meeting. */
    fun inMeeting(events: List<CalendarEvent>, now: Long): Boolean = events.any { !it.allDay && it.busy && !it.declined && now >= it.startMs && now < it.endMs }

    private val CAR_WORDS = listOf("car", "auto", "carplay", "android auto", "honda", "toyota", "ford", "bmw", "audi", "mazda", "hyundai", "kia", "tata", "mahindra", "suzuki", "volvo", "skoda", "vw", "mercedes")

    /** True when an audio device name reads as a car's hands-free ("My Car", "Honda HandsFreeLink"). A guess from the name, on purpose cautious about short words. */
    fun looksLikeCar(deviceName: String?): Boolean {
        val n = deviceName?.lowercase()?.trim().orEmpty()
        if (n.isEmpty()) return false
        val words = n.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return CAR_WORDS.any { w -> if (' ' in w) w in n else w in words }
    }

    /** "asleep until the alarm at 06:30" or "asleep", for a reason line. */
    fun asleepWords(nextAlarmMs: Long?, now: Long, describe: (Long) -> String): String =
        if (nextAlarmMs != null && nextAlarmMs > now) "asleep until the alarm ${describe(nextAlarmMs)}" else "asleep"
}
