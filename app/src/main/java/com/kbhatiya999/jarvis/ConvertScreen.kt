package com.kbhatiya999.jarvis

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

private val Amber = Color(0xFFFFC107)
private val Bad = Color(0xFFE57373)
private val Good = Color(0xFF7FE0A8)

private val kindNames = mapOf(
    "Area" to "Areas", "Person" to "people", "Thing" to "things", "Task" to "tasks", "Routine" to "routines", "Principle" to "principles",
    "Obstacle" to "obstacles", "Protocol" to "protocols", "Note" to "notes", "Event" to "events", "Move" to "moves", "Quote" to "price quotes",
)

/** What each mark on a draft asks of the model (see the skill's `convert` command). */
private val markNames = mapOf(
    "secret" to "text withheld (it looked like a secret)",
    "define" to "Areas to define",
    "type" to "what kind of thing it is",
    "home" to "which home it belongs in",
    "link" to "hurdles that block nothing yet",
    "lesson" to "feelings that may become Lessons",
    "form" to "drafts to shape",
)

/** Settings, Convert earlier memory: the earlier layout moved to the new one, in the safe order: copies first, nothing erased until they are proven. */
@Composable
fun ConvertScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Convert earlier memory",
    "Moves your earlier memory into the new format. All of it is copied word for word into the new database, then Gemini forms it into the new shape, and a program checks that not one piece is lost before the copy is removed. Nothing is deleted before there is a verified backup.",
) { ConvertSection(vm) }

@Composable
private fun ConvertSection(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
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

    AccountPicker(settings)
    Title("The database")
    when {
        !settings.neo4jConfigured -> Note("Connect memory first (Settings, Memory connection).", Amber)
        lookError != null -> Text("Could not look: $lookError", fontSize = 13.sp, color = Bad)
        layout == null -> Note("Looking at the database…")
        else -> Text(
            when (layout) {
                "OLD" -> "This database holds your earlier memory (${nodes ?: "?"} nodes). It will be replaced in place, after a verified backup. Or sign in to a second, empty database instead and nothing here is touched."
                "EMPTY" -> "This database is empty: it can be set up and your backup converted into it."
                "JARVIS" -> "This database is set up for the new layout."
                else -> "This database holds something that is not your earlier Jarvis memory. The app does not convert into it."
            },
            fontSize = 13.sp, color = if (layout == "OLD") Amber else Color.LightGray,
        )
    }
    OutlinedButton(onClick = { look() }) { Text("Look again") }
    WhereYouAre(layout, status, settings)

    val stage = status?.stage
    if (layout == "OLD") {
        SnapshotStep(settings)
        BackupStep(memory, settings)
        GeminiFirstStep(vm)
        EraseStep(memory, settings, nodes)
    }
    if (layout == "EMPTY") SetUpStep(memory) { look() }
    if (layout == "JARVIS" || layout == "EMPTY") {
        ConvertStep(vm, memory, settings, setUp = layout == "JARVIS", status = status, refresh = { refresh() })
        if (stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING) FormAndCheck(vm, memory, status) { refresh() }
    }
}

