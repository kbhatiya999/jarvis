package com.kbhatiya999.jarvis

import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.Capability
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.living.LivingPhoneData
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 86/1.3 The owner added, moved or cancelled an appointment: set the alarms again from the phone copy. */
internal fun appointmentsChanged() = CalendarAlarms.again()

/**
 * 86/1.3 Exact alarms for appointments and hard deadlines of the next [DAYS] days. Every refresh replans all of them from what was just
 * read, so a change that did not stamp `updated_at` is not lost. Reminders keep their own alarms. The plan is kept on the phone, so it
 * can be set again after a restart and said when it goes off.
 */
object CalendarAlarms {
    const val PREFIX = "cal:"
    private const val DAYS = 14
    private const val STORE = "calendar_alarms"
    private const val META = "calendar_alarms_meta"
    private const val TRACKS_FIRED = "tracks_fired"
    const val CHANNEL = "jarvis_calendar"
    /** A deadline with only a date is kept as the last minute of that day: it is said in the morning instead. */
    private val DATE_ONLY: LocalTime = LocalTime.of(23, 59)
    private val MORNING: LocalTime = LocalTime.of(9, 0)

    private data class Alarm(val id: String, val atMs: Long, val title: String, val text: String, val isPrivate: Boolean)

    /** The application, known once the app or the background tick has refreshed. */
    private var app: Context? = null

    /** One plan at a time, so an older one cannot overwrite a newer one. */
    private val planning = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    internal fun again() {
        app?.let { context -> scope.launch { sync(context) } }
    }

    /** Immediately replan calendar and leave alarms from the local phone copy (works offline and in Payment mode). */
    internal fun replanNow(context: Context) {
        val target = context.applicationContext
        app = target
        scope.launch { sync(target) }
    }

    /** Reads everything upcoming again, then sets the alarms. Never throws. */
    suspend fun refresh(context: Context) {
        app = context.applicationContext
        try {
            val memory = AndroidPlatform.jarvis(context).memory
            memory.refreshWorkingSet()
            memory.refreshHorizonIfStale(force = true)
        } catch (e: Exception) {
            JarvisLog.w("CalendarAlarms", "refresh failed", e)
        }
        sync(context)
    }

