package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/** 86/3.1 The item the voice is pointing at, or none. */
val LocalPointed = compositionLocalOf<String?> { null }

/** 86/3.1 Scrolls this row into view and tints it while the voice points at [id]. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.pointed(id: String): Modifier {
    val on = LocalPointed.current == id
    val look = LocalLook.current
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(on) { if (on) requester.bringIntoView() }
    val base = bringIntoViewRequester(requester)
    return if (on) base.clip(RoundedCornerShape(16.dp)).background(look.accent.copy(alpha = 0.28f)) else base
}

/** What marks a stop on the day's path. */
enum class PathMark { APPOINTMENT, ACTION, MISSED, NONE }

/**
 * 86/1.2 One stop on the day path (docs/ui-design/requirements.md section 4): a line down the left, a diamond for something fixed (never
 * ticked off), the caller's own tick for an action, and the words beside it.
 */
@Composable
fun PathStop(mark: PathMark, modifier: Modifier = Modifier, tick: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Row(
        modifier.fillMaxWidth().drawBehind {
            val x = 17.dp.toPx()
            // 88/2.3 the day is one thin gold beam
            drawLine(look.accent.copy(alpha = 0.55f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
        },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(34.dp).padding(top = 6.dp), contentAlignment = Alignment.TopCenter) {
            when {
                tick != null -> tick()
                // 88/2.3 hollow shapes on the beam: ◆ fixed, ○ an action, a red ○ missed
                mark == PathMark.APPOINTMENT -> Box(Modifier.size(12.dp).rotate(45f).background(look.sky).border(1.5.dp, look.accent))
                mark == PathMark.MISSED -> Box(Modifier.size(13.dp).clip(CircleShape).background(look.sky).border(1.5.dp, look.warn, CircleShape))
                mark == PathMark.ACTION -> Box(Modifier.size(12.dp).clip(CircleShape).background(look.sky).border(1.5.dp, look.go, CircleShape))
                else -> Spacer(Modifier.size(1.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, bottom = 16.dp), content = content)
    }
}
