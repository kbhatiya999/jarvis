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
import com.kbhatiya999.jarvis.core.AppModes
import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.Capability
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.Mode
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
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

    private val fileLock = Any()

    override fun readFile(name: String): String? = synchronized(fileLock) {
        File(context.filesDir, name).takeIf { it.exists() }?.readText()
    }

    override fun writeFile(name: String, text: String) {
        synchronized(fileLock) {
            val tmp = File(context.filesDir, "$name.tmp")
            tmp.writeText(text)
            tmp.renameTo(File(context.filesDir, name))
        }
    }

    override fun appendFile(name: String, text: String) {
        synchronized(fileLock) {
            File(context.filesDir, name).appendText(text)
        }
    }

    override fun deleteFile(name: String) {
        synchronized(fileLock) {
            File(context.filesDir, name).delete()
        }
    }

    override fun notify(title: String, text: String) = post(title, text, PrivacyPolicy.isSensitive(null, title, text))

    override fun notifyPrivate(title: String, text: String) = post(title, text, true)

    /** 145/40.117 Person-set timed reminder: uses main's original CHANNEL/importance so it matches pre-feature audio/DND/call behaviour. */
    /** 148/2.1 With [aboutId], the notice also offers "Say or type". */
    override fun notifyReminder(title: String, text: String, sensitive: Boolean, aboutId: String?) {
        if (denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages from other Jarvises", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
        val notifId = (System.currentTimeMillis() % 100_000).toInt() + 100
        val actions = listOfNotNull(aboutId?.let { com.kbhatiya999.jarvis.living.CardSayActivity.action(context, it, notifId) })
        LockScreenNotifications.apply(context, builder, CHANNEL, sensitive, actions = actions)
        nm.notify(notifId, builder.build())
    }

    /** 145/40.123 Android posts a Done/Later notice even when a typed reminder was spoken. */
    override val postsTypedReminderNotices: Boolean = true

    /** 145/40.137 Suppress duplicate high-priority notice when the spoken coach turn already owns it. */
    override fun coachHandlesReminder(id: String): Boolean = CoachVoiceRunner.ownsNotice(id)

    /** 145/40.123 Typed reminder (`aboutId == null`): high-importance notification with Done and Later actions, masked on the lock screen. */
    override fun notifyTypedReminder(id: String, text: String, sensitive: Boolean) {
        if (denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        GeminiCoachAlarms.ensurePlanChannel(nm)
        val notifId = TypedReminderActions.notificationId(id)
        val isSensitive = sensitive || PrivacyPolicy.isSensitive(null, text)
        val open = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val actions = TypedReminderActions.build(context, id, notifId)
        val builder = NotificationCompat.Builder(context, GeminiCoachAlarms.PLAN_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setGroup("typed-reminder-$notifId") // its own row, so Done and Later are not folded under Jarvis's other notices
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        LockScreenNotifications.apply(
            context = context,
            builder = builder,
            channelId = GeminiCoachAlarms.PLAN_CHANNEL,
            sensitive = isSensitive,
            ordinaryTitle = TypedReminderActions.LOCK_TITLE,
            ordinaryText = "",
            actions = actions,
        )
        nm.notify(notifId, builder.build())
    }

    private fun post(title: String, text: String, sensitive: Boolean) {
        if (denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        val nm = context.getSystemService(NotificationManager::class.java)
        val inQuiet = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis())
        val targetChannel = if (inQuiet) Notices.QUIET else CHANNEL
        if (inQuiet) Notices.ensureQuiet(nm) else nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages from other Jarvises", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .apply { if (inQuiet) { setPriority(NotificationCompat.PRIORITY_LOW); setSound(null); setVibrate(null) } }
        LockScreenNotifications.apply(context, builder, targetChannel, sensitive)
        nm.notify((System.currentTimeMillis() % 100_000).toInt() + 100, builder.build())
    }

    override fun createAudio(speakOnly: Boolean): AudioIO = SpeakerAudio(AndroidAudio(context)) // active mode opens the mic itself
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

        /** 148/1.1 Only for reading and writing private files, from any thread: it does not set Jarvis up. */
        fun filesOnly(context: Context): Platform = AndroidPlatform(context.applicationContext)

        /** The shared Jarvis for this process; safe to call from anywhere on the main thread. */
        fun jarvis(context: Context): Jarvis {
            AppLog.init(context)
            val app = context.applicationContext
            // 148/4.1 "going to bed" is read by every moment check
            com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.dayEnded = { TurnBookBox.bedMark(app) }
            return Jarvis.setUp(AndroidPlatform(context.applicationContext)).also {
                it.languageCode = AppLog.languageCode()
                // 144/1.1 read the setting itself: watchPayment below has not run yet when attach re-arms
                val settings = it.memory.settings
                it.agent.held = { settings.paymentMode }
                AgentAndroid.attach(context, it.agent)
                if (it.memory.handOffHost == null) it.memory.handOffHost = GeminiHandOff(context.applicationContext, { it.memory.settings.webEmail() }, { true }, { origin, id -> it.memory.admit(origin, id).interrupts })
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
                if (it.onLiveKeysExhausted == null) {
                    it.onLiveKeysExhausted = { kind ->
                        LiveKeyAlerts.notifyExhausted(
                            context.applicationContext,
                            kind,
                            speakNow = !CoachVoiceService.isLiveSessionActive,
                        )
                    }
                }
                // the theme is Compose state: written on the main thread only, or a first screen being composed crashes (76/7.1)
                val theme = it.memory.settings.activePersonaPlugin().theme?.toThemeSpec()
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) ThemeStore.applyPersonaTheme(theme) else mainHandler.post { ThemeStore.applyPersonaTheme(theme) }
                watchNetwork(context.applicationContext, it)
                watchPayment(it) // 107/1.1
            }
        }

        /** 107/1.1 Payment mode as of the last settings change, for the places that cannot read the settings (the mic, services, receivers). While true nothing listens, posts or reads. */
        @Volatile var payment = false
            private set
        private var paymentWatched = false

        /** Once per process: keeps [payment] current. Entering and leaving is done by `PaymentSwitch`; this only follows the setting. */
        private fun watchPayment(jarvis: Jarvis) {
            if (paymentWatched) return
            paymentWatched = true
            payment = jarvis.memory.settings.paymentMode
            jarvis.memory.settings.changes.watch { payment = jarvis.memory.settings.paymentMode; if (payment) ReminderCard.dismiss() }
        }

        /** 107/1.1 For code that has only a [Context]: reads the setting itself (cheap), so it is right even before the platform is set up. */
        fun paymentOn(context: Context): Boolean {
            if (!paymentWatched) jarvis(context) // first time in this process: sets up the platform, which reads the saved setting
            return payment
        }

        /** 107/1.1 `PaymentSwitch` sets this the moment it changes the setting, so what runs next already sees it. */
        fun setPaymentNow(on: Boolean) { payment = on }

        /** 115/1.1 Active app-wide modes as of the last loaded state. */
        fun activeModes(): Set<Mode> = if (payment) setOf(Mode.PAYMENT) else emptySet()

        /** 115/1.1 The active mode that denies [capability], or null when allowed. Reads already-loaded state only (safe off the main thread / cold wake alarm). */
        fun denied(capability: Capability): Mode? = AppModes.denying(activeModes(), capability)

        /** 115/1.1 Same as [denied], but loads saved Payment mode first if the platform has not started yet. Call on the main thread when cold. */
        fun denied(capability: Capability, context: Context): Mode? {
            if (!paymentWatched) jarvis(context)
            return denied(capability)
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
