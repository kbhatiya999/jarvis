package com.kbhatiya999.jarvis

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.core.persona.PersonaImportResult
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.persona.VideoClipFocus
import com.kbhatiya999.jarvis.core.persona.VideoClipNote
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun personaSummary(settings: MemorySettings): String {
    val count = PersonaPluginRegistry.all(settings.personaPluginPacks()).size
    if (settings.stealthMode) return "$count installed"
    val active = settings.activePersonaPlugin()
    return "${active.displayName} · $count installed"
}

/**
 * Plan 75 (#32): Top-bar persona indicator (`"MJ MODE"` or active plugin badge + cached stage thumbnail).
 * Renders cleanly with `Ui` tokens (no hardcoded colors) and opens `"persona-plugins"` on tap.
 */
@Composable
fun PersonaTopBarBadge(vm: JarvisViewModel, originScreen: String? = null, showLabel: Boolean = true) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings
    settings.live()
    if (settings.stealthMode) return // 76/8.1 no persona art while stealth is on
    val plugin = settings.activePersonaPlugin()
    val badge = plugin.badgeLabel ?: return
    val photoFolder = settings.personaPhotoFolder(plugin.id)
    val thumb = remember(plugin.id, photoFolder) {
        PersonaPhotoRotator.cachedEntries(context, plugin.id, photoFolder)
            .firstOrNull()
            ?.let { PersonaPhotoRotator.decodeEntry(context, it) }
    }
    Row(
        modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
            vm.open("stage", originScreen) // 76/7.1 the badge is the way onto the stage; a long press there opens the persona settings
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        thumb?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "${plugin.displayName} stage visual",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)),
            )
        }
        if (showLabel || thumb == null) Chip(badge, ChipKind.Warn)
    }
}

