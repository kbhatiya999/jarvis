package com.kbhatiya999.jarvis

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBars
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
import com.kbhatiya999.jarvis.core.presenter.Destination
import com.kbhatiya999.jarvis.core.presenter.ShellState
import com.kbhatiya999.jarvis.core.presenter.SpatialResolver
import com.kbhatiya999.jarvis.core.presenter.UiShellContract
import com.kbhatiya999.jarvis.core.presenter.WidthClass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        absorbIntent(intent)
        // 76/7.1 with a persona on stage, opening the app from its icon starts on the stage; a swipe up goes to Now, Back to the chat
        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN && intent.getStringExtra(EXTRA_OPEN) == null && !intent.getBooleanExtra(EXTRA_TALK, false) &&
            AndroidPlatform.jarvis(this).memory.settings.activePersonaPluginId != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID &&
            !AndroidPlatform.jarvis(this).memory.settings.stealthMode
        ) ViewModelProvider(this)[JarvisViewModel::class.java].open("stage")
        enableEdgeToEdge()
        ThemeStore.init(this) // before the first screen: the colours are chosen before anything is drawn
        AndroidPlatform.jarvis(this)
        ModelTestWorker.schedule(this)
        val packSettings = AndroidPlatform.jarvis(this).memory.settings // on the main thread: jarvis() touches the theme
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
                    // The Wake button in the middle of the bottom bar works from every screen (09/3.6).
                    val wake = rememberWakeButton(vm)
                    // Any text on any screen can be selected and copied (long-press); the chat list scopes it per message (see ChatScreen).
                    // Jarvis opens once it has a key for every required provider (Gemini; Groq, OpenRouter, and NVIDIA are optional): this screen asks for each missing one, with the page that makes it.
                    val keyScreen = vm.jarvis.apiKey.observe().isNullOrBlank() || vm.editingKey || vm.jarvis.memory.settings.live().missingKeys().isNotEmpty()
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalManageAccounts provides (if (keyScreen) null else ({ vm.open("google-account", vm.screen) })),
                        LocalPageScrollKey provides vm.screen,
                        LocalPageScrollStore provides vm.pageScrollOffsets,
                    ) {
                    SelectionContainer {
                    // 76/4.2 One adaptive shell: the layout is decided by UiShellContract, never by a screen. Under 600 dp: one pane, the tabs in a bottom row, the queue sheet over the page.
                    // From 600 dp (the unfolded inner display, a tablet): two panes, the tabs in a rail on the left, the queue sheet beside the page.
                    // 84/1.2 the living shell draws its own dock, pill and panes
                    val living = !keyScreen && vm.jarvis.memory.settings.live().livingUi && vm.screen in com.kbhatiya999.jarvis.living.LIVING_SCREENS
                    val topLevel = !keyScreen && !living && UiShellContract.isTopLevel(vm.screen)
                    val imeUp = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
                    var queueOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                    val layout = UiShellContract.layout(
                        ShellState(sheet = if (queueOpen && topLevel) Destination.QueueSheet else null),
                        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp,
                    )
                    val wide = layout.width == WidthClass.EXPANDED
                    val navTab = UiShellContract.navTab(vm.screen)
                    Row(Modifier.fillMaxSize()) {
                    if (topLevel && !imeUp && wide) NavRail(selected = navTab, awake = wake.awake, onSelect = { vm.go(if (it == "chat") null else it) }, onWake = wake.onTap)
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f).fillMaxSize()) {
                        if (topLevel && !imeUp) QueuePill(vm) { queueOpen = !queueOpen } // 76/4.1 the "N queued" pill: the only way to the queue sheet
                        // while the pill shows, it has taken the status bar's room: the page below must not leave it again
                        val pillShown = topLevel && !imeUp && UiShellContract.pill(observeQueue(vm)).visible
                        androidx.compose.foundation.layout.Box(
                            Modifier.weight(1f)
                                .let { if (pillShown) it.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.statusBars) else it }
                                .let { if (topLevel && !imeUp && !wide) it.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.navigationBars) else it },
                        ) {
                    when {
                        keyScreen -> KeyScreen(vm)
                        living -> com.kbhatiya999.jarvis.living.LivingShell(vm)
                        vm.screen == "now" || vm.screen == "today" || vm.screen == "mind" -> NowStageBackdrop(vm) { NowScreen(vm) }
                        vm.screen == "day-plan" -> DayPlanScreen(vm)
                        vm.screen == "item" -> ItemDetailScreen(vm)
                        vm.screen == "review" || vm.screen == "plan" -> ReviewScreen(vm)
                        vm.screen == "para" -> ParaScreen(vm)
                        vm.screen == "gemini" -> GeminiTabScreen(vm)
                        vm.screen == "journal" -> JournalScreen(vm)
                        vm.screen == "settings" -> SettingsScreen(vm)
                        vm.screen == "essentials-edit" -> EssentialsEditScreen(vm)
                        vm.screen == "jarvis" || vm.screen == "active" -> SpeakUpScreen(vm)
                        vm.screen == "coaching-limits" -> CoachingLimitsScreen(vm)
                        vm.screen == "talking" -> TalkingScreen(vm)
                        vm.screen == "privacy" -> PrivacyScreen(vm)
                        vm.screen == "permissions" -> PermissionsScreen(vm)
                        vm.screen == "routine" -> RoutineScreen(vm)
                        vm.screen == "appearance" -> AppearanceScreen(vm)
                        vm.screen == "persona-plugins" -> PersonaPluginsScreen(vm)
                        vm.screen == "stage" -> StageScreen(vm)
                        vm.screen == "models" -> ModelsScreen(vm)
                        vm.screen == "accounts" -> AccountsScreen(vm)
                        vm.screen == "models-allowed" -> AllowedModelsScreen(vm)
                        vm.screen == "free-tiers" -> FreeTiersScreen(vm)
                        vm.screen == "memory" -> MemoryScreen(vm)
                        vm.screen == "memory-login" -> MemoryLoginScreen(vm)
                        vm.screen == "memory-export" -> MemoryExportScreen(vm)
                        vm.screen == "memory-convert" -> ConvertScreen(vm)
                        vm.screen == "gemini-automation" -> GeminiAutomationScreen(vm)
                        vm.screen == "gemini-connector" -> GeminiConnectorScreen(vm)
                        vm.screen == "gemini-skill" -> GeminiSkillScreen(vm)
                        vm.screen == "google-account" -> GoogleAccountScreen(vm)
                        vm.screen == "advanced" -> AdvancedScreen(vm)
                        vm.screen == "help" -> HelpScreen(vm)
                        vm.screen == "glossary" -> GlossaryScreen(vm)
                        vm.screen == "languages" -> LanguagesScreen(vm)
                        vm.screen == "check" -> CheckScreen(vm)
                        vm.screen == "logs" -> LogsScreen(vm)
                        vm.screen == "calls" -> CallsScreen(vm)
                        vm.screen == "setup" -> SetupScreen(vm)
                        else -> ChatScreen(vm)
                    }
                        if (layout.sheet != null && layout.placement == SpatialResolver.SheetPlacement.OVERLAY) {
                            // narrow window: the sheet slides over the page; a tap outside closes it
                            Box(Modifier.fillMaxSize().background(Ui.Text.copy(alpha = 0.25f)).clickable(onClickLabel = "Close the queue") { queueOpen = false })
                            Box(Modifier.align(Alignment.BottomCenter)) { QueueSheet(vm) { queueOpen = false } }
                        }
                        }
                        if (topLevel && !imeUp && !wide) BottomBar(
                            selected = navTab,
                            awake = wake.awake, onSelect = { vm.go(if (it == "chat") null else it) }, onWake = wake.onTap,
                        )
                    }
                    if (layout.sheet != null && layout.placement == SpatialResolver.SheetPlacement.BESIDE) {
                        // wide window: the sheet is the second pane, beside the page
                        androidx.compose.foundation.layout.Column(Modifier.width(380.dp).fillMaxHeight().well(0.dp).safeDrawingPadding()) { QueueSheet(vm) { queueOpen = false } }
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
        GeminiAccountWatcher.syncIndicator(this)
        val jarvis = AndroidPlatform.jarvis(this)
        jarvis.relay.pollAsync()
        // v3: run what was waiting, and see what the Gemini app wrote since a hand-off.
        jarvis.memory.onAppOpened()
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
        if (talkOnResume && mic) ViewModelProvider(this)[JarvisViewModel::class.java].talkNow()
        talkOnResume = false
        if (rantOnResume && mic) ViewModelProvider(this)[JarvisViewModel::class.java].toggleRantMode()
        rantOnResume = false
        if (attentionOnResume) {
            attentionOnResume = false
            val kindFilter = attentionKindOnResume
            attentionKindOnResume = null
            jarvis.memory.triggerAttentionNow(kindFilter)
        }
        // 36/3.1 + 42/3.1 "gemini" -> Gemini tab, "day-plan" -> nested DayPlanScreen from Morning notification tap, others -> requested screen
        openOnResume?.let {
            val vm = ViewModelProvider(this)[JarvisViewModel::class.java]
            when (it) {
                "gemini" -> vm.go("gemini")
                "day-plan" -> vm.open("day-plan", "now")
                else -> vm.open(it, "settings")
            }
        }
        openOnResume = null
    }

    companion object {
        const val EXTRA_TALK = "talk"
        const val EXTRA_OPEN = "open"
        const val ACTION_START_ACTIVE_MODE = "com.kbhatiya999.jarvis.ACTION_START_ACTIVE_MODE"
        const val ACTION_START_HYPER_MODE = "com.kbhatiya999.jarvis.ACTION_START_HYPER_MODE"
        @Volatile var inForeground: Boolean = false
            private set
    }
}

