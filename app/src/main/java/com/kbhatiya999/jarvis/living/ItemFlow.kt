package com.kbhatiya999.jarvis.living

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.JarvisViewModel

/** 84/9.1 The living one item: dates, blockers, waiting. */
@Composable
fun ItemPane(id: String, vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    LivingHeader("Item")
}
