package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageEvents
import java.util.Calendar

/**
 * 84/5.1 When a coaching window comes up by itself: a routine window starting or being put to sleep (the stage events), and once a day each
 * the morning plan, three or more slipping items, and the evening shutdown.
 */
@Composable
fun CoachingTriggers() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val today = LivingData.reads.today()
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val day = "${now.get(Calendar.YEAR)}-${now.get(Calendar.DAY_OF_YEAR)}"
        val prefs = context.getSharedPreferences("living_windows", Context.MODE_PRIVATE)
        fun once(key: String, window: CoachingWindow): Boolean {
            if (prefs.getString(key, null) == day) return false
            prefs.edit().putString(key, day).apply()
            CoachingWindows.show(window)
            return true
        }
        when {
            hour in 5..10 && today.now != null -> once("morning", CoachingWindow.MorningPlan(today.now.title))
            hour >= 19 -> once("evening", CoachingWindow.EveningShutdown(today.doneToday, today.later.size + today.slipping.size))
            today.slipping.size >= 3 -> once("slipping", CoachingWindow.SlippingNudge(today.slipping.first()))
        }
    }
    LaunchedEffect(Unit) {
        StageEvents.events.collect { event ->
            if (event == CoachStageEvent.FocusStart) CoachingWindows.show(CoachingWindow.FocusStart(LivingData.reads.today().now))
            if (event == CoachStageEvent.CalmRecovery) CoachingWindows.show(CoachingWindow.DelayedMissed(LivingData.reads.today().now))
        }
    }
}
