package com.kbhatiya999.jarvis

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.combo.PersonaCombo
import com.kbhatiya999.jarvis.core.persona.combo.PersonaCombos
import com.kbhatiya999.jarvis.persona.PersonaPackStore
import java.io.File

/**
 * 112/1.1 A reminder shown over whatever is open: one stored persona combo, the reminder's words, and three buttons. It is a window only while it is
 * on screen, never in Payment mode or on a locked screen. Sound follows the same rules as Jarvis speaking up; when held back, "Hear it" plays on a tap.
 */
object ReminderCard {
    private const val TAG = "ReminderCard"
    private const val PREFS = "jarvis_reminder_card"
    private const val KEY_TURN = "turn"
    private const val SHOW_MS = 20_000L
    private const val MAX_SHOW_MS = 60_000L
    private const val SOUND_DELAY_MS = 700L // let the notification's own sound finish

    private val main = Handler(Looper.getMainLooper())
    private var shown: View? = null
    private var player: MediaPlayer? = null
    private var speaking = false
    private val close = Runnable { dismiss() }

    fun allowed(context: Context): Boolean = SystemSettings.canDrawOverlays(context)

    /** Why no card can be shown, or null after asking for it. */
    fun show(context: Context, title: String, body: String): String? {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return "Payment mode is on"
        if (!allowed(app)) return "Turn on \"Show over other apps\" in Permissions"
        if (app.getSystemService(PowerManager::class.java)?.isInteractive != true) return "The screen is off"
        if (app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return "The phone is locked"
        val combos = combos(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val turn = prefs.getInt(KEY_TURN, 0)
        val combo = PersonaCombos.pick(combos, turn) ?: return "This persona has no stored pictures or videos"
        prefs.edit().putInt(KEY_TURN, turn + 1).apply()
        main.post { attach(app, combo, title, body) }
        return null
    }

    fun dismiss() {
        main.post {
            main.removeCallbacks(close)
            stopSound()
            shown?.let { view -> runCatching { view.context.getSystemService(WindowManager::class.java).removeView(view) } }
            shown = null
        }
    }

    private fun combos(context: Context): List<PersonaCombo<Uri>> {
        val settings = AndroidPlatform.jarvis(context).memory.settings
        val plugin = settings.activePersonaPlugin()
        val store = PersonaPackStore(context)
        val manifest = store.manifest(plugin.id)
        val dir = store.dir(plugin.id)
        fun files(names: List<String>): List<File> = if (dir == null) emptyList() else names.map { File(dir, it) }.filter { it.isFile }
        val clips = files(manifest?.clips?.map { it.file }.orEmpty())
        val videos = clips.filter { it.extension.lowercase() == "mp4" }
        val moving = clips - videos.toSet()
        val gifs = PersonaGifVault.entriesFor(context, plugin.id, com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.RANDOM_STAGE, settings.personaGifFolder(plugin.id))
            .mapNotNull { it.contentUri }
        val pictures = gifs + (moving + files(manifest?.stills?.map { it.file }.orEmpty())).map(Uri::fromFile)
        val audios = files(manifest?.audio?.map { it.file }.orEmpty()).map(Uri::fromFile) +
            PersonaAudioVault.listClips(context, plugin.id, settings.personaAudioFolder(plugin.id)).mapNotNull { it.contentUri }
        return PersonaCombos.of(videos.map(Uri::fromFile), pictures, audios, plugin.audio?.sampleCatchphrases.orEmpty())
    }

    /** The same policy Jarvis uses to speak up, without needing active mode, plus not-on-ring and media playing. */
    private fun heldBack(context: Context): String? {
        val d = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(com.kbhatiya999.jarvis.core.VoiceKind.CARD_SOUND),
            VoiceSnapshot.of(context, needActive = false),
        )
        return if (d.allowed) null else d.reason // 116/1.1
    }

    private fun attach(context: Context, combo: PersonaCombo<Uri>, title: String, body: String) {
        dismiss()
        main.post {
            val dp = context.resources.displayMetrics.density
            fun px(v: Int) = (v * dp).toInt()
            val why = heldBack(context)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(14), px(14), px(14), px(10))
                background = GradientDrawable().apply { setColor(0xF2141417.toInt()); cornerRadius = px(20).toFloat() }
            }
            fun text(s: String, size: Float, color: Int = Color.WHITE) = TextView(context).apply { text = s; textSize = size; setTextColor(color); setPadding(0, px(8), 0, 0) }

            val media = FrameLayout(context)
            var video: VideoView? = null
            if (combo is PersonaCombo.Video) {
                video = VideoView(context).apply {
                    setVideoURI(combo.video)
                    setOnPreparedListener { mp -> if (why != null) mp.setVolume(0f, 0f); mp.isLooping = false; start() }
                    setOnCompletionListener { later(2_000L) }
                }
                media.addView(video, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            } else {
                val picture = if (combo is PersonaCombo.PictureAudio) combo.picture else (combo as PersonaCombo.PictureLine).picture
                media.addView(picture(context, picture), FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            card.addView(media, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(220)))
            card.addView(text(title, 18f))
            if (body.isNotBlank() && body != title) card.addView(text(body, 14f, 0xFFD0D0D6.toInt()))
            if (combo is PersonaCombo.PictureLine) card.addView(text("“${combo.line}”", 15f, 0xFFFFD98A.toInt()))

            val buttons = LinearLayout(context).apply { gravity = Gravity.END }
            fun button(label: String, onClick: () -> Unit) = buttons.addView(Button(context).apply { text = label; setOnClickListener { onClick() } })
            if (why != null) button("Hear it") {
                if (com.kbhatiya999.jarvis.core.VoicePolicy.decide(
                        com.kbhatiya999.jarvis.core.VoiceRequest(com.kbhatiya999.jarvis.core.VoiceKind.TAPPED),
                        VoiceSnapshot.of(context, needActive = false),
                    ).allowed
                ) {
                    if (combo is PersonaCombo.Video) video?.let { v -> v.setVideoURI(combo.video); v.setOnPreparedListener { it.setVolume(1f, 1f); v.start() } }
                    else sound(context, combo)
                    later(MAX_SHOW_MS)
                }
            }
            // T95 not now says when it comes back, one tap each
            val notNow = LinearLayout(context).apply { gravity = Gravity.END } // its own row: six buttons do not fit one
            comeBack(System.currentTimeMillis()).forEach { (label, at) ->
                notNow.addView(Button(context).apply {
                    text = label
                    setOnClickListener {
                        AndroidPlatform.jarvis(context).agent.timedReminders.armForStep(title, at, null, "card-snooze")
                        dismiss()
                    }
                })
            }
            card.addView(notNow)
            button("Open") {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                dismiss()
            }
            button("Close") { dismiss() }
            card.addView(buttons)

            val frame = FrameLayout(context).apply {
                setPadding(px(10), px(36), px(10), 0)
                addView(card, FrameLayout.LayoutParams(minOf(px(420), context.resources.displayMetrics.widthPixels - px(20)), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
            try {
                context.getSystemService(WindowManager::class.java).addView(frame, params)
                shown = frame
                later(SHOW_MS)
                if (why == null && combo !is PersonaCombo.Video) main.postDelayed({ if (shown === frame) sound(context, combo) }, SOUND_DELAY_MS)
                if (why != null) JarvisLog.i(TAG, "shown without sound: $why")
            } catch (e: Exception) {
                JarvisLog.w(TAG, "could not show the reminder card", e)
            }
        }
    }

    private fun picture(context: Context, uri: Uri): ImageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 1280) decoder.setTargetSampleSize(longest / 960)
                }
                setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.start()
            } else {
                context.contentResolver.openInputStream(uri)?.use { setImageBitmap(BitmapFactory.decodeStream(it)) }
            }
        } catch (e: Exception) {
            JarvisLog.w(TAG, "could not read a persona picture: ${e.message}")
        } catch (e: OutOfMemoryError) {
            JarvisLog.w(TAG, "persona picture too large", e)
        }
    }

    private fun sound(context: Context, combo: PersonaCombo<Uri>) {
        stopSound()
        when (combo) {
            is PersonaCombo.PictureAudio -> try {
                player = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    setDataSource(context, combo.audio)
                    setOnCompletionListener { later(3_000L) }
                    prepare()
                    start()
                    later(maxOf(SHOW_MS, duration + 3_000L))
                }
            } catch (e: Exception) {
                JarvisLog.w(TAG, "could not play a persona recording: ${e.message}")
            }
            is PersonaCombo.PictureLine -> {
                speaking = true
                val spec = AndroidPlatform.jarvis(context).memory.settings.activePersonaPlugin().audio
                Speaker.say(context, combo.line, rate = spec?.ttsRate ?: 1f, pitch = spec?.ttsPitch ?: 1f, utteranceId = "reminder-card") { _, _ -> speaking = false }
            }
            is PersonaCombo.Video -> Unit
        }
    }

    private fun later(ms: Long) {
        main.removeCallbacks(close)
        main.postDelayed(close, ms.coerceAtMost(MAX_SHOW_MS))
    }

    private fun stopSound() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        if (speaking) Speaker.stop()
        speaking = false
    }
}

/** T95 When "not now" can bring a reminder back, each said as a time: in 15 minutes, this evening (before it has started), tomorrow morning. */
internal fun comeBack(now: Long): List<Pair<String, Long>> {
    fun at(daysOn: Int, hour: Int) = java.util.Calendar.getInstance().apply {
        timeInMillis = now
        add(java.util.Calendar.DAY_OF_MONTH, daysOn)
        set(java.util.Calendar.HOUR_OF_DAY, hour)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
    }.timeInMillis
    val soon = now + 15 * 60_000L
    val clock = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    return listOfNotNull(
        "Back at ${clock.format(java.util.Date(soon))}" to soon,
        at(0, 18).takeIf { it > soon }?.let { "This evening" to it },
        "Tomorrow 9 am" to at(1, 9),
    )
}
