package com.kbhatiya999.jarvis.living

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * 87/5.1 + 89/1.4 + 90/1.1-1.3 A tab holds a few pages (Day, Week, Month; Next, Waiting, Checklists; the four pillars). No tab row:
 * the page's name is the title and opens a list of the others (90/1.1), a small pill in the corner switches too and fades while
 * the page scrolls (90/1.2), a sideways swipe still works, and where the pages are zoom levels a pinch steps through them (90/1.3).
 */

/** 90/4.1 A page asked for by voice or from the strip ("show my week"): the pane with a page of that [name] goes there and calls [done]. */
class PageAsk(val name: String, val id: Long, val done: () -> Unit)

/** 90/4.1 The page asked for on the screen in front, or null. */
val LocalPageAsk = compositionLocalOf<PageAsk?> { null }

@Composable
fun rememberSwipePages(names: List<String>): PagerState = rememberPagerState(pageCount = { names.size })

/**
 * [pinch]: 90/1.3 the pages are zoom levels in order (Day, Week, Month): fingers together go to the next, wider page, apart back.
 * [trailing]: shown at the end of the title row (Calendar puts its Needs you count there).
 */
@Composable
fun SwipePages(
    names: List<String>,
    state: PagerState,
    modifier: Modifier = Modifier,
    pinch: Boolean = false,
    along: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    page: @Composable (String) -> Unit,
) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    fun go(i: Int) { if (names.isNotEmpty()) scope.launch { state.animateScrollToPage(i.coerceIn(0, names.lastIndex)) } }

    // 90/4.1 a page asked for by name
    val ask = LocalPageAsk.current
    LaunchedEffect(ask?.id, names) {
        val a = ask ?: return@LaunchedEffect
        val i = names.indexOf(a.name)
        if (i >= 0) { state.animateScrollToPage(i); a.done() }
    }

    // 92/1.3 the orb's sideways steps through the pages and its back returns to the first; a screen with its own answer passes along = false
    if (along) OrbAnswers(
        along = { n, _ ->
            val to = (state.currentPage + n).coerceIn(0, names.lastIndex)
            if (to == state.currentPage) null else { scope.launch { state.animateScrollToPage(to) }; names[to] }
        },
        back = { if (state.currentPage != 0) { scope.launch { state.animateScrollToPage(0) }; true } else false },
    )

    // 92/3.19 the trail says which page is in front
    CrumbAnswers(names.getOrNull(state.currentPage))

    // 90/1.2 the pill fades while the page scrolls and comes back once it stops
    var scrolling by remember { mutableStateOf(false) }
    var lastScroll by remember { mutableLongStateOf(0L) }
    val fade = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (abs(available.y) > 0.5f) { scrolling = true; lastScroll = System.currentTimeMillis() }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(lastScroll) { if (scrolling) { delay(1200); scrolling = false } }
    val pillAlpha by animateFloatAsState(if (scrolling) 0.15f else 1f, label = "ghost pill")

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 90/1.1 the title is the switch
        var menu by remember { mutableStateOf(false) }
        val current = names.getOrNull(state.currentPage).orEmpty()
        // 91/1.4 bare: no title row; pages change by voice, the navigator or (on the Day) gestures
        if (!BARE) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Switch page") { menu = true }.padding(horizontal = 2.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(current, style = LivingType.title, color = look.text)
                    Text("▾", style = LivingType.title, color = look.go)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.background(look.sheet)) {
                    names.forEachIndexed { i, name ->
                        DropdownMenuItem(
                            text = { Text(name, style = LivingType.body, color = if (i == state.currentPage) look.go else look.text) },
                            onClick = { menu = false; go(i) },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            trailing?.invoke()
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().nestedScroll(fade)
                .then(if (pinch) Modifier.pinchSteps(names.size, onTogether = { go(state.currentPage + 1) }, onApart = { go(state.currentPage - 1) }) else Modifier),
        ) {
            HorizontalPager(state, Modifier.fillMaxSize(), userScrollEnabled = !BARE, key = { names.getOrElse(it) { _ -> "" } }, verticalAlignment = Alignment.Top) { i ->
                val name = names.getOrNull(i) ?: return@HorizontalPager
                Column(Modifier.fillMaxSize()) { page(name) }
            }
            if (names.size > 1 && !BARE) GhostPill(names, state.currentPage, Modifier.align(Alignment.BottomEnd).padding(6.dp).alpha(pillAlpha), ::go)
        }
    }
}

/** 90/1.2 Each page by its shortest unambiguous start (D W M; P Ar R Arc), the one in front in green. */
@Composable
private fun GhostPill(names: List<String>, current: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(20.dp)
    Row(modifier.clip(shape).background(look.card).livingOutline(look.go.copy(alpha = 0.6f), shape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        shortNames(names).forEachIndexed { i, short ->
            Text(
                short,
                style = LivingType.small.copy(fontWeight = if (i == current) FontWeight.Medium else FontWeight.Normal),
                color = if (i == current) look.go else look.muted,
                modifier = Modifier.clickable(role = Role.Tab, onClickLabel = names[i]) { onPick(i) }.padding(horizontal = 9.dp, vertical = 10.dp),
            )
        }
    }
}

/** 90/1.2 The shortest start of each name that no other name shares ("Areas" and "Archive" give "Are" and "Arc"). */
internal fun shortNames(names: List<String>): List<String> = names.map { n ->
    (1..n.length).map { n.take(it) }.firstOrNull { p -> names.none { o -> o != n && o.startsWith(p, ignoreCase = true) } } ?: n
}

/** 90/1.3 A two-finger pinch over the pages: fingers together past 0.8× call [onTogether], apart past 1.25× call [onApart]. One finger is left alone. */
private fun Modifier.pinchSteps(count: Int, onTogether: () -> Unit, onApart: () -> Unit) = pointerInput(count) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        var two = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2 && event.changes.none { it.isConsumed }) {
                two = true
                zoom *= event.calculateZoom()
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
        if (two) { if (zoom < 0.8f) onTogether() else if (zoom > 1.25f) onApart() }
    }
}

/** A page's own content; it scrolls only when it does not fit. 90/1.2 it ends with room so the last row can scroll clear of the pill. */
@Composable
fun PageScroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        content()
        Spacer(Modifier.height(PILL_ROOM))
    }

/** 90/1.2 + 92/1.1 Space a page leaves at its end so its last row scrolls clear of the ghost pill and the orb. */
val PILL_ROOM = 160.dp
