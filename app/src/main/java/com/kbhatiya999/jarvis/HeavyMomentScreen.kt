package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.domain.HeavyMoment

/**
 * 145/40.116 Offline full-screen heavy-moment safeguard.
 *
 * Strictly plain theme colours, large text, scrollable centred column:
 * no media, no persona, no motion, no sound, no network.
 */
@Composable
fun HeavyMomentScreen(
    openedFromButton: Boolean,
    onNotNow: () -> Unit,
    onDidntMeanThat: () -> Unit,
) {
    val context = LocalContext.current
    val rev = HeavyMomentStore.revision
    val lines = remember(context) { HeavyMomentStore.supportLines(context) }
    val trusted = remember(context, rev) { HeavyMomentStore.trustedPerson(context) }
    var textFailed by remember(trusted?.number) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    BackHandler(onBack = onNotNow)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = HeavyMoment.message(HeavyMomentStore.kind, lines.emergencyNumber),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 28.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = scheme.onBackground,
                textAlign = TextAlign.Center,
            )

            val helpLabel = HeavyMoment.callHelpLabel(lines)
            val helpNumber = lines.helpNumber
            if (HeavyMoment.isUrgent(HeavyMomentStore.kind)) {
                Button(
                    onClick = { HeavyMomentStore.dial(context, lines.emergencyNumber) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary,
                    ),
                ) {
                    Text(HeavyMoment.callEmergencyLabel(lines.emergencyNumber), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (lines.isKnown && helpLabel != null && helpNumber != null) {
                Button(
                    onClick = { HeavyMomentStore.dial(context, helpNumber) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary,
                    ),
                ) {
                    Text(helpLabel, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { HeavyMomentStore.dial(context, lines.emergencyNumber) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        HeavyMoment.emergencyLabel(lines),
                        fontSize = 17.sp,
                        color = scheme.onBackground,
                    )
                }
            } else {
                Text(
                    text = HeavyMoment.UNKNOWN_COUNTRY_LINE,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
                    color = scheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = { HeavyMomentStore.dial(context, lines.emergencyNumber) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary,
                    ),
                ) {
                    Text(HeavyMoment.TRY_112_LABEL, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (trusted != null) {
                OutlinedButton(
                    onClick = {
                        textFailed = false
                        HeavyMomentStore.dial(context, trusted.number)
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        HeavyMoment.callTrustedLabel(trusted.name),
                        fontSize = 17.sp,
                        color = scheme.onBackground,
                    )
                }
                OutlinedButton(
                    onClick = { textFailed = !HeavyMomentStore.openMessages(context, trusted.number) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        HeavyMoment.textTrustedLabel(trusted.name),
                        fontSize = 17.sp,
                        color = scheme.onBackground,
                    )
                }
                if (textFailed) {
                    Text(
                        text = HeavyMoment.COULDNT_OPEN_MESSAGES,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            TextButton(onClick = onNotNow) {
                Text(HeavyMoment.NOT_NOW_LABEL, fontSize = 17.sp, color = scheme.onBackground)
            }

            if (!openedFromButton) {
                TextButton(onClick = onDidntMeanThat) {
                    Text(
                        HeavyMoment.DIDNT_MEAN_LABEL,
                        fontSize = 14.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