/** What has been done and the one thing to do next, read from the database (so it is right after the app was closed, updated or killed mid-run). */
@Composable
private fun WhereYouAre(layout: String?, status: ConvertStatus?, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    settings.live()
    Title("Where you are")
    if (status == null) { Note("Looking…"); return }
    val stage = status.stage
    val past = stage == ConvertStage.INTERRUPTED || stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING || stage == ConvertStage.DONE
    val steps = listOf(
        "Backup of the earlier memory" to (settings.backupComplete || past),
        "Database emptied and set up" to (layout == "JARVIS" || past),
        "Copied whole and drafted (6)" to (stage == ConvertStage.FORMING || stage == ConvertStage.CHECKING || stage == ConvertStage.DONE),
        ("Formed by Gemini (7)" + (if (stage == ConvertStage.FORMING) ": ${status.left} left" else "")) to (stage == ConvertStage.CHECKING || stage == ConvertStage.DONE),
        "Checked, copy removed (8)" to (stage == ConvertStage.DONE),
    )
    val firstOpen = steps.indexOfFirst { !it.second }
    steps.forEachIndexed { i, (label, done) ->
        Text((if (done) "✓ " else if (i == firstOpen) "● " else "○ ") + label, fontSize = 14.sp, color = if (done) Good else if (i == firstOpen) Color.White else Color.Gray)
    }
    val next = when {
        stage == ConvertStage.INTERRUPTED -> "The conversion was cut short: the app was closed or updated while it ran (${status.legacy} items copied, ${status.unaccounted} not yet accounted for). Next: step 6, choose the same backup file and tap Convert again. It carries on from where it stopped, nothing is duplicated, and anything you wrote since is kept."
        stage == ConvertStage.FORMING -> "Copied and drafted. Next: step 7, ${status.left} drafts are left for Gemini to form."
        stage == ConvertStage.CHECKING -> "Gemini has nothing left to form. Next: step 8, check that nothing was lost, then remove the copy."
        stage == ConvertStage.DONE -> "Done: your earlier memory is converted, nothing was lost, and the copy is removed."
        layout == "OLD" -> "Next: make the complete backup (2), then erase and set up (4, 5)."
        layout == "EMPTY" -> "Next: set up the new layout (5)."
        layout == "JARVIS" -> "Next: step 6, choose your backup file and tap Convert."
        else -> null
    }
    next?.let { Text(it, fontSize = 13.sp, color = Amber) }
}

// ---- 1. the Aura snapshot (optional)

@Composable
private fun SnapshotStep(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    settings.live()
    Title("1. A snapshot in Aura (optional)")
    Note("If your Aura plan offers one, take it: in the Aura console open this instance, Snapshots, Take snapshot, and wait for Completed. Restoring it brings the earlier layout back exactly, so it is a second way back. Aura Free may not offer one. Without it your backup file (2) is the only copy: nothing in it is lost, and it can be converted again, but the earlier layout itself cannot be restored from it.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = settings.snapshotAttested, onCheckedChange = { settings.snapshotAttested = it })
        Text("I took a snapshot (optional)", fontSize = 14.sp)
    }
}

// ---- 2. the complete backup

@Composable
private fun BackupStep(memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    val context = LocalContext.current
    settings.live()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var problems by remember { mutableStateOf<List<String>>(emptyList()) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }

    Title("2. A complete backup file")
    Note("Every node and link in the database, private items and the skill's own text included, written as a file in Downloads. The app reads it back and compares it with the database, property by property, and checks that the converter can read it. Only a file that passes counts.")
    Button(
        enabled = settings.neo4jConfigured && !busy,
        onClick = {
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
        },
    ) { Text(if (busy) "Backing up…" else "Make the complete backup") }
    if (!settings.neo4jConfigured) Note("Connect memory first.", Amber)
    status?.let { Text(it, fontSize = 13.sp, color = if (saved != null) Good else Color.LightGray) }
    problems.forEach { Text("• $it", fontSize = 13.sp, color = Bad) }
    if (saved == null && settings.backupComplete) Note("Last verified backup: ${settings.backupFile} (${settings.backupNodes} nodes, ${settings.backupRelationships} relationships).", Color.LightGray)
    saved?.let { uri -> OutlinedButton(onClick = { ExportFiles.share(context, uri) }) { Text("Copy it somewhere safe: Share…") } }
    Note("The file is plain text and holds everything, private items too. Keep a second copy off this phone (your computer or a drive you trust).", Amber)
}

// ---- 3. Gemini first

@Composable
private fun GeminiFirstStep(vm: JarvisViewModel) {
    Title("3. Gemini first (so it is ready the moment the database is)")
    Note("Your Gemini connector already points at this database, so it needs no change. Add the new Jarvis skill now, under a different name from your old skill (for example jarvis-new) so the old one keeps working until the move is done. The new skill refuses to write into a database that is not set up, so it is safe to add before the erase.")
    ConnectorStep(vm, showSkip = false)
    SkillStep(vm, showSkip = false)
}

// ---- 4. the erase

