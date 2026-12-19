package com.kbhatiya999.jarvis

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import com.kbhatiya999.jarvis.living.LocalLook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.ConversionChecks
import com.kbhatiya999.jarvis.core.memory.ConvertPlan
import com.kbhatiya999.jarvis.core.memory.ConvertReadiness
import com.kbhatiya999.jarvis.core.memory.ConvertReport
import com.kbhatiya999.jarvis.core.memory.ConvertStage
import com.kbhatiya999.jarvis.core.memory.ConvertStatus
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.Memory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private val kindNames = mapOf(
    "Area" to "Areas", "Person" to "people", "Task" to "tasks", "Routine" to "routines",
    "Obstacle" to "obstacles", "Note" to "notes", "Event" to "events",
)

/** What each mark on a draft asks of the model (see the skill's `convert` command). */
private val markNames = mapOf(
    "secret" to "text withheld (it looked like a secret)",
    "define" to "Areas to define",
    "type" to "what kind of thing it is",
    "home" to "which home it belongs in",
    "link" to "hurdles that block nothing yet",
    "lesson" to "feelings that may become notes",
    "form" to "drafts to shape",
)

/** Settings, Convert earlier memory: the earlier layout moved to the new one, in the safe order: copies first, nothing erased until they are proven. */
@Composable
fun ConvertScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Convert earlier memory",
    "Moves your earlier memory to the new format: copied word for word, formed by Gemini, checked before the copy is removed. Nothing is deleted before a verified backup.",
) { intro -> ConvertSection(vm, intro) }

@Composable
private fun ConvertSection(vm: JarvisViewModel, intro: String) {
    val look = LocalLook.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    var layout by remember { mutableStateOf<String?>(settings.graphLayout) }
    var lookError by remember { mutableStateOf<String?>(null) }
    var nodes by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf<ConvertStatus?>(null) }

    fun refresh() { if (settings.neo4jConfigured) memory.convertStatusAsync { st, _ -> if (st != null) status = st } }
    fun look() {
        lookError = null
        if (!settings.neo4jConfigured) return
        memory.checkGraph { state, error -> lookError = error; if (state != null) { layout = state.layout.name; nodes = state.nodes } }
        refresh()
    }
    LaunchedEffect(Unit) { look() }

    Block("Convert earlier memory") {
        Hint(intro)
        if (!stealth) AccountPicker(settings)
        when {
            !settings.neo4jConfigured -> Note("Connect memory first (Settings, Memory connection).", look.amber)
            lookError != null -> Text("Could not look: ${scrub(lookError!!)}", fontSize = 13.sp, color = look.red)
            layout == null -> Note("Looking at the database…")
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (layout) {
                        "OLD" -> "Holds your earlier memory (${nodes ?: "?"} nodes). It is replaced in place, after a verified backup."
                        "EMPTY" -> "Empty: ready to be set up and converted into."
                        "JARVIS" -> "Set up for the new layout."
                        else -> "Holds something else. The app does not convert into it."
                    },
                    fontSize = 13.sp, color = if (layout == "OLD") look.amber else look.muted, modifier = Modifier.weight(1f),
                )
                AppButton("Look again", ButtonKind.Text, compact = true) { look() }
            }
        }
        status?.let { WhereNext(it) }
    }

    // 35/2.4: the conversion is one Playbook, one step at a time; its steps are the ones that fit where the database is (the layout), and it starts at the first one not done.
    val stage = status?.stage
    val steps: List<PlaybookStep> = when {
        layout == "OLD" -> listOf(
            PlaybookStep("A snapshot in Aura", "Optional: a second way back.") { SnapshotStep(settings) },
            PlaybookStep("A complete backup file", "Make it, and keep a copy off this phone.", ready = settings.backupComplete) { BackupStep(memory, settings) },
            PlaybookStep("Gemini first", "Add the new skill so it is ready when the database is.") { GeminiFirstStep(vm) },
            PlaybookStep("Erase this database", "Allowed only after the complete backup.") { EraseStep(memory, settings, nodes) },
        )
        layout == "EMPTY" -> listOf(
            PlaybookStep("Set up the new layout", "Adds no data of yours.") { SetUpStep(memory) { look() } },
            PlaybookStep("Convert", "Copy it all, then draft it.") { ConvertStep(vm, memory, settings, setUp = false, status = status, refresh = { refresh() }) },
        )
        layout == "JARVIS" -> buildList {
            add(PlaybookStep(if (stage == ConvertStage.INTERRUPTED) "Finish the conversion" else "Convert", "Copy it all, then draft it.", ready = stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING || stage == ConvertStage.DONE) { ConvertStep(vm, memory, settings, setUp = true, status = status, refresh = { refresh() }) })
            if (stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING || stage == ConvertStage.DONE) {
                add(PlaybookStep("Gemini forms it", "Reply to Gemini until nothing is left.", ready = stage != ConvertStage.FORMING) { FormStep(vm, memory, status) { refresh() } })
                add(PlaybookStep("Check, then remove the copy", "Nothing is removed until every check passes.") { CheckStep(vm, memory) { refresh() } })
            }
        }
        else -> emptyList()
    }
    if (steps.isNotEmpty()) Playbook(
        steps, key = "convert-$layout", finishLabel = "",
        startAt = when {
            layout == "OLD" -> if (!settings.backupComplete) 1 else if (!settings.skillAdded) 2 else 3
            layout == "JARVIS" -> when (stage) { ConvertStage.FORMING -> 1; ConvertStage.CHECKING, ConvertStage.DONE -> 2; else -> 0 }
            else -> 0
        },
    )
}

