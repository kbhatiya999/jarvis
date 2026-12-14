package com.kbhatiya999.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.kbhatiya999.jarvis.core.JarvisLog
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.StealthMask
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android side of the shared Jarvis logic. Storage keeps the layout of earlier versions
 * (same SharedPreferences files, keys and Keystore aliases), so updating keeps your API key,
 * memory, contacts and Jarvis address.
 */
class AndroidPlatform private constructor(private val context: Context) : Platform {
    override fun store(namespace: String): KeyValueStore {
        val prefs = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)
        return object : KeyValueStore {
            override fun get(key: String) = prefs.getString(key, null)
            override fun set(key: String, value: String?) {
                prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
            }
        }
    }

    override val secrets: KeyValueStore = object : KeyValueStore {
        // api_key: prefs "jarvis_secure" (ct, iv), Keystore alias "jarvis_api_key".
        // identity_private: prefs "jarvis_identity" key "priv" as "iv.ct" (base64url), alias "jarvis_identity_key";
        //   the plaintext is the PKCS8 private key, which the shared code passes as base64url.
        override fun get(key: String): String? = try {
            when (key) {
                "api_key" -> {
                    val p = context.getSharedPreferences("jarvis_secure", Context.MODE_PRIVATE)
                    val ct = p.getString("ct", null) ?: return null
                    val iv = p.getString("iv", null) ?: return null
                    String(decrypt("jarvis_api_key", b64(iv, Base64.NO_WRAP), b64(ct, Base64.NO_WRAP)), Charsets.UTF_8)
                }
                "identity_private" -> {
                    val sealed = context.getSharedPreferences("jarvis_identity", Context.MODE_PRIVATE).getString("priv", null) ?: return null
                    val (iv, ct) = sealed.split(".", limit = 2)
                    Base64.encodeToString(decrypt("jarvis_identity_key", b64(iv, URL), b64(ct, URL)), URL)
                }
                // v3 memory: "neo4j_password", "groq_key", "openrouter_key": one Keystore key each, in their own prefs file.
                else -> {
                    val p = context.getSharedPreferences("jarvis_secure_v3", Context.MODE_PRIVATE)
                    val ct = p.getString("$key.ct", null) ?: return null
                    val iv = p.getString("$key.iv", null) ?: return null
                    String(decrypt("jarvis_secret_$key", b64(iv, Base64.NO_WRAP), b64(ct, Base64.NO_WRAP)), Charsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            null // e.g. restored from a backup on another device
        }

        override fun set(key: String, value: String?) {
            when (key) {
                "api_key" -> {
                    val p = context.getSharedPreferences("jarvis_secure", Context.MODE_PRIVATE).edit()
                    if (value == null) p.remove("ct").remove("iv").apply()
                    else {
                        val (iv, ct) = encrypt("jarvis_api_key", value.toByteArray(Charsets.UTF_8))
                        p.putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                            .putString("ct", Base64.encodeToString(ct, Base64.NO_WRAP)).apply()
                    }
                }
                "identity_private" -> {
                    val p = context.getSharedPreferences("jarvis_identity", Context.MODE_PRIVATE).edit()
                    if (value == null) p.remove("priv").apply()
                    else {
                        val (iv, ct) = encrypt("jarvis_identity_key", Base64.decode(value, URL))
                        p.putString("priv", Base64.encodeToString(iv, URL) + "." + Base64.encodeToString(ct, URL)).apply()
                    }
                }
                else -> {
                    val p = context.getSharedPreferences("jarvis_secure_v3", Context.MODE_PRIVATE).edit()
                    if (value == null) p.remove("$key.ct").remove("$key.iv").apply()
                    else {
                        val (iv, ct) = encrypt("jarvis_secret_$key", value.toByteArray(Charsets.UTF_8))
                        p.putString("$key.iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                            .putString("$key.ct", Base64.encodeToString(ct, Base64.NO_WRAP)).apply()
                    }
                }
            }
        }
    }

    override fun readFile(name: String): String? = File(context.filesDir, name).takeIf { it.exists() }?.readText()

    override fun writeFile(name: String, text: String) {
        val tmp = File(context.filesDir, "$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(File(context.filesDir, name))
    }

    override fun deleteFile(name: String) {
        File(context.filesDir, name).delete()
    }

    override fun notify(title: String, text: String) {
        val hidden = stealth // 76/8.1
        val shownTitle = if (hidden) StealthMask.NOTE_TITLE else title
        val shownText = if (hidden) StealthMask.NOTE_TEXT else text
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages from other Jarvises", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(shownTitle)
            .setContentText(shownText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shownText))
            .setSilent(hidden)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % 100_000).toInt() + 100, n)
    }

    override fun createAudio(speakOnly: Boolean): AudioIO {
        val audio = AndroidAudio(context) // active mode opens the mic itself
        // 76/8.1 voice talks the person starts play normally in Stealth Mode; only speakOnly / proactive talks stay silent
        return object : AudioIO by audio {
            override fun play(pcm: ByteArray) { if (!(stealth && speakOnly)) audio.play(pcm) }
        }
    }
    override fun nowMillis() = System.currentTimeMillis()
    override fun log(message: String) {
        JarvisLog.i("Platform", message)
    }

    private fun key(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(alias: String, data: ByteArray): Pair<ByteArray, ByteArray> {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(alias))
        return c.iv to c.doFinal(data)
    }

    private fun decrypt(alias: String, iv: ByteArray, ct: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, iv))
        return c.doFinal(ct)
    }

    private fun b64(s: String, flags: Int) = Base64.decode(s, flags)

    companion object {
        private const val CHANNEL = "messages"
        private const val URL = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

        /** The shared Jarvis for this process; safe to call from anywhere on the main thread. */
        fun jarvis(context: Context): Jarvis {
            AppLog.init(context)
            return Jarvis.setUp(AndroidPlatform(context.applicationContext)).also {
                it.languageCode = AppLog.languageCode()
                AgentAndroid.attach(context, it.agent)
                if (it.memory.handOffHost == null) it.memory.handOffHost = GeminiHandOff(context.applicationContext, { it.memory.settings.webEmail() }, { it.memory.settings.handOffInBrowser }, { it.memory.settings.geminiFillMode }, { it.memory.settings.geminiReadReply }, { it.memory.settings.geminiSwitchAccount }, { it.memory.settings.geminiSpeakForMe }, { it.memory.settings.geminiSendUnreadable }, { origin, id -> it.memory.admit(origin, id).interrupts })
                if (it.memory.proactiveHost == null) it.memory.proactiveHost = AndroidProactive(context.applicationContext)
                if (it.memory.onAppointmentsMoved == null) it.memory.onAppointmentsMoved = ::appointmentsChanged // 86/1.2
                if (it.listenModeHost == null) it.listenModeHost = AndroidListenMode(context.applicationContext, it)
                if (it.talkAudio == null) it.talkAudio = AndroidTalkAudio(context.applicationContext) // 16/3.2
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                if (it.onPersonaPluginChanged == null) {
                    it.onPersonaPluginChanged = { plugin ->
                        mainHandler.post { ThemeStore.applyPersonaTheme(plugin.theme?.toThemeSpec()) }
                    }
                }
                // the theme is Compose state: written on the main thread only, or a first screen being composed crashes (76/7.1)
                val theme = it.memory.settings.activePersonaPlugin().theme?.toThemeSpec()
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) ThemeStore.applyPersonaTheme(theme) else mainHandler.post { ThemeStore.applyPersonaTheme(theme) }
                watchNetwork(context.applicationContext, it)
                stealth = it.memory.settings.stealthMode
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) watchStealth(context.applicationContext, it) else mainHandler.post { watchStealth(context.applicationContext, it) }
            }
        }

        /** 76/8.1 Stealth Mode as of the last settings change, for the places that cannot read the settings (audio, stage sound). */
        @Volatile var stealth = false
            private set
        private var stealthWatched = false

        /** Once per process, on the main thread: follows the switch, so the persona theme and what is already playing or posted go at once. */
        private fun watchStealth(context: Context, jarvis: Jarvis) {
            if (stealthWatched) return
            stealthWatched = true
            var last: Boolean? = null
            jarvis.memory.settings.changes.watch {
                val on = jarvis.memory.settings.stealthMode
                if (on == last) return@watch
                val switchedOn = on && last == false
                last = on
                stealth = on
                ThemeStore.applyStealth(on)
                if (switchedOn) {
                    PersonaAudioVault.stopPlayback()
                    // what was posted before still carries titles
                    val nm = context.getSystemService(NotificationManager::class.java)
                    val keep = android.app.Notification.FLAG_ONGOING_EVENT or android.app.Notification.FLAG_FOREGROUND_SERVICE
                    nm.activeNotifications.filter { n -> n.notification.flags and keep == 0 }.forEach { n -> nm.cancel(n.tag, n.id) }
                }
            }
        }

        @Volatile private var networkWatched = false

        /** When the network comes back, the phone sends what waited (queued writes) and runs what was deferred. Registered once per process. */
        private fun watchNetwork(context: Context, jarvis: Jarvis) {
            if (networkWatched) return
            networkWatched = true
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            try {
                context.getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        main.post { jarvis.memory.onNetworkBack() }
                    }
                })
            } catch (e: Exception) {
                JarvisLog.w("Platform", "cannot watch the network", e)
            }
        }
    }
}

