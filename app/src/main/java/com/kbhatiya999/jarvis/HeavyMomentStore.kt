package com.kbhatiya999.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.memory.HeavyGate
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.HeavyMoment
import com.kbhatiya999.jarvis.domain.HelpKind
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * 145/40.116 Phone-only state and helpers for the offline heavy-moment safeguard.
 *
 * Privacy rule: triggering words are NEVER written to prefs, logs, memory, chat, tasks,
 * reminders, cloud backup, or any model. When triggered from background voice or a notification
 * reply, the draft is kept across process death ONLY in `noBackupFilesDir/heavy_draft.txt`
 * (read by nothing else) and deleted as soon as it is loaded into the input box, dismissed, or used.
 */
object HeavyMomentStore {
    private const val PREFS = "jarvis_heavy_moment"
    private const val KEY_TRUSTED_NAME = "trusted_name"
    private const val KEY_TRUSTED_NUMBER = "trusted_number"
    private const val KEY_TRUSTED_DONE = "trusted_card_done"
    private const val KEY_PAUSE_UNTIL = "pause_until_ms"
    private const val DRAFT_FILE = "heavy_draft.txt"
    private const val SUPPORT_CHANNEL = "jarvis_heavy_support"
    private const val SUPPORT_NOTIF_ID = 4901

    data class TrustedPerson(val name: String, val number: String)

    // In-memory UI state only (never persisted except temporary draft file for background triggers).
    var isOpen by mutableStateOf(false)
        private set
    var triggerWords by mutableStateOf("")
        private set
    var openedFromButton by mutableStateOf(false)
        private set
    /** 148/1.1 What the words asked for; null on the Help now button. */
    var kind by mutableStateOf<HelpKind?>(null)
        private set
    var draftSignal by mutableIntStateOf(0)
        private set
    var pendingDraftText by mutableStateOf<String?>(null)
        private set
    var clearDraftSignal by mutableIntStateOf(0)
        private set
    var clearDraftMatch by mutableStateOf("")
        private set
    var revision by mutableIntStateOf(0)
        private set

    private var continueAction: ((String) -> Unit)? = null
    private var defaultContinueHandler: ((String) -> Unit)? = null
    private val bypassLock = Any()
    private var activeBypassWords: String? = null
    private var activeTts: TextToSpeech? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun draftFile(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, DRAFT_FILE)

    private fun saveDraftFile(context: Context, text: String) {
        runCatching {
            val f = draftFile(context)
            f.writeText(text)
        }
    }

    private fun readDraftFile(context: Context): String? = runCatching {
        val f = draftFile(context)
        if (f.isFile) f.readText().takeIf { it.isNotBlank() } else null
    }.getOrNull()

    private fun clearDraftFile(context: Context) {
        runCatching { draftFile(context).delete() }
    }

    /** Optional fallback handler (registered by [JarvisViewModel]) so "I didn't mean that" sends words from background voice/notification reply. */
    fun registerContinueHandler(handler: ((String) -> Unit)?) {
        defaultContinueHandler = handler
    }

    fun trustedPerson(context: Context): TrustedPerson? {
        val p = prefs(context)
        val number = p.getString(KEY_TRUSTED_NUMBER, null)?.trim().orEmpty()
        if (number.isEmpty()) return null
        val name = p.getString(KEY_TRUSTED_NAME, null)?.trim().orEmpty().ifEmpty { number }
        return TrustedPerson(name = name, number = number)
    }

    fun saveTrustedPerson(context: Context, person: TrustedPerson) {
        val cleanNumber = person.number.trim()
        if (cleanNumber.isEmpty()) return
        val cleanName = person.name.trim().ifEmpty { cleanNumber }
        prefs(context).edit()
            .putString(KEY_TRUSTED_NAME, cleanName)
            .putString(KEY_TRUSTED_NUMBER, cleanNumber)
            .putBoolean(KEY_TRUSTED_DONE, true)
            .apply()
        revision++
    }

    fun clearTrustedPerson(context: Context) {
        prefs(context).edit()
            .remove(KEY_TRUSTED_NAME)
            .remove(KEY_TRUSTED_NUMBER)
            .apply()
        revision++
    }

    fun isTrustedCardDone(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TRUSTED_DONE, false) || trustedPerson(context) != null

    fun markTrustedCardDone(context: Context) {
        prefs(context).edit().putBoolean(KEY_TRUSTED_DONE, true).apply()
        revision++
    }

    fun pauseUntilMs(context: Context): Long =
        prefs(context).getLong(KEY_PAUSE_UNTIL, 0L)

