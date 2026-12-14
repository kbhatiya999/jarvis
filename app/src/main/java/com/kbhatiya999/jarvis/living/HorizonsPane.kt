package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel

/** 87/2.4 Horizons. Frame only: the full screen comes in its own step. */
@Composable
fun HorizonsPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LivingCard(onClick = { host.open(LivingRoute.Review) }) { LayerTag(Layer.WEEKLY_REVIEW); LivingRow("Weekly review", "Start the guided review") }
        LayerTag(Layer.PROJECTS)
        host.reads.projectsList().forEach { LivingRow(it.title, it.trailing) { host.open(LivingRoute.Project(it.id)) } }
        LayerTag(Layer.SOMEDAY)
        host.reads.somedayItems().forEach { LivingRow(it.title, it.detail) }
    }
}

/** 87/3.1 In-Tray. Frame only: the clarify flow comes in its own step. */
@Composable
fun InTrayPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LayerTag(Layer.IN_TRAY)
        host.reads.list(ListKind.INBOX).sections.flatMap { it.rows }.forEach { LivingRow(it.title, it.detail) }
        com.kbhatiya999.jarvis.QueueSheet(vm) {}
    }
}
