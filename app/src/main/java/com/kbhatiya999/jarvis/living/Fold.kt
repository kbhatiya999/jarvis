package com.kbhatiya999.jarvis.living

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.emptyFlow

/*
 * 84/1.4 The fold's posture. Unfolded flat (600 dp and wider) the shell shows two panes; half folded like a laptop (tabletop) the
 * persona's world keeps the top half and the work layer sits on the bottom half, below the hinge.
 */

data class Posture(val tabletop: Boolean = false, val hingeTopPx: Int? = null)

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
fun rememberPosture(): Posture {
    val activity = LocalContext.current.activity()
    val flow = remember(activity) { activity?.let { WindowInfoTracker.getOrCreate(it).windowLayoutInfo(it) } ?: emptyFlow() }
    val info by flow.collectAsState(initial = null)
    val fold = info?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull() ?: return Posture()
    val tabletop = fold.state == FoldingFeature.State.HALF_OPENED && fold.orientation == FoldingFeature.Orientation.HORIZONTAL
    return Posture(tabletop, if (tabletop) fold.bounds.top else null)
}
