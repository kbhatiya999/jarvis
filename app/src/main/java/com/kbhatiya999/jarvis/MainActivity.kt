package com.kbhatiya999.jarvis

import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import com.kbhatiya999.jarvis.core.Message
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.freellm.Provider


class MainActivity : ComponentActivity() {
    /** Opened from the Quick Settings tile: start listening once in front. */
    private var talkOnResume = false
    private var rantOnResume = false
    private var attentionOnResume = false
    private var attentionKindOnResume: String? = null

    /** A screen to open once in front (the browser sent the user back from Aura's sign-in). */
    private var openOnResume: String? = null
    private var startActiveModeOnResume = false
    private var startHyperModeOnResume = false
    private var wakeActiveOnMainOnResume = false
    private var checkAbilitiesOnResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        absorbIntent(intent)
        enableEdgeToEdge()
        ThemeStore.init(this) // before the first screen: the colours are chosen before anything is drawn
        AndroidPlatform.jarvis(this)
        ModelTestWorker.schedule(this)
        val packSettings = AndroidPlatform.jarvis(this).app.choices // on the main thread: jarvis() touches the theme
        Thread { com.kbhatiya999.jarvis.persona.BundledPacks.install(applicationContext); runOnUiThread { com.kbhatiya999.jarvis.persona.PersonaPacks.sync(applicationContext, packSettings) } }.apply { name = "jarvis-bundled-packs"; start() } // 77/2.3 the starter pack, once
        setContent {
            val palette = Ui.palette
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect {
                // The window behind the app, and the icons in the status and navigation bars, follow the theme, not the phone's own light or dark.
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.background.toArgb()))
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !palette.dark
                    isAppearanceLightNavigationBars = !palette.dark
                }
            }
            MaterialTheme(colorScheme = palette.colorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Ui.Background) {
                    val vm: JarvisViewModel = viewModel()
                    // Any text on any screen can be selected and copied (long-press); the chat list scopes it per message (see ChatScreen).
                    // Jarvis opens once it has a key for every required provider (Gemini; Groq, OpenRouter, and NVIDIA are optional): this screen asks for each missing one, with the page that makes it.
                    val keySettings = vm.jarvis.memory.settings.live()
                    val memorySignedIn = keySettings.neo4jConfigured
                    // 104/1.1 A required permission that is off puts "Finish setup" in front of everything (after the keys); "Skip for now" lasts until the app is closed.
                    val (gateStatus, gateRefresh) = rememberPermissionStatus()
                    val gateMissing = setupGateMissing(this@MainActivity, keySettings.setupGate, keySettings.geminiHomeConfirmed, gateStatus)
                    val screenPrefs = remember { getSharedPreferences("jarvis_screens", MODE_PRIVATE) }
                    var skippedKey by remember { mutableStateOf(screenPrefs.getBoolean("key_screen_skipped", false)) }
                    val keyScreen = vm.screen != "memory-login" && vm.screen != "google-account" &&
                        (vm.editingKey || (!skippedKey && (vm.jarvis.apiKey.observe().isNullOrBlank() || keySettings.missingKeys().isNotEmpty())))
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.kbhatiya999.jarvis.living.LocalLook provides com.kbhatiya999.jarvis.living.LivingLook.plain(),
                        LocalManageAccounts provides (if (keyScreen) null else ({ vm.open("google-account", vm.screen) })),
                        LocalPageScrollKey provides vm.screen,
                        LocalPageScrollStore provides vm.pageScrollOffsets,
                    ) {
                    SelectionContainer {
                    // T79a the shell keeps its place (screen, Back history, scroll) while a settings or setup form stands over it
                    val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    // 84/9.1 one shell: the living UI, with the settings and setup forms over it.
                    // 145/40.116 Render HeavyMomentScreen ON TOP inside a Box so underlying input boxes keep all state on "Not now".
                    Box(Modifier.fillMaxSize()) {
                    // 145/40.141 Always-visible top sign-in bar while memory is not signed in (all screens, in-app only).
                    Column(Modifier.fillMaxSize()) {
                    if (!memorySignedIn) {
                        MemorySignedOutBanner(vm, originScreen = vm.screen, topInset = true)
                    }
                    // The hand-over account is always in sight, set or not (owner, 2026-12-27).
                    HandoverAccountBar(vm, topInset = memorySignedIn)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                    ) {
                    when {
                        keyScreen -> KeyScreen(vm) {
                            skippedKey = true
                            screenPrefs.edit().putBoolean("key_screen_skipped", true).apply()
                            vm.editingKey = false
                        }
                        vm.screen in com.kbhatiya999.jarvis.living.LIVING_SCREENS -> kept.SaveableStateProvider("living") { com.kbhatiya999.jarvis.living.LivingShell(vm) }
                        vm.screen == "settings" -> SettingsScreen(vm)
                        vm.screen == "set-repair" -> SetupRepairScreen(vm)
                        // T87 no wall at start: the first screen asks one thing at a time; the whole list is here when wanted
                        vm.screen == "set-gate" -> SetupGateScreen(gateMissing, gateRefresh, openRoutine = { vm.open("routine", "set-gate") }, confirmGeminiHome = { vm.jarvis.memory.settings.geminiHomeConfirmed = true }) { vm.closeScreen() }
                        vm.screen == "set-memory" -> MemoryDataScreen(vm)
                        vm.screen == "set-gemini" -> GeminiAccountsHubScreen(vm)
                        vm.screen == "set-advanced" -> AdvancedSettingsScreen(vm)
                        vm.screen == "set-diag" -> DiagnosticsScreen(vm)
                        vm.screen == "jarvis" || vm.screen == "active" -> SpeakUpScreen(vm)
                        vm.screen == "coaching-limits" -> CoachingLimitsScreen(vm)
                        vm.screen == "talking" -> TalkingScreen(vm)
                        vm.screen == "privacy" -> PrivacyScreen(vm)
                        vm.screen == "permissions" -> PermissionsScreen(vm)
                        vm.screen == "routine" -> RoutineScreen(vm)
                        vm.screen == "appearance" -> AppearanceScreen(vm)
                        vm.screen == "persona-plugins" -> PersonaPluginsScreen(vm)
                        vm.screen == "fan" -> FanCornerScreen(vm)
                        vm.screen == "models" -> ModelsScreen(vm)
                        vm.screen == "accounts" -> AccountsScreen(vm)
                        vm.screen == "models-allowed" -> AllowedModelsScreen(vm)
                        vm.screen == "memory" -> kept.SaveableStateProvider("memory") { MemoryScreen(vm) }
                        vm.screen == "memory-login" -> MemoryLoginScreen(vm)
                        vm.screen == "memory-export" -> MemoryExportScreen(vm)
                        vm.screen == "gemini-automation" -> GeminiAutomationScreen(vm)
                        vm.screen == "gemini-connector" -> GeminiConnectorScreen(vm)
                        vm.screen == "gemini-skill" -> GeminiSkillScreen(vm)
                        vm.screen == "google-account" -> GoogleAccountScreen(vm)
                        vm.screen == "advanced" -> AdvancedScreen(vm)
                        vm.screen == "help" -> kept.SaveableStateProvider("help") { HelpScreen(vm) }
                        vm.screen == "languages" -> LanguagesScreen(vm)
                        vm.screen == "check" -> CheckScreen(vm)
                        vm.screen == "logs" -> LogsScreen(vm)
                        vm.screen == "calls" -> CallsScreen(vm)
                        vm.screen == "setup" -> SetupScreen(vm)
                        else -> kept.SaveableStateProvider("living") { com.kbhatiya999.jarvis.living.LivingShell(vm) }
                    }
                    }
                    }
                    if (HeavyMomentStore.isOpen) {
                        HeavyMomentScreen(
                            openedFromButton = HeavyMomentStore.openedFromButton,
                            onNotNow = { HeavyMomentStore.dismissNotNow(this@MainActivity) },
                            onDidntMeanThat = { HeavyMomentStore.proceedNormally(this@MainActivity) },
                        )
                    }
                    }
                    }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        absorbIntent(intent)
    }

    private fun absorbIntent(intent: Intent?) {
        if (intent == null) return
        LeaveAlarms.handleTap(this, intent)
        GeminiCoachAlarms.handleTap(this, intent)
        if (intent.getBooleanExtra(EXTRA_HEAVY_MOMENT, false)) {
            intent.removeExtra(EXTRA_HEAVY_MOMENT)
            HeavyMomentStore.openFromNotification(this)
        }
        if (intent.getBooleanExtra(EXTRA_TALK, false)) talkOnResume = true
        if (intent.getBooleanExtra("test_rant", false)) rantOnResume = true
        if (intent.getBooleanExtra("test_attention", false)) {
            attentionOnResume = true
            attentionKindOnResume = intent.getStringExtra("test_attention_kind")
        }
        intent.getStringExtra(EXTRA_OPEN)?.let { openOnResume = it }
        if (isStartHyperModeIntent(intent)) {
            startHyperModeOnResume = true
        } else if (isStartActiveModeIntent(intent)) {
            startActiveModeOnResume = true
        } else if (intent.action == Intent.ACTION_MAIN) {
            wakeActiveOnMainOnResume = true
        }
    }

    private fun isStartActiveModeIntent(intent: Intent): Boolean {
        if (intent.action == ACTION_START_ACTIVE_MODE) return true
        val data = intent.data ?: return false
        return intent.action == Intent.ACTION_VIEW && data.scheme == "jarvis" && data.host == "active-mode"
    }

    private fun isStartHyperModeIntent(intent: Intent): Boolean {
        if (intent.action == ACTION_START_HYPER_MODE) return true
        val data = intent.data ?: return false
        return intent.action == Intent.ACTION_VIEW && data.scheme == "jarvis" && data.host == "hyper-mode"
    }

    override fun onStart() {
        super.onStart()
        inForeground = true
        checkAbilitiesOnResume = true
        PaymentSwitch.settleIfExpired(this)
        // Messages from other Jarvises arrive live while the app is open.
        AndroidPlatform.jarvis(this).relay.acquireStream()
    }

    override fun onStop() {
        inForeground = false
        AndroidPlatform.jarvis(this).relay.releaseStream()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // 72/1.3, 72/1.7 Reconcile observed accessibility state.
        A11yState.onMainResumed(this)
        PaymentSwitch.settleIfExpired(this) // 107/1.1 a timer that ran out while the app was closed
        val jarvis = AndroidPlatform.jarvis(this)
        jarvis.relay.pollAsync()
        // v3: run what was waiting, and see what the Gemini app wrote since a hand-off.
        jarvis.memory.onAppOpened()
        // W31: Check whether a recent Gemini hand-off saved when returning to Jarvis later.
        GeminiTalkController.onReturnedToJarvis(applicationContext)
        // 86/1.3 and on opening the app.
        lifecycleScope.launch { CalendarAlarms.refresh(applicationContext) }
        // 42/1.1 Opening Jarvis while unlocked triggers the morning check-in if it hasn't fired yet.
        val km = getSystemService(android.app.KeyguardManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        if (km?.isKeyguardLocked != true && pm?.isInteractive != false) jarvis.memory.onUnlocked()
        // Active mode can only (re)start while the app is in front, e.g. after a reboot.
        val settings = Settings(this)
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val startHyperMode = startHyperModeOnResume
        startHyperModeOnResume = false
        val startActiveMode = startActiveModeOnResume
        startActiveModeOnResume = false
        val wakeOnMain = wakeActiveOnMainOnResume
        wakeActiveOnMainOnResume = false
        if (startHyperMode) {
            if (mic) {
                settings.activeEnabled = true
                settings.hyper = true
                if (!ActiveModeService.running) ActiveModeService.start(this)
                ActiveModeService.refreshWake(this)
                android.widget.Toast.makeText(this, "Hyper Mode started via external trigger", android.widget.Toast.LENGTH_LONG).show()
            } else {
                openOnResume = openOnResume ?: "permissions"
            }
        } else if (startActiveMode || (wakeOnMain && settings.wakeActiveOnOpen)) {
            if (mic) {
                settings.activeEnabled = true
                if (!ActiveModeService.running) ActiveModeService.start(this)
                ActiveModeService.refreshWake(this)
                android.widget.Toast.makeText(this, "Active Mode started via external trigger", android.widget.Toast.LENGTH_LONG).show()
            } else if (startActiveMode) {
                openOnResume = openOnResume ?: "permissions"
            }
        }
        if (settings.activeEnabled && mic && !ActiveModeService.running) ActiveModeService.start(this)
        // 145/40.137 Slice 1: resume quiet standby for due reminders whenever the app is visible (or reboot notice tapped).
        CoachVoiceRunner.ensureStandby(this)
        val talkPending = (talkOnResume || rantOnResume) && mic
        if (talkPending) PhoneAbilitiesController.setTalkLaunchPending(true)
        if (talkOnResume && mic) ViewModelProvider(this)[JarvisViewModel::class.java].talkNow()
        talkOnResume = false
        if (rantOnResume && mic) ViewModelProvider(this)[JarvisViewModel::class.java].toggleRantMode()
        rantOnResume = false
        if (talkPending) PhoneAbilitiesController.setTalkLaunchPending(false)
        // 145/40.136 (V1): run once per foreground open, after talk launch and ActiveModeService start have been requested.
        if (checkAbilitiesOnResume) {
            checkAbilitiesOnResume = false
            PhoneAbilitiesController.onAppOpened(this, talkStarting = talkPending)
        }
        if (attentionOnResume) {
            attentionOnResume = false
            val kindFilter = attentionKindOnResume
            attentionKindOnResume = null
            jarvis.memory.triggerAttentionNow(kindFilter)
        }
        // 36/3.1 + 42/3.1 "gemini" -> Gemini tab, "day-plan" -> nested DayPlanScreen from Morning notification tap, "screen:Page" -> showPage, others -> requested screen
        openOnResume?.let {
            val vm = ViewModelProvider(this)[JarvisViewModel::class.java]
            when (it) {
                "gemini" -> vm.go("gemini")
                "day-plan" -> vm.open("day-plan", "now")
                else -> {
                    val sep = it.indexOf(':')
                    if (sep > 0 && sep < it.lastIndex) vm.showPage(it.substring(0, sep), it.substring(sep + 1))
                    else vm.open(it, "settings")
                }
            }
        }
        openOnResume = null
    }

    companion object {
        const val EXTRA_TALK = "talk"
        const val EXTRA_OPEN = "open"
        const val EXTRA_HEAVY_MOMENT = "heavy_moment"
        const val ACTION_START_ACTIVE_MODE = "com.kbhatiya999.jarvis.ACTION_START_ACTIVE_MODE"
        const val ACTION_START_HYPER_MODE = "com.kbhatiya999.jarvis.ACTION_START_HYPER_MODE"
        @Volatile var inForeground: Boolean = false
            private set
    }
}

