package com.kbhatiya999.jarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 11/3.6: "Keep in Jarvis" in the Android share sheet. Share on a Gemini answer (or anything else), choose Jarvis, and the text is kept as said and queued for Gemini to file. No screen reading, no
 * permission: this is plain Android sharing. It shows nothing but a short message and closes.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val app = applicationContext
        AndroidPlatform.jarvis(app).memory.keepSharedAsync(text) { line ->
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, line, Toast.LENGTH_LONG).show() }
        }
        finish()
    }
}
