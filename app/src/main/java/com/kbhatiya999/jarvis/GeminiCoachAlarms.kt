package com.kbhatiya999.jarvis

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.Presence
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan

/**
 * W33 + W44 + W46 + W55 + W56 (D-139, 145/40.98–40.99): Exact alarms for single reminders on plans
 * and items kept on this phone or from Gemini, with three person-chosen levels:
 * - [KeptPlan.ReminderLevel.ONCE] (default): one pop-up, buzz and sound on [PLAN_CHANNEL], then stays
 *   until Done / Stop reminder / swiped.
 * - [KeptPlan.ReminderLevel.KEEP_UNTIL_DONE]: actions Done, Later (30 min), Stop reminder;
 *   if ignored, at most two more buzzes (~10 and ~30 min after initial fire, always at least 10 min
 *   apart even after reboot) via [PREFIX_REPEAT], then quiet. Repeats persist in `CoachItem`.
 * - [KeptPlan.ReminderLevel.MUST_NOT_MISS]: full-screen alarm via [FullScreenPersonaAlertActivity.planAlarm]
 *   with Done, Later (30 min), Stop reminder; rings at most ~1 minute from [PlanAlarmService] paired with
 *   a second exact alarm [PREFIX_ALARM_STOP] at +60 s, then stays as a silent notification on [Notices.QUIET].
 *   Late alarms after reboot drop to a pop-up ([PLAN_CHANNEL]), never full screen.
 *   Falls back to [PLAN_CHANNEL] pop-up if full-screen intent is not allowed.
 *
 * Safety:
 * - Never rings loud or full-screen during a phone call ([CallPath.otherCall]), car mode/driving
 *   (`UI_MODE_TYPE_CAR` or [Presence.looksLikeCar]), or Do Not Disturb (`currentInterruptionFilter`).
 *   Posts the quiet notification ([Notices.QUIET]) with a plain reason instead; [PLAN_ALARM_CHANNEL]
 *   has no sound and never bypasses Do Not Disturb.
 * - Opening the app from the notification stops any ringing alarm.
 * - Payment-mode, quiet-hours, silence, and containment rules stay strictly deferred.
 * - Lock screen never shows plan words ([GeminiTalk.lockScreenPreview] + `VISIBILITY_PRIVATE`).
 * - Zero model calls.
 */
object GeminiCoachAlarms {
    const val PREFIX_PRE = "gcoach:pre:"
    const val PREFIX_POST = "gcoach:post:"
    const val PREFIX_REPEAT = "gcoach:repeat:"
    const val PREFIX_ALARM_STOP = "gcoach:astop:"
    const val CHANNEL = "jarvis_gemini_coach"
    const val PLAN_CHANNEL = "jarvis_plan_reminders"
    const val PLAN_ALARM_CHANNEL = "jarvis_plan_alarms"
    const val PLAN_GROUP = "jarvis_plan_reminders"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.GCOACH_YES"
    const val ACTION_NOT_YET = "com.kbhatiya999.jarvis.action.GCOACH_NOT_YET"
    const val ACTION_DONE = "com.kbhatiya999.jarvis.action.GCOACH_DONE"
    const val ACTION_LATER = "com.kbhatiya999.jarvis.action.GCOACH_LATER"
    const val ACTION_STOP = "com.kbhatiya999.jarvis.action.GCOACH_STOP"
    const val ACTION_SWIPE = "com.kbhatiya999.jarvis.action.GCOACH_SWIPE"
    const val ACTION_OPEN_PLAN = "com.kbhatiya999.jarvis.action.GCOACH_OPEN"
    const val EXTRA_ITEM_ID = "gcoach_id"

    private const val PAYMENT_RETRY_MS = 15 * 60_000L

