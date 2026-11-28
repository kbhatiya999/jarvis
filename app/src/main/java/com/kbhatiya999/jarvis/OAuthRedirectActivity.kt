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
            SignInStatus.message = "Finishing the sign-in…"
            AndroidPlatform.jarvis(this).memory.finishSignIn(uri.toString()) { error ->
                SignInStatus.message = error?.let { "Sign-in failed: $it" } ?: "Signed in to Aura."
            }
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN, "memory-login"),
        )
        finish()
    }
}
