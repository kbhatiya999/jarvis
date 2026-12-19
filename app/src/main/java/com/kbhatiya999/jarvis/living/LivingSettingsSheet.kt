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
import com.kbhatiya999.jarvis.live

/**
 * 84/5.1 Compact living settings sheet: chooses reveal speed
 * (`quick`, `peek`, `linger`), and opens full classic Settings (`vm.open("settings", null)`).
 */
@Composable
fun LivingSettingsSheet(vm: JarvisViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val settings = vm.jarvis.memory.settings.live()

    Column(
        modifier
            .fillMaxWidth()
            .background(look.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Living settings", style = LivingType.heading, color = look.text)

        LivingCard {
            Text("Reveal speed", style = LivingType.body, color = look.text)
            Text(
                if (stealth) "How long a workspace switch pauses." else "How long a workspace switch shows the persona.",
                style = LivingType.small,
                color = look.muted,
            )
            LivingButtons {
                listOf("quick" to "Quick", "peek" to "Peek", "linger" to "Linger").forEach { (key, label) ->
                    LivingButton(label, primary = settings.revealSpeed == key) {
                        settings.revealSpeed = key
                    }
                }
            }
        }

        // 92/3.2 + 92/3.10 hold then drag moves the orb or orbit; two fingers resize and rotate the orbit; this puts both back
        val context = androidx.compose.ui.platform.LocalContext.current
        LivingCard {
            Text("Orb and orbit", style = LivingType.body, color = look.text)
            Text("To move the orb or the orbit line, hold until it buzzes, then drag. With two fingers on the orbit line, pinch to resize and twist to rotate.", style = LivingType.small, color = look.muted)
            if (OrbSpot.changes.intValue >= 0 && OrbSpot.moved(context)) LivingButtons { LivingButton("Put it back") { OrbSpot.reset(context) } }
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