    /** Android 14+ requires user grant for full-screen intents unless the app is a clock/dialer. */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.canUseFullScreenIntent()
    }

    /** Opens the system setting for full-screen alarms ONLY when the person taps the button. */
    fun openFullScreenIntentSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(SystemSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                .setData(Uri.parse("package:${context.packageName}"))
        } else {
            Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    /** Reads call, car/driving, Do Not Disturb, Payment mode, silence, and quiet-hours state. */
    fun readEnvironment(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        contained: Boolean = false,
    ): KeptPlan.RingEnvironment {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        val inCall = audio != null && (CallPath.otherCall(audio) || audio.mode == AudioManager.MODE_RINGTONE)
        val carUi = app.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        val carLink = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Presence.looksLikeCar(it.productName?.toString())
        } == true
        // Strict DND check: any interruption filter above INTERRUPTION_FILTER_ALL (Priority=2, None=3, Alarms=4)
        // suppresses loud/full-screen ringing so the alarm stream never slips through Do Not Disturb.
        val doNotDisturb = nm == null || nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        return KeptPlan.RingEnvironment(
            paymentMode = AndroidPlatform.paymentOn(app),
            silenced = QuietMode.on(app),
            quietHours = VoiceSnapshot.isQuietHourAt(app, nowMs),
            inCall = inCall,
            carMode = carUi || carLink,
            doNotDisturb = doNotDisturb,
            contained = contained,
        )
    }

    /** Arms pending coaching/plan alarms (including persisted Keep-until-done repeats). Returns an honest warning/error string, or null if OK. */
    fun arm(context: Context, item: GeminiTalk.CoachItem, lateAfterReboot: Boolean = false): String? {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
            ?: return "Alarm service is unavailable on this phone."
        val nm = app.getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        cancel(app, item.id, cancelNotification = false)
        if (item.remindersUndone || item.answer != null || item.needsConfirm) return null
        val due = item.dueMs ?: return null
        val isPlan = isPlanReminder(app, item)
        val fullAllowed = canUseFullScreenIntent(app)
        val useAlarmChannel = isPlan && item.level == KeptPlan.ReminderLevel.MUST_NOT_MISS && fullAllowed
        val channelId = when {
            useAlarmChannel -> PLAN_ALARM_CHANNEL
            isPlan -> PLAN_CHANNEL
            else -> CHANNEL
        }
        val preAt = item.preNudgeAtMs
        val hasPendingPre = !item.preNudgeSent && !item.preNudgeDismissed && preAt != null
        val hasPendingRepeat = isPlan && item.preNudgeSent && KeptPlan.hasScheduledRepeat(
            level = item.level,
            pendingRepeatAtMs = item.pendingRepeatAtMs,
            repeatCount = item.repeatCount,
            remindersUndone = item.remindersUndone,
            preNudgeDismissed = item.preNudgeDismissed,
            answer = item.answer,
        )
        if (nm != null && (hasPendingPre || hasPendingRepeat)) {
            when {
                useAlarmChannel -> ensurePlanAlarmChannel(nm)
                isPlan -> ensurePlanChannel(nm)
                else -> ensureFollowUpChannel(nm)
            }
        }

        val notifWarning = when {
            nm == null || !nm.areNotificationsEnabled() ->
                "Notifications are off — reminder is scheduled but cannot alert you until allowed."
            nm.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE ->
                when {
                    useAlarmChannel -> "Ring like an alarm notifications are muted — reminder cannot alert you."
                    isPlan -> "\"Reminders\" notifications are muted — reminder cannot alert you."
                    else -> "Project follow-up notifications are muted — reminder cannot alert you."
                }
            else -> null
        }

        var scheduleError: String? = null
        if (hasPendingPre && preAt != null) {
            if (preAt > now) {
                val safePre = VoiceSnapshot.nextQuietEndMs(app, preAt)
                if (safePre < due || preAt >= due) {
                    val res = scheduleOne(app, alarms, PREFIX_PRE + item.id, safePre)
                    if (res != null) scheduleError = res
                } else {
                    scheduleError = "Did not schedule: quiet hours moved it past the date."
                }
            } else {
                val label = PhoneFaint.formatDateLabel(preAt)
                if (lateAfterReboot && now - preAt < GeminiTalk.UNDATED_OFFER_MS) {
                    val paymentOn = AndroidPlatform.paymentOn(app)
                    val silenced = QuietMode.on(app)
                    val quietHours = VoiceSnapshot.isQuietHourAt(app, now)
                    if (paymentOn || silenced || quietHours) {
                        val retryAt = deferralRetryMs(app, now, paymentOn, silenced)
                        val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                        val inWindow = safeRetry < due || (preAt >= due && safeRetry - preAt < GeminiTalk.UNDATED_OFFER_MS)
                        if (inWindow) {
                            val res = scheduleOne(app, alarms, PREFIX_PRE + item.id, safeRetry)
                            if (res != null) scheduleError = res
                        } else {
                            scheduleError = "Did not ring: $label."
                        }
                    } else {
                        // Post the late reminder once as a pop-up (never full screen).
                        fire(app, PREFIX_PRE + item.id, isLate = true)
                        return notifWarning
                    }
                } else {
                    scheduleError = "Did not ring: $label."
                }
            }
        } else if (hasPendingRepeat) {
            // D-139: Re-arm persisted Keep-until-done repeat after reboot, update, or clock change.
            val repeatAt = item.pendingRepeatAtMs
            val repeatBase = item.repeatBaseMs ?: repeatAt ?: now
            if (repeatAt != null) {
                if (repeatAt > now) {
                    val safeRepeat = VoiceSnapshot.nextQuietEndMs(app, repeatAt)
                    val res = scheduleOne(app, alarms, PREFIX_REPEAT + item.id, safeRepeat)
                    if (res != null) scheduleError = res
                    if (safeRepeat != repeatAt) {
                        GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(pendingRepeatAtMs = safeRepeat) }
                    }
                } else if (lateAfterReboot && now - repeatBase < GeminiTalk.UNDATED_OFFER_MS) {
                    val paymentOn = AndroidPlatform.paymentOn(app)
                    val silenced = QuietMode.on(app)
                    val quietHours = VoiceSnapshot.isQuietHourAt(app, now)
                    if (paymentOn || silenced || quietHours) {
                        val retryAt = deferralRetryMs(app, now, paymentOn, silenced)
                        val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                        val res = scheduleOne(app, alarms, PREFIX_REPEAT + item.id, safeRetry)
                        if (res != null) scheduleError = res
                        GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(pendingRepeatAtMs = safeRetry) }
                    } else {
                        fire(app, PREFIX_REPEAT + item.id, isLate = true)
                        return notifWarning
                    }
                } else {
                    GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(pendingRepeatAtMs = null) }
                }
            }
        }
        // W44: At most ONE chosen reminder per thing — never arm PREFIX_POST.

        val finalError = scheduleError ?: notifWarning
        if (item.armError != finalError) {
            GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(armError = finalError) }
        }
        return finalError
    }

    /** Cancels pending alarms (initial, post, repeat, and +60 s stop) and stops [PlanAlarmService] for [itemId]. */
    fun cancel(context: Context, itemId: String, cancelNotification: Boolean = false) {
        val app = context.applicationContext
        PlanAlarmService.stopSilent(app, itemId)
        val alarms = app.getSystemService(AlarmManager::class.java)
        if (alarms != null) {
            alarms.cancel(alarmIntent(app, PREFIX_PRE + itemId))
            alarms.cancel(alarmIntent(app, PREFIX_POST + itemId))
            alarms.cancel(alarmIntent(app, PREFIX_REPEAT + itemId))
            alarms.cancel(alarmIntent(app, PREFIX_ALARM_STOP + itemId))
        }
        if (cancelNotification) {
            app.getSystemService(NotificationManager::class.java)?.cancel(notifIdOf(itemId))
        }
    }

    /** Cancels pending Keep-until-done repeats and stops any active alarm service for [itemId]. */
    fun cancelRepeats(context: Context, itemId: String) {
        val app = context.applicationContext
        PlanAlarmService.stopSilent(app, itemId)
        val alarms = app.getSystemService(AlarmManager::class.java)
        alarms?.cancel(alarmIntent(app, PREFIX_REPEAT + itemId))
        alarms?.cancel(alarmIntent(app, PREFIX_ALARM_STOP + itemId))
    }

    internal fun cancelAlarmStop(context: Context, itemId: String) {
        val app = context.applicationContext
        app.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(app, PREFIX_ALARM_STOP + itemId))
    }

    /** Re-arms pending coaching/plan alarms (and Keep-until-done repeats) after reboot, app update, or clock change. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        runCatching {
            GeminiTalkStore.coachItems(app).forEach { arm(app, it, lateAfterReboot = true) }
        }.onFailure {
            JarvisLog.w("GeminiCoachAlarms", "rearm failed", it)
        }
    }

    /** Called from [MainActivity] when a plan reminder notification is tapped: stops ringing without completing the plan. */
    fun handleTap(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_OPEN_PLAN) return
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID)?.takeIf { it.isNotBlank() } ?: return
        val app = context.applicationContext
        cancelAlarmStop(app, itemId)
        if (PlanAlarmService.isActiveFor(itemId)) {
            silenceToQuiet(app, itemId, notifIdOf(itemId), quietReason = null)
        }
    }

    /** Second exact alarm at +60 s: guarantees the "Must not miss" ring stops and becomes a silent notification. */
    fun stopAlarmToQuiet(context: Context, alarmId: String) {
        val itemId = alarmId.removePrefix(PREFIX_ALARM_STOP).takeIf { it.isNotBlank() } ?: return
        silenceToQuiet(context.applicationContext, itemId, notifIdOf(itemId), quietReason = null)
    }

    /** Called when the user swipes away the reminder notification: cancels pending repeats and stops ringing. */
    fun onSwipe(context: Context, itemId: String) {
        val app = context.applicationContext
        cancelRepeats(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(
                pendingRepeatAtMs = null,
                repeatCount = KeptPlan.MAX_KEEP_REPEATS,
            )
        }
    }

    /** Stops the loud ~1 minute alarm ring and replaces the alert with a silent notification carrying Done / Later / Stop. */
    fun silenceToQuiet(context: Context, itemId: String?, notifId: Int, quietReason: String? = null) {
        val app = context.applicationContext
        val cleanId = itemId?.takeIf { it.isNotBlank() } ?: return
        cancelAlarmStop(app, cleanId)
        val useNotifId = if (notifId != 0) notifId else notifIdOf(cleanId)
        PlanAlarmService.stopToQuiet(app, cleanId, useNotifId, quietReason)
    }

    /** Posts the silent [Notices.QUIET] notification (with plain reason when held for call/car/DND). */
    internal fun postQuietNotification(context: Context, itemId: String, notifId: Int, quietReason: String?) {
        val app = context.applicationContext
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        if (item.answer != null || item.remindersUndone) return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        Notices.ensureQuiet(nm)
        val useNotifId = if (notifId != 0) notifId else notifIdOf(itemId)
        val notification = buildNotification(
            app = app,
            item = item,
            notifId = useNotifId,
            channelId = Notices.QUIET,
            isPlan = true,
            delivery = KeptPlan.DeliveryMode.QUIET_NOTIFICATION,
            isAfter = false,
            isLate = false,
            isRepeat = false,
            nowMs = System.currentTimeMillis(),
            quietReason = quietReason,
        )
        runCatching { nm.notify(useNotifId, notification) }
            .onFailure { JarvisLog.w("GeminiCoachAlarms", "quiet repost failed for $itemId", it) }
    }

    internal fun buildAlarmForegroundNotification(context: Context, itemId: String, notifId: Int): Notification {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java)
        if (nm != null) ensurePlanAlarmChannel(nm)
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
            ?: return buildFallbackForegroundNotification(app)
        return buildNotification(
            app = app,
            item = item,
            notifId = notifId,
            channelId = PLAN_ALARM_CHANNEL,
            isPlan = true,
            delivery = KeptPlan.DeliveryMode.FULL_SCREEN_ALARM,
            isAfter = false,
            isLate = false,
            isRepeat = false,
            nowMs = System.currentTimeMillis(),
            quietReason = null,
        )
    }

    internal fun buildFallbackForegroundNotification(context: Context): Notification {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java)
        if (nm != null) ensurePlanAlarmChannel(nm)
        return NotificationCompat.Builder(app, PLAN_ALARM_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Reminder")
            .setContentText("Unlock to see details")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
    }

    internal fun attachAlarmActivity(activity: Activity, itemId: String?) {
        PlanAlarmService.attachActivity(activity, itemId)
    }

    internal fun detachAlarmActivity(activity: Activity) {
        PlanAlarmService.detachActivity(activity)
    }

    internal fun notifIdOf(itemId: String): Int = (PREFIX_PRE + itemId).hashCode()

    fun fire(context: Context, alarmId: String, isLate: Boolean = false) {
        val app = context.applicationContext
        val isAfter = alarmId.startsWith(PREFIX_POST)
        val isRepeat = alarmId.startsWith(PREFIX_REPEAT)
        val itemId = when {
            isAfter -> alarmId.removePrefix(PREFIX_POST)
            isRepeat -> alarmId.removePrefix(PREFIX_REPEAT)
            alarmId.startsWith(PREFIX_PRE) -> alarmId.removePrefix(PREFIX_PRE)
            else -> return
        }
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val now = System.currentTimeMillis()
        val contained = if (!item.aboutId.isNullOrBlank()) {
            val catById = runCatching {
                AndroidPlatform.jarvis(app).memory.livingCatalogue().associateBy { it.id }
            }.getOrDefault(emptyMap())
            !ContainmentGate.checkById(item.aboutId, catById, now, item.title).show
        } else {
            false
        }
        val env = readEnvironment(app, nowMs = now, contained = contained)
        val ctx = GeminiTalk.CoachContext(
            nowMs = now,
            paymentMode = env.paymentMode,
            silenced = env.silenced,
            quietHours = env.quietHours,
        )
        val checked = item.copy(contained = contained)
        val itemPreAt = item.preNudgeAtMs
        val allowLate = isLate && !isRepeat && itemPreAt != null && now - itemPreAt < GeminiTalk.UNDATED_OFFER_MS
        val canFireNow = when {
            isRepeat -> GeminiTalk.canFireRepeat(checked, ctx)
            allowLate -> !isAfter && item.answer == null && !item.remindersUndone && !item.needsConfirm &&
                !item.preNudgeSent && !item.preNudgeDismissed &&
                !KeptPlan.shouldDefer(env)
            else -> GeminiTalk.canFireAlarm(checked, ctx, isAfter = isAfter)
        }
        if (!canFireNow) {
            if (isRepeat) {
                val eligibleLater = KeptPlan.hasScheduledRepeat(
                    level = item.level,
                    pendingRepeatAtMs = item.pendingRepeatAtMs,
                    repeatCount = item.repeatCount,
                    remindersUndone = item.remindersUndone,
                    preNudgeDismissed = item.preNudgeDismissed,
                    answer = item.answer,
                ) && !contained && !item.needsConfirm
                val deferredOnly = env.paymentMode || env.silenced || env.quietHours
                val baseMs = item.repeatBaseMs ?: now
                if (eligibleLater && deferredOnly && now - baseMs < GeminiTalk.UNDATED_OFFER_MS) {
                    val retryAt = deferralRetryMs(app, now, env.paymentMode, env.silenced)
                    val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                    app.getSystemService(AlarmManager::class.java)?.let { scheduleOne(app, it, alarmId, safeRetry) }
                    GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(pendingRepeatAtMs = safeRetry) }
                } else {
                    GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(pendingRepeatAtMs = null) }
                }
            } else if (!isAfter && item.answer == null && !item.remindersUndone && !item.needsConfirm &&
                !contained && !item.preNudgeSent && !item.preNudgeDismissed
            ) {
                val retryAt = if (env.paymentMode || env.silenced || env.quietHours) {
                    deferralRetryMs(app, now, env.paymentMode, env.silenced)
                } else {
                    null
                }
                val due = item.dueMs
                val preAt = item.preNudgeAtMs
                if (retryAt != null && due != null && preAt != null) {
                    val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                    val inWindow = safeRetry < due || (preAt >= due && safeRetry - preAt < GeminiTalk.UNDATED_OFFER_MS)
                    if (inWindow) {
                        val alarms = app.getSystemService(AlarmManager::class.java)
                        if (alarms != null) {
                            scheduleOne(app, alarms, alarmId, safeRetry)
                        }
                    } else {
                        GeminiTalkStore.updateCoachItem(app, item.id) {
                            it.copy(armError = "Did not ring: ${PhoneFaint.formatDateLabel(preAt)}.")
                        }
                    }
                }
            }
            JarvisLog.i("GeminiCoachAlarms", "deferred $alarmId due to quiet/payment/containment/already sent")
            return
        }

        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) {
            GeminiTalkStore.updateCoachItem(app, item.id) {
                it.copy(armError = "Notifications were off when this reminder was due.", pendingRepeatAtMs = null)
            }
            return
        }
        val isPlan = isPlanReminder(app, item, isAfter = isAfter)
        val fullAllowed = canUseFullScreenIntent(app)
        val delivery = if (isPlan) {
            KeptPlan.deliveryMode(item.level, env, fullAllowed, isLate = isLate)
        } else {
            KeptPlan.DeliveryMode.POPUP
        }
        val quietReason = if (delivery == KeptPlan.DeliveryMode.QUIET_NOTIFICATION) {
            KeptPlan.quietReason(env)
        } else {
            null
        }
        val channelId = when {
            !isPlan -> CHANNEL
            delivery == KeptPlan.DeliveryMode.QUIET_NOTIFICATION -> Notices.QUIET
            delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM -> PLAN_ALARM_CHANNEL
            else -> PLAN_CHANNEL
        }
        when (channelId) {
            Notices.QUIET -> Notices.ensureQuiet(nm)
            PLAN_ALARM_CHANNEL -> ensurePlanAlarmChannel(nm)
            PLAN_CHANNEL -> ensurePlanChannel(nm)
            else -> ensureFollowUpChannel(nm)
        }
        if (nm.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE) {
            GeminiTalkStore.updateCoachItem(app, item.id) {
                it.copy(
                    pendingRepeatAtMs = null,
                    armError = when (channelId) {
                        Notices.QUIET -> "Quiet notifications are muted."
                        PLAN_ALARM_CHANNEL -> "Ring like an alarm notifications are muted."
                        PLAN_CHANNEL -> "\"Reminders\" notifications are muted."
                        else -> "Project follow-up notifications are muted."
                    },
                )
            }
            return
        }

        // Persist fired state & schedule next Keep-until-done repeat (at most 2, always >= 10 min apart).
        val alarms = app.getSystemService(AlarmManager::class.java)
        val updatedItem: GeminiTalk.CoachItem = when {
            isAfter -> {
                GeminiTalkStore.markPostAskSent(app, item.id)
                item.copy(postAskSent = true)
            }
            isRepeat -> {
                val newCount = (item.repeatCount + 1).coerceAtMost(KeptPlan.MAX_KEEP_REPEATS)
                val baseMs = item.repeatBaseMs ?: now
                val nextRepeatRaw = KeptPlan.nextRepeatAtMs(item.level, baseMs, newCount, firedAtMs = now)
                val nextRepeatAt = nextRepeatRaw?.let { VoiceSnapshot.nextQuietEndMs(app, it) }
                if (nextRepeatAt != null && alarms != null) {
                    scheduleOne(app, alarms, PREFIX_REPEAT + item.id, nextRepeatAt)
                }
                GeminiTalkStore.updateCoachItem(app, item.id) {
                    it.copy(
                        repeatCount = newCount,
                        repeatBaseMs = baseMs,
                        pendingRepeatAtMs = nextRepeatAt,
                    )
                } ?: item.copy(repeatCount = newCount, repeatBaseMs = baseMs, pendingRepeatAtMs = nextRepeatAt)
            }
            else -> {
                val nextRepeatRaw = if (isPlan) {
                    KeptPlan.nextRepeatAtMs(item.level, now, repeatsSent = 0, firedAtMs = now)
                } else {
                    null
                }
                val nextRepeatAt = nextRepeatRaw?.let { VoiceSnapshot.nextQuietEndMs(app, it) }
                if (nextRepeatAt != null && alarms != null) {
                    scheduleOne(app, alarms, PREFIX_REPEAT + item.id, nextRepeatAt)
                }
                val updated = GeminiTalkStore.updateCoachItem(app, item.id) {
                    it.copy(
                        preNudgeSent = true,
                        repeatCount = 0,
                        repeatBaseMs = now,
                        pendingRepeatAtMs = nextRepeatAt,
                        billLastRangAtMs = now,
                        billFollowUpAtMs = if (it.billFollowUp && !it.billFollowUpSent) {
                            BillFollowUps.nextMorningAfter(app, now)
                        } else {
                            it.billFollowUpAtMs
                        },
                    )
                } ?: item.copy(
                    preNudgeSent = true,
                    repeatCount = 0,
                    repeatBaseMs = now,
                    pendingRepeatAtMs = nextRepeatAt,
                    billLastRangAtMs = now,
                    billFollowUpAtMs = if (item.billFollowUp && !item.billFollowUpSent) {
                        BillFollowUps.nextMorningAfter(app, now)
                    } else {
                        item.billFollowUpAtMs
                    },
                )
                if (updated.billFollowUp) {
                    BillFollowUps.syncCoachItem(app, updated)
                }
                updated
            }
        }

        val notifId = if (isPlan) notifIdOf(item.id) else alarmId.hashCode()

        // For on-time "Must not miss" alarms, start the short mediaPlayback foreground service
        // and pair it with a second exact alarm at +60 s so the one-minute stop is guaranteed.
        if (delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM) {
            val freshEnv = readEnvironment(app)
            if (KeptPlan.shouldDefer(freshEnv) || KeptPlan.shouldStayQuiet(freshEnv)) {
                postQuietNotification(app, item.id, notifId, KeptPlan.quietReason(freshEnv))
                return
            }
            if (alarms != null) {
                scheduleOne(app, alarms, PREFIX_ALARM_STOP + item.id, now + KeptPlan.ALARM_RING_DURATION_MS)
            }
            val started = PlanAlarmService.start(app, item.id, notifId)
            if (started) return
            // Fallback if OS blocked the foreground service: cancel +60 s stop alarm and post pop-up notification.
            cancelAlarmStop(app, item.id)
            ensurePlanChannel(nm)
            val fallback = buildNotification(
                app = app,
                item = updatedItem,
                notifId = notifId,
                channelId = PLAN_CHANNEL,
                isPlan = true,
                delivery = KeptPlan.DeliveryMode.POPUP,
                isAfter = false,
                isLate = isLate,
                isRepeat = false,
                nowMs = now,
                quietReason = null,
            )
            runCatching { nm.notify(notifId, fallback) }
                .onFailure { JarvisLog.w("GeminiCoachAlarms", "fallback notify failed for $itemId", it) }
            return
        }

        val notification = buildNotification(
            app = app,
            item = updatedItem,
            notifId = notifId,
            channelId = channelId,
            isPlan = isPlan,
            delivery = delivery,
            isAfter = isAfter,
            isLate = isLate,
            isRepeat = isRepeat,
            nowMs = now,
            quietReason = quietReason,
        )

        runCatching { nm.notify(notifId, notification) }
            .onFailure { JarvisLog.w("GeminiCoachAlarms", "notify failed for $itemId", it) }
    }

    private fun buildNotification(
        app: Context,
        item: GeminiTalk.CoachItem,
        notifId: Int,
        channelId: String,
        isPlan: Boolean,
        delivery: KeptPlan.DeliveryMode,
        isAfter: Boolean,
        isLate: Boolean,
        isRepeat: Boolean,
        nowMs: Long,
        quietReason: String?,
    ): Notification {
        val openTarget = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply {
                if (isPlan) {
                    action = ACTION_OPEN_PLAN
                    putExtra(EXTRA_ITEM_ID, item.id)
                }
            }
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            openTarget,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val preview = GeminiTalk.lockScreenPreview(item, isAfter = isAfter)
        val title = when {
            isLate && !isRepeat -> "Reminder (late)"
            delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM -> KeptPlan.ReminderLevel.MUST_NOT_MISS.label
            else -> "Reminder"
        }
        val step = item.nextStep?.takeIf { it.isNotBlank() }
        val baseBody = if (step != null && step != item.title) {
            "${item.title}\nNext step: $step"
        } else {
            item.title
        }
        val preAt = item.preNudgeAtMs
        val lateNote = if (isLate && !isRepeat && preAt != null) {
            "\nSet for ${PhoneFaint.formatDateLabel(preAt)}"
        } else {
            ""
        }
        val heldNote = if (!quietReason.isNullOrBlank()) "\n$quietReason" else ""
        val body = baseBody + lateNote + heldNote

        val includeLater = isPlan && (
            item.level == KeptPlan.ReminderLevel.KEEP_UNTIL_DONE ||
                item.level == KeptPlan.ReminderLevel.MUST_NOT_MISS
            )
        val actions = if (isPlan) {
            buildList {
                add(action(app, item.id, notifId, ACTION_DONE, KeptPlan.ACTION_DONE, offset = 1))
                if (includeLater) {
                    add(action(app, item.id, notifId, ACTION_LATER, KeptPlan.ACTION_LATER_LABEL, offset = 2))
                }
                add(action(app, item.id, notifId, ACTION_STOP, KeptPlan.STOP_REMINDER, offset = 3))
            }
        } else {
            listOf(action(app, item.id, notifId, ACTION_STOP, KeptPlan.STOP_REMINDER, offset = 3))
        }

        val swipeIntent = PendingIntent.getBroadcast(
            app,
            notifId * 4 + 0,
            Intent(app, ReminderActionReceiver::class.java)
                .setAction(ACTION_SWIPE)
                .putExtra(EXTRA_ITEM_ID, item.id)
                .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val isQuiet = delivery == KeptPlan.DeliveryMode.QUIET_NOTIFICATION
        val isFullAlarm = delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM
        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setDeleteIntent(swipeIntent)
            .setPriority(
                when {
                    isQuiet -> NotificationCompat.PRIORITY_LOW
                    isPlan || preview.sensitive -> NotificationCompat.PRIORITY_HIGH
                    else -> NotificationCompat.PRIORITY_DEFAULT
                },
            )
            // D-139: notification stays until Done, Stop reminder, or swiped.
            .setAutoCancel(false)
            .apply {
                if (isQuiet) {
                    setSilent(true)
                    setSound(null)
                    setVibrate(null)
                    setOnlyAlertOnce(true)
                }
                if (isPlan) {
                    setCategory(if (isFullAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
                    setGroup(PLAN_GROUP)
                    setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                }
                if (isFullAlarm) {
                    val fullIntent = FullScreenPersonaAlertActivity.planAlarm(
                        context = app,
                        title = item.title,
                        body = if (step != null && step != item.title) "Next step: $step" else "",
                        sensitive = preview.sensitive,
                        itemId = item.id,
                        notificationId = notifId,
                        laterLabel = KeptPlan.ACTION_LATER_LABEL,
                    )
                    val fullPi = PendingIntent.getActivity(
                        app,
                        notifId + 1,
                        fullIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    setFullScreenIntent(fullPi, true)
                }
                actions.forEach { addAction(it) }
            }

        // Lock screen never shows plan words.
        val publicVersion = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(preview.title)
            .setContentText(preview.text)
            .setSubText(if (preview.sensitive) "Important" else null)
            .setPriority(
                when {
                    isQuiet -> NotificationCompat.PRIORITY_LOW
                    preview.sensitive || isFullAlarm -> NotificationCompat.PRIORITY_HIGH
                    else -> NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .setCategory(if (preview.sensitive || isFullAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openIntent)
            .setDeleteIntent(swipeIntent)
            .setAutoCancel(false)
            .apply {
                if (isQuiet) {
                    setSilent(true)
                    setSound(null)
                    setVibrate(null)
                }
                if (!preview.sensitive) actions.forEach { addAction(it) }
            }
            .build()

        return builder
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun deferralRetryMs(app: Context, now: Long, paymentOn: Boolean, silenced: Boolean): Long = when {
        paymentOn -> now + PAYMENT_RETRY_MS
        silenced -> (AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L).coerceAtLeast(now + 60_000L)
        else -> VoiceSnapshot.nextQuietEndMs(app, now + 60_000L)
    }

    private fun action(
        context: Context,
        itemId: String,
        notifId: Int,
        actionName: String,
        label: String,
        offset: Int,
    ): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(actionName)
            .putExtra(EXTRA_ITEM_ID, itemId)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
        val pi = PendingIntent.getBroadcast(
            context,
            notifId * 4 + offset,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, label, pi)
            .setShowsUserInterface(false)
            .build()
    }

    /** Returns null on success or a plain error message on failure. */
    private fun scheduleOne(context: Context, alarms: AlarmManager, alarmId: String, atMs: Long): String? {
        val pi = alarmIntent(context, alarmId)
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
            null
        } catch (e: Exception) {
            JarvisLog.w("GeminiCoachAlarms", "schedule failed for $alarmId", e)
            "Could not schedule the reminder on this phone."
        }
    }

    private fun alarmIntent(context: Context, alarmId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AgentAlarmReceiver::class.java)
                .setData(Uri.parse("jarvis-alarm:" + Uri.encode(alarmId))),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * W55: Plan reminders (kept on this phone, even if later linked to memory) use [PLAN_CHANNEL]
     * / [PLAN_ALARM_CHANNEL] and [PLAN_GROUP]; memory-only follow-ups and legacy post-due check-ins
     * stay on [CHANNEL].
     */
    private fun isPlanReminder(app: Context, item: GeminiTalk.CoachItem, isAfter: Boolean = false): Boolean =
        !isAfter && (!item.fromMemory || PhoneFaint.list(app).any { it.id == item.id && KeptPlan.isCoachedSource(it.source) })

    internal fun ensurePlanChannel(nm: NotificationManager) {
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        nm.createNotificationChannel(
            NotificationChannel(PLAN_CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you set and reminders for plans kept on this phone."
                setSound(soundUri, attrs)
                enableVibration(true)
                setBypassDnd(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    /**
     * D-139: High-importance channel for "Must not miss" full-screen alarms with NO channel sound
     * and `setBypassDnd(false)`, so the alarm stream can never slip through Do Not Disturb.
     * [PlanAlarmService] plays the ~1 minute ring only after checking call, car mode, DND, and Payment mode.
     */
    private fun ensurePlanAlarmChannel(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(PLAN_ALARM_CHANNEL, "Ring like an alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Full-screen alarms you set to ring like an alarm. Silent in calls, driving or Do Not Disturb."
                setSound(null, null)
                enableVibration(false)
                setBypassDnd(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    private fun ensureFollowUpChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Project follow-ups", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "One heads-up before and one check-in after dated items taken to Gemini."
            },
        )
    }
}