@Composable
private fun KeyScreen(vm: JarvisViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var key by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val current = vm.jarvis.apiKey.observe()

    val keySettings = vm.jarvis.memory.settings.live()
    val needGemini = current == null || vm.editingKey
    val others = keySettings.missingKeys().filter { it != dev.freellm.Provider.GEMINI }
    val nextOther = others.firstOrNull()

    // 41/5.1 One-screen key setup: paste box + Save immediately, optional helper collapsed inside KeyPlaybook.
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("J.A.R.V.I.S.", color = Ui.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        if (needGemini) run {
        // Which Google user Gemini and AI Studio open as: required here once so Gemini Connectors, Skills, and API key links open in the right account.
        var email by remember { mutableStateOf(keySettings.googleEmail) }
        val emailValid = com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)
        KeyPlaybook(
            dev.freellm.Provider.GEMINI, key = "first-gemini", saveLabel = "Save", canSave = key.isNotBlank() && emailValid,
            title = if (current == null) "Gemini API key (free)" else "Replace the Gemini API key",
            note = if (!vm.editingKey) "Enter your Google email and paste one free Gemini key to start. Optional providers (Groq, OpenRouter, NVIDIA) can be added later in Settings." else null,
            onCancel = if (current != null) ({ vm.editingKey = false }) else null,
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
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
                )
                if (email.isNotBlank() && !emailValid) {
                    Text("Enter a valid Google email so Gemini links open in the right account.", fontSize = 12.sp, color = Ui.Bad)
                } else {
                    Text("Required so AI Studio, Gemini Skills, and Connectors open in your Google account.", fontSize = 12.sp, color = Ui.Muted)
                }
                com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioKeys(email.trim().takeIf { emailValid })
                    .let { WebButton(WebSite.AI_STUDIO, "Get free Gemini key", it) }
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, label = { Text("API key") }, placeholder = { Text("AIza... or AQ....") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text, compact = true) { show = !show } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (key.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.ProviderLinks.looksRight(dev.freellm.Provider.GEMINI, key)) {
                    Text("A Gemini key starts with ${com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStartHint(dev.freellm.Provider.GEMINI)} — check you copied the right one.", fontSize = 12.sp, color = Ui.Warn)
                }
                Text(if (current != null) "Current key ends in ...${current.takeLast(4)}. Stored only on this device, encrypted." else "Stored only on this device, encrypted.", fontSize = 12.sp, color = Ui.Muted)
            },
        )
        } else if (nextOther != null) {
            OtherKeyBlock(vm, nextOther)
        }
    }
}

