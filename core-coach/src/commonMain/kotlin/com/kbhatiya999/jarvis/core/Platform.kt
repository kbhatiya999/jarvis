package com.kbhatiya999.jarvis.core

/** What each app (Android, iOS) provides to the shared Jarvis logic. */
interface Platform {
    /** A small key-value store (SharedPreferences / UserDefaults), one per namespace. */
    fun store(namespace: String): KeyValueStore

    /** Secrets (Keystore-encrypted prefs / Keychain): "api_key", "identity_private". */
    val secrets: KeyValueStore

    fun readFile(name: String): String?

    /** Replaces the file atomically. */
    fun writeFile(name: String, text: String)

    /** Appends [text] to the file (creating it if missing). Default falls back to read+write so existing platforms keep compiling. */
    fun appendFile(name: String, text: String) {
        writeFile(name, readFile(name).orEmpty() + text)
    }

    fun deleteFile(name: String)

    /** Shows a notification about an incoming message. */
    fun notify(title: String, text: String)

    /** 145/5.2 [notify] for something private: nothing of it shows on a locked phone. */
    fun notifyPrivate(title: String, text: String) = notify(title, text)

    /** 145/40.117 [notify] for a dated reminder the person set themself: still rings inside quiet hours (respects DND). 148/2.1 [aboutId] is what it can be answered about. */
    fun notifyReminder(title: String, text: String, sensitive: Boolean = false, aboutId: String? = null) =
        if (sensitive) notifyPrivate(title, text) else notify(title, text)

    /** 145/40.123 True on platforms that post a Done/Later notice even when a typed reminder was spoken (Android). */
    val postsTypedReminderNotices: Boolean get() = false

    /** 145/40.123 [notifyReminder] for a typed reminder (`aboutId == null`): carries its stable [id] and posts with Done / Later actions. */
    fun notifyTypedReminder(id: String, text: String, sensitive: Boolean = false) =
        notifyReminder("Reminder", text, sensitive)

    /** 145/40.137 True when the spoken coach turn already owns the notice for this reminder (avoids ringing twice). */
    fun coachHandlesReminder(id: String): Boolean = false

    /** A fresh audio device for one voice session. */
    /** Audio for one session. [speakOnly]: no mic, and mix with (duck) other audio, e.g. an iPhone check-in from the background. */
    fun createAudio(speakOnly: Boolean): AudioIO

    fun nowMillis(): Long
    fun log(message: String)
}

interface KeyValueStore {
    fun get(key: String): String?

    /** null removes the key. */
    fun set(key: String, value: String?)
}

/**
 * Mic and speaker for a voice session. Capture delivers 16 kHz mono 16-bit PCM chunks (on any
 * thread); play takes 24 kHz mono 16-bit PCM. All methods may be called from any thread.
 */
interface AudioIO {
    fun startCapture(onChunk: (ByteArray) -> Unit)
    fun stopCapture()
    fun play(pcm: ByteArray)

    /** Drops queued audio (the user interrupted). */
    fun flush()

    /** How much queued audio is still to be heard, in milliseconds. */
    fun remainingMs(): Long
    fun shutdown()
}

/**
 * 111/1.9 Optional capability for an [AudioIO] that speaks from text deltas instead of playing
 * raw 24 kHz PCM (for example, through an on-device voice converter). Kept separate from [AudioIO]
 * so existing implementations (including iOS Swift) remain unchanged.
 */
interface SpeechFromText {
    val speaksFromText: Boolean
    fun speakText(delta: String)
    fun endOfSpeech()
}
