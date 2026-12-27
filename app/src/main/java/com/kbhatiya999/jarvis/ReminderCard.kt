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
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import android.window.OnBackInvokedDispatcher
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.combo.PersonaCombo
import com.kbhatiya999.jarvis.core.persona.combo.PersonaCombos
import com.kbhatiya999.jarvis.domain.FullScreenRule
import com.kbhatiya999.jarvis.persona.PersonaPackStore
import java.io.File

/**
 * 112/1.1 A reminder shown over whatever is open: the words and Done, Open, Not now, Close. A window only while on screen, never in Payment mode or on
 * a locked screen. T114: a small picture only with Fan extras on, and sound only on Play. T119: the same words filling the screen when the rule allows.
 */
object ReminderCard {
    private const val TAG = "ReminderCard"
    private const val PREFS = "jarvis_reminder_card"
    private const val KEY_TURN = "turn"
    private const val SHOW_MS = 20_000L
    private const val MAX_SHOW_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    private var shown: View? = null
    private var player: MediaPlayer? = null
    private val close = Runnable { dismiss() }
    private var pendingUrgent: PendingUrgent? = null

    private data class PendingUrgent(
        val title: String,
        val body: String,
        val itemId: String?,
        val notificationId: Int,
        val private: Boolean,
        val startedInApp: String?,
        val atMs: Long,
    )

    fun allowed(context: Context): Boolean = SystemSettings.canDrawOverlays(context)

