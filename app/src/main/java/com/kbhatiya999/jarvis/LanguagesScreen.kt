package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kbhatiya999.jarvis.core.Languages
import com.kbhatiya999.jarvis.living.LocalLook

/** Settings › Languages: what Jarvis listens for (all of them) and speaks (the first). Default English (India), Hindi. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguagesScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val languages = vm.jarvis.languages
    var codes by remember { mutableStateOf(languages.codes.value) }
    DisposableEffect(Unit) {
        val sub = languages.codes.watch { codes = it }
        onDispose { sub.cancel() }
    }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler { vm.closeScreen() }

    fun add(code: String) {
        error = languages.add(code)
        if (error == null) typed = ""
    }

    // 37/2.6 two blocks: the languages Jarvis listens for, and adding one.
    Page("Languages", onBack = { vm.closeScreen() }) {
        Block("Languages") {
            Text(
                "Jarvis listens for all of these, so you can mix them (Hinglish works). It speaks the first one and " +
                    "answers in whichever of them you just spoke. Notes and messages stay in the language you used.",
                color = look.muted, fontSize = 13.sp,
            )
            codes.forEachIndexed { i, code ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Languages.label(code), color = look.text)
                        if (i == 0) Text("Jarvis speaks this by default", color = look.muted, fontSize = 12.sp)
                    }
                    if (i > 0) AppButton("Move up", ButtonKind.Text) { languages.moveUp(code) }
                    if (codes.size > 1) AppButton("Remove", ButtonKind.Text) { languages.remove(code) }
                }
            }
            if (codes != Languages.DEFAULT) {
                AppButton("Back to English (India) and Hindi", ButtonKind.Text) { languages.resetToDefaults() }
            }
            Text("Changes apply from the next conversation.", color = look.muted, fontSize = 12.sp)
        }

        Block("Add a language") {
            if (codes.size < Languages.MAX) {
                val phone = Languages.normalize(vm.jarvis.languageCode)
                val offer = (listOfNotNull(phone) + Languages.SUGGESTED).distinct().filter { it !in codes }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    offer.forEach { code -> ChoiceChip(Languages.label(code)) { add(code) } }
                }
                Text("Not listed? Type its code, like or-IN or pa-IN:", color = look.muted, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = typed, onValueChange = { typed = it; error = null }, singleLine = true,
                        placeholder = { Text("xx-XX") }, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
                    )
                    AppButton("Add", ButtonKind.Done, enabled = typed.isNotBlank()) { add(typed) }
                }
            } else {
                Text("At most ${Languages.MAX} languages: Gemini hears better with fewer. Remove one to add another.", color = look.muted)
            }
            error?.let { Text(it, color = look.amber) }
        }
    }
}