    /** Sets alarms from the phone copy and cancels those that are gone. The copy is read on the main thread; the days are worked out off it. */
    private suspend fun sync(context: Context) = planning.withLock {
        try {
            val jarvis = AndroidPlatform.jarvis(context)
            val reads = LivingPhoneData(jarvis)
            val sources = withContext(Dispatchers.Main) {
                if (jarvis.memory.currentWorkingSet() == null) null else reads.calendarSources()
            } ?: return@withLock // nothing read yet: keep what is set
            withContext(Dispatchers.Default) { plan(context, reads, sources) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("CalendarAlarms", "sync failed", e)
        }
    }

    private fun plan(context: Context, reads: LivingPhoneData, sources: LivingPhoneData.CalendarSources) {
        // Replan even in Payment mode so deleted/moved appointments never ring at the old time.
        val zone = ZoneId.systemDefault()
        val now = sources.nowMs
        val wanted = LinkedHashMap<String, Alarm>()
        val leaveWanted = ArrayList<LeaveAlarms.Entry>()
        val useLeaveAlarms = com.kbhatiya999.jarvis.living.FirstPiece.on(context)
        val jarvis = AndroidPlatform.jarvis(context)
        val clock = jarvis.agent.clock
        val catById = runCatching { jarvis.memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
        for (i in 0..DAYS) {
            val day = reads.expandCalendar(sources, RoutineSchedule.Day.ofEpochDay(sources.today.epochDay + i))
            for (a in day.appointments) {
                val decision = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(a.id, catById, now, a.title)
                if (!decision.show) continue
                val lead = ((a.startMin - (a.leaveMin ?: a.startMin)).coerceAtLeast(0)) * 60_000L
                val at = a.occurrenceStartMs - lead
                if (!ItemMomentGate.check(a.title, a.occurrenceStartMs, clock, now, isBill = a.isBill, isFuturePendingAlarm = at > now, isAppointment = true).allowSpeechAndContext) continue
                val time = Instant.ofEpochMilli(a.occurrenceStartMs).atZone(zone).toLocalTime()
                val baseText = if (a.isBill) "Bill due at %02d:%02d".format(time.hour, time.minute) else "Appointment at %02d:%02d".format(time.hour, time.minute)
                val text = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.withContext(baseText, decision)
                val sensitive = a.isBill || PrivacyPolicy.isSensitive(a.visibility, a.title, text)
                // 145/40.54 Behind First piece, appointments with a leave time hand over to LeaveAlarms (never both).
                if (useLeaveAlarms && a.leaveMin != null && lead > 0L) {
                    val entry = LeaveAlarms.entryFor(a.id, at, a.occurrenceStartMs, a.title, a.isBill, sensitive)
                    leaveWanted.add(entry.copy(text = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.withContext(entry.text, decision)))
                } else {
                    add(wanted, Alarm("$PREFIX${a.id}:$at", at, a.title, text, sensitive), now)
                }
            }
            for (d in day.hardDeadlines) {
                val decision = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(d.id, catById, now, d.title)
                if (!decision.show) continue
                val due = Instant.ofEpochMilli(d.occurrenceDueMs).atZone(zone)
                val at = if (due.toLocalTime() >= DATE_ONLY) due.toLocalDate().atTime(MORNING).atZone(zone).toInstant().toEpochMilli() else d.occurrenceDueMs
                if (!ItemMomentGate.check(d.title, d.occurrenceDueMs, clock, now, isFirm = d.hard, isBill = catById[d.id]?.isBill == true, isFuturePendingAlarm = at > now).allowSpeechAndContext) continue
                val text = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.withContext("Hard deadline today", decision)
                val sensitive = PrivacyPolicy.isSensitive(d.visibility, d.title, text)
                add(wanted, Alarm("$PREFIX${d.id}:$at", at, d.title, text, sensitive), now)
            }
        }
        LeaveAlarms.plan(context, if (useLeaveAlarms) leaveWanted else emptyList())
        reportMissed(context, Agent.LATE_GRACE_MS)
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val scheduler = AlarmScheduler(context)
        // 144/1.1 an entry whose time just passed may still be on its way: it stays until it fires or counts as missed
        val gone = store.all.filter { (id, v) -> id !in wanted && (atOf(v) ?: 0L) > System.currentTimeMillis() }.keys
        gone.forEach(scheduler::cancel)
        val edit = store.edit()
        gone.forEach { edit.remove(it) }
        for (a in wanted.values) {
            scheduler.schedule(a.id, a.atMs, "")
            val safeTitle = a.title.replace('\n', ' ')
            edit.putString(a.id, "${a.atMs}\n${a.text}\n$safeTitle\n${if (a.isPrivate) "1" else "0"}")
            // 145/40.117 Unknown-author memory items inside quiet hours ask silently earlier in the day.
            if (VoiceSnapshot.isQuietHourAt(context, a.atMs)) {
                QuietHoursApprovals.scheduleOrWarnNow(
                    context = context,
                    itemId = itemIdOf(a.id) ?: a.id,
                    atMs = a.atMs,
                    title = safeTitle,
                    isPrivate = a.isPrivate,
                )
            }
        }
        edit.apply()
    }

    private fun add(into: MutableMap<String, Alarm>, a: Alarm, now: Long) {
        if (a.atMs > now) into[a.id] = a
    }

    /** An alarm went off: show it on the calendar's own channel, so it can be made louder or quieter by itself. */
    fun fire(context: Context, id: String) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        val saved = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(id, null) ?: return
        val parts = saved.split('\n', limit = 4)
        if (parts.size < 3) return
        // 145/40.57 Re-check inherited put-off / closed state at ring time (fail-open if catalogue unavailable).
        val itemId = id.removePrefix(PREFIX).substringBeforeLast(':').takeIf { it.isNotBlank() }
        val jarvis = AndroidPlatform.jarvis(context)
        val nowMs = System.currentTimeMillis()
        val catById = runCatching { jarvis.memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
        val decision = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(itemId, catById, nowMs, parts[2])
        if (!decision.show) return
        val atMs = atOf(saved)
        val ce = itemId?.let(catById::get)
        val momentDecision = ItemMomentGate.check(
            title = parts[2],
            dueMs = atMs,
            clock = jarvis.agent.clock,
            nowMs = nowMs,
            isFirm = parts[1].contains("Hard deadline", ignoreCase = true) || ce?.dueKind?.trim()?.lowercase() == "hard",
            isBill = parts[1].contains("bill", ignoreCase = true) || ce?.isBill == true,
            isFuturePendingAlarm = atMs != null && atMs >= nowMs - ItemMomentGate.ON_TIME_GRACE_MS,
            isAppointment = parts[1].contains("Appointment", ignoreCase = true) || (ce != null && "Appointment" in ce.kinds),
        )
        if (!momentDecision.allowSpeechAndContext) {
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(id).apply()
            return
        }
        val body = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.withContext(parts[1], decision)
        val isPrivate = if (parts.size >= 4) parts[3] != "0" else true // private by default for older saved alarms
        val sensitive = PrivacyPolicy.isSensitive(if (isPrivate) "private" else "normal", parts[2], body)
        val nm = context.getSystemService(NotificationManager::class.java)
        atMs?.let { val late = nowMs - it; if (late > 60_000) JarvisLog.w("CalendarAlarms", "$id fired ${late / 60_000} min late") }
        val urgent = com.kbhatiya999.jarvis.domain.FullScreenRule.isUrgent(
            title = parts[2],
            body = parts[1],
            isBillDueToday = parts[1].contains("bill", ignoreCase = true),
            isAppointmentToLeaveFor = parts[1].contains("leave", ignoreCase = true),
        )
        val nearlyUp = atMs != null && (atMs - System.currentTimeMillis()) <= 5 * 60_000L
        val busy = FanExtras.busyForAlert(context)
        // 145/40.117 Inside quiet hours, unknown-author memory items stay silent unless the person tapped "Ring it".
        val quietApproved = atMs != null && QuietHoursApprovals.isApproved(context, itemId ?: id, atMs)
        val quietSilentOnly = com.kbhatiya999.jarvis.domain.QuietHoursRule.memoryAlarmDelivery(
            inQuietHours = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis()),
            approved = quietApproved,
        ) == com.kbhatiya999.jarvis.domain.QuietHoursRule.MemoryAlarmDelivery.SILENT_ONLY
        val targetChannel = if (quietSilentOnly) Notices.QUIET else CHANNEL
        if (quietSilentOnly) Notices.ensureQuiet(nm) else channel(nm)
        val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(parts[2])
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
        if (quietSilentOnly) {
            builder.setPriority(NotificationCompat.PRIORITY_LOW)
                .setSound(null)
                .setVibrate(null)
        } else if (urgent && !busy) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVibrate(longArrayOf(0, 220, 120, 220))
            if (nearlyUp) {
                builder.setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM))
            }
        }
        val notifId = id.hashCode()
        val actions = ReminderActions.build(context, itemIdOf(id), notifId)
        LockScreenNotifications.apply(context, builder, targetChannel, sensitive, actions = actions)
        // T114/T119 the rule is asked now, when the view is about to show
        val kind = if (urgent) com.kbhatiya999.jarvis.domain.FullScreenRule.Kind.URGENT else com.kbhatiya999.jarvis.domain.FullScreenRule.Kind.DUE
        val full = !quietSilentOnly && !busy && FanExtras.whyPlain(context, kind, sensitive) == null
        val locked = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true ||
            context.getSystemService(android.os.PowerManager::class.java)?.isInteractive != true
        if (full && locked && (android.os.Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent())) {
            val screen = FullScreenPersonaAlertActivity.due(context, parts[2], body, sensitive, itemIdOf(id), notifId)
            builder.setFullScreenIntent(PendingIntent.getActivity(context, notifId, screen, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT), true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
        }
        nm.notify(notifId, builder.build())
        if (!quietSilentOnly && !busy) ReminderCard.show(context, parts[2], body, itemIdOf(id), notifId, sensitive, full && !locked, urgent = urgent, userSetReminder = quietApproved) // 112/1.1
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(id).apply() // 144/1.1 said: not missed
    }

    fun channel(nm: NotificationManager) =
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Appointments and deadlines", NotificationManager.IMPORTANCE_HIGH))

    internal fun itemIdOf(alarmId: String): String? =
        if (alarmId.startsWith(PREFIX)) alarmId.removePrefix(PREFIX).substringBeforeLast(':').takeIf { it.isNotBlank() } else null

    private fun atOf(saved: Any?): Long? = (saved as? String)?.substringBefore('\n')?.toLongOrNull()

    /** 144/1.1 Saved alarms more than [graceMs] past that never fired (phone off, Payment mode): say so once. */
    fun reportMissed(context: Context, graceMs: Long) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // held: reported when the mode ends
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val meta = context.getSharedPreferences(META, Context.MODE_PRIVATE)
        // Before this version a fired alarm stayed saved, so the first pass drops the past ones without a word.
        val trusted = meta.getBoolean(TRACKS_FIRED, false)
        val limit = System.currentTimeMillis() - graceMs
        val nowMs = System.currentTimeMillis()
        val jarvis = runCatching { AndroidPlatform.jarvis(context) }.getOrNull()
        val catById = runCatching { jarvis?.memory?.livingCatalogue()?.associateBy { it.id } }.getOrDefault(emptyMap())
        val edit = store.edit()
        for ((id, v) in store.all) {
            val at = atOf(v) ?: continue
            if (at > limit) continue
            val parts = (v as String).split('\n', limit = 4)
            if (trusted && parts.size >= 3) {
                val itemId = itemIdOf(id)
                val ce = itemId?.let(catById::get)
                val allowMissed = jarvis == null || ItemMomentGate.check(
                    title = parts[2],
                    dueMs = at,
                    clock = jarvis.agent.clock,
                    nowMs = nowMs,
                    isFirm = parts[1].contains("Hard deadline", ignoreCase = true) || ce?.dueKind?.trim()?.lowercase() == "hard",
                    isBill = parts[1].contains("bill", ignoreCase = true) || ce?.isBill == true,
                    isAppointment = parts[1].contains("Appointment", ignoreCase = true) || (ce != null && "Appointment" in ce.kinds),
                ).allowSpeechAndContext
                if (allowMissed) {
                    val isPrivate = if (parts.size >= 4) parts[3] != "0" else true
                    MissedReminders.show(context, id, parts[2], at, isPrivate = isPrivate, itemId = itemId)
                }
            }
            edit.remove(id)
        }
        edit.apply()
        if (!trusted) meta.edit().putBoolean(TRACKS_FIRED, true).apply()
    }

    /** After a restart or a clock change Android has dropped the alarms: set the saved ones again. */
    fun rearm(context: Context) {
        reportMissed(context, Agent.LATE_GRACE_MS) // 144/1.1
        val scheduler = AlarmScheduler(context)
        // one that is only a little late is set too, and so fires at once; in Payment mode [fire] leaves it saved
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).all.forEach { (id, v) ->
            val at = atOf(v) ?: return@forEach
            if (at > System.currentTimeMillis() - Agent.LATE_GRACE_MS) scheduler.schedule(id, at, "")
        }
    }
}
