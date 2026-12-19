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
    private const val WOKE_ONCE = "woke_once"

    fun read(context: Context): List<WakeAttempt> =
        RoutineWakeLog.decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "").orEmpty())

    @Synchronized
    fun record(context: Context, packageName: String, outcome: WakeOutcome, detail: String = "", atMs: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val log = RoutineWakeLog.decode(prefs.getString(KEY, "").orEmpty())
        prefs.edit().putString(KEY, RoutineWakeLog.encode(RoutineWakeLog.add(log, WakeAttempt(atMs, packageName, outcome, detail)))).also { if (outcome == WakeOutcome.WOKE) it.putBoolean(WOKE_ONCE, true) }.apply()
    }

    /** 104/1.2 True once the routine has woken Jarvis on this phone (kept even when the list is cleared): the proof that the Hey Google routine is set up. */
    fun everWoke(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(WOKE_ONCE, false)

    fun clear(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
}