@Composable
private fun KeyScreen(vm: JarvisViewModel, onSkip: () -> Unit) {
    val look = com.kbhatiya999.jarvis.living.LocalLook.current
    var key by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val current = vm.jarvis.apiKey.observe()

    val keySettings = vm.jarvis.memory.settings.live()
    val needGemini = current == null || vm.editingKey
    val others = keySettings.missingKeys().filter { it != dev.freellm.Provider.GEMINI }
    val nextOther = others.firstOrNull()

    // 41/5.1 One-screen key setup: paste box + Save immediately, optional helper collapsed inside KeyPlaybook.
    MonolithTheme {
    Column(
        Modifier.fillMaxSize().background(look.sheet).safeDrawingPadding().imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("J.A.R.V.I.S.", color = look.go, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        if (needGemini) run {
        // Which Google user Gemini and AI Studio open as: required here once so Gemini Connectors, Skills, and API key links open in the right account.
        var email by remember { mutableStateOf(keySettings.googleEmail) }
        val emailValid = com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)
        KeyPlaybook(
            dev.freellm.Provider.GEMINI, key = "first-gemini", saveLabel = "Save", canSave = key.isNotBlank() && emailValid,
            title = if (current == null) "Gemini API key (free)" else "Replace the Gemini API key",
            note = if (!vm.editingKey) "Enter your Google email and paste one free Gemini key to start. Optional providers (Groq, OpenRouter, NVIDIA) can be added later in Settings." else null,
            onCancel = if (current != null || vm.editingKey) ({ vm.editingKey = false }) else null,
            onSave = {
                keySettings.googleEmail = email.trim()
                vm.saveKey(key)
                vm.jarvis.memory.keySaved(dev.freellm.Provider.GEMINI)
            },
            first = {
                com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioKeys(email.trim().takeIf { emailValid })
                    .let { WebButton(WebSite.AI_STUDIO, "Create an API key", it) }
            },
            paste = {
                OutlinedTextField(
                    value = email, onValueChange = { email = it }, label = { Text("Google email") }, placeholder = { Text("you@gmail.com") }, singleLine = true,
                    isError = email.isNotBlank() && !emailValid,
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
                )
                if (email.isNotBlank() && !emailValid) {
                    Text("Enter a valid Google email so Gemini links open in the right account.", fontSize = 13.sp, color = look.red)
                } else {
                    Text("Required so AI Studio, Gemini Skills, and Connectors open in your Google account.", fontSize = 13.sp, color = look.muted)
                }
                com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioKeys(email.trim().takeIf { emailValid })
                    .let { WebButton(WebSite.AI_STUDIO, "Get free Gemini key", it) }
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, label = { Text("API key") }, placeholder = { Text("AIza... or AQ....") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text, compact = true) { show = !show } },
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (key.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.ProviderLinks.looksRight(dev.freellm.Provider.GEMINI, key)) {
                    Text("A Gemini key starts with ${com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStartHint(dev.freellm.Provider.GEMINI)} — check you copied the right one.", fontSize = 13.sp, color = look.amber)
                }
                Text(if (current != null) "Current key ends in ...${current.takeLast(4)}. Stored only on this device, encrypted." else "Stored only on this device, encrypted.", fontSize = 13.sp, color = look.muted)
            },
        )
        } else if (nextOther != null) {
            OtherKeyBlock(vm, nextOther)
        }
        if (!vm.editingKey || current == null) {
            AppButton("Skip for now", ButtonKind.Text) { onSkip() }
            Text("You can type notes and set reminders without a key or email.", fontSize = 13.sp, color = look.muted)
        }
    }
    }
}