@Composable
private fun EraseStep(memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, nodes: Long?) {
    settings.live()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    val ready = settings.backupComplete

    Title("4. Erase this database")
    Text("This deletes everything in the database. It is allowed only after the complete backup (2).", fontSize = 13.sp, color = Amber)
    Note("It erases the data and the earlier layout's indexes, not the instance, so a snapshot you took stays. The app checks again, against the database itself, that it still holds exactly what the backup holds; if anything was written since (for example by Gemini), it refuses and asks for a new backup.")
    if (!settings.snapshotAttested) Note("No snapshot: your backup file is the only copy. All of it can be converted into the new format, but the earlier layout cannot be restored from it.", Amber)
    if (!ready) Note("Not yet: make the complete backup (2).", Amber)
    OutlinedTextField(
        typed, { typed = it }, label = { Text("Type the number of nodes to erase${nodes?.let { " ($it)" } ?: ""}") },
        singleLine = true, enabled = ready && !busy, modifier = Modifier.fillMaxWidth(),
    )
    Button(enabled = ready && !busy && typed.isNotBlank(), onClick = {
        busy = true; result = "Checking…"
        memory.eraseAsync(typed, progress = { result = it }) { outcome -> busy = false; ok = outcome.ok; result = outcome.message }
    }) { Text(if (busy) "Working…" else "Erase this database") }
    result?.let { Text(it, fontSize = 13.sp, color = if (ok) Good else if (busy) Color.LightGray else Bad) }
}

// ---- 5. set up

@Composable
private fun SetUpStep(memory: Memory, after: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Title("5. Set up the new layout")
    Note("Creates the labels, indexes, the Archive and the seven moment slots. Adds none of your data.")
    Button(enabled = !busy, onClick = { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false; after() } }) { Text("Set up the database") }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Setup")) Bad else Good) }
}

// ---- 6 to 8. convert, form with Gemini, check and remove the copy

@Composable
private fun ConvertStep(vm: JarvisViewModel, memory: Memory, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, setUp: Boolean, status: ConvertStatus?, refresh: () -> Unit) {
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
        Title("6. Convert: copy it all, then draft it")
        Text("✓ Done: ${status.legacy} items copied whole and ${status.drafted} drafted in the new layout.", fontSize = 13.sp, color = Good)
        return
    }
    Title(if (interrupted) "6. Finish the conversion" else "6. Convert: copy it all, then draft it")
    if (!setUp) {
        Note("Set up the new layout first (5).", Amber)
        return
    }
    Note(
        (if (interrupted) "Choose the same backup file as before (" else "Choose the backup file (") +
            "${settings.backupFile ?: "the one made in step 2, or a file from Settings, Export memory"}). It is read on the phone and never uploaded. " +
            if (interrupted) "Everything already written stays; what is missing is written, and nothing is duplicated." else "Every item is copied into the database word for word, then drafted in the new layout by simple rules. Whatever takes judgement is marked for Gemini.",
    )
    OutlinedButton(enabled = !running, onClick = { picker.launch(arrayOf("*/*")) }) { Text(if (plan == null) "Choose the backup file" else "Choose another file") }
    fileError?.let { Text(it, fontSize = 13.sp, color = Bad) }
    plan?.let { PlanSummary(it) }
    val state = readiness
    val canRun = plan != null && !running && (state == ConvertReadiness.Ready || state is ConvertReadiness.Resume)
    Button(enabled = canRun, onClick = {
        val p = plan ?: return@Button
        running = true; runError = null; report = null; progress = "Starting…"
        memory.runConvertAsync(p, progress = { progress = it }) { r, e -> running = false; report = r; runError = e; progress = null; look(); refresh() }
    }) { Text(if (running) "Converting…" else if (interrupted) "Finish the conversion" else "Convert") }
    when {
        plan == null -> Note("Choose the file first.")
        state == ConvertReadiness.AlreadyConverted -> Text("The app's part is already done in this database.", fontSize = 13.sp, color = Good)
        state is ConvertReadiness.Resume -> Note("An earlier run was cut short. This carries on; nothing is duplicated and notes you wrote since are kept.", Amber)
        state is ConvertReadiness.HasOtherData -> Text("This database still holds ${state.nodes} items of the earlier layout, so nothing is converted into it. Erase it first (step 4).", fontSize = 13.sp, color = Amber)
        state == ConvertReadiness.NotSetUp -> Text("The database is not set up yet (5).", fontSize = 13.sp, color = Amber)
        !canRun && !running -> Note("Looking at the database…")
    }
    progress?.let { Note(it, Color.LightGray) }
    runError?.let { Text("Failed: $it", fontSize = 13.sp, color = Bad) }
    report?.let { ReportSummary(it) }
}