    fun isCoachingPaused(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean =
        HeavyMoment.isCoachingPaused(pauseUntilMs(context), nowMs)

    private fun setPause24h(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val until = HeavyMoment.pauseUntilMs(nowMs)
        prefs(context).edit().putLong(KEY_PAUSE_UNTIL, until).apply()
        runCatching { AndroidPlatform.jarvis(context.applicationContext).memory.settings.heavyPauseUntilMs = until }
        revision++
    }

    /** True ONLY while synchronously re-running [rawWords] after tapping "I didn't mean that". */
    fun isCurrentlyBypassed(rawWords: String): Boolean {
        val clean = rawWords.trim()
        if (clean.isEmpty()) return false
        synchronized(bypassLock) {
            return activeBypassWords == clean
        }
    }

    /** True if [rawWords] should open the heavy-moment screen (without opening it yet). */
    fun shouldIntercept(rawWords: String): Boolean {
        val clean = rawWords.trim()
        if (clean.isEmpty()) return false
        if (isCurrentlyBypassed(clean)) return false
        return DistressCheck.isHeavy(clean)
    }

    /**
     * Checks [rawWords] with [DistressCheck.isHeavy] and, when matched (and not bypassed),
     * opens the offline heavy-moment screen without touching any model, memory, or disk store.
     * When [launchActivity] is true (background voice / notification reply), also posts a
     * high-priority support notification with neutral lock-screen text and ACTION_DIAL actions.
     *
     * Returns true when intercepted (caller MUST stop immediately).
     */
    fun triggerIfHeavy(
        context: Context,
        rawWords: String,
        fromVoice: Boolean = false,
        putInDraft: Boolean = false,
        launchActivity: Boolean = false,
        onContinue: ((String) -> Unit)? = null,
    ): Boolean {
        val clean = rawWords.trim()
        val found = DistressCheck.kindOf(clean) ?: return false
        if (isCurrentlyBypassed(clean)) return false

        val app = context.applicationContext
        triggerWords = clean
        kind = found
        openedFromButton = false
        continueAction = onContinue
        if (putInDraft) {
            pendingDraftText = clean
            saveDraftFile(app, clean)
            draftSignal++
        }
        isOpen = true

        if (fromVoice) {
            speakDeviceTts(app, HeavyMoment.spokenMessage(found, supportLines(app).emergencyNumber))
        }
        if (launchActivity) {
            postSupportNotification(app)
            runCatching {
                val intent = Intent(app, MainActivity::class.java)
                    // CLEAR_TOP: from another task (CardSayActivity) this must reuse the open app, not stack a second one
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_HEAVY_MOMENT, true)
                app.startActivity(intent)
            }
        }
        return true
    }

    /** Called when opening from the fallback support notification (survives process death). */
    fun openFromNotification(context: Context) {
        val app = context.applicationContext
        if (triggerWords.isBlank()) {
            val saved = readDraftFile(app)
            if (!saved.isNullOrBlank()) {
                triggerWords = saved
                kind = DistressCheck.kindOf(saved)
                pendingDraftText = saved
                draftSignal++
                openedFromButton = false
            } else if (!isOpen) {
                openedFromButton = true
                kind = null
            }
        }
        isOpen = true
        cancelSupportNotification(app)
    }

    /** Opens the always-available Help now screen (does not alter drafts or pause coaching yet). */
    fun openHelpNow() {
        triggerWords = ""
        kind = null
        openedFromButton = true
        continueAction = null
        isOpen = true
    }

    /** Clears pending draft injection once [RedrawBar] has pulled the text into its input box. */
    fun consumePendingDraft(context: Context): String? {
        val text = pendingDraftText ?: readDraftFile(context)
        pendingDraftText = null
        clearDraftFile(context)
        return text
    }

    fun requestClearDraft(words: String) {
        val clean = words.trim()
        if (clean.isNotEmpty()) {
            clearDraftMatch = clean
            clearDraftSignal++
        }
    }

    /** "Not now" or Back: return with words intact, no follow-up, pause persona & coaching 24 h. */
    fun dismissNotNow(context: Context) {
        val fromButton = openedFromButton
        val pauses = HeavyMoment.pausesCoaching(kind)
        stopTts()
        cancelSupportNotification(context)
        isOpen = false
        triggerWords = ""
        openedFromButton = false
        continueAction = null
        kind = null
        if (!fromButton && pauses) {
            setPause24h(context)
        }
    }

    /** "I didn't mean that": close screen, clear draft bar so it cannot send twice, and carry on normally once. */
    fun proceedNormally(context: Context) {
        val words = triggerWords.ifBlank { readDraftFile(context).orEmpty() }
        val next = continueAction ?: defaultContinueHandler
        stopTts()
        cancelSupportNotification(context)
        clearDraftFile(context)
        pendingDraftText = null
        isOpen = false
        triggerWords = ""
        openedFromButton = false
        continueAction = null
        kind = null
        val clean = words.trim()
        if (clean.isNotEmpty()) {
            requestClearDraft(clean)
            synchronized(bypassLock) { activeBypassWords = clean }
            try {
                next?.invoke(words)
            } finally {
                synchronized(bypassLock) { activeBypassWords = null }
            }
        }
    }

