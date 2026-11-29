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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel


class MainActivity : ComponentActivity() {
    /** Opened from the Quick Settings tile: start listening once in front. */
    private var talkOnResume = false

    /** A screen to open once in front (the browser sent the user back from Aura's sign-in). */
    private var openOnResume: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        talkOnResume = intent?.getBooleanExtra(EXTRA_TALK, false) == true
        openOnResume = intent?.getStringExtra(EXTRA_OPEN)
        enableEdgeToEdge()
        ThemeStore.init(this) // before the first screen: the colours are chosen before anything is drawn
        AndroidPlatform.jarvis(this)
        RelayPollWorker.schedule(this)
        ModelTestWorker.schedule(this)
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
                    // Jarvis opens only once it has a key for every required provider (Gemini and Groq; OpenRouter and NVIDIA are optional): this screen asks for each missing one, with the page that makes it.
                    val keyScreen = vm.jarvis.apiKey.observe().isNullOrBlank() || vm.editingKey || vm.jarvis.memory.settings.live().missingKeys().isNotEmpty()
                    androidx.compose.runtime.CompositionLocalProvider(LocalManageAccounts provides (if (keyScreen) null else ({ vm.open("google-account", vm.screen) }))) {
                    SelectionContainer {
                    val topLevel = !keyScreen && (vm.screen == null || vm.screen == "today" || vm.screen == "mind" || vm.screen == "journal" || vm.screen == "settings")
                    val imeUp = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.weight(1f).let { if (topLevel && !imeUp) it.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.navigationBars) else it },
                        ) {
                    when {
                        keyScreen -> KeyScreen(vm)
                        vm.screen == "today" || vm.screen == "mind" -> TodayScreen(vm)
                        vm.screen == "journal" -> JournalScreen(vm)
                        vm.screen == "settings" -> SettingsScreen(vm)
                        vm.screen == "essentials" -> EssentialsScreen(vm)
                        vm.screen == "essentials-edit" -> EssentialsEditScreen(vm)
                        vm.screen == "jarvis" || vm.screen == "active" -> JarvisScreen(vm)
                        vm.screen == "routine" -> RoutineScreen(vm)
                        vm.screen == "appearance" -> AppearanceScreen(vm)
                        vm.screen == "models" -> ModelsScreen(vm)
                        vm.screen == "accounts" -> AccountsScreen(vm)
                        vm.screen == "models-allowed" -> AllowedModelsScreen(vm)
                        vm.screen == "memory" -> MemoryScreen(vm)
                        vm.screen == "memory-login" -> MemoryLoginScreen(vm)
                        vm.screen == "memory-export" -> MemoryExportScreen(vm)
                        vm.screen == "memory-convert" -> ConvertScreen(vm)
                        vm.screen == "gemini-app" -> GeminiAppScreen(vm)
                        vm.screen == "google-account" -> GoogleAccountScreen(vm)
                        vm.screen == "people" -> PeopleScreen(vm)
                        vm.screen == "help" -> HelpScreen(vm)
                        vm.screen == "contacts" -> ContactsScreen(vm)
                        vm.screen == "languages" -> LanguagesScreen(vm)
                        vm.screen == "check" -> CheckScreen(vm)
                        vm.screen == "logs" -> LogsScreen(vm)
                        vm.screen == "calls" -> CallsScreen(vm)
                        vm.screen == "setup" -> SetupScreen(vm)
                        else -> ChatScreen(vm)
                    }
                        }
                        if (topLevel && !imeUp) BottomBar(
                            selected = when (vm.screen) { null -> "chat"; "settings" -> "settings"; "journal" -> "journal"; else -> "today" },
                            awake = wake.awake, onSelect = { vm.go(if (it == "chat") null else it) }, onWake = wake.onTap,
                        )
                    }
                    }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_TALK, false)) talkOnResume = true
        intent.getStringExtra(EXTRA_OPEN)?.let { openOnResume = it }
    }

    override fun onStart() {
        super.onStart()
        // Messages from other Jarvises arrive live while the app is open.
        AndroidPlatform.jarvis(this).relay.acquireStream()
    }

    override fun onStop() {
        AndroidPlatform.jarvis(this).relay.releaseStream()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        AndroidPlatform.jarvis(this).relay.pollAsync()
        // v3: run what was waiting, and see what the Gemini app wrote since a hand-off.
        AndroidPlatform.jarvis(this).memory.onAppOpened()
        // Active mode can only (re)start while the app is in front, e.g. after a reboot.
        val settings = Settings(this)
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (settings.activeEnabled && mic && !ActiveModeService.running) ActiveModeService.start(this)
        if (talkOnResume && mic) ViewModelProvider(this)[JarvisViewModel::class.java].talkNow()
        talkOnResume = false
        openOnResume?.let { ViewModelProvider(this)[JarvisViewModel::class.java].open(it, "settings") }
        openOnResume = null
    }

    companion object {
        const val EXTRA_TALK = "talk"
        const val EXTRA_OPEN = "open"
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
    val others = keySettings.missingKeys().filter { it != com.kbhatiya999.jarvis.core.memory.Provider.GEMINI }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("J.A.R.V.I.S.", color = Ui.Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        if (others.isNotEmpty() && !vm.editingKey) {
            Text("Jarvis needs an API key from each of Gemini and Groq. Free ones are enough. Add the missing ones to continue. OpenRouter is optional: it adds a few free models and can be added later under Settings, Models & keys.")
            Spacer(Modifier.height(20.dp))
        }
        if (needGemini) run {
        Text(if (current == null) "Gemini API key" else "Replace the Gemini API key.", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        com.kbhatiya999.jarvis.core.memory.ProviderLinks.keySteps(com.kbhatiya999.jarvis.core.memory.Provider.GEMINI).forEachIndexed { i, step -> Text("${i + 1}. $step") }
        Spacer(Modifier.height(12.dp))
        // Which Google user Gemini's website opens as: its email, asked here once, because the key belongs to that account. Used only to open the website as that user.
        var email by remember { mutableStateOf(keySettings.googleEmail) }
        OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Your Google email") }, placeholder = { Text("you@gmail.com") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
        )
        Text("The Google account you use for Gemini. Jarvis opens Gemini and AI Studio pages as it. Stays on this phone.", fontSize = 12.sp, color = Ui.Muted)
        Spacer(Modifier.height(12.dp))
        com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioKeys(email.trim().takeIf { com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(it) })
            .let { WebButton(WebSite.AI_STUDIO, "Create an API key", it) }
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("API key") },
            placeholder = { Text("AIza...") },
            singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text) { show = !show } },
            modifier = Modifier.fillMaxWidth(),
        )
        if (current != null) {
            Text("Current key ends in ...${current.takeLast(4)}", fontSize = 12.sp, color = Ui.Muted)
        }
        Text("Stored only on this device, encrypted.", fontSize = 12.sp, color = Ui.Muted)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton("Save", enabled = key.isNotBlank()) {
                if (com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)) keySettings.googleEmail = email
                vm.saveKey(key)
                vm.jarvis.memory.keySaved(com.kbhatiya999.jarvis.core.memory.Provider.GEMINI)
            }
            if (current != null) AppButton("Cancel", ButtonKind.Text) { vm.editingKey = false }
        }
        }
        if (!vm.editingKey) others.forEach { p ->
            Spacer(Modifier.height(28.dp))
            OtherKeyBlock(vm, p)
        }
    }
}

