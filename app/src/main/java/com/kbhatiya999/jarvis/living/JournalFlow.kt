package com.kbhatiya999.jarvis.living

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.JarvisViewModel

/** 84/9.1 The living journal reading and editing. */
@Composable
fun JournalPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    LivingHeader("Journal")
}
