package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable

/** 81/1.1 Seam: what draws behind the Now page. The living stage fills this in; until then it only shows the page. */
@Composable
fun NowStageBackdrop(vm: JarvisViewModel, content: @Composable () -> Unit) {
    content()
}
