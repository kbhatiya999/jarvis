package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/2.1 (lane 1) Today: slipping collapsed, the current focus, later today. Step 1 stand-in; lane 1 owns this file. */
@Composable
fun TodayPane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val today = remember { host.reads.today() }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader("Today", "${today.doneToday} of ${today.plannedToday} done")
        today.now?.let { now ->
            LivingCard(highlight = true) {
                Text("Now", style = LivingType.small, color = look.accent)
                Text(safe(now.title), style = LivingType.title, color = look.text)
                LivingButtons { LivingButton("Done", primary = true) { host.done(now) }; LivingButton("+30 min") { host.note(host.actions.snooze(now.id, 30)) } }
            }
        }
        today.later.forEach { LivingRow(it.title, it.detail) }
    }
}
