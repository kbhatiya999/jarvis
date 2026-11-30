package com.kbhatiya999.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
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
    /** Open Gemini in the browser, as that account, even when the Gemini app is installed. On unless the person turned it off (see MemorySettings.handOffInBrowser). */
    private val inBrowser: () -> Boolean = { true },
    /** 11/3.1: what to do in the Gemini app once it is open: "off", "type" or "send" (MemorySettings.geminiFillMode). */
    private val fillMode: () -> String = { "off" },
    /** 13/5.1: on the web, wait for Gemini's answer and show it in the chat (MemorySettings.geminiReadReply). */
    private val readReply: () -> Boolean = { false },
    /** 13/6.2: in the Gemini app, switch a wrong account to [email] (MemorySettings.geminiSwitchAccount). */
    private val switchAccount: () -> Boolean = { false },
    /** 13/6.3: in the Gemini app, start Gemini Live and say the request aloud (MemorySettings.geminiSpeakForMe). */
    private val speakForMe: () -> Boolean = { false },
) : HandOffHost {
    override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String {
        if (target == GeminiTarget.APP && !installed(context)) return APP_MISSING
        copyText(context, prompt)
        // Lengths only: the prompt is the user's own words and stays out of the log.
        JarvisLog.i("HandOff", "prompt copied (${prompt.length} chars), interactive=$interactive, gemini app installed=${installed(context)}")
        val open = target(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (interactive) {
            return try {
                context.startActivity(open)
                val helper = armGemini(target, prompt)
                HandOff.INSTRUCTION + appAccountNote(target) + helper
            } catch (e: Exception) {
                JarvisLog.w("HandOff", "could not open Gemini", e)
                "Copied, but Gemini would not open (${e.message}). Open it yourself, start a Task chat and paste."
            }
        }
        return if (offer(open)) "Copied. A notification will open Gemini." else "Copied. Notifications are off, so open Gemini yourself, start a Task chat and paste."
    }

    /** "Ask Gemini" with nothing to copy: a new Gemini chat (the browser as the default Google user, or the app), or a notification that opens it when the app is not in front. */
    override fun openGemini(interactive: Boolean, target: GeminiTarget): String {
        if (target == GeminiTarget.APP && !installed(context)) return APP_MISSING
        val open = target(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (interactive) {
            return try { context.startActivity(open); val helper = armGemini(target, null); "Gemini is open." + appAccountNote(target) + helper } catch (e: Exception) {
                JarvisLog.w("HandOff", "could not open Gemini", e)
                "Gemini would not open (${e.message}). Open it yourself."
            }
        }
        return if (offer(open)) "A notification will open Gemini." else "Notifications are off, so open Gemini yourself."
    }

    /** The browser at the chosen account's chat (the default), or the Gemini app when the person chose it and it is installed. Never an address written by hand: it comes from [GeminiLinks], with the Google user's email. */
    private fun target(t: GeminiTarget): Intent = when {
        t == GeminiTarget.APP -> appIntent()
        t == GeminiTarget.WEB -> browserIntent(GeminiLinks.chat(email()))
        inBrowser() || !installed(context) -> browserIntent(GeminiLinks.chat(email()))
        else -> appIntent()
    }

    private fun appIntent(): Intent = context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)!!

    private fun usesApp(t: GeminiTarget) = t == GeminiTarget.APP || (t == GeminiTarget.DEFAULT && !inBrowser() && installed(context))

    /**
     * After the Gemini app was opened (the person is in front of the phone): hand the helper its steps (switch to Task, type [prompt], press send when chosen, check the account). Returns what to add to the
     * line for the person: nothing when the helper runs or has nothing to do, or how to turn it on.
     */
    private fun armGemini(t: GeminiTarget, prompt: String?): String {
        if (!usesApp(t)) return armWeb(prompt)
        val mode = GeminiDrive.Mode.of(fillMode())
        val speak = speakForMe() && prompt != null
        val steps = GeminiDrive.plan(mode, hasPrompt = prompt != null, live = false, checkAccount = true, readReply = readReply(), speak = speak)
        if (GeminiAccountWatcher.start(context, steps, prompt, email(), switchAccount = switchAccount())) return if (speak) " I will start Gemini Live and say it for you." else ""
        return if ((mode != GeminiDrive.Mode.OFF || speak) && prompt != null) " To have it done for you, turn on \"Jarvis Gemini helper\" in Accessibility settings." else ""
    }

    /**
     * 13/4.3 Gemini on the web in Chrome: with typing on, wait for the Gemini page, read which account it is on, type what was handed over, press send when chosen, and (if the person asked) read the answer back. The
     * helper acts in Chrome only while the page is gemini.google.com. Returns what to add to the line for the person.
     */
    private fun armWeb(prompt: String?): String {
        val mode = GeminiDrive.Mode.of(fillMode())
        val steps = GeminiDrive.planWeb(mode, hasPrompt = prompt != null, checkAccount = true, readReply = readReply())
        if (steps.isEmpty()) return ""
        if (GeminiAccountWatcher.start(context, steps, prompt, email(), web = true)) return " I will type it into Gemini" + (if (mode == GeminiDrive.Mode.SEND) " and press send" else "") + "; stay on that page."
        return " To have it typed for you, turn on \"Jarvis Gemini helper\" in Accessibility settings."
    }

    /** 11/3.2: the Gemini app, then Gemini Live (a hands-free talk). */
    override fun talkInGemini(): String {
        if (!installed(context)) return APP_MISSING
        return try {
            context.startActivity(appIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (GeminiAccountWatcher.start(context, GeminiDrive.plan(GeminiDrive.Mode.OFF, hasPrompt = false, live = true, checkAccount = false), null, email())) "Opening Gemini Live."
            else "Gemini is open. Turn on \"Jarvis Gemini helper\" in Accessibility settings so I can start Gemini Live, or tap it yourself."
        } catch (e: Exception) {
            JarvisLog.w("HandOff", "could not open Gemini", e)
            "Gemini would not open (${e.message})."
        }
    }

    /** The Gemini app cannot be told which Google account to use (tested on the Pixel: no intent extra works), so say which one the web would use. */
    private fun appAccountNote(t: GeminiTarget): String =
        if (t == GeminiTarget.APP || (t == GeminiTarget.DEFAULT && !inBrowser() && installed(context))) " The Gemini app uses the account selected inside it." else ""

    private fun offer(open: Intent): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hand-offs to Gemini", NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(context, 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            HANDOFF_NOTIFICATION,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Open Gemini")
                .setContentText("Your request is copied. Start a Task chat, paste and send.")
                .setContentIntent(tap)
                .addAction(0, "Open Gemini", tap)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    companion object {
        /** The Gemini app's package id. Seen on the Pixel this was tested on (adb shell pm list packages). */
        const val GEMINI_PACKAGE = "com.google.android.apps.bard"
        private const val APP_MISSING = "The Gemini app is not installed on this phone. Use Gemini web."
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
            try {
                context.startActivity(browserIntent(url))
            } catch (e: Exception) {
                JarvisLog.w("HandOff", "no browser for the selector intent, using a plain view", e)
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        fun installed(context: Context) = context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE) != null
    }
}
