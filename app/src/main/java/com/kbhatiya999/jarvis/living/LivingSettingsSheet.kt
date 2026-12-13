package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.live

/**
 * 84/5.1 Compact living settings sheet: toggles Living world (`livingUi`), chooses reveal speed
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
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Living world", style = LivingType.body, color = look.text)
                    Text(
                        when {
                            !settings.livingUi -> "Off: the classic screens"
                            stealth -> "On: new interface"
                            else -> "Work layer over the persona's world"
                        },
                        style = LivingType.small,
                        color = look.muted,
                    )
                }
                Switch(
                    checked = settings.livingUi,
                    onCheckedChange = { on ->
                        settings.livingUi = on
                        if (!on) {
                            onClose()
                            vm.go(null)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = look.onAccent,
                        checkedTrackColor = look.accent,
                        uncheckedThumbColor = look.muted,
                        uncheckedTrackColor = look.card,
                        uncheckedBorderColor = look.line,
                    ),
                )
            }
        }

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

        LivingButtons {
            LivingButton("More settings", primary = true) {
                onClose()
                vm.open("settings", null)
            }
            LivingButton("Close") { onClose() }
        }
    }
}
