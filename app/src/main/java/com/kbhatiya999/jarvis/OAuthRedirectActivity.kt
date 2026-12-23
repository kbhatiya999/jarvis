package com.kbhatiya999.jarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The last thing Aura's sign-in said, for the Memory login screen to show: an error, or a confirmation. */
internal object SignInStatus {
    var message by mutableStateOf<String?>(null)

    const val FINISHING = "Finishing the sign-in…"

    /** 144/4.2 When the browser last came back with a sign-in answer. */
    var redirectAt = 0L

    /** 11/4.2: the screen the sign-in started from ("setup" or "memory-login"): the browser returns the person there. */
    var origin: String = "memory-login"
}

/**
 * The browser returns here after Aura's sign-in (the address com.kbhatiya999.jarvis://oauth). It hands the answer to the shared sign-in
 * code, reopens the app on the Memory login screen and finishes at once. Anyone can send this address to the app, so the shared code
 * only accepts an answer whose `state` matches the sign-in the user started.
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null) {
            SignInStatus.message = SignInStatus.FINISHING
            SignInStatus.redirectAt = System.currentTimeMillis()
            AndroidPlatform.jarvis(this).memory.finishSignIn(uri.toString()) { error ->
                SignInStatus.message = error?.let { if (it.startsWith("Signed in")) it else "Sign-in failed: $it" } ?: "Signed in to Aura, and the database answered."
            }
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN, SignInStatus.origin),
        )
        finish()
    }
}
