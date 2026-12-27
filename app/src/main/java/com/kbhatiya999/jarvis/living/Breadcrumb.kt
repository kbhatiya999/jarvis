package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * 92/3.19 Where you are, on every page: "Reflect › Projects", the same names as the arc. Screens with pages (SwipePages) say which page
 * is in front, the Weekly review says which step; the shell works out the rest from the route and draws the trail above the page.
 */

/** What a screen tells the trail: its page (Next, Week, Archive) and a detail (a review step). */
class Crumbs {
    var page by mutableStateOf<String?>(null)
    var detail by mutableStateOf<String?>(null)
}

val LocalCrumbs = staticCompositionLocalOf { Crumbs() }

/** Says [page] (and [detail]) to the trail while this is composed. */
@Composable
fun CrumbAnswers(page: String?, detail: String? = null) {
    val crumbs = LocalCrumbs.current
    DisposableEffect(crumbs, page, detail) {
        if (page != null) crumbs.page = page
        crumbs.detail = detail
        onDispose { if (crumbs.page == page) crumbs.page = null; if (crumbs.detail == detail) crumbs.detail = null }
    }
}

/** The trail of [route] as (name, opens): every name but the last can be tapped to go there. */
internal fun trailOf(route: LivingRoute, page: String?, detail: String?): List<String> {
    val tail = listOfNotNull(detail)
    return when (route) {
        LivingRoute.Home -> listOf("Jarvis")
        LivingRoute.Note -> listOf("Today", "Note")
        LivingRoute.Calendar -> if (page == "Week" || page == "Month") listOf("Today", page) else listOf("Today")
        LivingRoute.Engage -> listOf("Today", when (page) { "Waiting" -> "Waiting for"; "Checklists" -> "Lists"; else -> "To do" })
        LivingRoute.InTray -> listOf("To sort")
        LivingRoute.Handover -> listOf("To sort", "Send to Gemini")
        LivingRoute.Review -> listOf("Working on", "Weekly look-back") + tail
        LivingRoute.Projects -> listOf("Working on")
        LivingRoute.Horizons -> listOf("Working on", "Horizons")
        LivingRoute.Someday -> listOf("Working on", "Maybe later")
        LivingRoute.DayPlan -> listOf("Working on", "Day plan")
        LivingRoute.Journal -> listOf("Working on", "Journal")
        LivingRoute.Para -> listOf("My things") + listOfNotNull(page?.let { p -> Pillar.entries.firstOrNull { it.label == p }?.plain ?: p })
        is LivingRoute.Area -> listOf("My things", "Part of life")
        is LivingRoute.Project -> listOf("My things", "Working on")
        is LivingRoute.Item -> listOf("Item")
        is LivingRoute.List -> listOf("List")
        LivingRoute.Coach -> listOf("Jarvis", "Talk")
        LivingRoute.Search -> listOf("Jarvis", "Ask")
    }
}

/** The trail row; [onOpen] is told which earlier name was tapped. */
@Composable
fun Breadcrumb(trail: List<String>, modifier: Modifier = Modifier, onOpen: (String) -> Unit) {
    val look = LocalLook.current
    Row(modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        trail.forEachIndexed { i, name ->
            val last = i == trail.lastIndex
            if (i > 0) Text("›", style = LivingType.small, color = look.muted)
            Text(
                name,
                style = LivingType.small.copy(fontWeight = if (last) FontWeight.Medium else FontWeight.Normal),
                color = if (last) look.text else look.muted,
                maxLines = 1,
                modifier = if (last) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Go to $name") { onOpen(name) }.padding(vertical = 4.dp),
            )
        }
    }
}
