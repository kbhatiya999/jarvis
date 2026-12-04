package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.RoutineWakeLog
import com.kbhatiya999.jarvis.core.WakeAttempt
import com.kbhatiya999.jarvis.core.WakeOutcome

/**
 * 27/4.2 The last wake attempts of the Google Home routine path, kept on the phone (prefs `jarvis_routine_wake`, key `log`; the rules and the text form are `RoutineWakeLog` in shared). It holds the
 * app that posted, the time and the outcome, never what the notification said. It is not backed up (the backup rules leave all shared preferences out).
 */
object RoutineWakeStore {
    private const val FILE = "jarvis_routine_wake"
    private const val KEY = "log"

    fun read(context: Context): List<WakeAttempt> =
        RoutineWakeLog.decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "").orEmpty())

    @Synchronized
    fun record(context: Context, packageName: String, outcome: WakeOutcome, detail: String = "", atMs: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val log = RoutineWakeLog.decode(prefs.getString(KEY, "").orEmpty())
        prefs.edit().putString(KEY, RoutineWakeLog.encode(RoutineWakeLog.add(log, WakeAttempt(atMs, packageName, outcome, detail)))).apply()
    }

    fun clear(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
}
