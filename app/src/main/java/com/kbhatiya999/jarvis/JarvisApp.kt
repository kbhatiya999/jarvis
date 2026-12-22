package com.kbhatiya999.jarvis

import android.app.Application
import android.content.ComponentCallbacks2

/** Starts the log before anything else, so services, listeners and the UI all write to the same one. */
class JarvisApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        // 72/1.3, 72/1.6, 72/1.8 Register accessibility observer + unlock receiver and sync dot/notification/alarms.
        A11yState.init(this)
        // 111/1.38 Copy the bundled small voice into app storage off the main thread when missing or updated.
        BundledVoice.ensureAsync(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val urgent = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (urgent || (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !Speaker.active)) {
            DirectVoice.release()
        }
    }
}
