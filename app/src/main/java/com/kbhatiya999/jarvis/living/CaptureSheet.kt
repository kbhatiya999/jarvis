package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 84/2.1 (lane 1) Quick capture straight to the inbox, separate from Coach. Step 1 stand-in; lane 1 owns this file. */
@Composable
fun CaptureSheet(host: LivingHost, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var text by remember { mutableStateOf("") }
    Column(modifier.fillMaxWidth().background(look.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(20.dp)) {
        Text("Capture to inbox", style = LivingType.small, color = look.accent)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp))
        LivingButtons {
            LivingButton("Save", primary = true) { if (text.isNotBlank()) host.note(host.actions.capture(text.trim())); onClose() }
            LivingButton("Cancel") { onClose() }
        }
    }
}
