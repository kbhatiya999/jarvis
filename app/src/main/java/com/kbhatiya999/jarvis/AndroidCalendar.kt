package com.kbhatiya999.jarvis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.Presence

/**
 * 30/4.1 The meeting signal: the events of the phone's own calendar that cover now, read only and on the phone (the instances table; nothing is written, nothing leaves the phone, no account is asked for). It
 * exists only when the person turned the signal on (`MemorySettings.meetingSignal`) and granted the optional `READ_CALENDAR` permission; without either there are no events and no meeting. Which events count
 * as a meeting is [Presence.inMeeting]: timed, busy, not declined.
 */
object AndroidCalendar {
    fun permitted(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** The events that overlap [now], or an empty list when the permission is missing or the calendar cannot be read. */
    fun eventsAt(context: Context, now: Long): List<Presence.CalendarEvent> {
        if (!permitted(context)) return emptyList()
        return try {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, now); android.content.ContentUris.appendId(it, now + 1) }.build()
            val projection = arrayOf(
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.AVAILABILITY, CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            )
            buildList {
                context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        add(
                            Presence.CalendarEvent(
                                startMs = c.getLong(0), endMs = c.getLong(1), allDay = c.getInt(2) == 1,
                                busy = c.getInt(3) == CalendarContract.Instances.AVAILABILITY_BUSY,
                                declined = c.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                            ),
                        )
                    }
                }
            }
        } catch (e: Exception) {
            JarvisLog.w("Proactive", "the calendar could not be read: ${e.message}")
            emptyList()
        }
    }
}
