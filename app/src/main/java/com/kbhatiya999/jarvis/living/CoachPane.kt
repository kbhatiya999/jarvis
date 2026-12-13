package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.JarvisViewModel
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/3.1 (lane 2) Coach: typed chat and voice, inline triage and the weekly review. Step 1 stand-in; lane 2 owns this file. */
@Composable
fun CoachPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader("Coach", "Typed or spoken")
        LivingCard { Text("The full chat moves here in lane 2.", style = LivingType.body, color = look.muted) }
        LivingButtons { LivingButton("Talk", primary = true) { vm.talkNow() } }
    }
}
