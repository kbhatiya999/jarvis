package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/4.1 (lane 3) Explore: search and the seven lists. Step 1 stand-in; lane 3 owns this file. */
@Composable
fun ExplorePane(host: LivingHost, modifier: Modifier = Modifier) {
    val hub = remember { host.reads.hub() }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader("Explore", "Everything, searchable")
        LivingCard { hub.forEach { h -> LivingRow(h.kind.title, h.detail, h.count?.toString()) { host.open(LivingRoute.List(h.kind)) } } }
    }
}

/** 84/4.1 (lane 3) One list design for all seven lists. */
@Composable
fun ListPane(kind: ListKind, host: LivingHost, modifier: Modifier = Modifier) {
    val page = remember(kind) { host.reads.list(kind) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader(kind.title)
        page.sections.forEach { s -> LivingCard { s.title?.let { Text(it, style = LivingType.small, color = LocalLook.current.accent) }; s.rows.forEach { r -> LivingRow(r.title, r.detail, r.trailing, if (r.opensProject) ({ host.open(LivingRoute.Project(r.id)) }) else null) } } }
    }
}