/** One required key that is still missing: the page that makes it (a button, and the address in words), a paste field, and Save. Saved, the block goes away. */
@Composable
private fun OtherKeyBlock(vm: JarvisViewModel, p: com.kbhatiya999.jarvis.core.memory.Provider) {
    val settings = vm.jarvis.memory.settings.live()
    var key by remember(p) { mutableStateOf("") }
    var show by remember(p) { mutableStateOf(false) }
    Text("${p.label} API key", fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
    com.kbhatiya999.jarvis.core.memory.ProviderLinks.keySteps(p).forEachIndexed { i, step -> Text("${i + 1}. $step") }
    Spacer(Modifier.height(8.dp))
    KeyPageButton(p, settings)
    Text(settings.keyPage(p), fontSize = 12.sp, color = Ui.Muted)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = key,
        onValueChange = { key = it },
        label = { Text("${p.label} API key") },
        placeholder = { Text(com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStart(p) + "...") },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = { AppButton(if (show) "Hide" else "Show", ButtonKind.Text) { show = !show } },
        modifier = Modifier.fillMaxWidth(),
    )
    if (key.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.ProviderLinks.looksRight(p, key)) {
        Text("A ${p.label} key starts with ${com.kbhatiya999.jarvis.core.memory.ProviderLinks.keyStart(p)}. Check that you copied the right one.", fontSize = 12.sp, color = Ui.Warn)
    }
    Text("Stored only on this device, encrypted.", fontSize = 12.sp, color = Ui.Muted)
    Spacer(Modifier.height(8.dp))
    AppButton("Save ${p.label} key", enabled = key.isNotBlank()) { settings.addKey(p, "${p.label} key", key.trim()); vm.jarvis.memory.keySaved(p) }
}