/** The one thing to do next, read from the database (so it is right after the app was closed, updated or killed mid-run). */
@Composable
private fun WhereNext(status: ConvertStatus) {
    val stage = status.stage
    val next = when {
        stage == ConvertStage.INTERRUPTED -> "Cut short (${status.legacy} copied, ${status.unaccounted} not yet accounted for): choose the same backup file and convert again."
        stage == ConvertStage.FORMING -> "${status.left} drafts are left for Gemini to form."
        stage == ConvertStage.CHECKING -> "Nothing left to form: check that nothing was lost, then remove the copy."
        stage == ConvertStage.DONE -> "Done: converted, nothing lost, copy removed."
        else -> null
    }
    next?.let { Hint(it, LocalLook.current.amber) }
}

// ---- 1. the Aura snapshot (optional)

@Composable
private fun SnapshotStep(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    val look = LocalLook.current
    settings.live()
    Note("In Aura: this instance, Snapshots, Take snapshot, wait for Completed. It is a second way back. Aura Free may not offer one.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = settings.snapshotAttested, onCheckedChange = { settings.snapshotAttested = it }, colors = monolithCheckboxColors())
        Text("I took a snapshot (optional)", fontSize = 14.sp, color = look.text)
    }
}

// ---- 2. the complete backup

@Composable
private fun BackupStep(memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    val look = LocalLook.current
    val context = LocalContext.current
    settings.live()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var problems by remember { mutableStateOf<List<String>>(emptyList()) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }

    Note("Everything in the database as a file in Downloads, read back and compared. Only a file that passes counts.")
    AppButton(if (busy) "Backing up…" else "Make the complete backup", ButtonKind.Primary, enabled = settings.neo4jConfigured && !busy) {
            busy = true; problems = emptyList(); saved = null; status = "Reading…"
            memory.backupAsync(progress = { status = it }) { result, error ->
                if (result == null) { busy = false; problems = listOfNotNull(error); status = null; return@backupAsync }
                if (!result.trusted) {
                    busy = false; status = null
                    problems = result.outcome.problems.ifEmpty { listOf("The copy is not complete (private items or the skill's own nodes are missing).") }
                    return@backupAsync
                }
                val name = "jarvis-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"
                val uri = ExportFiles.saveToDownloads(context, name, result.export.json)
                val back = uri?.let { runCatching { context.contentResolver.openInputStream(it)?.bufferedReader()?.use { r -> r.readText() } }.getOrNull() }
                busy = false
                if (uri == null || back != result.export.json) {
                    problems = listOf("The file could not be saved and read back from Downloads (it needs Android 10 or newer). Nothing was recorded.")
                    status = null
                } else {
                    memory.recordBackup(result, name)
                    saved = uri
                    status = "Saved Download/$name and read back from the phone: ${result.export.nodes} nodes and ${result.export.relationships} relationships, every property matching the database, and the converter can read it."
                }
            }
        }
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    if (!settings.neo4jConfigured) Note("Connect memory first.", look.amber)
    status?.let { Text(scrub(it), fontSize = 13.sp, color = if (saved != null) look.go else look.muted) }
    problems.forEach { Text("• ${scrub(it)}", fontSize = 13.sp, color = look.red) }
    if (saved == null && settings.backupComplete) Note("Last verified backup: ${settings.backupFile} (${settings.backupNodes} nodes, ${settings.backupRelationships} relationships).", look.muted)
    saved?.let { uri -> AppButton("Copy it somewhere safe: Share…", ButtonKind.Secondary) { ExportFiles.share(context, uri) } }
    Note("The file holds everything, private items too. Keep a second copy off this phone.", look.amber)
}