    /** High-priority neutral fallback notification (zero user words anywhere). */
    private fun postSupportNotification(app: Context) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(SUPPORT_CHANNEL, HeavyMoment.SUPPORT_CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            description = HeavyMoment.SUPPORT_CHANNEL_DESCRIPTION
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
        val openPi = PendingIntent.getActivity(
            app,
            SUPPORT_NOTIF_ID,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_HEAVY_MOMENT, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lines = supportLines(app)
        val trusted = trustedPerson(app)
        val urgent = HeavyMoment.isUrgent(kind)
        // Abuse keeps the neutral title: someone else may be looking at the lock screen.
        val title = if (kind == HelpKind.MEDICAL) HeavyMoment.URGENT_NOTIFICATION_TITLE else HeavyMoment.SUPPORT_NOTIFICATION_TITLE
        val builder = NotificationCompat.Builder(app, SUPPORT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(HeavyMoment.SUPPORT_NOTIFICATION_BODY)
            .setContentIntent(openPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(app, SUPPORT_CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(HeavyMoment.SUPPORT_NOTIFICATION_BODY)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(openPi)
                    .setAutoCancel(true)
                    .build(),
            )
            .setAutoCancel(true)

        val helpNumber = lines.helpNumber
        val helpLabel = HeavyMoment.callHelpLabel(lines)
        if (!urgent && lines.isKnown && helpNumber != null && helpLabel != null) {
            val dialPi = PendingIntent.getActivity(
                app,
                SUPPORT_NOTIF_ID + 1,
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:${HeavyMoment.dialDigits(helpNumber)}")),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, helpLabel, dialPi)
        } else {
            val dialPi = PendingIntent.getActivity(
                app,
                SUPPORT_NOTIF_ID + 1,
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:${lines.emergencyDial}")),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val label = if (urgent) HeavyMoment.callEmergencyLabel(lines.emergencyNumber) else HeavyMoment.TRY_112_LABEL
            builder.addAction(0, label, dialPi)
        }
        if (trusted != null) {
            val trustedPi = PendingIntent.getActivity(
                app,
                SUPPORT_NOTIF_ID + 2,
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:${HeavyMoment.dialDigits(trusted.number)}")),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, HeavyMoment.callTrustedLabel(trusted.name), trustedPi)
        }

        runCatching { nm.notify(SUPPORT_NOTIF_ID, builder.build()) }
    }

    private fun cancelSupportNotification(context: Context) {
        runCatching {
            context.applicationContext.getSystemService(NotificationManager::class.java)?.cancel(SUPPORT_NOTIF_ID)
        }
    }

    fun supportLines(context: Context): HeavyMoment.SupportLines {
        val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val networkIso = runCatching { tm?.networkCountryIso }.getOrNull()
        val simIso = runCatching { tm?.simCountryIso }.getOrNull()
        val localeIso = runCatching { Locale.getDefault().country }.getOrNull()
        val code = HeavyMoment.chooseCountryCode(networkIso, simIso, localeIso)
        return HeavyMoment.linesForCountry(code)
    }

    /** System phone picker intent (no READ_CONTACTS permission needed). */
    fun pickTrustedPhoneIntent(): Intent =
        Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)

    /** Reads the selected contact's display name and phone number from an ACTION_PICK result URI. */
    fun readPickedPhone(context: Context, uri: Uri?): TrustedPerson? {
        if (uri == null) return null
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val num = if (numIdx >= 0) c.getString(numIdx)?.trim().orEmpty() else ""
                if (num.isEmpty()) return null
                val name = if (nameIdx >= 0) c.getString(nameIdx)?.trim().orEmpty() else ""
                TrustedPerson(name = name.ifEmpty { num }, number = num)
            }
        }.getOrNull()
    }

    /** Opens the phone dialer without CALL_PHONE permission. */
    fun dial(context: Context, displayOrRawNumber: String) {
        val digits = HeavyMoment.dialDigits(displayOrRawNumber)
        if (digits.isEmpty()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * 145/40.128 Opens the phone's messages app with [HeavyMoment.TEXT_TRUSTED_BODY] typed and unsent
     * (no SEND_SMS permission, never mentions Jarvis, nothing sent or followed up).
     * Returns false when no app can open it.
     */
    fun openMessages(context: Context, displayOrRawNumber: String): Boolean {
        val digits = HeavyMoment.dialDigits(displayOrRawNumber)
        if (digits.isEmpty()) return false
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$digits"))
                    .putExtra("sms_body", HeavyMoment.TEXT_TRUSTED_BODY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
    }

    private fun stopTts() {
        runCatching { activeTts?.stop(); activeTts?.shutdown() }
        activeTts = null
    }

    private fun speakDeviceTts(app: Context, message: String) {
        stopTts()
        var holder: TextToSpeech? = null
        val tts = TextToSpeech(app) { status ->
            val engine = holder ?: return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                runCatching {
                    val utteranceId = "heavy-${UUID.randomUUID()}"
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) {
                            if (activeTts === engine) stopTts()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            if (activeTts === engine) stopTts()
                        }
                    })
                    engine.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                }
            } else {
                if (activeTts === engine) stopTts()
            }
        }
        holder = tts
        activeTts = tts
    }
}