/** 76/8.1 [title] as drawn: "Task" in Stealth Mode. */
internal fun Memory.maskedTitle(title: String): String = StealthMask.title(title, settings.stealthMode)

/** 76/8.1 For free text drawn on a screen: in Stealth Mode every title or local captured text the phone knows of becomes "Task"; otherwise the text as it is. */
internal fun Memory.stealthScrub(): (String) -> String {
    if (!settings.stealthMode) return { it }
    val ws = currentWorkingSet()
    val changeTitles = changes.all().flatMap { c ->
        listOfNotNull(
            c.target.title,
            c.values[PhoneChange.TEXT],
            c.values[PhoneChange.ABOUT],
            if (c.kind == ChangeKind.REORG && c.values[PhoneChange.OP] == "rename") c.values[PhoneChange.TO] else null,
        )
    }
    val queueKeys = listOf("text", "title", "about", "waiting_on", "blocker", "words")
    val queueTitles = (queue.items() + queue.setAside()).flatMap { w ->
        queueKeys.mapNotNull { k -> (w.params[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull }
    }
    val titles = catalogue.value.items.map { it.title } +
        ws?.deadlines.orEmpty().map { it.title } + ws?.routines.orEmpty().map { it.title } + ws?.ruleRoutines.orEmpty().map { it.title } +
        ws?.appointments.orEmpty().map { it.title } + ws?.waitingFor.orEmpty().map { it.title } + ws?.hurdles.orEmpty().map { it.title } +
        ws?.intentions.orEmpty().map { it.about } + ws?.migrateCheck.orEmpty().map { it.title } +
        ws?.list("fresh").orEmpty().mapNotNull { it.str("words") } +
        ws?.list("hurdles").orEmpty().flatMap { listOfNotNull(it.str("hurdle"), it.str("want")) } +
        ws?.askWindows?.all.orEmpty().mapNotNull { it.topic } +
        changeTitles + queueTitles +
        settings.waiting().map { it.text } +
        journalEntries.value.flatMap { e -> listOf(e.text) + e.filedAs }
    return { StealthMask.scrub(it, titles) }
}
