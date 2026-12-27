package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.kbhatiya999.jarvis.core.Capability
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Output
import com.kbhatiya999.jarvis.core.agent.Scheduler
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Android side of the agent framework (core/agent): exact alarms, the phone's time zone, speaking via active mode. */
object AgentAndroid {
    private var armed = false
    private var deferRearm = false

    internal val isArmed get() = armed

    /** Plugs Android in; on the first call in this process also re-arms timers (a force-stop clears alarms). */
    fun attach(context: Context, agent: Agent) {
        val app = context.applicationContext
        agent.clock = PhoneClock
        agent.scheduler = AlarmScheduler(app)
        agent.output = Output { outcome ->
            if (outcome.source == TimedReminders.SOURCE) {
                CoachVoiceRunner.tryHandleDueReminder(app, outcome)
            } else {
                ActiveModeService.speak(outcome) || (outcome.proactive && startTalkFromBackground(app, outcome))
            }
        }
        agent.timedReminders.onMissed = { r ->
            val sensitive = LockScreenNotifications.isItemSensitive(app, r.aboutId, r.text)
            MissedReminders.show(app, TimedReminders.timerId(r.id), r.text, r.at, isPrivate = sensitive, itemId = r.aboutId)
        } // 144/1.1, before rearm
        agent.timedReminders.nextMorningAfter = { lastRingAtMs -> BillFollowUps.nextMorningAfter(app, lastRingAtMs) } // 145/40.130
        agent.timedReminders.onBillFollowUpChanged = { r -> BillFollowUps.syncTimedReminder(app, r) } // 145/40.130
        if (!armed && !deferRearm) {
            armed = true
            agent.rearm()
            BillFollowUps.rearm(app)
        }
    }

    /**
     * 42/1.1 Runs a wake alarm from [WakeWorker] on a cold or warm start without letting [attach]'s initial
     * [Agent.rearm] consume the due wake timer and drop its coroutine [kotlinx.coroutines.Job] before [WakeWorker] can join it.
     */
    internal fun onWakeAlarm(context: Context, id: String): kotlinx.coroutines.Job? {
        val needRearm = !armed
        if (needRearm) deferRearm = true
        val agent = try {
            AndroidPlatform.jarvis(context).agent
        } finally {
            deferRearm = false
        }
        if (AndroidPlatform.denied(Capability.NOTIFY) != null) return null // 115/1.1 blocked by active mode
        return try {
            agent.onAlarm(id)
        } finally {
            if (needRearm && !armed) {
                armed = true
                agent.rearm()
            }
        }
    }
}

/**
 * Jarvis decided to speak up but active mode's service is not running (stopped by the system). Android lets an app start an activity from the
 * background only in a few cases; two apply to Jarvis when the person set them up: it is the default assistant, or its accessibility service
 * (AppWatcher) is on. Then a no-display activity starts the service and the talk. Only with the screen on, never against the lock-screen setting,
 * and never when active mode was turned off. Otherwise false, and the talk is offered as a notification.
 */
private fun startTalkFromBackground(context: Context, o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean {
    if (ActiveModeService.running) return false // it refused for a reason (busy, quiet hours, silent): respect it
    if (!Settings(context).activeEnabled) return false
    val ctx = VoiceSnapshot.of(context, needActive = false)
    val kind = when {
        o.source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE -> com.kbhatiya999.jarvis.core.VoiceKind.TIMED_REMINDER
        o.proactive -> com.kbhatiya999.jarvis.core.VoiceKind.PROACTIVE_TALK
        else -> com.kbhatiya999.jarvis.core.VoiceKind.AGENT_REPLY
    }
    val isPrivate = !o.voiceOk || LockScreenNotifications.isItemSensitive(context, o.aboutId, o.fallbackText)
    val decision = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
        com.kbhatiya999.jarvis.core.VoiceRequest(kind, isPrivate = isPrivate, voiceOk = o.voiceOk, text = o.fallbackText),
        ctx,
    )
    if (!decision.allowed) return false // 116/1.1 ask first, voiceOk, quiet, notifications only
    if (!AppWatcher.isEnabled(context)) return false
    if (!ctx.screenOn) return false
    if (ctx.locked && !ctx.speakWhenLocked) return false
    return try {
        context.startActivity(Intent(context, TalkActivity::class.java).putExtra(TalkActivity.EXTRA_CONTEXT, o.fallbackText).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        com.kbhatiya999.jarvis.core.JarvisLog.i("Agent", "started the talk from the background (${o.source})")
        true
    } catch (e: Exception) {
        com.kbhatiya999.jarvis.core.JarvisLog.w("Agent", "could not start the talk from the background", e)
        false
    }
}

/** The phone's own time zone, so "6 pm" means 6 pm where the user is. */
object PhoneClock : AgentClock {
    private val zone get() = ZoneId.systemDefault()
    private val short = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH)

    override fun now() = System.currentTimeMillis()

    override fun parseLocal(text: String): Long? = try {
        val t = LocalDateTime.parse(text.trim().replace(' ', 'T').let { if (it.length == 16) "$it:00" else it })
        t.atZone(zone).toInstant().toEpochMilli()
    } catch (e: Exception) {
        null
    }

    override fun describe(millis: Long): String = short.format(Instant.ofEpochMilli(millis).atZone(zone)).lowercaseAmPm()

    override fun nowForPrompt(): String = long.format(Instant.ofEpochMilli(now()).atZone(zone)).lowercaseAmPm() + " (${zone.id})"

    override fun hour(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).hour

    override fun localDate(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    override fun dayOfWeek(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).dayOfWeek.value

    override fun zoneName(): String = zone.id

    private fun String.lowercaseAmPm() = replace("AM", "am").replace("PM", "pm")
}

/**
 * Exact alarms (USE_EXACT_ALARM is granted to reminder apps on install; SCHEDULE_EXACT_ALARM on Android 12
 * only). If exact alarms aren't allowed, an inexact one (may be a few minutes late), logged.
 */
class AlarmScheduler(private val context: Context) : Scheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun schedule(id: String, atMillis: Long, payload: String) {
        val pi = intent(id)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        } else {
            JarvisLog.w("Agent", "exact alarms not allowed: $id may fire a few minutes late")
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
        // 145/40.137 Reset voice try count whenever a reminder is scheduled for a new time (including notification "Later"),
        // and keep the coach standby service ready when the app is open.
        if (id.startsWith(TimedReminders.timerId(""))) {
            val rid = id.removePrefix(TimedReminders.timerId(""))
            CoachVoiceRunner.resetTriesIfTimeChanged(context, rid, atMillis)
            if (MainActivity.inForeground) {
                CoachVoiceRunner.ensureStandby(context)
            }
        }
    }

    override fun cancel(id: String) = alarms.cancel(intent(id))

    // The id is in the data URI so each timer has its own PendingIntent (extras don't make them distinct).
    private fun intent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, AgentAlarmReceiver::class.java).setData(Uri.parse("jarvis-alarm:" + Uri.encode(id))),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** An agent alarm went off. */
class AgentAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.schemeSpecificPart ?: return
        // 145/40.117 Earlier-in-the-day silent prompt for memory items scheduled inside quiet hours.
        if (id.startsWith(QuietHoursApprovals.PREFIX_WARN)) { QuietHoursApprovals.fireWarn(context, id); return }
        // 145/40.54 Leave-now alarms ring loudly even in Payment mode so a leave time is never silently held.
        if (id.startsWith(LeaveAlarms.PREFIX)) { LeaveAlarms.fire(context, id, isRetry = false); return }
        if (id.startsWith(LeaveAlarms.RETRY_PREFIX)) { LeaveAlarms.fire(context, id, isRetry = true); return }
        // 145/40.51 Faint dates ring as a fixed, no-model notice even in Payment mode so a date is never silently held.
        if (id.startsWith(FaintAlarms.PREFIX)) { FaintAlarms.fire(context, id); return }
        // W33 + D-139: Coaching pre-nudge / post-ask / keep-until-done repeat / 60 s alarm stop alarms.
        if (id.startsWith(GeminiCoachAlarms.PREFIX_ALARM_STOP)) {
            GeminiCoachAlarms.stopAlarmToQuiet(context, id)
            return
        }
        if (id.startsWith(GeminiCoachAlarms.PREFIX_PRE) ||
            id.startsWith(GeminiCoachAlarms.PREFIX_POST) ||
            id.startsWith(GeminiCoachAlarms.PREFIX_REPEAT)
        ) {
            GeminiCoachAlarms.fire(context, id)
            return
        }
        // 145/40.134 Trial T1: handle before payment-mode notify block so payment holds and stops the service cleanly.
        if (id.startsWith(LockedVoiceTrialRunner.ALARM_PREFIX)) {
            LockedVoiceTrialRunner.onAlarm(context, id)
            return
        }
        // 145/40.137 Slice 1: single allowed later voice retry for an unanswered reminder.
        if (id.startsWith(CoachVoiceRunner.RETRY_ALARM_PREFIX)) {
            CoachVoiceRunner.onRetryAlarm(context, id)
            return
        }
        // 145/40.130 Optional one-time silent next-morning bill follow-up (checks payment/quiet/heavy pause itself).
        if (id.startsWith(BillFollowUps.PREFIX_TIMED) || id.startsWith(BillFollowUps.PREFIX_COACH)) {
            BillFollowUps.fire(context, id)
            return
        }
        if (AndroidPlatform.denied(Capability.NOTIFY) != null) return // 115/1.1 blocked by active mode
        // Wake alarms run on a cold start through WakeWorker (42/1.1 deferRearm), so avoid calling jarvis() here before onWakeAlarm checks payment.
        if (!id.startsWith(com.kbhatiya999.jarvis.core.memory.WakeFeature.PREFIX) && AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        // 86/1.3 an appointment or a hard deadline
        if (id.startsWith(CalendarAlarms.PREFIX)) { CalendarAlarms.fire(context, id); return }
        // A wake-up thinks for many seconds (memory, a model call): it runs as expedited work so the process is kept alive until it is done.
        if (id.startsWith(com.kbhatiya999.jarvis.core.memory.WakeFeature.PREFIX)) { WakeWorker.enqueue(context, id); return }
        val jarvis = AndroidPlatform.jarvis(context)
        jarvis.agent.onAlarm(id)
    }
}

/** Reboot, app update, clock or time-zone change: Android dropped or shifted our alarms, so set them again. */
class AgentRearmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 144/1.1 setting alarms posts nothing, so it happens in Payment mode too: what comes due there is held, not lost
        JarvisLog.i("Agent", "re-arming after ${intent.action?.substringAfterLast('.')}")
        CalendarAlarms.rearm(context)
        QuietHoursApprovals.rearm(context)
        LeaveAlarms.rearm(context)
        FaintAlarms.rearm(context)
        GeminiCoachAlarms.rearm(context)
        PaymentSwitch.rearmTimer(context)
        val trialReason = if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) "app updated" else "phone restarted"
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            LockedVoiceTrialRunner.onBootOrReplace(context, trialReason)
        }
        val wasArmed = AgentAndroid.isArmed
        val agent = AndroidPlatform.jarvis(context).agent
        if (wasArmed) agent.rearm()
        BillFollowUps.rearm(context)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CoachVoiceRunner.onBootOrReplace(context, trialReason)
        } else {
            CoachVoiceRunner.rearmRetries(context)
        }
    }
}
