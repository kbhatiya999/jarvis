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
        val now = Calendar.getInstance()
        val iso = "%04d-%02d-%02d".format(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        val today = LivingData.reads.calendarDay(iso)
        val firstRow = (today.hardDeadlines.firstOrNull() ?: today.dueTasks.firstOrNull())?.let {
            TaskRow(it.id, it.title, it.homeTitle, it.dueMs, it.hard, projectId = it.projectId)
        }
        val firstMissed = today.missedHardDeadlines.firstOrNull()?.let {
            TaskRow(it.id, it.title, it.homeTitle, it.dueMs, it.hard, projectId = it.projectId)
        }
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val day = "${now.get(Calendar.YEAR)}-${now.get(Calendar.DAY_OF_YEAR)}"
        val prefs = context.getSharedPreferences("living_windows", Context.MODE_PRIVATE)
        fun once(key: String, window: CoachingWindow): Boolean {
            if (prefs.getString(key, null) == day) return false
            prefs.edit().putString(key, day).apply()
            CoachingWindows.show(window)
            return true
        }
        val remainingCount = today.hardDeadlines.size + today.dueTasks.size + today.missedHardDeadlines.size
        when {
            hour in 5..10 && firstRow != null -> once("morning", CoachingWindow.MorningPlan(firstRow.title))
            hour >= 19 -> once("evening", CoachingWindow.EveningShutdown(LivingData.reads.todayDoneCount(), remainingCount))
            today.missedHardDeadlines.size >= 3 -> once("slipping", CoachingWindow.SlippingNudge(firstMissed))
        }
    }
    LaunchedEffect(Unit) {
        fun firstTodayRow(): TaskRow? {
            val now = Calendar.getInstance()
            val iso = "%04d-%02d-%02d".format(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
            val today = LivingData.reads.calendarDay(iso)
            return (today.hardDeadlines.firstOrNull() ?: today.dueTasks.firstOrNull())?.let {
                TaskRow(it.id, it.title, it.homeTitle, it.dueMs, it.hard, projectId = it.projectId)
            }
        }
        StageEvents.events.collect { event ->
            if (event == CoachStageEvent.FocusStart) CoachingWindows.show(CoachingWindow.FocusStart(firstTodayRow()))
            if (event == CoachStageEvent.CalmRecovery) CoachingWindows.show(CoachingWindow.DelayedMissed(firstTodayRow()))
        }
    }
}