/**
 * Plan 75 (#32): Extensible Multi-Persona Plugin manager (`PersonaPlugin` + `PersonaPluginRegistry`),
 * featuring built-in `default` and `mj` (Michael Jackson Stage) plugins, Wikimedia/SAF rotating visuals,
 * 3-tier Audio Vault, and JSON/SAF plugin pack import.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonaPluginsScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = vm.jarvis.memory.settings
    settings.live()

    val stealth = settings.stealthMode // 76/8.1
    val plugins = remember(settings.changes.observe()) {
        PersonaPluginRegistry.all(settings.personaPluginPacks())
    }
    val active = settings.activePersonaPlugin()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var photoTick by remember { mutableIntStateOf(0) }
    var photoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var photoLabel by remember { mutableStateOf<String?>(null) }

    val photoEntries = remember(active.id, settings.personaPhotoFolder(active.id), photoTick) {
        PersonaPhotoRotator.cachedEntries(context, active.id, settings.personaPhotoFolder(active.id))
    }

    LaunchedEffect(active.id, photoEntries.size, photoTick) {
        if (photoEntries.isNotEmpty()) {
            val idx = photoTick % photoEntries.size
            val entry = photoEntries[idx]
            photoBitmap = PersonaPhotoRotator.decodeEntry(context, entry)
            photoLabel = "${entry.label} (${idx + 1}/${photoEntries.size})"
        } else {
            photoBitmap = null
            photoLabel = null
        }
    }

    // Auto-rotate stage visual every ~60s (or plugin's configured rotationSeconds) when multiple visuals are cached.
    LaunchedEffect(active.id, photoEntries.size) {
        val periodMs = ((active.photo?.rotationSeconds ?: 60) * 1000L).coerceAtLeast(15_000L)
        while (photoEntries.size > 1) {
            delay(periodMs)
            photoTick++
        }
    }

    DisposableEffect(Unit) {
        onDispose { PersonaAudioVault.stopPlayback() }
    }

    fun activatePlugin(p: PersonaPlugin) {
        settings.activePersonaPluginId = p.id
        ThemeStore.applyPersonaTheme(p.theme?.toThemeSpec())
        statusMessage = "Activated ${p.displayName}."
    }

    val pickPhotoFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {}
            settings.setPersonaPhotoFolder(active.id, uri.toString())
            photoTick++
            statusMessage = "Saved SAF photo folder for ${active.displayName}."
        }
    }

    val pickAudioFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {}
            settings.setPersonaAudioFolder(active.id, uri.toString())
            statusMessage = "Saved SAF audio folder for ${active.displayName}."
        }
    }

    val pickGifFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {}
            settings.setPersonaGifFolder(active.id, uri.toString())
            statusMessage = "Saved SAF GIF folder for ${active.displayName}."
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val raw = try {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (e: Exception) {
                ""
            }
            when (val res = PersonaPluginRegistry.parseJsonPack(raw)) {
                is PersonaImportResult.Ok -> {
                    settings.addPersonaPluginPack(res.plugin.id, res.canonicalJson)
                    activatePlugin(res.plugin)
                    statusMessage = "Imported and activated '${res.plugin.displayName}'."
                }
                is PersonaImportResult.Failed -> {
                    statusMessage = res.message
                }
            }
        }
    }

    // 77/2.4 persona packs made by the Persona Studio: one .zip, checked before anything is unpacked
    val packImporter = remember { com.kbhatiya999.jarvis.persona.PersonaPackImporter() }
    val packStore = remember { com.kbhatiya999.jarvis.persona.PersonaPackStore(context) }
    var packTick by remember { mutableIntStateOf(0) }
    val packLauncher = androidx.activity.compose.rememberLauncherForActivityResult(packImporter.contract()) { uri ->
        if (uri != null) scope.launch {
            statusMessage = when (val r = packImporter.importUri(context, uri)) {
                is com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult.Installed -> "Installed pack '${r.manifest.name}' (version ${r.manifest.version})."
                is com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult.NotNewer -> "Pack '${r.id}' version ${r.offeredVersion} is not newer than the installed ${r.installedVersion}."
                is com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult.Invalid -> "Not installed: " + com.kbhatiya999.jarvis.persona.PersonaPackImporter.describe(r.errors)
                is com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult.Failed -> "Could not install: ${r.message}"
            }
            com.kbhatiya999.jarvis.persona.PersonaPacks.sync(context, settings)
            ThemeStore.applyPersonaTheme(settings.activePersonaPlugin().theme?.toThemeSpec())
            packTick++
        }
    }

    Page("Persona plugins", onBack = { vm.closeScreen() }) {
        Block("Persona packs") {
            Hint("A pack is a .zip made with the Persona Studio: pictures, short clips, audio bites and the coach style. It is checked before it is installed (up to 25 MB).")
            val packs = remember(packTick) { packStore.list() }
            packs.forEachIndexed { idx, m ->
                val on = active.id == m.id
                PrefRow(if (stealth) "Persona pack ${idx + 1}" else m.name, if (on) "Version ${m.version}, on stage" else "Version ${m.version}", last = false) {
                    if (!on) AppButton("Activate", ButtonKind.Done, compact = true) { activatePlugin(PersonaPluginRegistry.resolve(m.id, settings.personaPluginPacks())) }
                    AppButton("Remove", ButtonKind.Danger, compact = true) {
                        packStore.delete(m.id)
                        com.kbhatiya999.jarvis.persona.PersonaPacks.sync(context, settings)
                        ThemeStore.applyPersonaTheme(settings.activePersonaPlugin().theme?.toThemeSpec())
                        packTick++
                    }
                }
            }
            AppButton("Import a pack (.zip)", ButtonKind.Open) { packLauncher.launch(packImporter.mimeTypes) }
        }
        Block("Installed personas") {
            Hint("Hot-swappable persona packs customize theme colors, rotating visuals, audio vault clips/TTS, and coaching cadence. Switch by tap or by voice (e.g. \"turn on MJ mode\" / \"turn off MJ mode\").")
            plugins.forEachIndexed { idx, p ->
                val isCurrent = p.id == active.id
                if (idx > 0) BlockDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        activatePlugin(p)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (stealth) "Persona ${idx + 1}" else p.displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            if (!stealth) p.badgeLabel?.let { Chip(it, ChipKind.Warn) }
                            if (isCurrent) Chip("Active", ChipKind.Ok)
                        }
                        Text(if (stealth) (if (isCurrent) "Active persona" else "Installed persona") else p.subtitle, fontSize = 12.sp, color = Ui.Muted)
                    }
                    if (!isCurrent) {
                        AppButton("Use", ButtonKind.Done, compact = true) { activatePlugin(p) }
                    } else if (!p.builtIn) {
                        AppButton("Remove", ButtonKind.Danger, compact = true) {
                            settings.removePersonaPluginPack(p.id)
                            ThemeStore.applyPersonaTheme(settings.activePersonaPlugin().theme?.toThemeSpec())
                            statusMessage = if (stealth) "Removed persona." else "Removed ${p.displayName}."
                        }
                    }
                }
            }
            statusMessage?.let { Hint(if (stealth) "Updated." else it, Ui.Accent) }
        }

        if (active.photo != null) {
            Block(if (stealth) "Stage visuals" else "Stage visuals (${active.displayName})") {
                val bmp = photoBitmap
                if (stealth) {
                    Hint("Visuals hidden in Stealth Mode (${photoEntries.size} saved).")
                } else if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "${active.displayName} visual",
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier
                            .width(180.dp)
                            .aspectRatio(4f / 5f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { photoTick++ },
                    )
                    photoLabel?.let { Hint("$it · tap photo to rotate (auto every ${active.photo!!.rotationSeconds}s)") }
                } else {
                    Hint("Offline / clean fallback: tap Fetch Wikimedia Photos to cache visuals locally, or pick a local SAF photo folder.")
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppButton("Fetch Wikimedia photos", ButtonKind.Primary, compact = true) {
                        val photoSpec = active.photo ?: return@AppButton
                        statusMessage = "Fetching Wikimedia Commons visuals…"
                        scope.launch {
                            statusMessage = PersonaPhotoRotator.fetchFromWikimedia(context, active.id, photoSpec)
                            photoTick++
                        }
                    }
                    if (photoEntries.size > 1) {
                        AppButton("Rotate now", ButtonKind.Secondary, compact = true) { photoTick++ }
                    }
                    AppButton("Pick photo folder (SAF)", ButtonKind.Open, compact = true) {
                        pickPhotoFolder.launch(null)
                    }
                    if (settings.personaPhotoFolder(active.id) != null) {
                        AppButton("Clear folder", ButtonKind.Text, compact = true) {
                            settings.setPersonaPhotoFolder(active.id, null)
                            photoTick++
                        }
                    }
                }
            }
        }

        if (active.audio != null) {
            val audioSpec = active.audio!!
            val savedTrim = settings.personaAudioTrim(active.id)
            var startMsText by remember(active.id) { mutableStateOf(if (savedTrim.first > 0L) savedTrim.first.toString() else "") }
            var endMsText by remember(active.id) { mutableStateOf(if (savedTrim.second > 0L) savedTrim.second.toString() else "") }
            val clipCount = remember(active.id, settings.personaAudioFolder(active.id), statusMessage) {
                PersonaAudioVault.listClips(context, active.id, settings.personaAudioFolder(active.id)).size
            }
            Block(if (stealth) "3-Tier Audio Vault & TTS" else "3-Tier Audio Vault & TTS (${active.displayName})") {
                Hint("Tier 1: Internet Archive + Wikimedia Commons zero-login clips · Tier 2: SAF audio folder + trim · Tier 3: TTS fallback (${audioSpec.ttsRate}x / ${audioSpec.ttsPitch}x). Cached/local clips: $clipCount.")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppButton("Play clip / TTS", ButtonKind.Primary, compact = true) {
                        val (sMs, eMs) = settings.personaAudioTrim(active.id)
                        PersonaAudioVault.playNextOrSpeak(
                            context,
                            active.id,
                            audioSpec,
                            settings.personaAudioFolder(active.id),
                            sMs,
                            eMs,
                        ) { statusMessage = it }
                    }
                    AppButton("Fetch remote clips", ButtonKind.Secondary, compact = true) {
                        statusMessage = "Searching Internet Archive & Wikimedia Commons…"
                        scope.launch {
                            statusMessage = PersonaAudioVault.fetchRemoteClips(context, active.id, audioSpec)
                        }
                    }
                    AppButton("Test TTS", ButtonKind.Secondary, compact = true) {
                        PersonaAudioVault.speakCatchphrase(context, audioSpec) { statusMessage = it }
                    }
                    AppButton("Pick audio folder (SAF)", ButtonKind.Open, compact = true) {
                        pickAudioFolder.launch(null)
                    }
                    AppButton("Stop", ButtonKind.Text, compact = true) {
                        PersonaAudioVault.stopPlayback()
                        statusMessage = "Audio stopped."
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = startMsText,
                        onValueChange = { startMsText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Trim start ms") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = endMsText,
                        onValueChange = { endMsText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Trim end ms") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton("Save trim", ButtonKind.Done, compact = true) {
                        settings.setPersonaAudioTrim(
                            active.id,
                            startMsText.toLongOrNull() ?: 0L,
                            endMsText.toLongOrNull() ?: 0L,
                        )
                        statusMessage = "Saved clip trim window."
                    }
                }
            }
        }

        active.gifs?.let { gifSpec ->
            var selectedPurpose by remember(active.id) { mutableStateOf(PersonaGifPurpose.WAKE_GREETING) }
            var gifTick by remember(active.id) { mutableIntStateOf(0) }
            val cachedGifsCount = remember(active.id, selectedPurpose, settings.personaGifFolder(active.id), statusMessage, gifTick) {
                PersonaGifVault.entriesFor(context, active.id, selectedPurpose, settings.personaGifFolder(active.id)).size
            }
            Block(if (stealth) "Stage GIF Vault & Lock-Screen Alert" else "Stage GIF Vault & Lock-Screen Alert (${active.displayName})") {
                Hint("6 purpose buckets (Wake, Celebration, Urgent Nudge, Focus Rehearsal, Calm Recovery, Random) · Cached for ${selectedPurpose.label}: $cachedGifsCount · Animates when Battery Saver & low-RAM are off.")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        PersonaGifPurpose.WAKE_GREETING,
                        PersonaGifPurpose.URGENCY_NUDGE,
                        PersonaGifPurpose.CELEBRATION_DONE,
                        PersonaGifPurpose.RANDOM_STAGE,
                    ).forEach { purpose ->
                        ChoiceChip(purpose.label, selectedPurpose == purpose) {
                            selectedPurpose = purpose
                            gifTick++
                        }
                    }
                }
                if (stealth) {
                    Hint("Stage clips hidden in Stealth Mode ($cachedGifsCount cached for ${selectedPurpose.label}).")
                } else {
                    PersonaGifView(
                        plugin = active,
                        purpose = selectedPurpose,
                        shuffleTick = gifTick,
                        localGifFolderUri = settings.personaGifFolder(active.id),
                        localPhotoFolderUri = settings.personaPhotoFolder(active.id),
                        modifier = Modifier
                            .width(180.dp)
                            .aspectRatio(4f / 5f)
                            .clip(RoundedCornerShape(12.dp)),
                    ) { gifTick++ }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppButton("Fetch Wikimedia GIFs", ButtonKind.Primary, compact = true) {
                        statusMessage = "Fetching Wikimedia Commons GIFs across stage moods…"
                        scope.launch {
                            statusMessage = PersonaGifVault.fetchAllBuckets(context, active.id, gifSpec)
                            gifTick++
                        }
                    }
                    AppButton("Pick GIF folder (SAF)", ButtonKind.Open, compact = true) {
                        pickGifFolder.launch(null)
                    }
                    AppButton("Preview Full-Screen Stage Alert", ButtonKind.Done, compact = true) {
                        val headline = when (selectedPurpose) {
                            PersonaGifPurpose.URGENCY_NUDGE -> "Hard Deadline Approaching!"
                            PersonaGifPurpose.CELEBRATION_DONE -> "Showtime Complete!"
                            PersonaGifPurpose.WAKE_GREETING -> "${active.displayName} Wake Check-In"
                            else -> "${active.displayName} Spotlight"
                        }
                        val quote = active.audio?.sampleCatchphrases?.firstOrNull() ?: "Step up and lock in your next action."
                        AndroidProactive.postPersonaStageAlert(context, selectedPurpose, headline, quote)
                        context.startActivity(FullScreenPersonaAlertActivity.intent(context, selectedPurpose, headline, quote))
                    }
                    if (settings.personaGifFolder(active.id) != null) {
                        AppButton("Clear GIF folder", ButtonKind.Text, compact = true) {
                            settings.setPersonaGifFolder(active.id, null)
                            gifTick++
                        }
                    }
                }
            }
        }

        active.prompt?.let { promptSpec ->
            Block("Cadence & Decision Lenses") {
                if (stealth) {
                    Hint("Hidden in Stealth Mode (${promptSpec.decisionLenses.size} lenses).")
                } else {
                    Text(promptSpec.styleInstructions, fontSize = 13.sp, color = Ui.Text)
                    promptSpec.decisionLenses.forEach { lens ->
                        Text("• $lens", fontSize = 12.sp, color = Ui.Muted)
                    }
                }
            }
        }

        // Plan 75c-QW (#35a): Video Search & Timestamped Clip Notes
        run {
            var searchQuery by remember(active.id, stealth) { mutableStateOf(if (stealth) "" else active.displayName) }
            var videoResults by remember(active.id) { mutableStateOf<List<PersonaVideoVault.VideoCandidate>>(emptyList()) }
            var clipTitle by remember(active.id) { mutableStateOf("") }
            var clipUrl by remember(active.id) { mutableStateOf("") }
            var clipStartMs by remember(active.id) { mutableStateOf("12000") }
            var clipEndMs by remember(active.id) { mutableStateOf("18000") }
            var clipFocus by remember(active.id) { mutableStateOf(VideoClipFocus.FACE) }
            var clipPurpose by remember(active.id) { mutableStateOf(PersonaGifPurpose.WAKE_GREETING) }
            var clipNoteText by remember(active.id) { mutableStateOf("") }
            val pickLocalVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                if (uri != null) {
                    try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {}
                    clipUrl = uri.toString()
                    if (clipTitle.isBlank()) clipTitle = uri.lastPathSegment?.substringAfterLast('/') ?: "Local stage video"
                    statusMessage = "Selected SAF video for timestamp note."
                }
            }
            val savedNotes = remember(active.id, settings.changes.observe(), statusMessage) {
                settings.personaVideoNotes(active.id)
            }
            Block("Video Clip & Dance Timestamp Notes") {
                Hint("Search Internet Archive (movies) + Wikimedia Commons (video) or pick a local SAF video, then save Face / Dance Step / Interview timestamps ready for 9:16 portrait GIF extraction.")
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search Archive / Wikimedia videos") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppButton("Search Archive & Wikimedia Video", ButtonKind.Primary, compact = true) {
                        statusMessage = "Searching Internet Archive & Wikimedia Commons videos…"
                        scope.launch {
                            val (hits, msg) = PersonaVideoVault.searchVideos(searchQuery)
                            videoResults = hits
                            statusMessage = msg
                        }
                    }
                    AppButton("Pick local video (SAF)", ButtonKind.Open, compact = true) {
                        pickLocalVideo.launch(arrayOf("video/*"))
                    }
                }
                videoResults.forEach { hit ->
                    PrefRow(
                        if (stealth) "${hit.source}: Clip" else "${hit.source}: ${hit.title}",
                        if (stealth) "Hidden in Stealth Mode" else hit.url.take(64),
                        onClick = {
                            clipTitle = hit.title
                            clipUrl = hit.url
                            statusMessage = "Selected '${hit.title}'."
                        },
                    )
                }
                OutlinedTextField(value = clipTitle, onValueChange = { clipTitle = it }, label = { Text("Clip title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = clipUrl, onValueChange = { clipUrl = it }, label = { Text("Video URL or SAF URI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = clipStartMs,
                        onValueChange = { clipStartMs = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Start ms") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = clipEndMs,
                        onValueChange = { clipEndMs = it.filter { ch -> ch.isDigit() } },
                        label = { Text("End ms") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    VideoClipFocus.entries.forEach { f ->
                        ChoiceChip(f.label, clipFocus == f) { clipFocus = f }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        PersonaGifPurpose.WAKE_GREETING,
                        PersonaGifPurpose.CELEBRATION_DONE,
                        PersonaGifPurpose.URGENCY_NUDGE,
                        PersonaGifPurpose.CALM_RECOVERY,
                    ).forEach { p ->
                        ChoiceChip(p.label, clipPurpose == p) { clipPurpose = p }
                    }
                }
                OutlinedTextField(value = clipNoteText, onValueChange = { clipNoteText = it }, label = { Text("Timestamp note / framing clue") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                AppButton("Save Timestamp Note", ButtonKind.Done, compact = true, enabled = clipTitle.isNotBlank() && clipUrl.isNotBlank()) {
                    val sMs = clipStartMs.toLongOrNull() ?: 0L
                    val eMs = (clipEndMs.toLongOrNull() ?: (sMs + 5000L)).coerceAtLeast(sMs + 500L)
                    settings.addPersonaVideoNote(
                        active.id,
                        VideoClipNote(
                            id = "clip-${System.currentTimeMillis()}",
                            title = clipTitle.trim(),
                            videoUrlOrUri = clipUrl.trim(),
                            startMs = sMs,
                            endMs = eMs,
                            focusType = clipFocus,
                            purposeTag = clipPurpose,
                            note = clipNoteText.trim(),
                        ),
                    )
                    statusMessage = "Saved timestamp note '${clipTitle.trim()}' (${sMs / 1000}s–${eMs / 1000}s)."
                    clipTitle = ""
                    clipNoteText = ""
                }
                savedNotes.forEachIndexed { idx, vn ->
                    BlockDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (stealth) "Saved clip" else vn.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
                                Chip(vn.focusType.label, ChipKind.Neutral)
                                Chip(vn.purposeTag.label, ChipKind.Warn)
                            }
                            Text(
                                "${vn.startMs / 1000}s–${vn.endMs / 1000}s" + if (stealth) "" else " · ${vn.note.ifBlank { vn.videoUrlOrUri.take(48) }}",
                                fontSize = 12.sp,
                                color = Ui.Muted,
                            )
                        }
                        if (!vn.builtIn) {
                            AppButton("Remove", ButtonKind.Danger, compact = true) {
                                settings.removePersonaVideoNote(active.id, vn.id)
                                statusMessage = "Removed '${vn.title}'."
                            }
                        }
                    }
                }
            }
        }

        Block("+ Import Persona Plugin") {
            Hint("Import a JSON persona pack via file picker or clipboard (theme palette, Wikimedia/Archive queries, TTS rate/pitch, cadence, and decision lenses).")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppButton("+ Import JSON file (SAF)", ButtonKind.Primary, compact = true) {
                    importJsonLauncher.launch(arrayOf("application/json", "text/*"))
                }
                AppButton("Paste JSON pack", ButtonKind.Done, compact = true) {
                    val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                    if (clip.isBlank()) {
                        statusMessage = "Clipboard is empty. Copy a persona plugin JSON first."
                    } else {
                        when (val res = PersonaPluginRegistry.parseJsonPack(clip)) {
                            is PersonaImportResult.Ok -> {
                                settings.addPersonaPluginPack(res.plugin.id, res.canonicalJson)
                                activatePlugin(res.plugin)
                                statusMessage = "Imported and activated '${res.plugin.displayName}'."
                            }
                            is PersonaImportResult.Failed -> statusMessage = res.message
                        }
                    }
                }
                AppButton("Copy sample JSON", ButtonKind.Secondary, compact = true) {
                    copyText(context, SAMPLE_PERSONA_JSON)
                    Toast.makeText(context, "Copied sample PersonaPlugin JSON", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

private const val SAMPLE_PERSONA_JSON = """{
  "id": "coach-zen",
  "displayName": "Zen Master",
  "badgeLabel": "ZEN",
  "subtitle": "Minimal dark calm with slow cadence",
  "voiceTriggers": ["zen mode", "zen master"],
  "theme": {
    "name": "Zen Ink",
    "dark": true,
    "colors": { "background": "#0B1014", "accent": "#66BB6A" }
  },
  "audio": { "ttsRate": 0.92, "ttsPitch": 0.95, "sampleCatchphrases": ["Breathe and begin one step."] },
  "prompt": {
    "styleInstructions": "Calm, deliberate, unhurried mentor.",
    "decisionLenses": ["Simplify to one essential next action."]
  }
}"""
