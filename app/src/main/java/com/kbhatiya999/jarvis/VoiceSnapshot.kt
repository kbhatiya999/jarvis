package com.kbhatiya999.jarvis

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.VoiceContext
import java.time.Instant
import java.time.ZoneId

/**
 * 116/1.1 The single Android adapter that reads phone signals and speaking settings into a [VoiceContext].
 * Callers ask [com.kbhatiya999.jarvis.core.VoicePolicy.decide] with the snapshot; they do not read these settings themselves.
 */
object VoiceSnapshot {
    fun of(
        context: Context,
        needActive: Boolean = true,
        pkg: String = "",
        ignoreCooldown: Boolean = false,
        atMs: Long = System.currentTimeMillis(),
    ): VoiceContext {
        val jarvis = AndroidPlatform.jarvis(context)
        val active = jarvis.active
        val audio = context.getSystemService(AudioManager::class.java)
        val nm = context.getSystemService(NotificationManager::class.java)
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive == true
        val ringing = audio.mode == AudioManager.MODE_RINGTONE
        val inCall = CallPath.otherCall(audio)
        val dnd = nm != null && nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val ringerMode = audio.ringerMode
        val headphones = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_USB_HEADSET,
            ) || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val hour = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).hour
        val dialer = if (pkg.isNotEmpty()) {
            try {
                context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val quietHoursNow = active.isQuietHour(hour)
        val cooldownOk = ignoreCooldown || active.allowed(hour, ignoreCooldown = false)
        return VoiceContext(
            paymentMode = AndroidPlatform.paymentOn(context),
            hasApiKey = jarvis.apiKey.value != null,
            quietUntilActive = QuietMode.on(context),
            activeRunning = !needActive || ActiveModeService.running,
            aloudAtAll = active.speakAloud.aloudAtAll,
            speakerOk = active.speakWithoutHeadphones,
            speakWhenLocked = active.speakWhenLocked,
            speakOnCalls = active.speakOnCalls,
            privateAloud = active.privateAloud,
            quietHoursNow = quietHoursNow,
            cooldownOk = cooldownOk,
            chimesEnabled = active.chimes,
            ringing = ringing,
            inCall = inCall,
            dnd = dnd,
            silentRinger = ringerMode == AudioManager.RINGER_MODE_SILENT,
            notOnRing = ringerMode != AudioManager.RINGER_MODE_NORMAL,
            mediaPlaying = audio.isMusicActive,
            screenOn = screenOn,
            locked = locked,
            headphones = headphones,
            dialerOpen = pkg.isNotEmpty() && pkg == dialer,
            coachSpeaksFirst = active.coachSpeaksFirst,
            micPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            speechModelReady = WakeListener.Models.ready(context) && PhoneAbilitiesController.savedLoadFailure(context) == null,
            mediaVolumeZero = audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0,
            coachServiceRunning = CoachVoiceService.activeInstance() != null,
        )
    }

    /** Convenience for [A11yReminders]: checks whether [atMs] falls inside the user's configured quiet hours. */
    fun isQuietHourAt(context: Context, atMs: Long): Boolean {
        val hour = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).hour
        return AndroidPlatform.jarvis(context).active.isQuietHour(hour)
    }

    /** Convenience for [A11yReminders]: finds the start of the next non-quiet hour at or after [atMs]. */
    fun nextQuietEndMs(context: Context, atMs: Long): Long {
        val active = AndroidPlatform.jarvis(context).active
        val zone = ZoneId.systemDefault()
        val zdt = Instant.ofEpochMilli(atMs).atZone(zone)
        if (!active.isQuietHour(zdt.hour)) return atMs
        var cursor = zdt.withMinute(0).withSecond(0).withNano(0)
        repeat(24) {
            cursor = cursor.plusHours(1)
            if (!active.isQuietHour(cursor.hour)) return cursor.toInstant().toEpochMilli()
        }
        return atMs + 60 * 60_000L
    }
}
