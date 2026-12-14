package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * 87/5.1 One thing per screen (owner, 2026-12-14): a tab is a stack of pages, swipe up for the next. The row of names says where you
 * are and jumps there; the line at the bottom says what comes next. A page longer than the screen scrolls first, then turns.
 */

@Composable
fun rememberSwipePages(names: List<String>): PagerState = rememberPagerState(pageCount = { names.size })

@Composable
fun SwipePages(names: List<String>, state: PagerState, modifier: Modifier = Modifier, page: @Composable (String) -> Unit) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            names.forEachIndexed { i, name -> LivingFilterChip(name, selected = state.currentPage == i) { scope.launch { state.animateScrollToPage(i) } } }
        }
        VerticalPager(state, Modifier.weight(1f).fillMaxWidth(), key = { names.getOrElse(it) { _ -> "" } }) { i ->
            val name = names.getOrNull(i) ?: return@VerticalPager
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxWidth()) { page(name) }
                names.getOrNull(i + 1)?.let { next ->
                    Text(
                        "↑  $next", style = LivingType.small, color = look.muted, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Next: $next") { scope.launch { state.animateScrollToPage(i + 1) } }.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** A page's own content; it scrolls only when it does not fit. */
@Composable
fun PageScroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