@Composable
private fun PlanSummary(p: ConvertPlan) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${p.sourceNodes} items and ${p.sourceRelationships} links in the file${if (p.exportedAt.isNotBlank()) ", written ${p.exportedAt}" else ""}.", fontSize = 13.sp)
        Text("All of them are copied whole. Drafted in the new layout: ${p.totalNodes} items (" + p.nodes.entries.joinToString(", ") { "${it.value} ${kindNames[it.key] ?: it.key}" } + ").", fontSize = 13.sp, color = Color.LightGray)
        if (p.archived > 0) Note("${p.archived} older versions go straight to the Archive.")
        if (p.flagged.isNotEmpty()) {
            Text("${p.flagged.values.sum()} drafts are left for Gemini to form: " + p.flagged.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${markNames[it.key] ?: it.key}" } + ".", fontSize = 13.sp, color = Amber)
        }
        p.notes.forEach { Note(it) }
    }
}

@Composable
private fun ReportSummary(r: ConvertReport) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (r.ok) {
            Text("Done. ${r.staged} items and ${r.stagedLinks} links copied whole; ${r.written.filterKeys { it != "Profile" }.values.sum()} drafted; ${r.accounted} accounted for. All ${r.checks.size} integrity checks and all the loss checks passed.", fontSize = 13.sp, color = Good)
        } else {
            Text(if (r.completed) "Written, but something is wrong:" else "The conversion did not finish:", fontSize = 13.sp, color = Bad)
            r.problems.forEach { Text("• $it", fontSize = 13.sp, color = Bad) }
            r.violations.forEach { v -> Text("• check failed: ${v.name} (${v.violations.take(3).joinToString(", ")})", fontSize = 13.sp, color = Bad) }
            r.losses.forEach { v -> Text("• something may be lost: ${v.name} (${v.violations.take(3).joinToString(", ")})", fontSize = 13.sp, color = Bad) }
        }
        r.advisories.forEach { Text("• ${it.name}: ${it.violations.size}. The original is in the copy and in your backup; Gemini decides whether it is a real secret.", fontSize = 13.sp, color = Amber) }
    }
}