// ---- 3. Gemini first

@Composable
private fun GeminiFirstStep(vm: JarvisViewModel) {
    Note("The connector needs no change. Add the new skill now under another name (for example jarvis-new): the old one keeps working until the move is done.")
    ConnectorStep(vm, showSkip = false)
    SkillStep(vm, showSkip = false)
}

// ---- 4. the erase

@Composable
private fun EraseStep(memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, nodes: Long?) {
    val look = LocalLook.current
    settings.live()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    val ready = settings.backupComplete

    Text("This deletes everything in the database, and only after the complete backup.", fontSize = 13.sp, color = look.amber)
    Note("It checks again that the database still matches the backup, and refuses if anything was written since.")
    if (!settings.snapshotAttested) Note("No snapshot: the backup file is the only copy.", look.amber)
    if (!ready) Note("Not yet: make the backup first.", look.amber)
    OutlinedTextField(
        typed, { typed = it }, label = { Text("Type the number of nodes to erase${nodes?.let { " ($it)" } ?: ""}") },
        singleLine = true, enabled = ready && !busy, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
    )
    AppButton(if (busy) "Working…" else "Erase this database", ButtonKind.Danger, enabled = ready && !busy && typed.isNotBlank()) {
        busy = true; result = "Checking…"
        memory.eraseAsync(typed, progress = { result = it }) { outcome -> busy = false; ok = outcome.ok; result = outcome.message }
    }
    val scrub = memory.stealthScrub()
    result?.let { Text(scrub(it), fontSize = 13.sp, color = if (ok) look.go else if (busy) look.muted else look.red) }
}

// ---- 5. set up

@Composable
private fun SetUpStep(memory: Memory, after: () -> Unit) {
    val look = LocalLook.current
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Note("Creates the labels, indexes, Archive and moment slots. Adds none of your data.")
    AppButton("Set up the database", ButtonKind.Done, enabled = !busy) { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false; after() } }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Setup")) look.red else look.go) }
}

// ---- 6 to 8. convert, form with Gemini, check and remove the copy

@Composable
private fun ConvertStep(vm: JarvisViewModel, memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, setUp: Boolean, status: ConvertStatus?, refresh: () -> Unit) {
    val look = LocalLook.current
    settings.live() // it shows the name of the backup file, which an earlier step sets
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var readiness by remember { mutableStateOf<ConvertReadiness?>(null) }
    var plan by remember { mutableStateOf<ConvertPlan?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<ConvertReport?>(null) }
    var runError by remember { mutableStateOf<String?>(null) }

    fun look() { if (setUp) memory.convertReadinessAsync { r, _ -> readiness = r } }
    LaunchedEffect(setUp) { look() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileError = null; plan = null; report = null
        scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull() }
            if (text == null) { fileError = "The file could not be read."; return@launch }
            if (text.length > 30_000_000) { fileError = "That file is too large to be a memory backup."; return@launch }
            val (p, problem) = withContext(Dispatchers.Default) { memory.planConvert(text) }
            plan = p; fileError = problem
        }
    }

    val stage = status?.stage
    val interrupted = stage == ConvertStage.INTERRUPTED
    if (stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING || stage == ConvertStage.DONE) {
        Text("✓ Done: ${status.legacy} items copied whole and ${status.drafted} drafted in the new layout.", fontSize = 13.sp, color = look.go)
        return
    }
    if (!setUp) {
        Note("Set up the new layout first.", look.amber)
        return
    }
    Note(
        (if (interrupted) "Choose the same backup file as before: " else "Choose the backup file: ") + "${settings.backupFile ?: "the one made earlier, or one from Settings, Export memory"}. It is read on the phone and never uploaded. " +
            if (interrupted) "What is already written stays; only what is missing is written." else "Every item is copied word for word, then drafted by simple rules; what needs judgement is marked for Gemini."
    )
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    AppButton(if (plan == null) "Choose the backup file" else "Choose another file", ButtonKind.Secondary, enabled = !running) { picker.launch(arrayOf("*/*")) }
    fileError?.let { Text(scrub(it), fontSize = 13.sp, color = look.red) }
    plan?.let { PlanSummary(it, scrub) }
    val state = readiness
    val canRun = plan != null && !running && (state == ConvertReadiness.Ready || state is ConvertReadiness.Resume)
    AppButton(if (running) "Converting…" else if (interrupted) "Finish the conversion" else "Convert", ButtonKind.Primary, enabled = canRun) {
        val p = plan ?: return@AppButton
        running = true; runError = null; report = null; progress = "Starting…"
        memory.runConvertAsync(p, progress = { progress = it }) { r, e -> running = false; report = r; runError = e; progress = null; look(); refresh() }
    }
    when {
        plan == null -> Note("Choose the file first.")
        state == ConvertReadiness.AlreadyConverted -> Text("The app's part is already done in this database.", fontSize = 13.sp, color = look.go)
        state is ConvertReadiness.Resume -> Note("An earlier run was cut short. This carries on; nothing is duplicated and notes you wrote since are kept.", look.amber)
        state is ConvertReadiness.HasOtherData -> Text("This database still holds ${state.nodes} items of the earlier layout. Erase it first.", fontSize = 13.sp, color = look.amber)
        state == ConvertReadiness.NotSetUp -> Text("The database is not set up yet.", fontSize = 13.sp, color = look.amber)
        !canRun && !running -> Note("Looking at the database…")
    }
    progress?.let { Note(scrub(it), look.muted) }
    runError?.let { Text("Failed: ${scrub(it)}", fontSize = 13.sp, color = look.red) }
    report?.let { ReportSummary(it, stealth, scrub) }
}

