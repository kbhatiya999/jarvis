package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel

/**
 * 84/5.1 Compact living settings sheet: orb/orbit reset and full classic Settings (`vm.open("settings", null)`).
 */
@Composable
fun LivingSettingsSheet(vm: JarvisViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current

    Column(
        modifier
            .fillMaxWidth()
            .background(look.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Living settings", style = LivingType.heading, color = look.text)

        // 92/3.2 + 92/3.10 hold then drag moves the orb or orbit; two fingers resize and rotate the orbit; this puts both back
        val context = androidx.compose.ui.platform.LocalContext.current
        LivingCard {
            Text("Orb and orbit", style = LivingType.body, color = look.text)
            Text("To move an orb, hold until it buzzes twice, then drag; to move the orbit line, hold about a second until it buzzes, then drag. With two fingers on the orbit line, pinch to resize and twist to rotate. The small orb on the left sets quiet and listening.", style = LivingType.small, color = look.muted)
            if (OrbSpot.changes.intValue >= 0 && OrbSpot.moved(context)) LivingButtons { LivingButton("Put buttons back") { OrbSpot.reset(context) } }
        }

        LivingButtons {
            LivingButton("More settings", primary = true) {
                onClose()
                vm.open("settings", null)
            }
            LivingButton("Close") { onClose() }
        }
    }
}