/** One required key that is still missing: the page that makes it (a button, and the address in words), a paste field, and Save. Saved, the block goes away. */
@Composable
private fun OtherKeyBlock(vm: JarvisViewModel, p: dev.freellm.Provider) {
    val settings = vm.jarvis.memory.settings.live()
    var key by remember(p) { mutableStateOf("") }
    var show by remember(p) { mutableStateOf(false) }
    KeyPlaybook(
        p, title = "${p.label} API key", key = "first-${p.name}", saveLabel = "Save", canSave = key.isNotBlank(), onSave = { settings.addKey(p, "${p.label} key", key.trim()); vm.jarvis.memory.keySaved(p) },
        first = { KeyPageButton(p, settings) },
        paste = {
            OutlinedTextField(
                value = key, onValueChange = { key = it }, label = { Text("${p.label} API key") }, placeholder = { Text(com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStart(p) + "...") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text, compact = true) { show = !show } },
                modifier = Modifier.fillMaxWidth(),
            )
            if (key.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.ProviderLinks.looksRight(p, key)) {
                Text("A ${p.label} key starts with ${com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStartHint(p)} — check you copied the right one.", fontSize = 12.sp, color = Ui.Warn)
            }
            Text("Stored only on this device, encrypted.", fontSize = 12.sp, color = Ui.Muted)
        },
    )
}
