package com.kbhatiya999.jarvis

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.Presence
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import java.lang.ref.WeakReference

/**
 * W33 + W44 + W46 + W55 + W56 (D-139): Exact alarms for single reminders on plans and items kept
 * on this phone or from Gemini, with three person-chosen levels:
 * - [KeptPlan.ReminderLevel.ONCE] (default): one pop-up, buzz and sound on [PLAN_CHANNEL], then stays
 *   until Done / Stop reminder / swiped.
 * - [KeptPlan.ReminderLevel.KEEP_UNTIL_DONE]: actions Done, Later (30 min, stated time), Stop reminder;
 *   if ignored, at most two more buzzes (~10 and ~30 min after initial fire) via [PREFIX_REPEAT], then quiet.
 *   Repeats persist in `CoachItem` so they survive reboot and never exceed two per chosen time.
 * - [KeptPlan.ReminderLevel.MUST_NOT_MISS]: full-screen alarm via [FullScreenPersonaAlertActivity.planAlarm]
 *   with Done, Later, Stop reminder; rings at most ~1 minute via [PlanAlarmRinger], then stays as a silent
 *   notification on [Notices.QUIET]. Falls back to [PLAN_CHANNEL] pop-up if full-screen intent is not allowed.
 *
 * Safety:
 * - Never rings loud or full-screen during a phone call ([CallPath.otherCall]), car mode/driving
 *   (`UI_MODE_TYPE_CAR` or [Presence.looksLikeCar]), or Do Not Disturb (`currentInterruptionFilter`).
 *   Posts the quiet notification ([Notices.QUIET]) instead; [PLAN_ALARM_CHANNEL] has no sound and never
 *   bypasses Do Not Disturb.
 * - Payment-mode, quiet-hours, silence, and containment rules stay strictly deferred.
 * - Lock screen never shows plan words ([GeminiTalk.lockScreenPreview] + `VISIBILITY_PRIVATE`).
 * - Never uses the word "missed" or builds an overdue pile. Zero model calls.
 */
object GeminiCoachAlarms {
    const val PREFIX_PRE = "gcoach:pre:"
    const val PREFIX_POST = "gcoach:post:"
    const val PREFIX_REPEAT = "gcoach:repeat:"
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
                    useAlarmChannel -> "Must not miss reminder notifications are muted — reminder cannot alert you."
                    isPlan -> "Plan reminder notifications are muted — reminder cannot alert you."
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
                        // Post the late reminder once instead of dropping it silently (never says "missed").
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

    /** Cancels pending alarms (initial, post, and repeat) and stops any active alarm ringer for [itemId]. */
    fun cancel(context: Context, itemId: String, cancelNotification: Boolean = false) {
        val app = context.applicationContext
        PlanAlarmRinger.stopIfItem(app, itemId)
        val alarms = app.getSystemService(AlarmManager::class.java)
        if (alarms != null) {
            alarms.cancel(alarmIntent(app, PREFIX_PRE + itemId))
            alarms.cancel(alarmIntent(app, PREFIX_POST + itemId))
            alarms.cancel(alarmIntent(app, PREFIX_REPEAT + itemId))
        }
        if (cancelNotification) {
            app.getSystemService(NotificationManager::class.java)?.cancel(notifIdOf(itemId))
        }
    }

