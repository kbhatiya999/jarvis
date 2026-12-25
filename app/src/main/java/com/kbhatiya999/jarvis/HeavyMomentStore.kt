package com.kbhatiya999.jarvis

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
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.HeavyMoment
import java.util.Locale
import java.util.UUID

/**
 * 145/40.116 Phone-only state and helpers for the offline heavy-moment safeguard.
 *
 * Privacy rule: triggering words are NEVER written to prefs, logs, memory, chat, tasks,
 * reminders, or any model. Only the trusted person (optional), card-dismissed flag, and
 * 24-hour coaching-pause timestamp are persisted locally in MODE_PRIVATE prefs.
 */
object HeavyMomentStore {
    private const val PREFS = "jarvis_heavy_moment"
    private const val KEY_TRUSTED_NAME = "trusted_name"
    private const val KEY_TRUSTED_NUMBER = "trusted_number"
    private const val KEY_TRUSTED_DONE = "trusted_card_done"
    private const val KEY_PAUSE_UNTIL = "pause_until_ms"

    data class TrustedPerson(val name: String, val number: String)

    // In-memory UI state only (never persisted).
    var isOpen by mutableStateOf(false)
        private set
    var triggerWords by mutableStateOf("")
        private set
    var openedFromButton by mutableStateOf(false)
        private set
    var draftSignal by mutableIntStateOf(0)
        private set
    var pendingDraftText by mutableStateOf<String?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set

    private var continueAction: ((String) -> Unit)? = null
    private val bypassLock = Any()
    private var activeBypassWords: String? = null
    private var activeTts: TextToSpeech? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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

    /** True while synchronously re-running [rawWords] after the person tapped "I didn't mean that". */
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
        if (clean.isEmpty() || !DistressCheck.isHeavy(clean)) return false
        if (isCurrentlyBypassed(clean)) return false

        val app = context.applicationContext
        triggerWords = clean
        openedFromButton = false
        continueAction = onContinue
        if (putInDraft) {
            pendingDraftText = clean
            draftSignal++
        }
        isOpen = true

        if (fromVoice) {
            speakDeviceTts(app, HeavyMoment.MESSAGE)
        }
        if (launchActivity) {
            runCatching {
                val intent = Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_HEAVY_MOMENT, true)
                app.startActivity(intent)
            }
        }
        return true
    }

    /** Opens the always-available Help now screen (does not alter drafts or pause coaching yet). */
    fun openHelpNow() {
        triggerWords = ""
        openedFromButton = true
        continueAction = null
        isOpen = true
    }

    /** Clears pending draft injection once [RedrawBar] has pulled the text into its input box. */
    fun consumePendingDraft(): String? {
        val text = pendingDraftText
        pendingDraftText = null
        return text
    }

    /** "Not now" or Back: return with words intact, no follow-up, pause persona & coaching 24 h. */
    fun dismissNotNow(context: Context) {
        val fromButton = openedFromButton
        stopTts()
        isOpen = false
        triggerWords = ""
        openedFromButton = false
        continueAction = null
        if (!fromButton) {
            setPause24h(context)
        }
    }

    /** "I didn't mean that": close screen and carry on normally once with those exact words. */
    fun proceedNormally() {
        val words = triggerWords
        val next = continueAction
        stopTts()
        isOpen = false
        triggerWords = ""
        openedFromButton = false
        continueAction = null
        val clean = words.trim()
        if (clean.isNotEmpty()) {
            synchronized(bypassLock) { activeBypassWords = clean }
            try {
                next?.invoke(words)
            } finally {
                synchronized(bypassLock) { activeBypassWords = null }
            }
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