/** One required key that is still missing: the page that makes it (a button, and the address in words), a paste field, and Save. Saved, the block goes away. */
@Composable
private fun OtherKeyBlock(vm: JarvisViewModel, p: dev.freellm.Provider) {
    val look = com.kbhatiya999.jarvis.living.LocalLook.current
    val settings = vm.jarvis.memory.settings.live()
    var key by remember(p) { mutableStateOf("") }
    var show by remember(p) { mutableStateOf(false) }
    KeyPlaybook(
        p, title = "${p.label} API key", key = "first-${p.name}", saveLabel = "Save", canSave = key.isNotBlank(), onSave = { settings.addKey(p, "${p.label} key", key.trim()); vm.jarvis.memory.keySaved(p) },
        first = { KeyPageButton(p, vm.jarvis.app.models) },
        paste = {
            OutlinedTextField(
                value = key, onValueChange = { key = it }, label = { Text("${p.label} API key") }, placeholder = { Text(com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStart(p) + "...") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text, compact = true) { show = !show } },
                colors = monolithFieldColors(),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (key.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.ProviderLinks.looksRight(p, key)) {
                Text("A ${p.label} key starts with ${com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStartHint(p)} — check you copied the right one.", fontSize = 13.sp, color = look.amber)
            }
            Text("Stored only on this device, encrypted.", fontSize = 13.sp, color = look.muted)
        },
    )
}