@Composable
private fun PlanSummary(p: ConvertPlan, scrub: (String) -> String) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${p.sourceNodes} items and ${p.sourceRelationships} links in the file${if (p.exportedAt.isNotBlank()) ", written ${p.exportedAt}" else ""}.", fontSize = 13.sp, color = look.text)
        Text("All of them are copied whole. Drafted in the new layout: ${p.totalNodes} items (" + p.nodes.entries.joinToString(", ") { "${it.value} ${kindNames[it.key] ?: it.key}" } + ").", fontSize = 13.sp, color = look.muted)
        if (p.archived > 0) Note("${p.archived} older versions go straight to the Archive.")
        if (p.flagged.isNotEmpty()) {
            Text("${p.flagged.values.sum()} drafts are left for Gemini to form: " + p.flagged.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${markNames[it.key] ?: it.key}" } + ".", fontSize = 13.sp, color = look.amber)
        }
        p.notes.forEach { Note(scrub(it)) }
    }
}

@Composable
private fun ReportSummary(r: ConvertReport, stealth: Boolean, scrub: (String) -> String) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (r.ok) {
            Text("Done. ${r.staged} items and ${r.stagedLinks} links copied whole; ${r.written.filterKeys { it != "Profile" }.values.sum()} drafted; ${r.accounted} accounted for. All ${r.checks.size} integrity checks and all the loss checks passed.", fontSize = 13.sp, color = look.go)
        } else {
            Text(if (r.completed) "Written, but something is wrong:" else "The conversion did not finish:", fontSize = 13.sp, color = look.red)
            r.problems.forEach { Text("• ${scrub(it)}", fontSize = 13.sp, color = look.red) }
            r.violations.forEach { v ->
                val detail = if (stealth) "${v.violations.size} item(s)" else v.violations.take(3).joinToString(", ")
                Text("• check failed: ${v.name} ($detail)", fontSize = 13.sp, color = look.red)
            }
            r.losses.forEach { v ->
                val detail = if (stealth) "${v.violations.size} item(s)" else v.violations.take(3).joinToString(", ")
                Text("• something may be lost: ${v.name} ($detail)", fontSize = 13.sp, color = look.red)
            }
        }
        r.advisories.forEach { Text("• ${it.name}: ${it.violations.size}. The original is in the copy and in your backup; Gemini decides whether it is a real secret.", fontSize = 13.sp, color = look.amber) }
    }
}

@Composable
private fun FormStep(vm: JarvisViewModel, memory: Memory, status: ConvertStatus?, refresh: () -> Unit) {
    val look = LocalLook.current
    val settings = memory.settings.live()
    val convertAll = remember { GeminiSkill.convertInstructions() }
    val marks = status?.marks
    val left = marks?.values?.sum()

    when {
        marks == null -> Note("Counting what is left…")
        left == 0 -> Text("Nothing is left for Gemini to form.", fontSize = 13.sp, color = look.go)
        else -> Text("$left drafts are left for Gemini: " + marks!!.entries.joinToString(", ") { "${it.value} ${markNames[it.key] ?: it.key}" } + ".", fontSize = 13.sp, color = look.amber)
    }
    Note("Gemini shows 15 proposals at a time. Reply ok to apply them, or name the numbers to change; ok for all the rest and it keeps going on its own. Needs the skill and the connector working.")
    GeminiOwnMemoryNote()
    CopyBlock("Convert instructions (the whole skill)", convertAll, long = true)
    Note("Copy it, then in your jarvis skill in Gemini replace ALL of the instructions with it and save.")
    if (!settings.stealthMode) AccountPicker(settings)
    ToGeminiTab(vm)
    Note("Then open Gemini in Task mode (type @jar and pick jarvis if needed) and send this, and keep replying until nothing is left:")
    CopyBlock("Message", "@jarvis convert")
    AppButton("Count what is left", ButtonKind.Text, compact = true) { refresh() }
}