@Composable
private fun FormAndCheck(vm: JarvisViewModel, memory: Memory, status: ConvertStatus?, refresh: () -> Unit) {
    val context = LocalContext.current
    val settings = memory.settings.live()
    var copied by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf<List<ConversionChecks.Result>?>(null) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var confirmRetire by remember { mutableStateOf(false) }
    var retired by remember { mutableStateOf<String?>(null) }
    var restoreMsg by remember { mutableStateOf<String?>(null) }
    val convertAll = remember { GeminiSkill.convertInstructions() }
    val plain = remember { GeminiSkill.instructions() }
    val marks = status?.marks
    val left = marks?.values?.sum()

    Title("7. Gemini forms it")
    when {
        marks == null -> Note("Counting what is left…")
        left == 0 -> Text("Nothing is left for Gemini to form.", fontSize = 13.sp, color = Good)
        else -> Text("$left drafts are left for Gemini: " + marks!!.entries.joinToString(", ") { "${it.value} ${markNames[it.key] ?: it.key}" } + ".", fontSize = 13.sp, color = Amber)
    }
    Note("What you will see: Gemini first says in one line what is left, then shows 15 proposals at a time (what each item is and what it will write) and ends with one line saying what to reply. Reply ok to apply them, or name the numbers to change; say ok for all the rest and it keeps going on its own, checking after every batch. You paste nothing more after the add-on below. This needs the skill and the connector working.")
    GeminiOwnMemoryNote()
    Note("a. Copy the convert instructions: the whole skill, with the convert command in it.")
    CopyField("Convert instructions (the whole skill)", "${convertAll.length} characters: " + convertAll.take(110).replace('\n', ' ') + "…", copied == "a") { copyText(context, convertAll); copied = "a" }
    Note("b. Open your jarvis skill in Gemini, edit it, select ALL of the instructions and delete them, paste this in their place, and save. Replace the whole text, do not add to it: anything that was there before goes with it.")
    AccountPicker(settings)
    GeminiButton("Open the skills page", settings, GeminiLinks::skills)
    Note("c. Open a Gemini chat in a Task, send this, and keep replying to what it shows until it says nothing is left:")
    GeminiButton("Open a Gemini chat", settings, GeminiLinks::chat)
    CopyField("Message", "@jarvis convert", copied == "m") { copyText(context, "@jarvis convert"); copied = "m" }
    Note("Already started? Just reply in the same chat, for example: ok, start with the 7 Areas and go in your recommended order.")
    TextButton(onClick = { refresh() }) { Text("Count what is left") }

    Title("8. Check that nothing was lost, then remove the copy")
    Note("The app compares everything copied with everything formed: every old item accounted for, every text, name, date and number carried, every tag, sphere and link kept. The copy can be removed only when all of that passes.")
    Button(onClick = {
        checkError = null; checks = null
        memory.conversionChecksAsync { r, e -> checks = r; checkError = e; refresh() }
    }) { Text("Check that nothing was lost") }
    checkError?.let { Text("Could not check: $it", fontSize = 13.sp, color = Bad) }
    val results = checks
    if (results != null) {
        val losses = results.filter { !it.ok && it.blocking }
        if (losses.isEmpty()) Text("Nothing was lost: all ${results.count { it.blocking }} checks pass.", fontSize = 13.sp, color = Good)
        losses.forEach { Text("• ${it.name}: ${it.violations.size} (${it.violations.take(10).joinToString(", ")})", fontSize = 13.sp, color = Bad) }
        if (losses.isNotEmpty()) {
            val carried = setOf("every old date is carried", "every old number is carried")
            if (losses.any { it.name in carried }) {
                Note("A date or number that an edit overwrote is put back by the app itself, as a was_… property on the same item. Nothing else changes.")
                Button(onClick = {
                    restoreMsg = "Restoring…"
                    memory.restoreCarriedAsync { n, e ->
                        restoreMsg = if (e != null) "Could not restore: $e" else "Put back $n. Checking again…"
                        memory.conversionChecksAsync { r, err -> checks = r; checkError = err; refresh() }
                    }
                }) { Text("Restore the missing dates and numbers") }
            }
            if (losses.any { it.name !in carried }) {
                Note("The rest needs Gemini: copy this message and send it in the chat.")
                OutlinedButton(onClick = {
                    copyText(context, "The Jarvis app's check found these items missing. Fix each one (the original wording goes in the body with CONVERT EDIT), then run CONVERT CHECK:\n" +
                        losses.filter { it.name !in carried }.joinToString("\n") { it.name + ": " + it.violations.joinToString(", ") })
                    copied = "f"
                }) { Text(if (copied == "f") "Copied" else "Copy a message for Gemini") }
            }
            restoreMsg?.let { Text(it, fontSize = 13.sp, color = Color.LightGray) }
        }
        results.filter { !it.ok && !it.blocking }.forEach { Text("• ${it.name}: ${it.violations.size}. Their text stays only in the copy and your backup once the copy is removed.", fontSize = 13.sp, color = Amber) }
        if (losses.isEmpty()) {
            OutlinedButton(onClick = { confirmRetire = true }) { Text("Remove the copy of the earlier memory") }
            Note("Your backup file keeps all of it. Then replace the whole instructions again with the plain skill instructions below (select all, delete, paste), so the convert command goes.")
            GeminiButton("Open the skills page", settings, GeminiLinks::skills)
            CopyField("Plain skill instructions (replace everything)", "${plain.length} characters: " + plain.take(110).replace('\n', ' ') + "…", copied == "p") { copyText(context, plain); copied = "p" }
        }
    }
    retired?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Not")) Bad else Good) }
    if (confirmRetire) {
        AlertDialog(
            onDismissRequest = { confirmRetire = false },
            title = { Text("Remove the copy?") },
            text = { SelectionContainer { Text("The word-for-word copy of your earlier memory is deleted from this database. The converted memory stays, and your backup file still has everything. The app checks once more first and refuses if anything is missing.") } },
            confirmButton = { TextButton(onClick = { confirmRetire = false; memory.retireStagingAsync { retired = it.message; refresh() } }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRetire = false }) { Text("Cancel") } },
        )
    }
}
