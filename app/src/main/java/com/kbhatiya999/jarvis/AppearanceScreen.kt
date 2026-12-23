package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.theme.Themes
import com.kbhatiya999.jarvis.living.LocalLook

/** The row on Settings: the look in use, in a few words. */
internal fun themeSummary(): String = when (ThemeStore.selectedId) {
    Themes.LIGHT.id -> "Light"
    Themes.DARK.id -> "Dark"
    else -> "Matches the phone"
}

/** T117 Appearance has three choices: match the phone, light, dark. */
@Composable
fun AppearanceScreen(vm: JarvisViewModel) {
    val selected = ThemeStore.selectedId
    Page("Appearance", onBack = { vm.closeScreen() }) {
        Block("Look") {
            PrefChoice(listOf(Themes.SYSTEM to "Match phone", Themes.LIGHT.id to "Light", Themes.DARK.id to "Dark"), selected) { ThemeStore.select(it) }
        }
    }
}