    /** Why no card can be shown, or null after asking for it. [itemId] adds Done; [full] fills the screen (T119). */
    fun show(
        context: Context,
        title: String,
        body: String,
        itemId: String? = null,
        notificationId: Int = 0,
        private: Boolean = false,
        full: Boolean = false,
        urgent: Boolean = false,
        userSetReminder: Boolean = false,
    ): String? {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return "Stopped while paying"
        if (!userSetReminder && VoiceSnapshot.isQuietHourAt(app, System.currentTimeMillis())) return "Quiet hours"
        if (!allowed(app)) return "Turn on \"Show over other apps\" in Permissions"
        if (app.getSystemService(PowerManager::class.java)?.isInteractive != true) return "The screen is off"
        if (app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return "The phone is locked"
        if (urgent && FanExtras.busyForAlert(app)) return "In a call, driving or stopped while paying"
        if (urgent && !full) {
            buzz(app)
            pendingUrgent = PendingUrgent(title, body, itemId, notificationId, private, AppWatcher.front, System.currentTimeMillis())
        }
        val combo = if (!FanExtras.small(app, private)) null else {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val turn = prefs.getInt(KEY_TURN, 0)
            prefs.edit().putInt(KEY_TURN, turn + 1).apply()
            PersonaCombos.pick(combos(app), turn)
        }
        main.post { attach(app, combo, Item(title, body, itemId, notificationId), full, urgent) }
        return null
    }

    /** T114 (ADR-035): when the person leaves the app they were using, promote a waiting urgent card to full screen if allowed. */
    fun onFrontAppChanged(context: Context, newApp: String?) {
        val pending = pendingUrgent ?: return
        if (System.currentTimeMillis() - pending.atMs > 30 * 60_000L) { pendingUrgent = null; return }
        if (newApp == pending.startedInApp) return
        pendingUrgent = null
        val why = FanExtras.whyPlain(context, FullScreenRule.Kind.URGENT, pending.private, afterFinished = true)
        if (why == null) {
            show(context, pending.title, pending.body, pending.itemId, pending.notificationId, pending.private, full = true, urgent = true)
        }
    }

    private fun buzz(context: Context) {
        runCatching {
            val vib = context.getSystemService(android.os.Vibrator::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(220L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(220L)
            }
        }
    }

    private data class Item(val title: String, val body: String, val id: String?, val notificationId: Int)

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

    private fun attach(context: Context, combo: PersonaCombo<Uri>?, item: Item, full: Boolean, urgent: Boolean = false) {
        dismiss()
        main.post {
            val dp = context.resources.displayMetrics.density
            fun px(v: Int) = (v * dp).toInt()
            ThemeStore.init(context)
            val dark = Ui.palette.dark
            val ink = if (dark) Color.WHITE else 0xFF17171A.toInt()
            val faint = if (dark) 0xFFD0D0D6.toInt() else 0xFF55565E.toInt()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (full) Gravity.BOTTOM else Gravity.NO_GRAVITY
                setPadding(px(14), px(14), px(14), px(if (full) 24 else 10))
                background = GradientDrawable().apply { setColor(if (dark) 0xFF141417.toInt() else 0xFFFFFFFF.toInt()); if (!full) cornerRadius = px(20).toFloat() }
            }
            fun text(s: String, size: Float, color: Int = ink) = TextView(context).apply { text = s; textSize = size; setTextColor(color); setPadding(0, px(8), 0, 0) }

            var video: VideoView? = null
            if (combo != null) {
                val media = FrameLayout(context)
                if (combo is PersonaCombo.Video) {
                    video = VideoView(context).apply {
                        setVideoURI(combo.video)
                        setOnPreparedListener { mp -> mp.setVolume(0f, 0f); mp.isLooping = false; start() }
                    }
                    media.addView(video, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                } else {
                    val uri = if (combo is PersonaCombo.PictureAudio) combo.picture else (combo as PersonaCombo.PictureLine).picture
                    media.addView(picture(context, uri), FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                }
                card.addView(media, if (full) LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f) else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(110)))
            }
            card.addView(text(item.title, if (full) 24f else 18f))
            if (item.body.isNotBlank() && item.body != item.title) card.addView(text(item.body, if (full) 16f else 14f, faint))

            val taps = ArrayList<Button>()
            fun row() = LinearLayout(context).apply { gravity = Gravity.END }
            fun LinearLayout.button(label: String, onClick: () -> Unit) = Button(context).apply { text = label; setOnClickListener { onClick() } }.also { addView(it); taps += it }

            val extra = row()
            val frontPkg = AppWatcher.front?.takeIf { it.isNotBlank() && it != context.packageName }
            if (frontPkg != null) extra.button("Never over this app") {
                FanExtras.blockApp(context, frontPkg)
                dismiss()
            }
            if (combo is PersonaCombo.PictureAudio || combo is PersonaCombo.Video) extra.button("Play") {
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
            // T95 not now says when it comes back
            comeBack(System.currentTimeMillis()).take(if (full) 1 else 2).forEach { (label, at) ->
                extra.button(if (full) "Not now: $label" else label) {
                    AndroidPlatform.jarvis(context).agent.timedReminders.armForStep(item.title, at, null, "card-snooze")
                    dismiss()
                }
            }
            card.addView(extra)
            val buttons = row()
            buttons.button("Close") { dismiss() }
            buttons.button("Open") {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                dismiss()
            }
            item.id?.let { id ->
                buttons.button("Done") {
                    context.sendBroadcast(ReminderActions.doneIntent(context, id, item.notificationId))
                    dismiss()
                    if (full) finished(context, item.title)
                }
            }
            card.addView(buttons)

            val frame = FrameLayout(context).apply {
                if (full) addView(card, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT) else {
                    setPadding(px(10), px(36), px(10), 0)
                    addView(card, FrameLayout.LayoutParams(minOf(px(420), context.resources.displayMetrics.widthPixels - px(20)), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
                }
            }
            present(context, frame, full, if (full) SHOW_MS else MAX_SHOW_MS.coerceAtMost(SHOW_MS), taps)
            if (shown === frame && full) FanExtras.took(context, if (urgent) FullScreenRule.Kind.URGENT else FullScreenRule.Kind.DUE)
        }
    }

    /** T120 a tick after your own Done on a full-screen reminder, once a day; it leaves by itself. */
    private fun finished(context: Context, title: String) {
        if (FanExtras.whyPlain(context, FullScreenRule.Kind.FINISHED, false) != null) return
        main.post {
            main.post {
                val view = TextView(context).apply {
                    text = "✓\n\nDone: $title"
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setBackgroundColor(0xFF10231A.toInt())
                    setOnClickListener { dismiss() }
                }
                present(context, view, true, 4_000L, emptyList())
                if (shown === view) FanExtras.took(context, FullScreenRule.Kind.FINISHED)
            }
        }
    }

    /** Puts [view] over other apps. A full one takes Back; taps are ignored for the first half second; it leaves by itself. */
    private fun present(context: Context, view: View, full: Boolean, stayMs: Long, taps: List<Button>) {
        val size = if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            if (full) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        if (full) {
            view.isFocusableInTouchMode = true
            view.setOnKeyListener { _, code, _ -> (code == KeyEvent.KEYCODE_BACK).also { if (it) dismiss() } }
        }
        try {
            context.getSystemService(WindowManager::class.java).addView(view, params)
            shown = view
            later(stayMs)
            if (full) {
                view.requestFocus()
                if (Build.VERSION.SDK_INT >= 33) view.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { dismiss() }
                taps.forEach { it.isEnabled = false }
                main.postDelayed({ taps.forEach { it.isEnabled = true } }, 500L)
            }
        } catch (e: Exception) {
            JarvisLog.w(TAG, "could not show the reminder card", e)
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
            is PersonaCombo.PictureLine -> Unit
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