@Composable
private fun CheckStep(vm: JarvisViewModel, memory: Memory, refresh: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val settings = memory.settings.live()
    var copied by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf<List<ConversionChecks.Result>?>(null) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var confirmRetire by remember { mutableStateOf(false) }
    var retired by remember { mutableStateOf<String?>(null) }
    var restoreMsg by remember { mutableStateOf<String?>(null) }
    val plain = remember { GeminiSkill.instructions() }
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    Note("Everything copied is compared with everything formed. The copy can be removed only when all checks pass.")
    AppButton("Check that nothing was lost", ButtonKind.Primary) {
        checkError = null; checks = null
        memory.conversionChecksAsync { r, e -> checks = r; checkError = e; refresh() }
    }
    checkError?.let { Text("Could not check: ${scrub(it)}", fontSize = 13.sp, color = look.red) }
    val results = checks
    if (results != null) {
        val losses = results.filter { !it.ok && it.blocking }
        if (losses.isEmpty()) Text("Nothing was lost: all ${results.count { it.blocking }} checks pass.", fontSize = 13.sp, color = look.go)
        losses.forEach {
            val detail = if (stealth) "" else " (${it.violations.take(10).joinToString(", ")})"
            Text("• ${it.name}: ${it.violations.size}$detail", fontSize = 13.sp, color = look.red)
        }
        if (losses.isNotEmpty()) {
            val carried = setOf("every old date is carried", "every old number is carried")
            if (losses.any { it.name in carried }) {
                Note("An overwritten date or number is put back as a was_… property on the same item.")
                AppButton("Restore the missing dates and numbers", ButtonKind.Primary) {
                    restoreMsg = "Restoring…"
                    memory.restoreCarriedAsync { n, e ->
                        restoreMsg = if (e != null) "Could not restore: $e" else "Put back $n. Checking again…"
                        memory.conversionChecksAsync { r, err -> checks = r; checkError = err; refresh() }
                    }
                }
            }
            if (losses.any { it.name !in carried }) {
                Note("The rest needs another pass: send this message in the chat.")
                AppButton(if (copied == "f") "Copied" else "Copy the message", ButtonKind.Secondary) {
                    copyText(context, "The Jarvis app's check found these items missing. Fix each one (the original wording goes in the body with CONVERT EDIT), then run CONVERT CHECK:\n" +
                        losses.filter { it.name !in carried }.joinToString("\n") { it.name + ": " + it.violations.joinToString(", ") })
                    copied = "f"
                }
            }
            restoreMsg?.let { Text(scrub(it), fontSize = 13.sp, color = look.muted) }
        }
        results.filter { !it.ok && !it.blocking }.forEach { Text("• ${it.name}: ${it.violations.size}. Their text stays only in the copy and your backup once the copy is removed.", fontSize = 13.sp, color = look.amber) }
        if (losses.isEmpty()) {
            AppButton("Remove the copy of the earlier memory", ButtonKind.Danger) { confirmRetire = true }
            Note("Your backup keeps all of it. Then replace the instructions with the plain skill below, so the convert command goes.")
            ToGeminiTab(vm)
            CopyBlock("Plain skill instructions (replace everything)", plain, long = true)
        }
    }
    retired?.let { Text(scrub(it), fontSize = 13.sp, color = if (it.startsWith("Not")) look.red else look.go) }
    if (confirmRetire) {
        AlertDialog(
            onDismissRequest = { confirmRetire = false },
            containerColor = look.sheet,
            titleContentColor = look.text,
            textContentColor = look.text,
            title = { Text("Remove the copy?") },
            text = { SelectionContainer { Text("The word-for-word copy of your earlier memory is deleted from this database. The converted memory stays, and your backup file still has everything. The app checks once more first and refuses if anything is missing.") } },
            confirmButton = { AppButton("Remove", ButtonKind.Text) { confirmRetire = false; memory.retireStagingAsync { retired = it.message; refresh() } } },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmRetire = false } },
        )
    }
}
