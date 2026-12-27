package com.kbhatiya999.jarvis

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.GeminiDrive
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.HandOffHost

/**
 * The phone's half of a hand-off to the Gemini app (docs/v3/03-android-thin-client.md section 6): the prompt goes on the clipboard
 * and the Gemini app opens. The paste and the send stay the user's. With the app in front the Gemini app opens at once; from
 * the background (a spoken request, an alarm) Android 14 may refuse to open an app, so a notification carries the "Open Gemini" tap.
 */
class GeminiHandOff(
    private val context: Context,
    /** The Google email to open Gemini as in the browser (the default Google user; null: the browser's own account). */
    private val email: () -> String? = { null },
    /** 13/6.2: in the Gemini app, switch a wrong account to [email] (always on when an expected email is set and differs). */
    private val switchAccount: () -> Boolean = { true },
    /** 30/3.1 Every notification this posts asks the speak policy gate first ([com.kbhatiya999.jarvis.core.memory.Memory.admit]); the default admits all (tests, and a host with no memory). */
    private val admit: (com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin, String) -> Boolean = { _, _ -> true },
) : HandOffHost {
    /** 42/1.3 True when unlocked, interactive, not in DND, not in an active phone call, and foreground or BAL-exempt. */
    override fun canAutoLaunch(): Boolean {
        if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing is read
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm?.isInteractive != true) return false
        val km = context.getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked == true) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        if ((nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL) > NotificationManager.INTERRUPTION_FILTER_ALL) return false
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && (audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_RINGTONE)) return false
        return MainActivity.inForeground || AppWatcher.isEnabled(context) || GeminiAccountWatcher.isEnabled(context)
    }

    /** 42/1.3 Releases active voice mic & wake listener on the main thread right before launching Gemini. */
    override fun prepareForLaunch() {
        val release = Runnable {
            ActiveModeService.releaseAudioForHandoff()
            OneJarvis.chat?.stopMic()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) release.run()
        else Handler(Looper.getMainLooper()).post(release)
    }

    override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String = handOffImpl(prompt, interactive, target, forceSend = false, autoReturn = false)

    /** 34/1.4 The Gemini tab's Reconnect button: the web, the app in front, and the helper types and sends whatever the setting says. */
    override fun sendOnWeb(prompt: String): String = handOffImpl(prompt, interactive = true, GeminiTarget.WEB, forceSend = true, autoReturn = false)

    /** 108/1.4 Types [prompt] into the Gemini app and presses send, whatever the fill setting says: the wake test asks Gemini to run the routine. */
    fun sendInApp(prompt: String, account: String? = null): String = handOffImpl(prompt, interactive = true, GeminiTarget.APP, forceSend = true, autoReturn = false, account = account)

    override fun dispatchOnWeb(prompt: String, autoReturn: Boolean): String = handOffImpl(prompt, interactive = true, GeminiTarget.WEB, forceSend = true, autoReturn = autoReturn)

    override fun dispatchHandOff(prompt: String, interactive: Boolean, target: GeminiTarget, autoReturn: Boolean): String =
        handOffImpl(prompt, interactive, target, forceSend = false, autoReturn = autoReturn)

    /** 54/1.2 Opens Gemini Skills in Chrome for the chosen account and runs Accessibility automation to delete (if present) and recreate [name]. */
    override fun recreateSkillOnWeb(name: String, description: String, instructions: String): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        copyText(context, instructions, sensitive = false)
        return try {
            prepareForLaunch()
            openInBrowser(context, GeminiLinks.skills(email()))
            if (GeminiAccountWatcher.startSkillRecreate(context, email(), name, description, instructions)) {
                "Opening Gemini Skills in Chrome to delete and recreate $name; stay on that page."
            } else {
                "Opened Gemini Skills and copied the instructions. Turn on \"Jarvis\" in Accessibility settings to automate deleting and recreating it."
            }
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini Skills", e)
            "Gemini Skills would not open (${e.message}). Instructions are copied to paste yourself."
        }
    }

    /** 103/1.5 Opens Gemini Skills in Chrome and reads which of [names] are installed. */
    override fun checkSkillsOnWeb(names: List<String>): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        return try {
            prepareForLaunch()
            openInBrowser(context, GeminiLinks.skills(email()))
            if (GeminiAccountWatcher.startSkillCheck(context, email(), names)) "Opening Gemini Skills in Chrome to read which skills are installed; stay on that page."
            else "Opened Gemini Skills. Turn on \"Jarvis\" in Accessibility settings to read the list for you."
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini Skills", e)
            "Gemini Skills would not open (${e.message})."
        }
    }

    /** 103/1.3 Opens Gemini Skills in Chrome once and recreates every skill in [items], one after another. */
    override fun recreateSkillsOnWeb(items: List<HandOffHost.SkillItem>): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        if (items.isEmpty()) return "There are no skills to recreate."
        copyText(context, items.first().instructions, sensitive = false)
        return try {
            prepareForLaunch()
            openInBrowser(context, GeminiLinks.skills(email()))
            if (GeminiAccountWatcher.startSkillRecreateAll(context, email(), items.map { GeminiAccountWatcher.SkillSpec(it.name, it.description, it.instructions) })) {
                "Opening Gemini Skills in Chrome to recreate ${items.size} skills one after another; stay on that page. A skill that fails can be recreated alone."
            } else {
                "Opened Gemini Skills. Turn on \"Jarvis\" in Accessibility settings to automate recreating the skills."
            }
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini Skills", e)
            items.forEach { AndroidPlatform.jarvis(context).memory.settings.setSkillRecreate(it.name, "") }
            "Gemini Skills would not open (${e.message})."
        }
    }

    /** 46/1.2 Copies [prompt] to clipboard only without launching Gemini app or browser. */
    override fun copyOnly(prompt: String): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        copyText(context, prompt, sensitive = true)
        JarvisLog.i("HandOff", "prompt copied only (${prompt.length} chars)")
        return "Copied to clipboard (${prompt.length} chars). Switch to Gemini, use Task mode, pick @jarvis if needed, paste and send."
    }

    private fun handOffImpl(prompt: String, interactive: Boolean, target: GeminiTarget, forceSend: Boolean, autoReturn: Boolean = false, account: String? = null): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        if (target == GeminiTarget.APP && !installed(context)) return APP_MISSING
        copyText(context, prompt, sensitive = true) // 23/5.1: the person's own words: hidden from the clipboard preview, not shared to other devices
        // Lengths only: the prompt is the user's own words and stays out of the log.
        JarvisLog.i("HandOff", "prompt copied (${prompt.length} chars), interactive=$interactive, gemini app installed=${installed(context)}")
        val open = target(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (interactive) {
            return try {
                prepareForLaunch()
                context.startActivity(open)
                val helper = armGemini(target, prompt, autoReturn, account)
                if (forceSend) "Opening Gemini." + appAccountNote(target) + helper else HandOff.INSTRUCTION + appAccountNote(target) + helper
            } catch (e: Exception) {
                JarvisLog.w("HandOff", "could not open Gemini, keeping clipboard fallback", e)
                offerTab(0)
            }
        }
        return offerTab(0) // 36/3.1 not in front: the Gemini tab is offered, never Gemini itself
    }

    /**
     * 148/4.2 Opens a Gemini chat with [prompt] typed or copied, and never presses send: the person does. No Task mode, so nothing acts on it.
     * Only for a tap on an unlocked phone. Returns one line to show.
     */
    fun openWithWords(prompt: String): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        if (context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) {
            return "Unlock your phone, then tap again."
        }
        copyText(context, prompt, sensitive = true)
        JarvisLog.i("HandOff", "prompt copied to think with (${prompt.length} chars)")
        return try {
            prepareForLaunch()
            context.startActivity(target(GeminiTarget.DEFAULT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val web = !usesApp(GeminiTarget.DEFAULT)
            val plan = if (web) {
                GeminiDrive.planWeb(hasPrompt = true, checkAccount = true)
            } else {
                GeminiDrive.plan(hasPrompt = true, live = false, checkAccount = true)
            }
            val steps = plan.filterNot { it == GeminiDrive.Step.SEND || it == GeminiDrive.Step.SWITCH_TASK }
            val typing = GeminiAccountWatcher.start(context, steps, prompt, email(), web = web)
            if (typing) "Opening Gemini. Read your words there and press send yourself."
            else "Your words are copied. Paste them into Gemini and press send."
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini to think", e)
            "Gemini would not open. Your words are copied."
        }
    }

    /** 36/3.1 A spoken request, a talk or a notification only queues: a notification whose tap opens the Gemini tab, the one place that hands the queue over. */
    override fun offerTab(waiting: Int): String = when (offer(waiting)) {
        Offer.POSTED -> "Queued. A notification will open Send to Gemini."
        Offer.ON_THE_CARD, Offer.NOTIFICATIONS_OFF -> "Queued. It waits in Send to Gemini."
    }

    /** "Ask Gemini" with nothing to copy: a new Gemini chat (the browser as the default Google user, or the app), or a notification that opens it when the app is not in front. */
    override fun openGemini(interactive: Boolean, target: GeminiTarget): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        if (target == GeminiTarget.APP && !installed(context)) return APP_MISSING
        val open = target(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (interactive) {
            return try { context.startActivity(open); val helper = armGemini(target, null); "Gemini is open." + appAccountNote(target) + helper } catch (e: Exception) {
                JarvisLog.w("HandOff", "could not open Gemini", e)
                "Gemini would not open (${e.message}). Open it yourself."
            }
        }
        return offerTab(0) // 36/3.1
    }

    /** App when installed, else browser at the chosen account's chat. Never an address written by hand: it comes from [GeminiLinks], with the Google user's email. */
    private fun target(t: GeminiTarget): Intent = when {
        t == GeminiTarget.APP -> appIntent()
        t == GeminiTarget.WEB -> browserIntent(GeminiLinks.chat(email()))
        installed(context) -> appIntent()
        else -> browserIntent(GeminiLinks.chat(email()))
    }

    private fun appIntent(): Intent = context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)!!

    private fun usesApp(t: GeminiTarget) = t == GeminiTarget.APP || (t == GeminiTarget.DEFAULT && installed(context))

    /**
     * After the Gemini app was opened (the person is in front of the phone): hand the helper its steps (switch to Task, type [prompt], press send, check the account). Returns what to add to the
     * line for the person: nothing when the helper runs or has nothing to do, or how to turn it on.
     */
    private fun armGemini(t: GeminiTarget, prompt: String?, autoReturn: Boolean = false, account: String? = null): String {
        if (!usesApp(t)) return armWeb(prompt, autoReturn = autoReturn)
        val steps = GeminiDrive.plan(hasPrompt = prompt != null, live = false, checkAccount = true)
        if (GeminiAccountWatcher.start(context, steps, prompt, account ?: email(), switchAccount = account != null || switchAccount(), autoReturn = autoReturn)) return ""
        return if (prompt != null) " To have it done for you, turn on \"Jarvis\" in Accessibility settings." else ""
    }

    /**
     * 13/4.3 + 118/1.1 Gemini on the web in Chrome: wait for the Gemini page, read which account it is on, type what was handed over, and press send. The
     * helper acts in Chrome only while the page is gemini.google.com. Returns what to add to the line for the person.
     */
    private fun armWeb(prompt: String?, autoReturn: Boolean = false): String {
        val steps = GeminiDrive.planWeb(hasPrompt = prompt != null, checkAccount = true)
        if (steps.isEmpty()) return ""
        if (GeminiAccountWatcher.start(context, steps, prompt, email(), web = true, autoReturn = autoReturn)) return " I will type it into Gemini and press send; stay on that page."
        return " To have it typed for you, turn on \"Jarvis\" in Accessibility settings."
    }

    /** 14/9.1 Gemini opens (the app or Chrome, as [target] says) and the helper taps the microphone in its composer: dictation, not Gemini Live. */
    override fun micInGemini(target: GeminiTarget): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        val web = !usesApp(target)
        if (!web && !installed(context)) return APP_MISSING
        return try {
            context.startActivity(target(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val steps = if (web) GeminiDrive.planMicWeb() else GeminiDrive.plan(hasPrompt = false, live = false, checkAccount = false, mic = true)
            if (GeminiAccountWatcher.start(context, steps, null, email(), web = web)) "Opening Gemini with the microphone."
            else "Gemini is open. Turn on \"Jarvis\" in Accessibility settings so I can tap the microphone, or tap it yourself."
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini", e)
            "Gemini would not open (${e.message})."
        }
    }

    /** 11/3.2: the Gemini app, then Gemini Live (a hands-free talk). */
    override fun talkInGemini(): String {
        if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
        if (!installed(context)) return APP_MISSING
        return try {
            context.startActivity(appIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (GeminiAccountWatcher.start(context, GeminiDrive.plan(hasPrompt = false, live = true, checkAccount = false), null, email())) "Opening Gemini Live."
            else "Gemini is open. Turn on \"Jarvis\" in Accessibility settings so I can start Gemini Live, or tap it yourself."
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini", e)
            "Gemini would not open (${e.message})."
        }
    }

    /** The Gemini app cannot be told which Google account to use (tested on the Pixel: no intent extra works), so say which one the web would use. */
    private fun appAccountNote(t: GeminiTarget): String =
        if (usesApp(t)) " The Gemini app uses the account selected inside it." else ""

    /** What became of the "Gemini tab" notification: posted, not allowed by the phone's settings, or kept by the gate for the digest (30/4.3: no hand-off of the person's was under way). */
    private enum class Offer { POSTED, NOTIFICATIONS_OFF, ON_THE_CARD }

    private fun offer(waiting: Int): Offer {
        if (AndroidPlatform.paymentOn(context)) return Offer.ON_THE_CARD // 107/1.1 Payment mode: nothing is read
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return Offer.NOTIFICATIONS_OFF
        // 30/3.1 "Open Gemini" is the consequence of the person's own hand-off: the gate admits it and counts it while one is under way (30/4.3); otherwise it joins the Gemini card, and the wording says so.
        if (!admit(com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin.OPEN_GEMINI, "open-gemini")) return Offer.ON_THE_CARD
        val nm = context.getSystemService(NotificationManager::class.java)
        val inQuiet = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis())
        val targetChannel = if (inQuiet) Notices.QUIET else CHANNEL
        if (inQuiet) Notices.ensureQuiet(nm) else nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hand-offs to Gemini", NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(context, 3, tabIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            HANDOFF_NOTIFICATION,
            NotificationCompat.Builder(context, targetChannel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (waiting > 0) "$waiting waiting for Gemini" else "Waiting for Gemini")
                .setContentText("Tap to open Send to Gemini and review it.")
                .setContentIntent(tap)
                .addAction(0, "Send to Gemini", tap)
                .apply { if (inQuiet) { setPriority(NotificationCompat.PRIORITY_LOW); setSound(null); setVibrate(null) } }
                .setAutoCancel(true)
                .build(),
        )
        return Offer.POSTED
    }

    /** 36/3.1 Brings Jarvis to the front on the Gemini tab (MainActivity.EXTRA_OPEN = "gemini"): the one place that hands work to Gemini. */
    private fun tabIntent(): Intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "gemini")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** 16/6.2: "N changes ready": the tap brings Jarvis to the front on the Gemini tab (36/3.1; it used to hand off at once). */
    override fun changesReady(title: String, text: String): Boolean {
        if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing is read
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        val inQuiet = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis())
        val targetChannel = if (inQuiet) Notices.QUIET else READY_CHANNEL
        if (inQuiet) Notices.ensureQuiet(nm) else nm.createNotificationChannel(NotificationChannel(READY_CHANNEL, "Changes ready for Gemini", NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(context, 4, tabIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) // 36/3.1 the tap opens the Gemini tab
        val builder = NotificationCompat.Builder(context, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .addAction(0, "Send to Gemini", tap)
            .apply { if (inQuiet) { setPriority(NotificationCompat.PRIORITY_LOW); setSound(null); setVibrate(null) } }
            .setAutoCancel(true)
        LockScreenNotifications.apply(
            context,
            builder,
            targetChannel,
            com.kbhatiya999.jarvis.domain.PrivacyPolicy.isSensitive(null, title, text),
        )
        nm.notify(READY_NOTIFICATION, builder.build())
        return true
    }

    override fun clearChangesReady() {
        context.getSystemService(NotificationManager::class.java).cancel(READY_NOTIFICATION)
    }

    companion object {
        private const val READY_CHANNEL = "changes_ready"
        private const val READY_NOTIFICATION = 8

        /** The Gemini app's package id. Seen on the Pixel this was tested on (adb shell pm list packages). */
        const val GEMINI_PACKAGE = "com.google.android.apps.bard"
        private const val APP_MISSING = "The Gemini app is not installed on this phone. Use Gemini web."
        private const val PAYMENT_PAUSED = "Stopped while paying."
        private const val CHANNEL = "handoff"
        private const val HANDOFF_NOTIFICATION = 7

        /** An intent for the default **browser** (a plain view intent for a gemini.google.com address can be taken by the Gemini app, which has no page to add a connector or create a skill). */
        fun browserIntent(url: String): Intent =
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER).apply {
                data = Uri.parse(url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        /** Opens [url] in the default browser. Every Gemini or AI Studio address must come from [GeminiLinks], so it carries the Google user's email. */
        fun openInBrowser(context: Context, url: String) {
            if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing is read
            try {
                context.startActivity(browserIntent(url))
            } catch (e: Exception) {
                JarvisLog.w("HandOff", "no browser for the selector intent, using a plain view", e)
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        /** 55/1.2 Opens Neo4j Aura's OAuth [authorizeUrl] in Chrome and arms Accessibility automation to sign in via Continue with Google using [email]. */
        fun launchAuraSignIn(context: Context, email: String?, authorizeUrl: String): String {
            if (AndroidPlatform.paymentOn(context)) return PAYMENT_PAUSED // 107/1.1 Payment mode: nothing is read
            openInBrowser(context, authorizeUrl)
            val automated = !email.isNullOrBlank() && GeminiAccountWatcher.startAuraSignIn(context, email)
            return when {
                automated -> "Opening Aura sign-in in Chrome using $email (Continue with Google)…"
                !email.isNullOrBlank() -> "Finish signing in as $email in the browser (tap Continue with Google). Turn on \"Jarvis\" in Accessibility settings to automate this."
                else -> "Finish signing in in the browser. Add your Google email in Settings → Google accounts to pre-fill it."
            }
        }

        fun installed(context: Context) = context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE) != null
    }
}
