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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * 87/5.1 + 89/1.4 A tab holds a few pages (Day, Week, Month; Next, Waiting, Checklists). Text tabs on top say where you are and switch;
 * a sideways swipe does the same.
 */

@Composable
fun rememberSwipePages(names: List<String>): PagerState = rememberPagerState(pageCount = { names.size })

@Composable
fun SwipePages(names: List<String>, state: PagerState, modifier: Modifier = Modifier, page: @Composable (String) -> Unit) {
    // 89/1.4 Monolith: text tabs with a green line under the picked one; pages slide sideways
    val scope = rememberCoroutineScope()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (names.size <= 4) LivingSubTabs(names, state.currentPage) { i -> scope.launch { state.animateScrollToPage(i) } }
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            names.forEachIndexed { i, name -> LivingFilterChip(name, selected = state.currentPage == i) { scope.launch { state.animateScrollToPage(i) } } }
        }
        HorizontalPager(state, Modifier.weight(1f).fillMaxWidth(), key = { names.getOrElse(it) { _ -> "" } }, verticalAlignment = Alignment.Top) { i ->
            val name = names.getOrNull(i) ?: return@HorizontalPager
            Column(Modifier.fillMaxSize()) { page(name) }
        }
    }
}

/** A page's own content; it scrolls only when it does not fit. */
@Composable
fun PageScroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