    /** Cancels only pending Keep-until-done repeats and stops any active alarm ringer for [itemId]. */
    fun cancelRepeats(context: Context, itemId: String) {
        val app = context.applicationContext
        PlanAlarmRinger.stopIfItem(app, itemId)
        app.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(app, PREFIX_REPEAT + itemId))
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
    fun silenceToQuiet(context: Context, itemId: String?, notifId: Int) {
        val app = context.applicationContext
        val cleanId = itemId?.takeIf { it.isNotBlank() } ?: return
        PlanAlarmRinger.stopIfItem(app, cleanId)
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == cleanId } ?: return
        if (item.answer != null || item.remindersUndone) return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        Notices.ensureQuiet(nm)
        val now = System.currentTimeMillis()
        val notification = buildNotification(
            app = app,
            item = item,
            notifId = if (notifId != 0) notifId else notifIdOf(cleanId),
            channelId = Notices.QUIET,
            isPlan = true,
            delivery = KeptPlan.DeliveryMode.QUIET_NOTIFICATION,
            isAfter = false,
            isLate = false,
            isRepeat = false,
            nowMs = now,
        )
        runCatching { nm.notify(if (notifId != 0) notifId else notifIdOf(cleanId), notification) }
            .onFailure { JarvisLog.w("GeminiCoachAlarms", "quiet repost failed for $cleanId", it) }
    }

    internal fun attachAlarmActivity(activity: Activity, itemId: String?) {
        PlanAlarmRinger.attachActivity(activity, itemId)
    }

    internal fun detachAlarmActivity(activity: Activity) {
        PlanAlarmRinger.detachActivity(activity)
    }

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
            KeptPlan.deliveryMode(item.level, env, fullAllowed)
        } else {
            KeptPlan.DeliveryMode.POPUP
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
                        PLAN_ALARM_CHANNEL -> "Must not miss reminder notifications are muted."
                        PLAN_CHANNEL -> "Plan reminder notifications are muted."
                        else -> "Project follow-up notifications are muted."
                    },
                )
            }
            return
        }

        // Persist fired state & schedule next Keep-until-done repeat (strictly at most 2 per chosen time).
        val alarms = app.getSystemService(AlarmManager::class.java)
        val updatedItem: GeminiTalk.CoachItem = when {
            isAfter -> {
                GeminiTalkStore.markPostAskSent(app, item.id)
                item.copy(postAskSent = true)
            }
            isRepeat -> {
                val newCount = (item.repeatCount + 1).coerceAtMost(KeptPlan.MAX_KEEP_REPEATS)
                val baseMs = item.repeatBaseMs ?: now
                val nextRepeatRaw = KeptPlan.nextRepeatAtMs(item.level, baseMs, newCount)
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
                    KeptPlan.nextRepeatAtMs(item.level, now, repeatsSent = 0)
                } else {
                    null
                }
                val nextRepeatAt = nextRepeatRaw?.let { VoiceSnapshot.nextQuietEndMs(app, it) }
                if (nextRepeatAt != null && alarms != null) {
                    scheduleOne(app, alarms, PREFIX_REPEAT + item.id, nextRepeatAt)
                }
                GeminiTalkStore.updateCoachItem(app, item.id) {
                    it.copy(
                        preNudgeSent = true,
                        repeatCount = 0,
                        repeatBaseMs = now,
                        pendingRepeatAtMs = nextRepeatAt,
                    )
                } ?: item.copy(preNudgeSent = true, repeatCount = 0, repeatBaseMs = now, pendingRepeatAtMs = nextRepeatAt)
            }
        }

        val notifId = if (isPlan) notifIdOf(item.id) else alarmId.hashCode()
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
        )

        val notified = runCatching { nm.notify(notifId, notification) }
            .onFailure { JarvisLog.w("GeminiCoachAlarms", "notify failed for $itemId", it) }
            .isSuccess

        // Re-check call/car/DND/Payment mode right before starting the ~1 min alarm ring.
        if (notified && delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM) {
            val freshEnv = readEnvironment(app)
            if (KeptPlan.shouldDefer(freshEnv) || KeptPlan.shouldStayQuiet(freshEnv)) {
                silenceToQuiet(app, item.id, notifId)
            } else {
                PlanAlarmRinger.start(app, item.id, notifId)
            }
        }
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
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val preview = GeminiTalk.lockScreenPreview(item, isAfter = isAfter)
        val title = when {
            isLate && !isRepeat -> "Reminder (late)"
            delivery == KeptPlan.DeliveryMode.FULL_SCREEN_ALARM -> "Must not miss"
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
        val body = baseBody + lateNote

        val laterAt = VoiceSnapshot.nextQuietEndMs(app, nowMs + KeptPlan.LATER_MS)
        val laterLabel = KeptPlan.laterLabel(PhoneFaint.formatTimeLabel(laterAt))
        val includeLater = isPlan && (
            item.level == KeptPlan.ReminderLevel.KEEP_UNTIL_DONE ||
                item.level == KeptPlan.ReminderLevel.MUST_NOT_MISS
            )
        val actions = if (isPlan) {
            buildList {
                add(action(app, item.id, notifId, ACTION_DONE, KeptPlan.ACTION_DONE, offset = 1))
                if (includeLater) {
                    add(action(app, item.id, notifId, ACTION_LATER, laterLabel, offset = 2))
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
                        laterLabel = laterLabel,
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

    private fun notifIdOf(itemId: String): Int = (PREFIX_PRE + itemId).hashCode()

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

    private fun ensurePlanChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(PLAN_CHANNEL) != null) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        nm.createNotificationChannel(
            NotificationChannel(PLAN_CHANNEL, "Plan reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you chose for plans kept on this phone."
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
     * [PlanAlarmRinger] plays the ~1 minute ring only after checking call, car mode, DND, and Payment mode.
     */
    private fun ensurePlanAlarmChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(PLAN_ALARM_CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(PLAN_ALARM_CHANNEL, "Must not miss reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Full-screen alarms you explicitly marked Must not miss. Silent in calls, driving or Do Not Disturb."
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

    /**
     * D-139: Single in-process alarm ringer for "Must not miss" plan reminders.
     * Rings for at most [KeptPlan.ALARM_RING_DURATION_MS] (~1 minute), then stops and calls
     * [silenceToQuiet]. Stops immediately if DND, a call, car mode, or Payment mode starts,
     * or if the person taps Done, Later, Stop reminder, swipes, deletes, or edits the plan.
     */
    private object PlanAlarmRinger {
        private val main = Handler(Looper.getMainLooper())
        private val lock = Any()
        @Volatile private var activeItemId: String? = null
        private var activeNotifId: Int = 0
        private var appRef: Context? = null
        private var player: MediaPlayer? = null
        private var vibrator: Vibrator? = null
        private var wakeLock: PowerManager.WakeLock? = null
        private var dndReceiver: BroadcastReceiver? = null
        private var activityRef: WeakReference<Activity>? = null
        private var activityItemId: String? = null

        private val timeoutRunnable = Runnable {
            val app: Context?
            val id: String?
            val notifId: Int
            synchronized(lock) {
                app = appRef
                id = activeItemId
                notifId = activeNotifId
            }
            if (app != null && id != null) silenceToQuiet(app, id, notifId)
        }

        private val envCheckRunnable = object : Runnable {
            override fun run() {
                val app: Context?
                val id: String?
                val notifId: Int
                synchronized(lock) {
                    app = appRef
                    id = activeItemId
                    notifId = activeNotifId
                }
                if (app == null || id == null) return
                val env = readEnvironment(app)
                if (KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) {
                    silenceToQuiet(app, id, notifId)
                } else {
                    main.postDelayed(this, 1_000L)
                }
            }
        }

        fun attachActivity(activity: Activity, itemId: String?) {
            synchronized(lock) {
                activityRef = WeakReference(activity)
                activityItemId = itemId
            }
        }

        fun detachActivity(activity: Activity) {
            synchronized(lock) {
                if (activityRef?.get() === activity) {
                    activityRef = null
                    activityItemId = null
                }
            }
        }

        fun start(context: Context, itemId: String, notifId: Int) {
            val app = context.applicationContext
            main.post {
                stopInternal(finishActivity = false)
                val env = readEnvironment(app)
                if (KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) return@post

                synchronized(lock) {
                    appRef = app
                    activeItemId = itemId
                    activeNotifId = notifId
                }

                // Short partial wakelock so the 60 s timeout fires reliably even with screen off.
                runCatching {
                    val pm = app.getSystemService(PowerManager::class.java)
                    wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:plan_alarm")?.apply {
                        setReferenceCounted(false)
                        acquire(KeptPlan.ALARM_RING_DURATION_MS + 5_000L)
                    }
                }

                // Register DND change listener so turning on Do Not Disturb silences immediately.
                runCatching {
                    val rx = object : BroadcastReceiver() {
                        override fun onReceive(c: Context, intent: Intent) {
                            val fresh = readEnvironment(app)
                            if (KeptPlan.shouldStayQuiet(fresh) || KeptPlan.shouldDefer(fresh)) {
                                silenceToQuiet(app, itemId, notifId)
                            }
                        }
                    }
                    ContextCompat.registerReceiver(
                        app,
                        rx,
                        IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    dndReceiver = rx
                }

                // Play alarm sound (only after confirming call, car, DND, and Payment mode are all clear).
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                if (uri != null) {
                    runCatching {
                        player = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ALARM)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build(),
                            )
                            setDataSource(app, uri)
                            isLooping = true
                            setOnErrorListener { _, _, _ -> true }
                            prepare()
                            start()
                        }
                    }.onFailure {
                        JarvisLog.w("GeminiCoachAlarms", "plan alarm sound failed for $itemId", it)
                    }
                }

                // Start repeating vibration pattern.
                runCatching {
                    val vib = app.getSystemService(Vibrator::class.java)
                    vibrator = vib
                    if (vib != null) {
                        val pattern = longArrayOf(0, 500, 300, 500, 600)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
                        } else {
                            @Suppress("DEPRECATION")
                            vib.vibrate(pattern, 0)
                        }
                    }
                }

                main.postDelayed(timeoutRunnable, KeptPlan.ALARM_RING_DURATION_MS)
                main.postDelayed(envCheckRunnable, 1_000L)
            }
        }

        fun stopIfItem(context: Context, itemId: String) {
            val matches = synchronized(lock) {
                activeItemId == itemId || activityItemId == itemId
            }
            if (!matches) return
            main.post {
                val stillMatches = synchronized(lock) {
                    activeItemId == itemId || activityItemId == itemId
                }
                if (stillMatches) stopInternal(finishActivity = true)
            }
        }

        private fun stopInternal(finishActivity: Boolean) {
            main.removeCallbacks(timeoutRunnable)
            main.removeCallbacks(envCheckRunnable)
            val app: Context?
            val rx: BroadcastReceiver?
            val act: Activity?
            synchronized(lock) {
                app = appRef
                rx = dndReceiver
                dndReceiver = null
                act = if (finishActivity) activityRef?.get() else null
                activeItemId = null
                activeNotifId = 0
                appRef = null
            }
            if (app != null && rx != null) {
                runCatching { app.unregisterReceiver(rx) }
            }
            runCatching {
                player?.let {
                    runCatching { if (it.isPlaying) it.stop() }
                    it.release()
                }
            }
            player = null
            runCatching { vibrator?.cancel() }
            vibrator = null
            runCatching {
                wakeLock?.let { if (it.isHeld) it.release() }
            }
            wakeLock = null
            if (act != null && !act.isFinishing) {
                runCatching { act.finish() }
            }
        }
    }
}
