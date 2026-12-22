package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import com.kbhatiya999.jarvis.living.LocalLook

/** Settings › Self-check: a tick or a cross for each link the "Hey Google" wake needs, with how to fix it. */
@Composable
fun CheckScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    var refresh by remember { mutableLongStateOf(0L) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    BackHandler { vm.closeScreen() }

    // Re-check when coming back from a settings page.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val checks = remember(refresh) {
        // 33/6.1 the loop with Gemini, read from what the phone holds
        val loop = vm.jarvis.app.diagnostics.loopHealth()
        SelfCheck.run(context) + Check(com.kbhatiya999.jarvis.core.memory.LoopHealth.TITLE, loop.ok, loop.detail)
    }

    LaunchedEffect(testing) {
        if (!testing) return@LaunchedEffect
        val before = RoutineListener.testSeenAt
        testResult = if (!SelfCheck.sendTest(context)) "Notifications are off for Jarvis: allow them in app settings first."
        else {
            var seen = false
            repeat(20) { if (!seen) { delay(250); seen = RoutineListener.testSeenAt > before } }
            SelfCheck.cleanUpTest(context)
            if (seen) "Jarvis saw the test notification: the notification link works."
            else "Jarvis did not see it. Notification access is off or disconnected, or the phone is blocking it."
        }
        com.kbhatiya999.jarvis.core.JarvisLog.i("Check", "test notification result: $testResult")
        testing = false
        refresh++
    }

    // 37/2.8 one page of two blocks: the checks (a tick line each, a failing one with its fix) and the test notification.
    Page("Self-check", onBack = { vm.closeScreen() }) {
        // 35/2.5: a check that works is one tick line; only a check that fails shows its detail and its fix, as a compact button at the right of its row.
        val look = LocalLook.current
        val failing = checks.count { it.ok == false }
        Block("Checks") {
            Text(if (failing == 0) "Every link \"Hey Google\" needs works." else "$failing to fix. The list updates when you come back.", color = if (failing == 0) look.go else look.amber, fontSize = 14.sp)
            checks.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "${when (c.ok) { true -> "✓"; false -> "✗"; null -> "•" }}  ${c.title}",
                            fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            color = when (c.ok) { true -> look.go; false -> look.red; null -> look.muted },
                        )
                        if (c.ok != true) Text(c.detail, color = look.muted, fontSize = 13.sp)
                    }
                    if (c.ok != true && c.fix != null && c.fixLabel != null) AppButton(c.fixLabel, ButtonKind.Secondary, compact = true, onClick = c.fix)
                }
            }
        }
        Block("Test notification") {
            AppButton(if (testing) "Testing…" else "Run test", ButtonKind.Primary, enabled = !testing, compact = true) { testResult = null; testing = true }
            testResult?.let { Text(it, color = look.muted, fontSize = 13.sp) }
            Hint("Results are also in the log (Settings › Logs).")
        }
    }
}
