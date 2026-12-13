package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/4.1 (lane 3) Project detail: outcome, steps in order, hurdles with their if-then, waiting for. Step 1 stand-in; lane 3 owns this file. */
@Composable
fun ProjectPane(id: String, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val p = remember(id) { host.reads.project(id) } ?: return
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader(safe(p.title), p.area)
        LivingCard { Text("Steps, in order", style = LivingType.small, color = look.accent); p.steps.forEach { LivingRow(it.title, if (it.next) "Next" else null, if (it.done) "Done" else null) } }
        p.hurdles.forEach { LivingCard { Text("Hurdle", style = LivingType.small, color = look.warn); Text(safe(it.title), style = LivingType.body, color = look.text); it.ifThen?.let { t -> Text(t, style = LivingType.small, color = look.muted) } } }
    }
}
