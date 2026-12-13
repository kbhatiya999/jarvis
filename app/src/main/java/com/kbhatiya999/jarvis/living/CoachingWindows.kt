package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.JarvisViewModel
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/5.1 (lane 4) The seven full-screen coaching windows, shown over everything when the coach raises one. Step 1: none. Lane 4 owns this file. */
@Composable
fun CoachingWindowHost(vm: JarvisViewModel, host: LivingHost) {}

/** 84/5.1 (lane 4) The one place that hands the queue to Gemini, replacing the classic Gemini tab. Step 1 stand-in. */
@Composable
fun HandoverPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader("Hand over", "To Gemini")
        LivingButtons { LivingButton("Open the Gemini tab", primary = true) { vm.go("gemini") } }
    }
}
