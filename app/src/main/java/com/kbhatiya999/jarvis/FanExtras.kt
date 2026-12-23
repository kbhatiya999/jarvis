package com.kbhatiya999.jarvis

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import com.kbhatiya999.jarvis.domain.FullScreenRule
import com.kbhatiya999.jarvis.domain.SurpriseClipRule

/** T113 The one switch every persona moment asks, off until you turn it on. T118/T123: the phone's side of [FullScreenRule] and [SurpriseClipRule]. */
object FanExtras {
    private const val PREFS = "jarvis_fan"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun on(context: Context): Boolean = prefs(context).getBoolean("on", false)

    fun set(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    // T124 (ADR-036): starting with sound is the person's own switch, off at first.
    fun clipsWithSound(context: Context): Boolean = prefs(context).getBoolean("clips_sound", false)

    fun setClipsWithSound(context: Context, on: Boolean) = prefs(context).edit().putBoolean("clips_sound", on).apply()

    fun notToday(context: Context): Boolean = prefs(context).getString("not_today", null) == day()

    fun setNotToday(context: Context) = prefs(context).edit().putString("not_today", day()).apply()

    fun surprisedToday(context: Context): Boolean = prefs(context).getString("surprised_day", null) == day()

    fun markSurprised(context: Context) {
        prefs(context).edit().putString("surprised_day", day()).apply()
        took(context, FullScreenRule.Kind.FINISHED)
    }

    /** Morning open is rolled at most once per day so repeated opens do not bypass the 1-in-4 chance. */
    fun morningRolledToday(context: Context): Boolean = prefs(context).getString("morning_roll_day", null) == day()

    fun markMorningRolled(context: Context) {
        prefs(context).edit().putString("morning_roll_day", day()).apply()
    }

    /**
     * T124 (ADR-036) Launch a surprise clip for [moment] if Fan extras and [SurpriseClipRule] allow.
     * Short, skippable, never ahead of anything urgent or late. Returns true if a clip was launched.
     */
    fun maybeLaunchSurpriseClip(
        context: Context,
        moment: SurpriseClipRule.Moment,
        hasUrgentOrLate: Boolean = false,
        justSpoke: Boolean = false,
    ): Boolean {
        if (!on(context)) return false
        val plugin = AndroidPlatform.jarvis(context).memory.settings.activePersonaPlugin()
        val store = com.kbhatiya999.jarvis.persona.PersonaPackStore(context)
        val packDir = store.dir(plugin.id) ?: return false
        val clips = store.manifest(plugin.id)?.clips.orEmpty()
            .filter { it.file.endsWith(".mp4", ignoreCase = true) && java.io.File(packDir, it.file).isFile }
        if (clips.isEmpty()) return false
        val clipIds = clips.map { it.file }
        val decision = maySurprise(context, moment, clipIds, hasUrgentOrLate = hasUrgentOrLate, justSpoke = justSpoke)
        if (decision !is SurpriseClipRule.Decision.Show) return false
        val clip = clips.firstOrNull { it.file == decision.clipId } ?: return false
        val clipFile = java.io.File(packDir, clip.file)
        val capFile = clip.captions?.let { java.io.File(packDir, it) }?.takeIf { it.isFile }
        markClipPlayed(context, clipIds, clip.file)
        if (decision.countsAsTakeover) markSurprised(context)
        runCatching {
            context.startActivity(
                ClipViewActivity.intent(
                    context = context,
                    clipPath = clipFile.path,
                    captionsPath = capFile?.path,
                    title = plugin.displayName,
                    credit = clip.credit,
                    license = clip.license,
                    sourceUrl = clip.sourceUrl,
                    closeLabel = "Close",
                    surprise = true,
                ),
            )
        }.onFailure { return false }
        return true
    }

    fun playedClipIds(context: Context): Set<String> = prefs(context).getStringSet("played_clips", emptySet()).orEmpty()

    fun markClipPlayed(context: Context, allIds: List<String>, clipId: String) {
        val next = SurpriseClipRule.markPlayed(allIds, playedClipIds(context), clipId)
        prefs(context).edit().putStringSet("played_clips", next).apply()
    }

    fun startWithSound(context: Context): Boolean {
        val audio = context.getSystemService(AudioManager::class.java)
        val ringerSilent = audio == null || audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val quietOrNight = AndroidPlatform.jarvis(context).memory.settings.quietUntil > System.currentTimeMillis()
        return SurpriseClipRule.shouldStartWithSound(
            startWithSoundSetting = clipsWithSound(context),
            ringerSilent = ringerSilent,
            inCall = inCall(context),
            doNotDisturb = doNotDisturb(context),
            quietOrNight = quietOrNight,
        )
    }

    fun maySurprise(
        context: Context,
        moment: SurpriseClipRule.Moment,
        clipIds: List<String>,
        hasUrgentOrLate: Boolean = false,
        justSpoke: Boolean = false,
        roll: Int = (System.currentTimeMillis() / 1000L).toInt().and(0x7fffffff),
    ): SurpriseClipRule.Decision {
        val p = prefs(context)
        val today = day()
        val last = p.getLong("last", 0L)
        val car = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        val now = FullScreenRule.Now(
            extrasOn = on(context),
            paymentMode = AndroidPlatform.paymentOn(context),
            inCall = inCall(context),
            doNotDisturb = doNotDisturb(context),
            carMode = car,
            mediaPlaying = context.getSystemService(AudioManager::class.java)?.isMusicActive == true,
            privateItem = false,
            locked = locked(context),
            frontApp = context.packageName,
            paymentApps = emptySet(),
            takenToday = if (p.getString("day", null) == today) p.getInt("count", 0) else 0,
            finishedToday = p.getString("finished", null) == today,
            minutesSinceLast = if (last == 0L) null else (System.currentTimeMillis() - last) / 60_000L,
        )
        return SurpriseClipRule.decide(
            moment,
            SurpriseClipRule.Context(
                fullScreen = now,
                inOurApp = true,
                surprisedToday = surprisedToday(context),
                notToday = notToday(context),
                hasUrgentOrLate = hasUrgentOrLate,
                minutesSinceReminder = if (last == 0L) null else (System.currentTimeMillis() - last) / 60_000L,
                justSpoke = justSpoke,
                clipIds = clipIds,
                playedIds = playedClipIds(context),
                roll = roll,
            ),
        )
    }

    /** A small persona touch (a picture, a line) may be shown now. */
    fun small(context: Context, privateItem: Boolean = false): Boolean =
        on(context) && !privateItem && !AndroidPlatform.paymentOn(context) && !locked(context) && !doNotDisturb(context) && !inCall(context) &&
            AndroidPlatform.jarvis(context).memory.settings.quietUntil < System.currentTimeMillis()

    private fun locked(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun doNotDisturb(context: Context) =
        (context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: 0) > NotificationManager.INTERRUPTION_FILTER_ALL

    private fun inCall(context: Context): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
    }

    private fun paymentApps(context: Context): Set<String> = try {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")), 0).map { it.activityInfo.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    /** ADR-037 (2): apps blocked via "Never over this app" on a picture screen (no hand-ticked list). */
    fun neverOverApps(context: Context): Set<String> = prefs(context).getStringSet("never_over", emptySet()).orEmpty()

    fun blockApp(context: Context, pkg: String?) {
        if (pkg.isNullOrBlank() || pkg == context.packageName) return
        val next = neverOverApps(context) + pkg
        prefs(context).edit().putStringSet("never_over", next).apply()
    }

    private fun day() = java.time.LocalDate.now().toString()

    /** Null when the full screen may appear now; otherwise why the plain card is used. */
    fun whyPlain(context: Context, kind: FullScreenRule.Kind, privateItem: Boolean, afterFinished: Boolean = false): String? {
        val p = prefs(context)
        val today = day()
        val last = p.getLong("last", 0L)
        val car = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        return FullScreenRule.whyPlain(
            kind,
            FullScreenRule.Now(
                extrasOn = on(context),
                paymentMode = AndroidPlatform.paymentOn(context),
                inCall = inCall(context),
                doNotDisturb = doNotDisturb(context),
                carMode = car,
                mediaPlaying = context.getSystemService(AudioManager::class.java)?.isMusicActive == true,
                privateItem = privateItem,
                locked = locked(context),
                frontApp = if (AppWatcher.isEnabled(context)) AppWatcher.front else null,
                paymentApps = paymentApps(context) + neverOverApps(context) + context.packageName, // never over Jarvis itself (ADR-034)
                takenToday = if (p.getString("day", null) == today) p.getInt("count", 0) else 0,
                finishedToday = p.getString("finished", null) == today,
                minutesSinceLast = if (last == 0L) null else (System.currentTimeMillis() - last) / 60_000L,
            ),
            afterFinished = afterFinished,
        )
    }

    /** True when the phone is in a call, car mode (driving), or Payment mode (ADR-035). */
    fun busyForAlert(context: Context): Boolean =
        AndroidPlatform.paymentOn(context) ||
            inCall(context) ||
            context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR

    /** T120 Open the asked-for full-screen persona view (by voice, typed words or Fan corner); skips takeover caps. */
    fun openAskedFullScreen(context: Context): Boolean {
        val why = whyPlain(context, FullScreenRule.Kind.ASKED, privateItem = false)
        if (why != null) {
            android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        val plugin = AndroidPlatform.jarvis(context).memory.settings.activePersonaPlugin()
        context.startActivity(
            FullScreenPersonaAlertActivity.intent(
                context,
                com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.RANDOM_STAGE,
                plugin.displayName,
                "",
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    /** A take-over happened; asked-for ones are not counted. */
    fun took(context: Context, kind: FullScreenRule.Kind) {
        if (kind == FullScreenRule.Kind.ASKED) return
        val p = prefs(context)
        val today = day()
        val count = if (p.getString("day", null) == today) p.getInt("count", 0) else 0
        p.edit().putString("day", today).putInt("count", count + 1).putLong("last", System.currentTimeMillis())
            .apply { if (kind == FullScreenRule.Kind.FINISHED) putString("finished", today) }.apply()
    }
}
